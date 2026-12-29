package com.hassasin.music

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Another length without another pitch, worked out in advance and as gently as possible: the sound is left alone until it
 * is about 8 ms early or late, and only then it is joined once, between two hits, where the wave before and after is the same.
 */
object DjStretch {
    private const val JOIN = 720 // 15 ms
    private const val LEAST = 190
    private const val MOST = 1200 // one wave of 40 Hz
    private const val SLACK = 390
    private const val EDGE = 640

    /** How alike the two sides of the joins were on average, 1 = the same. For the tests. */
    var alike = 1f; private set
    var joins = 0; private set

    /** [x] (stereo) made [k] times as long. */
    fun run(x: FloatArray, k: Double): FloatArray {
        val n = x.size / 2; if (abs(k - 1) < 0.0004 || n < 9600) { alike = 1f; joins = 0; return x }
        val out = FloatArray((n * k).toInt() * 2); val mono = FloatArray(n) { x[it * 2] + x[it * 2 + 1] }
        // An eighth of the samples to find the place, all of them to hit it.
        val low = FloatArray(n / 8) { var s = 0f; for (j in 0 until 8) s += mono[it * 8 + j]; s / 8 }
        // Where something is struck, every millisecond.
        val hit = FloatArray(n / 48) { var s = 0f; val a = it * 48; for (j in a until min(n - 1, a + 48)) s += abs(mono[j + 1] - mono[j]); s }
        fun struck(a: Int, b: Int): Boolean { val p = a / 48; val q = min(hit.size - 1, b / 48); var before = 1e-4f; for (j in max(0, p - 8) until p) before = max(before, hit[j]); for (j in max(0, p)..q) if (hit[j] > before * 2.2f) return true; return false }
        val drift = 1 - 1 / k; var r = 0; var w = 0; val end = out.size / 2; var sum = 0f; var count = 0
        fun late(rp: Int, wp: Int) = rp - wp / k
        while (w < end) {
            // Straight on until it is off by SLACK.
            val left = ((SLACK - abs(late(r, w)).let { if (late(r, w) * drift < 0) -it else it }) / abs(drift)).toInt().coerceIn(1, end - w)
            val c = min(left, n - r); if (c > 0) x.copyInto(out, w * 2, r * 2, (r + c) * 2); r += c; w += c
            if (r >= n - MOST * 2 - JOIN || w >= end - JOIN) { val z = min(end - w, n - r); if (z > 0) x.copyInto(out, w * 2, r * 2, (r + z) * 2); break }
            val room = ((EDGE - SLACK) / abs(drift)).toInt().coerceIn(480, 14400); val way = if (drift > 0) -1 else 1
            var best = -9f; var bt = 0; var bj = LEAST * way; var t = 0
            while (t <= room && r + t + MOST + JOIN + 8 < n && w + t + JOIN < end) {
                val p = (r + t) / 8; val hurt = if (struck(r + t - 48, r + t + JOIN)) 0.5f else 0f
                var aa = 1e-9f; for (z in 0 until JOIN / 8) aa += low[p + z] * low[p + z]
                var j = LEAST / 8
                while (j <= MOST / 8) {
                    val off = abs(late(r + t + j * 8 * way, w + t)); val q = p + j * way
                    if (off <= EDGE && q >= 0 && q + JOIN / 8 < low.size) { var xy = 0f; var yy = 1e-9f; for (z in 0 until JOIN / 8) { xy += low[p + z] * low[q + z]; yy += low[q + z] * low[q + z] }
                        val s = xy / sqrt(aa * yy) - hurt - (if (hurt == 0f && struck((q * 8) - 48, q * 8 + JOIN)) 0.5f else 0f) - (off / EDGE).toFloat() * 0.03f; if (s > best) { best = s; bt = t; bj = j * 8 * way } }
                    j++
                }
                t += 192
            }
            // The same again to the sample.
            var fine = -9f; var fj = bj
            for (j in bj - 8..bj + 8) { val p = r + bt; val q = p + j; if (q < 0 || q + JOIN >= n) continue; var xy = 0f; var xx = 1e-9f; var yy = 1e-9f; var z = 0; while (z < JOIN) { val a = mono[p + z]; val b = mono[q + z]; xy += a * b; xx += a * a; yy += b * b; z += 2 }; val s = xy / sqrt(xx * yy); if (s > fine) { fine = s; fj = j } }
            if (bt > 0) { x.copyInto(out, w * 2, r * 2, (r + bt) * 2); r += bt; w += bt }
            val m = min(JOIN, end - w); val same = fine.coerceIn(0f, 1f)
            for (z in 0 until m) {
                val u = (z + 0.5f) / JOIN; val g = u * u * (3 - 2 * u); val h = 1 - g
                // Waves that differ would get quieter half-way.
                val up = 1 / sqrt(g * g + h * h + 2 * g * h * same); for (e in 0..1) out[(w + z) * 2 + e] = (x[(r + z) * 2 + e] * h + x[(r + fj + z) * 2 + e] * g) * up
            }
            r += fj + m; w += m; sum += fine; count++
        }
        joins = count; alike = if (count == 0) 1f else sum / count; return out
    }
}
