package com.hassasin.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** A pad with a piece of a song on it, or one of the built-in sounds. */
@Serializable
data class DjPad(
    val id: Long, val name: String, val track: Long = 0, val title: String = "",
    /** [VOICE], [MUSIC], [ALL] of the sound, or a built-in [SOUND]. */
    val kind: Int = ALL,
    /** Where it begins in the song, and how many beats it is long. */
    val sec: Double = 0.0, val beats: Int = 8,
    /** [ONCE], only while [HELD], or [ROUND] and round until it is tapped again. */
    val play: Int = ONCE,
    val fx: String = "", val level: Float = 0.75f, val sound: Int = -1,
    /** Chosen by the app; a new kit may replace it. */
    val auto: Boolean = false,
    /** Which beat: the id of one of [DjLoops]. */
    val loop: String = "",
    /** The strokes of a beat that a person made: see [DjBeats]. */
    val rows: List<DjRow> = emptyList(),
) {
    /** Made by the app, not cut out of a song. */
    val built get() = kind == SOUND || kind == BEAT
    companion object { const val VOICE = 0; const val MUSIC = 1; const val ALL = 2; const val SOUND = 3; /** Drums or a bass made for the song that plays: see [DjLoops]. */ const val BEAT = 4; /** Only when the song can be taken apart into four. */ const val DRUMS = 5; const val LOW = 6; const val ONCE = 0; const val HELD = 1; const val ROUND = 2 } }

/** The piece as it was cut out: [grid] = when its beats come, in seconds; beat [line] is the first of a bar. It is heard from [from] to [to], in beats after [line]. */
class DjPadRaw(val x: ShortArray, val grid: FloatArray, val line: Int, val beats: Int, val from: Double, val to: Double, val key: Int, val bpm: Float) {
    fun save(f: File) = f.also { it.parentFile?.mkdirs() }.let { File(it.path + ".tmp") }.also { t ->
        DataOutputStream(t.outputStream().buffered(1 shl 16)).use { o ->
            o.writeInt(1); o.writeInt(line); o.writeInt(beats); o.writeInt(key); o.writeFloat(bpm); o.writeDouble(from); o.writeDouble(to); o.writeInt(grid.size); grid.forEach(o::writeFloat); o.writeInt(x.size)
            val b = ByteBuffer.allocate(x.size * 2); b.asShortBuffer().put(x); o.write(b.array())
        }
    }.renameTo(f)
    companion object {
        fun load(f: File): DjPadRaw? = runCatching {
            DataInputStream(f.inputStream().buffered(1 shl 16)).use { i ->
                i.readInt(); val line = i.readInt(); val beats = i.readInt(); val key = i.readInt(); val bpm = i.readFloat(); val from = i.readDouble(); val to = i.readDouble(); val grid = FloatArray(i.readInt()) { i.readFloat() }
                val b = ByteArray(i.readInt() * 2); i.readFully(b); val x = ShortArray(b.size / 2); ByteBuffer.wrap(b).asShortBuffer().get(x); DjPadRaw(x, grid, line, beats, from, to, key, bpm)
            }
        }.getOrNull()
    }
}

/** A pad made ready for the song that plays: its tempo, its key, its effect. */
class DjPadSound(
    val x: ShortArray,
    /** Beats a second; 0 = it has no beat and starts at once. */
    val rate: Double,
    /** Where frame 0 lies, in beats after the first of its bar. */
    val b0: Double, val beats: Int, val round: Boolean, val play: Int,
    /** Falls in with the bar that is running, wherever that is, instead of starting from its beginning. */
    val along: Boolean, val gain: Float,
    /** How far the bass of the song goes down for it, 0..1. */
    val deep: Float = 0f,
) { val frames get() = x.size / 2; /** Its beats for one of the song, when it was made for a song. */ var per = 1.0 }

/** Cutting and preparing. No Android in here, so it can be tested on a computer. */
object DjPadMaker {
    private const val R = DjEngine.RATE
    /** The longest piece that can be cut at once, in seconds. */
    val ROOM = DjStems.STEP / R.toDouble() - 0.75
    val FX = listOf("" to "Clean", "echo" to "Echo", "space" to "Space", "stutter" to "Stutter", "reverse" to "Reverse", "phone" to "Phone", "thin" to "No bass")

    /** Where the piece has to begin that is given to [cut]. */
    fun start(i: DjInfo, q: Int) = (max(0.0, i.secAt(q.toDouble()) - 0.5) * R).toLong()

    /** [beats] beats from beat [q] on. A voice starts with its word and ends with one, not in the middle. */
    fun cut(i: DjInfo, q: Int, beats: Int, kind: Int, p: DjPiece): DjPadRaw {
        val at = p.at / R.toDouble(); var from = -0.04; var to = beats.toDouble()
        val x = when (kind) {
            DjPad.VOICE -> p.voice.copyOf().also { v ->
                DjPeaks.clean(v); val l = DjPeaks.levels(v); val full = DjPeaks.strong(v); val w = 1024.0 / R
                fun on(b: Double): Boolean { val k = ((i.secAt(q + b) - at) / w).toInt(); return k in l.indices && l[k] > full * 0.16f }
                // Back to where the word began, or on to where the first one does.
                if (on(0.0)) { var b = 0.0; while (b > -0.8 && on(b)) b -= 0.05; if (!on(b)) from = b - 0.03 } else { var b = 0.0; while (b < min(2.0, beats / 2.0) && !on(b)) b += 0.05; if (on(b)) from = b - 0.08 }
                var b = to; if (on(b)) { while (b < to + 0.8 && on(b)) b += 0.05; if (!on(b)) to = b + 0.05 }
            }
            DjPad.MUSIC -> { var vv = 1e-9; var xx = 1e-9; for (k in p.mix.indices) { vv += p.voice[k] * p.voice[k]; xx += p.mix[k] * p.mix[k] }; if (10 * log10(vv / xx) < -16) p.mix else FloatArray(p.mix.size) { p.mix[it] - p.voice[it] } }
            DjPad.DRUMS -> p.drums ?: p.mix
            DjPad.LOW -> p.bass ?: p.mix
            else -> p.mix
        }
        from = max(from, i.beatAt(at) - q)
        return raw(i, q, at, short(x), beats, from, to)
    }
    fun raw(i: DjInfo, q: Int, at: Double, x: ShortArray, beats: Int, from: Double, to: Double): DjPadRaw {
        val first = ceil(i.beatAt(at)).toInt(); return DjPadRaw(x, FloatArray(q + beats + 4 - first + 1) { (i.secAt((first + it).toDouble()) - at).toFloat() }, q - first, beats, from, to, i.key, i.bpm)
    }
    private fun short(x: FloatArray) = ShortArray(x.size) { (x[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }

    /** Makes [r] fit the song [host] that goes at [hostRate] beats a second, as loud as [want] (LUFS). [drums]: how the drums of that song sit in its bars; a loop is laid drum on drum. */
    fun sound(p: DjPad, r: DjPadRaw, host: DjInfo?, hostRate: Double, want: Float, drums: FloatArray? = null, /** A recorded beat may be moved to any key. */ any: Boolean = false, deep: Float = 0f): DjPadSound {
        val dur = r.x.size / 2f / R; val mini = DjInfo(dur, r.bpm, 1f, true, r.grid, Math.floorMod(r.line, 4), 0, r.key, -12f, 0f, dur, 0f, dur, 0f, 0.5f, ByteArray(0)); val round = p.play != DjPad.ONCE
        val own = r.beats / (mini.secAt((r.line + r.beats).toDouble()) - mini.secAt(r.line.toDouble())); var tempo = if (host != null) DjInfo.tempoRatio(own, hostRate) else 1.0
        // A shout that would have to be pulled far out of shape stays as it is and only starts on the beat. A longer
        // piece would run away from the beat like that: it always takes the song's tempo.
        if (!round && r.beats <= 4 && abs(tempo - 1) > 0.18) tempo = 1.0
        val shift = if (host == null || r.key < 0 || p.kind == DjPad.DRUMS) 0 else if (any) (-5..6).minBy { s -> DjInfo.keyDistance(host.key, if (r.key >= 12) 12 + Math.floorMod(r.key - 12 + s, 12) else Math.floorMod(r.key + s, 12)) + abs(s) * 0.03f } else DjPeaks.shift(host.key, r.key).first; val c = DjPeaks.make(mini, r.line, 0.0, FloatArray(r.x.size) { r.x[it] / 32767f }, shift, tempo, r.beats)
        val y = FloatArray((c.pcm.total * 2).toInt()); c.pcm.read(0, y, y.size / 2); val rate = own * tempo; val spb = R / rate; val zero = c.info.secAt(c.line.toDouble()) * R
        var b0 = r.from; val z: FloatArray
        if (round) {
            val n = (r.beats * spb).roundToInt(); val s = (zero + b0 * spb).roundToInt(); val f = min(720, max(0, s)); z = FloatArray(n * 2)
            for (k in 0 until n) for (ch in 0..1) { var v = y.getOrElse((s + k) * 2 + ch) { 0f }; val e = k - (n - f); if (e >= 0) { val g = e / f.toFloat(); v = v * kotlin.math.sqrt(1 - g) + y.getOrElse((s - f + e) * 2 + ch) { 0f } * kotlin.math.sqrt(g) }; z[k * 2 + ch] = v }
        } else {
            val s = (zero + b0 * spb).roundToInt().coerceAtLeast(0); val n = ((r.to - r.from) * spb).roundToInt().coerceIn(1, max(1, y.size / 2 - s)); z = y.copyOfRange(s * 2, (s + n) * 2)
            for (k in 0 until n) { val g = min(1f, min(k / 240f, (n - k) / 960f)); z[k * 2] *= g; z[k * 2 + 1] *= g }
        }
        if (round && p.kind != DjPad.VOICE && drums != null && hostRate > 0) { val per = DjPeaks.per(rate, hostRate); val (late, like) = DjHits.late(drums, DjHits.fold(DjHits.of(z)) { t -> (b0 + t * rate) / per }); if (like > 0.2f) b0 -= late * per }
        val loud = DjPeaks.strong(z); val made = effect(z, p.fx, spb, round) { b0 -= it }
        val db = (want + (when (p.kind) { DjPad.VOICE -> 3f; DjPad.MUSIC -> -1f; DjPad.LOW -> -3f; else -> 0f }) - 20 * log10(loud)).coerceIn(-20f, 14f); var top = 0f; for (v in made) top = max(top, abs(v))
        val g = min(10f.pow(db / 20), 1.4f / max(0.05f, top)) * (p.level / 0.75f).pow(2)
        val scale = max(1f, top); return DjPadSound(ShortArray(made.size) { (made[it] / scale * 32767).toInt().toShort() }, rate, b0, r.beats, round, p.play, round && p.kind != DjPad.VOICE, g * scale, if (p.fx == "thin" || p.fx == "phone") 0f else deep)
    }

    /** Loop [p] for the song [host]: at its tempo, in its key. */
    fun beat(p: DjPad, host: DjInfo?, hostRate: Double, want: Float, drums: FloatArray? = null): DjPadSound {
        val h = if (host != null && hostRate > 0) hostRate else 1.9; val rate = if (h < 1.17) h * 2 else if (h > 2.8) h / 2 else h; val l = DjLoops.of(p)
        // A recorded one is fitted like a piece of a song.
        if (l.file != null) DjLoops.raw(l, p.beats)?.let { return sound(p, it, host, hostRate, want - 1, drums.takeUnless { l.sung || l.once }, true, l.deep) }
        val x = DjLoops.make(l, p.beats, rate, host?.key ?: -1); var b0 = 0.0
        if (drums != null && host != null && !l.tuned && l.id != "click") { val per = DjPeaks.per(rate, hostRate); val (late, like) = DjHits.late(drums, DjHits.fold(DjHits.of(x)) { t -> t * rate / per }); if (like > 0.3f) b0 -= (late * per).coerceIn(-0.05, 0.05) }
        val y = effect(x, p.fx, R / rate, true) {}; var top = 0f; for (v in y) top = max(top, abs(v)); val scale = max(1f, top)
        return DjPadSound(ShortArray(y.size) { (y[it] / scale * 32767).toInt().toShort() }, rate, b0, p.beats, p.play != DjPad.ONCE, p.play, p.play != DjPad.ONCE, 10f.pow((want + 10) / 20).coerceIn(0.35f, 1.2f) * (p.level / 0.75f).pow(2) * scale, if (p.fx == "thin" || p.fx == "phone") 0f else l.deep)
    }

    /** Puts an effect on [x]. One that goes round ([round]) keeps its length: what rings on past its end comes in again at its beginning. */
    private fun effect(x: FloatArray, fx: String, spb: Double, round: Boolean, /** It starts this many beats earlier now. */ earlier: (Double) -> Unit): FloatArray {
        val n = x.size / 2
        fun tail(sec: Double) = if (round) x.copyOf() else x.copyOf(x.size + (sec * R).toInt() * 2)
        return when (fx) {
            "echo" -> { val d = (spb / 2).roundToInt(); val y = tail(5 * d / R.toDouble()); val m = y.size / 2; for (e in 1..5) { val g = 0.55f.pow(e); for (k in 0 until n) { val q = if (round) (k + e * d) % n else k + e * d; if (q < m) { val o = if (e % 2 == 1) 1 else 0; y[q * 2 + o] += x[k * 2 + o] * g; y[q * 2 + 1 - o] += x[k * 2 + 1 - o] * g * 0.6f } } }; y }
            "space" -> {
                val y = tail(1.8); val m = y.size / 2; val lens = intArrayOf(1557, 1617, 1491, 1422, 1277, 1356)
                for (ch in 0..1) { val b = Array(6) { FloatArray(lens[it] + ch * 23) }; val at = IntArray(6); val lp = FloatArray(6); val ap = FloatArray(556 + ch * 23); var ai = 0
                    // Twice round, so the room is already ringing when a loop begins.
                    for (go in 0 until (if (round) 2 else 1)) for (k in 0 until m) { val v = (if (k < n) x[k * 2 + ch] else 0f) * 0.12f; var o = 0f
                        for (j in 0..5) { val q = b[j][at[j]]; lp[j] = q * 0.75f + lp[j] * 0.25f; b[j][at[j]] = v + lp[j] * 0.86f; if (++at[j] == b[j].size) at[j] = 0; o += q }
                        val z = ap[ai]; val w = o + z * 0.5f; ap[ai] = w; o = z - w * 0.5f; if (++ai == ap.size) ai = 0; if (go == (if (round) 1 else 0)) y[k * 2 + ch] = (if (k < n) x[k * 2 + ch] * 0.8f else 0f) + o * 0.9f } }
                y
            }
            "stutter" -> {
                val s = min((spb / 4).roundToInt(), n); fun slice(y: FloatArray, at: Int, from: Int) { for (k in 0 until s) { val q = at + k; if (q >= y.size / 2 || from + k >= n) break; val g = min(1f, min(k / 96f, (s - k) / 240f)); y[q * 2] = x[(from + k) * 2] * g; y[q * 2 + 1] = x[(from + k) * 2 + 1] * g } }
                if (round) { val y = x.copyOf(); val a = max(0, n - 4 * s); for (j in 0..3) slice(y, a + j * s, a); y }
                else { val y = FloatArray(x.size + 4 * s * 2); x.copyInto(y, 4 * s * 2); for (j in 0..3) slice(y, j * s, min(480, n - 1)); earlier(4 * s / spb); y }
            }
            "reverse" -> FloatArray(x.size) { k -> x[(n - 1 - k / 2) * 2 + k % 2] }
            "phone" -> filter(filter(x, 520.0, true, round), 2600.0, false, round).also { y -> for (k in y.indices) y[k] = tanh(y[k] * 3.2f) * 0.62f }
            "thin" -> filter(x, 210.0, true, round)
            else -> x
        }
    }
    /** Two poles, twice. */
    private fun filter(x: FloatArray, hz: Double, high: Boolean, round: Boolean): FloatArray {
        var y = x.copyOf(); val g = kotlin.math.tan(PI * hz / R); val k = 1.414; val a1 = 1 / (1 + g * (g + k)); val a2 = g * a1; val a3 = g * a2
        repeat(2) { val o = FloatArray(y.size); for (ch in 0..1) { var s1 = 0.0; var s2 = 0.0; for (go in 0 until (if (round) 2 else 1)) { var q = ch; while (q < y.size) { val v = y[q].toDouble(); val v3 = v - s2; val v1 = a1 * s1 + a2 * v3; val v2 = s2 + a2 * s1 + a3 * v3; s1 = 2 * v1 - s1; s2 = 2 * v2 - s2; o[q] = (if (high) v - k * v1 - v2 else v2).toFloat(); q += 2 } } }; y = o }
        return y
    }
}

/** Plays the pads over the mix, in time with the song. Everything here belongs to the sound thread except [ready], [on] and [part]. */
class DjPadPlayer {
    companion object { const val PADS = 24; /** One more, to listen to a piece before it is kept. */ const val TRY = 24 }
    val ready = AtomicReferenceArray<DjPadSound?>(PADS + 1)
    /** 0 = still, 1 = waits for the beat, 2 = sounds. */
    val on = IntArray(PADS + 1)
    /** How far each one is, 0..1. */
    val part = FloatArray(PADS + 1)
    @Volatile var busy = false; private set
    /** How far the last pad was from the beat, in beats. */
    @Volatile var off = 0.0; private set

    private class Voice(val s: DjPadSound, val host: DjDeck?, var pos: Double, var wait: Int, val per: Double, val hb: Double, val cb: Double) { var g = 0f; var to = 1f; var up = 1f / 144; /** The song was held: find the place in the bar again. */ var lost = false }
    /** The decks, so a loop can go on over the next song. */
    var decks: Array<DjDeck> = emptyArray()
    /** How far the songs' own bass goes down now, 0..1. */
    @Volatile var deep = 0f; private set
    // The time the beats keep among themselves while no song plays: beats gone by, and beats a second. The first one sets it.
    private var gone = 0.0; private var pace = 0.0
    private fun alone() = pace > 0 && voices.any { it != null && it.host == null && it.s.round && it.s.rate > 0 && it.to != 0f }
    private fun fold(x: Double) = if (x < 0.71) 0.5 else if (x > 1.41) 2.0 else 1.0
    private val voices = arrayOfNulls<Voice>(PADS + 1); private val leaving = ArrayList<Voice>()

    private fun leave(k: Int, frames: Int) { voices[k]?.let { it.to = 0f; it.up = 1f / frames; if (it.wait == 0) leaving += it }; voices[k] = null; on[k] = 0 }
    fun up(k: Int) { if (voices[k]?.s?.play == DjPad.HELD) leave(k, 960) }
    fun off(k: Int) = leave(k, 960)
    fun stop() { for (k in voices.indices) leave(k, 960) }
    /** One stroke at once, over everything else. */
    fun strike(s: DjPadSound) { leaving += Voice(s, null, 0.0, 0, 1.0, 0.0, 0.0); busy = true }
    fun down(k: Int, d: DjDeck?) {
        val s = ready.get(k) ?: return; val was = voices[k]; if (was != null) { val long = s.play == DjPad.ONCE && s.frames > 3 * DjEngine.RATE; leave(k, if (long) 960 else 240); if (s.play == DjPad.ROUND || long) return }
        val i = d?.info; val h = d?.takeIf { it.playing && !it.held && i?.sure == true && s.rate > 0 }
        if ((h == null || i == null) && !(s.rate > 0 && alone())) { if (s.round && s.rate > 0) { pace = s.rate; gone = s.b0 }; voices[k] = Voice(s, null, 0.0, 0, 1.0, 0.0, 0.0); busy = true; return }
        val c = h?.clock ?: gone; val rate = h?.rate ?: pace; val per = fold(s.rate / rate)
        if (s.along) voices[k] = along(s, h, c)
        else {
            // Its beat on our beat. A little too late is still in time: then its first instant is left out.
            val step = if (s.beats >= 4) 1.0 else 0.5; val lead = s.b0 / per; val t = ceil((c - 0.16 - lead) / step) * step + lead; val late = c - t
            voices[k] = if (late > 0) Voice(s, h, late * per / s.rate * DjEngine.RATE, 0, per, c, s.b0 + late * per) else Voice(s, h, 0.0, (-late / rate * DjEngine.RATE).toInt(), per, t, s.b0)
        }
        busy = true
    }

    /** [s] at the place where it would be now if it had run since the first bar: the song [h] (null = the beats' own time) is at beat [c]. */
    private fun along(s: DjPadSound, h: DjDeck?, c: Double): Voice { val per = fold(s.rate / (h?.rate ?: pace)); val b = (c - (h?.info?.bar ?: 0)) * per; val m = b - kotlin.math.floor((b - s.b0) / s.beats) * s.beats; return Voice(s, h, (m - s.b0) / s.rate * DjEngine.RATE, 0, per, c, m) }
    /** A loop stays when its song ends or is changed: it goes on over the next one, and changes to the sound made for that as soon as it is there. */
    private fun follow(k: Int, n: Int) {
        val v = voices[k] ?: return; if (!v.s.round || v.to == 0f) return
        fun ok(d: DjDeck) = d.playing && !d.held && d.info?.sure == true && d.rate > 0
        val h = v.host
        // It was there before the song: as soon as one plays it falls in with its bars.
        if (h == null) {
            val d = decks.firstOrNull(::ok); val s = ready.get(k)?.takeIf { it.round && it.rate > 0 } ?: v.s; if (s.rate <= 0 || d == null && (s === v.s || !s.along)) return
            if (d == null) pace = s.rate / fold(s.rate / pace) // made for another tempo meanwhile: all go at that
            leave(k, 960); voices[k] = along(s, d, if (d == null) gone else d.clock - d.rate * n / DjEngine.RATE).also { it.up = 1f / 960 }; return
        }
        if (!v.s.along) return
        if (h.held) { v.lost = true; return }
        val s = ready.get(k)?.takeIf { it.along && it.round && it.rate > 0 } ?: v.s; val d = if (ok(h)) h else decks.firstOrNull { it !== h && ok(it) } ?: return
        if (s === v.s && d === h && !v.lost) return
        leave(k, 960); voices[k] = along(s, d, d.clock - d.rate * n / DjEngine.RATE).also { it.up = 1f / 960 }
    }

    fun mix(l: FloatArray, r: FloatArray, n: Int) {
        if (!busy) { deep = 0f; return }
        for (k in voices.indices) follow(k, n)
        deep = voices.maxOf { if (it != null && it.wait == 0) it.s.deep else 0f }
        for (k in voices.indices) { val v = voices[k]
            if (v != null) { if (!play(v, l, r, n)) voices[k] = null }; val w = voices[k]; on[k] = if (w == null) 0 else if (w.wait > 0) 1 else 2; part[k] = if (w == null) 0f else (w.pos / w.s.frames).toFloat() }
        leaving.removeAll { !play(it, l, r, n) }; gone += pace * n / DjEngine.RATE; busy = leaving.isNotEmpty() || voices.any { it != null }
    }
    private fun play(v: Voice, l: FloatArray, r: FloatArray, n: Int): Boolean {
        val s = v.s; val h = v.host; var a = 0; if (v.wait > 0) { if (h != null && !h.playing) return false; if (v.wait >= n) { v.wait -= n; return true }; a = v.wait; v.wait = 0 }
        var step = 1.0
        if (h != null) {
            // The song stopped or is being scratched: a loop goes with it, a shout is finished.
            if (h.held && s.along && h.playing) step = 1.0
            else if (!h.playing || h.held) { if (s.round) { v.to = 0f; v.up = 1f / 960 } }
            else if (h.rate > 0) { /* The song has already moved on by these n frames. */ val beat = s.b0 + (v.pos + n - a) * s.rate / DjEngine.RATE; val e = ((h.clock - v.hb) * v.per - (beat - v.cb)).let { it - Math.rint(it) }; off = e
                // A piece that keeps its own tempo is only started on the beat.
                val go = h.rate * v.per / s.rate; if (s.round || abs(go - 1) < 0.1) step = (go + (e * 0.35).coerceIn(-0.03, 0.03)).coerceIn(0.5, 2.0) }
        }
        else if (s.round && s.rate > 0 && pace > 0) step = (pace * v.per / s.rate).coerceIn(0.5, 2.0)
        val x = s.x; val m = s.frames; val f = 1f / 32767 * s.gain
        for (i in a until n) {
            if (v.pos >= m) { if (!s.round) return false; v.pos -= m }
            if (v.g != v.to) { v.g = if (v.g < v.to) min(v.to, v.g + v.up) else max(v.to, v.g - v.up); if (v.g == 0f && v.to == 0f) return false }
            val p = v.pos.toInt(); val t = (v.pos - p).toFloat(); val g = v.g * f
            fun at(q: Int, ch: Int): Float { val w = if (s.round) Math.floorMod(q, m) else if (q < 0 || q >= m) return 0f else q; return x[w * 2 + ch].toFloat() }
            for (ch in 0..1) { val y1 = at(p, ch); val o = if (t == 0f) y1 else { val y0 = at(p - 1, ch); val y2 = at(p + 1, ch); val y3 = at(p + 2, ch); val c1 = 0.5f * (y2 - y0); val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3; val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2); ((c3 * t + c2) * t + c1) * t + y1 }; if (ch == 0) l[i] += o * g else r[i] += o * g }
            v.pos += step
        }
        return true
    }
}

/** The board: sixteen pads, eight on each side of the desk. They stay as they are left. */
object DjBoard {
    private const val FILE = "pads.json"
    val pads = mutableStateListOf<DjPad?>().apply { repeat(DjPadPlayer.PADS) { add(null) } }
    /** The pad that is being made or changed; -1 = none. */
    var editing by mutableIntStateOf(-1)
    /** Instead of a pad: a new track of the studio, and the bars it is for. */
    const val LANE = 100
    var laneBars = emptySet<Int>()
    /** What is being cut right now. */
    var note by mutableStateOf(""); private set
    var cutting by mutableStateOf(false); private set
    /** Ready to be played. */
    val fit = mutableStateListOf<Boolean>().apply { repeat(DjPadPlayer.PADS + 1) { add(false) } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ctx: Context; private var up = false; private var job: Job? = null
    private val made = arrayOfNulls<String>(DjPadPlayer.PADS + 1); private val raws = arrayOfNulls<Pair<Long, DjPadRaw>>(DjPadPlayer.PADS + 1)
    private var trying: DjPad? = null
    /** How the drums of the song on now sit in its bars. */
    private var struck: Pair<Long, FloatArray?>? = null
    private fun file(id: Long) = Store.file("pads/$id.pcm")
    private fun keep() { val l = pads.toList(); scope.launch(Dispatchers.IO) { Store.save(FILE, l) } }

    /** What the three banks are called; eight pads each. */
    val banks = listOf("Songs", "Beats", "Sounds")
    /** The bank that shows on each side of the desk. */
    val bank = mutableStateListOf(0, 1)
    private val beats get() = DjLoops.first.mapIndexed { n, l -> DjPad(-101L - n, l.name, kind = DjPad.BEAT, loop = l.id, play = DjPad.ROUND) }
    private val sounds get() = List(8) { DjPad(-1L - it, DjSamples.names[it], kind = DjPad.SOUND, sound = it) }

    fun init(c: Context) {
        if (up) return; up = true; ctx = c.applicationContext
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { sweep() } }
            val l = withContext(Dispatchers.IO) { if (Store.file(FILE).exists()) Store.load<List<DjPad?>>(FILE, emptyList()) else List(8) { null } + sounds }.let { l -> if (l.size == 16) l.take(8) + beats + l.drop(8) else l }
            for (k in 0 until min(l.size, pads.size)) pads[k] = l[k]?.let { if (it.kind == DjPad.BEAT && it.loop.isEmpty()) DjLoops.of(it).let { x -> it.copy(loop = x.id, name = x.name) } else it }; prepare()
        }
    }

    /** Keeps every pad fitting the song that is on. */
    private suspend fun prepare() {
        while (true) {
            delay(250); if (!Dj.watched && !Dj.active) { delay(1500); continue }
            val c = Dj.current(); val d = Dj.engine.decks[c]; val i = d.info?.takeIf { it.sure && d.loaded }; val t = Dj.tracks[c]?.id ?: 0; val want = if (d.info != null) d.trimDb + d.info!!.lufs + 2 else -12f
            // While two songs are mixed the tempo is on the move: wait.
            if (Dj.engine.progress >= 0) continue
            for (k in 0..DjPadPlayer.PADS) {
                val p = if (k == DjPadPlayer.TRY) trying else pads[k]; if (p == null) { if (made[k] != null) { made[k] = null; raws[k] = null; Dj.engine.pads.ready.set(k, null); fit[k] = false }; continue }
                val tag = if (p.kind == DjPad.SOUND) "$p" else "$p $t ${(i?.let { d.rate * 250 } ?: 0.0).roundToInt()}"; if (made[k] == tag) continue
                if (i != null && p.kind != DjPad.SOUND && p.play != DjPad.ONCE && struck?.first != t) { val tr = Dj.tracks[c]; struck = t to (if (tr == null) null else withContext(Dispatchers.IO) { runCatching { val read = Dj.reader(tr); DjPeaks.drums(i, d.beat.toInt()) { at, x, n -> read(at, x, n) } }.getOrNull() }) }
                val s = withContext(Dispatchers.Default) {
                    if (p.kind == DjPad.SOUND) DjSamples.get(p.sound).data.let { x -> DjPadSound(ShortArray(x.size) { (x[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }, 0.0, 0.0, 1, p.play != DjPad.ONCE, p.play, false, (p.level / 0.75f).pow(2) * 0.8f) }
                    else if (p.kind == DjPad.BEAT) DjPadMaker.beat(p, i, d.rate, want, struck?.takeIf { x -> x.first == t }?.second)
                    else (raws[k]?.takeIf { it.first == p.id }?.second ?: DjPadRaw.load(file(p.id))?.also { raws[k] = p.id to it })?.let { runCatching { DjPadMaker.sound(p, it, i, d.rate, want, struck?.takeIf { x -> x.first == t }?.second) }.onFailure { e -> Dj.dbg("pad ${p.name}: $e") }.getOrNull() }
                }
                made[k] = tag; Dj.engine.pads.ready.set(k, s); fit[k] = s != null
            }
        }
    }

    fun down(k: Int) {
        Dj.padsOn(); val c = Dj.current(); val p = pads.getOrNull(k)
        Dj.engine.post { val e = Dj.engine.pads; val d = Dj.engine.decks[c]; val was = e.on[k]; e.down(k, d); Dj.dbg("pad ${k + 1} pressed: ${p?.name ?: "preview"} kind ${p?.kind} play ${p?.play}, ${if (e.ready.get(k) == null) "not ready" else "ready"}, was $was, deck ${"AB"[c]} ${if (d.playing) "plays" else "stands"}") }
    }
    fun up(k: Int) = Dj.engine.post { Dj.engine.pads.up(k) }
    fun stop() = Dj.engine.post { Dj.engine.pads.stop() }

    fun clear(k: Int) { val p = pads[k] ?: return; pads[k] = null; keep(); drop(p.id) }
    private fun drop(id: Long) { if (id > 0 && pads.none { it?.id == id } && trying?.id != id) scope.launch(Dispatchers.IO) { file(id).delete() } }
    private fun put(k: Int, p: DjPad) { val was = pads[k]; pads[k] = p; keep(); if (was != null && was.id != p.id) drop(was.id) }
    // Pieces that are tracks of the studio live by themselves: a pad can be cleared, the remix keeps its sound.
    private fun laneFile(id: Long) = Store.file("lanes/$id.pcm")
    /** Cuts [p] for a track of the studio. */
    fun lane(p: DjPad, done: (DjPad) -> Unit) { work("Cutting ${p.name}…") { val n = cut(p) ?: return@work "This piece could not be cut"; val x = n.copy(id = id(), auto = false); if (!p.built) withContext(Dispatchers.IO) { val f = laneFile(x.id); f.parentFile?.mkdirs(); file(n.id).copyTo(f, true) }; if (n.id != p.id) drop(n.id); done(x); "" } }
    fun laneRaw(id: Long) = DjPadRaw.load(laneFile(id))
    /** Lets go of pieces and recordings no remix uses any more. */
    private fun sweep() { val d = Store.file("lanes").listFiles().orEmpty().toList() + Store.file("takes").listFiles().orEmpty(); if (d.isEmpty()) return; val all = Store.file("").listFiles { f -> f.name.startsWith("remix-") && f.name.endsWith(".json") }.orEmpty().joinToString("") { it.readText() }; for (f in d) if (f.nameWithoutExtension !in all && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) f.delete() }
    private var last = 0L
    private fun id(): Long { last = max(last + 1, System.currentTimeMillis()); return last }

    /** Two pads that sound the same need cutting only once. */
    private fun same(a: DjPad?, b: DjPad) = a != null && a.track == b.track && a.kind == b.kind && a.beats == b.beats && abs(a.sec - b.sec) < 0.01
    private suspend fun cut(p: DjPad): DjPad? {
        if (p.built) return p
        (listOf(trying) + pads).firstOrNull { same(it, p) && it!!.id > 0 }?.let { return p.copy(id = it.id) }
        val t = AppState.library.value.tracks.firstOrNull { it.id == p.track } ?: return null; val i = Dj.info(t) ?: return null; val q = i.beatAt(p.sec).roundToInt()
        val r = withContext(Dispatchers.IO) { val a = DjPadMaker.start(i, q); val read = Dj.reader(t)
            (if (p.kind == DjPad.ALL) { val x = FloatArray(DjStems.STEP * 2); val b = FloatArray(8192); var k = 0; while (k < DjStems.STEP) { val m = min(4096, DjStems.STEP - k); read(a + k, b, m); b.copyInto(x, k * 2, 0, m * 2); k += m }; DjPiece(a, x, x) } else (if (DjFour.ready || DjFour.has(ctx, t)) DjFour.piece(ctx, t, a, DjStems.STEP, read) else null) ?: DjPeaks.piece(ctx, a, read))?.let { DjPadMaker.cut(i, q, p.beats, p.kind, it) } } ?: return null
        val n = p.copy(id = id()); withContext(Dispatchers.IO) { r.save(file(n.id)) }; return n
    }
    /** Plays the piece once as it would sound on the pad. */
    fun listen(p: DjPad) { work("Cutting…") { val n = cut(p) ?: return@work "This piece could not be cut"; val was = trying; trying = n; if (was != null && was.id != n.id) drop(was.id); var w = 0; while ((made[DjPadPlayer.TRY]?.startsWith("$n") != true) && w++ < 40) delay(50); Dj.engine.post { Dj.engine.pads.off(DjPadPlayer.TRY) }; down(DjPadPlayer.TRY); "" } }
    /** The catalogue of beats is open. */
    var shop by mutableStateOf(false)
    /** Puts beat [l] on pad [k]. */
    fun place(k: Int, l: DjLoops.Loop) { put(k, beat(l).copy(id = -id())); Dj.dbg("pad ${k + 1}: beat ${l.id}") }
    fun beat(l: DjLoops.Loop) = DjMine.all.firstOrNull { it.loop == l.id }?.copy(id = -1000L) ?: DjPad(-1000L, l.name, kind = DjPad.BEAT, loop = l.id, play = if (l.once) DjPad.ONCE else DjPad.ROUND, beats = if (l.file != null) l.beats else min(8, l.beats))
    /** What is being listened to. */
    val heard get() = trying
    fun quiet() { Dj.engine.post { Dj.engine.pads.off(DjPadPlayer.TRY) } }
    fun save(k: Int, p: DjPad, done: () -> Unit) { work("Cutting ${p.name}…") { val n = cut(p) ?: return@work "This piece could not be cut"; put(k, n.copy(auto = false)); Dj.dbg("pad ${k + 1}: ${n.name} of ${n.title}, ${n.beats} beats from ${"%.1f".format(n.sec)} s, kind ${n.kind} play ${n.play} ${n.fx}"); done(); "" } }
    fun leave() { quiet(); val t = trying; trying = null; editing = -1; if (t != null) drop(t.id) }

    /** Fills a side of the board from the songs that go with the one on now: from each its strongest line and a loop of its music. Your own pads stay. */
    fun kit() {
        val slots = (0..7).filter { pads[it] == null || pads[it]!!.auto }; if (slots.isEmpty()) { note = "Every pad here is your own. Clear one first."; return }
        work("Looking for songs that fit…") {
            val songs = Dj.partners().take(8); if (songs.isEmpty()) return@work "No song read so far fits the one on now"; var n = 0
            for (t in songs) { if (n >= slots.size) break
                note = "Cutting ${t.title}…"; val (v, l) = Dj.cut(t) ?: continue; val i = Dj.known[t.id] ?: continue
                suspend fun add(r: DjPeaks.DjRaw, p: DjPad, to: Double) { if (n >= slots.size) return; val x = p.copy(id = id(), track = t.id, title = t.title, sec = i.secAt(r.q.toDouble()), beats = r.beats, auto = true); withContext(Dispatchers.IO) { DjPadMaker.raw(i, r.q, r.at, r.sound, r.beats, r.from, to).save(file(x.id)) }; put(slots[n++], x) }
                add(v, DjPad(0, v.words.ifEmpty { t.title }.split(" ").take(4).joinToString(" "), kind = DjPad.VOICE, play = DjPad.ONCE), v.from + v.ends.last())
                add(l.maxBy { it.score }, DjPad(0, t.title.substringBefore(" - ").split(" ").take(3).joinToString(" "), kind = DjPad.MUSIC, play = DjPad.ROUND, fx = "thin"), r8(l.maxBy { it.score }))
            }
            Dj.dbg("kit: $n pads from ${songs.size} songs"); if (n == 0) "Nothing in these songs came out clean enough" else ""
        }
    }
    private fun r8(r: DjPeaks.DjRaw) = r.beats.toDouble()
    private fun work(what: String, f: suspend () -> String) { if (job?.isActive == true) return; job = scope.launch { cutting = true; note = what; try { note = f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Dj.dbg("pads: ${e.javaClass.simpleName} ${e.message}"); note = "That did not work: ${e.message}" } finally { cutting = false }; if (note.isNotEmpty()) { delay(5000); if (!cutting) note = "" } } }
}
