package com.hassasin.music

import androidx.compose.runtime.mutableStateListOf
import kotlin.math.floor
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Beats a person made: what is in them, and those that were kept for every song. A beat is two bars long. */
object DjBeats {
    const val OWN = "own:"; const val LONG = 8
    private var last = 0L
    private fun id(): Long { last = max(last + 1, System.currentTimeMillis()); return last }
    fun own(p: DjPad?) = p != null && p.loop.startsWith(OWN)
    fun make(name: String, rows: List<DjRow>): DjPad { val n = id(); return DjPad(n, name, kind = DjPad.BEAT, loop = OWN + n, play = DjPad.ROUND, beats = LONG, rows = rows) }
    /** An empty beat with the sounds nearly every beat has. */
    fun empty(name: String) = make(name, listOf("k16" to 0.6f, "s24" to 0.5f, "c11" to 0.36f, "h9" to 0.18f, "o6" to 0.17f).map { (s, g) -> DjRow(s, g, "................") })
    /** What a track plays stroke by stroke; null = a recording or a sweep, that has no strokes to change. */
    fun rows(l: DjLane, key: Int): List<DjRow>? = if (own(l.pad)) l.pad!!.rows else if (l.take != null || l.pad != null && l.pad.kind != DjPad.BEAT) null else DjLoops.get(l.pad?.loop ?: l.loop)?.takeIf { DjLoops.written(it.id) }?.let { DjLoops.rows(it.id, 1f, key) }
    fun beat(l: DjLane) = l.take == null && (l.pad == null || l.pad.kind == DjPad.BEAT)
    /** The same track with other strokes. A beat of the catalogue becomes your own by that. */
    fun with(l: DjLane, key: Int, f: (List<DjRow>) -> List<DjRow>): DjLane { val r = rows(l, key) ?: return l; val n = f(r); if (n == r) return l; return if (own(l.pad)) l.copy(pad = l.pad!!.copy(rows = n)) else l.copy(loop = "", pad = make("My " + (DjLoops.get(l.pad?.loop ?: l.loop)?.name ?: "beat").replaceFirstChar { it.lowercase() }, n)) }
    fun named(l: DjLane, key: Int, name: String): DjLane = if (own(l.pad)) l.copy(pad = l.pad!!.copy(name = name)) else rows(l, key)?.let { l.copy(loop = "", pad = make(name, it)) } ?: l
    fun twin(l: DjLane): DjLane { val p = l.pad; return l.copy(on = emptySet(), pad = if (own(p)) make(next(p!!.name), p.rows) else p) }
    /** "Drop beat" becomes "Drop beat 2", that becomes "Drop beat 3". */
    fun next(n: String): String { val k = n.takeLastWhile { it.isDigit() }; return if (k.isEmpty() || k.length > 3 || k.length == n.length || n[n.length - k.length - 1] != ' ') "$n 2" else n.dropLast(k.length) + (k.toInt() + 1) }
    fun free(names: Collection<String>): String { var n = 1; while ("Beat $n" in names) n++; return "Beat $n" }
    fun heard(rows: List<DjRow>) = rows.any { r -> if (r.kind == DjRow.HIT) r.p.any { it != '.' } else r.notes.isNotEmpty() }

    /** The second bar like the first. */
    fun again(l: List<DjRow>) = l.map { r -> val bar = r.div * 4; if (r.kind == DjRow.HIT) { if (r.p.isEmpty()) r else String(CharArray(bar) { r.p[it % r.p.length] }).let { r.copy(p = it + it) } } else r.notes.filter { it[0] < 16 }.map { v -> if (r.kind == DjRow.BASS) listOf(v[0], v[1], v[2].coerceAtMost(16 - v[0])) + v.drop(3) else v }.let { a -> r.copy(notes = a + a.map { listOf(it[0] + 16) + it.drop(1) }, two = true) } }
    fun wipe(l: List<DjRow>) = l.map { if (it.kind == DjRow.HIT) it.copy(p = ".".repeat(it.div * 8)) else it.copy(notes = emptyList(), two = true) }
    /** A stroke at [beat] of the two bars, on the nearest step. */
    fun strike(r: DjRow, beat: Double): DjRow { val n = r.div * 8; val q = Math.floorMod(Math.round(beat * r.div).toInt(), if (r.kind == DjRow.HIT) n else 32)
        if (r.kind == DjRow.HIT) { val full = CharArray(n) { if (r.p.isEmpty()) '.' else r.p[it % r.p.length] }; full[q] = 'x'; return r.copy(p = String(full)) }
        val all = if (r.two || r.notes.any { it[0] >= 16 }) r.notes else r.notes + r.notes.map { listOf(it[0] + 16) + it.drop(1) }; if (all.any { it[0] == q }) return r
        val l = (all + listOf(if (r.kind == DjRow.BASS) listOf(q, 0, 3) else listOf(q, 0, 3, 7))).sortedBy { it[0] }; return r.copy(two = true, notes = if (r.kind != DjRow.BASS) l else l.mapIndexed { k, v -> listOf(v[0], v[1], v[2].coerceIn(1, max(1, (l.getOrNull(k + 1)?.get(0) ?: 32) - v[0]))) + v.drop(3) }) }

    /** Every stroke for the picture: beat, then 0 = kick or bass, 1 = snare or clap, 2 = the rest. */
    fun strokes(rows: List<DjRow>): List<Pair<Float, Int>> = rows.flatMap { r -> if (r.kind == DjRow.HIT) { val p = r.p; if (p.isEmpty()) emptyList() else (0 until r.div * 8).filter { p[it % p.length] != '.' }.map { it / r.div.toFloat() to (when (r.track) { DjTrack.KICK -> 0; DjTrack.SNARE -> 1; else -> 2 }) } }
        else { val l = r.notes.map { it[0] / 4f }; (if (r.two || r.notes.any { it[0] >= 16 }) l else l + l.map { it + 4 }).map { it to (if (r.kind == DjRow.BASS) 0 else 1) } } }.distinct().sortedBy { it.first }
    /** A slow song has the beat twice as fast, a very fast one half as fast. [rate]: beats of the song a second. */
    fun per(rate: Double) = if (rate < 1.17) 2.0 else if (rate > 2.8) 0.5 else 1.0
    /** Where the two bars stand at [beat] of the song (0 = its first bar): they begin where their block begins. */
    fun at(on: Set<Int>, beat: Double, per: Double): Double { var b = floor(beat / 4).toInt(); if (b in on) while (b - 1 in on) b-- else b = Math.floorDiv(b, 2) * 2; return ((beat - b * 4) * per).mod(LONG.toDouble()) }
    /** The bars of a block that holds [bar], or of the first one after it, or of the first. */
    fun block(on: Set<Int>, bar: Int): IntRange? { val a = (if (bar in on) bar else on.filter { it > bar }.minOrNull() ?: on.minOrNull()) ?: return null; var x = a; while (x - 1 in on) x--; var z = a; while (z + 1 in on) z++; return x..z }
}

/** The beats a person made, kept for every song. */
object DjMine {
    private const val FILE = "beats.json"
    val all = mutableStateListOf<DjPad>(); private var up = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    fun load() { if (up) return; up = true; scope.launch { val l = withContext(Dispatchers.IO) { Store.load<List<DjPad>>(FILE, emptyList()) }; all.addAll(l.filter { x -> all.none { it.id == x.id } }) } }
    private fun save() { val l = all.toList(); scope.launch(Dispatchers.IO) { Store.save(FILE, l) } }
    /** Keeps [p], in place of what it was before. */
    fun keep(p: DjPad) { if (!DjBeats.own(p) || !DjBeats.heard(p.rows)) return; val k = all.indexOfFirst { it.id == p.id }; if (k >= 0 && all[k] == p) return; if (k >= 0) all.removeAt(k); all.add(0, p); save() }
    fun forget(id: Long) { if (all.removeAll { it.id == id }) save() }
}
