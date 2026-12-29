package com.hassasin.music

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlin.math.tanh

/** The recorded sounds the beats are made of: drums, 808s tuned to every key, tabla, keys. All of them public domain (assets/beats/LICENSES.txt). */
object DjKit {
    class Hit(val ch: Int, val x: ShortArray, val name: String = "") { val n get() = x.size / ch; /** See [DjTrack]. */ val track = DjTrack.of(name)
        /** Brings sounds that do the same to the same loudness, so that choosing another one does not make the beat weak. */
        val trim: Float by lazy(LazyThreadSafetyMode.PUBLICATION) { val want = EVEN[DjKits.role(name)]; if (want == null) 1f else 10f.pow((want - loud()) / 20).coerceIn(0.55f, 2.2f) }
        /** How loud it is to the ear, in dB: over its first fifth of a second, half as a big speaker plays it and half as a phone does. */
        fun loud(): Float { val m = min(n, 9600); val k = DjPlugs.Bi().shelf(1500.0, 4.0, true); val a = DjPlugs.Bi().high(38.0); val b = DjPlugs.Bi().high(200.0); val c = DjPlugs.Bi().high(200.0); var big = 0.0; var small = 0.0
            for (i in 0 until m) { val v = a.run(k.run((x[i * ch] + x[i * ch + ch - 1]) / 65534f, 0), 0); big += v * v; val w = c.run(b.run(v, 0), 0); small += w * w }
            return (5 * kotlin.math.log10(big / 9600 + 1e-9) + 5 * kotlin.math.log10(small / 9600 + 1e-9)).toFloat() } }
    /** What [Hit.loud] is for the usual sound of each kind. */
    internal val EVEN = mapOf("k" to -11.5f, "s" to -6.5f, "c" to -13f, "h" to -17f, "o" to -12f)
    /** Opens a file of assets/beats; set by the app. */
    @Volatile var open: (String) -> InputStream? = { null }
    /** Decodes a recorded loop to stereo at [DjEngine.RATE]; set by the app. */
    @Volatile var loop: (String) -> FloatArray? = { null }
    private val hits by lazy {
        val m = HashMap<String, Hit>(); open("hits.bin")?.let { f ->
            DataInputStream(InflaterInputStream(f.buffered(1 shl 16)).buffered(1 shl 16)).use { i ->
                val list = List(i.readInt()) { val name = String(ByteArray(i.readUnsignedByte()).also(i::readFully)); Triple(name, i.readUnsignedByte(), i.readInt()) }
                for ((name, ch, n) in list) { val x = ShortArray(n * ch); val b = ByteArray(n * 2)
                    for (c in 0 until ch) { i.readFully(b); var v = 0; for (k in 0 until n) { v = (v + ((b[k].toInt() shl 8) or (b[n + k].toInt() and 255))).toShort().toInt(); x[k * ch + c] = v.toShort() } }
                    m[name] = Hit(ch, x, name) }
            } }
        m
    }
    fun get(name: String): Hit? = hits[name]
    val names: Set<String> get() = hits.keys
    /** A hit in mono, its peak at [peak]. */
    fun mono(name: String, peak: Float): FloatArray? = get(name)?.let { h -> FloatArray(h.n) { k -> var s = 0f; for (c in 0 until h.ch) s += h.x[k * h.ch + c]; s / h.ch / 32767f }.also { x -> val m = x.maxOf { abs(it) }.coerceAtLeast(1e-4f); for (k in x.indices) x[k] *= peak / m } }
}

/** The beats of the pads. Most are played hit by hit for the song that is on, exactly at its tempo and in its key; the recorded ones are fitted to it. No Android in here. */
object DjLoops {
    private const val R = DjEngine.RATE
    class Loop internal constructor(val id: String, val name: String, val group: String, /** How far the bass of the song makes room for it. */ val deep: Float = 0f, /** Follows the key of the song. */ val tuned: Boolean = false,
               /** A recorded one: its file, tempo, key (-1 = drums only) and length in beats. */ val file: String? = null, val bpm: Float = 0f, val key: Int = -1, val beats: Int = 8, internal val play: (Pen.() -> Unit)? = null) {
        /** Sung or shouted. */
        val sung get() = group == VOICE
        /** One hit or sweep, not something that goes round. */
        val once get() = group == FX
        /** Has a tempo of its own that the song's should be near. */
        val paced get() = file != null && !once && !(sung && key < 0)
    }

    /** Writes a beat down, stroke by stroke. [steps] sixteenths long. */
    internal abstract class Pen(val steps: Int, key: Int) {
        val minor = key < 0 || key >= 12
        /** The next bass or keys last two bars, also when the second one is empty. */
        var two = false
        /** The lowest root the 808s have: F1 to E2. */
        open val root = low(if (key < 0) 9 else key % 12)
        /** One stroke: [semis] half-tones off its own pitch, sliding there from [from]; it ends after [long] steps (0 = rings out). */
        abstract fun put(h: DjKit.Hit, step: Double, g: Float, pan: Float, semis: Double = 0.0, from: Double = semis, long: Double = 0.0)
        /** A bass note, [note] half-tones above the root of its bar. */
        open fun low(kind: String, step: Double, g: Float, note: Int, from: Int, long: Double) { val (h, own) = string(kind, root + note) ?: return; put(h, step, g, 0f, (root + note - own).toDouble(), (root + from - own).toDouble(), long) }
        /** Noise that rises to the end. */
        abstract fun rise(g: Float)

        /** Sound [s] as written in [p]: 1 to 9 = soft to hard, x = hard, r = two and t = three quick ones in that step. [div] steps are a beat. */
        open fun line(s: String, p: String, g: Float, pan: Float = 0f, swing: Double = 0.0, tune: Double = 0.0, div: Int = 4) {
            val h = DjKit.get(s) ?: return; val m = steps / 4 * div
            for (q in 0 until m) { val c = p[q % p.length]; if (c == '.') continue; val at = (q + if (q % 2 == 1) swing else 0.0) * 4 / div; val v = when (c) { 'x' -> 1f; 'r', 't' -> 0.72f; else -> ((c - '0') / 9f).pow(1.3f) }
                // Nobody hits twice exactly alike.
                val life = 0.94f + 0.12f * ((q * 7919 + s.hashCode()) and 63) / 63f; val many = when (c) { 'r' -> 2; 't' -> 3; else -> 1 }
                for (j in 0 until many) put(h, at + j * 4.0 / div / many, g * v * life * (if (many > 1) 0.8f + 0.2f * j else 1f), pan, tune) }
        }
        /** A bass line: step, half-tones above the root, length in steps; a fourth number other than 0 = it slides there from the note before. Each note ends the one before. */
        open fun bass(kind: String, g: Float, vararg l: IntArray) {
            var bar = 0; val every = if (two || l.any { it[0] >= 16 }) 32 else 16
            while (bar < steps) { var before = 0
                for (v in l) { if (bar + v[0] >= steps) continue; low(kind, (bar + v[0]).toDouble(), g, v[1], if (v.size > 3) before else v[1], v[2].toDouble()); before = v[1] }
                bar += every }
        }
        /** Notes of an instrument ([k] = ep, pl or vb), half-tones above the root two octaves up; step to notes. */
        open fun keys(k: String, g: Float, long: Double, vararg l: Pair<Int, IntArray>) {
            val have = when (k) { "ep" -> listOf(48, 52, 55, 60); "pl" -> listOf(48, 55, 60); else -> listOf(60, 63, 67) }; val base = if (k == "vb") root + 24 else root + 12; val every = if (two || l.any { it.first >= 16 }) 32 else 16; var bar = 0
            while (bar < steps) { for ((s, notes) in l) if (bar + s < steps) notes.forEachIndexed { j, h -> val m = base + h; val o = have.minBy { abs(it - m) }; put(DjKit.get("$k$o") ?: return@forEachIndexed, bar + s + j * 0.04, g, if (j % 2 == 0) -0.25f else 0.25f, (m - o).toDouble(), long = long) }; bar += every }
        }
        /** The third of the key. */
        val third get() = if (minor) 3 else 4
        val seventh get() = if (minor) 10 else 9
    }
    /** Writes down what a beat is made of instead of playing it. */
    private class Notebook(key: Int) : Pen(32, key) {
        val rows = ArrayList<DjRow>()
        override fun put(h: DjKit.Hit, step: Double, g: Float, pan: Float, semis: Double, from: Double, long: Double) {}
        /** It has a sweep of noise, which is not made of strokes. */
        var sweeps = false
        override fun rise(g: Float) { sweeps = true }
        override fun line(s: String, p: String, g: Float, pan: Float, swing: Double, tune: Double, div: Int) { rows += DjRow(s, g, p, pan, swing, tune, div) }
        override fun bass(kind: String, g: Float, vararg l: IntArray) { rows += DjRow(kind, g, notes = l.map { it.toList() }, kind = DjRow.BASS) }
        override fun keys(k: String, g: Float, long: Double, vararg l: Pair<Int, IntArray>) { rows += DjRow(k, g, notes = l.map { listOf(it.first) + it.second.toList() }, kind = DjRow.KEYS, long = long) }
    }
    internal fun rows(id: String, gain: Float, key: Int): List<DjRow> = Notebook(key).also { n -> byId[id]?.play?.invoke(n) }.rows.map { it.copy(g = it.g * gain) }
    internal fun Pen.play(r: DjRow) { val g = r.g * DjStudio.gain(r.v); if (g <= 0f) return; two = r.two
        when (r.kind) { DjRow.HIT -> if (r.p.isNotEmpty()) line(r.s, r.p, g, r.pan, r.swing, r.tune, r.div)
            DjRow.BASS -> if (r.notes.isNotEmpty()) bass(r.s, g, *r.notes.map { it.toIntArray() }.toTypedArray())
            else -> if (r.notes.isNotEmpty()) keys(r.s, g, r.long, *r.notes.map { it[0] to it.drop(1).toIntArray() }.toTypedArray()) } }

    /** Note [pc] (0 = C) in the octave of the 808s, F1 to E2. */
    internal fun low(pc: Int) = 24 + pc + (if (pc < 5) 12 else 0)
    /** The recorded bass nearest to note [m], and the note it was recorded at. */
    internal fun string(kind: String, m: Int): Pair<DjKit.Hit, Int>? = if (kind == "808") { var o = m; while (o < 29) o += 12; while (o > 40) o -= 12; DjKit.get("b$o")?.let { it to o } } else listOf(28, 33, 40).minBy { abs(it - m) }.let { o -> DjKit.get("fb$o")?.let { it to o } }

    /** A beat that goes round: what rings on past the end is heard at the beginning again. */
    internal class Tape(val n: Int, val spb: Double, steps: Int, key: Int) : Pen(steps, key) {
        val x = FloatArray(n * 2)
        override fun put(h: DjKit.Hit, step: Double, g: Float, pan: Float, semis: Double, from: Double, long: Double) {
            val a = (step / 4 * spb).roundToInt(); val gg = g * h.trim; val l = gg * (1 - max(0f, pan)) / 32767f; val r = gg * (1 + min(0f, pan)) / 32767f; val end = if (long > 0) min(n, (long / 4 * spb).toInt()) else n; val rate = 2.0.pow(semis / 12); val slide = 2.0.pow((from - semis) / 12) - 1
            var p = 0.0; val c = h.ch; val fade = min(700, end)
            for (k in 0 until end) {
                val i = p.toInt(); if (i + 1 >= h.n) break; val t = (p - i).toFloat(); val e = if (end - k < fade) (end - k) / fade.toFloat() else 1f; val q = ((a + k) % n) * 2
                val u = h.x[i * c]; val v = h.x[i * c + c - 1]; x[q] += (u + (h.x[(i + 1) * c] - u) * t) * l * e; x[q + 1] += (v + (h.x[(i + 1) * c + c - 1] - v) * t) * r * e
                p += if (slide == 0.0 || k > 4800) rate else rate * (1 + slide * (1 - k / 4800.0).let { it * it })
            }
        }
        override fun rise(g: Float) { val y = noise(n); for (k in x.indices) x[k] += y[k / 2] * g }
        /** Glued together a little, as on a finished record. */
        fun glue() { for (k in x.indices) { val v = x[k] * 1.15f; x[k] = if (abs(v) < 0.5f) v else (if (v < 0) -1 else 1) * (0.5f + 0.5f * tanh((abs(v) - 0.5f) * 2)) } }
    }
    /** [n] frames of noise that climbs and swells. */
    internal fun noise(n: Int): FloatArray { val x = FloatArray(n); var s = 71; var a = 0.0; var b = 0.0; for (q in 0 until n) { val u = q / n.toDouble(); val w = tan(PI * min(9000.0, 300 * 26.0.pow(u)) / R); val z = 1 / (1 + w * (w + 0.7)); s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); val v3 = s / 2147483648.0 - b; val v1 = z * (a + w * v3); val v2 = b + w * v1; a = 2 * v1 - a; b = 2 * v2 - b; x[q] = (v1 * u * u * min(1.0, (n - q) / 480.0)).toFloat() }; return x }
    private fun n(vararg v: Int) = v

    private const val BASS = "Bass"; private const val TRAP = "Trap"; private const val HIP = "Hip hop"; private const val HOUSE = "House"; private const val DESI = "Desi"; private const val LATIN = "Latin"; private const val PARTS = "Drum parts"; private const val TUNE = "Melody"; private const val BUILD = "Build-ups"; private const val VOICE = "Voices"; private const val FX = "Effects"
    val groups = listOf(BASS, TRAP, HIP, HOUSE, DESI, LATIN, PARTS, TUNE, VOICE, BUILD, FX)
    private fun rec(id: String, name: String, group: String, bpm: Float, key: Int = -1, deep: Float = 0f, beats: Int = 16) = Loop(id, name, group, deep, key >= 0, id, bpm, key, beats)

    val all: List<Loop> = listOf(
        Loop("808", "808 bass", BASS, 1f, true) { bass("808", 0.5f, n(0, 0, 6), n(6, 0, 4), n(10, 0, 4), n(14, 7, 2), n(16, 0, 6), n(22, 12, 2), n(24, 0, 3), n(27, -5, 3), n(30, 0, 2)) },
        Loop("808slide", "808 slides", BASS, 1f, true) { bass("808", 0.5f, n(0, 0, 7), n(7, 12, 3, 1), n(10, 0, 6, 1), n(16, 0, 6), n(22, 7, 4, 1), n(26, 0, 4, 1), n(30, 12, 2, 1)) },
        Loop("808long", "808 long", BASS, 1f, true) { bass("808", 0.5f, n(0, 0, 14), n(16, 0, 9), n(25, -5, 7)) },
        Loop("808bounce", "808 bounce", BASS, 1f, true) { bass("808", 0.48f, n(0, 0, 3), n(3, 0, 3), n(6, 0, 3), n(11, 0, 3), n(14, 12, 2), n(16, 0, 3), n(19, 0, 3), n(22, 7, 3), n(27, 0, 3), n(30, 12, 2)) },
        Loop("fat", "Fat bass", BASS, 1f, true) { bass("fb", 0.5f, n(2, 0, 2), n(6, 0, 2), n(10, 0, 2), n(13, 12, 1), n(14, 0, 2), n(18, 0, 2), n(22, 0, 2), n(26, 7, 2), n(29, 12, 1), n(30, 0, 2)) },
        Loop("roll", "Rolling bass", BASS, 1f, true) { bass("fb", 0.44f, *(0 until 16).filter { it % 4 != 0 }.map { n(it, if (it == 11) 12 else 0, 1) }.toTypedArray()) },
        Loop("offbeat", "Off-beat bass", BASS, 1f, true) { bass("fb", 0.5f, n(2, 0, 2), n(6, 0, 2), n(10, 0, 2), n(14, 0, 2)) },
        Loop("octaves", "Octave bass", BASS, 1f, true) { bass("fb", 0.46f, *(0 until 8).map { n(it * 2, if (it % 2 == 1) 12 else 0, 2) }.toTypedArray()) },
        Loop("dembass", "Dembow bass", BASS, 1f, true) { bass("808", 0.45f, n(0, 0, 3), n(3, 0, 3), n(6, 7, 2), n(8, 0, 3), n(11, 0, 3), n(14, 12, 2)) },
        Loop("sub", "Sub", BASS, 1f, true) { bass("808", 0.5f, n(0, 0, 16)) },
        Loop("walk", "Laid-back bass", BASS, 1f, true) { bass("fb", 0.42f, n(0, 0, 5), n(7, 0, 2), n(10, 7, 3), n(14, 12, 2)) },
        rec("at101v_housebass", "House bass", BASS, 122f, 17, 1f), rec("atmd_funkbass", "Funk bass", BASS, 100f, 16, 1f), rec("at700_synthpopbass", "Synth-pop bass", BASS, 118f, 16, 1f), rec("at303_deepsub", "Deep sub", BASS, 122f, 14, 1f), rec("at303_slides", "Sliding bass", BASS, 124f, 17, 0.9f), rec("at303_offbeat", "Off-beat acid", BASS, 126f, 12, 0.8f), rec("at303_acid", "Classic acid", BASS, 135f, 21, 0.7f), rec("atmd_squelch", "Squelch bass", BASS, 112f, 21, 0.9f), rec("at101v_italooctaves", "Italo octaves", BASS, 118f, 21, 0.9f),

        Loop("trap", "Trap", TRAP, 0.9f, true) { line("k20", "x..........x....x.....x...x.....", 0.6f); line("s13", "........x.......", 0.5f); line("c7", "........x.......", 0.3f); line("h10", "x.x.x.xrx.x.x.xtx.x.xrx.x.x.rrrr", 0.17f, -0.15f); line("o9", "..............x.................", 0.15f, 0.2f); bass("808", 0.42f, n(0, 0, 9), n(11, 0, 4), n(16, 0, 5), n(22, 0, 4), n(26, -5, 6)) },
        Loop("trapdrums", "Trap drums", TRAP, 0.4f) { line("k20", "x..........x....x.....x...x.....", 0.62f); line("s13", "........x.......", 0.52f); line("c7", "........x.......", 0.32f); line("h10", "x.x.x.xrx.x.x.xtx.x.xrx.x.x.rrrr", 0.18f, -0.15f); line("o9", "..............x.................", 0.16f, 0.2f) },
        Loop("hardtrap", "Hard trap", TRAP, 1f, true) { line("k16", "x..x......x...x.x..x..x...x.....", 0.6f); line("s18", "........x.......", 0.5f); line("c9", "........x.......", 0.35f); line("h12", "xxxxxxrxxxxxxtxxxxxxrxxxxxxxtttt", 0.13f, -0.15f); line("crash", "x...............................", 0.14f); bass("808", 0.45f, n(0, 0, 3), n(3, 0, 7), n(10, 0, 4), n(14, 12, 2, 1), n(16, 0, 6), n(22, 0, 4), n(26, 7, 6, 1)) },
        Loop("drill", "Drill", TRAP, 1f, true) { line("k21", "x..x......x.....x.....x...x.....", 0.56f); line("s26", "........x...................x...", 0.5f); line("c8", "........x...................x...", 0.25f); line("h11", "x..x..x.x..x..x.x..x..x.x..r..x.", 0.2f, -0.15f); line("rim", ".....4........5......4........5.", 0.2f, 0.3f); bass("808", 0.46f, n(0, 0, 3), n(3, 0, 7), n(10, 12, 5, 1), n(16, 0, 6, 1), n(22, -5, 4, 1), n(26, 0, 6, 1)) },
        Loop("phonk", "Phonk drums", TRAP, 0.7f) { line("k13", "x.....x...x.....x..x..x...x.....", 0.6f); line("c10", "....x.......x...", 0.45f); line("s24", "....x.......x...", 0.3f); line("h13", "x.x.x.x.x.x.x.xr", 0.15f, -0.15f); line("cowbell", "..x..x....x..x....x..x.x..x..x..", 0.16f, 0.2f) },

        Loop("boombap", "Boom bap", HIP, 0.6f) { line("k25", "x......x..x.....x..x...x..x.....", 0.6f, 0f, 0.28); line("s12", "....x.......x...", 0.5f); line("h13", "x.x4x.x.x.x4x.xr", 0.18f, -0.15f, 0.28); line("o4", "......................x.........", 0.14f, 0.15f) },
        Loop("lofi", "Lo-fi", HIP, 0.5f) { line("k24", "x.......x.x.....x......x..x.....", 0.55f, 0f, 0.34); line("s19", "....x.......x..3", 0.42f, 0f, 0.1); line("h5", "x5x4x5x4", 0.17f, -0.1f, 0.34); line("rim", "...........3..............3.....", 0.18f, 0.25f, 0.34) },
        Loop("oldschool", "Old school", HIP, 0.6f) { line("k15", "x.....x...x.x...x..x..x...x.....", 0.58f); line("c10", "....x.......x...", 0.45f); line("h1", "x5x5x5x5x5x5x5x5", 0.16f, -0.15f); line("cowbell", "x..x..x...x..x..", 0.12f, 0.25f); line("clave", "..........................x.x...", 0.14f, 0.3f) },
        Loop("dnb", "Jungle drums", HIP, 0.7f) { line("k18", "x.........x.....x.........x..x..", 0.6f); line("s26", "....x.......x.......x..2.2..x..2", 0.5f); line("s28", ".......3.4.....3.......3.4......", 0.22f); line("h14", "x.x.x.x.x.x.x.x.", 0.16f, -0.15f); line("ride", "x...x...x...x...", 0.07f, 0.25f) },
        rec("loop_breakbeat", "Breakbeat", HIP, 126f, deep = 0.5f, beats = 4), rec("atmd_drums", "Analog drums", HIP, 108f, deep = 0.5f), rec("pallor_dnbbreak", "Drum and bass", HIP, 172f, deep = 0.6f),

        Loop("house", "House", HOUSE, 0.6f) { line("k16", "x...", 0.62f); line("c11", "....x.......x...", 0.4f); line("o6", "..x...x...x...x.", 0.17f, 0.12f); line("h9", "x5.5x5.5x5.5x5.5", 0.14f, -0.15f); line("shaker", "4685468546854685", 0.1f, 0.3f) },
        Loop("deephouse", "Deep house", HOUSE, 0.9f, true) { line("k17", "x...", 0.6f); line("snap", "....x.......x...", 0.32f); line("o4", "..x...x...x...x.", 0.15f, 0.12f); line("shaker", "3594359435943594", 0.12f, 0.25f, 0.1); line("congahigh", "...5..x.......5....5..x....5.5..", 0.18f, -0.3f); keys("ep", 0.2f, 3.0, 3 to n(0, third, 7, 10), 10 to n(0, third, 7, 10), 19 to n(-2, third - 1, 5, 10), 26 to n(0, third, 7, 10)) },
        Loop("techhouse", "Tech house", HOUSE, 0.6f) { line("k18", "x...", 0.62f); line("c8", "....x.......x...", 0.38f); line("o7", "..x...x...x...x.", 0.15f, 0.12f); line("h1", "x3x3x3x3x3x3x3xr", 0.12f, -0.15f); line("rim", "...x..x....x..x....x..x....x.x..", 0.2f, 0.25f); line("tomlow", "..............................x.", 0.3f) },
        Loop("bigroom", "Big room", HOUSE, 0.8f) { line("k11", "x...", 0.7f); line("c12", "....x.......x...", 0.42f); line("s16", "....x.......x...", 0.22f); line("o8", "..x...x...x...x.", 0.18f, 0.1f); line("crash", "x...............................", 0.2f) },
        Loop("techno", "Techno", HOUSE, 0.9f) { line("k13", "x...", 0.68f); line("k9", "..5...5...5...5.", 0.3f); line("o8", "..x...x...x...x.", 0.17f, 0.1f); line("h12", "x4x4x4x4x4x4x4x4", 0.1f, -0.2f); line("c7", "....x.......x...", 0.26f); line("rim", "...x......x.....", 0.14f, 0.3f) },
        Loop("disco", "Disco", HOUSE, 0.6f) { line("k18", "x...", 0.6f); line("s25", "....x.......x...", 0.4f); line("c10", "....x.......x...", 0.18f); line("o7", "..x...x...x...x.", 0.2f, 0.12f); line("h1", "x5.5x5.5x5.5x5.5", 0.14f, -0.15f); line("tambourine", "x.6.x.6.x.6.x.6.", 0.11f, 0.3f); line("congahigh", "......x.x....x......x...x.x...x.", 0.16f, -0.3f) },
        Loop("eighties", "Eighties", HOUSE, 0.6f) { line("k15", "x.....x.x.......x.....x.x...x...", 0.6f); line("s22", "....x.......x...", 0.5f); line("h14", "x.x.x.x.x.x.x.x.", 0.16f, -0.12f); line("o2", "..............x.................", 0.13f, 0.15f); line("tomlow", "..........................x.x.x.", 0.3f, -0.2f); line("tomhigh", "........................xx......", 0.3f, 0.2f) },
        rec("at700_drums", "Analog house", HOUSE, 118f, deep = 0.5f), rec("pallor_synthpop", "Synth-pop drums", HOUSE, 118f, deep = 0.5f), rec("pallor_minimalwave", "Minimal drums", HOUSE, 110f, deep = 0.5f), rec("pallor_newbeat", "New beat", HOUSE, 108f, deep = 0.5f), rec("pallor_ebm", "Body drums", HOUSE, 122f, deep = 0.6f), rec("pallor_darkwave", "Dark wave", HOUSE, 120f, deep = 0.5f),

        Loop("bhangra", "Bhangra", DESI, 0.6f) { val w = 0.3; line("k19", "x.....x.x.....x.x.....x.x..x..x.", 0.5f, 0f, w); line("t_ghe4", "x.....x.x.....x.x.....x.x..x..x.", 0.5f, 0f, w); line("t_te1", "..x.x5x...x.x5x5..x.x5x..5x5x5xx", 0.34f, 0.15f, w); line("rim", "..x.x.x...x.x.x...x.x.x...x.x.xx", 0.2f, 0.2f, w); line("c7", "....x.......x...", 0.3f); line("tambourine", "x.x.x.x.x.x.x.x.", 0.09f, -0.25f) },
        Loop("dholfast", "Dhol, fast", DESI, 0.6f) { line("k19", "x..x..x.x..x..x.", 0.5f); line("t_ghe4", "x..x..x.x..x..x.", 0.5f); line("t_te1", ".xx.xx.x.xx.xx.x.xx.xx.x.xxxxxxx", 0.3f, 0.15f); line("rim", ".5x.5x.x.5x.5x.x.5x.5x.x.5x5x5xx", 0.18f, 0.2f); line("c11", "....x.......x...", 0.28f) },
        Loop("club", "Bollywood club", DESI, 0.7f) { line("k11", "x...", 0.6f); line("c11", "....x.......x...", 0.36f); line("o6", "..x...x...x...x.", 0.14f, 0.1f); line("t_ghe2", "x.....x.......x.x.....x...x.....", 0.34f); line("t_na", "..x.x...x.x.x.xx..x.x...x.x.xxxx", 0.24f, 0.2f); line("tambourine", "4.8.4.8.4.8.4.8.", 0.1f, -0.25f) },
        Loop("dholak", "Dholak", DESI, 0.35f) { val w = 0.12; line("t_ghe2", "x.....x.....x...x.....x..x..x...", 0.5f, 0f, w); line("t_na", "..x.x.x.x.x.x.x...x.x.x.x.x.x.xx", 0.34f, 0.12f, w); line("t_ke1", ".....5.....5...5.....5.....5.5..", 0.3f, -0.15f, w) },
        Loop("tabla", "Tabla, keherwa", DESI, 0.25f) { line("t_ghe2", "x...............", 0.5f); line("t_na", "x...x...x.....x.", 0.4f, 0.1f); line("t_ghe1", "..x.............", 0.4f); line("t_te1", "......x.........", 0.4f, 0.15f); line("t_ke1", "..........x.....", 0.4f, -0.1f); line("t_ghe3", "............x...", 0.45f); line("t_tun1", "............x...", 0.3f) },
        Loop("tablafast", "Tabla, fast", DESI, 0.25f) { line("t_ghe4", "x..x..xx..xxxx..x..x..xx..xx....", 0.46f); line("t_na", "x..x..xx..xx..xxx..x..xx..xx....", 0.36f, 0.1f); line("t_te1", ".x..x...x...........x...x...x.x.", 0.36f, 0.15f); line("t_te2", "..x..x...x........x..x...x...x.x", 0.36f, -0.1f); line("t_tun1", "............xx..............x...", 0.26f) },
        rec("loop_tabla", "Tabla solo", DESI, 89.94f, deep = 0.2f),
        Loop("garba", "Garba (6/8)", DESI, 0.4f) { line("t_ghe2", "x....xx.....", 0.5f, div = 3); line("k19", "x.....x.....", 0.35f, div = 3); line("t_na", "..xx.x..xx.x", 0.34f, 0.12f, div = 3); line("clave", "x..x..x..x..", 0.16f, 0.3f, div = 3); line("tambourine", "x.5x.5x.5x.5", 0.12f, -0.25f, div = 3) },

        Loop("dembow", "Dembow", LATIN, 0.6f) { line("k16", "x...x...x...x...", 0.6f); line("s27", "...x..x....x..x.", 0.44f); line("c10", "...x..x....x..x.", 0.24f); line("h2", "x.x.x.x.x.x.x.x.", 0.14f, -0.15f); line("rim", "..............................xx", 0.2f, 0.2f) },
        Loop("moombah", "Moombahton", LATIN, 0.7f) { line("k12", "x...x...x...x...", 0.6f); line("s24", "...x..x....x..x....x..x....x..xx", 0.42f); line("tommid", "......x.......x.......x...x.x...", 0.3f, 0.2f); line("o6", "..x...x...x...x.", 0.15f, 0.1f); line("shaker", "x5x5x5x5x5x5x5x5", 0.1f, -0.3f) },
        Loop("afro", "Afrobeat", LATIN, 0.5f) { line("k19", "x.....x...x.....x.....x...x...x.", 0.55f); line("rim", "...x..x.....x......x..x...x.....", 0.3f); line("shaker", "8495849584958495", 0.14f, 0.3f, 0.1); line("congahigh", "....x..x......x.....x..x....x.x.", 0.24f, -0.3f); line("congalow", "..x.......x.......x.......x....x", 0.26f, -0.2f); line("o4", "......x...............x.........", 0.12f) },
        Loop("afrohouse", "Afro house", LATIN, 0.6f) { line("k17", "x...", 0.6f); line("c13", "....x.......x...", 0.22f); line("rim", "x..x..x...x.x..x..x..x..x.x...x.", 0.3f, 0.2f); line("shaker", "7485748574857485", 0.15f, 0.3f, 0.08); line("congahigh", "..x..x..x..x..x...x..x..x..xx.x.", 0.24f, -0.3f); line("congalow", "......x.......x.......x.....x...", 0.28f, -0.15f); line("tomlow", "...x......x....x...x......x.....", 0.26f, 0.12f); line("o4", "..x...x...x...x.", 0.14f, 0.1f) },
        Loop("logdrum", "Log drum bass", BASS, 1f, true) { bass("fb", 0.5f, n(3, 0, 2), n(6, 0, 3), n(10, 0, 2), n(13, 7, 1), n(14, 12, 2), n(19, 0, 2), n(22, 0, 3), n(26, 0, 2), n(29, -5, 3)) },
        Loop("arabic", "Arabic drop", DESI, 0.6f) { line("k16", "x.....x.x.......", 0.6f); line("t_ghe2", "x.......x.......x.......x.x.....", 0.5f); line("t_na", "..x...x.....x.....x...x.....x.x.", 0.5f, 0.1f); line("t_te1", ".5.x5..x.5x..5x5.5.x5..x5.x5.xxx", 0.3f, -0.15f); line("c11", "....x.......x...", 0.34f); line("s24", "............x...............x.xx", 0.3f); line("tambourine", "x.6.x.6.x.6.x.6x", 0.14f, 0.25f) },
        Loop("darbuka", "Darbuka", DESI, 0.3f) { line("t_ghe2", "x.......x.......x.......x.x.....", 0.5f); line("t_na", "..x...x.....x.....x...x.....x.x.", 0.46f, 0.1f); line("t_te1", ".5.55..5.55..555.5.55..55.55.555", 0.26f, -0.15f) },
        Loop("indiedance", "Indie dance", HOUSE, 0.6f) { line("k18", "x...", 0.62f); line("c10", "....x.......x...", 0.36f); line("s27", "....x.......x..5", 0.22f); line("o7", "..x...x...x...x.", 0.18f, 0.12f); line("h11", "x5x5x5x5x5x5x5xr", 0.12f, -0.15f); line("cowbell", "......x.........x.....x.........", 0.1f, 0.25f); line("tomhigh", "..............................xx", 0.24f, 0.2f) },
        Loop("robobass", "Driving bass", BASS, 1f, true) { bass("fb", 0.46f, n(0, 0, 1), n(2, 0, 1), n(3, 0, 1), n(4, 12, 1), n(6, 0, 1), n(7, 0, 1), n(8, 0, 1), n(10, 0, 1), n(11, 12, 1), n(12, 0, 1), n(14, 7, 1), n(15, 12, 1)) },
        Loop("melodic", "Melodic house", HOUSE, 0.6f) { line("k17", "x...", 0.62f); line("c13", "....x.......x...", 0.28f); line("h9", "..x5..x5..x5..xr", 0.15f, -0.15f); line("o6", "..x...x...x...x.", 0.13f, 0.1f); line("shaker", "3647364736473647", 0.12f, 0.3f); line("ride", "................x...x...x...x...", 0.06f, 0.2f); line("rim", "...........5..............5.....", 0.16f, 0.25f) },
        rec("loop_safari", "Safari drums", LATIN, 119.92f, deep = 0.3f),

        Loop("kick", "Kick", PARTS, 0.5f) { line("k15", "x...", 0.68f) }, Loop("kickhard", "Hard kick", PARTS, 0.6f) { line("k11", "x...", 0.68f) }, Loop("clap", "Clap", PARTS) { line("c11", "....x.......x...", 0.55f) }, Loop("snare", "Snare", PARTS) { line("s15", "....x.......x...", 0.55f) }, Loop("snap", "Snaps", PARTS) { line("snap", "....x.......x...", 0.5f) },
        Loop("hats", "Hats", PARTS) { line("h1", "x5x5x5x5x5x5x5x5", 0.24f, -0.15f); line("o3", "..x...x...x...x.", 0.2f, 0.15f) }, Loop("hatroll", "Hat rolls", PARTS) { line("h8", "x.x.x.xrx.x.x.xtx.x.xrx.x.x.rrrr", 0.26f, -0.1f) }, Loop("openhat", "Off-beat hats", PARTS) { line("o1", "..x...x...x...x.", 0.28f) },
        Loop("shaker", "Shaker", PARTS) { line("shaker", "8495849584958495", 0.28f, 0.2f, 0.08) }, Loop("tamb", "Tambourine", PARTS) { line("tambourine", "x.6.x.6.x.6.x.66", 0.26f, -0.2f) }, Loop("conga", "Congas", PARTS, 0.1f) { line("congahigh", "x..x....x..x.x..x..x....x.x.x.xx", 0.36f, -0.25f); line("congalow", "......xx......x.......xx......x.", 0.4f, 0.2f) }, Loop("cowbell", "Cowbell", PARTS) { line("cowbell", "x..x..x...x..x..", 0.3f) },

        Loop("epiano", "Piano chords", TUNE, 0f, true) { keys("ep", 0.3f, 7.0, 0 to n(0, third, 7, 10), 7 to n(0, third, 7, 10), 16 to n(0, third, 7, seventh), 23 to n(0, 5, 7, 12), 28 to n(0, third, 7, 12)) },
        Loop("pluck", "Pluck", TUNE, 0f, true) { val c = intArrayOf(0, 7, 12, 7, 12 + third, 12, 7, 12); keys("pl", 0.3f, 3.0, *(0 until 16).map { it to n(c[it % 8]) }.toTypedArray()) },
        Loop("vibes", "Vibes", TUNE, 0f, true) { keys("vb", 0.32f, 8.0, 0 to n(0, 7), 3 to n(12), 6 to n(third), 10 to n(7), 14 to n(5), 16 to n(third, 12), 22 to n(7), 26 to n(0), 28 to n(7)) },
        rec("atmd_epchords", "Soul piano", TUNE, 85f, 5), rec("devicenti_tapechords", "Tape chords", TUNE, 88f, 2), rec("at700_pwmarp", "Synth arp", TUNE, 112f, 21), rec("at101v_glassarp", "Glass arp", TUNE, 120f, 12), rec("atmd_harpsiarp", "Harpsichord", TUNE, 105f, 14), rec("atmd_lucky", "Singing lead", TUNE, 96f, 16), rec("at101v_technostab", "Techno stabs", TUNE, 132f, 12), rec("thrum_nightdrive", "Night drive guitar", TUNE, 112f, 21), rec("thrum_coldarp", "Cold guitar", TUNE, 100f, 16), rec("thrum_wirestabs", "Guitar stabs", TUNE, 128f, 16), rec("thrum_downstrokes", "Rock strokes", TUNE, 140f, 14), rec("at700_brassfanfare", "Brass", TUNE, 72f, 10), rec("devicenti_dubthrows", "Dub throws", TUNE, 82f, 21),

        Loop("build", "Snare build", BUILD) { val m = steps; for (s in 0 until m) { val u = s / m.toFloat(); val d = if (u < 0.5f) 4 else if (u < 0.75f) 2 else 1; if (s % d == 0) { val p = CharArray(m) { '.' }.also { it[s] = if (u >= 0.875f) 'r' else 'x' }; line("s26", String(p), 0.2f + 0.36f * u, tune = 3.0 * u) } }; rise(0.35f) },
        Loop("fill", "Drum fill", BUILD, 0.3f) { line("s12", "....x.......x.xx....x...x.xxxxrr", 0.44f); line("tomhigh", "................x.xx............", 0.5f, 0.25f); line("tommid", "....................x.xx........", 0.5f); line("tomlow", "........................x.xx.x.x", 0.5f, -0.25f); line("k15", "x.....x.x.....x.x...x...x...x...", 0.5f) },
        Loop("riser", "Riser", BUILD) { rise(0.8f); line("rev", "x".padStart(steps - 7, '.').padEnd(steps, '.'), 0.4f) },
        Loop("crash", "Crash and drop", BUILD) { line("crash", "x...............................", 0.5f); line("k11", "x...............................", 0.6f) },

        // Free packs, all CC0: see assets/beats/LICENSES.txt.
        rec("robs_808_bounce_low", "808 bounce, low", BASS, 108f, 12, 1f), rec("robs_808_bounce_wide", "808 bounce, wide", BASS, 102f, 21, 1f), rec("robs_808_clean", "808 clean", BASS, 160f, 18, 1f), rec("robs_808_dark", "808 dark", BASS, 130f, 16, 1f),
        rec("robs_808_wobble", "808 wobble", BASS, 100f, 16, 1f),
        rec("robs_trap_kit_1", "Trap kit 1", TRAP, 160f, deep = 0.6f), rec("robs_trap_kit_2", "Trap kit 2", TRAP, 145f, deep = 0.6f), rec("robs_trap_kit_3", "Trap kit 3", TRAP, 140f, deep = 0.6f), rec("robs_trap_kit_4", "Trap kit 4", TRAP, 140f, deep = 0.6f),
        rec("robs_texas_trap", "Texas trap", TRAP, 155f, deep = 0.6f), rec("robs_memphis_1", "Memphis 1", TRAP, 130f, deep = 0.6f), rec("robs_memphis_2", "Memphis 2", TRAP, 150f, deep = 0.6f), rec("robs_cloud_trap", "Cloud trap", TRAP, 141f, deep = 0.6f),
        rec("robs_rolling_hats", "Rolling hats", TRAP, 130f), rec("robs_skipping_hats", "Skipping hats", TRAP, 130f),
        rec("robs_boom_bap_dusty", "Boom bap, dusty", HIP, 92f, deep = 0.6f), rec("robs_boom_bap_slow", "Boom bap, slow", HIP, 86f, deep = 0.6f), rec("robs_boom_bap_hard", "Boom bap, hard", HIP, 90f, deep = 0.6f), rec("robs_g_funk", "G-funk", HIP, 88f, deep = 0.6f),
        rec("robs_west_coast", "West coast", HIP, 95f, deep = 0.6f), rec("robs_hyphy", "Hyphy", HIP, 108f, deep = 0.6f), rec("robs_la_bounce", "LA bounce", HIP, 102f, deep = 0.6f), rec("robs_jazzy_lo_fi", "Jazzy lo-fi", HIP, 86f, deep = 0.5f),
        rec("star_fast_breaks", "Fast breaks", HIP, 170f, deep = 0.6f),
        rec("star_funky_beat", "Funky beat", HOUSE, 120f, deep = 0.5f, beats = 8), rec("star_disco_beat", "Disco beat", HOUSE, 130f, deep = 0.5f, beats = 8), rec("star_metal_works", "Metal works", HOUSE, 130f, deep = 0.6f), rec("star_tight_house", "Tight house", HOUSE, 120f, deep = 0.6f),
        rec("star_filtered_hats", "Filtered hats", HOUSE, 120f),
        rec("robs_detroit_piano", "Detroit piano", TUNE, 108f, 17), rec("robs_dark_piano", "Dark piano", TUNE, 155f, 22), rec("robs_sad_piano", "Sad piano", TUNE, 148f, 14), rec("robs_soul_piano_warm", "Soul piano, warm", TUNE, 92f, 2),
        rec("robs_lo_fi_piano", "Lo-fi piano", TUNE, 96f, 5), rec("robs_guitar_slow", "Guitar, slow", TUNE, 75f, 17), rec("robs_guitar_soft", "Guitar, soft", TUNE, 95f, 5), rec("robs_guitar_dark", "Guitar, dark", TUNE, 150f, 15),
        rec("robs_flute", "Flute", TUNE, 134f, 14), rec("robs_flute_slow", "Flute, slow", TUNE, 78f, 22), rec("robs_harp", "Harp", TUNE, 148f, 7), rec("robs_short_strings_1", "Short strings 1", TUNE, 140f, 15),
        rec("robs_short_strings_2", "Short strings 2", TUNE, 130f, 16), rec("robs_plucked_strings", "Plucked strings", TUNE, 148f, 15), rec("robs_strings", "Strings", TUNE, 150f, 14), rec("robs_violin", "Violin", TUNE, 150f, 14),
        rec("robs_cello", "Cello", TUNE, 95f, 21), rec("robs_bells", "Bells", TUNE, 150f, 13), rec("robs_hyperpop_synth", "Hyperpop synth", TUNE, 165f, 0), rec("robs_tape_keys", "Tape keys", TUNE, 94f, 9),
        rec("star_electric_guitar", "Electric guitar", TUNE, 93f, 6),
        rec("robs_ghost_choir", "Ghost choir", VOICE, 150f, 6), rec("robs_mass_choir", "Mass choir", VOICE, 125f, 15), rec("robs_tape_voice", "Tape voice", VOICE, 92f, 6), rec("ps_can_you_feel_the_rhythm", "Can you feel the rhythm", VOICE, 124f, 20, beats = 4),
        rec("ps_shake_it", "Shake it", VOICE, 124f, 20, beats = 4), rec("ps_yeah_yeah_yeah", "Yeah yeah yeah", VOICE, 124f, 20, beats = 4), rec("ps_lost_my_mind_with_you", "Lost my mind with you", VOICE, 128f, 4), rec("ps_the_sun_sets", "The sun sets", VOICE, 128f, 4, beats = 8),
        rec("ps_lets_go", "Let's go, sung", VOICE, 125f, 16, beats = 4), rec("ps_get_on_down", "Get on down", VOICE, 122f, 18, beats = 4), rec("ps_hey", "Hey", VOICE, 122f, 18, beats = 4), rec("ps_hoo_hoo", "Hoo-hoo", VOICE, 122f, 18, beats = 4),
        rec("ps_i_want_you", "I want you", VOICE, 122f, 18, beats = 4), rec("ps_uh_huh_uh_huh", "Uh-huh uh-huh", VOICE, 122f, 18, beats = 4), rec("ps_woo_hoo", "Woo-hoo", VOICE, 122f, 18, beats = 4), rec("ps_i_feel_alive", "I feel alive", VOICE, 124f, 17, beats = 8),
        rec("ps_in_your_mind", "In your mind", VOICE, 136f, 15, beats = 8), rec("ps_lay_me_down", "Lay me down", VOICE, 136f, 3, beats = 8), rec("ps_dream", "Dream", VOICE, 136f, 19, beats = 4), rec("ps_catch_a_falling_star", "Catch a falling star", VOICE, 136f, 12),
        rec("ps_check_it_out", "Check it out", VOICE, 120f, beats = 4), rec("ps_everybody", "Everybody", VOICE, 120f, beats = 4), rec("ps_let_s_go_shout", "Let's go, shout", VOICE, 120f, beats = 4), rec("ps_okay", "Okay", VOICE, 120f, beats = 4),
        rec("ps_oww", "Oww", VOICE, 120f, beats = 4), rec("ps_yo", "Yo", VOICE, 120f, beats = 4), rec("ps_break", "Break", VOICE, 120f, beats = 4), rec("ps_freaky", "Freaky", VOICE, 120f, beats = 4),
        rec("sfx_riser_long", "Riser, long", FX, 120f, beats = 8), rec("sfx_riser_short", "Riser, short", FX, 120f, beats = 4), rec("sfx_faller_long", "Faller, long", FX, 120f, beats = 8), rec("sfx_faller_short", "Faller, short", FX, 120f, beats = 8),
        rec("sfx_sub_drop", "Sub drop", FX, 120f, beats = 8), rec("sfx_boom", "Boom", FX, 120f, beats = 8), rec("sfx_big_slam", "Big slam", FX, 120f, beats = 8), rec("sfx_film_drum", "Film drum", FX, 120f, beats = 8),
        rec("sfx_metal_hit", "Metal hit", FX, 120f, beats = 8), rec("sfx_reverse_whoosh", "Reverse whoosh", FX, 120f, beats = 4), rec("sfx_whoosh", "Whoosh", FX, 120f, beats = 4),
    )
    /** Drums of deep house without its chords, for the remixes. */
    private val hidden = listOf(Loop("click", "Click", PARTS) { line("rim", "x...", 0.55f); line("cowbell", "x...............", 0.4f) }, Loop("deepdrums", "", HOUSE, 0.6f) { line("k17", "x...", 0.62f); line("k2", "x...", 0.2f); line("snap", "....x.......x...", 0.3f); line("c13", "....x.......x...", 0.2f); line("o4", "..x...x...x...x.", 0.16f, 0.12f); line("shaker", "3594359435943594", 0.12f, 0.25f, 0.1); line("congahigh", "...5..x.......5....5..x....5.5..", 0.18f, -0.3f) })
    private val byId = (all + hidden).associateBy { it.id }
    internal fun get(id: String) = byId[id]
    /** All of beat [id] can be written down as strokes. */
    internal fun written(id: String) = byId[id]?.let { l -> l.file == null && !Notebook(-1).also { l.play?.invoke(it) }.sweeps } ?: false
    const val MINE = "My beats"
    /** A beat a person made, as one of the catalogue. */
    fun mine(p: DjPad): Loop { val tuned = p.rows.any { it.kind != DjRow.HIT }; return Loop(p.loop, p.name, MINE, if (p.rows.any { it.kind == DjRow.BASS && it.notes.isNotEmpty() }) 1f else 0.6f, tuned) { for (r in p.rows) play(r) } }
    /** The names pads had before there were ids. */
    private val old = listOf("808", "kick", "clap", "hats", "bhangra", "trap", "fat", "shaker", "house", "dembow", "loop_breakbeat", "boombap", "tabla", "epiano", "pluck", "build")
    fun of(p: DjPad): Loop = if (DjBeats.own(p)) mine(p) else byId[p.loop] ?: byId[old.getOrNull(p.sound) ?: "808"]!!
    /** What is on the pads at first: parts that go on top of each other. */
    val first = listOf("808", "kick", "clap", "hatroll", "bhangra", "trapdrums", "club", "dembow").map { byId[it]!! }

    /** A beat that is played hit by hit: [beats] beats long at [rate] beats a second, in the key of a song ([key] as in DjInfo; -1 = unknown). Stereo. */
    fun make(l: Loop, beats: Int, rate: Double, key: Int): FloatArray { val spb = R / rate; val t = Tape((beats * spb).roundToInt(), spb, beats * 4, key); l.play?.invoke(t); t.glue(); return t.x }

    /** Silence before and after a recorded loop starts, in frames: it is kept with a bit of its own end and beginning around it. */
    const val EDGE = 12000
    private val kept = object : LinkedHashMap<String, DjPadRaw>(8, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, DjPadRaw>?) = size > 6 }
    /** A recorded one, as if it had been cut out of a song. */
    fun raw(l: Loop, beats: Int): DjPadRaw? = synchronized(kept) {
        val r = kept[l.id] ?: DjKit.loop(l.file ?: return null)?.let { x -> DjPadRaw(ShortArray(x.size) { (x[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }, FloatArray(l.beats + 5) { (EDGE / R.toDouble() + it * 60.0 / l.bpm).toFloat() }, 0, l.beats, 0.0, l.beats.toDouble(), l.key, l.bpm) }?.also { kept[l.id] = it } ?: return null
        val b = min(beats, l.beats); if (b == r.beats) r else DjPadRaw(r.x, r.grid, r.line, b, 0.0, b.toDouble(), r.key, r.bpm)
    }
}
