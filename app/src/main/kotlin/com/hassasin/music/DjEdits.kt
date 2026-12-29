package com.hassasin.music

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

/**
 * A stretch of one track that was changed by hand, from beat [a] to beat [z] (0 = the first beat of the song's first bar). It plays what the track has
 * at beat [src]: another place than [a] makes it a copy.
 */
@Serializable
data class DjEdit(val t: Int, val a: Int, val z: Int, val src: Int = a, /** Its own volume, as the sliders have it. */ val v: Float = DjStudio.EVEN, val mute: Boolean = false,
    /** Its own plugins instead of those of the track; null = as the track. */
    val fx: List<DjFx>? = null, /** Which recording, when [t] is [TAKE]. */ val take: Long = 0, /** So much of a beat is silent at its beginning and at its end: a piece need not begin on a beat. */ val i: Float = 0f, val o: Float = 0f) {
    val plain get() = src == a && v == DjStudio.EVEN && !mute && fx == null && i == 0f && o == 0f
    /** It was put here, or cut by hand: one block, whatever the song does under it. */
    val moved get() = !mute && (src != a || i > 0f || o > 0f)
    /** Beats [x] to [y] of it; what is silent at its ends stays at its ends. */
    fun cut(x: Int, y: Int) = copy(a = x, z = y, src = src + x - a, i = (i - (x - a)).coerceAtLeast(0f), o = (o - (z - y)).coerceAtLeast(0f))
    companion object { const val TAKE = 99 }
}

/** What was copied: [long] beats, everything counted from its beginning. [bars]: in which bars added beats play, by track. */
class DjClipboard(val song: Long, val from: Int, val long: Int, val name: String, val l: List<DjEdit>, val bars: Map<Int, Set<Int>>)

/** Cutting, copying and pasting on the tracks of a remix. No Android in here. Rows are tracks, and from [LANE] on added tracks. */
object DjEdits {
    const val LANE = 100
    fun on(l: List<DjEdit>, t: Int, take: Long = 0) = l.filter { it.t == t && it.take == take }.sortedBy { it.a }
    /** Nothing is changed any more from [a] to [z]. */
    fun clear(l: List<DjEdit>, t: Int, take: Long, a: Int, z: Int) = l.flatMap { e -> if (e.t != t || e.take != take || e.z <= a || e.a >= z) listOf(e) else listOfNotNull(if (e.a < a) e.cut(e.a, a) else null, if (e.z > z) e.cut(z, e.z) else null) }
    /** [keep]: also when it changes nothing, so that there is an edge. */
    fun put(l: List<DjEdit>, e: DjEdit, keep: Boolean = false) = clear(l, e.t, e.take, e.a, e.z).let { if (e.z <= e.a || e.plain && !keep) it else it + e }
    /** What a track plays from [a] to [z], without holes. */
    fun pieces(l: List<DjEdit>, t: Int, take: Long, a: Int, z: Int): List<DjEdit> {
        val out = ArrayList<DjEdit>(); var p = a
        for (e in on(l, t, take)) { if (e.z <= p || e.a >= z) continue; if (e.a > p) { out += DjEdit(t, p, e.a, take = take); p = e.a }; val y = min(z, e.z); out += e.cut(p, y); p = y }
        if (p < z) out += DjEdit(t, p, z, take = take); return out
    }

    /** Which track a row of the studio is: a beat of the catalogue has none, it only knows in which bars it plays. */
    fun key(s: DjStudio, row: Int): Pair<Int, Long>? = if (row < LANE) row to 0L else s.lanes.getOrNull(row - LANE)?.take?.let { DjEdit.TAKE to it.id }
    private fun bars(a: Int, z: Int) = (Math.floorDiv(a, 4) until -Math.floorDiv(-z, 4)).toSet()
    private fun DjStudio.lane(row: Int, f: (DjLane) -> DjLane) = copy(lanes = lanes.mapIndexed { k, l -> if (k == row - LANE) f(l) else l })
    /** Changes every piece of [rows] from [a] to [z]. */
    fun each(s: DjStudio, rows: Collection<Int>, a: Int, z: Int, f: (DjEdit) -> DjEdit): DjStudio { var l = s.edits; for (r in rows) { val (t, k) = key(s, r) ?: continue; for (e in pieces(l, t, k, a, z)) l = put(l, f(e), true) }; return s.copy(edits = tidy(l)) }
    fun silent(s: DjStudio, row: Int, a: Int, z: Int): Boolean { val k = key(s, row); return if (k == null) s.lanes.getOrNull(row - LANE)?.on?.let { on -> bars(a, z).none { it in on } } != false else (row >= LANE && bars(a, z).none { it in s.lanes[row - LANE].on }) || pieces(s.edits, k.first, k.second, a, z).all { it.mute } }
    fun silence(s: DjStudio, rows: Collection<Int>, a: Int, z: Int, mute: Boolean): DjStudio { var x = each(s, rows, a, z) { it.copy(mute = mute) }
        for (r in rows) if (r >= LANE) { if (key(s, r) == null) x = x.lane(r) { it.copy(on = if (mute) it.on - bars(a, z) else it.on + bars(a, z)) } else if (!mute) x = x.lane(r) { it.copy(on = it.on + bars(a, z)) } }; return x }
    fun reset(s: DjStudio, rows: Collection<Int>, a: Int, z: Int): DjStudio { var l = s.edits; for (r in rows) { val (t, k) = key(s, r) ?: continue; l = clear(l, t, k, a, z) }; return s.copy(edits = l) }

    fun copy(s: DjStudio, rows: Collection<Int>, a: Int, z: Int, song: Long, name: String) = DjClipboard(song, a, z - a, name,
        rows.mapNotNull { r -> key(s, r)?.let { (t, k) -> pieces(s.edits, t, k, a, z).map { it.copy(a = it.a - a, z = it.z - a, src = it.src) } } }.flatten(),
        rows.filter { it >= LANE }.associateWith { r -> val on = s.lanes.getOrNull(r - LANE)?.on.orEmpty(); val b = Math.floorDiv(a, 4); bars(a, z).filter { it in on }.map { it - b }.toSet() })
    /** [end]: the last beat there is. */
    fun paste(s: DjStudio, c: DjClipboard, at: Int, end: Int): DjStudio {
        var l = s.edits; for (e in c.l) { if (e.take != 0L && s.lanes.none { it.take?.id == e.take }) continue; val a = max(0, e.a + at); val z = min(end, e.z + at); if (z > a) l = put(l, e.copy(a = e.a + at, z = e.z + at).cut(a, z), true) }
        var x = s.copy(edits = tidy(l)); val b = Math.floorDiv(at, 4); val over = bars(at, at + c.long)
        for ((r, on) in c.bars) if (r - LANE in s.lanes.indices) { val take = key(s, r) != null; x = x.lane(r) { o -> o.copy(on = (if (take) o.on else o.on - over) + (if (take) over else on.map { it + b }.toSet()).filter { it * 4 < end }) } }
        return x
    }
    /** An edge at beat [at] inside the block that ends at [z]. */
    fun split(s: DjStudio, row: Int, at: Int, z: Int): DjStudio { val (t, k) = key(s, row) ?: return s; var l = s.edits; for (e in pieces(l, t, k, at, z)) l = put(l, e, true); return s.copy(edits = l) }
    /** The block from [a] to [z] now goes from [x] to [y]: what is cut off is silent, what is pulled out plays on. */
    fun trim(s: DjStudio, row: Int, a: Int, z: Int, x: Int, y: Int): DjStudio {
        val k = key(s, row); if (k == null) return s.lane(row) { it.copy(on = it.on - bars(a, z) + bars(x, y)) }
        var l = s.edits; val p = pieces(l, k.first, k.second, a, z); val f = p.first(); val g = p.last()
        if (x > a) l = put(l, DjEdit(k.first, a, x, mute = true, take = k.second), true) else if (x < a) { if (f.i > 0f) l = put(l, f.copy(i = 0f), true); l = put(l, f.copy(a = x, z = a, src = f.src - (a - x), mute = false, i = 0f, o = 0f), true) }
        if (y < z) l = put(l, DjEdit(k.first, y, z, mute = true, take = k.second), true) else if (y > z) { if (g.o > 0f) l = put(l, on(l, k.first, k.second).first { it.z == z }.copy(o = 0f), true); l = put(l, g.copy(a = z, z = y, src = g.src + z - g.a, mute = false, i = 0f, o = 0f), true) }
        val r = s.copy(edits = tidy(l)); return if (row >= LANE) r.lane(row) { it.copy(on = it.on + bars(x, y)) } else r
    }
    /** Pieces that go on where the one before ended are one. Edges that were made by hand between unchanged pieces stay. */
    private fun tidy(l: List<DjEdit>): List<DjEdit> { val out = ArrayList<DjEdit>(); for (e in l.sortedWith(compareBy({ it.t }, { it.take }, { it.a }))) { val b = out.lastOrNull()
        if (b != null && b.t == e.t && b.take == e.take && b.z == e.a && !b.plain && b.v == e.v && b.mute == e.mute && b.fx == e.fx && b.o == 0f && e.i == 0f && b.src + b.z - b.a == e.src) out[out.size - 1] = b.copy(z = e.z, o = e.o) else out += e }; return out }
    fun neat(s: DjStudio) = s.copy(edits = tidy(s.edits))
    /** Where the blocks of a row end: at the parts of the song and at what was changed. */
    fun edges(s: DjStudio, row: Int, parts: List<Int>, end: Int): List<Int> { val k = key(s, row); val e = if (k == null) emptyList() else on(s.edits, k.first, k.second).flatMap { listOf(it.a, it.z) }
        val on = if (row >= LANE) s.lanes.getOrNull(row - LANE)?.on.orEmpty().let { o -> o.filter { it - 1 !in o }.map { it * 4 } + o.filter { it + 1 !in o }.map { it * 4 + 4 } } else emptyList()
        return (listOf(0, end) + e + on + (if (row < LANE) parts.filter { p -> k == null || s.edits.none { it.t == k.first && it.take == k.second && it.moved && it.a < p && it.z > p } } else emptyList())).filter { it in 0..end }.distinct().sorted() }
    fun block(s: DjStudio, row: Int, parts: List<Int>, end: Int, at: Int): IntRange { val l = edges(s, row, parts, end); val a = l.lastOrNull { it <= at } ?: 0; return a until (l.firstOrNull { it > at } ?: end) }

    /** The bars that were switched off before there were edits. */
    fun modern(s: DjStudio): DjStudio { if (s.off.isEmpty()) return s; var l = s.edits; for ((t, b) in s.off) for (q in b.sorted()) l = put(l, DjEdit(t, q * 4, q * 4 + 4, mute = true)); return s.copy(edits = tidy(l), off = emptyMap()) }
    /** Pieces of new tracks that have plugins of their own, each with a number after the tracks. */
    fun buses(s: DjStudio): Map<Pair<Int, List<DjFx>>, Int> = s.edits.filter { it.fx != null && it.t < DjTrack.N && !DjTrack.song(it.t) }.map { it.t to it.fx!! }.distinct().take(BUSES).withIndex().associate { (k, x) -> x to DjTrack.N + k }
    const val BUSES = 24

    /** [n] frames of a track from [a] on, with its copies in their places. [line]: the frame a beat falls on. */
    fun arranged(l: List<DjEdit>, a: Long, n: Int, line: (Int) -> Long, read: (Long, Int) -> FloatArray): FloatArray {
        val out = read(a, n)
        for (e in l) { if (e.src == e.a || line(e.z) <= a || line(e.a) - FADE >= a + n) continue
            // Bar by bar, so that a copy stays on the beat when the song does not go quite evenly.
            var b = e.a; var c0 = line(b); var d = line(e.src) - c0
            while (b < e.z) { var q = min(e.z, b + 4); while (q < e.z && kotlin.math.abs(line(e.src + q - e.a) - line(q) - d) < 96) q = min(e.z, q + 4); val c1 = line(q)
                val s = max(a, c0 - FADE); val t = min(a + n, c1)
                if (t > s) { val y = read(s + d, (t - s).toInt()); for (i in 0 until (t - s).toInt()) { val p = s + i; var u = ((p - c0 + FADE) / FADE.toFloat()).coerceIn(0f, 1f); if (q == e.z) u = min(u, ((c1 - p) / FADE.toFloat()).coerceIn(0f, 1f)); val o = ((p - a) * 2).toInt(); out[o] += (y[i * 2] - out[o]) * u; out[o + 1] += (y[i * 2 + 1] - out[o + 1]) * u } }
                b = q; c0 = c1; if (b < e.z) d = line(e.src + b - e.a) - c0 }
        }
        // Pieces that do not begin or end on a beat.
        for (e in l) { if (e.i <= 0f && e.o <= 0f) continue
            fun at(b: Int, f: Float): Long { val x = line(b); return x + ((line(b + 1) - x) * f).toLong() }
            /** Silent from [x] to [y], with a short slope on both sides. */
            fun hush(x: Long, y: Long) { for (p in max(a, x - FADE) until min(a + n, y)) { val g = max(((x - p) / FADE.toFloat()).coerceIn(0f, 1f), (1 - (y - p) / FADE.toFloat()).coerceIn(0f, 1f)); val o = ((p - a) * 2).toInt(); out[o] *= g; out[o + 1] *= g } }
            if (e.i > 0f) hush(line(e.a), at(e.a + e.i.toInt(), e.i - e.i.toInt())); if (e.o > 0f) { val b = e.z - ceil(e.o).toInt(); hush(at(b, ceil(e.o) - e.o), line(e.z)) } }
        return out
    }
    private const val FADE = 240
}
