package com.hassasin.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Drum sounds, calculated here; nothing is recorded or loaded. Mono at [DjEngine.RATE]. */
internal object DjDrums {
    private const val R = DjEngine.RATE
    private class Noise(private var s: Int) { fun next(): Double { s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); return s / 2147483648.0 } }
    /** Low, band and high pass in one. */
    private class Svf(f: Double, q: Double) {
        private val g = tan(PI * f / R); private val k = 1 / q; private val a = 1 / (1 + g * (g + k)); private var s1 = 0.0; private var s2 = 0.0
        var low = 0.0; var band = 0.0; var high = 0.0
        fun run(x: Double) { high = (x - (g + k) * s1 - s2) * a; val b = g * high + s1; s1 = g * high + b; low = g * b + s2; s2 = g * b + low; band = b * k }
    }
    private fun make(sec: Double, peak: Float, f: (Double, Int) -> Double): FloatArray {
        val n = (sec * R).toInt(); val x = FloatArray(n) { f(it / R.toDouble(), it).toFloat() }
        val m = x.maxOf { abs(it) }.coerceAtLeast(1e-6f); val end = min(n, 480)
        for (i in x.indices) x[i] = x[i] / m * peak * min(1f, (n - i).toFloat() / end)
        return x
    }
    /** A tone that falls from [hi] to [lo] Hz. */
    private fun fall(hi: Double, lo: Double, speed: Double): (Double) -> Double { var ph = 0.0; return { t -> ph += (lo + (hi - lo) * exp(-t * speed)) / R; sin(2 * PI * ph) } }

    val kick by lazy { val s = fall(170.0, 48.0, 32.0); val n = Noise(77); make(0.34, 0.62f) { t, _ -> s(t) * exp(-t * 9) + n.next() * exp(-t * 700) * 0.35 } }
    val clap by lazy { val n = Noise(913); val f = Svf(1500.0, 1.1); make(0.24, 0.34f) { t, _ -> f.run(n.next()); val e = (0..2).sumOf { k -> val d = t - k * 0.011; if (d >= 0) exp(-d * 190) else 0.0 } + (if (t > 0.03) exp(-(t - 0.03) * 24) * 0.8 else 0.0); f.band * e } }
    val snare by lazy { val s = fall(260.0, 185.0, 40.0); val n = Noise(51); val f = Svf(1900.0, 0.7); make(0.22, 0.38f) { t, _ -> f.run(n.next()); s(t) * exp(-t * 26) * 0.7 + f.high * exp(-t * 21) } }
    val hat by lazy { val n = Noise(3301); val f = Svf(8200.0, 0.9); make(0.06, 0.15f) { t, _ -> f.run(n.next()); f.high * exp(-t * 75) } }
    val open by lazy { val n = Noise(787); val f = Svf(7600.0, 0.9); make(0.24, 0.15f) { t, _ -> f.run(n.next()); f.high * exp(-t * 15) } }
    /** The two sides of a dhol: the deep one bends down, the thin one cracks. */
    val dha by lazy { val s = fall(128.0, 72.0, 14.0); val u = fall(250.0, 146.0, 20.0); val n = Noise(619); val f = Svf(900.0, 0.8); make(0.36, 0.6f) { t, _ -> f.run(n.next()); s(t) * exp(-t * 8) + u(t) * exp(-t * 20) * 0.35 + f.band * exp(-t * 160) * 0.7 } }
    val na by lazy { val a = fall(620.0, 505.0, 60.0); val b = fall(1240.0, 1130.0, 60.0); val n = Noise(4001); val f = Svf(3000.0, 0.8); make(0.13, 0.36f) { t, _ -> f.run(n.next()); a(t) * exp(-t * 42) + b(t) * exp(-t * 58) * 0.45 + f.band * exp(-t * 120) * 1.3 } }

    /** One bar in sixteenths; the first line of each kit is its bass, which can be left out. */
    class Kit(val lines: List<Pair<String, () -> FloatArray>>)
    val kits = mapOf(
        "club" to Kit(listOf("x...x...x...x..." to { kick }, "....x.......x..." to { clap }, "..x...x...x...x." to { open }, "x.xxx.xxx.xxx.xx" to { hat })),
        "hiphop" to Kit(listOf("x......x..x....." to { kick }, "....x.......x..." to { snare }, "x.x.x.x.x.x.x.xx" to { hat }, "..............x." to { open })),
        "dhol" to Kit(listOf("x.....x.x.....x." to { dha }, "...xx.x....xx.x." to { na }, "....x.......x..." to { clap }, "x.x.x.x.x.x.x.x." to { hat })),
    )
    /** So the first beat is there when it is needed. */
    fun prepare() { kick; clap; snare; hat; open; dha; na }
}

/** A drum machine that plays along with a mix: it keeps the beat going where the songs can't. Sound thread only. */
internal class DjBeatBox {
    private class Hit { var x: FloatArray? = null; var at = 0; var l = 0f; var r = 0f }
    private val hits = Array(20) { Hit() }
    private var last = -1; var ringing = false; private set

    fun reset() { last = -1 }

    /** The beats from [b0] to [b1] fall into these [n] frames. [fill] = a snare roll that gets denser. */
    fun step(b0: Double, b1: Double, n: Int, kit: DjDrums.Kit, gain: Float, bass: Float, fill: Boolean) {
        if (b1 <= b0) return
        while ((last + 1) / 4.0 < b1) {
            val k = ++last; if (k / 4.0 < b0 - 0.05 || gain <= 0.01f) continue
            val off = (((k / 4.0 - b0) / (b1 - b0)) * n).toInt().coerceIn(0, n - 1); val s = k % 16
            for ((i, line) in kit.lines.withIndex()) if (line.first[s] == 'x' && !(fill && i > 0)) {
                val g = if (i == 0) gain * bass else gain * (if (i == 3 && s % 4 != 0) 0.6f else 1f)
                if (g > 0.01f) hit(line.second(), off, g, if (i == 2) 0.15f else if (i == 3) -0.2f else 0f)
            }
            if (fill && (s >= 8 || s % 2 == 0)) hit(DjDrums.snare, off, gain * (0.35f + 0.65f * s / 15f), 0f)
        }
    }
    private fun hit(x: FloatArray, off: Int, g: Float, pan: Float) {
        val h = hits.firstOrNull { it.x == null } ?: hits.maxByOrNull { it.at }!!
        h.x = x; h.at = -off; h.l = g * (1 - max(0f, pan)); h.r = g * (1 + min(0f, pan)); ringing = true
    }
    fun mix(l: FloatArray, r: FloatArray, n: Int) {
        ringing = false
        for (h in hits) { val x = h.x ?: continue
            for (i in 0 until n) { val k = h.at + i; if (k >= x.size) break; if (k >= 0) { l[i] += x[k] * h.l; r[i] += x[k] * h.r } }
            h.at += n; if (h.at >= x.size) h.x = null else ringing = true
        }
    }
}
