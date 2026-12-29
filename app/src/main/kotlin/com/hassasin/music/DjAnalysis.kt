package com.hassasin.music

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What a person put right about the beats of a song: moved by [beats] beats and [ms] milliseconds, counted twice as fast ([times] = 1) or half as fast (-1). */
@kotlinx.serialization.Serializable
data class DjGrid(val beats: Int = 0, val ms: Float = 0f, val times: Int = 0) { val none get() = beats == 0 && ms == 0f && times == 0 }

/** What DJ mode knows about a song: where its beats, bars and phrases are, its key, how loud it is and where to mix. */
class DjInfo(
    val durSec: Float,
    val bpm: Float,
    /** 0..1: how sure the beats are. Under [SURE] Automix does not beat-match the song. */
    val confidence: Float,
    /** One tempo from start to end (made with a click or a machine); false = played by people, the beats move. */
    val steady: Boolean,
    /** Beat times in seconds. */
    val beats: FloatArray,
    /** Which beat (0..3) starts a bar, and which bar (0..7) starts an 8-bar phrase. */
    val bar: Int,
    val phrase: Int,
    /** 0..11 = C..B major, 12..23 = C..B minor. */
    val key: Int,
    val lufs: Float,
    /** First and last sound, in seconds. */
    val start: Float,
    val end: Float,
    /** Where the song is fully going (after the intro) and where it starts to wind down. */
    val introEnd: Float,
    val outroStart: Float,
    /** Start of the strongest part. */
    val peak: Float,
    /** 0..1: how energetic it is (loud, busy, bright). */
    val energy: Float,
    /** Three levels (bass, middle, treble) for every [WAVE_RATE]th of a second, 0..255. */
    val wave: ByteArray,
    /** How surely someone sings, for every beat, 0..255 (empty = not known). */
    val voice: ByteArray = ByteArray(0),
    /** How it feels ([DjSound]). */
    val sound: FloatArray = FloatArray(0),
    /** How much every bar belongs to the part that comes again and again, 0..255 (empty = not looked for, or no such part). */
    val chorus: ByteArray = ByteArray(0),
    /** False for songs read before the chorus was looked for. */
    val searched: Boolean = true,
) {
    /** The same song with its beats put right. */
    fun with(g: DjGrid): DjInfo {
        if (g.none) return this; val n = beats.size; if (n < 8) return this
        // Counted twice as fast every second beat is new; half as fast every second one goes, and the first of a bar stays.
        val from = if (g.times < 0) Math.floorMod(bar, 2) else 0
        val t = when { g.times > 0 -> FloatArray(n * 2 - 1) { if (it % 2 == 0) beats[it / 2] else (beats[it / 2] + beats[it / 2 + 1]) / 2 }; g.times < 0 -> FloatArray((n - from + 1) / 2) { beats[from + it * 2] }; else -> beats.copyOf() }
        for (k in t.indices) t[k] += g.ms / 1000
        fun per(v: ByteArray) = if (v.isEmpty()) v else if (g.times > 0) ByteArray(t.size) { v.getOrElse(it / 2) { 0 } } else if (g.times < 0) ByteArray(t.size) { v.getOrElse(from + it * 2) { 0 } } else v
        val first = when { g.times > 0 -> bar * 2; g.times < 0 -> (bar - from) / 2; else -> bar }; val b = Math.floorMod(first + g.beats, 4)
        // The bars of the chorus are counted in the new way too.
        val c = if (g.times == 0 || chorus.isEmpty()) chorus else ByteArray(max(1, (t.size - b) / 4)) { k -> val old = when { g.times > 0 -> (b + k * 4 - bar * 2) / 8.0; else -> ((b + k * 4) * 2 + from - bar) / 4.0 }; chorus.getOrElse(kotlin.math.floor(old + 1e-6).toInt()) { 0 } }
        return DjInfo(durSec, if (g.times > 0) bpm * 2 else if (g.times < 0) bpm / 2 else bpm, max(confidence, 1f), steady, t, b, phrase, key, lufs, start, end, introEnd, outroStart, peak, energy, wave, per(voice), sound, c, searched)
    }
    /** How much of a chorus [bars] bars from a beat on are, 0..1. */
    fun chorus(beat: Int, bars: Int): Float { val c = chorus; if (c.isEmpty()) return 0f; val a = Math.floorDiv(beat - bar, 4); var s = 0f; for (k in a until a + bars) s += (c.getOrElse(k) { 0 }.toInt() and 255) / 255f; return s / bars }
    /** Where the best known part begins, in seconds: the first full chorus, or the strongest part of a song without one. */
    val hook: Float by lazy { val l = choruses.map { it to chorus(it.first, min(8, (it.last - it.first + 1) / 4)) + 0.25f * min(1.1f, power(it.first, 4)) }; val top = l.maxOfOrNull { it.second }; if (top == null) peak else secAt(l.first { it.second > top - 0.08f }.first.first.toDouble()).toFloat() }
    /** The choruses, in beats: the stretches that come again. */
    val choruses: List<IntRange> by lazy {
        val out = ArrayList<IntRange>(); var k = 0; val c = chorus
        while (k < c.size) { if ((c[k].toInt() and 255) >= 190) { var z = k; while (z < c.size && (c[z].toInt() and 255) >= 165) z++; if (z - k >= 4) out += bar + k * 4 until bar + z * 4; k = z } else k++ }
        out
    }

    /** A clear singer on this beat. */
    fun sings(beat: Int) = beat in voice.indices && (voice[beat].toInt() and 255) >= 153

    /** Bass and drums per bar, 1 = as strong as the song's full parts. */
    private val ground: FloatArray by lazy {
        val n = (beats.size - 1 - bar) / 4; if (n < 4) return@lazy FloatArray(0)
        val v = FloatArray(n) { b ->
            val s = (beats[bar + b * 4] * WAVE_RATE).toInt(); val e = (beats[bar + b * 4 + 4] * WAVE_RATE).toInt(); var m = 0f; var c = 0
            for (t in s until e) if (t * 3 < wave.size && t >= 0) { val x = (wave[t * 3].toInt() and 255) / 255f; m += x * x * x * x; c++ }
            sqrt(m / max(1, c))
        }
        val top = v.sortedArray()[n * 7 / 10].coerceAtLeast(1e-4f)
        FloatArray(n) { v[it] / top }
    }

    /** How strong every bar is, 1 = like the song's full parts: bass, middle and treble together. */
    private val strength: FloatArray by lazy {
        val n = (beats.size - 1 - bar) / 4; if (n < 12) return@lazy FloatArray(0)
        val v = FloatArray(n) { b -> val s = (beats[bar + b * 4] * WAVE_RATE).toInt(); val e = (beats[bar + b * 4 + 4] * WAVE_RATE).toInt(); var m = 0f; var c = 0
            for (t in s until e) if (t >= 0 && t * 3 + 2 < wave.size) { for (k in 0..2) { val x = (wave[t * 3 + k].toInt() and 255) / 255f; m += x * x }; c++ }
            m / max(1, c) }
        val top = v.sortedArray()[n * 8 / 10].coerceAtLeast(1e-4f)
        FloatArray(n) { v[it] / top }
    }
    /** The same over [bars] bars from a beat on. */
    fun power(beat: Int, bars: Int): Float {
        val v = strength; if (v.isEmpty()) return 1f
        val a = Math.floorDiv(beat - bar, 4); var s = 0f; for (k in a until a + bars) s += v.getOrElse(k) { 0f }
        return s / bars
    }

    /** Bass and drums over [bars] bars from a beat on, 1 = like the full parts. */
    fun drums(beat: Int, bars: Int): Float {
        val v = ground; if (v.isEmpty()) return 1f
        val a = Math.floorDiv(beat - bar, 4); var s = 0f; for (k in a until a + bars) s += min(1.2f, v.getOrElse(k) { 0f })
        return s / bars
    }
    /** How much of these beats is sung, 0..1. */
    fun sung(beat: Int, n: Int): Float { if (voice.isEmpty() || n <= 0) return 0f; var c = 0; for (k in beat until beat + n) if (sings(k)) c++; return c.toFloat() / n }

    /** How loud the song is here, in dB against its own full parts. */
    fun local(beat: Int, bars: Int): Float = 10 * kotlin.math.log10(loud(beat, bars) / full)
    private fun loud(beat: Int, bars: Int): Float {
        val s = (secAt(beat.toDouble()) * WAVE_RATE).toInt(); val e = (secAt(beat + bars * 4.0) * WAVE_RATE).toInt(); var m = 0f; var c = 0
        for (t in s until e) if (t >= 0 && t * 3 + 2 < wave.size) { for (k in 0..2) { val x = (wave[t * 3 + k].toInt() and 255) / 255f; m += x * x * x * x * BANDS[k] }; c++ }
        return (m / max(1, c)).coerceAtLeast(1e-5f)
    }
    private val full: Float by lazy { val n = (beats.size - 1 - bar) / 4; if (n < 8) 1f else FloatArray(n) { loud(bar + it * 4, 1) }.sortedArray()[n * 7 / 10] }

    /** Bars where a full part ends and a clearly calmer one begins: the chorus has been heard, a natural place to leave. In beats. */
    val afters: List<Int> by lazy {
        val v = strength; val n = v.size; if (n < 12) return@lazy emptyList()
        fun mid(a: Int, z: Int): Float { var s = 0f; for (k in a until z) s += v[k]; return s / (z - a) }
        val at = (4..n - 4).map { it to mid(it - 4, it) - mid(it, it + 4) }.filter { (b, d) -> d > 0.16f && mid(b - 4, b) > 0.78f }
        at.filter { (b, d) -> at.none { abs(it.first - b) < 4 && it.second > d } }.map { bar + it.first * 4 }
    }

    /** Stretches of two bars or more (in beats) where bass and drums drop out in the middle of the song. */
    val breaks: List<IntRange> by lazy {
        val g = ground; val out = ArrayList<IntRange>(); var i = 4
        while (i < g.size) {
            if (g[i] < 0.4f && g[i - 1] > 0.6f && g[i - 2] > 0.6f) { var j = i; while (j < g.size && g[j] < 0.45f) j++; if (j - i >= 2) out += bar + i * 4 until bar + j * 4; i = j } else i++
        }
        out
    }

    /** Short silences inside the song, in seconds. */
    val hushes: List<Double> by lazy {
        val out = ArrayList<Double>(); val n = wave.size / 3; var from = -1
        val a = (introEnd * WAVE_RATE).toInt(); val z = min(n, (outroStart * WAVE_RATE).toInt())
        for (t in a until z) {
            var m = 0f; for (b in 0..2) { val x = (wave[t * 3 + b].toInt() and 255) / 255f; m = max(m, x * x) }
            if (m < 0.1f) { if (from < 0) from = t } else { if (from >= 0 && t - from > 0.3 * WAVE_RATE) out += from / WAVE_RATE; from = -1 }
        }
        out
    }

    /** The quietest moments between the intro and the ending, at least 20 seconds apart: when, and how far (0..1) the sound falls there. For songs without a beat to go by. */
    val dips: List<Pair<Double, Float>> by lazy {
        val step = (WAVE_RATE / 2).toInt(); val n = wave.size / 3 / step
        val v = FloatArray(n) { k -> var m = 0f; for (t in k * step until (k + 1) * step) for (b in 0..1) { val x = (wave[t * 3 + b].toInt() and 255) / 255f; m += x * x }; m / (2 * step) }
        val at = (2 until n - 2).map { k -> val s = k / 2.0; var near = 0f; var c = 0; for (j in k - 20..k + 20) if (j in 0 until n) { near += v[j]; c++ }; s to (1 - (v[k - 1] + v[k] + v[k + 1]) / 3 / (near / c).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) }
        val out = ArrayList<Pair<Double, Float>>()
        for (x in at.filter { it.first > max(start + 30, introEnd) && it.first < end - 12 && it.second > 0.15f }.sortedByDescending { it.second }) { if (out.size == 6) break; if (out.none { abs(it.first - x.first) < 20 }) out += x }
        out.sortedBy { it.first }
    }

    /** Beats where bass and drums come (back) in with full force after at least two bars without them. */
    val drops: List<Int> by lazy {
        val g = ground
        (2 until g.size - 4).filter { i -> g[i - 1] < 0.45f && g[i - 2] < 0.5f && (i until i + 4).all { g[it] > 0.7f } }.map { bar + it * 4 }
    }

    val sure get() = confidence >= SURE && beats.size > 16
    val spb: Double get() = 60.0 / bpm.coerceAtLeast(30f)

    /** Beat number (with fraction) at a time; past either end it goes on at the song's tempo. */
    fun beatAt(sec: Double): Double {
        val b = beats
        if (b.size < 2) return sec / spb
        if (sec <= b[0]) return (sec - b[0]) / spb
        if (sec >= b[b.lastIndex]) return b.lastIndex + (sec - b[b.lastIndex]) / spb
        var lo = 0; var hi = b.lastIndex
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (b[m] <= sec) lo = m else hi = m }
        return lo + (sec - b[lo]) / (b[hi] - b[lo]).toDouble().coerceAtLeast(1e-3)
    }

    fun secAt(beat: Double): Double {
        val b = beats
        if (b.size < 2) return beat * spb
        if (beat <= 0) return b[0] + beat * spb
        if (beat >= b.lastIndex) return b[b.lastIndex] + (beat - b.lastIndex) * spb
        val i = beat.toInt()
        return b[i] + (beat - i) * (b[i + 1] - b[i])
    }

    /** Tempo around a moment, in beats per second. */
    fun rateAt(sec: Double): Double {
        if (steady || beats.size < 12) return 1.0 / spb
        val i = beatAt(sec).toInt().coerceIn(0, beats.lastIndex)
        val a = (i - 4).coerceAtLeast(0); val z = (i + 4).coerceAtMost(beats.lastIndex)
        return (z - a) / (beats[z] - beats[a]).toDouble().coerceAtLeast(0.1)
    }

    fun isBar(beat: Int) = Math.floorMod(beat - bar, 4) == 0
    fun isPhrase(beat: Int) = Math.floorMod(beat - bar - phrase * 4, 32) == 0

    /** The bar (or phrase) start nearest to a time. */
    fun nearestBar(sec: Double, step: Int = 4): Int {
        val first = bar + if (step >= 32) phrase * 4 else 0
        return first + ((beatAt(sec) - first) / step).roundToInt() * step
    }

    val keyName: String get() = NAMES[key % 12] + if (key >= 12) "m" else ""
    /** Position on the harmonic wheel (1A..12B): neighbours sound good together. */
    val camelot: String get() = "${camelotNo(key)}${if (key >= 12) "A" else "B"}"

    fun save(f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(VERSION)
            for (x in floatArrayOf(durSec, bpm, confidence)) o.writeFloat(x)
            o.writeBoolean(steady); o.writeInt(bar); o.writeInt(phrase); o.writeInt(key)
            for (x in floatArrayOf(lufs, start, end, introEnd, outroStart, peak, energy)) o.writeFloat(x)
            o.writeInt(beats.size); for (x in beats) o.writeFloat(x)
            o.writeInt(wave.size); o.write(wave); o.writeInt(voice.size); o.write(voice); o.writeInt(sound.size); for (x in sound) o.writeFloat(x)
            o.writeInt(chorus.size); o.write(chorus)
        }
        tmp.renameTo(f)
    }

    companion object {
        private val BANDS = floatArrayOf(0.55f, 0.33f, 0.12f)
        const val VERSION = 3
        const val SURE = 0.35f
        /** Waveform columns (and onset frames) per second. */
        const val WAVE_RATE = 22050.0 / 256
        val NAMES = arrayOf("C", "D♭", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")

        fun load(f: File): DjInfo? = runCatching {
            DataInputStream(f.inputStream().buffered()).use { i ->
                if (i.readInt() != VERSION) return null
                val dur = i.readFloat(); val bpm = i.readFloat(); val conf = i.readFloat()
                val steady = i.readBoolean(); val bar = i.readInt(); val phrase = i.readInt(); val key = i.readInt()
                val x = FloatArray(7) { i.readFloat() }
                val beats = FloatArray(i.readInt()) { i.readFloat() }
                val wave = ByteArray(i.readInt()).also { a -> i.readFully(a) }
                DjInfo(dur, bpm, conf, steady, beats, bar, phrase, key, x[0], x[1], x[2], x[3], x[4], x[5], x[6], wave, ByteArray(i.readInt()).also { a -> i.readFully(a) }, FloatArray(i.readInt()) { i.readFloat() }).let { d ->
                    // Songs read by an earlier version end here; they are looked through again when there is time.
                    val c = runCatching { ByteArray(i.readInt()).also { a -> i.readFully(a) } }.getOrNull()
                    DjInfo(d.durSec, d.bpm, d.confidence, d.steady, d.beats, d.bar, d.phrase, d.key, d.lufs, d.start, d.end, d.introEnd, d.outroStart, d.peak, d.energy, d.wave, d.voice, d.sound, c ?: ByteArray(0), c != null)
                }
            }.takeIf { it.end > 1f } // a song that seems to end at once was read wrongly: read it again
        }.getOrNull()

        fun camelotNo(key: Int): Int {
            // Fifths from C major = 8B; a minor key sits with its relative major.
            val major = if (key >= 12) (key - 12 + 3) % 12 else key
            return Math.floorMod(8 + major * 7 - 1, 12) + 1
        }

        /** 0 = same or neighbouring keys on the wheel, 1 = clash. */
        fun keyDistance(a: Int, b: Int): Float {
            val na = camelotNo(a); val nb = camelotNo(b)
            val d = abs(na - nb).let { min(it, 12 - it) }
            val same = (a >= 12) == (b >= 12)
            return when {
                d == 0 -> if (same) 0f else 0.1f
                d == 1 && same -> 0.1f
                d == 1 -> 0.35f
                d == 2 && same -> 0.45f
                else -> min(1f, 0.5f + d * 0.1f)
            }
        }

        /** How many times faster [a] must be played to match [b], after halving or doubling to the nearest fit. */
        fun tempoRatio(a: Double, b: Double): Double {
            var r = b / a
            while (r > sqrt(2.0)) r /= 2
            while (r < 1 / sqrt(2.0)) r *= 2
            return r
        }
    }
}

/** Finds beats, bars, key, loudness and mix points in a mono signal at 22 050 Hz. Everything runs on the phone. */
object DjAnalyzer {
    const val RATE = 22050
    private const val N = 1024
    private const val HOP = 256
    private const val FPS = RATE.toDouble() / HOP
    /** For tests: the band levels of the song just read. */
    internal var onSpec: ((Array<FloatArray>) -> Unit)? = null

    fun analyze(x: FloatArray, size: Int = x.size): DjInfo {
        val dur = size.toFloat() / RATE
        val frames = max(1, size / HOP)
        // ---- spectrum: band levels, onsets ----
        val fft = DjFft(N)
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val re = FloatArray(N); val im = FloatArray(N)
        val edges = bandEdges()
        val bands = edges.size - 1
        val prev = FloatArray(bands); val cur = FloatArray(bands)
        val onset = FloatArray(frames); val lowOn = FloatArray(frames)
        val low = FloatArray(frames); val mid = FloatArray(frames); val high = FloatArray(frames)
        val spec = Array(frames) { FloatArray(bands) }
        val lowBands = (0 until bands).count { edges[it + 1] * RATE / N <= 160 }.coerceAtLeast(1)
        for (t in 0 until frames) {
            val c = t * HOP - N / 2
            for (i in 0 until N) { val k = c + i; re[i] = if (k in 0 until size) x[k] * win[i] else 0f; im[i] = 0f }
            fft.run(re, im)
            var l = 0f; var m = 0f; var h = 0f
            for (b in 0 until bands) {
                var s = 0f
                for (k in edges[b] until edges[b + 1]) s += re[k] * re[k] + im[k] * im[k]
                val hz = edges[b] * RATE / N
                if (hz < 200) l += s else if (hz < 2500) m += s else h += s
                cur[b] = ln(1f + 200f * sqrt(s / (edges[b + 1] - edges[b])) / 16f); spec[t][b] = cur[b]
            }
            var f = 0f; var fl = 0f
            for (b in 0 until bands) { val d = cur[b] - prev[b]; if (d > 0) { f += d; if (b < lowBands) fl += d }; prev[b] = cur[b] }
            onset[t] = if (t == 0) 0f else f / bands
            lowOn[t] = if (t == 0) 0f else fl / lowBands
            low[t] = sqrt(l) / N; mid[t] = sqrt(m) / N; high[t] = sqrt(h) / N
        }
        val flux = detrend(onset); val lowFlux = detrend(lowOn)

        // ---- loudness and edges ----
        val lufs = loudness(x, size)
        val level = FloatArray(frames) { sqrt(low[it] * low[it] + mid[it] * mid[it] + high[it] * high[it]) }
        val top = percentile(level, 0.95f).coerceAtLeast(1e-6f)
        val first = level.indexOfFirst { it > top * 0.02f }.coerceAtLeast(0)
        val last = level.indexOfLast { it > top * 0.02f }.coerceAtLeast(first)

        // ---- tempo and beats ----
        val period = tempo(flux, first, last)
        var fit = beatsAt(flux, period, first, last, frames)
        if (fit.conf < 0.6f) {
            // Off-beat rhythms (3-3-2 and the like) fool the first guess by exactly a third or a quarter: try those tempos too.
            for (r in doubleArrayOf(2.0 / 3, 3.0 / 4, 4.0 / 3, 3.0 / 2, 0.5, 2.0)) {
                val p = period * r; val t = 60 * FPS / p; if (t < 58 || t > 185) continue
                val f = beatsAt(flux, p, first, last, frames)
                // A loose track follows almost anything, so it can't replace a steady grid.
                if (f.conf > fit.conf + 0.1f && (f.steady || !fit.steady)) fit = f
            }
        }
        val beatsF = fit.beats; val steady = fit.steady; val bpm = fit.bpm; val conf = fit.conf

        // ---- bars and phrases ----
        val chroma = chroma(x, size)
        val nb = beatsF.size
        val beatFeat = Array(max(0, nb - 1)) { i -> feature(chroma, low, mid, high, beatsF[i], beatsF[i + 1]) }
        val bar = downbeat(beatFeat, lowFlux, beatsF)
        val phrase = phrase(beatFeat, bar)

        // ---- where it gets going, where it winds down, the strongest part ----
        val fromBeat = beatFeat.indices.toList()
        val barLevel = ArrayList<Float>(); val barBeat = ArrayList<Int>()
        var b = bar
        while (b + 4 <= fromBeat.size) {
            var s = 0f
            for (k in b until b + 4) s += beatFeat[k].level
            barLevel += s / 4; barBeat += b; b += 4
        }
        var introEnd = first / FPS; var outroStart = last / FPS; var peak = introEnd
        if (barLevel.size >= 12) {
            val ref = percentile(barLevel.toFloatArray(), 0.7f)
            val full = barLevel.map { it > ref * 0.55f }
            val n = full.size
            val i0 = (0 until n - 3).firstOrNull { i -> full[i] && (i until min(n, i + 6)).count { full[it] } >= min(n - i, 6) - 1 } ?: 0
            val i1 = (n - 1 downTo 3).firstOrNull { i -> full[i] && (max(0, i - 5)..i).count { full[it] } >= 5 } ?: (n - 1)
            introEnd = beatsF[barBeat[min(i0, n / 3)]] / FPS
            outroStart = beatsF[min(nb - 1, barBeat[max(i1, n * 2 / 3)] + 4)] / FPS
            // The strongest 8 bars after the intro, on a phrase.
            var best = -1f
            for (i in i0 until max(i0 + 1, n - 12)) {
                if (Math.floorMod(i - phrase, 8) != 0 && n > 24) continue
                var s = 0f; val e = min(n, i + 8)
                for (k in i until e) s += barLevel[k]
                s /= (e - i)
                // An earlier strong part wins over a slightly stronger late one.
                s *= 1f - 0.25f * i / n
                if (s > best) { best = s; peak = beatsF[barBeat[i]] / FPS }
            }
        }

        // ---- picture, energy ----
        val wave = ByteArray(frames * 3)
        val lm = percentile(low, 0.98f).coerceAtLeast(1e-6f); val mm = percentile(mid, 0.98f).coerceAtLeast(1e-6f); val hm = percentile(high, 0.98f).coerceAtLeast(1e-6f)
        for (t in 0 until frames) {
            wave[t * 3] = level8(low[t] / lm); wave[t * 3 + 1] = level8(mid[t] / mm); wave[t * 3 + 2] = level8(high[t] / hm)
        }
        var busy = 0.0; for (t in first..last) busy += onset[t]
        busy /= (last - first + 1)
        val energy = (0.45 * ((lufs + 20) / 13.0).coerceIn(0.0, 1.0) + 0.35 * (busy / 0.16).coerceIn(0.0, 1.0) + 0.2 * ((bpm - 70) / 80).coerceIn(0.0, 1.0)).toFloat()

        onSpec?.invoke(spec)
        val voice = DjVoice.beats(spec, beatsF)
        // The middle of the sound, where the melody is, twice a beat.
        val b0 = (0 until bands).first { edges[it] * RATE / N >= 250 }; val b1 = (0 until bands).last { edges[it] * RATE / N <= 4200 }
        val melody = Array(max(0, nb - 1) * 2) { q -> val i = q / 2; val w = beatsF[i + 1] - beatsF[i]; val s = (beatsF[i] + w * (q % 2) / 2).toInt().coerceIn(0, frames - 1); val e = (beatsF[i] + w * (q % 2 + 1) / 2).toInt().coerceIn(s + 1, frames); FloatArray(b1 - b0 + 1) { b -> var v = 0f; for (t in s until e) v += spec[t][b0 + b]; v / (e - s) } }
        val chorus = DjChorus.find(Array(beatFeat.size) { beatFeat[it].chroma }, melody, FloatArray(beatFeat.size) { beatFeat[it].level }, voice, bar)
        return DjInfo(
            dur, bpm.toFloat(), conf, steady, FloatArray(nb) { (beatsF[it] / FPS).toFloat() }, bar, phrase, key(chroma), lufs,
            (first / FPS).toFloat(), ((last + 1) / FPS).toFloat().coerceAtMost(dur), introEnd.toFloat(), outroStart.toFloat(), peak.toFloat(), energy, wave, voice, DjSound.of(spec, onset, lowOn, voice, first, last), chorus,
        )
    }

    private class Fit(val beats: FloatArray, val steady: Boolean, val bpm: Double, val conf: Float)

    /** The beats of the song, if its tempo is about [period], and how well they hold. */
    private fun beatsAt(flux: FloatArray, period: Double, first: Int, last: Int, frames: Int): Fit {
        var beatsF = track(flux, period, first, last)
        var steady = false; var bpm = 60.0 * FPS / period
        if (beatsF.size > 16) {
            val g = grid(flux, median(diffs(beatsF)), first, last)
            if (g != null && gridHolds(flux, g.first, g.second, first, last, onsetAt(flux, beatsF))) {
                steady = true
                bpm = 60.0 * FPS / g.first
                val list = ArrayList<Float>(); var t = g.second
                while (t < frames) { if (t >= first - g.first / 2) list += t.toFloat(); t += g.first }
                beatsF = list.toFloatArray()
            } else {
                beatsF = smooth(beatsF)
                bpm = 60.0 * FPS / median(diffs(beatsF))
            }
        }
        return Fit(beatsF, steady, bpm, confidence(flux, beatsF, period))
    }

    private fun level8(v: Float) = (sqrt(v.coerceIn(0f, 1f)) * 255).toInt().toByte()

    /** Bands a third of an octave wide or so, at least one bin each. */
    private fun bandEdges(): IntArray {
        val out = ArrayList<Int>(); out += 2
        var f = 60.0
        while (f < 9500) { val k = (f * N / RATE).roundToInt(); if (k > out.last()) out += k; f *= 1.22 }
        return out.toIntArray()
    }

    /** Removes the slow level under the onsets, keeps what sticks out, and evens out quiet and loud parts. */
    private fun detrend(a: FloatArray): FloatArray {
        val n = a.size; val w = 26; val out = FloatArray(n)
        val sum = DoubleArray(n + 1); for (i in 0 until n) sum[i + 1] = sum[i] + a[i]
        for (i in 0 until n) { val s = max(0, i - w); val e = min(n, i + w + 1); out[i] = max(0f, a[i] - ((sum[e] - sum[s]) / (e - s)).toFloat()) }
        // Local loudness of the onsets (6 s), so a quiet intro counts as much as the chorus.
        val sq = DoubleArray(n + 1); for (i in 0 until n) sq[i + 1] = sq[i] + out[i] * out[i]
        val all = sqrt(sq[n] / max(1, n)).toFloat(); val v = 258
        val res = FloatArray(n)
        for (i in 0 until n) { val s = max(0, i - v); val e = min(n, i + v + 1); res[i] = out[i] / (sqrt((sq[e] - sq[s]) / (e - s)).toFloat() + all * 0.25f + 1e-6f) }
        return res
    }

    /** The beat period in frames, from how well the onsets repeat, leaning to tempos people tap (about 60 to 180). */
    private fun tempo(o: FloatArray, first: Int, last: Int): Double {
        val maxLag = (FPS * 60 / 40 * 4).toInt() + 2
        val win = (FPS * 14).toInt(); val hop = win / 2
        val acf = DoubleArray(maxLag)
        var s = first; var used = 0
        while (s == first || s + win <= last) {
            val e = min(last + 1, s + win)
            var e0 = 1e-9; for (i in s until e) e0 += o[i] * o[i]
            for (lag in 1 until maxLag) { var v = 0.0; var i = s; val z = e - lag; while (i < z) { v += o[i] * o[i + lag]; i++ }; acf[lag] += v / e0 * (e - s) / max(1, e - s - lag).toDouble() }
            used++; s += hop
            if (used > 60) break
        }
        for (i in acf.indices) acf[i] /= used.toDouble()
        fun at(l: Double): Double { val i = l.toInt(); return if (i + 1 >= maxLag) 0.0 else acf[i] + (acf[i + 1] - acf[i]) * (l - i) }
        fun near(l: Double, r: Double): Double { var m = 0.0; var d = -r; while (d <= r) { m = max(m, at(l + d)); d += 0.5 }; return m }
        var best = FPS * 0.5; var bs = -1.0
        var p = FPS * 60 / 200
        while (p <= FPS * 60 / 55) {
            val bpm = 60 * FPS / p
            val prior = exp(-0.5 * (ln(bpm / 112) / ln(2.0) / 0.62).pow(2))
            // The beat itself, two beats, a bar; and a little less for what falls between (off-beats as strong as beats = twice too slow).
            val v = (at(p) + 0.8 * near(2 * p, 0.5) + 0.7 * near(4 * p, 1.0) + 0.25 * at(p / 2)) * prior
            if (v > bs) { bs = v; best = p }
            p += 0.1
        }
        return best
    }

    /** Beats that follow the onsets and keep an even step (dynamic programming), so played music is followed too. */
    private fun track(o: FloatArray, period: Double, first: Int, last: Int): FloatArray {
        val n = last - first + 1
        if (n < period * 4) return FloatArray(0)
        val sm = FloatArray(n) { i -> val k = first + i; 0.25f * o[max(0, k - 1)] + 0.5f * o[k] + 0.25f * o[min(o.lastIndex, k + 1)] }
        val score = FloatArray(n); val from = IntArray(n) { -1 }
        val lo = (period * 0.6).toInt(); val hi = (period * 1.6).toInt()
        val pen = FloatArray(hi + 1) { if (it < 1) 0f else (90 * ln(it / period).pow(2)).toFloat() }
        for (t in 0 until n) {
            var bv = 0f; var bi = -1
            for (l in lo..min(hi, t)) { val v = score[t - l] - pen[l]; if (v > bv) { bv = v; bi = t - l } }
            score[t] = sm[t] + bv; from[t] = bi
        }
        var t = (max(0, n - hi) until n).maxByOrNull { score[it] } ?: return FloatArray(0)
        val out = ArrayList<Float>()
        while (t >= 0) {
            // Between frames: the top of a parabola through the three points around the beat.
            val a = sm[max(0, t - 1)]; val b = sm[t]; val c = sm[min(n - 1, t + 1)]; val den = a - 2 * b + c
            val off = if (den < -1e-6f) (0.5f * (a - c) / den).coerceIn(-0.5f, 0.5f) else 0f
            out += first + t + off; t = from[t]
        }
        return out.asReversed().toFloatArray()
    }

    /** One exact period and start for the whole song: the grid that catches the most onset. */
    private fun grid(o: FloatArray, period: Double, first: Int, last: Int): Pair<Double, Double>? {
        val n = last - first + 1; val beats = n / period
        if (beats < 16) return null
        val step = 0.5 / beats; val span = period * 0.02
        val bins = (period * 2).roundToInt()
        var bp = period; var bv = -1.0; var bPhase = 0.0
        val hist = DoubleArray(bins)
        // Only the clear onsets matter; the rest is noise and time.
        val thr = 0.6f
        val idx = (first..last).filter { o[it] > thr }.toIntArray()
        var p = period - span
        while (p <= period + span) {
            hist.fill(0.0)
            val inv = bins / p
            for (i in idx) { val ph = (i - first) * inv; val k = ph.toLong(); hist[(k % bins).toInt()] += o[i].toDouble() }
            for (k in 0 until bins) {
                val v = hist[k] + 0.6 * (hist[(k + 1) % bins] + hist[(k + bins - 1) % bins])
                if (v > bv) { bv = v; bp = p; bPhase = (k + 0.5) / inv }
            }
            p += step
        }
        // Fine phase and period: least squares on the onset peak near each grid line.
        var a = first + bPhase; var per = bp
        repeat(3) {
            var sw = 0.0; var si = 0.0; var st = 0.0; var sii = 0.0; var sit = 0.0
            var i = 0
            while (a + i * per <= last) {
                val c = a + i * per; val r = per * 0.08
                var w = 0.0; var m = 0.0
                for (k in max(first, (c - r).roundToInt())..min(last, (c + r).roundToInt())) { val v = (o[k] * o[k]).toDouble(); w += v; m += v * k }
                if (w > 0.2) { val t = m / w; val ww = min(w, 6.0); sw += ww; si += ww * i; st += ww * t; sii += ww * i * i; sit += ww * i * t }
                i++
            }
            val den = sw * sii - si * si
            if (den > 1e-6) { val np = (sw * sit - si * st) / den; if (abs(np - per) < per * 0.01) { a = (st - np * si) / sw; per = np } }
        }
        while (a - per >= first - per / 2) a -= per
        return per to a
    }

    private fun onsetAt(o: FloatArray, beats: FloatArray): Double =
        beats.sumOf { b -> val i = b.roundToInt(); max(o.getOrElse(i) { 0f }, max(o.getOrElse(i - 1) { 0f }, o.getOrElse(i + 1) { 0f })).toDouble() } / max(1, beats.size)

    /** True when one grid stays on the beat all through the song (every 20 s stretch agrees). */
    private fun gridHolds(o: FloatArray, per: Double, a: Double, first: Int, last: Int, free: Double): Boolean {
        val lines = ArrayList<Float>(); var t = a
        while (t <= last) { if (t >= first) lines += t.toFloat(); t += per }
        if (onsetAt(o, lines.toFloatArray()) < free * 0.72) return false
        val chunk = (20 * FPS / per).toInt().coerceAtLeast(8)
        var bad = 0; var all = 0
        for (c in lines.chunked(chunk)) {
            if (c.size < chunk / 2) continue
            // The best shift for this stretch, in frames.
            var best = 0; var bv = -1.0; var zero = 0.0; val r = (per * 0.3).toInt()
            for (d in -r..r) { val v = c.sumOf { val i = it.roundToInt() + d; (o.getOrElse(i) { 0f } + 0.5f * (o.getOrElse(i - 1) { 0f } + o.getOrElse(i + 1) { 0f })).toDouble() }; if (d == 0) zero = v; if (v > bv) { bv = v; best = d } }
            all++
            if (abs(best) > 2 && bv > zero * 1.25) bad++
        }
        return bad <= all / 8
    }

    /** Evens out the small jitter of tracked beats without losing real tempo changes. */
    private fun smooth(b: FloatArray): FloatArray = FloatArray(b.size) { i ->
        val a = max(0, i - 3); val z = min(b.lastIndex, i + 3); val n = z - a + 1
        var si = 0.0; var st = 0.0; var sii = 0.0; var sit = 0.0
        for (k in a..z) { val d = (k - i).toDouble(); si += d; st += b[k]; sii += d * d; sit += d * b[k] }
        val den = n * sii - si * si
        if (den == 0.0) b[i] else ((st * sii - si * sit) / den).toFloat()
    }

    private fun confidence(o: FloatArray, beats: FloatArray, period: Double): Float {
        if (beats.size < 16) return 0f
        val on = onsetAt(o, beats)
        // Half-way between beats and at the odd places, for comparison.
        val off = (onsetAt(o, FloatArray(beats.size) { beats[it] + (period * 0.37).toFloat() }) + onsetAt(o, FloatArray(beats.size) { beats[it] + (period * 0.63).toFloat() })) / 2
        val d = diffs(beats); val med = median(d)
        val jitter = d.sumOf { abs(it - med) } / d.size / med
        return ((((on / (off + 0.15)) - 1.3) / 3.2).coerceIn(0.0, 1.0) * (1 - 5 * jitter).coerceIn(0.0, 1.0)).toFloat()
    }

    // ---- harmony ----

    private class Chroma(val v: Array<FloatArray>, val fps: Double)

    private fun chroma(x: FloatArray, size: Int): Chroma {
        val n = 4096; val hop = 2048; val fft = DjFft(n)
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
        val cls = IntArray(n / 2) { k -> val hz = k * RATE.toDouble() / n; if (hz < 65 || hz > 2100) -1 else Math.floorMod((12 * ln(hz / 440) / ln(2.0)).roundToInt() + 9, 12) }
        val re = FloatArray(n); val im = FloatArray(n)
        val frames = max(1, size / hop)
        return Chroma(Array(frames) { t ->
            val c = t * hop - n / 2
            for (i in 0 until n) { val k = c + i; re[i] = if (k in 0 until size) x[k] * win[i] else 0f; im[i] = 0f }
            fft.run(re, im)
            val out = FloatArray(12)
            for (k in 1 until n / 2) if (cls[k] >= 0) {
                val p = re[k] * re[k] + im[k] * im[k]
                // Only spectral peaks: drums and noise spread everywhere and say nothing about the key.
                if (p >= re[k - 1] * re[k - 1] + im[k - 1] * im[k - 1] && p > re[k + 1] * re[k + 1] + im[k + 1] * im[k + 1]) out[cls[k]] += sqrt(sqrt(p))
            }
            val s = sqrt(out.sumOf { (it * it).toDouble() }).toFloat()
            if (s > 1e-6f) for (i in 0 until 12) out[i] /= s
            out
        }, RATE.toDouble() / hop)
    }

    private val MAJ = doubleArrayOf(5.0, 2.0, 3.5, 2.0, 4.5, 4.0, 2.0, 4.5, 2.0, 3.5, 1.5, 4.0)
    private val MIN = doubleArrayOf(5.0, 2.0, 3.5, 4.5, 2.0, 4.0, 2.0, 4.5, 3.5, 2.0, 1.5, 4.0)

    private fun key(c: Chroma): Int {
        val sum = DoubleArray(12); for (f in c.v) for (i in 0 until 12) sum[i] += f[i].toDouble()
        fun corr(p: DoubleArray, root: Int): Double {
            val ms = sum.average(); val mp = p.average(); var a = 0.0; var b = 1e-12; var d = 1e-12
            for (i in 0 until 12) { val u = sum[(i + root) % 12] - ms; val w = p[i] - mp; a += u * w; b += u * u; d += w * w }
            return a / sqrt(b * d)
        }
        return (0 until 24).maxByOrNull { if (it < 12) corr(MAJ, it) else corr(MIN, it - 12) } ?: 0
    }

    // ---- bars ----

    private class Feat(val chroma: FloatArray, val bands: FloatArray, val level: Float)

    private fun feature(c: Chroma, low: FloatArray, mid: FloatArray, high: FloatArray, a: Float, z: Float): Feat {
        val out = FloatArray(12)
        val s = (a / FPS * c.fps).toInt(); val e = max(s + 1, (z / FPS * c.fps).roundToInt())
        for (t in s until e) c.v.getOrNull(t)?.let { for (i in 0 until 12) out[i] += it[i] }
        val n = sqrt(out.sumOf { (it * it).toDouble() }).toFloat(); if (n > 0) for (i in 0 until 12) out[i] /= n
        val b = FloatArray(3)
        val i0 = a.toInt().coerceIn(0, low.lastIndex); val i1 = z.toInt().coerceIn(i0 + 1, low.size)
        for (t in i0 until i1) { b[0] += low[t]; b[1] += mid[t]; b[2] += high[t] }
        for (i in 0 until 3) b[i] /= (i1 - i0)
        return Feat(out, b, sqrt(b[0] * b[0] * 0.6f + b[1] * b[1] + b[2] * b[2] * 1.5f))
    }

    private fun change(a: Feat, b: Feat): Float { var d = 0f; for (i in 0 until 12) d += a.chroma[i] * b.chroma[i]; return 1 - d }

    /** Which of every four beats starts the bar: chords change there and the kick lands there. */
    private fun downbeat(f: Array<Feat>, lowFlux: FloatArray, beats: FloatArray): Int {
        if (f.size < 16) return 0
        val ch = FloatArray(f.size) { if (it == 0) 0f else change(f[it - 1], f[it]) }
        val kick = FloatArray(f.size) { i -> val b = beats[i].roundToInt(); max(lowFlux.getOrElse(b) { 0f }, max(lowFlux.getOrElse(b - 1) { 0f }, lowFlux.getOrElse(b + 1) { 0f })) }
        val lift = FloatArray(f.size) { if (it == 0) 0f else max(0f, f[it].bands[0] - f[it - 1].bands[0]) }
        fun z(a: FloatArray): FloatArray { val m = a.average().toFloat(); val s = sqrt(a.sumOf { ((it - m) * (it - m)).toDouble() } / a.size).toFloat() + 1e-6f; return FloatArray(a.size) { ((a[it] - m) / s).coerceIn(-2f, 3f) } }
        val zc = z(ch); val zk = z(kick); val zl = z(lift)
        val s = DoubleArray(4)
        for (i in f.indices) s[i % 4] += (1.3 * zc[i] + 0.6 * zk[i] + 0.4 * zl[i])
        return s.indices.maxByOrNull { s[it] } ?: 0
    }

    /** Which of every eight bars starts a phrase: where the song changes the most from the four bars before. */
    private fun phrase(f: Array<Feat>, bar: Int): Int {
        val bars = (f.size - bar) / 4
        if (bars < 16) return 0
        val v = Array(bars) { b ->
            val o = FloatArray(15)
            for (k in 0 until 4) { val x = f[bar + b * 4 + k]; for (i in 0 until 12) o[i] += x.chroma[i] * 0.5f; for (i in 0 until 3) o[12 + i] += ln(1e-4f + x.bands[i]) * 0.35f }
            o
        }
        val s = DoubleArray(8)
        for (b in 2 until bars - 2) {
            var d = 0.0
            for (i in 0 until 15) { var p = 0f; var q = 0f; var np = 0; var nq = 0
                for (k in max(0, b - 4) until b) { p += v[k][i]; np++ }
                for (k in b until min(bars, b + 4)) { q += v[k][i]; nq++ }
                val e = p / np - q / nq; d += e * e }
            s[b % 8] += sqrt(d)
        }
        return s.indices.maxByOrNull { s[it] } ?: 0
    }

    // ---- loudness (EBU R128 style: K-weighted, gated) ----

    internal fun loudness(x: FloatArray, size: Int): Float {
        val shelf = Biquad.design(EqFilter("HSC", 1500.0, 4.0, 0.707), RATE)
        val w = 2 * PI * 38.0 / RATE; val al = sin(w) / (2 * 0.5); val c = cos(w); val a0 = 1 + al
        val hp = Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
        val block = RATE / 10; val e = ArrayList<Double>()
        var s = 0.0; var n = 0
        for (i in 0 until size) { val y = hp.process(shelf.process(x[i].toDouble(), 0), 0); s += y * y; if (++n == block) { e += s / n; s = 0.0; n = 0 } }
        if (e.size < 4) return -14f
        val g = (0..e.size - 4).map { (e[it] + e[it + 1] + e[it + 2] + e[it + 3]) / 4 }
        // Mono of a stereo song: about 3 dB under the two channels summed, as R128 counts them.
        fun db(p: Double) = -0.691 + 10 * log10(p * 2 + 1e-12)
        val a = g.filter { db(it) > -70 }; if (a.isEmpty()) return -70f
        val rel = db(a.average()) - 10
        return db(a.filter { db(it) > rel }.average()).toFloat()
    }

    // ---- small helpers ----

    private fun diffs(b: FloatArray) = DoubleArray(max(0, b.size - 1)) { (b[it + 1] - b[it]).toDouble() }
    private fun median(a: DoubleArray): Double { val s = a.sortedArray(); return if (s.isEmpty()) 0.0 else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2] + s[s.size / 2 - 1]) / 2 }
    private fun percentile(a: FloatArray, p: Float): Float { if (a.isEmpty()) return 0f; val s = a.sortedArray(); return s[((s.size - 1) * p).toInt()] }
}

/** A plain in-place complex FFT. */
class DjFft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r -> val bits = Integer.numberOfTrailingZeros(n); for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits) }

    fun run(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b } }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val c = cosT[k]; val s = -sinT[k]; val m = j + half
                    val tr = re[m] * c - im[m] * s; val ti = re[m] * s + im[m] * c
                    re[m] = re[j] - tr; im[m] = im[j] - ti; re[j] += tr; im[j] += ti
                    k += step
                }
                i += len
            }
            len *= 2
        }
    }
}
