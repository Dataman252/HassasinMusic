package com.hassasin.music

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Where the drums of a song really fall inside its bars. Two songs can both be on their beat and still sound apart when one is always struck a little early. */
object DjHits {
    /** Frames between two looks. */
    const val HOP = 120
    private const val BINS = 96

    /** How hard the sound is struck, every [HOP] frames: the kick, and the snare and hats. */
    fun of(x: FloatArray): FloatArray {
        val n = x.size / 2 / HOP; val kl = (1 - exp(-2 * Math.PI * 150 / DjEngine.RATE)).toFloat(); val kh = (1 - exp(-2 * Math.PI * 2500 / DjEngine.RATE)).toFloat()
        var l1 = 0f; var l2 = 0f; var h = 0f; val low = FloatArray(n); val high = FloatArray(n)
        for (t in 0 until n) { var a = 0f; var b = 0f; for (i in t * HOP until (t + 1) * HOP) { val v = (x[i * 2] + x[i * 2 + 1]) * 0.5f; l1 += (v - l1) * kl; l2 += (l1 - l2) * kl; h += (v - h) * kh; a += l2 * l2; val d = v - h; b += d * d }; low[t] = a / HOP; high[t] = b / HOP }
        // Two looks in one, so a single wave of the bass doesn't count as a stroke.
        fun rise(e: FloatArray): FloatArray { val top = e.sortedArray().let { if (n == 0) 1f else it[n * 95 / 100] }.coerceAtLeast(1e-9f); val s = FloatArray(n) { t -> ln(0.01f + (e[t] + e[max(0, t - 1)] + e[max(0, t - 2)]) / 3 / top) }; return FloatArray(n) { t -> max(0f, s[t] - s[max(0, t - 4)]) } }
        val a = rise(low); val b = rise(high); return FloatArray(n) { a[it] + b[it] * 0.7f }
    }

    /** All bars laid over each other. [beat]: the beat (from the first of a bar) at a number of seconds after the start of [hits]. */
    fun fold(hits: FloatArray, beat: (Double) -> Double): FloatArray {
        val n = 4 * BINS; val v = FloatArray(n); val c = FloatArray(n)
        for (t in hits.indices) { val p = beat((t + 0.5) * HOP / DjEngine.RATE).mod(4.0) * BINS; val k = p.toInt() % n; val f = (p - p.toInt()).toFloat(); v[k] += hits[t] * (1 - f); c[k] += 1 - f; v[(k + 1) % n] += hits[t] * f; c[(k + 1) % n] += f }
        for (k in 0 until n) if (c[k] > 0) v[k] /= c[k]
        val w = floatArrayOf(0.1f, 0.2f, 0.4f, 0.2f, 0.1f); val s = FloatArray(n) { k -> var x = 0f; for (j in 0..4) x += w[j] * v[Math.floorMod(k + j - 2, n)]; x }
        val m = s.average().toFloat(); var q = 1e-9f; for (k in 0 until n) { s[k] -= m; q += s[k] * s[k] }; q = sqrt(q); for (k in 0 until n) s[k] /= q; return s
    }

    /** By how many beats the strokes of [b] come after those of [a], and how alike the two then are (1 = the same drums). */
    fun late(a: FloatArray, b: FloatArray): Pair<Double, Float> {
        val n = a.size; val r = (BINS * 0.16).toInt(); fun c(l: Int): Float { var s = 0f; for (k in 0 until n) s += a[k] * b[Math.floorMod(k + l, n)]; return s }
        val v = FloatArray(2 * r + 1) { c(it - r) }; // Far off is unlikely: the beats were found already, so two that are as alike go to the nearer one.
        fun w(j: Int) = v[j] - 0.15f * abs(j - r) / r
        var k = r; for (j in 1 until 2 * r) if (w(j) > w(k) + 1e-6f) k = j
        val d = v[k - 1] - 2 * v[k] + v[k + 1]; val f = if (d < -1e-9f) ((v[k - 1] - v[k + 1]) / 2 / d).coerceIn(-0.5f, 0.5f) else 0f
        return (k - r + f).toDouble() / BINS to v[k]
    }
}
