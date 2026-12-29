package com.hassasin.music

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Finds the part of a song that comes again and again, by comparing every bar with all the others: harmony and the sound around the voice, beat by beat. */
object DjChorus {
    /** A verse of this many bars is compared at a time. */
    const val BARS = 8
    private const val APART = 8

    /**
     * How much of a chorus every bar is, 0..255. [chroma] per beat (12), [bands] two per beat (the middle of the sound), [level] per beat; bars start at [bar].
     * Empty when the song is too short to say.
     */
    fun find(chroma: Array<FloatArray>, bands: Array<FloatArray>, level: FloatArray, voice: ByteArray, bar: Int): ByteArray {
        val n = (chroma.size - bar) / 4; if (n < BARS * 3) return ByteArray(0)
        val a = vectors(n, 4, bar, chroma); val b = vectors(n, 8, bar * 2, bands)
        // How alike two bars are, and then two stretches of eight.
        val same = Array(n) { i -> FloatArray(n) { j -> if (j < i) 0f else (dot(a[i], a[j]) + dot(b[i], b[j])) / 2 } }
        fun s(i: Int, j: Int) = if (i <= j) same[i][j] else same[j][i]
        val m = n - BARS + 1
        val run = Array(m) { FloatArray(m) }
        for (lag in APART until m) { var sum = 0f; for (i in 0 until n - lag) { sum += s(i, i + lag); if (i >= BARS) sum -= s(i - BARS, i - BARS + lag); if (i >= BARS - 1) { val q = i - BARS + 1; run[q][q + lag] = sum / BARS; run[q + lag][q] = sum / BARS } } }
        // What counts as the same again in this song: clearly above its usual likeness.
        val all = ArrayList<Float>(); for (i in 0 until m) for (j in i + APART until m) all += run[i][j]; if (all.size < 30) return ByteArray(0)
        all.sort(); val usual = all[all.size / 2]; val high = all[all.size * 99 / 100]; val span = max(0.05f, high - usual)
        val again = FloatArray(m) { i ->
            // Only the best place of each return, not its neighbours.
            var sum = 0f; val row = run[i]
            for (j in 0 until m) if (abs(i - j) >= APART && row[j] >= (if (j > 0) row[j - 1] else 0f) && row[j] >= (if (j < m - 1) row[j + 1] else 0f)) { val x = ((row[j] - usual) / span - 0.35f) / 0.65f; if (x > 0) sum += min(1f, x) }
            sum
        }
        val lv = FloatArray(n) { q -> var x = 0f; for (k in 0 until 4) x += level[bar + q * 4 + k]; x / 4 }; val top = lv.sortedArray()[n * 8 / 10].coerceAtLeast(1e-6f)
        val sung = FloatArray(n) { q -> var x = 0; for (k in 0 until 4) if ((voice.getOrElse(bar + q * 4 + k) { 0 }.toInt() and 255) >= 153) x++; x / 4f }
        val best = again.max().coerceAtLeast(1e-3f)
        val whole = FloatArray(m) { i -> var l = 0f; var v = 0f; for (k in i until i + BARS) { l += min(1.15f, lv[k] / top); v += sung[k] }; again[i] / best * 0.5f + l / BARS * 0.35f + v / BARS * 0.35f }
        // A bar is as much chorus as the best stretch it is in.
        val out = FloatArray(n); for (i in 0 until m) for (k in i until i + BARS) out[k] = max(out[k], whole[i] * (0.9f + 0.1f * (1 - abs(k - i - (BARS - 1) / 2f) / BARS)))
        val lo = out.min(); val hi = out.max(); return ByteArray(n) { (((out[it] - lo) / max(1e-4f, hi - lo)).coerceIn(0f, 1f) * 255).toInt().toByte() }
    }

    /** One vector for a bar: [per] pieces after each other, each without the song's average and with length 1. */
    private fun vectors(n: Int, per: Int, from: Int, f: Array<FloatArray>): Array<FloatArray> {
        val d = f.firstOrNull()?.size ?: 0; val mean = FloatArray(d); for (x in f) for (k in 0 until d) mean[k] += x[k] / f.size
        return Array(n) { q ->
            val v = FloatArray(d * per)
            for (p in 0 until per) { val x = f.getOrNull(from + q * per + p) ?: continue; var s = 1e-9f; for (k in 0 until d) { val y = x[k] - mean[k]; s += y * y }; s = sqrt(s); for (k in 0 until d) v[p * d + k] = (x[k] - mean[k]) / s }
            var s = 1e-9f; for (x in v) s += x * x; s = sqrt(s); for (k in v.indices) v[k] /= s; v
        }
    }
    private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (k in a.indices) s += a[k] * b[k]; return s }
}
