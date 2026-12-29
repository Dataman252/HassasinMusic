package com.hassasin.music

import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.tanh

/** The sampler's eight sounds. All are calculated here; nothing is recorded or loaded. */
object DjSamples {
    /** Interleaved stereo at [DjEngine.RATE]; the highest peak is about 0.8. */
    class Sound(val name: String, val data: FloatArray)

    val names: List<String> = listOf("Air horn", "Siren", "Riser", "Drop", "Clap", "Drum roll", "Laser", "Rewind")

    private val made = Array(names.size) { n ->
        lazy {
            Sound(names[n], when (n) { 0 -> airHorn(); 1 -> siren(); 2 -> riser(); 3 -> drop(); 4 -> clap(); 5 -> drumRoll(); 6 -> laser(); else -> rewind() })
        }
    }

    /** Sound [n], calculated the first time it is asked for and kept; any thread may ask. */
    fun get(n: Int): Sound = made[n].value

    /** True once sound [n] is there and [get] returns at once. */
    fun ready(n: Int): Boolean = made[n].isInitialized()

    /** Calculates all sounds in the background, so the first press of each pad is immediate. */
    fun prepare() { thread(isDaemon = true, name = "dj-samples", priority = Thread.MIN_PRIORITY) { for (n in names.indices) get(n) } }

    // ---- building blocks ----

    private const val R = DjEngine.RATE

    /** An empty stereo sound to add layers to. */
    private class Buf(sec: Double) {
        val n = (sec * R).toInt()
        val l = FloatArray(n)
        val r = FloatArray(n)
        fun add(i: Int, a: Double, b: Double) { if (i in 0 until n) { l[i] += a.toFloat(); r[i] += b.toFloat() } }
    }

    /** Sawtooth with rounded corners (polyBLEP), so high notes do not whistle with aliases. */
    private class Saw(private var ph: Double = 0.0) {
        fun next(f: Double): Double {
            val dt = f / R
            ph += dt; if (ph >= 1) ph -= 1.0
            var v = 2 * ph - 1
            if (ph < dt) { val x = ph / dt; v -= x + x - x * x - 1 } else if (ph > 1 - dt) { val x = (ph - 1) / dt; v -= x * x + x + x + 1 }
            return v
        }
    }

    /** Several saws a few cents apart, spread from left to right. */
    private class Saws(private val cents: DoubleArray, seed: Int) {
        private val noise = Noise(seed)
        private val osc = Array(cents.size) { Saw(noise.next() * 0.5 + 0.5) }
        private val ratio = DoubleArray(cents.size) { 2.0.pow(cents[it] / 1200) }
        var l = 0.0; var r = 0.0
        fun next(f: Double) {
            l = 0.0; r = 0.0
            for (k in osc.indices) {
                val v = osc[k].next(f * ratio[k]) / osc.size
                val pan = if (osc.size == 1) 0.5 else k.toDouble() / (osc.size - 1)
                l += v * (1.3 - 0.6 * pan); r += v * (0.7 + 0.6 * pan)
            }
        }
    }

    /** White noise, the same every time. */
    private class Noise(seed: Int) {
        private var s = seed * 747796405 + 1234567
        fun next(): Double { s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); return s / 2147483648.0 }
    }

    /** Low, band and high pass in one; the frequency may move while it runs. */
    private class Svf(f: Double, q: Double) {
        private var g = 0.0; private var k = 0.0; private var a = 0.0
        private var s1 = 0.0; private var s2 = 0.0
        var low = 0.0; var band = 0.0; var high = 0.0
        init { set(f, q) }
        fun set(f: Double, q: Double) { g = tan(PI * min(f, R * 0.45) / R); k = 1 / q; a = 1 / (1 + g * (g + k)) }
        fun run(x: Double) {
            high = (x - (g + k) * s1 - s2) * a
            val b = g * high + s1; s1 = g * high + b
            low = g * b + s2; s2 = g * b + low
            band = b * k
        }
    }

    /** A small room: echoes too dense to hear one by one, darker as they fade over about [sec] seconds. */
    private fun room(b: Buf, amount: Double, sec: Double, dark: Double = 0.35) {
        val x = FloatArray(b.n) { (b.l[it] + b.r[it]) * 0.5f }
        side(b.l, x, intArrayOf(1423, 1597, 1789, 1951, 2141, 2293), intArrayOf(241, 607), amount, sec, dark)
        side(b.r, x, intArrayOf(1481, 1553, 1847, 1907, 2203, 2351), intArrayOf(263, 571), amount, sec, dark)
    }

    private fun side(out: FloatArray, x: FloatArray, combs: IntArray, passes: IntArray, amount: Double, sec: Double, dark: Double) {
        val wet = FloatArray(x.size)
        val keep = (1 - dark).toFloat()
        for (d in combs) {
            val line = FloatArray(d); var p = 0; var lp = 0f; val fb = 10.0.pow(-3.0 * d / R / sec).toFloat()
            for (i in x.indices) { val y = line[p]; lp += (y - lp) * keep; line[p] = x[i] + lp * fb; wet[i] += y; if (++p == d) p = 0 }
        }
        for (d in passes) {
            val line = FloatArray(d); var p = 0
            for (i in x.indices) { val y = line[p]; val v = wet[i] + y * 0.6f; line[p] = v; wet[i] = y - v * 0.6f; if (++p == d) p = 0 }
        }
        val g = (amount / combs.size).toFloat()
        for (i in x.indices) out[i] += wet[i] * g
    }

    /** Echoes that go from side to side, each a little darker. */
    private fun echo(b: Buf, sec: Double, back: Double, amount: Double) {
        val d = (sec * R).toInt(); val el = FloatArray(b.n); val er = FloatArray(b.n); var a = 0f; var c = 0f; val k = back.toFloat(); val g = amount.toFloat()
        for (i in d until b.n) {
            a += ((b.l[i - d] + b.r[i - d]) * 0.5f * g + er[i - d] * k - a) * 0.3f
            c += (el[i - d] * k - c) * 0.3f
            el[i] = a; er[i] = c
        }
        // The far side gets its first echo one step later: a bounce, not a doubled voice.
        for (i in 0 until b.n) { b.l[i] += el[i] + er[i] * 0.35f; b.r[i] += er[i] + el[i] * 0.35f }
    }

    /** Presses the loud parts softly ([drive]), takes out any offset, fades both ends and sets the peak. */
    private fun finish(b: Buf, drive: Double, peak: Double = 0.8, end: Double = 0.08): FloatArray {
        fun top(): Float { var p = 1e-9f; for (i in 0 until b.n) p = max(p, max(abs(b.l[i]), abs(b.r[i]))); return p }
        val g = drive / top()
        for (c in arrayOf(b.l, b.r)) {
            val hp = Svf(24.0, 0.7)
            for (i in 0 until b.n) { hp.run(tanh(c[i] * g)); c[i] = hp.high.toFloat() }
        }
        val fi = 32; val fo = (end * R).toInt()
        for (i in 0 until b.n) {
            val e = b.n - 1 - i
            var f = if (i < fi) i.toFloat() / fi else 1f
            if (e < fo) { val x = e.toFloat() / fo; f *= x * x * (3 - 2 * x) }
            b.l[i] *= f; b.r[i] *= f
        }
        val s = (peak / top()).toFloat()
        return FloatArray(b.n * 2) { (if (it and 1 == 0) b.l[it shr 1] else b.r[it shr 1]) * s }
    }

    private fun smooth(x: Double): Double { val c = x.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }

    // ---- the sounds ----

    /** Two short blasts and a long one, from a horn with two trumpets whose pitch sags as the air runs out. */
    private fun airHorn(): FloatArray {
        val b = Buf(2.1); val starts = doubleArrayOf(0.0, 0.19, 0.38); val lens = doubleArrayOf(0.12, 0.12, 0.95)
        for (h in 0..2) {
            val low = Saws(doubleArrayOf(-11.0, 0.0, 9.0), 11 + h); val high = Saws(doubleArrayOf(-8.0, 3.0, 12.0), 21 + h); val sub = Saw()
            val air = Noise(31 + h)
            val body = Array(2) { Svf(1150.0, 1.3) }; val bite = Array(2) { Svf(2700.0, 1.6) }; val soft = Array(2) { Svf(6500.0, 0.7) }
            val at = (starts[h] * R).toInt(); val len = lens[h]
            for (i in 0 until ((len + 0.12) * R).toInt()) {
                val t = i.toDouble() / R
                // The reed starts flat and snaps up to pitch, sags slowly, and falls away when the valve closes.
                val semis = -2.5 * exp(-t / 0.012) - 1.6 * (t / len).pow(1.5) - 5 * smooth((t - len) / 0.1)
                val f = 466.0 * 2.0.pow(semis / 12) * (1 + 0.003 * sin(2 * PI * 27 * t))
                val e = smooth(t / 0.007) * (1 - smooth((t - len) / (if (h == 2) 0.1 else 0.035))) * (0.9 + 0.1 * exp(-t / 0.05))
                low.next(f); high.next(f * 1.257)
                val s = sub.next(f / 2) * 0.25; val w = air.next() * 0.05
                val x = low.l + high.l * 0.75 + s + w; val y = low.r + high.r * 0.75 + s - w
                body[0].run(x); body[1].run(y); bite[0].run(x); bite[1].run(y)
                soft[0].run(x * 0.5 + body[0].band * 1.3 + bite[0].band * 0.9); soft[1].run(y * 0.5 + body[1].band * 1.3 + bite[1].band * 0.9)
                b.add(at + i, soft[0].low * e, soft[1].low * e)
            }
        }
        room(b, 0.35, 0.9)
        return finish(b, 2.8, 0.75, 0.25)
    }

    /** A dub siren: the pitch wails up and down three times, with echoes behind it. */
    private fun siren(): FloatArray {
        val b = Buf(3.2); val len = 2.3
        val saws = Saws(doubleArrayOf(-9.0, 0.0, 9.0), 41); val a = Saw(0.1); val c = Saw(0.6); val lp = Array(2) { Svf(3000.0, 0.9) }
        for (i in 0 until ((len + 0.1) * R).toInt()) {
            val t = i.toDouble() / R
            val up = 0.5 - 0.5 * kotlin.math.cos(2 * PI * t * 3 / len)
            val f = 440.0 * 2.0.pow(1.5 * up)
            saws.next(f)
            // Two saws half a turn apart make a hollow square an octave below.
            val square = (a.next(f / 2) - c.next(f / 2)) * 0.45
            if (i and 15 == 0) for (s in lp) s.set(1900 + 2600 * up, 0.9)
            lp[0].run(saws.l + square); lp[1].run(saws.r + square)
            val e = smooth(t / 0.02) * (1 - smooth((t - len) / 0.1))
            b.add(i, lp[0].low * e, lp[1].low * e)
        }
        echo(b, 0.23, 0.45, 0.35)
        room(b, 0.35, 1.0)
        return finish(b, 1.4, 0.72, 0.3)
    }

    /** Four seconds of tension: noise and a chord that climb, brighten and pulse faster, then stop. */
    private fun riser(): FloatArray {
        val b = Buf(4.4); val len = 4.0
        val nl = Noise(51); val nr = Noise(52); val fl = Svf(200.0, 1.0); val fr = Svf(200.0, 1.0)
        val chord = doubleArrayOf(110.0, 164.8, 220.0); val saws = Array(3) { Saws(doubleArrayOf(-14.0, 1.0, 14.0), 61 + it) }
        val sl = Svf(300.0, 0.9); val sr = Svf(300.0, 0.9); var beat = 0.0
        for (i in 0 until ((len + 0.03) * R).toInt()) {
            val t = i.toDouble() / R; val p = min(1.0, t / len)
            if (i and 15 == 0) {
                val f = 250.0 * 2.0.pow(5.0 * p.pow(1.15)); val q = 1.2 + 1.3 * p
                fl.set(f, q); fr.set(f * 1.04, q)
                val s = 350 * 2.0.pow(4.2 * p); sl.set(s, 1.1); sr.set(s, 1.1)
            }
            beat += 4 * 2.0.pow(2 * p) / R
            // The pulse gets faster and deeper towards the end.
            val x = beat - kotlin.math.floor(beat); val pulse = 1 - (0.2 + 0.4 * p) * smooth(x / 0.85) * (1 - smooth((x - 0.93) / 0.07))
            fl.run(nl.next()); fr.run(nr.next())
            val bend = 2.0.pow(2 * p * p); var l = 0.0; var r = 0.0
            for (k in 0..2) { saws[k].next(chord[k] * bend); l += saws[k].l; r += saws[k].r }
            sl.run(l); sr.run(r)
            val e = (0.1 + 0.9 * p.pow(1.6)) * smooth(t / 0.15) * (1 - smooth((t - len) / 0.03)) * pulse
            b.add(i, (fl.band * 1.5 + fl.high * 0.12 + sl.low * 0.5) * e, (fr.band * 1.5 + fr.high * 0.12 + sr.low * 0.5) * e)
        }
        room(b, 0.4, 0.8)
        return finish(b, 1.7, 0.72, 0.2)
    }

    /** A deep boom that falls from a punch to a rumble; the rougher upper layer keeps it audible on small speakers. */
    private fun drop(): FloatArray {
        val b = Buf(2.6); var ph = 0.0
        val dive = Saws(doubleArrayOf(-12.0, -4.0, 5.0, 13.0), 71); val dl = Svf(2000.0, 1.0); val dr = Svf(2000.0, 1.0)
        val nl = Noise(72); val nr = Noise(73); val hl = Svf(3000.0, 0.7); val hr = Svf(3000.0, 0.7)
        for (i in 0 until b.n) {
            val t = i.toDouble() / R
            val f = 37 + 105 * exp(-t / 0.42) + 110 * exp(-t / 0.03)
            ph += f / R
            val boom = tanh(3.6 * sin(2 * PI * ph) * exp(-t / 0.75)) * exp(-t / 1.6) * smooth(t / 0.002)
            if (i and 15 == 0) {
                val c = 260 + 2800 * exp(-t / 0.4); dl.set(c, 1.2); dr.set(c, 1.2)
                val h = 160 + 7000 * exp(-t / 0.16); hl.set(h, 0.7); hr.set(h * 1.1, 0.7)
            }
            dive.next(2 * f); dl.run(dive.l); dr.run(dive.r); hl.run(nl.next()); hr.run(nr.next())
            val d = 1.3 * exp(-t / 0.7); val h = 0.9 * exp(-t / 0.3) * smooth(t / 0.001)
            b.add(i, boom + dl.low * d + hl.low * h, boom + dr.low * d + hr.low * h)
        }
        room(b, 0.25, 1.1, 0.5)
        return finish(b, 1.9, 0.8, 0.5)
    }

    /** Several hands a few milliseconds apart, then the room. */
    private fun clap(): FloatArray {
        val b = Buf(0.7); val hands = doubleArrayOf(0.0, 0.011, 0.021, 0.034)
        for (h in hands.indices) {
            val a = Noise(81 + h); val c = Noise(91 + h); val bl = Svf(1050.0 + 90 * h, 1.4); val br = Svf(1180.0 - 60 * h, 1.4); val tl = Svf(2300.0, 0.8); val tr = Svf(2500.0, 0.8)
            val last = h == hands.size - 1; val fall = if (last) 0.075 else 0.006
            for (i in 0 until ((if (last) 0.5 else 0.05) * R).toInt()) {
                val t = i.toDouble() / R; val e = exp(-t / fall) * smooth(t / 0.0006) * (if (last) 1.0 else 0.8)
                val m = a.next(); val x = m * 0.8 + c.next() * 0.5; val y = m * 0.8 - c.next() * 0.5
                bl.run(x); br.run(y); tl.run(x); tr.run(y)
                b.add((hands[h] * R).toInt() + i, (bl.band * 2.2 + tl.band * 0.9 + tl.high * 0.16) * e, (br.band * 2.2 + tr.band * 0.9 + tr.high * 0.16) * e)
            }
        }
        room(b, 1.1, 0.6, 0.25)
        return finish(b, 3.0, 0.9, 0.2)
    }

    /** One stroke on a snare drum: the skin's two notes and the rattle of the wires. */
    private fun snare(b: Buf, at: Double, vel: Double, pan: Double, fall: Double, seed: Int) {
        val a = Noise(seed); val c = Noise(seed + 500); val wl = Svf(1700.0, 0.7); val wr = Svf(1800.0, 0.7); val top = Array(2) { Svf(9500.0, 0.7) }
        var p1 = 0.0; var p2 = 0.0; val i0 = (at * R).toInt()
        var drop = 0.5; var ring = 0.6; var wire = 1.0; val dropBy = exp(-1 / (0.012 * R)); val ringBy = exp(-1 / (fall * 0.7 * R)); val wireBy = exp(-1 / (fall * R))
        for (i in 0 until (fall * 6 * R).toInt()) {
            val bend = 1 + drop; drop *= dropBy; ring *= ringBy; wire *= wireBy
            p1 += 188 * bend / R; p2 += 331 * bend / R
            val skin = (sin(2 * PI * p1) + 0.6 * sin(2 * PI * p2)) * ring
            val m = a.next(); val s = c.next()
            wl.run(m * 0.8 + s * 0.4); wr.run(m * 0.8 - s * 0.4)
            // Hard strokes ring brighter than soft ones.
            top[0].run(wl.high + wl.band * 0.8); top[1].run(wr.high + wr.band * 0.8)
            val e = wire * (0.9 + 0.8 * vel); val on = if (i < 34) vel * smooth(i / 34.0) else vel
            b.add(i0 + i, (skin + top[0].low * e) * on * (1 - pan), (skin + top[1].low * e) * on * (1 + pan))
        }
    }

    /** A snare roll that gets faster and louder for two seconds and ends on one hard stroke. */
    private fun drumRoll(): FloatArray {
        val b = Buf(2.7); var t = 0.0; var k = 0; val wob = Noise(99); val len = 2.0
        while (t < len - 0.02) {
            val p = t / len
            snare(b, t + (if (k == 0) 0.0 else wob.next() * 0.0015), (0.38 + 0.42 * p) * (1 + 0.07 * wob.next()) * (if (k and 1 == 0) 1.0 else 0.88), if (k and 1 == 0) -0.16 else 0.16, 0.05, 101 + k)
            t += 0.17 * (0.034 / 0.17).pow(min(1.0, p * 1.25)); k++
        }
        snare(b, len, 1.25, 0.0, 0.11, 401)
        room(b, 0.55, 0.8)
        return finish(b, 2.0, 0.85, 0.25)
    }

    /** Three space-gun shots, each a tone that falls four octaves in a moment. */
    private fun laser(): FloatArray {
        val b = Buf(1.3); val starts = doubleArrayOf(0.0, 0.15, 0.3); val lens = doubleArrayOf(0.055, 0.055, 0.1)
        for (h in 0..2) {
            val saws = Saws(doubleArrayOf(-12.0, 12.0), 111 + h); var ph = 0.0; val lp = Array(2) { Svf(9000.0, 0.8) }; val pan = (h - 1) * 0.25; val fall = lens[h]
            for (i in 0 until (fall * 6 * R).toInt()) {
                val t = i.toDouble() / R
                val f = 170 + 3600 * exp(-t / fall)
                ph += f / R; saws.next(f * 0.5)
                if (i and 15 == 0) for (s in lp) s.set(min(9000.0, f * 3.5 + 600), 1.1)
                val tone = sin(2 * PI * ph + 1.6 * exp(-t / fall) * sin(2 * PI * ph * 0.5))
                lp[0].run(tone + saws.l * 0.8); lp[1].run(tone + saws.r * 0.8)
                val e = smooth(t / 0.0015) * (1 - smooth((t / fall - 2.5) / 3.5))
                b.add((starts[h] * R).toInt() + i, lp[0].low * e * (1 - pan), lp[1].low * e * (1 + pan))
            }
        }
        echo(b, 0.17, 0.4, 0.35)
        room(b, 0.4, 0.7)
        return finish(b, 1.5, 0.72, 0.25)
    }

    /** A record pulled back by hand: a short groove made here, read backwards fast and then slower until it stops. */
    private fun rewind(): FloatArray {
        // The groove on the record: two beats of drums, bass and a minor chord.
        val g = Buf(1.2); val nz = Noise(121); val hat = Svf(7000.0, 0.8)
        for (h in 0..1) {
            var ph = 0.0
            for (i in 0 until (0.3 * R).toInt()) { val t = i.toDouble() / R; ph += (48 + 130 * exp(-t / 0.03)) / R; val v = sin(2 * PI * ph) * exp(-t / 0.13) * 0.9; g.add((h * 0.6 * R).toInt() + i, v, v) }
        }
        snare(g, 0.3, 0.7, 0.1, 0.06, 131); snare(g, 0.9, 0.7, -0.1, 0.06, 132)
        for (h in 0..7) for (i in 0 until (0.05 * R).toInt()) { hat.run(nz.next()); val v = hat.high * exp(-i / (0.012 * R)) * 0.35; g.add((h * 0.15 * R).toInt() + i, v * 0.8, v * 1.1) }
        val notes = doubleArrayOf(220.0, 261.6, 329.6, 110.0); val lp = Array(2) { Svf(2600.0, 0.8) }; val saws = Array(4) { Saws(doubleArrayOf(-10.0, 0.0, 10.0), 141 + it) }
        for (i in 0 until g.n) {
            val t = i.toDouble() / R; val e = 0.35 + 0.65 * exp(-(t % 0.3) / 0.12); var l = 0.0; var r = 0.0
            for (k in 0..3) { saws[k].next(notes[k]); l += saws[k].l; r += saws[k].r }
            lp[0].run(l); lp[1].run(r); g.add(i, lp[0].low * e * 0.45, lp[1].low * e * 0.45)
        }
        val b = Buf(1.9); var pos = g.n * 0.9; val nl = Noise(151); val nr = Noise(152); val hl = Svf(1000.0, 0.9); val hr = Svf(1000.0, 0.9); val len = 1.7
        for (i in 0 until (len * R).toInt()) {
            val t = i.toDouble() / R
            // The hand pulls hard, the record spins freely, and friction brings it to a stop.
            val v = 5.2 * smooth(t / 0.11) * (1 - t / len).pow(1.5) * (1 + 0.1 * sin(2 * PI * 5.5 * t))
            pos -= v; if (pos < 0) pos += g.n
            // At high speed several samples are averaged, or the treble would fold back as whistles.
            val taps = max(1, (v + 0.99).toInt()); var l = 0.0; var r = 0.0
            for (k in 0 until taps) {
                var x = pos + v * k / taps; if (x >= g.n) x -= g.n
                val j = x.toInt(); val f = x - j; val m = if (j + 1 >= g.n) 0 else j + 1
                l += g.l[j] * (1 - f) + g.l[m] * f; r += g.r[j] * (1 - f) + g.r[m] * f
            }
            if (i and 15 == 0) { val c = 300 + 1100 * v; hl.set(c, 0.9); hr.set(c * 1.07, 0.9) }
            hl.run(nl.next()); hr.run(nr.next())
            val e = min(1.0, v / 0.5); val hiss = 0.22 * min(1.0, v / 2.5)
            b.add(i, l / taps * e + hl.band * hiss, r / taps * e + hr.band * hiss)
        }
        room(b, 0.3, 0.7)
        return finish(b, 2.4, 0.8, 0.2)
    }
}

/**
 * Plays the pads over the mix. [play] and [stop] only leave a note; the sound thread picks it up in [mix].
 * Each pad has one voice, plus the last 3 ms of the one it replaced.
 */
class DjSampler {
    private companion object { const val CUT = 1f / 144; const val STOP = 1f / 900 }

    private val pads = DjSamples.names.size
    /** 0..1. */
    @Volatile var level = 0.8f

    // ---- notes for the sound thread ----
    /** A press, with the number of stops before it: a later stop ends it, an earlier one does not. */
    private class Press(val data: FloatArray, val after: Int)
    private val asked = AtomicReferenceArray<Press?>(pads)
    @Volatile private var stops = 0

    // ---- only for callers of play and stop; the sound thread never waits for them ----
    private val lock = Any()
    private val wanted = BooleanArray(pads)
    private val making = BooleanArray(pads)

    // ---- only for the sound thread ----
    private val voice = arrayOfNulls<FloatArray>(pads); private val at = IntArray(pads); private val gain = FloatArray(pads); private val after = IntArray(pads)
    private val last = arrayOfNulls<FloatArray>(pads); private val lastAt = IntArray(pads); private val lastGain = FloatArray(pads)
    private var vol = 0.8f
    @Volatile private var sounding = false

    /** True while something sounds or is about to; keep calling [mix] until it is false. */
    val busy: Boolean get() { if (sounding) return true; for (n in 0 until pads) if (asked.get(n) != null) return true; return false }

    /** Starts pad [n], or starts it again. A sound that is not calculated yet starts when it is, without holding up the caller. */
    fun play(n: Int) {
        if (n !in 0 until pads) return
        synchronized(lock) {
            if (DjSamples.ready(n)) { asked.set(n, Press(DjSamples.get(n).data, stops)); return }
            wanted[n] = true
            if (making[n]) return
            making[n] = true
        }
        thread(isDaemon = true, name = "dj-sampler") {
            val d = DjSamples.get(n).data
            synchronized(lock) { making[n] = false; if (wanted[n]) { wanted[n] = false; asked.set(n, Press(d, stops)) } }
        }
    }

    /** Fades everything out in about 20 ms. */
    fun stop() = synchronized(lock) {
        wanted.fill(false)
        for (n in 0 until pads) asked.set(n, null)
        stops++
    }

    /** Adds [frames] stereo frames of the sampler to [out]. */
    fun mix(out: FloatArray, frames: Int) {
        val count = stops
        if (!sounding) vol = level
        val v0 = vol; val dv = (level - v0) * min(1f, frames / 480f) / max(1, frames)
        var any = false
        for (n in 0 until pads) {
            // Two presses within 3 ms: the second waits for the next block, so the fade is never cut off.
            if (asked.get(n) != null && last[n] == null) {
                val d = asked.getAndSet(n, null)
                if (d != null) {
                    if (voice[n] != null) { last[n] = voice[n]; lastAt[n] = at[n]; lastGain[n] = gain[n] }
                    voice[n] = d.data; at[n] = 0; gain[n] = 1f; after[n] = d.after
                }
            }
            val o = last[n]
            if (o != null) {
                var g = lastGain[n]; var p = lastAt[n]; var i = 0
                while (i < frames && g > 0f && p + 1 < o.size) { val k = g * (v0 + dv * i); out[2 * i] += o[p] * k; out[2 * i + 1] += o[p + 1] * k; p += 2; g -= CUT; i++ }
                lastGain[n] = g; lastAt[n] = p
                if (g <= 0f || p + 1 >= o.size) last[n] = null
            }
            val d = voice[n]
            if (d != null) {
                var g = gain[n]; val s = if (after[n] < count) STOP else 0f; var p = at[n]; var i = 0
                while (i < frames && g > 0f && p + 1 < d.size) { val k = g * (v0 + dv * i); out[2 * i] += d[p] * k; out[2 * i + 1] += d[p + 1] * k; p += 2; g -= s; i++ }
                gain[n] = g; at[n] = p
                if (g <= 0f || p + 1 >= d.size) voice[n] = null
            }
            if (last[n] != null || voice[n] != null) any = true
        }
        vol = v0 + dv * frames
        sounding = any
    }
}
