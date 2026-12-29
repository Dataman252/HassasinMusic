package com.hassasin.music

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Decoded stereo sound at [DjEngine.RATE], read from any place. */
interface DjPcm {
    /** Frames decoded so far, and in the whole song. */
    val ready: Long
    val total: Long
    /** [n] stereo frames from [pos] into [dst] (left, right, left...); silence outside the song. */
    fun read(pos: Long, dst: FloatArray, n: Int)
    fun close() {}
}

/** A window of the song in memory, moved along as the deck reads. */
private class DjReader {
    private val cap = 16384
    val buf = FloatArray(cap * 2)
    var base = Long.MIN_VALUE / 2
        private set
    var pcm: DjPcm? = null
        set(v) { field = v; base = Long.MIN_VALUE / 2 }
    /** Turns what is read into a remix. */
    @Volatile var coat: DjLayer? = null; private var heard: DjLayer.Look? = null
    fun stale() { base = Long.MIN_VALUE / 2 }

    private var filledTo = 0L
    fun need(a: Long, n: Int) {
        val p = pcm ?: return
        // A window filled while the song was still being decoded is read again once more is there.
        if (a < base || a + n > base + cap || (filledTo < p.total && a + n > filledTo && p.ready > filledTo)) { base = a - 1500; filledTo = p.ready; p.read(base, buf, cap); heard = coat?.run(base, buf, cap, heard) }
    }
    fun l(i: Long) = buf[((i - base) * 2).toInt()]
    fun r(i: Long) = buf[((i - base) * 2).toInt() + 1]
}

/** One song on a deck, with everything a DJ does to it. Values are set from any thread; the sound thread reads them. */
class DjDeck(val id: Int) {
    companion object {
        // Key-locked tempo: pieces of 70 ms, joined over 12 ms where the wave fits best within 7.5 ms.
        private const val SEG = 3360
        private const val JOIN = 576
        private const val SEEK = 360
        private const val FADE = 240
        private const val TAPS = 16
        private const val PHASES = 256
        /** Windowed sinc for reading between samples (varispeed and scratching). */
        private val SINC = FloatArray((PHASES + 1) * TAPS).also { t ->
            for (p in 0..PHASES) {
                val f = p.toDouble() / PHASES; var s = 0.0
                for (k in 0 until TAPS) {
                    val x = k - TAPS / 2 + 1 - f
                    val w = if (abs(x) >= TAPS / 2) 0.0 else 0.5 + 0.5 * cos(PI * x / (TAPS / 2))
                    val v = (if (abs(x) < 1e-9) 0.95 else sin(PI * 0.95 * x) / (PI * x)) * w
                    t[p * TAPS + k] = v.toFloat(); s += v
                }
                for (k in 0 until TAPS) t[p * TAPS + k] = (t[p * TAPS + k] / s).toFloat()
            }
        }
        private val RISE = FloatArray(JOIN) { (0.5 - 0.5 * cos(PI * (it + 0.5) / JOIN)).toFloat() }
    }

    // ---- the song ----
    @Volatile var info: DjInfo? = null; private set
    @Volatile var pcm: DjPcm? = null; private set

    // ---- controls ----
    @Volatile var playing = false
    /** Speed set by the tempo slider or by sync: 1 = as recorded. */
    @Volatile var tempo = 1.0
    @Volatile var keyLock = true
    @Volatile var sync = false
    /** Set during a mix whose tempos are nearly the same: speed changes the pitch by under a fifth of a semitone, and the beats are exact. */
    var free = false
    /** Level match, in dB, set when the song is loaded. */
    @Volatile var trimDb = 0f
    @Volatile var level = 1f
    @Volatile var eqLow = 1f
    @Volatile var eqMid = 1f
    @Volatile var eqHigh = 1f
    /** -1 = only bass is left, 0 = off, 1 = only treble is left. */
    @Volatile var filter = 0f
    @Volatile var fx = "echo"
    @Volatile var fxOn = false
    @Volatile var fxAmount = 0.5f
    @Volatile var fxBeats = 0.5f
    /** Finger on the waveform: the deck follows [holdAt] (seconds) like a hand on a record. */
    @Volatile var held = false
    @Volatile var holdAt = 0.0
    /** A small push faster or slower while a finger is down. */
    @Volatile var nudge = 0.0
    @Volatile var loopOn = false
    @Volatile var loopIn = 0.0
    @Volatile var loopOut = 0.0
    /** Held roll or effect trick: the song goes on underneath, and [slip] is where it would be now. */
    @Volatile var slipping = false; private set
    @Volatile var slip = 0.0; private set
    /** 1 = the motor runs, 0 = the record has been stopped (it slows down like a turntable that lost its power). */
    var motor = 1.0
    /** A tempo left over from a mix goes back to the song's own, this much per frame. */
    var ease = 0.0
    /** Level in dB on top of the rest: a song that came in louder or softer than its own average goes back to it slowly. */
    var lift = 0f
    /** Two beats run together now: the key lock may move its pieces less. */
    var tight = false

    // ---- moved by Automix, on top of the controls ----
    var autoLevel = 1f; var autoLow = 1f; var autoMid = 1f; var autoHigh = 1f; var autoFilter = 0f; var autoEcho = 0f

    /** Where this song is sung, as far as it has been listened to. */
    @Volatile var stem: DjStem? = null
    /** Somebody sings on this beat: heard, or read from the song where that is not there yet. */
    fun singing(beat: Int): Boolean { val i = info ?: return false; return stem?.sings((i.secAt(beat - 0.1) * DjEngine.RATE).toLong(), (i.secAt(beat + 0.85) * DjEngine.RATE).toLong()) ?: i.sings(beat) }
    /** Room made in the middle for another singer, 1 = none. */
    var dip = 1f
    /** The bass makes room for a bass on the pads. */
    var room = 1f
    /** Frames it takes to go silent. */
    var soft = 240
    /** The song taken apart for a remix; null = never asked for. */
    @Volatile var layer: DjLayer? = null; private set
    internal fun wear(x: DjLayer?) { layer = x; main.coat = x; old.coat = x; main.stale(); old.stale() }
    /** The remix was written anew: what was read ahead is read again. */
    internal fun rewrite(s: DjScore?) { layer?.score = s; fresh() }
    internal fun blend(m: DjMixer) { layer?.mixer = m; fresh() }
    internal fun fresh() { main.stale(); old.stale() }
    /** Its beats were put right: everything counted by the old ones goes. */
    internal fun regrid(i: DjInfo) { info = i; wear(null) }

    // ---- state ----
    /** Where the deck is, in frames of the song. */
    @Volatile var pos = 0.0; private set
    @Volatile var speed = 1.0
    @Volatile var peak = 0f
    /** Silence before the first sample, so a mix can start in the middle of a block. */
    var delay = 0
    var correction = 0.0
    private val main = DjReader()
    private val old = DjReader()
    private var tail = 0
    private var tailPos = 0.0
    private var tailSpeed = 1.0
    private var gate = 0f
    private var hand = 0.0
    private var wasHeld = false
    // key-lock state
    private var stretching = false
    private var seg = 0L
    private var idx = 0
    private var natural = 0L
    private var nominal = 0.0

    val outL = FloatArray(DjEngine.BLOCK)
    val outR = FloatArray(DjEngine.BLOCK)
    private val eq = DjEq()
    private val sweep = DjFilter()
    internal val effects = DjEffects()

    val sec: Double get() = pos / DjEngine.RATE
    val beat: Double get() = info?.beatAt(sec) ?: 0.0
    /** The beat by the deck's clock, without the few milliseconds the key lock moves each piece: what sync steers by. */
    internal val clock: Double get() = info?.beatAt((if (slipping) slip else if (stretching) nominal + idx * speed else pos) / DjEngine.RATE) ?: 0.0
    val loaded get() = pcm != null
    /** Where the song is by its own clock: also right during a roll or a brake. In frames. */
    internal val at: Double get() = if (slipping) slip else pos

    /** Repeats [beats] beats from the last line of that size, while the song runs on underneath. Sound thread only. */
    internal fun roll(beats: Double) {
        val i = info ?: return
        if (!slipping) { slip = pos; slipping = true }
        val b = i.beatAt(at / DjEngine.RATE + 0.005); val a = floor(b / beats) * beats
        loopIn = i.secAt(a); loopOut = i.secAt(a + beats)
        loopOn = true
        // Already past a shorter loop's end (or before its start): back into it, at the same place in the beat.
        val len = loopOut - loopIn
        if (sec >= loopOut || sec < loopIn - 0.02) jump((loopIn + (at / DjEngine.RATE - loopIn).mod(len)) * DjEngine.RATE)
    }
    /** Repeats [beats] beats from beat [first] on, starting [into] beats into them; the song's own clock runs on underneath. */
    internal fun groove(first: Int, beats: Int, into: Double) {
        val i = info ?: return
        if (!slipping) { slip = if (stretching) nominal + idx * speed else pos; slipping = true }
        loopIn = i.secAt(first.toDouble()); loopOut = i.secAt(first + beats.toDouble()); loopOn = true
        jump(i.secAt(first + into.mod(beats.toDouble())) * DjEngine.RATE)
    }
    internal fun slipOn() { if (!slipping) { slip = pos; slipping = true } }
    /** Lets go: on with the song where it would have been. */
    internal fun slipOff() { if (slipping) { slipping = false; loopOn = false; motor = 1.0; jump(slip) } }
    /** Beats per second that come out now. */
    val rate: Double get() = (info?.rateAt(sec) ?: 2.0) * speed
    val silent get() = !playing && gate <= 0f

    internal fun put(i: DjInfo?, p: DjPcm?, at: Double) {
        info = i; pcm = p; main.pcm = p; old.pcm = p
        playing = false; gate = 0f; tail = 0; loopOn = false; sync = false; tempo = 1.0; speed = 1.0; held = false; free = false; delay = 0; correction = 0.0; slipping = false; motor = 1.0; ease = 0.0; lift = 0f
        resetAuto(); eq.reset(); sweep.reset(); wear(null); stem = null; dip = 1f; soft = 240
        pos = at * DjEngine.RATE; stretching = false
    }

    fun resetAuto() { tight = false; autoLevel = 1f; autoLow = 1f; autoMid = 1f; autoHigh = 1f; autoFilter = 0f; autoEcho = 0f }

    /** Moves to another place; the old sound fades out over 5 ms while the new one comes in, so there is no click. */
    internal fun jump(to: Double) {
        if (gate > 0f) { tail = FADE; tailPos = pos; tailSpeed = speed }
        pos = to; stretching = false
    }

    private fun loopBack(len: Double) {
        tail = FADE; tailPos = pos; tailSpeed = speed
        if (stretching) { val d = len.roundToInt().toLong(); seg -= d; natural -= d; nominal -= len; pos = (seg + idx).toDouble() } else pos -= len
    }

    /** Fills [outL]/[outR] with [n] frames of the bare song. */
    internal fun fill(n: Int) {
        val p = pcm
        if (p == null || (!playing && gate <= 0f && !held)) { outL.fill(0f, 0, n); outR.fill(0f, 0, n); hand = 0.0; return }
        var s = 0
        while (delay > 0 && s < n) { outL[s] = 0f; outR[s] = 0f; delay--; s++ }
        val on = playing || held
        if (held) {
            // The record under a hand: it moves towards the finger, with a little weight.
            val want = ((holdAt * DjEngine.RATE - pos) / (DjEngine.BLOCK * 3)).coerceIn(-12.0, 12.0)
            if (!wasHeld) hand = speed
            hand += (want - hand) * 0.35
        }
        wasHeld = held
        val own = (tempo * (1 + correction) + nudge).coerceIn(0.25, 4.0)
        val v0 = if (held) hand else if (motor < 1) own * motor else own
        val from = if (held) speed else speed + (v0 - speed) * 0.5
        speed = if (held) v0 else from
        if (slipping) slip += n * own
        val stretch = keyLock && !free && !held && motor >= 1 && abs(speed - 1.0) < 0.6
        if (stretch && !stretching) { seg = pos.roundToInt().toLong() - JOIN; idx = JOIN; natural = seg; nominal = seg.toDouble(); stretching = true }
        if (!stretch && stretching) stretching = false
        val v = speed; val lo = loopIn * DjEngine.RATE; val hi = loopOut * DjEngine.RATE; val looping = loopOn && hi - lo > 200
        val up = 1f / 240; val down = 1f / soft
        while (s < n) {
            var l: Float; var r: Float
            if (stretching) {
                if (idx >= SEG - JOIN) next(v)
                main.need(min(seg, natural) - 1, SEG + SEEK * 2 + 2)
                val i = seg + idx
                l = main.l(i); r = main.r(i)
                if (idx < JOIN) { val g = RISE[idx]; val k = natural + idx; l = l * g + main.l(k) * (1 - g); r = r * g + main.r(k) * (1 - g) }
                idx++; pos = (seg + idx).toDouble()
            } else {
                val b = floor(pos); val i = b.toLong() - TAPS / 2 + 1
                main.need(i, TAPS)
                val f = (pos - b) * PHASES; val ph = f.toInt(); val fr = (f - ph).toFloat(); val t = ph * TAPS
                var a = 0f; var c = 0f; val o = ((i - main.base) * 2).toInt(); val m = main.buf
                for (k in 0 until TAPS) { val w = SINC[t + k] + (SINC[t + TAPS + k] - SINC[t + k]) * fr; a += m[o + 2 * k] * w; c += m[o + 2 * k + 1] * w }
                l = a; r = c; pos += v
            }
            if (tail > 0) {
                val g = tail.toFloat() / FADE; val b = floor(tailPos); val i = b.toLong(); val f = (tailPos - b).toFloat()
                old.need(i, 2)
                l = l * (1 - g) + (old.l(i) * (1 - f) + old.l(i + 1) * f) * g
                r = r * (1 - g) + (old.r(i) * (1 - f) + old.r(i + 1) * f) * g
                tail--; tailPos += tailSpeed
            }
            if (looping && !held && pos >= hi && pos < hi + 4800) loopBack(hi - lo)
            gate = if (on) min(1f, gate + up) else max(0f, gate - down)
            outL[s] = l * gate; outR[s] = r * gate
            s++
        }
    }

    /** The next key-locked piece: where it should be by the clock, moved a little to where the wave continues best. */
    private fun next(v: Double) {
        val adv = SEG - JOIN
        natural = seg + adv
        nominal += adv * v
        val aim = nominal.roundToInt().toLong()
        if (abs(aim - natural) > 20000) { seg = aim; idx = 0; return }
        val lo = min(aim - SEEK, natural)
        main.need(lo - 1, (max(aim + SEEK, natural) - lo).toInt() + SEG + 2)
        // At normal speed the natural continuation is within reach: nothing is cut and the sound is untouched.
        if (abs(v - 1) < 1e-5 && abs(natural - aim) <= 2) { seg = natural; idx = 0; return }
        var best = 0; var bv = -1e30
        val m0 = main.buf; val na = ((natural - main.base) * 2).toInt(); val ai = ((aim - main.base) * 2).toInt()
        fun match(d: Int, step: Int): Double {
            var xy = 0f; var yy = 1e-9f; var k = 0; val o = ai + d * 2
            while (k < JOIN) { val a = m0[na + 2 * k] + m0[na + 2 * k + 1]; val b = m0[o + 2 * k] + m0[o + 2 * k + 1]; xy += a * b; yy += b * b; k += step }
            // A light pull to the exact place keeps the beat tight.
            return xy / sqrt(yy.toDouble()) * (1 - (if (tight) 0.9 else 0.3) * abs(d) / SEEK)
        }
        var d = -SEEK
        while (d <= SEEK) { val m = match(d, 6); if (m > bv) { bv = m; best = d }; d += 6 }
        val c = best; bv = -1e30
        for (e in max(-SEEK, c - 6)..min(SEEK, c + 6)) { val m = match(e, 2); if (m > bv) { bv = m; best = e } }
        seg = aim + best; idx = 0
    }

    /** EQ, filter, effects and level; [side] is the crossfader's share for this deck. */
    internal fun process(n: Int, side: Float) {
        eq.run(outL, outR, n, eqLow * autoLow * room, eqMid * autoMid * dip, eqHigh * autoHigh)
        sweep.run(outL, outR, n, (filter + autoFilter).coerceIn(-1f, 1f))
        if (lift != 0f && autoLevel == 1f && playing) { val d = 0.25f * n / DjEngine.RATE; lift = if (abs(lift) <= d) 0f else if (lift > 0) lift - d else lift + d }
        val g = 10f.pow((trimDb + lift) / 20) * level * autoLevel * side
        val beatFrames = DjEngine.RATE / rate.coerceIn(0.5, 6.0)
        effects.run(outL, outR, n, g, this, beatFrames)
        var p = 0f
        for (i in 0 until n) { val a = abs(outL[i]); if (a > p) p = a; val b = abs(outR[i]); if (b > p) p = b }
        peak = max(p, peak * 0.9f)
    }
}

/** Three-band DJ equalizer: each band goes from silent (0) through flat (1) to +6 dB (2). */
private class DjEq {
    private class Bq(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        private val z = DoubleArray(4)
        fun run(x: Double, c: Int): Double { val y = b0 * x + z[c]; z[c] = b1 * x - a1 * y + z[c + 2]; z[c + 2] = b2 * x - a2 * y; return y }
        fun reset() = z.fill(0.0)
    }
    private fun make(hz: Double, type: Int): Bq {
        val w = 2 * PI * hz / DjEngine.RATE; val c = cos(w); val al = sin(w) / sqrt(2.0); val a = 1 + al
        return when (type) {
            0 -> Bq((1 - c) / 2 / a, (1 - c) / a, (1 - c) / 2 / a, -2 * c / a, (1 - al) / a)
            1 -> Bq((1 + c) / 2 / a, -(1 + c) / a, (1 + c) / 2 / a, -2 * c / a, (1 - al) / a)
            else -> Bq((1 - al) / a, -2 * c / a, 1.0, -2 * c / a, (1 - al) / a)
        }
    }
    private val l1 = make(220.0, 0); private val l2 = make(220.0, 0); private val h1 = make(220.0, 1); private val h2 = make(220.0, 1)
    private val m1 = make(2800.0, 0); private val m2 = make(2800.0, 0); private val t1 = make(2800.0, 1); private val t2 = make(2800.0, 1)
    private val ap = make(2800.0, 2)
    private var gl = 1f; private var gm = 1f; private var gh = 1f
    /** 0 = the song passes untouched (all bands flat), 1 = through the bands. */
    private var wet = 0f
    fun reset() { for (b in listOf(l1, l2, h1, h2, m1, m2, t1, t2, ap)) b.reset() }

    fun run(l: FloatArray, r: FloatArray, n: Int, low: Float, mid: Float, high: Float) {
        val flat = low == 1f && mid == 1f && high == 1f && gl == 1f && gm == 1f && gh == 1f
        if (flat && wet == 0f) return
        if (wet == 0f) reset()
        val dw = if (flat) -1f / 1024 else 1f / 1024
        val dl = (low - gl) / n; val dm = (mid - gm) / n; val dh = (high - gh) / n
        for (i in 0 until n) {
            gl += dl; gm += dm; gh += dh; wet = (wet + dw).coerceIn(0f, 1f)
            for (c in 0..1) {
                val x = (if (c == 0) l[i] else r[i]).toDouble()
                val lo = ap.run(l2.run(l1.run(x, c), c), c)
                val rest = h2.run(h1.run(x, c), c)
                val mi = m2.run(m1.run(rest, c), c); val hi = t2.run(t1.run(rest, c), c)
                val y = (x + (lo * gl + mi * gm + hi * gh - x) * wet).toFloat()
                if (c == 0) l[i] = y else r[i] = y
            }
        }
        gl = low; gm = mid; gh = high
    }
}

/** The one-knob filter: left closes the top, right removes the bottom. */
private class DjFilter {
    private val s = DoubleArray(4)
    private var k = 0f
    fun reset() = s.fill(0.0)
    fun run(l: FloatArray, r: FloatArray, n: Int, want: Float) {
        var i = 0
        while (i < n) {
            k += (want - k) * 0.25f
            if (abs(want) < 0.005f && abs(k) < 0.01f) { k = 0f; if (s[0] != 0.0) reset(); return }
            val a = abs(k).toDouble(); val wet = min(1.0, a / 0.05)
            val hz = if (k < 0) 20000 * (90.0 / 20000).pow(a) else 20 * (7000.0 / 20).pow(a)
            val g = tan(PI * min(hz, 21000.0) / DjEngine.RATE); val q = 1 / 1.1; val d = 1 / (1 + g * (g + q))
            val e = min(n, i + 32)
            while (i < e) {
                for (c in 0..1) {
                    val x = (if (c == 0) l[i] else r[i]).toDouble()
                    val v3 = x - s[c + 2]; val v1 = d * (s[c] + g * v3); val v2 = s[c + 2] + g * v1
                    s[c] = 2 * v1 - s[c]; s[c + 2] = 2 * v2 - s[c + 2]
                    val y = if (k < 0) v2 else x - q * v1 - v2
                    val o = (x + (y - x) * wet).toFloat()
                    if (c == 0) l[i] = o else r[i] = o
                }
                i++
            }
        }
    }
}

/** Echo, reverb, flanger and gate, all in time with the beat. The echo and reverb ring on after the deck is faded out. */
internal class DjEffects {
    private val size = 1 shl 17 // 2.7 s
    private val el = FloatArray(size); private val er = FloatArray(size); private var w = 0
    private var send = 0f; private var g = 0f; private var time = 24000.0; private var energy = 0f
    private val lens = intArrayOf(1553, 1867, 2131, 2473)
    private val rv = Array(4) { FloatArray(lens[it]) }; private val ri = IntArray(4); private val rl = FloatArray(4)
    private var rs = 0f; private var fl = 0f; private var ga = 0f; private var gg = 1f; private var lfo = 0.0; private var idle = true

    fun run(l: FloatArray, r: FloatArray, n: Int, gain: Float, d: DjDeck, beat: Double) {
        val on = d.fxOn && d.info != null; val am = d.fxAmount
        val echo = max(if (on && d.fx == "echo") am else 0f, d.autoEcho); val rev = if (on && d.fx == "reverb") am else 0f
        val fla = if (on && d.fx == "flanger") am else 0f; val gat = if (on && d.fx == "gate") am else 0f
        val et = (beat * (if (d.autoEcho > 0) 0.5 else d.fxBeats.toDouble())).coerceIn(480.0, size - 4800.0)
        if (abs(et - time) > 40) time = et
        if (echo == 0f && rev == 0f && fla == 0f && gat == 0f && send < 1e-4f && rs < 1e-4f && fl < 1e-3f && ga < 1e-3f && energy < 1e-4f && rl[0] == 0f) {
            // Nothing on and nothing ringing: only the level.
            if (!idle) { idle = true; el.fill(0f); er.fill(0f); send = 0f; rs = 0f; fl = 0f; ga = 0f }
            for (k in 0 until n) { g += (gain - g) * 0.006f; l[k] *= g; r[k] *= g }
            return
        }
        idle = false
        val beatPos = d.beat; val perFrame = 1.0 / beat
        var i = 0
        while (i < n) {
            send += (echo - send) * 0.002f; rs += (rev - rs) * 0.002f; fl += (fla - fl) * 0.002f; ga += (gat - ga) * 0.004f; g += (gain - g) * 0.006f
            var x = l[i]; var y = r[i]
            if (fl > 0.001f) {
                // 1 to 7 ms, one sweep every 8 beats; it shares the echo's memory, so it reads the dry sound written below.
                lfo = (beatPos + i * perFrame) / 8
                val dt = 48 + 290 * (0.5 - 0.5 * cos(2 * PI * lfo)); val a = floor(dt).toInt(); val f = (dt - a).toFloat()
                val p = (w - a + size) and (size - 1); val q = (p - 1 + size) and (size - 1)
                x += (el[p] * (1 - f) + el[q] * f) * fl * 0.8f; y += (er[p] * (1 - f) + er[q] * f) * fl * 0.8f
            }
            if (ga > 0.001f) {
                val ph = (beatPos + i * perFrame) / d.fxBeats; val open = if (ph - floor(ph) < 0.5) 1f else 0f
                gg += (open - gg) * 0.01f; val k = 1 - ga * (1 - gg); x *= k; y *= k
            }
            x *= g; y *= g
            val p = (w - time.toInt() + size) and (size - 1)
            val a = el[p]; val b = er[p]
            if (fl > 0.001f) { el[w] = l[i]; er[w] = r[i] }
            else { val fb = 0.35f + 0.35f * send; el[w] = x * send + b * fb * (if (send > 0.001f || energy > 1e-5f) 1f else 0f); er[w] = y * send + a * fb * (if (send > 0.001f || energy > 1e-5f) 1f else 0f) }
            w = (w + 1) and (size - 1)
            energy = max(energy * 0.99999f, abs(a) + abs(b))
            if (fl <= 0.001f) { x += a * 0.8f; y += b * 0.8f }
            if (rs > 0.0005f || rl[0] != 0f) {
                val m = (x + y) * 0.5f * rs; var sum = 0f
                val o = mixed
                for (k in 0..3) { val v = rv[k][ri[k]]; rl[k] += (v - rl[k]) * 0.45f; o[k] = rl[k]; sum += rl[k] }
                for (k in 0..3) { rv[k][ri[k]] = m + (o[k] - sum * 0.5f) * 0.86f; if (++ri[k] == lens[k]) ri[k] = 0 }
                x += (o[0] + o[2]) * 0.9f; y += (o[1] + o[3]) * 0.9f
                if (rs <= 0.0005f && abs(sum) < 1e-5f) { rl.fill(0f); for (k in 0..3) rv[k].fill(0f) }
            }
            l[i] = x; r[i] = y
            i++
        }
    }
    private val mixed = FloatArray(4)
}

/** How one song goes into the next. */
enum class DjStyle(val label: String) {
    BLEND("Beat-matched blend"), FILTER("Filter mix"), CLIMB("Tempo climb"), BREAK("Breakdown mix"), DROP("Drop swap"), BRIDGE("Beat bridge"),
    ECHO("Echo out"), WORD("Word play"), CUT("Straight change"), GAP("Echo and a beat of silence"), ROLL("Loop roll"), BRAKE("Power cut"), FADE("Crossfade");
    /** The next song starts when this one has gone, on the beat. */
    val cut get() = this == ECHO || this == WORD || this == CUT || this == GAP || this == ROLL || this == BRAKE
    /** Showy: good now and then, tiring all the time. */
    val trick get() = this == DROP || this == ROLL || this == BRAKE
}

/** One planned mix: where it starts in the playing song, where the next song starts, how long and how. Seconds and beats of each song. */
data class DjMix(
    val style: DjStyle, val startA: Double, val startB: Double, val beats: Int, val seconds: Double, val why: String,
    /** When the next song is fully there (0..1 of the mix): the bass changes over and the old song leaves then, not before. */
    val swap: Float = 0.5f,
    /** Both songs run on one beat. */
    val together: Boolean = style == DjStyle.BLEND || style == DjStyle.FILTER || style == DjStyle.CLIMB || style == DjStyle.DROP,
    /** The playing song moves to [meet] times its speed over the [ramp] beats before the mix; the next one goes back to its own over [ease] beats after it. */
    val ramp: Int = 0, val meet: Double = 1.0, val ease: Int = 0,
    /** Where in the mix (0..1) the next singer comes in while the old one still sings: the old one makes room there. -1 = they don't meet. */
    val duck: Float = -1f,
    /** A rising sound into the drop. */
    val riser: Boolean = false,
    /** The next song's beat goes round here, [loopLen] beats from this beat on, until the bass changes over. -1 = it simply plays. */
    val loopB: Int = -1, val loopLen: Int = 16,
    /** After the bass has changed over, this song's beat goes round here (8 beats from this beat on) under the new one. -1 = it plays on. */
    val loopA: Int = -1,
    /** How much of the middle, where voices and tunes are, each keeps while the other one leads. */
    val midB: Float = 0.6f, val midA: Float = 0.4f,
    /** The next song starts this many dB louder or softer, so it is as loud as this one at the change. */
    val lift: Float = 0f,
    /** A drum beat of our own runs under the mix, this loud. */
    val box: Float = 0f,
    /** Where the next song goes on after the change, in its own seconds. */
    val into: Double = startB,
    /** Word play: the second singer begins this much of a beat after the change of the beats. */
    val late: Float = 0f,
) {
    /** The next song starts when this one has gone, on the beat. */
    val cut get() = style.cut && !together
}

/** What the planner may do, and what it did last (newest last). */
class DjTaste(
    val length: Int = 0,
    /** Play only the best part of each song, about [partSec]. */
    val part: Boolean = false, val partSec: Double = 75.0,
    /** Bring the next song in where it is as strong as this one, not at its quiet beginning. */
    val energy: Boolean = true,
    /** Keep two singers from singing over each other. */
    val voices: Boolean = true,
    /** 0 = no tricks, 1 = now and then, 2 = often. */
    val tricks: Int = 0,
    val recent: List<DjStyle> = emptyList(),
    /** A drum beat may carry one song over to the next. */
    val bridge: Boolean = true,
    /** For tests: this kind of mix, whatever it costs. */
    val only: DjStyle? = null,
)

/** What the set asks of the next song. [want] is a place among your songs from calmest (0) to wildest (1), null = like the one before. */
class DjWish(val want: Float? = null, val rank: (Float) -> Float = { it }, /** 1 = building up, -1 = calming down. */ val way: Int = 0, val lift: Boolean = false)

/** The shape of a party: how strong the songs should be from the first to the last. */
object DjArc {
    class Stage(val name: String, val from: Float, val to: Float)
    val stages = listOf(Stage("Warm-up", 0f, 0.2f), Stage("Build", 0.2f, 0.5f), Stage("Peak", 0.5f, 0.75f), Stage("Breather", 0.75f, 0.85f), Stage("Close", 0.85f, 1f))
    private val curve = listOf(0f to 0.15f, 0.2f to 0.38f, 0.5f to 0.78f, 0.57f to 0.95f, 0.73f to 0.97f, 0.78f to 0.55f, 0.84f to 0.52f, 0.88f to 0.6f, 1f to 0.3f)
    fun want(p: Float): Float { val x = p.coerceIn(0f, 1f); val k = curve.indexOfLast { it.first <= x }.coerceAtMost(curve.size - 2); val (a, u) = curve[k]; val (b, v) = curve[k + 1]; return u + (v - u) * (x - a) / (b - a) }
    fun stage(p: Float): Int = stages.indexOfLast { p >= it.from }.coerceAtLeast(0)
    /** 1 = going up, -1 = going down. */
    fun way(p: Float): Int = when (stage(p)) { 0, 1 -> 1; 2 -> 0; else -> -1 }
}

/** A good moment to change over: when, why there, and how. [beat] is null when the song has no steady beat. */
class DjSpot(val sec: Double, val beat: Int?, val why: String, val style: DjStyle, val cost: Float, /** Where the next song comes in, in its own seconds. */ val into: Double, /** Both songs sing this word here. */ val link: DjLink? = null)

/** The planner: reads both songs and decides, the way a DJ would, how to get from one to the other. */
object DjPlan {
    /** The most a song's speed may change for a beat-matched mix; working DJs rarely go further. */
    const val MAX_SHIFT = 0.05
    /** Up to here two songs meet half-way, each moving no more than about [MAX_SHIFT]. */
    const val MAX_CLIMB = 0.08

    /** One or two steps up the wheel that sound like a gear change: a whole tone up, or a semitone. */
    fun lifts(a: Int, b: Int) = (a >= 12) == (b >= 12) && Math.floorMod(DjInfo.camelotNo(b) - DjInfo.camelotNo(a), 12).let { it == 2 || it == 7 }

    /** A [cost] as people read it: 100 = made for each other. */
    fun percent(cost: Float): Int = (100 * exp(-0.55f * max(0f, cost - 0.3f))).roundToInt().coerceIn(1, 99)

    /** How well [b] follows [a]: 0 = perfect, higher = worse. */
    fun cost(a: DjInfo, b: DjInfo, w: DjWish = DjWish()): Float {
        val r = DjInfo.tempoRatio(b.rateAt(b.introEnd.toDouble()), a.rateAt(a.outroStart.toDouble()))
        val shift = abs(r - 1).toFloat()
        var t = if (!a.sure || !b.sure) 2.6f else if (shift <= MAX_SHIFT) shift * 6 else if (shift <= MAX_CLIMB) 0.45f + (shift - 0.05f) * 9 else min(1.6f + shift * 3, 2.6f)
        // Half or double time: the beats fall together, but one song walks where the other runs.
        if (a.sure && b.sure && b.bpm * r / a.bpm !in 0.71..1.41) t += 0.35f
        // Going up the tempo creeps up with it, winding down it creeps down (r > 1: the next song is the slower one).
        if (a.sure && b.sure && (w.way > 0 && r > 1.01 || w.way < 0 && r < 0.99)) t += 0.15f
        val key = if (w.lift && a.sure && b.sure && lifts(a.key, b.key)) 0.08f else DjInfo.keyDistance(a.key, b.key)
        val e = if (w.want == null) abs(a.energy - b.energy) * 1.3f else abs(w.rank(b.energy) - w.want) * 1.5f
        // Songs that feel alike belong together: a slow old film song and hard rap don't, even when the beats would fit.
        return t + key * 0.7f + e + DjSound.distance(a.sound, b.sound).let { it * 0.75f + max(0f, it - 0.4f) * 0.9f }
    }

    /**
     * [now] is where the playing song is, [entered] where it came in. [soon] = mix at the next bar.
     * Every way that is possible here is scored: two singers at once, clashing keys, a line cut in the middle and
     * the trick we did just now all cost; the cheapest wins.
     */
    fun plan(a: DjInfo, b: DjInfo, now: Double, taste: DjTaste = DjTaste(), entered: Double = 0.0, soon: Boolean = false, place: Int? = null, pace: Double = 1.0, /** The same for a song without beats, in seconds. */ at: Double? = null, /** The next song goes on from this beat. */ into: Int? = null): DjMix {
        val m = weigh(a, b, now, taste, entered, soon, place, pace, at, into).second; if (taste.length != 1) return m
        // Straight from one song to the other, on the beat and without any of both.
        if (m.style == DjStyle.FADE) return m.copy(seconds = 0.03, why = "Straight over to the next song")
        if (m.together) return sharp(a, b, m, a.beatAt(m.startA) + m.beats * m.swap, DjStyle.CUT, 0f, "Same beat: straight over on the one")
        val t = a.beatAt(m.startA) + if (m.style == DjStyle.BRIDGE) 8 else m.beats; val s = a.secAt(t - 4)
        return DjMix(DjStyle.CUT, s, m.into, 4, a.secAt(t) - s, "Straight over on the one", together = false)
    }

    /** [m] without anything heard of both songs at once: the next one runs along silently for four beats, and at beat [turn] everything changes in an instant. */
    private fun sharp(a: DjInfo, b: DjInfo, m: DjMix, turn: Double, style: DjStyle, late: Float, why: String): DjMix {
        val t = Math.rint(turn); val z = Math.rint(b.beatAt(m.into)); val r = DjInfo.tempoRatio(b.rateAt(m.into), a.rateAt(a.secAt(t))); val k = b.rateAt(m.into) * r / a.rateAt(a.secAt(t))
        val s = b.secAt(z - 4 * k); val room = s > 0.1
        return m.copy(style = style, startA = a.secAt(t - 4), startB = if (room) s else b.secAt(z), beats = 6, seconds = m.seconds * 6 / m.beats, why = why, swap = 4 / 6f, together = true, duck = -1f, riser = false,
            loopB = if (room) -1 else z.toInt(), loopLen = 4, loopA = -1, box = 0f, into = b.secAt(z), late = late)
    }

    /** From one song's sentence into the other's, on a word both sing and that is said once: nothing of the next song before it, nothing of this one after it. Where the tempos allow, the beat runs through. */
    fun word(a: DjInfo, b: DjInfo, l: DjLink, now: Double = 0.0, taste: DjTaste = DjTaste(), pace: Double = 1.0): DjMix {
        val why = if (l.mine) "Both sing “${l.word}”: the next song goes on after it" else "Both sing “${l.word}”: the next song takes over on it"
        if (fits(a, b)) { val m = plan(a, b, now, DjTaste(8, energy = taste.energy, voices = taste.voices), place = l.out, pace = pace, into = l.into); if (m.together) return sharp(a, b, m, a.beatAt(m.startA) + m.beats * m.swap, DjStyle.WORD, l.late, why) }
        // Beats that can't meet: from the end of one word straight into the other.
        val s = a.secAt(l.out - 4.0); val out = if (l.outSec.isNaN()) a.secAt(l.out.toDouble()) else l.outSec; val into = if (l.inSec.isNaN()) b.secAt(l.into.toDouble()) else l.inSec
        return DjMix(DjStyle.WORD, s, into, 4, out - s, why)
    }
    /** Close enough in tempo for both beats to run together. */
    fun fits(a: DjInfo, b: DjInfo) = a.sure && b.sure && abs(DjInfo.tempoRatio(b.rateAt(b.introEnd.toDouble()), a.rateAt(a.outroStart.toDouble())) - 1) <= MAX_CLIMB

    /** How loud [sec] seconds from [from] on really are, in dB; the deep bass counts less, as it does for the ear. Null = not decoded yet. */
    fun level(p: DjPcm, from: Double, sec: Double): Float? {
        val n = (sec * DjEngine.RATE).toInt(); val at = (from * DjEngine.RATE).toLong(); if (at < 0 || p.ready < min(at + n, p.total)) return null
        val x = FloatArray(8192); var done = 0; var s = 0.0; var hl = 0f; var hr = 0f
        while (done < n) { val c = min(4096, n - done); p.read(at + done, x, c); for (i in 0 until c) { hl += (x[i * 2] - hl) * 0.008f; hr += (x[i * 2 + 1] - hr) * 0.008f; val l = x[i * 2] - hl; val r = x[i * 2 + 1] - hr; s += l * l + r * r }; done += c }
        return 10 * kotlin.math.log10((s / n / 2).toFloat() + 1e-9f)
    }
    /** What the next song needs to be exactly as loud at the change as this one just before it. */
    fun even(a: DjInfo, pa: DjPcm, trimA: Float, b: DjInfo, pb: DjPcm, trimB: Float, m: DjMix): Float? {
        val q = a.beatAt(m.startA) + m.beats * m.swap; val z = b.beatAt(m.into)
        val t0 = a.secAt(q - 16); val t1 = b.secAt(z + 16)
        return ((level(pa, max(0.0, t0), a.secAt(q) - t0) ?: return null) + trimA - (level(pb, m.into, t1 - m.into) ?: return null) - trimB).coerceIn(-4f, 5f)
    }

    /** The best places in all of [a] to change over to [b], at most [most], in order of time. [links]: words they share. */
    fun spots(a: DjInfo, b: DjInfo, taste: DjTaste = DjTaste(), links: List<DjLink> = emptyList(), most: Int = 16): List<DjSpot> {
        val said = ArrayList<DjSpot>()
        for (l in links) { val m = word(a, b, l, taste = taste); if (said.none { abs(it.sec - m.startA) < 3 }) said += DjSpot(m.startA, null, "Both sing “${l.word}”", m.style, if (m.together) -0.16f - 0.2f * l.weight else 0f, m.into, l) }
        return (places(a, b, taste, most).filter { p -> said.none { abs(it.sec - p.sec) < 6 && it.cost < p.cost } } + said).sortedBy { it.sec }
    }
    private fun places(a: DjInfo, b: DjInfo, taste: DjTaste, most: Int): List<DjSpot> {
        if (!a.sure) {
            fun spot(s: Double, cost: Float, why: String): DjSpot { val m = plan(a, b, 0.0, taste, at = s); return DjSpot(m.startA, null, why, m.style, cost, m.startB) }
            val quiet = a.hushes.filter { it > a.start + 30 }.map { spot(it, -0.3f, "A moment of silence") }
            return (quiet + a.dips.filter { d -> quiet.none { abs(it.sec - d.first) < 18 } }.map { spot(it.first, -0.3f * it.second, "The music gets quiet") }).sortedBy { it.cost }.take(most).sortedBy { it.sec }
        }
        val at = HashMap<Int, Pair<Float, String>>()
        val from = a.beatAt(a.introEnd.toDouble()).toInt() + 32; val to = a.beatAt(a.end.toDouble()).toInt() - 12
        fun add(beat: Int, bonus: Float, why: String) { val had = at[beat]; if (beat in from..to && (had == null || had.first > bonus)) at[beat] = bonus to why }
        var k = a.bar; while (k < to) { if (a.isPhrase(k)) add(k, -0.12f, "A new part begins") else if (Math.floorMod(k - a.bar - a.phrase * 4, 16) == 0) add(k, 0f, "Half-way through a part"); k += 4 }
        for (b in a.afters) add(b, -0.28f, "The chorus is over")
        for (r in a.breaks) add(r.first, -0.24f, "The drums drop out")
        for (h in a.hushes) add(a.nearestBar(h), -0.12f, "A moment of silence")
        k = a.bar; while (k < to) { if ((k until k + 8).none { a.sings(it) } && (k - 6 until k).count { a.sings(it) } >= 3) add(k, -0.24f, "The singer pauses"); k += 4 }
        val all = at.map { (beat, v) -> val (c, m) = weigh(a, b, a.start.toDouble(), taste, 0.0, false, beat, 1.0, null); DjSpot(m.startA, beat, v.second, m.style, c + v.first, m.into) }.sortedBy { it.cost }
        val out = ArrayList<DjSpot>()
        for (s in all) { if (out.size == most) break; if (out.none { abs(it.sec - s.sec) < 7 }) out += s }
        return out.sortedBy { it.sec }
    }

    /** The beat where [b] is on after the change: at least as strong as [want], as early in the song as that is possible, at the start of a part and not in the middle of a line. */
    fun entry(b: DjInfo, want: Float, voices: Boolean = true): Int {
        val first = b.nearestBar(b.introEnd.toDouble()); val t0 = b.secAt(first.toDouble()); val end = min(t0 + 80, b.end * 0.45)
        var best = first; var low = Float.MAX_VALUE; var q = first
        while (q == first || b.secAt(q.toDouble()) < end) {
            val have = min(min(b.power(q, 4), b.power(q, 8) + 0.08f), min(b.power(q, 1), b.drums(q, 1)) + 0.12f)
            val c = max(0f, want - have) * 2.2f + ((b.secAt(q.toDouble()) - t0) / 80).toFloat() * 0.35f +
                (if (b.isPhrase(q) || q in b.drops) 0f else if (Math.floorMod(q - b.bar - b.phrase * 4, 16) == 0) 0.05f else 0.14f) + (if (voices && b.sings(q - 1) && b.sings(q)) 0.12f else 0f)
            if (c < low) { low = c; best = q }
            q += 4
        }
        return best
    }

    /** [place]: the changeover is on this beat, wherever in the song it is. [pace]: how fast the playing song runs now. */
    private fun weigh(a: DjInfo, b: DjInfo, now: Double, taste: DjTaste, entered: Double, soon: Boolean, place: Int?, pace: Double, at: Double?, into: Int? = null): Pair<Float, DjMix> {
        val part = taste.part
        val ra = pace * a.rateAt(if (place != null) a.secAt(place.toDouble()) else max(now, a.outroStart - 5.0)); val rb = b.rateAt(b.introEnd.toDouble())
        val ratio = DjInfo.tempoRatio(rb, ra); val shift = abs(ratio - 1)
        val key = DjInfo.keyDistance(a.key, b.key)
        val pct = "%.1f".format(java.util.Locale.ROOT, shift * 100)
        if (!a.sure || !b.sure) {
            val len = 6.0; val here = at ?: place?.let { a.secAt(it.toDouble()) }
            val st = if (here != null) min(max(here, now + 0.3), a.end - 2.0) else if (soon) now + 0.6 else if (part) min(max(entered + taste.partSec, now + 1), a.end - len) else max(now + 0.3, a.end - len)
            val inB = if (part) max(b.start.toDouble(), b.hook - 4.0) else if (taste.energy) max(b.start.toDouble(), b.secAt(entry(b, 0.8f, taste.voices).toDouble()) - 2.5) else max(b.start.toDouble(), b.introEnd - 6.0) // not into a long quiet intro
            return 0f to DjMix(DjStyle.FADE, st, inB, 0, min(len, max(1.5, a.end - st)), "No steady beat in ${if (!a.sure) "this song" else "the next song"}: a smooth fade")
        }
        val nowBeat = a.beatAt(now); val lastBeat = a.beatAt(a.end.toDouble())
        val first = run { var k = b.nearestBar(b.start.toDouble()); while (b.secAt(k.toDouble()) < b.start - 0.05) k += 4; k }
        // Where the next song is fully going: the mix ends up there.
        val calm = max(first, if (part) b.nearestBar(b.hook.toDouble()) else b.nearestBar(b.introEnd.toDouble()))
        val intro = calm - first; val outro = lastBeat - a.beatAt(a.outroStart.toDouble())
        val match = shift <= MAX_SHIFT + 5e-4; val climb = !match && shift <= MAX_CLIMB
        /** Beats of the next song that pass in one beat of this one: 1, or half or double time. */
        val k = rb * ratio / ra
        var beats = when { taste.length > 1 -> taste.length; key > 0.6f -> 16; max(intro.toDouble(), outro) >= 28 -> 32; else -> 16 }
        if ((soon || place != null) && taste.length == 0) beats = 16

        /** Where this song may go out for a mix of [len] beats: the best place first, then its neighbours [step] beats away. */
        fun outs(len: Int, step: Int, land: Boolean = false): List<Int> {
            if (place != null) return listOf(if (land && place - len >= nowBeat + 1) place - len else if (place >= nowBeat + 0.5) place else { var o = a.nearestBar(now); while (o < nowBeat + 1) o += 4; o })
            if (soon) { var o = a.nearestBar(now); while (o < nowBeat + 1) o += 4; return listOf(o, o + 4).filterIndexed { i, x -> i == 0 || x + len <= lastBeat } }
            val want = if (part) a.secAt(a.beatAt(entered) + taste.partSec * a.rateAt(entered)) else if (outro >= len) a.outroStart.toDouble() else a.secAt(lastBeat - len)
            var o = a.nearestBar(want, if (part) 32 else 16)
            if (o + len > lastBeat + 1) o = a.nearestBar(want, 4)
            while (o + len > lastBeat + 1) o -= 4
            val low = max(nowBeat + 1, if (part) a.beatAt(entered) + 24 else 0.0)
            while (o < low) o += 4
            return listOf(o, o - step, o + step, o - 2 * step, o + 2 * step).filterIndexed { i, x -> i == 0 || x >= low && x + len <= lastBeat + 1 }
        }
        // As strong as where this song leaves; a quiet ending doesn't count, or the room would go quiet with it.
        val full = into ?: if (part || !taste.energy) calm else max(first, entry(b, max(a.power(outs(16, 16)[0] - 16, 4), 0.8f).coerceAtMost(1f), taste.voices))
        val last = taste.recent.lastOrNull(); val before = taste.recent.getOrNull(taste.recent.size - 2)
        val since = taste.recent.size - 1 - taste.recent.indexOfLast { it.trick } // mixes since the last trick
        val trickOk = taste.tricks == 2 && (last == null || !last.trick) || taste.tricks == 1 && since >= 3
        fun habit(s: DjStyle): Float {
            var v = (if (s == last) (if (s == DjStyle.BLEND) 0.1f else 0.3f) else 0f) + (if (s == before && s != DjStyle.BLEND) 0.12f else 0f)
            if (s.trick) v -= if (taste.tricks == 2) 0.15f else if (since >= 4) 0.25f else 0f
            return v
        }
        /** Seconds in which both singers would be heard, and where in the mix the second one comes in. */
        fun clash(o: Int, st: Double, len: Int, until: Float): Pair<Float, Float> {
            if (!taste.voices) return 0f to -1f
            var n = 0; var at = -1f
            for (j in (len * 0.08f).toInt() until (len * until).toInt()) if (a.sings(o + j) && b.sings((st + j * k).toInt())) { if (at < 0) at = j.toFloat() / len; n++ }
            return (n / ra).toFloat() to at
        }
        /** The strongest stretch of [len] beats without a singer between [lo] and [hi]; [seam] is the one that runs on by itself. */
        fun beat(i: DjInfo, len: Int, lo: Int, hi: Int, seam: Int): Int? {
            var q = i.bar + Math.floorDiv(lo - i.bar + 3, 4) * 4; var best = -1; var low = 1.1f
            while (q + len <= hi) {
                val c = max(0f, 1 - i.drums(q, len / 4)) * 1.3f + max(0f, 0.9f - i.power(q, len / 4)) * 0.5f + i.sung(q, len) * 0.8f + abs(q - seam) / 64f * 0.08f - if (q == seam) 0.12f else 0f
                if (c < low) { low = c; best = q }; q += 4
            }
            return best.takeIf { it >= 0 }
        }
        /** A word cut in half costs; the end of a line is free. */
        fun midLine(o: Int) = if (taste.voices && a.sings(o - 1) && a.sings(o)) 0.22f else 0f

        var best: DjMix? = null; var low = Float.MAX_VALUE
        fun offer(cost: Float, m: () -> DjMix) { if (cost < low || taste.only != null) { val x = m(); val c = cost + if (taste.only != null && x.style != taste.only) 100f else 0f; if (c < low) { low = c; best = x } } }
        val keys = if (key <= 0.1f) "keys fit" else if (key <= 0.5f) "keys close" else "keys clash"
        val tempo = if (shift < 0.002) "Same tempo" else "Tempo $pct% apart"

        // ---- both songs on one beat ----
        if (match || climb) {
            val base = a.bar + a.phrase * 4
            val turns = when {
                place != null -> { var o = place; while (o < nowBeat + 4.5) o += 4; listOf(o) }
                soon -> { var o = a.nearestBar(now); while (o < nowBeat + 0.6) o += 4; listOf(min(o + (if (ra >= 1.75) 16 else 8), max(o + 4, a.nearestBar(a.end.toDouble()) - 4))) }
                else -> {
                    // Where this song's last strong part ends (or where its time is up): the change is heard there.
                    val want = if (part) a.beatAt(entered) + taste.partSec * a.rateAt(entered) else min(a.beatAt(a.outroStart.toDouble()), lastBeat - 8)
                    var q = base + ((want - base) / 16).roundToInt() * 16; while (q < nowBeat + 9) q += 16
                    listOf(q, q - 16, q + 16, q - 32, q + 32).filter { it >= nowBeat + 9 && it <= lastBeat - 4 && (!part || it >= a.beatAt(entered) + 24) }.ifEmpty { listOf(min(q, a.nearestBar(a.end.toDouble()) - 4)) }
                }
            }
            for (q in turns) {
                // The next song's beat runs under this one first; then the bass changes over; then this one's beat runs on under it.
                // About ten seconds in all: long enough to hear both beats lock, short enough to be one move.
                val want = if (taste.length > 1) max(4, taste.length / 2) else if (ra >= 1.75) 16 else 8
                val room = floor((q - nowBeat - 0.4) / 4).toInt() * 4
                var pre = 32; while (pre > 4 && (pre > want || pre > room)) pre /= 2
                val ramp = if (climb) min(64, ((q - pre - nowBeat - 1) / 4).toInt() * 4) else 0
                val meet = if (climb && ramp >= 16) pace / sqrt(ratio) else 1.0
                val lead = max(1, (pre * k).roundToInt())
                val s = full - lead; val plain = s >= first && b.drums(s, max(1, lead / 4)) >= 0.7f && b.drums(s, 1) >= 0.5f && b.power(s, max(1, lead / 4)) >= 0.6f
                val size = min(16, lead); val g = if (plain || lead % size != 0) null else beat(b, size, first, min(full + 48, b.beatAt(b.end.toDouble()).toInt() - 8), full - size)
                // A groove without the singer sounds better under this song than a stretch that is sung.
                val clean = if (plain && taste.voices && lead % size == 0 && b.sung(s, lead) > 0.3f) beat(b, size, first, min(full + 48, b.beatAt(b.end.toDouble()).toInt() - 8), full - size)?.takeIf { b.sung(it, size) < 0.1f && b.drums(it, size / 4) >= 0.7f } else null
                val s0 = clean ?: g ?: max(s, first)
                var post = if (taste.length > 1) max(4, taste.length / 2) else 8
                val left = floor(lastBeat - q).toInt()
                val loopA = if (a.steady && (left < post || a.drums(q, max(1, post / 4)) < 0.45f)) beat(a, 8, max(a.nearestBar(a.introEnd.toDouble()), q - 64), min(q + 16, lastBeat.toInt()), q - 8) else null
                if (loopA == null) post = min(post, max(4, left / 4 * 4))
                val len = pre + post
                val over = a.sung(q - pre, pre); val under = b.sung(s0, if (g != null || clean != null) size else lead); val after = if (loopA != null) a.sung(loopA, 8) else a.sung(q, post)
                val wild = key > 0.6f
                val midB = if (!taste.voices) 0.5f else if (wild || over > 0.1f && under > 0.12f) 0.1f else if (over > 0.1f) 0.25f else 0.4f
                val midA = if (wild || taste.voices && after > 0.05f) 0.06f else 0.2f
                val lift = if (taste.energy) (a.local(q - 16, 4) - b.local(full, 4)).coerceIn(-3f, 4f) else 0f
                // Where drums are missing on either side, or the tunes clash, a beat of our own holds it together.
                val gone = max(0f, 0.75f - b.drums(s0, max(1, size / 4))) + max(0f, 0.65f - a.drums(q - 16, 4))
                val box = if (taste.bridge && gone > 0.2f) min(0.7f, 0.3f + gone) else 0f
                val quiet = max(0f, 0.8f - a.power(q - 16, 4)) * 0.8f + (if (place == null && !soon) abs(q - turns[0]) / 16 * 0.05f else 0f)
                val thin = max(0f, 0.8f - b.drums(s0, max(1, size / 4))) * 0.4f
                for (f in listOf(false, true)) {
                    if (f && (climb || into != null)) continue
                    val style = if (climb) DjStyle.CLIMB else if (f) DjStyle.FILTER else DjStyle.BLEND
                    offer((if (f) 0.16f + key * 0.1f else max(0f, key - 0.35f) * 0.8f) + quiet + thin + midLine(q) * 0.7f + habit(style) + (if (!climb) 0f else if (ramp >= 16) 0.05f else 0.2f)) {
                        DjMix(style, a.secAt((q - pre).toDouble()), b.secAt(s0.toDouble()), len, len / (ra * meet / (if (meet == 1.0) 1.0 else pace)), (if (climb && ramp >= 16) "$tempo: they meet half-way" else tempo) + ", " + keys + ": its beat first, then the bass changes over" + (if (box > 0) ", with a drum beat to hold it together" else ""),
                            pre.toFloat() / len, ramp = if (ramp >= 16) ramp else 0, meet = meet, ease = if (shift > 0.002) 32 else 0, loopB = clean ?: g ?: -1, loopLen = size, loopA = loopA ?: -1, midB = midB, midA = midA, lift = lift, box = box, into = b.secAt(full.toDouble()))
                    }
                }
            }
            // The next song comes up thin under this one; its drop lands as this one disappears.
            if (trickOk && !climb && a.energy > 0.45f && b.energy > 0.45f) {
                val drop = b.drops.filter { it >= first + 16 * k && if (part) abs(it - full) <= 32 else it in full - 4..full + 32 }.minByOrNull { abs(it - full) }
                if (drop != null) for (o in outs(16, 8, true)) {
                    val s = drop - (16 * k).roundToInt()
                    val (sec, _) = clash(o, s.toDouble(), 16, 1f)
                    offer(0.12f + key * 0.15f + min(sec, 8f) * 0.06f + midLine(o + 16) + habit(DjStyle.DROP) + abs(o - outs(16, 8, true)[0]) / 8 * 0.03f) {
                        DjMix(DjStyle.DROP, a.secAt(o.toDouble()), b.secAt(s.toDouble()), 16, 16 / ra, "$tempo: straight into its drop", 1f, ease = 16, riser = taste.recent.count { it == DjStyle.DROP } % 2 == 0)
                    }
                }
            }
        }
        // ---- over a stretch without drums ----
        if (!soon) {
            val o0 = outs(16, 16)[0]
            for (r in a.breaks) {
                val o = r.first; if (o < nowBeat + 1 || abs(o - o0) > 64 || o + 8 > lastBeat) continue
                val len = if (r.last - r.first >= 15) 16 else 8
                val s = if (match) max(first, full - (len * k).roundToInt() / 2) else full
                val (sec, at) = clash(o, s.toDouble(), len, 0.8f)
                val hard = if (match) 0.12f + max(0f, key - 0.35f) * 1.2f else 0.4f + key * 0.8f
                offer(hard + min(sec, 8f) * 0.08f + abs(o - o0) / 16 * 0.05f + habit(DjStyle.BREAK)) {
                    DjMix(DjStyle.BREAK, a.secAt(o.toDouble()), b.secAt(s.toDouble()), len, len / ra, (if (match) "$tempo, $keys" else "Tempo $pct% apart") + ": the drums have dropped out here", 0.5f, together = match, duck = if (sec > 1.5f) at else -1f)
                }
            }
        }
        // ---- out first, then in on the beat ----
        // Two bars before it gets going: a long quiet intro right after a cut would empty the room.
        val s = max(first, if (part || taste.energy) full else full - 8)
        // Two songs that can share a beat do; a cut is for songs that can't, or for show.
        val far = if (match || climb) 1.3f else 0f
        // Tempos that can't meet: drums of our own come in under this song, carry the beat over to the new tempo, and the next song lands on them.
        if (taste.bridge && !match && !climb) {
            val os = outs(8, 4, true)
            for (o in os) if (o + 8 <= lastBeat + 1) offer(-0.08f + midLine(o + 8) + (if (last == DjStyle.BRIDGE) 0.1f else 0f) + abs(o - os[0]) / 4 * 0.03f) {
                val lift = if (taste.energy) (a.local(o - 8, 4) - b.local(s, 4)).coerceIn(-3f, 4f) else 0f
                DjMix(DjStyle.BRIDGE, a.secAt(o.toDouble()), b.secAt(s.toDouble()), 16, 8 / ra + 4 / ((ra + ra / ratio) / 2) + 4 / (ra / ratio), "Tempo $pct% apart: a drum beat carries it from ${(ra * 60).roundToInt()} to ${(rb * 60).roundToInt()} BPM", 0.5f, together = false, lift = lift)
            }
        }
        for (style in DjStyle.entries) {
            if (!style.cut || style == DjStyle.WORD || style == DjStyle.CUT || style.trick && !trickOk) continue
            // A stopped record brings the room down: not on the way up.
            if (style == DjStyle.BRAKE && b.energy > a.energy + 0.12f) continue
            val len = if (style == DjStyle.ROLL) 8 else 4
            val base = when (style) { DjStyle.ECHO -> 0f; DjStyle.GAP -> 0.06f; DjStyle.ROLL -> 0.1f; else -> 0.2f }
            val os = outs(len, 4, true)
            for (o in os) offer((if (style.trick) min(far, 0.5f) else far) + base + midLine(o + len) + habit(style) + abs(o - os[0]) / 4 * 0.03f) {
                val how = when (style) { DjStyle.ROLL -> "the last bars tighten, next song on the beat"; DjStyle.BRAKE -> "the record stops, next song on the beat"; DjStyle.GAP -> "one beat of quiet, then the next song"; else -> "echo out, next song on the beat" }
                DjMix(style, a.secAt(o.toDouble()), b.secAt(s.toDouble()), len, len / ra, (if (match || climb) (if (key > 0.5f) "Keys clash" else tempo) else "Tempo $pct% apart, too far to match") + ": $how")
            }
        }
        return low to best!!
    }
}

/** Two decks, the mixer and the mixes between them. Pure sound: [render] is called by the sound thread. */
class DjEngine {
    companion object { const val RATE = 48000; const val BLOCK = 256 }

    val decks = arrayOf(DjDeck(0), DjDeck(1))
    /** Everything stands still where it is (also in the middle of a mix) and goes on from there. */
    @Volatile var paused = false
    private var still = 0
    /** 0 = deck A only, 1 = deck B only. */
    @Volatile var cross = 0f
    /** "smooth" keeps the loudness even across the middle; "cut" has both full until the edges. */
    @Volatile var curve = "smooth"
    @Volatile var master = 1f
    /** Split cable: the left ear hears deck [cue] before it is mixed in, the right ear hears the mix. */
    @Volatile var split = false
    @Volatile var cue = 1

    // ---- the mix under way ----
    @Volatile var mix: DjMix? = null; private set
    @Volatile var from = 0; private set
    /** Measured level step for the mix under way ([DjPlan.even]); null = the planner's guess. */
    @Volatile var even: Float? = null
    /** -1 = waiting for its moment, 0..1 = running. */
    @Volatile var progress = -1f; private set
    /** Told on the sound thread when a mix has finished: the deck that is now playing. */
    @Volatile var onMixed: ((Int) -> Unit)? = null
    @Volatile var onEnded: ((Int) -> Unit)? = null
    private var ringing = 0
    private var rate0 = 0.0; private var startedB = false; private var ramp0 = 0.0; private var rolled = 0.0; private var rose = false; private var turned = false

    private val jobs = ConcurrentLinkedQueue<() -> Unit>()
    private val l = FloatArray(BLOCK); private val r = FloatArray(BLOCK)
    private val limiter = DjLimiter()
    /** The sound pads, on top of both decks. */
    val sampler = DjSampler()
    private val board = FloatArray(BLOCK * 2)
    /** The pads with pieces of songs. */
    val pads = DjPadPlayer().also { it.decks = decks }
    /** The drum machine for bridges; [kit]: auto, club, hiphop, dhol. */
    @Volatile var kit = "auto"
    private val box = DjBeatBox(); private var boxBeat = 0.0
    private fun drums(bpm: Double) = DjDrums.kits[kit] ?: DjDrums.kits.getValue(if (bpm >= 100) "club" else "hiphop")
    private var ga = 1f; private var gb = 0f

    /** Runs on the sound thread before the next block (moving a deck while it is being read would click). */
    fun post(job: () -> Unit) { jobs += job; onPost?.invoke() }
    /** Told when there is something to do, so a resting sound output wakes up for it. */
    @Volatile var onPost: (() -> Unit)? = null
    val waiting get() = jobs.isNotEmpty()

    fun load(deck: Int, info: DjInfo?, pcm: DjPcm?, at: Double, trimDb: Float) = post {
        val d = decks[deck]; val was = d.pcm
        d.put(info, pcm, at); d.trimDb = trimDb
        if (was !== pcm) was?.close()
    }

    fun seek(deck: Int, sec: Double) = post { decks[deck].jump(sec * RATE); moved[deck] = 4 }
    /** A synced deck was moved, started (4: back onto the other's bars) or let go of (1: onto its beats). */
    private val moved = IntArray(2); private val was = BooleanArray(4)

    /** Speeds the deck to the other one and puts its beats on the other's, by the shortest move. */
    fun sync(deck: Int) = post {
        val d = decks[deck]; val o = decks[1 - deck]
        if ((d.info?.beats?.size ?: 0) > 16 && (o.info?.beats?.size ?: 0) > 16) { d.sync = true; o.sync = false; follow(d, o); if (o.playing || !d.playing) align(d, o, 4) }
    }

    fun schedule(m: DjMix?, fromDeck: Int) = post {
        if (progress < 0) {
            // Already on the way to another song's tempo: back to its own, unless the new mix moves it again.
            if (ramp0 != 0.0) { ramp0 = 0.0; easeBack(decks[from], 16) }
            mix = m; from = fromDeck; progress = -1f; startedB = false; even = null
        }
    }

    /** The song goes back to its own speed over [beats] beats. */
    private fun easeBack(d: DjDeck, beats: Int) { d.ease = if (abs(d.tempo - 1) < 1e-4) 0.0 else (1 - d.tempo) * d.rate / (beats * RATE.toDouble()) }

    /** Stops a mix that has not started; one under way is finished at once on the side that is louder. */
    // ---- Peak: while the button is held, a clip of another song lies over this one: a loop of its music, or a line of its singer. This song itself just goes on ----
    private val guests = arrayOf(DjDeck(2), DjDeck(3)); private val clips = arrayOfNulls<DjClip>(2)
    /** What runs now: 1 = the line, 2 = the loop, 0 = nothing. */
    @Volatile var peak = 0; private set
    /** What the last hold did, for the log. */
    @Volatile var peakTold = ""; private set
    /** How far the guest's beat is from ours, in seconds. */
    internal val peakOff: Double get() { val h = decks[host]; val k = (0..1).firstOrNull { guests[it].playing && guests[it].delay == 0 } ?: return 0.0; return abs(apart(k, h)) / h.rate }
    /** What the button asks for: 0 = whatever is missing, 1 = always the line, 2 = always the loop. */
    private var peakWay = 0; private var peakHeld = false; private var host = 0; private var nextBeat = 0.0; private var peakTo = Double.NaN; private var fading = 0; private var tapped = false
    /** Where the line comes in and where it stops, in beats of the host. */
    private var lineAt = Double.NaN; private var lineTo = Double.NaN
    // Beats that fell together when a guest came in, and its beats for one of the host's.
    private val hostBeat = DoubleArray(2); private val clipBeat = DoubleArray(2); private val per = doubleArrayOf(1.0, 1.0)
    fun peakOn(voice: DjClip, music: DjClip, deck: Int, way: Int = 0) = post {
        val d = decks[deck]; if (d.info?.sure != true || !d.playing || mix != null && progress >= 0) return@post
        if (peakHeld || peak != 0) peakEnd()
        clips[0] = voice; clips[1] = music; host = deck; peakWay = way; nextBeat = kotlin.math.ceil(d.clock - 0.12); peakTo = Double.NaN; lineAt = Double.NaN; lineTo = Double.NaN; tapped = false; peakHeld = true; peakTold = ""
        for (k in 0..1) { val x = clips[k]!!; val mine = x.info.rateAt(x.info.secAt(x.line.toDouble())); per[k] = DjPeaks.per(mine, d.rate) }
    }
    /** Another way while it is held; it changes on the next beat. */
    fun peakTurn(way: Int) = post { if (peakHeld) peakWay = way }
    /** Leaves on the next half beat, or, after a short [tap], when the line has been sung or the loop has gone round once. */
    fun peakOff(tap: Boolean = false) = post { if (peakHeld && peakTo.isNaN()) { if (tap) tapped = true else if (peak == 0) peakEnd() else peakTo = kotlin.math.ceil(decks[host].clock * 2 + 0.1) / 2 } }
    private fun leave(k: Int) { guests[k].playing = false; guests[k].loopOn = false }
    private fun peakEnd() { leave(0); leave(1); decks.forEach { it.dip = 1f }; peak = 0; peakHeld = false; tapped = false; peakTo = Double.NaN; lineAt = Double.NaN; lineTo = Double.NaN; fading = RATE / 2 }
    /** Clip [k] starts when the host is at beat [at], [q] beats (its own) after the first of its bar. */
    private fun arrive(k: Int, at: Double, q: Double, c: Double, h: DjDeck, n: Int) {
        val g = guests[k]; val x = clips[k]!!; val s = x.info; val r = DjInfo.tempoRatio(s.rateAt(s.secAt(x.line.toDouble())), h.rate)
        g.put(s, x.pcm, max(0.0, s.secAt(x.line + q))); g.tempo = r; g.speed = r; g.tight = true
        // Made for this tempo: played as it is, without cutting it up.
        g.free = abs(r - 1) < 0.015
        // A singer a little under the music, a loop well under the song: it is there to help. The bass stays the song's own.
        g.trimDb = h.trimDb + (h.info!!.lufs + 2 + (if (k == 0) -0.5f else -4f) - 20 * kotlin.math.log10(x.loud)).coerceIn(-18f, 14f); if (k == 1) g.autoLow = 0f
        g.soft = if (k == 0) 4800 else 960
        g.loopIn = s.secAt(x.line + x.from); g.loopOut = s.secAt(x.line + x.from + x.beats); g.loopOn = true
        hostBeat[k] = at; clipBeat[k] = x.line + q
        g.delay = (max(0.0, at - c) / h.rate * RATE).toInt().coerceIn(0, n); g.playing = true
    }
    /** How many beats clip [k] is behind the host. */
    private fun apart(k: Int, h: DjDeck): Double { val e = (h.clock - hostBeat[k]) * per[k] - (guests[k].clock - clipBeat[k]); return e - Math.rint(e) }
    private fun runPeak(n: Int) {
        if (!peakHeld && peak == 0) return
        val h = decks[host]; val i = h.info
        if (i == null || !h.playing || h.held || h.slipping || mix != null && progress >= 0) { peakEnd(); return }
        val c = h.clock; val go = h.rate * n / RATE; val v = clips[0]!!; val lead = (v.from - v.late) / per[0] // drum on drum
        if (c + go >= peakTo) { peakEnd(); return }
        // The song may have been sent somewhere else meanwhile.
        if (abs(nextBeat - c) > 2) { if (!peakTo.isNaN()) { peakEnd(); return }; nextBeat = kotlin.math.ceil(c - 0.05); lineAt = Double.NaN; lineTo = Double.NaN; leave(0); leave(1) }
        fun told(b: Double, what: String) { peakTold += "${"%.1f".format(i.secAt(b))} s $what; " }
        fun sung(q: Int) = h.singing(q) && (h.singing(q + 1) || h.singing(q - 1))
        if (guests[0].playing && c + go >= lineTo) { leave(0); told(lineTo, "end of the line"); lineTo = Double.NaN }
        while (c + go >= nextBeat) {
            val b = nextBeat; nextBeat += 1; val q = b.toInt(); val here = sung(q)
            h.dip = if (peakWay == 1 && peak == 1 && (here || sung(q + 1))) 0.4f else 1f
            if (!peakTo.isNaN()) continue
            val loop = { leave(1); arrive(1, b, Math.floorMod(q - i.bar, (clips[1]!!.beats / per[1]).toInt()) * per[1] + clips[1]!!.late, c, h, n); peak = 2; told(b, "loop") }
            if (peakWay == 2) { lineAt = Double.NaN; lineTo = Double.NaN; leave(0); if (!guests[1].playing) loop(); if (tapped) peakTo = b + Math.floorMod(i.bar - q, 4) + clips[1]!!.beats / per[1]; continue }
            if (guests[0].playing) {
                // The singer here is back: the line only finishes its last word.
                if (peakWay == 0 && here && !(lineTo - b < 0.7)) { leave(0); lineTo = Double.NaN }
                if (peakWay == 1) { lineTo = Double.NaN; leave(1) }
            }
            if (!guests[0].playing && lineAt.isNaN()) {
                // The line comes in with the next bar, its first words a little before it; when it is asked for by hand the half of a bar will do.
                val step = if (peakWay == 1) 2 else 4; var bar = i.bar + Math.floorDiv(q - i.bar, step) * step; while (bar + lead < b) bar += step
                val at = bar + lead
                if (peakWay == 1) { lineAt = at; lineTo = Double.NaN }
                else if (!here) { val a = kotlin.math.floor(at + 0.3).toInt(); var free = a; while (free < a + 32 && !sung(free)) free++
                    v.fits((free + 0.3 - at) * per[0])?.let { lineAt = at; lineTo = at + it / per[0] } }
            }
            if (tapped && (guests[0].playing || !lineAt.isNaN())) { val end = (if (guests[0].playing) hostBeat[0] else lineAt) + v.ends.last() / per[0]; peakTo = if (lineTo < end) lineTo else end }
            if (peakWay == 0) {
                // Until the line comes the loop fills in; between the end of a line and the singer here the song is alone.
                if (!guests[0].playing && !guests[1].playing && (here || peak == 0 && (lineAt.isNaN() || lineAt - b > 0.5))) loop()
                if (tapped && peakTo.isNaN()) peakTo = b + clips[1]!!.beats / per[1]
            }
        }
        if (c + go >= lineAt) { arrive(0, lineAt, v.from, c, h, n); leave(1); if (peakWay == 1) h.dip = if (sung(c.toInt()) || sung(c.toInt() + 1)) 0.4f else 1f; peak = 1; told(lineAt, "line"); lineAt = Double.NaN }
        for (k in 0..1) { val g = guests[k]; if (g.playing) { g.tempo = DjInfo.tempoRatio(g.info!!.rateAt(g.sec), h.rate); g.correction = (apart(k, h) * 0.35).coerceIn(-0.03, 0.03) } }
    }

    fun cancelMix() = post {
        if (mix != null) {
            if (progress >= 0) { val win = if (progress > 0.5f) 1 - from else from; cross = win.toFloat(); if (win == from) decks[1 - from].playing = false else decks[from].playing = false }
            if (mix!!.loopB >= 0) decks[1 - from].loopOn = false
            decks.forEach { it.resetAuto(); it.slipOff(); it.motor = 1.0; it.free = false; it.correction = 0.0; if (!it.sync) easeBack(it, 8) }
            mix = null; progress = -1f; ringing = 0; ramp0 = 0.0
        }
    }

    private fun follow(d: DjDeck, o: DjDeck) {
        val i = d.info ?: return
        val mine = i.rateAt(d.sec); val target = o.rate
        d.tempo = DjInfo.tempoRatio(mine, target)
        phase(d, o, d.tempo * mine / target)
    }

    /** Keeps [d]'s beats on [o]'s; [k] is how many beats [d] plays for one of [o]'s (half and double time count). */
    private fun phase(d: DjDeck, o: DjDeck, k: Double) {
        val kk = if (k < 0.71) 0.5 else if (k > 1.41) 2.0 else 1.0
        var e = o.clock * kk - d.clock; e -= Math.rint(e)
        d.correction = (e * 0.35).coerceIn(-0.03, 0.03)
    }

    /** Moves [d] by the shortest way to where it runs with [o]: every [unit] beats fall together, so with 4 the first beat of a bar is the first beat of the other's. */
    private fun align(d: DjDeck, o: DjDeck, unit: Int) {
        val i = d.info ?: return; val j = o.info ?: return
        val k = i.rateAt(d.sec) * d.tempo / (j.rateAt(o.sec) * o.tempo); val kk = if (k < 0.71) 0.5 else if (k > 1.41) 2.0 else 1.0
        // At half the speed a bar of the other one is only two beats here. A loop keeps its place, only the beat is put right.
        val u = if (d.loopOn) 1.0 else if (kk == 0.5) min(unit, 2).toDouble() else unit.toDouble()
        var e = (o.clock - j.bar) * kk - (d.clock - i.bar); e -= Math.rint(e / u) * u
        var to = d.beat + e
        if (i.secAt(to) < 0) to += u else if (i.secAt(to) > i.durSec - 1) to -= u
        if (d.loopOn) { val a = i.beatAt(d.loopIn); val z = i.beatAt(d.loopOut); if (z - a >= 0.99) { if (to < a) to += z - a else if (to >= z) to -= z - a } }
        if (abs(to - d.beat) > 0.01) d.jump(i.secAt(to) * RATE)
        d.correction = 0.0
    }

    /** A remix sets the pace; before a mix the song is itself again, at its own speed. */
    private fun steer(d: DjDeck, y: DjLayer, n: Int) {
        val s = y.score ?: return; val i = y.info; if (!d.playing || d.held) return; val m = mix; val c = d.clock
        if (m != null && progress < 0 && from == d.id) { val end = max(y.barAt(c) + 1, y.barAt(i.beatAt(m.startA) - m.ramp - 8)); if (end < s.until) { s.until = end; d.fresh() } }
        if (d.sync || m != null && progress >= 0) return
        val want = y.tempo(c) ?: return; val back = want == 1.0 && y.now == null; if (d.tempo == want) return
        d.ease = 0.0; val by = d.rate * n / RATE * (if (back) 0.02 else 0.1); d.tempo = if (abs(want - d.tempo) <= by) want else if (want > d.tempo) d.tempo + by else d.tempo - by
    }

    fun render(out: FloatArray, frames: Int) {
        var done = 0
        while (done < frames) { val n = min(BLOCK, frames - done); block(n); for (i in 0 until n) { out[(done + i) * 2] = l[i]; out[(done + i) * 2 + 1] = r[i] }; done += n }
    }

    private fun block(n: Int) {
        while (true) (jobs.poll() ?: break)()
        if (paused) { if (still < 8) still++ else { l.fill(0f, 0, n); r.fill(0f, 0, n); return } } else still = 0
        val a = decks[0]; val b = decks[1]
        if (mix != null) runMix(n)
        if (mix == null || progress < 0) for (d in decks) {
            val o = decks[1 - d.id]
            if (d.sync && o.playing && d.playing && !d.held && !o.held && !d.slipping && !o.slipping && !o.sync) follow(d, o) else d.correction = 0.0
        }
        // Whatever a hand did to one of two synced songs, it comes back in time by itself.
        for (d in decks) { val n0 = d.id; if (d.playing && !was[n0]) moved[n0] = 4; if (!d.held && was[n0 + 2] && moved[n0] == 0) moved[n0] = 1; was[n0] = d.playing; was[n0 + 2] = d.held }
        for (d in decks) if (moved[d.id] > 0) {
            val o = decks[1 - d.id]
            if (!(d.sync || o.sync) || mix != null && progress >= 0) moved[d.id] = 0
            else if (d.playing && o.playing && !d.held && !o.held && !d.slipping && !o.slipping) { if (d.sync) follow(d, o) else follow(o, d); align(d, o, moved[d.id]); moved[d.id] = 0 }
        }
        for (d in decks) if (d.ease != 0.0) {
            if (d.sync || mix != null && progress >= 0) d.ease = 0.0
            else if (d.playing) { val t = d.tempo + d.ease * n; if ((1 - t) * (1 - d.tempo) <= 0) { d.tempo = 1.0; d.ease = 0.0 } else d.tempo = t }
        }
        runPeak(n)
        for (d in decks) {
            val y = d.layer; if (y == null) { d.fill(n); d.room = 1 - 0.7f * pads.deep; continue }
            steer(d, y, n); val b0 = d.clock; d.fill(n); d.room = 1 - 0.7f * pads.deep; y.play(d.outL, d.outR, n, b0, d.clock, d.rate, d.playing && !d.held)
        }
        val x = cross.coerceIn(0f, 1f)
        val sa: Float; val sb: Float
        if (curve == "cut") { sa = min(1f, (1 - x) / 0.08f); sb = min(1f, x / 0.08f) } else { sa = cos(x * PI / 2).toFloat(); sb = sin(x * PI / 2).toFloat() }
        // During a mix (and its echo) Automix sets the levels itself.
        val auto = mix != null && progress >= 0
        val cl = if (split) decks[cue].outL.copyOf(n) else null; val cr = if (split) decks[cue].outR.copyOf(n) else null
        a.process(n, if (auto) 1f else sa); b.process(n, if (auto) 1f else sb)
        for (i in 0 until n) { l[i] = a.outL[i] + b.outL[i]; r[i] = a.outR[i] + b.outR[i] }
        if (peak != 0 || fading > 0) {
            if (peak == 0) fading -= n
            for (g in guests) { g.fill(n); g.process(n, 1f); for (i in 0 until n) { l[i] += g.outL[i]; r[i] += g.outR[i] } }
        }
        if (cl != null && cr != null) { val t = 10f.pow(decks[cue].trimDb / 20) * 0.5f; for (i in 0 until n) { val m = (l[i] + r[i]) * 0.5f; l[i] = (cl[i] + cr[i]) * t; r[i] = m } }
        val s = sampler
        if (s.busy) { board.fill(0f, 0, n * 2); s.mix(board, n); for (i in 0 until n) { l[i] += board[i * 2]; r[i] += board[i * 2 + 1] } }
        pads.mix(l, r, n)
        if (box.ringing) box.mix(l, r, n)
        limiter.run(l, r, n, if (paused) 0f else master)
        for (d in decks) {
            val i = d.info ?: continue
            if (d.playing && !d.loopOn && !d.held && d.sec > i.durSec + 0.05 && !(mix != null && progress >= 0)) { d.playing = false; onEnded?.invoke(d.id) }
        }
    }

    private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    private fun ramp(p: Float, a: Float, b: Float) = smooth((p - a) / (b - a))

    /** Two songs at the mixer like a DJ's hands: first the new beat without its bass, then on the one the bass changes over, then the old beat fades under the new song. */
    private fun overlay(m: DjMix, a: DjDeck, b: DjDeck, ia: DjInfo, ib: DjInfo) {
        val pre = (m.beats * m.swap).roundToInt(); val post = max(1, m.beats - pre)
        val q = (a.clock - ia.beatAt(m.startA) - pre).toFloat() // beats from the change
        if (!turned && q >= -0.01f) {
            turned = true; val past = max(0f, q).toDouble()
            if (m.loopB >= 0) { b.loopOn = false; val k = b.rate / a.rate; b.jump(ib.secAt(ib.beatAt(m.into) + past * (if (k < 0.71) 0.5 else if (k > 1.41) 2.0 else 1.0)) * RATE) }
            if (m.loopA >= 0) a.groove(m.loopA, 8, past)
        }
        // On a word everything changes over at once, in the instant the second singer begins: never both songs, never none.
        if (m.style == DjStyle.WORD || m.style == DjStyle.CUT) {
            val x = if (q >= m.late - 0.008f) 1f else 0f
            b.autoLevel = x; a.autoLevel = 1 - x; for (d in decks) { d.autoLow = 1f; d.autoMid = 1f; d.autoHigh = 1f; d.autoFilter = 0f; d.autoEcho = 0f }
            return
        }
        val swap = ramp(q, -0.3f, 0.2f); val near = ramp(q, -2f, 0.2f)
        b.autoLevel = ramp(q, -pre.toFloat(), -pre + min(4f, pre * 0.5f)); b.autoLow = swap; a.autoLow = 1 - swap
        val thin = m.style == DjStyle.FILTER
        if (m.box > 0) { val x = (q + pre).toDouble(); box.step(x, x + a.rate * BLOCK / RATE, BLOCK, drums(a.rate * 60), m.box * ramp(q, -pre.toFloat(), -pre + 4f) * (1 - ramp(q, 2f, post.toFloat())), 0f, false) }
        b.autoMid = (if (thin) max(m.midB, 0.3f) else m.midB).let { it + (1 - it) * swap }; b.autoHigh = 1f
        a.autoMid = 1 - (1 - m.midA) * swap; a.autoHigh = 1f
        a.autoLevel = 1 - ramp(q, post * 0.25f, post.toFloat())
        if (thin) { b.autoFilter = 0.5f * (1 - near); a.autoFilter = 0.6f * ramp(q, 0f, post * 0.9f) } else a.autoFilter = 0.35f * ramp(q, post * 0.2f, post.toFloat())
    }

    /** 8 beats of drums under the old song, which bends a little towards the new tempo; one bar where the drums go the rest of the way; then the next song lands, and the drums fade under it. */
    private fun runBridge(n: Int, m: DjMix, a: DjDeck, b: DjDeck, ia: DjInfo, ib: DjInfo) {
        if (progress < 0) {
            if (!a.playing || a.at + n * a.speed < m.startA * RATE) return
            progress = 0f; startedB = false; turned = false; rate0 = a.rate; a.ease = 0.0; box.reset(); boxBeat = 0.0
        }
        val rb = ib.rateAt(m.into); val r = DjInfo.tempoRatio(rb, rate0); val whole = -kotlin.math.ln(r); val k = rb * r / rate0
        val wa = whole.coerceIn(-0.03, 0.03); val wb = (whole - wa).coerceIn(-0.05, 0.05)
        fun rate(x: Double) = rate0 * exp(wa * ramp(x.toFloat(), 2f, 8f) + (whole - wa - wb) * ramp(x.toFloat(), 8f, 11.5f))
        var x0 = if (startedB) 12 + (b.clock - ib.beatAt(m.into)) / k else if (!turned) a.clock - ia.beatAt(m.startA) else boxBeat
        val v = if (startedB) b.rate / k else rate(x0); var x1 = x0 + v * n / RATE; val x = x0.toFloat()
        if (!startedB && x1 >= 12) {
            startedB = true; b.delay = ((12 - x0) / (x1 - x0) * n).toInt().coerceIn(0, n)
            b.jump(m.into * RATE); b.sync = false; b.ease = 0.0; b.correction = 0.0; b.tempo = exp(-wb); b.speed = b.tempo; b.resetAuto(); b.lift = even ?: m.lift; b.playing = true
        }
        if (x0 < 8) {
            a.tempo = v / ia.rateAt(a.sec)
            // The bass goes to the drums on the second bar; then the song thins out over them.
            a.autoLow = 1 - ramp(x, 3.7f, 4.1f); a.autoFilter = 0.45f * ramp(x, 4.5f, 8f); a.autoEcho = 0.6f * ramp(x, 6.8f, 7.8f)
        } else {
            turned = true; a.autoLevel = 0f; a.autoEcho = if (x < 8.5f) 0.5f else 0f; if (x > 11) a.playing = false
        }
        if (!startedB) b.autoLevel = 0f else { b.autoLevel = 1f }
        val gain = ramp(x, -1f, 2.5f) * (1 - ramp(x, 12.5f, 16f)); val bass = if (x1 >= 12) 0f else ramp(x, 3.5f, 4f)
        // Very fast songs get the drums at half the pace, as a drummer would play them.
        val pace = if (max(rate0, rate0 / r) * 60 > 150) 0.5 else 1.0
        box.step(x0 * pace, x1 * pace, n, drums(min(rate0, rate0 / r) * 60), gain, bass, x0 >= 7.98 && x0 < 11.99)
        boxBeat = x1; progress = (x / 16).coerceIn(0f, 1f)
        if (x0 >= 16) {
            a.playing = false; a.tempo = 1.0; a.resetAuto(); b.resetAuto(); cross = (1 - from).toFloat(); mix = null; progress = -1f; easeBack(b, 32); onMixed?.invoke(1 - from)
        }
    }

    private fun runMix(n: Int) {
        val m = mix ?: return
        val a = decks[from]; val b = decks[1 - from]
        val ia = a.info; val ib = b.info
        if (ia == null || ib == null || !b.loaded) { mix = null; progress = -1f; return }
        if (m.style == DjStyle.BRIDGE) { runBridge(n, m, a, b, ia, ib); return }
        val span = if (m.style == DjStyle.FADE) m.seconds * RATE else (ia.secAt(ia.beatAt(m.startA) + m.beats) - m.startA) * RATE
        val start = m.startA * RATE
        if (progress < 0) {
            if (m.ramp > 0 && a.playing) {
                // Half the way to the other song's tempo, so slowly that nobody notices.
                val beat = ia.beatAt(m.startA); val q = 1 - (beat - ia.beatAt(a.at / RATE)) / m.ramp
                if (q > 0) { if (ramp0 == 0.0) ramp0 = a.tempo; a.ease = 0.0; a.tempo = ramp0 + (m.meet - ramp0) * smooth(q.toFloat()) }
            }
            if (!a.playing || a.at + n * a.speed < start) return
            progress = 0f; startedB = false; rate0 = a.rate; ramp0 = 0.0; rolled = 0.0; rose = false; turned = false; a.ease = 0.0; box.reset()
        }
        val p = ((a.at - start) / span).toFloat().coerceIn(0f, 1f)
        // ---- bring in the next song on the exact sample ----
        val bAt = if (m.cut) start + span else start
        val pace = if (a.motor < 1) a.tempo else a.speed
        if (!startedB && a.at + n * pace >= bAt) {
            startedB = true
            b.delay = max(0, ((bAt - a.at) / pace).roundToInt()).coerceAtMost(n)
            b.jump(m.startB * RATE); b.sync = false; b.tempo = 1.0; b.ease = 0.0
            if (m.together) b.tempo = DjInfo.tempoRatio(ib.rateAt(m.startB), rate0)
            b.speed = b.tempo; b.correction = 0.0
            b.autoLevel = 0f; b.playing = true; b.lift = if (!m.together) 0f else even ?: m.lift; b.tight = m.together; a.tight = m.together
            if (m.loopB >= 0) { b.loopIn = ib.secAt(m.loopB.toDouble()); b.loopOut = ib.secAt(m.loopB + m.loopLen.toDouble()); b.loopOn = true } else b.loopOn = false
        }
        if (m.together && p < 1f) {
            // The tempo moves from this song's to the next one's during the mix, so each plays at its own speed outside it.
            // With an [DjMix.ease] it stays, and the next song goes back to its own afterwards.
            val na = ia.rateAt(a.sec); val nb = ib.rateAt(b.sec); val r0 = DjInfo.tempoRatio(nb, rate0); val k = nb * r0 / rate0
            val go = if (m.ease > 0) 0.0 else ramp(p, 0.1f, 0.9f).toDouble()
            val now = rate0 + (nb / k - rate0) * go
            a.tempo = now / na; b.tempo = now * k / nb
            a.free = abs(r0 - 1) < 0.012 && abs(m.meet - 1) < 0.001; b.free = a.free
            phase(b, a, k)
        }
        if (m.together && m.style != DjStyle.BREAK && m.style != DjStyle.DROP) overlay(m, a, b, ia, ib) else when (m.style) {
            DjStyle.BLEND, DjStyle.FILTER, DjStyle.CLIMB, DjStyle.BREAK -> if (m.together) {
                val h = m.swap; val swap = ramp(p, h - 0.03f, h + 0.03f)
                b.autoLevel = ramp(p, 0f, 0.35f); b.autoLow = swap; a.autoLow = 1 - swap
                a.autoLevel = 1 - ramp(p, h + 0.02f, min(1f, h + 0.4f))
                run {
                    b.autoMid = 0.6f + 0.4f * ramp(p, h * 0.6f, h); b.autoHigh = 0.65f + 0.35f * ramp(p, h * 0.5f, h)
                    a.autoMid = 1 - 0.6f * ramp(p, h - 0.05f, h + 0.25f); a.autoHigh = 1 - 0.7f * ramp(p, h - 0.1f, h + 0.2f)
                }
                // Two singers: the middle, where voices live, goes to the new one.
                if (m.duck >= 0) { val q = ramp(p, m.duck - 0.06f, m.duck + 0.02f); a.autoMid = min(a.autoMid, 1 - 0.8f * q); b.autoMid = max(b.autoMid, q) }
            } else {
                // Nothing left here that keeps time, so the next song may run at its own tempo.
                a.autoLow = 0f; a.autoLevel = 1 - ramp(p, 0.3f, 1f); a.autoFilter = 0.4f * ramp(p, 0.2f, 1f)
                b.autoLevel = 0.35f + 0.65f * ramp(p, 0f, 0.4f)
            }
            DjStyle.DROP -> if (p < 1f) {
                b.autoLevel = 0.55f * ramp(p, 0f, 0.5f); b.autoLow = 0f; b.autoFilter = 0.6f - 0.25f * p
                // The last bar loses its bass: that is what makes the drop land.
                a.autoLow = 1 - ramp(p, 0.72f, 0.78f); a.autoFilter = 0.5f * ramp(p, 0.7f, 1f); a.autoEcho = 0.6f * ramp(p, 0.85f, 1f)
                if (m.riser && !rose && (start + span - a.at) / (pace * RATE) <= 4.0) { rose = true; sampler.play(2) }
            } else { a.autoLevel = 0f; b.autoLevel = 1f; b.autoLow = 1f; b.autoFilter = 0f }
            DjStyle.ECHO -> { a.autoEcho = 0.75f * ramp(p, 0.1f, 0.6f); a.autoLow = 1 - ramp(p, 0.25f, 0.9f); a.autoFilter = 0.35f * ramp(p, 0.4f, 1f) }
            DjStyle.BRIDGE -> Unit // [runBridge]
            // Nothing rings on: one song, then the other.
            DjStyle.WORD, DjStyle.CUT -> Unit
            DjStyle.GAP -> { a.autoEcho = 0.55f * ramp(p, 0.25f, 0.6f); a.autoLow = 1 - ramp(p, 0.4f, 0.7f); if (p >= 0.745f) a.autoLevel = 0f }
            DjStyle.ROLL -> if (p < 1f) {
                val left = m.beats * (1 - p); val size = if (left > 4.01f) 1.0 else if (left > 2.01f) 0.5 else 0.25
                if (size != rolled) { rolled = size; a.roll(size) }
                a.autoLow = 1 - 0.9f * ramp(p, 0.45f, 0.55f); a.autoFilter = 0.45f * ramp(p, 0.3f, 1f); a.autoEcho = 0.4f * ramp(p, 0.85f, 1f)
            }
            DjStyle.BRAKE -> if (p > 0.5f) { a.slipOn(); a.motor = (1 - (p - 0.5) / 0.44).coerceIn(0.0, 1.0); a.autoLevel = 1 - ramp(p, 0.86f, 0.95f) }
            // Nothing keeps time here: the songs share the room as briefly as possible, and never two basses at once.
            DjStyle.FADE -> { a.autoLevel = 1 - ramp(p, 0.3f, 1f); b.autoLevel = ramp(p, 0f, 0.6f); val q = ramp(p, 0.4f, 0.55f); a.autoLow = 1 - q; b.autoLow = q; a.autoHigh = 1 - 0.6f * ramp(p, 0.35f, 0.8f) }
        }
        if (m.cut && startedB) { a.autoLevel = 0f; b.autoLevel = 1f }
        progress = p
        if (p >= 1f) {
            // The echo of the old song rings on over the new one for a moment.
            if ((m.cut && m.style != DjStyle.BRAKE && m.style != DjStyle.WORD && m.style != DjStyle.CUT || m.style == DjStyle.DROP) && ringing < RATE * 5 / 2) { ringing += n; a.autoEcho = 0f; b.correction = 0.0; return }
            ringing = 0
            a.playing = false; a.slipOff(); a.loopOn = false; a.motor = 1.0; a.tempo = 1.0
            b.resetAuto(); b.correction = 0.0; cross = (1 - from).toFloat()
            a.free = false; b.free = false
            mix = null; progress = -1f
            if (m.together) { if (m.ease > 0) easeBack(b, m.ease) else b.tempo = 1.0 }
            a.resetAuto()
            onMixed?.invoke(1 - from)
        }
    }
}

/** Keeps the sum of two loud songs under full scale without crackle: looks 2 ms ahead and turns down smoothly. */
private class DjLimiter {
    private val look = 96
    private val dl = FloatArray(look); private val dr = FloatArray(look); private var i = 0
    private var env = 1f; private var g = 1f; private var hold = 0; private var m = 1f
    fun run(l: FloatArray, r: FloatArray, n: Int, master: Float) {
        for (k in 0 until n) {
            m += (master - m) * 0.004f
            val x = l[k]; val y = r[k]; val p = max(abs(x), abs(y))
            val want = if (p > 0.97f) 0.97f / p else 1f
            if (want < env) { env = want; hold = look * 3 } else if (hold > 0) hold-- else env = min(1f, env + (1 - env) * 0.0003f + 1e-6f)
            g += (env - g) * 0.055f
            l[k] = (dl[i] * g).coerceIn(-1f, 1f) * m; r[k] = (dr[i] * g).coerceIn(-1f, 1f) * m
            dl[i] = x; dr[i] = y
            if (++i == look) i = 0
        }
    }
}
