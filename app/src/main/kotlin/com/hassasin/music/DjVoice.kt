package com.hassasin.music

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Says for every beat how surely someone is singing, from the shape and the movement of the spectrum alone.
 * The weights were learned from songs whose voices had been separated properly on a computer; on songs it had
 * never heard it orders sung and unsung moments right 89 times in 100.
 */
object DjVoice {
    private const val BANDS = 25
    private const val HALF = 34 // frames on each side: 0.8 s in all
    private const val BASE = 3.2797f
    /** Per band: level against the song's loud parts, level against the band's own mean, spread, movement. */
    private val W = floatArrayOf(
        -0.0348f, -0.0187f, -0.0623f, 0.0258f, -0.0920f, -0.1318f, 0.3905f, 0.1020f, 0.1775f, 0.5712f,
        0.4522f, 0.2218f, 0.3540f, 0.0304f, 0.1387f, -0.0931f, 0.1880f, -0.2469f, -0.7339f, 0.4693f,
        0.4566f, -0.2321f, -0.7351f, 1.1125f, 0.8886f, -0.2804f, -0.2240f, -0.1809f, 0.0365f, 0.1818f,
        0.1280f, 0.3076f, 0.0917f, 0.1795f, -0.1562f, 0.2190f, 0.0735f, 0.1136f, -0.1502f, 0.0555f,
        0.0780f, 0.3131f, 0.0358f, -0.6667f, 0.4282f, 0.0718f, -0.4395f, -0.9270f, 0.8008f, 0.8145f,
        -0.2610f, 0.4838f, 0.1599f, -0.7811f, 0.2647f, 0.7230f, -0.3293f, -0.5922f, -0.1816f, -0.0387f,
        0.3822f, 0.0454f, 0.9086f, 0.0469f, 0.9166f, 1.1152f, 0.8610f, -0.8713f, -0.4101f, 0.3399f,
        0.8661f, 0.1235f, -0.2278f, -0.2297f, -0.3908f, -0.7562f, -0.1979f, -1.1707f, 0.1534f, -3.0044f,
        0.3561f, -1.3675f, -1.9250f, 1.1740f, 0.4531f, 3.6757f, 5.1400f, 1.6403f, -6.3289f, -0.6015f,
        3.4743f, 0.4122f, 0.6908f, -1.9107f, -2.6435f, -3.4754f, -0.4618f, 0.2734f, -2.1844f, 1.8482f,
    )

    fun beats(spec: Array<FloatArray>, at: FloatArray): ByteArray {
        if (spec.size < 2 * HALF + 2 || spec[0].size != BANDS || at.size < 2) return ByteArray(0)
        val all = FloatArray(spec.size) { t -> var s = 0f; for (v in spec[t]) s += v; s / BANDS }
        val loud = all.sortedArray()[((all.size - 1) * 0.7f).toInt()]
        val mean = FloatArray(BANDS); for (r in spec) for (b in 0 until BANDS) mean[b] += r[b]; for (b in 0 until BANDS) mean[b] /= spec.size
        val p = FloatArray(at.size) { k ->
            val c = (at[k] + (if (k + 1 < at.size) at[k + 1] else at[k])).div(2).toInt()
            val s = max(0, min(c - HALF, spec.size - 2 * HALF - 1)); val e = min(spec.size, s + 2 * HALF + 1); val n = e - s
            var z = BASE
            for (b in 0 until BANDS) {
                var m = 0f; var q = 0f; var d = 0f
                for (t in s until e) { val v = spec[t][b]; m += v; q += v * v; if (t > s) d += abs(v - spec[t - 1][b]) }
                m /= n; val sd = sqrt(max(0f, q / n - m * m))
                z += W[b] * (m - loud) + W[BANDS + b] * (m - mean[b]) + W[2 * BANDS + b] * sd + W[3 * BANDS + b] * d / (n - 1)
            }
            1 / (1 + exp(-z))
        }
        // A voice does not come and go within a beat.
        return ByteArray(p.size) { k -> ((p[max(0, k - 1)] * 0.25f + p[k] * 0.5f + p[min(p.size - 1, k + 1)] * 0.25f) * 255).toInt().toByte() }
    }
}

/** How a song feels, as numbers: the colour of the sound, how it moves, how dense the rhythm is, how much is sung. */
object DjSound {
    const val SIZE = 19
    // What 52 songs of all kinds measured: the middle and the usual difference of every value.
    private val MEAN = floatArrayOf(0.9039f, 0.9926f, 0.8452f, 0.5209f, -0.0117f, -0.4892f, -1.0599f, -1.7017f, 1.5322f, 1.0578f, 0.8240f, 0.8320f, 0.8657f, 0.8533f, 0.8323f, 0.8074f, 0.1337f, 0.2007f, 0.6828f)
    private val SPREAD = floatArrayOf(0.3835f, 0.2951f, 0.2554f, 0.1961f, 0.2039f, 0.2032f, 0.2548f, 0.2376f, 0.3726f, 0.2157f, 0.1787f, 0.1621f, 0.1392f, 0.1161f, 0.1179f, 0.1294f, 0.0191f, 0.0278f, 0.1171f)

    fun of(spec: Array<FloatArray>, onset: FloatArray, lowOnset: FloatArray, voice: ByteArray, first: Int, last: Int): FloatArray {
        val nb = spec[0].size; val g = 8; val out = FloatArray(SIZE); val n = max(1, last - first)
        val m = FloatArray(g); val q = FloatArray(g); val c = FloatArray(g)
        for (b in 0 until nb) c[b * g / nb]++
        for (t in first until last) for (k in 0 until g) { var v = 0f; for (b in 0 until nb) if (b * g / nb == k) v += spec[t][b]; v /= c[k]; m[k] += v; q[k] += v * v }
        for (k in 0 until g) { m[k] /= n; q[k] = sqrt(max(0f, q[k] / n - m[k] * m[k])) }
        val mid = m.average().toFloat()
        for (k in 0 until g) { out[k] = m[k] - mid; out[g + k] = q[k] }
        var o = 0f; var l = 0f; for (t in first until last) { o += onset[t]; l += lowOnset[t] }
        out[16] = o / n; out[17] = l / n; out[18] = if (voice.isEmpty()) 0.5f else voice.count { (it.toInt() and 255) >= 153 } / voice.size.toFloat()
        return out
    }

    /** 0 = could be from one album, about 1 = two songs picked blindly, 2 = worlds apart. */
    fun distance(a: FloatArray, b: FloatArray): Float {
        if (a.size != SIZE || b.size != SIZE) return 1f
        var s = 0f; for (i in 0 until SIZE) { val d = (a[i] - b[i]) / SPREAD[i]; s += min(d * d, 9f) }
        return sqrt(s / SIZE / 2)
    }
}
