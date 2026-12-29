package com.hassasin.music

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** A piece that was cut out of the song's own track [t], in beats from the first bar on. It waits beside the timeline until it is placed. */
@Serializable
data class DjCut(val id: Long, val name: String, val a: Double, val z: Double, val t: Int = DjTrack.VOICE)

/** Cutting pieces out of a song and putting them where a beat needs them. No Android in here. */
object DjPieces {
    /** A line that is sung without a pause, in seconds. */
    class Phrase(val a: Double, val z: Double, val name: String)
    private const val SPACE = 0.045
    /** What is sung (or played) from one silence to the next on part [p]. */
    fun phrases(s: DjShape, p: Int, words: List<DjLine>, longest: Double = 8.0): List<Phrase> {
        val u = DjShape.UNIT / DjEngine.RATE.toDouble(); val out = ArrayList<Pair<Int, Int>>(); val r = s.rest[p]; val v = s.v[p]; var k = 0
        /** A long one is parted where it is quietest. */
        fun part(a: Int, z: Int) { if ((z - a) * u <= longest) { if ((z - a) * u >= 0.35) out += a to z; return }; val l = a + (z - a) / 4; val h = z - (z - a) / 4; var m = l; for (q in l until h) if (v[q] < v[m]) m = q; part(a, m); part(m, z) }
        while (k < s.n) { if (v[k] < 0 || r[k]) { k++; continue }; var e = k; while (e < s.n && v[e] >= 0 && !r[e]) e++; part(k, e); k = e }
        return out.mapIndexed { n, (a, z) -> val x = a * u; val y = z * u; val w = words.filter { it.sec < y - 0.3 && it.sec > x - 1.2 }.minByOrNull { abs(it.sec - x) }; Phrase(max(0.0, x - SPACE), y + SPACE, w?.words?.take(5)?.joinToString(" ")?.takeIf { it.isNotBlank() } ?: "Line ${n + 1}") }
    }

    /** The bar line a piece hangs on: words that are sung before the bar stay before it. */
    fun hook(c: DjCut) = (c.a / 4).roundToInt() * 4
    /** The piece as it stands [by] beats after its own place. */
    fun edit(c: DjCut, by: Int): DjEdit { val a = floor(c.a + 1e-6).toInt(); val z = ceil(c.z - 1e-6).toInt().coerceAtLeast(a + 1); return DjEdit(c.t, a + by, z + by, a, i = (c.a - a).toFloat().coerceAtLeast(0f), o = (z - c.z).toFloat().coerceAtLeast(0f)) }
    /** How far it moves so that it comes in at bar line [at], inside the song that has [end] beats. */
    fun shift(c: DjCut, at: Int, end: Int): Int { val e = edit(c, 0); return (at - hook(c)).coerceIn(-e.a, max(-e.a, end - e.z)) }
    private fun placed(e: DjEdit) = !e.mute && (e.src != e.a || e.i > 0f || e.o > 0f)
    fun any(s: DjStudio, t: Int = DjTrack.VOICE) = s.edits.any { it.t == t && placed(it) }
    /** Puts it down. The first piece of the singer makes the rest of the singing silent. */
    fun place(s: DjStudio, c: DjCut, at: Int, end: Int): DjStudio { val e = edit(c, shift(c, at, end)); val x = if (c.t == DjTrack.VOICE && !any(s)) only(s, end) else s; return x.copy(edits = DjEdits.put(x.edits, e.cut(max(0, e.a), min(end, e.z)), true)) }
    /** Nothing but pieces is heard of track [t]. */
    fun alone(s: DjStudio, end: Int, t: Int = DjTrack.VOICE) = DjEdits.pieces(s.edits, t, 0, 0, end).all { it.mute || placed(it) }
    fun only(s: DjStudio, end: Int, t: Int = DjTrack.VOICE): DjStudio { var l = s.edits; for (e in DjEdits.pieces(l, t, 0, 0, end)) if (!placed(e)) l = DjEdits.put(l, DjEdit(t, e.a, e.z, mute = true)); return DjEdits.neat(s.copy(edits = l)) }
    /** The rest of the track is heard again; pieces stay where they are. */
    fun all(s: DjStudio, t: Int = DjTrack.VOICE) = s.copy(edits = s.edits.filter { !(it.t == t && it.mute && it.src == it.a) })
    /** Cuts [was] anew, also where it was placed already. */
    fun trim(s: DjStudio, id: Long, a: Double, z: Double): DjStudio { val c = s.cuts.firstOrNull { it.id == id } ?: return s; val n = c.copy(a = a, z = z); var x = s.copy(cuts = s.cuts.map { if (it.id == id) n else it })
        for (e in s.edits) if (of(listOf(c), e) != null) { val y = edit(n, e.a - e.src); val old = x.edits.filter { it !== e && it != e }
            // Where it was longer it is silent now.
            val l = if (e.a < y.a || e.z > y.z) DjEdits.put(old, DjEdit(e.t, e.a, e.z, mute = true)) else old; if (y.a >= 0) x = x.copy(edits = DjEdits.put(l, y.copy(v = e.v, fx = e.fx, mute = e.mute), true)) }
        return x }
    /** Which piece a block is. */
    fun of(l: List<DjCut>, e: DjEdit): DjCut? = if (e.i == 0f && e.o == 0f && e.src == e.a) null else l.firstOrNull { it.t == e.t && abs(it.a - (e.src + e.i)) < 0.004 && abs(it.z - (e.src + e.z - e.a - e.o)) < 0.004 }
}
