package com.hassasin.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlinx.serialization.Serializable

/** A plugin on a track: which one, its sliders (0..1), and whether it is on. */
@Serializable
data class DjFx(val id: String, val p: List<Float> = emptyList(), val on: Boolean = true) { val kind get() = DjPlugs.of(id) }

/** What a plugin has to know about the song: its key (as in [DjInfo]), how loud the track is where it is loud, how far its tuning is from the usual one (half-tones). */
class DjPlace(val key: Int = -1, val top: Float = 0.1f, val tuning: Float = 0f)

/** One plugin at work. It changes stereo sound where it lies. Blocks come one after the other. */
abstract class DjPlug {
    /** [n] frames of [x] from frame [a] on; the block goes from beat [b0] to [b1] of the song. */
    abstract fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double)
    /** A whole piece at once. [beat]: the beat at each of its frames. */
    open fun all(x: FloatArray, beat: (Int) -> Double) { val n = x.size / 2; var a = 0; while (a < n) { val m = min(256, n - a); run(x, a, m, beat(a), beat(a + m)); a += m } }
}

/** The plugins there are. No Android in here. */
object DjPlugs {
    private const val R = DjEngine.RATE
    const val VOICE = 1; const val BEAT = 2; const val MUSIC = 4; private const val ALL = 7
    class Knob(val name: String, val start: Float, val show: (Float) -> String)
    /** [live]: can also work on what is being struck this moment. */
    class Kind(val id: String, val name: String, val what: String, val fits: Int, val live: Boolean, val knobs: List<Knob>, val styles: List<Pair<String, List<Float>>> = emptyList(), internal val make: (List<Float>, DjPlace) -> DjPlug)

    private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    private fun db(v: Float) = ((v - 0.5f) * 24).let { if (abs(it) < 0.3f) "0 dB" else "%+.0f dB".format(it) }
    private fun semis(v: Float, n: Int) = ((v - 0.5f) * 2 * n).roundToInt()
    private fun signed(n: Int) = if (n == 0) "0" else "%+d".format(n)
    private val STEPS = listOf("1/32" to 0.125, "1/16" to 0.25, "1/8" to 0.5, "1/8 dot" to 0.75, "1/4" to 1.0, "1/2" to 2.0)
    private fun step(v: Float) = STEPS[(v * (STEPS.size - 1)).roundToInt().coerceIn(0, STEPS.size - 1)]
    private fun k(name: String, start: Float, show: (Float) -> String = ::pct) = Knob(name, start, show)
    private val SCALES = listOf("Song's key", "Five notes", "All 12", "One note")

    /** In the order the sound goes through them. */
    val all: List<Kind> = listOf(
        Kind("clean", "Clean-up", "Silences what is left of the band between the words and shortens the echo behind them", VOICE, false, listOf(k("Between words", 0.7f), k("Less echo", 0.25f), k("Low cut", 0.35f) { if (it < 0.02f) "off" else "${(60 + it * 200).roundToInt()} Hz" })) { p, w -> Clean(p, w) },
        Kind("tune", "Autotune", "Pulls every sung note onto the notes of the song", VOICE, false,
            listOf(k("Speed", 0.6f) { v -> speed(v).let { if (it < 1) "instant" else "${it.roundToInt()} ms" } }, k("Strength", 1f), k("Notes", 0f) { SCALES[scale(it)] }, k("Pitch", 0.5f) { signed(semis(it, 12)) }, k("Voice", 0.5f) { v -> semis(v, 8).let { if (it == 0) "own" else if (it < 0) "deeper $it" else "lighter +$it" } }, k("Second voice", 0f)),
            listOf("Natural" to listOf(0.45f, 0.75f, 0f, 0.5f, 0.5f, 0f), "Pop" to listOf(0.75f, 1f, 0f, 0.5f, 0.5f, 0f), "Hard tune" to listOf(1f, 1f, 0f, 0.5f, 0.5f, 0f), "Robot" to listOf(1f, 1f, 1f, 0.5f, 0.38f, 0f), "Duet" to listOf(0.7f, 0.9f, 0f, 0.5f, 0.5f, 0.7f), "Deep" to listOf(0.7f, 1f, 0f, 0.2917f, 0.25f, 0f), "Octave down" to listOf(0.8f, 1f, 0f, 0f, 0.38f, 0f), "Tiny" to listOf(0.8f, 1f, 0f, 0.75f, 0.88f, 0f))) { p, w -> DjTuner(p, w) },
        Kind("eq", "EQ", "Louder or softer lows, middle and highs", ALL, true, listOf(k("Low cut", 0f) { if (it < 0.02f) "off" else "${cut(it).roundToInt()} Hz" }, k("Low", 0.5f, ::db), k("Middle", 0.5f, ::db), k("High", 0.5f, ::db)),
            listOf("Vocal clear" to listOf(0.35f, 0.4f, 0.58f, 0.62f), "Warm" to listOf(0f, 0.62f, 0.5f, 0.42f), "Phone" to listOf(1f, 0f, 0.8f, 0f), "More bass" to listOf(0f, 0.75f, 0.5f, 0.5f))) { p, _ -> Eq(p) },
        Kind("comp", "Compressor", "Makes loud and soft more even, so it stays in front", ALL, true, listOf(k("Amount", 0.45f), k("Punch", 0.35f) { "${(1 + it * 40).roundToInt()} ms" }, k("Mix", 1f))) { p, w -> Comp(p, w) },
        Kind("ess", "Softer S", "Takes the sharpness out of S and T", VOICE, true, listOf(k("Amount", 0.5f))) { p, _ -> Ess(p) },
        Kind("punch", "Punch", "Harder or softer strokes", BEAT or MUSIC, true, listOf(k("Attack", 0.7f, ::db), k("Ring", 0.5f, ::db))) { p, _ -> Punch(p) },
        Kind("drive", "Drive", "Warm to dirty, like a tube that is pushed", ALL, true, listOf(k("Drive", 0.35f), k("Tone", 0.7f), k("Mix", 0.8f))) { p, _ -> Drive(p) },
        Kind("lofi", "Lo-fi", "Old sampler and worn tape", ALL, true, listOf(k("Crush", 0.45f), k("Wobble", 0.3f), k("Dull", 0.5f))) { p, _ -> Lofi(p) },
        Kind("filter", "Filter", "Left takes the highs away, right the lows; it can move with the beat", ALL, true, listOf(k("Cut", 0.3f) { if (abs(it - 0.5f) < 0.03f) "open" else if (it < 0.5f) "lows ${pct((0.5f - it) * 2)}" else "highs ${pct((it - 0.5f) * 2)}" }, k("Ring", 0.3f), k("Move", 0f))) { p, _ -> Sweep(p) },
        Kind("chop", "Chop", "Cuts the sound into steps on the beat", ALL, true, listOf(k("Step", 0.2f) { step(it).first }, k("Length", 0.5f), k("Depth", 1f))) { p, _ -> Chop(p) },
        Kind("repeat", "Repeat", "Catches a bit at the end of the bars and repeats it", ALL, true, listOf(k("Step", 0.2f) { step(it).first }, k("Every", 0.34f) { "${1 shl (it * 3).roundToInt()} bars".replace("1 bars", "bar") }, k("Long", 0.34f) { "${1 shl (it * 3).roundToInt()} beats".replace("1 beats", "1 beat") })) { p, _ -> Repeat(p) },
        Kind("pump", "Pump", "Ducks with every beat, as if the kick pushed it away", ALL, true, listOf(k("Depth", 0.6f), k("Release", 0.55f))) { p, _ -> Pump(p) },
        Kind("wide", "Double", "The same voice sung twice more, left and right", ALL, true, listOf(k("Amount", 0.5f), k("Loose", 0.4f))) { p, _ -> Wide(p) },
        Kind("echo", "Echo", "Repeats in time with the song", ALL, true, listOf(k("Time", 0.6f) { step(it).first }, k("Repeats", 0.4f), k("Mix", 0.3f))) { p, _ -> Echo(p) },
        Kind("space", "Reverb", "A room around it, from small to a hall", ALL, true, listOf(k("Size", 0.5f), k("Mix", 0.25f), k("Dark", 0.4f))) { p, _ -> Space(p) },
    )
    private val byId = all.associateBy { it.id }
    fun of(id: String) = byId[id]
    private fun rank(f: DjFx) = all.indexOfFirst { it.id == f.id }
    /** [l] with [f] in its right place; one of each kind. */
    fun with(l: List<DjFx>, f: DjFx) = (l.filter { it.id != f.id } + f).sortedBy(::rank)
    fun new(id: String) = DjFx(id, of(id)!!.knobs.map { it.start })
    fun knob(f: DjFx, k: Int) = f.p.getOrElse(k) { f.kind?.knobs?.getOrNull(k)?.start ?: 0.5f }
    private fun ready(f: DjFx) = f.kind!!.let { x -> x.knobs.indices.map { knob(f, it).coerceIn(0f, 1f) } }
    fun make(l: List<DjFx>, w: DjPlace, live: Boolean = false): List<DjPlug> = l.filter { it.on && it.kind != null && (!live || it.kind!!.live) }.sortedBy(::rank).map { it.kind!!.make(ready(it), w) }

    /** Whole chains for one tap. */
    class Chain(val name: String, val fits: Int, val l: List<DjFx>)
    private fun f(id: String, vararg p: Float) = DjFx(id, p.toList())
    val chains = listOf(
        Chain("Lead vocal", VOICE, listOf(f("clean", 0.7f, 0.2f, 0.35f), f("tune", 0.45f, 0.75f, 0f, 0.5f, 0.5f, 0f), f("eq", 0.3f, 0.42f, 0.56f, 0.6f), f("comp", 0.45f, 0.25f, 1f), f("ess", 0.45f), f("echo", 0.6f, 0.25f, 0.14f), f("space", 0.4f, 0.16f, 0.4f))),
        Chain("Hard Autotune", VOICE, listOf(f("clean", 0.8f, 0.4f, 0.4f), f("tune", 1f, 1f, 0f, 0.5f, 0.5f, 0f), f("eq", 0.4f, 0.4f, 0.6f, 0.66f), f("comp", 0.6f, 0.15f, 1f), f("ess", 0.6f), f("wide", 0.35f, 0.3f), f("echo", 0.8f, 0.35f, 0.2f), f("space", 0.55f, 0.2f, 0.3f))),
        Chain("Deep house voice", VOICE, listOf(f("clean", 0.8f, 0.5f, 0.3f), f("tune", 0.8f, 1f, 0f, 0f, 0.38f, 0f), f("eq", 0.3f, 0.45f, 0.5f, 0.4f), f("comp", 0.5f, 0.3f, 1f), f("echo", 0.6f, 0.4f, 0.22f), f("space", 0.6f, 0.25f, 0.6f))),
        Chain("Wash-out", ALL, listOf(f("filter", 0.72f, 0.2f, 0f), f("echo", 0.8f, 0.6f, 0.45f), f("space", 0.95f, 0.65f, 0.3f))),
        Chain("Chopped", ALL, listOf(f("chop", 0.2f, 0.5f, 1f), f("echo", 0.6f, 0.3f, 0.2f))),
        Chain("Telephone", VOICE or MUSIC, listOf(f("eq", 1f, 0f, 0.8f, 0f), f("drive", 0.5f, 0.6f, 0.9f))),
        Chain("Big drums", BEAT, listOf(f("eq", 0f, 0.6f, 0.46f, 0.58f), f("comp", 0.55f, 0.6f, 0.7f), f("punch", 0.72f, 0.5f), f("drive", 0.25f, 0.8f, 0.6f))),
        Chain("Dusty", BEAT or MUSIC, listOf(f("lofi", 0.45f, 0.35f, 0.55f), f("comp", 0.5f, 0.3f, 1f))),
        Chain("Pumping", MUSIC or BEAT, listOf(f("pump", 0.7f, 0.55f))),
    )

    /**
     * [n] frames of a track with its plugins on, from place [at] on. [read] gives the track; so much before is heard too that every echo is already there.
     * [beat]: the beat at a place of the song.
     */
    fun render(l: List<DjFx>, w: DjPlace, at: Long, n: Int, read: (Long, Int) -> FloatArray, beat: (Long) -> Double): FloatArray {
        val c = make(l, w); if (c.isEmpty()) return read(at, n)
        val pre = (if (l.any { it.on && (it.id == "echo" || it.id == "space" || it.id == "repeat") }) 3 * R else R); val post = if (l.any { it.on && it.id == "tune" }) R / 5 else 0
        val x = read(at - pre, pre + n + post); for (p in c) p.all(x) { beat(at - pre + it) }; return x.copyOfRange(pre * 2, (pre + n) * 2)
    }

    /** The same for a loop that goes round every [beats] beats: what rings on past its end is already there at its beginning. */
    fun round(l: List<DjFx>, w: DjPlace, x: FloatArray, beats: Double): FloatArray {
        val c = make(l, w); if (c.isEmpty()) return x; val n = x.size / 2; val times = max(2, 1 + (2 * R + n - 1) / n) + 1; val y = FloatArray(x.size * times) { x[it % x.size] }
        for (p in c) p.all(y) { it * beats / n }; return y.copyOfRange(x.size * (times - 2), x.size * (times - 1))
    }
    /** The same for a sound that is heard once. */
    fun once(l: List<DjFx>, w: DjPlace, x: FloatArray, beats: Double): FloatArray { val c = make(l, w); if (c.isEmpty()) return x; val n = x.size / 2; val y = x.copyOf(x.size + (if (l.any { it.on && (it.id == "echo" || it.id == "space") }) 5 * R else 0)); for (p in c) p.all(y) { it * beats / n }; return y }

    /** How loud a track is where it is loud: nine tenths of it are quieter. */
    fun level(x: FloatArray): Float { val l = FloatArray(x.size / 2048) { k -> var s = 0f; for (j in k * 2048 until k * 2048 + 2048) s += x[j] * x[j]; sqrt(s / 2048) }; val top = l.maxOrNull() ?: return 0.1f; l.sort(); return max(l[l.size * 9 / 10], top * 0.4f).coerceAtLeast(0.004f) }

    // ---- what they are made of ----

    private fun speed(v: Float) = if (v > 0.98f) 0f else 400f * (1 - v).pow(2.2f) + 2
    internal fun glide(v: Float) = speed(v)
    internal fun scale(v: Float) = (v * 3).roundToInt().coerceIn(0, 3)
    private fun cut(v: Float) = 30.0 * 20.0.pow(v.toDouble())
    private fun follow(ms: Float) = exp(-1 / (ms * R / 1000)).toFloat()
    private fun exp(x: Float) = kotlin.math.exp(x.toDouble())

    /** Two poles, two zeros, for both ears. */
    internal class Bi { private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0; private val z = DoubleArray(4)
        fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) = also { it.b0 = b0 / a0; it.b1 = b1 / a0; it.b2 = b2 / a0; it.a1 = a1 / a0; it.a2 = a2 / a0 }
        fun low(hz: Double, q: Double = 0.707) = trig(hz, q) { c, a -> set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }
        fun high(hz: Double, q: Double = 0.707) = trig(hz, q) { c, a -> set((1 + c) / 2, -1 - c, (1 + c) / 2, 1 + a, -2 * c, 1 - a) }
        fun peak(hz: Double, q: Double, db: Double) = trig(hz, q) { c, a -> val g = 10.0.pow(db / 40); set(1 + a * g, -2 * c, 1 - a * g, 1 + a / g, -2 * c, 1 - a / g) }
        fun shelf(hz: Double, db: Double, up: Boolean) = trig(hz, 0.707) { c0, al -> val g = 10.0.pow(db / 40); val s = 2 * sqrt(g) * al; val c = if (up) -c0 else c0; val k = if (up) -1 else 1
            set(g * ((g + 1) - (g - 1) * c + s), k * 2 * g * ((g - 1) - (g + 1) * c), g * ((g + 1) - (g - 1) * c - s), (g + 1) + (g - 1) * c + s, k * -2.0 * ((g - 1) + (g + 1) * c), (g + 1) + (g - 1) * c - s) }
        private inline fun trig(hz: Double, q: Double, f: (Double, Double) -> Unit): Bi { val w = 2 * PI * min(hz, R * 0.45) / R; f(cos(w), sin(w) / 2 / q); return this }
        fun run(v: Float, c: Int): Float { val x = v + 1e-20; val y = b0 * x + z[c * 2]; z[c * 2] = b1 * x - a1 * y + z[c * 2 + 1]; z[c * 2 + 1] = b2 * x - a2 * y; return y.toFloat() }
        fun run(x: FloatArray, a: Int, n: Int) { for (i in a until a + n) { x[i * 2] = run(x[i * 2], 0); x[i * 2 + 1] = run(x[i * 2 + 1], 1) } }
    }

    private class Eq(p: List<Float>) : DjPlug() {
        private val l = listOfNotNull(if (p[0] < 0.02f) null else Bi().high(cut(p[0])), if (p[0] < 0.02f) null else Bi().high(cut(p[0]), 1.0), half(p[1])?.let { Bi().shelf(140.0, it, false) }, half(p[2])?.let { Bi().peak(1800.0, 0.6, it) }, half(p[3])?.let { Bi().shelf(7000.0, it, true) })
        private fun half(v: Float) = ((v - 0.5) * 24).takeIf { abs(it) >= 0.3 }
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (f in l) f.run(x, a, n) }
    }

    private class Comp(private val p: List<Float>, w: DjPlace) : DjPlug() {
        private var e = 0f; private var g = 1f; private val up = follow(1 + p[1] * 40); private val down = follow(140f); private val rms = follow(6f); 
        // It works from the loudness of its own track, so a quiet one and a loud one are pressed alike, and what it takes away it gives back.
        private val thr = 20 * log10(w.top.coerceIn(0.003f, 0.7f)) + 5 - 20 * p[0]; private fun less(over: Float) = if (over <= -4) 0f else -0.72f * (if (over < 4) (over + 4) * (over + 4) / 16 else over); private val made = 10f.pow(-0.85f * less(20 * p[0] - 5) / 20)
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) { val l = x[i * 2]; val r = x[i * 2 + 1]; val s = max(l * l, r * r); e = s + (e - s) * rms
            val over = 10 * log10(e + 1e-9f) - thr; val to = if (over <= -4) 1f else 10f.pow(less(over) / 20); g = to + (g - to) * (if (to < g) up else down); val v = 1 - p[2] + p[2] * g * made; x[i * 2] = l * v; x[i * 2 + 1] = r * v } }
    }

    private class Ess(p: List<Float>) : DjPlug() {
        private val hp = Bi().high(5200.0); private var h = 0f; private var f = 0f; private var g = 1f; private val at = follow(1f); private val out = follow(40f); private val most = p[0]
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) { val hl = hp.run(x[i * 2], 0); val hr = hp.run(x[i * 2 + 1], 1); val s = hl * hl + hr * hr; val t = x[i * 2] * x[i * 2] + x[i * 2 + 1] * x[i * 2 + 1]; h = s + (h - s) * at; f = t + (f - t) * out
            // Sharp: more above 5 kHz than there is below.
            val much = h / (f + 1e-7f); val to = if (much < 0.15f) 1f else (0.15f / much).pow(0.5f * most * 1.6f).coerceAtLeast(0.12f); g = to + (g - to) * (if (to < g) at else out); x[i * 2] -= hl * (1 - g); x[i * 2 + 1] -= hr * (1 - g) } }
    }

    private class Punch(p: List<Float>) : DjPlug() {
        private var q = 0f; private var s = 0f; private var t = 0f; private val a0 = (p[0] - 0.5f) * 2; private val r0 = (p[1] - 0.5f) * 2; private val f1 = follow(1f); private val f2 = follow(25f); private val f3 = follow(60f); private val f4 = follow(400f); private var u = 0f; private var g = 1f; private val sm = follow(0.7f)
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) { val v = max(abs(x[i * 2]), abs(x[i * 2 + 1])); q = v + (q - v) * (if (v > q) f1 else f3); s = v + (s - v) * (if (v > s) f2 else f3); t = v + (t - v) * (if (v > t) f1 else f4); u = v + (u - v) * (if (v > u) f1 else f3)
            val hit = ln((q + 1e-4f) / (s + 1e-4f)).coerceIn(0f, 1.6f); val ring = ln((t + 1e-4f) / (u + 1e-4f)).coerceIn(0f, 1.6f); val to = kotlin.math.exp(hit * a0 * 0.8f + ring * r0 * 0.7f).coerceIn(0.15f, 2.6f); g = to + (g - to) * sm; x[i * 2] *= g; x[i * 2 + 1] *= g } }
    }

    private class Drive(private val p: List<Float>) : DjPlug() {
        private val k = 1 + p[0] * p[0] * 30; private val lp = Bi().low(1200.0 * 14.0.pow(p[1].toDouble())); private val dc = Bi().high(20.0); private val out = 0.2f / tanh(0.2f * k)
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) for (c in 0..1) { val v = x[i * 2 + c]; val w = dc.run(lp.run((tanh(v * k + 0.12f) - tanh(0.12f)) * out, c), c); x[i * 2 + c] = v * (1 - p[2]) + w * p[2] } }
    }

    /** A line of sound that can be read anywhere between two samples. */
    internal class Line(n: Int) { private val m = Integer.highestOneBit(n) * 2; private val x = FloatArray(m * 2); private var w = 0
        fun put(l: Float, r: Float) { x[w * 2] = l; x[w * 2 + 1] = r; w = (w + 1) and (m - 1) }
        fun get(back: Float, c: Int): Float { val f = back.toInt(); val t = back - f; val a = (w - 1 - f) and (m - 1); val b = (a - 1) and (m - 1); return x[a * 2 + c] * (1 - t) + x[b * 2 + c] * t }
    }

    private class Lofi(p: List<Float>) : DjPlug() {
        private val every = 1 + p[0] * p[0] * 14; private val bits = 2f.pow(15 - p[0] * 9); private val lp = Bi().low(16000 * 0.09.pow(p[2].toDouble())); private val hp = Bi().high(30.0 + 150 * p[2]); private val line = Line(4096); private val deep = p[1] * p[1] * 130; private var at = 0f; private var hl = 0f; private var hr = 0f
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) { line.put(x[i * 2], x[i * 2 + 1]); val t = (b0 + (b1 - b0) * (i - a) / n) * 0.5; val d = (deep * (1.2 + sin(2 * PI * 0.55 * t) + 0.12 * sin(2 * PI * 6.3 * t))).toFloat(); val l = if (deep < 0.5f) x[i * 2] else line.get(d, 0); val r = if (deep < 0.5f) x[i * 2 + 1] else line.get(d, 1)
            at += 1; if (at >= every) { at -= every; hl = (l * bits).roundToInt() / bits; hr = (r * bits).roundToInt() / bits }; x[i * 2] = hp.run(lp.run(hl, 0), 0); x[i * 2 + 1] = hp.run(lp.run(hr, 1), 1) } }
    }

    private class Sweep(private val p: List<Float>) : DjPlug() {
        private val s = DoubleArray(8); private var last = Float.NaN
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val k = 1 / (0.6 + p[1] * p[1] * 6)
            fun where(b: Double): Float { return (p[0] + p[2] * 0.45f * sin(2 * PI * b / 8).toFloat()).coerceIn(0f, 1f) }
            val v1 = where(b1); val v0 = if (last.isNaN()) where(b0) else last; last = v1; var g = 0.0; var a1 = 0.0; var a2 = 0.0; var a3 = 0.0; var low = true; var dry = 0f
            for (i in 0 until n) { if (i % 16 == 0) { val v = v0 + (v1 - v0) * i / n; low = v < 0.5f; val d = abs(v - 0.5f) * 2; dry = (1 - d / 0.08f).coerceIn(0f, 1f); val hz = if (low) 18000 * 0.007.pow(d.toDouble()) else 20 * 350.0.pow(d.toDouble()); g = kotlin.math.tan(PI * min(hz, 20000.0) / R); a1 = 1 / (1 + g * (g + k)); a2 = g * a1; a3 = g * a2 }
                for (c in 0..1) { val q = (a + i) * 2 + c; val u = x[q].toDouble(); val v3 = u - s[c * 2 + 1]; val z1 = a1 * s[c * 2] + a2 * v3; val z2 = s[c * 2 + 1] + a2 * s[c * 2] + a3 * v3; s[c * 2] = 2 * z1 - s[c * 2]; s[c * 2 + 1] = 2 * z2 - s[c * 2 + 1]; val w = if (low) z2 else u - k * z1 - z2; x[q] = (w * (1 - dry) + u * dry).toFloat() } } }
    }

    private class Chop(private val p: List<Float>) : DjPlug() {
        private var g = -1f; private val sm = follow(1.6f)
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val s = step(p[0]).second; for (i in 0 until n) { val f = ((b0 + (b1 - b0) * i / n + 1e-6) / s).let { it - floor(it) }; val to = if (f < 0.12 + 0.8 * p[1]) 1f else 1 - p[2]; g = if (g < 0) to else to + (g - to) * sm; x[(a + i) * 2] *= g; x[(a + i) * 2 + 1] *= g } }
    }

    private class Repeat(p: List<Float>) : DjPlug() {
        private val s = step(p[0]).second; private val every = 4 shl (p[1] * 3).roundToInt(); private val long = min(every.toDouble(), (1 shl (p[2] * 3).roundToInt()).toDouble()); private val line = Line(1 shl 18); private var from = 0; private var len = 0; private var k = 0; private var g = 0f
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val per = (b1 - b0) / n; if (per <= 0) return
            for (i in 0 until n) { val q = a + i; line.put(x[q * 2], x[q * 2 + 1]); val b = (b0 + per * i + 1e-6).mod(every.toDouble()); val on = b >= every - long
                // The first step is heard as it is; it is what comes again.
                if (!on) { len = 0; g = max(0f, g - 1f / 240); continue }
                if (len == 0) { len = (s / per).roundToInt().coerceIn(64, 120_000); k = 0 }
                if (k >= len) { val e = k % len; val back = (k - e).toFloat(); val w = min(1f, min(e / 96f, (len - e) / 96f)); x[q * 2] = line.get(back, 0) * w; x[q * 2 + 1] = line.get(back, 1) * w }
                k++ } }
    }

    private class Pump(private val p: List<Float>) : DjPlug() {
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val r = 0.25 + 0.7 * p[1]; for (i in 0 until n) { val f = (b0 + (b1 - b0) * i / n).let { it - floor(it) }; val u = if (f > 0.985) (1 - f) / 0.015 else (f / r).coerceIn(0.0, 1.0); val g = 1 - p[0] * (1 - u * u * (3 - 2 * u)).toFloat(); x[(a + i) * 2] *= g; x[(a + i) * 2 + 1] *= g } }
    }

    private class Wide(private val p: List<Float>) : DjPlug() {
        private val line = Line(4096); private val hp = Bi().high(180.0)
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val d = 40 + 220 * p[1]; for (i in a until a + n) { val t = (b0 + (b1 - b0) * (i - a) / n) * 0.5; val l = x[i * 2]; val r = x[i * 2 + 1]; val m = hp.run((l + r) * 0.5f, 0); line.put(m, m); val u = line.get((750 + d * sin(2 * PI * 0.43 * t)).toFloat(), 0); val v = line.get((1130 + d * sin(2 * PI * 0.57 * t + 1.7)).toFloat(), 0); val g = p[0] * 0.75f; x[i * 2] = l + (u - v * 0.25f) * g; x[i * 2 + 1] = r + (v - u * 0.25f) * g } }
    }

    private class Echo(private val p: List<Float>) : DjPlug() {
        private val line = Line(1 shl 17); private val lp = Bi().low(4200.0); private val hp = Bi().high(220.0); private var d = 0f
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { val per = (b1 - b0) / n; if (per > 0) { val to = (step(p[0]).second / per).toFloat().coerceIn(64f, 260_000f / 2); d = if (d == 0f || abs(to - d) > 400) to else d + (to - d) * 0.02f }; if (d == 0f) return; val fb = p[1] * 0.85f
            for (i in a until a + n) { val l = line.get(d, 0); val r = line.get(d, 1); val el = hp.run(lp.run(l, 0), 0); val er = hp.run(lp.run(r, 1), 1); val m = (x[i * 2] + x[i * 2 + 1]) * 0.5f
                // It goes from one side to the other.
                line.put(m + er * fb, el * fb + m * 0.15f); x[i * 2] += el * p[2]; x[i * 2 + 1] += er * p[2] } }
    }

    private class Space(private val p: List<Float>) : DjPlug() {
        private val len = intArrayOf(1687, 1873, 2017, 2203, 2399, 2593, 2801, 3067); private val b = Array(8) { FloatArray(len[it]) }; private val at = IntArray(8); private val lp = FloatArray(8); private val o = FloatArray(8)
        private val ap = Array(4) { FloatArray(intArrayOf(241, 337, 613, 739)[it]) }; private val ai = IntArray(4); private val hp = Bi().high(160.0); private val pre = Line(8192)
        private val sec = 0.35 + 4.2 * p[0] * p[0]; private val g = FloatArray(8) { 10.0.pow(-3 * len[it] / (sec * R)).toFloat() }; private val soft = 0.12f + 0.72f * p[2]; private val wait = 240 + 1200 * p[0]
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) { for (i in a until a + n) { val m = hp.run((x[i * 2] + x[i * 2 + 1]) * 0.5f, 0); pre.put(m, m); var v = pre.get(wait, 0) * 0.35f
            for (k in 0..3) { val z = ap[k][ai[k]]; val w = v + z * 0.6f; ap[k][ai[k]] = w; v = z - w * 0.6f; if (++ai[k] == ap[k].size) ai[k] = 0 }
            var s = 0f; for (k in 0..7) { val q = b[k][at[k]]; lp[k] = q + (lp[k] - q) * soft; o[k] = lp[k] * g[k]; s += o[k] }; s *= 0.25f
            // Every line feeds all the others.
            for (k in 0..7) { b[k][at[k]] = o[k] - s + (if (k % 2 == 0) v else -v); if (++at[k] == len[k]) at[k] = 0 }
            val wl = o[0] + o[2] - o[5] + o[7]; val wr = o[1] + o[3] - o[4] + o[6]; val d = 1 - p[1] * 0.45f; x[i * 2] = x[i * 2] * d + wl * p[1] * 1.3f; x[i * 2 + 1] = x[i * 2 + 1] * d + wr * p[1] * 1.3f } }
    }

    /** What the splitter left of the band goes, and the tail behind a word gets shorter. */
    private class Clean(private val p: List<Float>, private val w: DjPlace) : DjPlug() {
        override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) {}
        override fun all(x: FloatArray, beat: (Int) -> Double) {
            if (p[2] >= 0.02f) { val hz = 60.0 + p[2] * 200; Bi().high(hz, 0.54).run(x, 0, x.size / 2); Bi().high(hz, 1.3).run(x, 0, x.size / 2) }
            val n = x.size / 512; if (n < 8) return; val l = FloatArray(n) { k -> var s = 0f; for (j in k * 512 until k * 512 + 512) s += x[j] * x[j]; sqrt(s / 512) }
            // The strongest moment around decides what is a word: a tail is far under the word before it.
            val top = w.top; val edge = top * (0.03f + 0.09f * p[0]); val low = 1 - p[0]; val g = FloatArray(n); var near = 0f; var v = low; val fall = 0.5f.pow(256f / R / 0.09f)
            for (k in 0 until n) {
                near = max(l[k], near * fall); var on = false; for (j in max(0, k - 14)..min(n - 1, k + 5)) if (l[j] > edge) { on = true; break }
                var to = if (on) 1f else low * low * 0.5f; if (on && p[1] > 0.01f) { val under = l[k] / (near + 1e-6f); if (under < 0.35f) to = min(to, (under / 0.35f).pow(p[1] * 1.6f)) }
                v = if (to > v) min(to, v + 0.35f) else max(to, v - 0.06f); g[k] = v }
            for (i in 0 until x.size / 2) { val q = i / 256f - 0.5f; val k = floor(q).toInt(); val t = q - k; val a = g[k.coerceIn(0, n - 1)]; val b = g[(k + 1).coerceIn(0, n - 1)]; val e = a + (b - a) * t; x[i * 2] *= e; x[i * 2 + 1] *= e }
        }
    }
}

/**
 * Autotune: hears the note that is sung, says which one it should be, and moves the voice there wave by wave, so that it stays the same voice.
 */
class DjTuner(private val p: List<Float>, private val w: DjPlace) : DjPlug() {
    companion object {
        private const val R = DjEngine.RATE; private const val HOP = 240; private const val LOW = 65f; private const val HIGH = 900f
        /** The note (as on a piano, with parts of half-tones) in every [HOP] frames of [x], 0 = none. */
        fun notes(x: FloatArray): FloatArray {
            val n = x.size / 2; val f = n / HOP + 1; val q = R / 4; val lp = DjPlugs.Bi().low(1500.0); val lp2 = DjPlugs.Bi().low(1500.0)
            val y = FloatArray(n / 4) ; for (i in 0 until n) { val v = lp2.run(lp.run((x[i * 2] + x[i * 2 + 1]) * 0.5f, 0), 0); if (i % 4 == 3 && i / 4 < y.size) y[i / 4] = v }
            val a = (q / HIGH).toInt(); val z = (q / LOW).toInt() + 1; val win = 320; val d = FloatArray(z + 2); val out = FloatArray(f)
            for (t in 0 until f) { val c = t * HOP / 4 - (win + z) / 2 + 6; if (c < 0 || c + win + z + 2 >= y.size) continue
                var e = 0f; for (i in c until c + win) e += y[i] * y[i]; if (e / win < 1.5e-6f) continue
                var sum = 0f; var least = 9f; var best = -1; var hit = -1
                for (l in 1..z + 1) { var s = 0f; var i = 0; while (i < win) { val v = y[c + i] - y[c + i + l]; s += v * v; i++ }; sum += s; d[l] = if (sum > 0) s * l / sum else 1f }
                for (l in max(2, a)..z) if (d[l] < least) { least = d[l]; best = l }
                // The first dip that is about as deep as the deepest: two waves look alike too, and half a wave nearly does when its overtone is strong.
                if (least < 0.28f) for (l in max(2, a)..z) if (d[l] <= d[l + 1] && d[l] <= d[l - 1] && d[l] < least + 0.045f) { hit = l; break }
                if (least >= 0.28f) continue; val l = if (hit > 0) hit else best
                val u = d[l - 1]; val v = d[l]; val r = d[l + 1]; val k = u - 2 * v + r; val lag = l + (if (k > 1e-9f) ((u - r) / 2 / k).coerceIn(-0.5f, 0.5f) else 0f)
                out[t] = 69 + 12 * (ln(q / lag / 440f) / ln(2f)) }
            // One wrong octave between right ones, and single hits in the noise.
            val s = out.copyOf(); for (t in 2 until f - 2) { val near = floatArrayOf(out[t - 2], out[t - 1], out[t + 1], out[t + 2]).filter { it > 0 }.sorted(); if (out[t] > 0 && near.size < 2) s[t] = 0f; if (near.size >= 3) { val m = near[near.size / 2]; if (out[t] == 0f || abs(out[t] - m) > 5) s[t] = if (abs(near.first() - near.last()) < 2) m else 0f } }
            return s
        }
        /** How far the singing lies off the usual tuning, in half-tones. */
        fun tuning(m: FloatArray): Float { var a = 0.0; var b = 0.0; for (t in 1 until m.size) if (m[t] > 0 && abs(m[t] - m[t - 1]) < 0.12f) { val f = 2 * PI * m[t]; a += cos(f); b += sin(f) }; val s = sqrt(a * a + b * b); val n = m.count { it > 0 }; return if (n < 50 || s < n * 0.12) 0f else (kotlin.math.atan2(b, a) / 2 / PI).toFloat() }
        /** Whether note [k] (0 = C) belongs to what is allowed. */
        fun allowed(k: Int, key: Int, scale: Int): Boolean { if (key < 0 || scale == 2) return true; val r = Math.floorMod(k - key, 12); val minor = key >= 12; return when (scale) { 3 -> r == 0; 1 -> if (minor) r in intArrayOf(0, 3, 5, 7, 10) else r in intArrayOf(0, 2, 4, 7, 9); else -> if (minor) r in intArrayOf(0, 2, 3, 5, 7, 8, 10) else r in intArrayOf(0, 2, 4, 5, 7, 9, 11) } }
    }
    override fun run(x: FloatArray, a: Int, n: Int, b0: Double, b1: Double) {}

    /** The sung notes, and where they were moved to: for the tests and the screen. */
    var heard = FloatArray(0); private set
    var moved = FloatArray(0); private set

    override fun all(x: FloatArray, beat: (Int) -> Double) {
        val n = x.size / 2; if (n < 4800) return; val m = notes(x); heard = m; val scale = DjPlugs.scale(p[2]); val key = if (w.key < 0) -1 else w.key
        val ms = DjPlugs.glide(p[0]); val slow = if (ms <= 0f) 0f else kotlin.math.exp(-HOP / (ms * R / 1000)); val up = ((p[3] - 0.5f) * 24).roundToInt(); val by = FloatArray(m.size); val third = FloatArray(m.size)
        var note = -1; var c = 0f; var rest = 0
        for (t in m.indices) {
            if (m[t] <= 0) { if (++rest > 8) { note = -1; c = 0f }; by[t] = c * p[1] + up; third[t] = by[t]; continue }
            val v = m[t] - w.tuning; val near = (floor(v).toInt() - 12..floor(v).toInt() + 13).filter { allowed(it, key, scale) }.minByOrNull { abs(it - v) } ?: v.roundToInt()
            // It holds a note until the voice is clearly on the next one, else it would flutter between two.
            if (note < 0 || near != note && abs(near - v) < abs(note - v) - 0.24f) note = near
            val want = (note - v).coerceIn(-7f, 7f); c = if (rest > 8) want * (if (ms <= 0f) 1f else 0.5f) else want + (c - want) * slow; rest = 0
            by[t] = c * p[1] + up
            // The second voice sings two notes of the scale higher.
            if (p[5] > 0.01f) { var k = note; var s = 0; while (s < 2 && k < note + 5) { k++; if (allowed(k, key, if (scale == 0) 0 else scale)) s++ }; third[t] = by[t] + (k - note) }
        }
        moved = FloatArray(m.size) { if (m[it] > 0) m[it] + by[it] else 0f }
        val f = 2f.pow(((p[4] - 0.5f) * 16).roundToInt() / 12f); if (by.all { abs(it) < 0.01f } && f == 1f && p[5] <= 0.01f) return
        val a = marks(x, m); val y = FloatArray(x.size); sing(x, a, m, by, f, 1f, y); if (p[5] > 0.01f) sing(x, a, m, third, f * 1.03f, p[5] * 0.6f, y); y.copyInto(x)
    }

    /** Where the waves of the voice begin: one mark for each; every 5 ms where there is no note. */
    private fun marks(x: FloatArray, m: FloatArray): IntArray {
        val n = x.size / 2; val lp = DjPlugs.Bi().low(900.0); val y = FloatArray(n) { lp.run((x[it * 2] + x[it * 2 + 1]) * 0.5f, 0) }; val out = ArrayList<Int>(n / 200); var a = 0; var sung = false; out += 0
        while (true) {
            val v = m[min(m.size - 1, a / HOP)]; if (v <= 0) { a += 240; if (a >= n) break; out += a; sung = false; continue }
            val t = R / (440 * 2f.pow((v - 69) / 12)); val at: Int
            if (!sung) { var best = -9f; var k = a + 1; for (q in a + 24 until min(n, a + t.toInt() + 24)) if (y[q] > best) { best = y[q]; k = q }; at = k; sung = true }
            else { // The place that looks most like one wave ago.
                val w = (t * 0.5f).toInt(); val r = max(2, (t * 0.12f).toInt()); val c = a + t.roundToInt(); if (c + r + w >= n || a - w < 0) at = c else { var best = -1e9f; var k = c; for (q in c - r..c + r) { var s = 0f; var e = 1e-9f; var i = -w; while (i < w) { val u = y[q + i]; s += u * y[a + i]; e += u * u; i += 3 }; val g = s / sqrt(e) * (1 - 0.06f * abs(q - c) / r); if (g > best) { best = g; k = q } }; at = k } }
            a = max(a + 24, at); if (a >= n) break; out += a
        }
        return out.toIntArray()
    }

    /** Lays the waves down again, closer together or farther apart: higher or lower. [f]: every wave itself is played this much faster: a smaller mouth. */
    private fun sing(x: FloatArray, a: IntArray, m: FloatArray, by: FloatArray, f: Float, gain: Float, y: FloatArray) {
        val n = x.size / 2; var s = a[0].toDouble(); var k = 0
        while (k < a.size - 1 && s < n) {
            while (k < a.size - 2 && abs(a[k + 1] - s) <= abs(a[k] - s)) k++
            val t = min(m.size - 1, a[k] / HOP); val sung = m[t] > 0; val r = if (sung) 2f.pow(by[t] / 12) else 1f; val len = a[k + 1] - a[k]; val left = if (k > 0) a[k] - a[k - 1] else len; val g0 = gain * (if (sung) (1 / r).pow(0.55f) else 1f); val h = if (sung) f else 1f
            if (gain == 1f || sung) { val at = floor(s).toInt(); val u = (s - at).toFloat(); val l0 = (left / h).toInt(); val l1 = (len / h).toInt()
                for (i in -l0..l1) { val o = at + i; if (o < 0 || o >= n) continue; val e = if (i < 0) 1 + i / l0.toFloat() else 1 - i / l1.toFloat().coerceAtLeast(1f); val v = (0.5f - 0.5f * cos(PI * e).toFloat()) * g0; val q = a[k] + (i - u) * h; val j = floor(q).toInt(); if (j < 0 || j + 1 >= n) continue; val z = q - j
                    y[o * 2] += (x[j * 2] + (x[j * 2 + 2] - x[j * 2]) * z) * v; y[o * 2 + 1] += (x[j * 2 + 1] + (x[j * 2 + 3] - x[j * 2 + 1]) * z) * v } }
            s += (len / r).toDouble(); if (k == a.size - 2 && s > a[k + 1]) break
        }
    }
}
