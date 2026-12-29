package com.hassasin.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One song in another genre. The singer and the tune of the record stay; its drums and bass go, and new ones are played stroke by stroke, on its beat and on
 * the notes its harmony stands on. The song's own parts give the shape: light in the verse, a build-up, a gap, the drop. No Android in here.
 */
class DjGenre(
    val id: String, val name: String, /** The tempos it lives in. */ val lo: Float, val hi: Float,
    /** What plays in the verse, the drop and the break: ids of [DjLoops], with their level. */
    val verse: String, val drop: String, val rest: String,
    /** How much of the song's tune stays, and how far it ducks under every kick. */
    val tune: Float = 0.85f, val pump: Float = 0f, /** So that every genre comes out as loud as the song. */ val gain: Float = 1f, /** The same for its drums and its bass alone. */ val beat: Float = 1f, val low: Float = 1f,
) {
    /** How the song has to move: beats of the genre for one of the song, and the song's speed. */
    class Fit(val per: Double, val tempo: Double, /** 0 = as if made for it. */ val cost: Float)
    fun fit(bpm: Float): Fit = listOf(1.0, 2.0, 0.5).map { per -> val e = bpm * per; val want = e.coerceIn(lo.toDouble(), hi.toDouble()) / e; val t = want.coerceIn(LEAST, MOST); Fit(per, t, (abs(ln(t)) + 4 * abs(ln(want / t)) + (if (per == 1.0) 0.0 else 0.01)).toFloat()) }.minBy { it.cost }

    companion object {
        /** A singer that is pulled further than this sounds pulled. */
        const val LEAST = 0.87; const val MOST = 1.15
        val all = listOf(
            DjGenre("house", "House", 119f, 126f, "kick:.9 shaker openhat:.7 clap:.5", "house offbeat", "shaker snap:.8", 0.85f, 0.45f, beat = 1.29f, low = 1.66f),
            DjGenre("deep", "Deep house", 116f, 123f, "kick:.8 shaker conga:.5 snap:.7", "deepdrums roll", "conga:.6 shaker", 1f, 0.4f, beat = 1.06f, low = 1.27f),
            DjGenre("club", "Bollywood club", 120f, 128f, "dholak:.8 kick:.8", "club offbeat:.9", "dholak:.7 tamb:.6", 0.9f, 0.35f, beat = 0.96f, low = 1.85f),
            DjGenre("afrohouse", "Afro house", 118f, 124f, "conga:.6 shaker kick:.8", "afrohouse logdrum", "conga:.6 shaker", 0.9f, 0.35f, beat = 1.17f, low = 1.48f),
            DjGenre("indie", "Indie dance", 114f, 124f, "kick:.8 hats:.7 robobass:.5", "indiedance robobass", "hats:.5 tamb:.6", 0.8f, 0.4f, beat = 1.20f, low = 1.42f),
            DjGenre("melodic", "Melodic house", 119f, 125f, "kick:.7 shaker openhat:.5", "melodic offbeat", "shaker:.8", 1f, 0.45f, beat = 1.27f, low = 1.55f),
            DjGenre("arabic", "Arabic drop", 92f, 108f, "darbuka tamb:.6", "arabic dembass:.8", "darbuka:.7", 0.85f, 0.15f, beat = 1.12f, low = 0.96f),
            DjGenre("moombah", "Moombahton", 98f, 112f, "kick:.7 shaker snap:.7", "moombah dembass", "shaker conga:.6", 0.85f, 0.2f, beat = 0.76f, low = 0.77f),
            DjGenre("bhangra", "Bhangra", 92f, 106f, "dholak tamb:.7", "bhangra sub:.7", "tabla:.8", 0.9f, beat = 1.17f, low = 1.67f),
            DjGenre("trap", "Trap", 132f, 150f, "808long hatroll:.8 snap:.8", "trapdrums 808", "808long:.8", 0.7f, gain = 0.78f, beat = 1.29f, low = 0.91f),
            DjGenre("drill", "Drill", 138f, 148f, "808long hats:.6 snap:.7", "drill", "808slide:.7", 0.65f, gain = 0.82f, beat = 1.39f, low = 1.02f),
            DjGenre("reggaeton", "Reggaeton", 88f, 100f, "kick:.7 snap:.8 shaker", "dembow dembass", "shaker conga:.6", 0.85f, gain = 0.86f, beat = 1.14f, low = 0.89f),
            DjGenre("afro", "Afrobeats", 100f, 113f, "conga:.8 shaker snap:.6", "afro walk", "conga:.8", 0.95f, 0.15f, beat = 1.42f, low = 1.58f),
            DjGenre("lofi", "Lo-fi", 74f, 88f, "lofi:.8", "lofi walk", "snap:.5", 0.95f, beat = 1.27f, low = 1.59f),
            DjGenre("boombap", "Hip hop", 85f, 98f, "lofi:.8 walk:.8", "boombap 808long:.8", "snap:.7", 0.8f, beat = 1.08f, low = 1.40f),
            DjGenre("dnb", "Drum and bass", 168f, 178f, "hats:.8 sub:.7 snap:.6", "dnb sub", "sub:.6", 0.8f, gain = 0.75f, beat = 1.27f, low = 1.34f),
            DjGenre("disco", "Disco", 108f, 122f, "kick:.8 tamb:.8 openhat:.7", "disco octaves", "tamb:.7 conga:.7", 0.95f, 0.15f, gain = 0.88f, beat = 1.18f, low = 1.36f),
            DjGenre("techno", "Techno", 126f, 136f, "kick:.9 hats:.7", "techno roll:.9", "hats:.5", 0.6f, 0.55f, gain = 0.87f, beat = 1.03f, low = 1.94f),
            DjGenre("eighties", "Eighties", 100f, 118f, "kick:.7 hats octaves:.6", "eighties octaves", "octaves:.5", 0.95f, beat = 0.96f, low = 1.20f),
            DjGenre("phonk", "Phonk", 118f, 140f, "hatroll:.7 808long:.8", "phonk 808bounce", "cowbell:.5 808long:.6", 0.65f, 0.3f, gain = 0.78f, beat = 1.09f, low = 0.88f),
        )
        /** Nothing is added by itself: the song's own tracks, and what a person puts there. */
        val mine = DjGenre("mine", "Only my tracks", 0f, 9999f, "", "", "", 1f)
        fun of(id: String) = if (id == mine.id) mine else all.firstOrNull { it.id == id }
        /** The genres, the ones this song has to change least for first. */
        fun fitting(i: DjInfo) = all.sortedBy { it.fit(i.bpm).cost }
    }
}

/** What the song is doing over some bars. */
class DjSection(val from: Int, val to: Int, val part: Int) { companion object { const val VERSE = 0; const val BUILD = 1; const val DROP = 2; const val REST = 3; val names = listOf("Verse", "Build-up", "Drop", "Break") } }

/** The remix written down for a whole song: which bars, which genre, every stroke. */
class DjScore(val info: DjInfo, /** Its first bar. */ val from: Int, val places: List<Place>, private val ev: Array<Ev>) {
    /** [plain]: the record is left as it is here. */
    class Place(val s: DjSection, val genre: DjGenre, val fit: DjGenre.Fit, val plain: Boolean = false)
    /** One stroke, at a beat of the song. */
    class Ev(val beat: Double, val hit: DjKit.Hit?, val l: Float, val r: Float, val semis: Double, val slide: Double, /** In beats; 0 = rings out. */ val long: Double, val low: String = "", val note: Int = 0, /** Where its plugins are: its track, or a piece with its own. */ bus: Int = -1) { val track = if (low.isNotEmpty()) DjTrack.BASS else hit?.track ?: DjTrack.FX; val bus = if (bus < 0) track else bus
        fun moved(by: Int, g: Float, end: Double, bus: Int) = Ev(beat + by, hit, l * g, r * g, semis, slide, if (long > 0) min(long, max(0.05, end - beat - by)) else 0.0, low, note, bus) }

    /** The original comes back with this bar. */
    @Volatile var until = Int.MAX_VALUE
    fun at(bar: Int): Place? = places.firstOrNull { bar >= it.s.from && bar < it.s.to && !it.plain }
    /** The record as it is plays in this bar, because it was chosen. */
    fun plain(bar: Int) = places.any { it.plain && bar >= it.s.from && bar < it.s.to }
    fun first(beat: Double): Int { var a = 0; var z = ev.size; while (a < z) { val m = (a + z) / 2; if (ev[m].beat < beat) a = m + 1 else z = m }; return a }
    fun get(k: Int): Ev? = ev.getOrNull(k)
    val size get() = ev.size

    companion object {
        /** The song's parts, in bars: its choruses are the drops. */
        fun sections(i: DjInfo): List<DjSection> {
            val n = (i.beats.size - 1 - i.bar) / 4; if (n < 8) return listOf(DjSection(0, max(1, n), DjSection.DROP)); val k = IntArray(n) { DjSection.VERSE }
            fun power(b: Int) = i.power(i.bar + b * 4, 1)
            for (b in 0 until n) if ((max(0, b - 1)..min(n - 1, b + 2)).map(::power).average() < 0.42) k[b] = DjSection.REST
            for (r in i.choruses) for (b in Math.floorDiv(r.first - i.bar, 4)..Math.floorDiv(r.last - i.bar, 4)) if (b in 0 until n) k[b] = DjSection.DROP
            if (i.choruses.isEmpty()) for (p in 0 until n step 8) if ((p until min(n, p + 8)).map(::power).average() > 0.92) for (b in p until min(n, p + 8)) k[b] = DjSection.DROP
            // Four bars are the least that makes a part.
            var a = 0; while (a < n) { var z = a; while (z < n && k[z] == k[a]) z++; if (z - a < 4 && a > 0) for (b in a until z) k[b] = k[a - 1]; a = z }
            // Nothing goes on for ever: after sixteen bars of a drop the drums thin out and build up again, and a long verse gets a drop of its own.
            a = 0; while (a < n) { var z = a; while (z < n && k[z] == k[a]) z++; val own = k[a]; if (z - a >= 28 && own != DjSection.REST) { var b = a; var other = false; while (b < z) { val e = if (z - b < 24) z else b + 16; if (other) for (c in b until e) k[c] = if (own == DjSection.DROP) DjSection.VERSE else DjSection.DROP; other = !other; b = e } }; a = z }
            val out = ArrayList<DjSection>(); a = 0
            while (a < n) { var z = a; while (z < n && k[z] == k[a]) z++
                if (z < n && k[z] == DjSection.DROP && k[a] != DjSection.DROP) { val m = if (z - a >= 12) 4 else 2; if (z - a > m) out += DjSection(a, z - m, k[a]); out += DjSection(max(a, z - m), z, DjSection.BUILD) } else out += DjSection(a, z, k[a]); a = z }
            return out
        }
        /** The same, long ones cut in two: the pieces a remix is put together from. */
        fun pieces(i: DjInfo) = sections(i).flatMap { s -> if (s.to - s.from >= 24 || s.part == DjSection.DROP && s.to - s.from > 16) (s.from until s.to step 16).map { DjSection(it, min(s.to, it + 16), s.part) } else listOf(s) }
        /** The genres one after the other through the song: a new one with every verse and every drop, at the latest after sixteen bars. */
        fun journey(i: DjInfo): List<Pair<DjSection, DjGenre>> {
            // The ones that suit the song best, but never two of a kind in a row.
            val kin = listOf(setOf("house", "deep", "club", "disco", "techno", "indie", "melodic", "afrohouse"), setOf("trap", "drill", "phonk"), setOf("lofi", "boombap"), setOf("bhangra", "reggaeton", "afro", "arabic", "moombah")); val all = DjGenre.fitting(i); val pool = all.filter { it.fit(i.bpm).cost <= 0.1f }.let { if (it.size < 5) all.take(6) else it }; val used = ArrayList<DjGenre>()
            fun next(): DjGenre { val was = used.lastOrNull(); val fresh = pool.filter { it !in used }.ifEmpty { used.clear(); pool.filter { it !== was } }; val g = fresh.firstOrNull { g -> was == null || kin.none { g.id in it && was.id in it } } ?: fresh.first(); used += g; return g }
            val out = ArrayList<Pair<DjSection, DjGenre>>(); val cut = pieces(i)
            var g = next()
            for ((n, s) in cut.withIndex()) { if (n > 0 && s.part != DjSection.BUILD && cut[n - 1].part != DjSection.BUILD && s.part != DjSection.REST) g = next() else if (s.part == DjSection.BUILD && n > 0) g = next(); out += s to g }
            return out
        }

        private class Quill(val base: Double, val per: Double, steps: Int, key: Int, val gain: Float, val deep: Float, val fill: (Double) -> Boolean, val spb: Double) : DjLoops.Pen(steps, key) {
            val out = ArrayList<Ev>()
            private fun beat(step: Double) = base + step / 4 / per
            override fun put(h: DjKit.Hit, step: Double, g: Float, pan: Float, semis: Double, from: Double, long: Double) { val b = beat(step); if (fill(b)) return; val v = g * gain * h.trim; out += Ev(b, h, v * (1 - max(0f, pan)), v * (1 + min(0f, pan)), semis, from - semis, long / 4 / per) }
            override fun low(kind: String, step: Double, g: Float, note: Int, from: Int, long: Double) { val b = beat(step); if (!fill(b)) out += Ev(b, null, g * deep, g * deep, 0.0, (from - note).toDouble(), long / 4 / per, kind, note) }
            override fun rise(g: Float) { val x = DjLoops.noise((steps / 4 / per * spb * 0.93).toInt()); out += Ev(base, DjKit.Hit(1, ShortArray(x.size) { (x[it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }), g * gain, g * gain, 0.0, 0.0, 0.0) }
        }
        private fun parts(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { x -> x.substringBefore(":") to (x.substringAfter(":", "1").toFloatOrNull() ?: 1f) }

        /** Which genre every part of the song gets. [genre] = one genre, null = a journey; [own] = the record, except where [studio] says otherwise. */
        fun plan(i: DjInfo, genre: DjGenre?, studio: DjStudio, own: Boolean = false): List<Triple<DjSection, DjGenre, Boolean>> {
            val l = if (own) { val g = DjGenre.fitting(i).first(); pieces(i).map { it to g } } else if (genre != null) pieces(i).map { it to genre } else journey(i)
            return l.map { (s, g) -> val w = studio.genre.entries.firstOrNull { it.key >= s.from && it.key < s.to }?.value; if (w == null) Triple(s, g, own) else if (w.isEmpty()) Triple(s, g, true) else Triple(s, DjGenre.of(w) ?: g, false) }
        }
        /** Which beat plays in this kind of part: a build-up has that of the verse, and one that a person builds alone is the same everywhere. */
        fun kind(g: DjGenre, part: Int) = if (g === DjGenre.mine) DjSection.DROP else if (part == DjSection.BUILD) DjSection.VERSE else part
        /** The lines a genre plays in this kind of part, as they are or as they were changed. */
        fun rack(g: DjGenre, part: Int, key: Int, studio: DjStudio): List<DjRow> = studio.racks[DjStudio.key(g.id, part)] ?: DjKits.swap(plainRack(g, part, key), studio.sounds)
        fun plainRack(g: DjGenre, part: Int, key: Int) = parts(when (part) { DjSection.DROP -> g.drop; DjSection.REST -> g.rest; else -> g.verse }).flatMap { (id, v) -> DjLoops.rows(id, v, key) }

        /** Writes the remix from bar [from] on. [genre] = one genre, null = a journey. [prior] is what plays until then. */
        fun write(i: DjInfo, from: Int, genre: DjGenre?, prior: DjScore? = null, studio: DjStudio = DjStudio(), own: Boolean = false): DjScore {
            val plan = plan(i, genre, studio, own).filter { it.first.to > from }; val out = ArrayList<Ev>(); val places = ArrayList<Place>()
            if (prior != null) { val cut = i.bar + from * 4.0; for (k in 0 until prior.size) { val e = prior.get(k)!!; if (e.beat < cut - 0.01) out += e }; prior.places.filter { it.s.from < from }.mapTo(places) { Place(DjSection(it.s.from, min(it.s.to, from), it.s.part), it.genre, it.fit, it.plain) } }
            for ((n, x) in plan.withIndex()) { val (s0, g, plain) = x; val s = DjSection(max(from, s0.from), s0.to, s0.part); if (s.to <= s.from) continue; val f = if (plain) DjGenre.Fit(1.0, 1.0, 0f) else g.fit(i.bpm); places += Place(s, g, f, plain); if (plain) continue
                val a = i.bar + s.from * 4.0; val bars = s.to - s.from; val steps = (bars * 16 * f.per).toInt(); val z = a + bars * 4; val drop = plan.getOrNull(n + 1)?.let { it.first.part == DjSection.DROP && !it.third } == true
                val spb = i.spb * DjEngine.RATE / f.tempo
                // Before the drop everything stops for a beat; every eight bars a fill takes the place of the drums.
                val every = studio.fill.coerceIn(0, 16).let { if (it > bars) 8 else it }
                fun turn(b: Double): Boolean { val q = b - a; return every > 0 && bars >= 8 && s.part != DjSection.REST && q.mod(every * 4.0) >= every * 4 - 1 - 1e-6 }
                fun mute(b: Double) = b >= z - (if (s.part == DjSection.BUILD) studio.gap.coerceIn(0, 4).toDouble() else 0.0) - 1e-6
                fun play(id: String, gain: Float, hush: (Double) -> Boolean) { val l = DjLoops.get(id) ?: return; val q = Quill(a, f.per, steps, i.key, gain * g.gain * g.beat, gain * g.gain * g.low, hush, spb); l.play?.invoke(q); out += q.out }
                val rows = rack(g, kind(g, s.part), i.key, studio)
                fun strike(l: List<DjRow>, gain: Float, hush: (Double) -> Boolean) { val q = Quill(a, f.per, steps, i.key, gain * g.gain * g.beat, gain * g.gain * g.low, hush, spb); with(DjLoops) { for (r in l) q.play(r) }; out += q.out }
                if (g === DjGenre.mine) { strike(rows, 1f) { false }; continue }
                if (s.part == DjSection.BUILD) { strike(rows.filter { it.kind == DjRow.HIT }, 0.7f, ::mute); play("build", 0.75f, ::mute) }
                else {
                    strike(rows, 1f) { mute(it) || turn(it) }
                    if (every > 0 && s.part != DjSection.REST && bars >= 8) { val h = DjKit.get(studio.sounds["s"] ?: "s26"); val t = DjKit.get("tomlow"); var b = a + every * 4 - 1; while (b < z) { if (h != null && t != null) for ((k, v) in listOf(0.55f, 0.35f, 0.7f, 0.9f).withIndex()) out += Ev(b + k / 4.0, if (k == 1) t else h, 0.36f * v, 0.36f * v, 0.0, 0.0, 0.0); b += every * 4 } }
                }
                if (s.part != DjSection.BUILD) { DjKit.get("crash")?.let { out += Ev(a, it, if (s.part == DjSection.DROP) 0.3f else 0.16f, if (s.part == DjSection.DROP) 0.3f else 0.16f, 0.0, 0.0, 0.0) } }
                if (drop && s.part != DjSection.BUILD) DjKit.get("rev")?.let { h -> out += Ev(z - h.n / spb, h, 0.2f, 0.2f, 0.0, 0.0, 0.0) }
            }
            // What was cut and copied by hand.
            val hand = studio.edits.filter { it.t < DjTrack.N && !DjTrack.song(it.t) }
            if (hand.isNotEmpty()) { val cut = if (from > 0) i.bar + from * 4.0 - 0.01 else -1e9; val all: List<Ev> = if (from > 0) write(i, 0, genre, null, studio.copy(edits = emptyList()), own).ev.asList() else out.toList(); val bus = DjEdits.buses(studio)
                out.removeAll { e -> e.beat >= cut && hand.any { it.t == e.track && e.beat - i.bar >= it.a - 1e-4 && e.beat - i.bar < it.z - 1e-4 } }
                for (h in hand) if (!h.mute) { val g = DjStudio.gain(h.v); val by = h.a - h.src; val b = if (h.fx == null) -1 else bus[h.t to h.fx] ?: -1; for (e in all) { val q = e.beat - i.bar; if (e.track == h.t && q >= h.src - 1e-4 && q < h.src + h.z - h.a - 1e-4 && e.beat + by >= cut) out += e.moved(by, g, i.bar + h.z.toDouble(), b) } } }
            out.sortBy { it.beat }; return DjScore(i, prior?.from ?: from, places, out.toTypedArray())
        }
    }
}

/** A stretch of the song taken apart: the singer, and the tune without drums and bass. */
class DjTaken(val voice: ShortArray, /** Begins [DjLayer.LEAD] frames before the voice does. */ val tune: ShortArray, /** The stretch before it was there too. */ val joined: Boolean, /** When it was taken apart into four: everything in here, and [voice] and [tune] are empty. */ val four: DjFourth? = null)
/** The same as four parts, each with its plugins on it: voice, tune, drums, bass, then recordings by their number. All begin [DjLayer.LEAD] frames early and overlap the next one. */
class DjFourth(val x: Array<ShortArray>, val g: FloatArray, val takes: Map<Long, Pair<ShortArray, Float>>, /** What was on them. */ val made: String)

/** What a deck needs to play its song as a remix. The sound thread reads; one worker fills it. */
class DjLayer(val info: DjInfo) {
    companion object {
        private val NONE = ShortArray(0); private const val GLIDE = 2460; private const val SINGER = 0.415f; private const val TUNE = 0.45f
        const val LEAD = 4096; const val FADE = 1024; private const val N = 4096; private const val HOP = 1024; private const val R = DjEngine.RATE

        /** The tune in [x] (stereo): what stays the same from moment to moment is a note, what is there in all pitches at once is a drum. Nothing below 200 Hz. */
        fun tune(x: FloatArray): FloatArray {
            val n = x.size / 2; val fr = (n + N) / HOP; val h = N / 2 + 1; val fft = DjFft(N); val w = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
            val re = Array(fr) { FloatArray(N) }; val im = Array(fr) { FloatArray(N) }; val mag = Array(fr) { FloatArray(h) }; val top = min(h, 1400)
            for (t in 0 until fr) { val a = t * HOP - N + HOP; val p = re[t]; val q = im[t]; for (k in 0 until N) { val i = a + k; if (i in 0 until n) { p[k] = x[i * 2] * w[k]; q[k] = x[i * 2 + 1] * w[k] } }; fft.run(p, q)
                val m = mag[t]; for (k in 0 until h) { val o = (N - k) and (N - 1); m[k] = sqrt(p[k] * p[k] + q[k] * q[k] + p[o] * p[o] + q[o] * q[o]) } }
            // The middle of the last and next moments against the middle of the pitches around.
            val across = Array(fr) { FloatArray(h) }; val M = 17; val c = M / 2; val s = FloatArray(M)
            fun swap(len: Int, old: Float, new: Float) { var j = 0; while (j < len - 1 && s[j] != old) j++; while (j < len - 1 && s[j + 1] < new) { s[j] = s[j + 1]; j++ }; while (j > 0 && s[j - 1] > new) { s[j] = s[j - 1]; j-- }; s[j] = new }
            for (t in 0 until fr) { val m = mag[t]; val o = across[t]; s.fill(0f); for (k in 0..c) swap(M, 0f, m[k]); for (k in 0 until top) { o[k] = s[c]; swap(M, if (k - c >= 0) m[k - c] else 0f, if (k + c + 1 < h) m[k + c + 1] else 0f) } }
            val col = FloatArray(fr); val hpf = FloatArray(h) { ((it * R / N.toFloat() - 150) / 90).coerceIn(0f, 1f) }; val g = Array(fr) { FloatArray(h) }
            for (k in 0 until top) { if (hpf[k] == 0f) continue; for (t in 0 until fr) col[t] = mag[t][k]; s.fill(0f); for (t in 0..min(c, fr - 1)) swap(M, 0f, col[t])
                for (t in 0 until fr) { val a = s[c]; val b = across[t][k] * 1.15f; val u = a * a; g[t][k] = u / (u + b * b + 1e-12f) * hpf[k]; swap(M, if (t - c >= 0) col[t - c] else 0f, if (t + c + 1 < fr) col[t + c + 1] else 0f) } }
            val out = FloatArray(x.size)
            for (t in 0 until fr) { val p = re[t]; val q = im[t]; for (k in 0 until h) { val e = g[t][k]; p[k] *= e; q[k] = -q[k] * e; if (k in 1 until N / 2) { p[N - k] *= e; q[N - k] = -q[N - k] * e } }; fft.run(p, q)
                val a = t * HOP - N + HOP; for (k in 0 until N) { val i = a + k; if (i in 0 until n) { val e = w[k] / N / 1.5f; out[i * 2] += p[k] * e; out[i * 2 + 1] -= q[k] * e } } }
            return out
        }

        /** The note (0 = C) the harmony stands on in [x], music without the singer. */
        fun root(x: FloatArray, a: Int, z: Int, key: Int): FloatArray {
            // An eighth of the samples is enough for the bass and the chord above it.
            val n = (z - a) / 8; if (n < 1500) return FloatArray(12) { if (it == (if (key < 0) 9 else key % 12)) 0.5f else 0f }; val y = FloatArray(n); var l1 = 0f; var l2 = 0f; val c = (1 - kotlin.math.exp(-2 * PI * 1300 / R)).toFloat()
            for (i in 0 until n * 8) { val v = x[(a + i) * 2] + x[(a + i) * 2 + 1]; l1 += (v - l1) * c; l2 += (l1 - l2) * c; if (i % 8 == 7) y[i / 8] = l2 }
            val low = FloatArray(12); val up = FloatArray(12); val sr = R / 8.0
            for (m in 28..76) { val f = 440 * 2.0.pow((m - 69) / 12.0); val len = min(n, (sr * (if (m < 52) 0.7 else 0.3)).toInt()); val k = 2 * cos(2 * PI * f / sr); var sum = 0.0; var at = 0; var many = 0; val w = FloatArray(len) { (0.5 - 0.5 * cos(2 * PI * it / len)).toFloat() }
                while (at + len <= n) { var s1 = 0.0; var s2 = 0.0; for (i in 0 until len) { val s = y[at + i] * w[i] + k * s1 - s2; s2 = s1; s1 = s }; sum += sqrt(max(0.0, s1 * s1 + s2 * s2 - k * s1 * s2)) / len; at += len * 2 / 3; many++ }
                val v = (sum / max(1, many)).toFloat(); if (m < 52) low[m % 12] += v else up[m % 12] += v }
            fun norm(v: FloatArray) { val t = v.max().coerceAtLeast(1e-9f); for (i in v.indices) v[i] /= t }; norm(low); norm(up)
            val scale = if (key < 0) null else if (key < 12) intArrayOf(0, 2, 4, 5, 7, 9, 11) else intArrayOf(0, 2, 3, 5, 7, 8, 10)
            return FloatArray(12) { r -> low[r] * 1.3f + low[(r + 7) % 12] * 0.25f + up[r] * 0.8f + max(up[(r + 3) % 12], up[(r + 4) % 12]) * 0.5f + up[(r + 7) % 12] * 0.6f + (if (scale != null && Math.floorMod(r - key, 12) in scale) 0.45f else 0f) + (if (key >= 0 && r == key % 12) 0.12f else 0f) }
        }
    }

    val bars = max(1, (info.beats.size - 1 - info.bar) / 4)
    /** Never changed, only replaced by the worker, so that the sound thread always sees one that fits together. */
    @Volatile private var taken: Map<Int, DjTaken> = emptyMap()
    /** The note each bar stands on, -1 = not heard yet. */
    val roots = IntArray(bars) { -1 }; private val part = IntArray(bars); private val heard = arrayOfNulls<FloatArray>(bars)
    /** Bars that can be played as a remix. Decided before the song gets there, and never while it plays. */
    @Volatile private var ok = BooleanArray(bars)
    @Volatile var score: DjScore? = null
    /** The sliders and what is switched off. */
    @Volatile var mixer = DjMixer(DjStudio(), bars)
    /** What a stretch of the song was turned into the remix with. */
    class Look(val score: DjScore?, val mixer: DjMixer, val taken: Map<Int, DjTaken>, val ok: BooleanArray) { fun same(o: Look) = score === o.score && mixer === o.mixer && taken === o.taken && ok === o.ok }

    fun has(k: Int) = taken.containsKey(k)
    /** What stretch [k] was made with, null = not from the four parts. */
    fun made(k: Int) = taken[k]?.four?.made
    fun ready(bar: Int) = ok.getOrElse(bar) { false }
    fun barAt(beat: Double) = floor((beat - info.bar) / 4 + 1e-6).toInt()
    private fun line(bar: Int) = info.secAt(info.bar + bar * 4.0)

    /** Takes in stretch [k] of the song: [mix] and the [voice] in it, [DjStems.STEP] frames. */
    fun take(k: Int, mix: FloatArray, voice: ShortArray, before: FloatArray?) {
        val st = DjStems.STEP; val pre = LEAD * 2; val x = FloatArray((pre + st) * 2); val was = taken[k - 1]?.takeIf { it.four == null }
        if (was != null && before != null) for (i in 0 until pre * 2) x[i] = before[i] - was.voice[(st - pre) * 2 + i] / 32767f
        for (i in 0 until st * 2) x[pre * 2 + i] = mix[i] - voice[i] / 32767f
        val t = tune(x); val y = ShortArray((st + FADE) * 2) { (t[(pre - LEAD) * 2 + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }
        for (b in 0 until bars) { val a = (line(b) * R).toLong() - k.toLong() * st + pre; val z = (line(b + 1) * R).toLong() - k.toLong() * st + pre; val u = max(if (was != null) 0L else pre.toLong(), a).toInt(); val v = min((pre + st).toLong(), z).toInt()
            if (v - u > part[b]) { part[b] = v - u; stands(b, root(x, u, v, info.key)) } }
        taken = taken + (k to DjTaken(voice, y, was != null && before != null || taken[k - 1]?.four != null))
        fun loud(z: ShortArray) = FloatArray(st / 2048) { q -> var s = 0f; for (j in q * 4096 until q * 4096 + 4096) { val u = z[j] / 32767f; s += u * u }; sqrt(s / 4096) }
        heardV[k] = loud(voice); heardT[k] = loud(y); weigh(strong(heardV.values), strong(heardT.values))
    }
    // Every song has its singer and its tune at another level. In a remix they stand where they belong against the new beat.
    private val heardV = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>(); private val heardT = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>()
    @Volatile private var wantV = 1f; @Volatile private var wantT = 1f; private var liftV = 1f; private var liftT = 1f; private var set = false
    private fun strong(l: Collection<FloatArray>): Float { val a = l.flatMap { it.asList() }.sorted(); return if (a.isEmpty()) 0f else a[a.size * 9 / 10] }
    /** [v], [t]: how loud the singer and the tune are where they are loud. */
    private fun weigh(v: Float, t: Float) { val song = 10f.pow(info.lufs / 20); if (v > song * 0.12f) wantV = (song * SINGER / v).coerceIn(0.4f, 1.35f); if (t > song * 0.04f) wantT = (song * TUNE / t).coerceIn(0.7f, 2.6f); if (score == null || !set) { liftV = wantV; liftT = wantT; set = true } }

    // Harmony comes round every four or eight bars: what was heard there before helps where this bar is unsure.
    private fun stands(b: Int, h: FloatArray) { heard[b] = h; roots[b] = (0..11).maxBy { r -> h[r] + 0.35f * (heard.getOrNull(b - 4)?.get(r) ?: 0f) + 0.35f * (heard.getOrNull(b - 8)?.get(r) ?: 0f) } }

    /** What the bars between two places stand on, from the four parts: the bass and the chords without drums and singer. */
    fun listen(p: DjParts, from: Long, to: Long) {
        for (b in 0 until bars) { if (part[b] == Int.MAX_VALUE) continue; val a = (line(b) * R).toLong(); val z = (line(b + 1) * R).toLong(); if (z <= from || a >= to) continue; part[b] = Int.MAX_VALUE; val n = (z - a).toInt().coerceIn(0, R * 8); val c = p.read(DjSplitter.REST, a, n); val l = p.read(DjSplitter.BASS, a, n); stands(b, root(FloatArray(n * 2) { (c[it] + l[it]) / 32767f }, 0, n, info.key)) }
    }
    /** What [take] of a song is made from: its four parts, the plugins on them, and recordings that run along. */
    class Kit(val parts: DjParts, val fx: Map<Int, List<DjFx>>, val place: DjPlace, val takes: List<Pair<DjTake, List<DjFx>>>, /** A recording, one side, from any place in the song. */ val take: (DjTake, Long, Int) -> FloatArray, edits: List<DjEdit> = emptyList()) {
        /** Copies and pieces with plugins of their own. */
        val edits = edits.filter { (it.t == DjEdit.TAKE || DjTrack.song(it.t)) && !it.mute && (it.src != it.a || it.fx != null || it.i > 0f || it.o > 0f) }.map { it.copy(v = 0f) }
        val name = listOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.RECORD, DjTrack.LOW).joinToString("|") { t -> fx[t].orEmpty().filter { it.on }.toString() + DjEdits.on(this.edits, t) } + "|" + takes.joinToString { "${it.first.id} ${it.first.sec} ${it.first.top} ${it.second.filter { f -> f.on }} ${DjEdits.on(this.edits, DjEdit.TAKE, it.first.id)}" }
    }
    /** Takes in stretch [k] from the four parts, with the plugins on. */
    fun take(k: Int, kit: Kit) {
        val st = DjStems.STEP; val at = k.toLong() * st - LEAD; val n = st + FADE; listen(kit.parts, at, at + n); weigh(kit.parts.tops[DjSplitter.VOICE], kit.parts.tops[DjSplitter.REST]); val beat = { p: Long -> info.beatAt(p / R.toDouble()) }; val was = taken[k]?.four
        val g = FloatArray(4) { 1f }
        val spot = { b: Int -> (info.secAt(info.bar + b.toDouble()) * R).toLong() }
        /** A track with its plugins, its copies, and the pieces that have plugins of their own. */
        fun make(l: List<DjFx>, e: List<DjEdit>, w: DjPlace, read: (Long, Int) -> FloatArray): FloatArray {
            val raw = { a: Long, m: Int -> if (e.isEmpty()) read(a, m) else DjEdits.arranged(e, a, m, spot, read) }; val x = DjPlugs.render(l, w, at, n, raw, beat)
            for (q in e) { val own = q.fx ?: continue; val a = max(at, spot(q.a) - 240); val z = min(at + n, spot(q.z)); if (z <= a) continue; val y = DjPlugs.render(own.filter { it.on }, w, a, (z - a).toInt(), raw, beat); val o = ((a - at) * 2).toInt()
                for (i in 0 until (z - a).toInt()) { val u = min(((a + i - spot(q.a) + 240) / 240f).coerceIn(0f, 1f), ((spot(q.z) - a - i) / 240f).coerceIn(0f, 1f)); for (c in 0..1) x[o + i * 2 + c] += (y[i * 2 + c] - x[o + i * 2 + c]) * u } }
            return x }
        // What did not change is not made again.
        fun same(q: Int) = was != null && was.made.split("|").getOrNull(q) == kit.name.split("|")[q]
        val x = Array(4) { q -> val t = intArrayOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.RECORD, DjTrack.LOW)[q]; val from = intArrayOf(DjSplitter.VOICE, DjSplitter.REST, DjSplitter.DRUMS, DjSplitter.BASS)[q]; val l = kit.fx[t].orEmpty().filter { it.on }
            val e = DjEdits.on(kit.edits, t).filter { spot(it.z) > at - 6 * R && spot(it.a) - 240 < at + n + R }
            if (l.isEmpty() && e.isEmpty()) kit.parts.read(from, at, n) else if (same(q)) { g[q] = was!!.g[q]; was.x[q] }
            else pack(make(l, e, if (from == DjSplitter.VOICE) kit.place else DjPlace(kit.place.key, kit.parts.tops[from], kit.place.tuning)) { a, m -> val s = kit.parts.read(from, a, m); FloatArray(s.size) { s[it] / 32767f } }).let { (s, v) -> g[q] = v; s } }
        val takes = kit.takes.mapNotNull { (t, l) -> val a = (t.sec * R).toLong(); val z = a + (t.long * R).toLong() + 5 * R; val e = DjEdits.on(kit.edits, DjEdit.TAKE, t.id); if ((z <= at || a >= at + n) && e.none { spot(it.z) > at && spot(it.a) - 240 < at + n }) null else t.id to pack(make(l, e, DjPlace(kit.place.key, t.top)) { p, m -> kit.take(t, p, m) }) }.toMap()
        taken = taken + (k to DjTaken(NONE, NONE, true, DjFourth(x, g, takes, kit.name)))
    }
    private fun pack(x: FloatArray): Pair<ShortArray, Float> { var top = 1f; for (v in x) top = max(top, abs(v)); return ShortArray(x.size) { (x[it] / top * 32767).toInt().toShort() } to top }
    /** Marks what can be played now from bar [now] on and lets go of what is far away. */
    /** [soon]: in a loop or in the studio the bar that is heard changes over at once ([run] glides); a short loop would never get there otherwise. */
    fun settle(now: Int, keep: Collection<Int>, soon: Boolean = false) = settle(now, soon) { it in keep }
    fun settle(now: Int, keep: IntRange) = settle(now, false) { it in keep }
    private fun settle(now: Int, soon: Boolean, keep: (Int) -> Boolean) {
        val taken = taken; val far = taken.keys.filter { !keep(it) }.toSet(); val n = ok.copyOf(); val st = DjStems.STEP.toLong()
        fun covered(b: Int): Boolean { if (b >= bars) return false; val a = ((line(b) - 0.03) * R).toLong(); val z = ((line(b + 1) + 0.03) * R).toLong(); val p = Math.floorDiv(a, st).toInt(); val q = Math.floorDiv(z + LEAD, st).toInt()
            return (p..q).all { taken.containsKey(it) && it !in far } && (taken[p]!!.joined || a >= p * st) && (p + 1..q).all { taken[it]!!.joined } }
        for (b in 0 until bars) if (soon || b < now - 1 || b > now + 1) n[b] = covered(b) && (soon || n[b] || b > now + 1)
        if (!n.contentEquals(ok)) ok = n; if (far.isNotEmpty()) this.taken = taken - far
    }

    /** Whether this bar is heard as a remix. */
    fun on(bar: Int) = on(bar, score)
    private fun on(bar: Int, s: DjScore?, ok: BooleanArray = this.ok): Boolean { if (s == null) return false; return bar >= s.from && bar < s.until && bar < bars - 1 && ok.getOrElse(bar) { false } && s.at(bar) != null }

    private val g0 = FloatArray(5); private val g1 = FloatArray(5); private val part0 = FloatArray(GLIDE * 2); private val one = FloatArray(192); private val two = FloatArray(192)
    /** How much of the singer, the tune, the drums and the bass of the record is heard at this second, and how much of the record as it is. */
    private fun gains(sec: Double, g: FloatArray, k: Look) { val m = k.mixer; val s = k.score
        val beat = info.beatAt(sec + 0.004); val bar = barAt(beat); val bq = floor(beat - info.bar).toInt()
        // A part that stays the record, but something was cut or copied in it.
        if (s != null && bar >= s.from && bar < s.until && m.edited.getOrElse(bar) { false } && k.ok.getOrElse(bar) { false } && s.plain(bar)) { g[0] = m.plain * m.cut(DjTrack.VOICE, bq); g[1] = m.plain * m.cut(DjTrack.TUNE, bq); g[2] = m.plain * m.cut(DjTrack.RECORD, bq); g[3] = m.plain * m.cut(DjTrack.LOW, bq); g[4] = 0f; return }
        if (s == null || !on(bar, s, k.ok)) { g.fill(0f); g[4] = if (s != null && bar >= s.from && bar < s.until) m.plain else 1f; return }
        val p = s.at(bar)!!; val q = beat - info.bar - bar * 4; val last = bar == p.s.to - 1; val gen = p.genre; g[4] = 0f
        g[2] = m.at(DjTrack.RECORD, bar) * m.cut(DjTrack.RECORD, bq); g[3] = m.at(DjTrack.LOW, bar) * m.cut(DjTrack.LOW, bq); val cv = m.cut(DjTrack.VOICE, bq); val ct = m.cut(DjTrack.TUNE, bq)
        if (gen === DjGenre.mine) { g[0] = m.at(DjTrack.VOICE, bar) * cv; g[1] = m.at(DjTrack.TUNE, bar) * ct; return }
        g[0] = if (p.s.part == DjSection.DROP) 0.96f else 1f
        var t = when (p.s.part) { DjSection.DROP -> gen.tune; DjSection.REST -> 1f; else -> min(1f, gen.tune + 0.1f) }
        if (p.s.part == DjSection.BUILD && last && q >= 4 - k.mixer.gap) t = 0f
        // The tune breathes with the kick.
        val pump = if (m.pump >= 0) m.pump else gen.pump
        if (pump > 0 && p.s.part == DjSection.DROP) { val f = (beat * p.fit.per).let { it - floor(it) }; t *= 1 - pump * (1 - (f / 0.55).coerceIn(0.0, 1.0)).pow(1.5).toFloat() }
        g[0] *= liftV * m.at(DjTrack.VOICE, bar) * cv; g[1] = t * liftT * m.at(DjTrack.TUNE, bar) * ct
    }
    /** Turns [n] frames of the song in [x], from frame [at] on, into the remix. [was]: what the frames before were made with. */
    fun run(at: Long, x: FloatArray, n: Int, was: Look? = null): Look {
        val now = Look(score, mixer, taken, ok); if (now.score == null && was?.score == null) return now
        // Something changed: the part that was already heard stays as it was, then it glides over.
        if (was == null || was.same(now)) { lay(at, x, n, now); return now }
        val m = min(n, GLIDE); x.copyInto(part0, 0, 0, m * 2); lay(at, part0, m, was); lay(at, x, n, now)
        for (i in 0 until m) { val u = ((i - 1500) / 960f).coerceIn(0f, 1f); if (u >= 1f) break; for (c in i * 2..i * 2 + 1) x[c] = part0[c] + (x[c] - part0[c]) * u }
        return now
    }
    private fun lay(at: Long, x: FloatArray, n: Int, k: Look) {
        val st = DjStems.STEP; var i = 0; gains(at / R.toDouble(), g0, k); val takes = k.mixer.takes
        while (i < n) { val m = min(96, n - i); gains((at + i + m) / R.toDouble(), g1, k)
            if ((0..3).any { g0[it] != 0f || g1[it] != 0f } || g0[4] != 1f || g1[4] != 1f || takes.isNotEmpty()) { var j = 0
                while (j < m) { val p = at + i + j; if (p < 0) { j++; continue }
                    val e = ((p + LEAD) / st).toInt(); val w = ((p + LEAD) % st).toInt(); val b = k.taken[e]; val old = k.taken[e - 1]
                    // As far as one stretch goes alike: its overlap with the one before, the place where the old kind of voice changes over, its end.
                    val len = min(m - j, if (w < FADE) FADE - w else if (w < LEAD) LEAD - w else st - w); val o = (i + j) * 2
                    piece(k, b, e, w, p, x, o, len, j, m, one)
                    if (w < FADE && old != null) { piece(k, old, e - 1, st + w, p, x, o, len, j, m, two); for (q in 0 until len) { val u = (w + q) / FADE.toFloat(); x[o + q * 2] = two[q * 2] + (one[q * 2] - two[q * 2]) * u; x[o + q * 2 + 1] = two[q * 2 + 1] + (one[q * 2 + 1] - two[q * 2 + 1]) * u } }
                    else one.copyInto(x, o, 0, len * 2)
                    j += len } }
            g1.copyInto(g0); i += m }
    }
    /** [len] frames at [p] out of stretch [e], [w] frames after it begins; they are the frames from [j] on of a block of [m]. */
    private fun piece(k: Look, t: DjTaken?, e: Int, w: Int, p: Long, x: FloatArray, o: Int, len: Int, j: Int, m: Int, y: FloatArray) {
        val v = t?.four; fun a(c: Int): Float { return g0[c] + (g1[c] - g0[c]) * j / m }; fun d(c: Int): Float { return (g1[c] - g0[c]) / m }
        if (v == null) {
            val r = a(4) + a(2); val dr = d(4) + d(2); if (t == null) { for (q in 0 until len) { val f = r + dr * q; y[q * 2] = x[o + q * 2] * f; y[q * 2 + 1] = x[o + q * 2 + 1] * f }; return }
            val s = k.taken[(p / DjStems.STEP).toInt()]?.takeIf { it.four == null }; val vo = ((p % DjStems.STEP) * 2).toInt(); val gv = (a(0) - a(2)) / 32767; val dv = (d(0) - d(2)) / 32767; val gt = (a(1) - a(2)) / 32767; val dt = (d(1) - d(2)) / 32767; val tu = t.tune
            for (q in 0 until len) { val f = r + dr * q; val h = gt + dt * q; val g = gv + dv * q; for (c in 0..1) { val z = q * 2 + c; y[z] = x[o + z] * f + tu[w * 2 + z] * h + (if (s != null) s.voice[vo + z] * g else 0f) } }
            return }
        val r = a(4); val dr = d(4); for (q in 0 until len) { val f = r + dr * q; y[q * 2] = x[o + q * 2] * f; y[q * 2 + 1] = x[o + q * 2 + 1] * f }
        for (c in 0..3) { val g = a(c) * v.g[c] / 32767; val dg = d(c) * v.g[c] / 32767; if (g == 0f && dg == 0f) continue; val z = v.x[c]; for (q in 0 until len) { val f = g + dg * q; y[q * 2] += z[(w + q) * 2] * f; y[q * 2 + 1] += z[(w + q) * 2 + 1] * f } }
        if (k.mixer.takes.isNotEmpty() && k.score != null) { val bt = info.beatAt((p + len / 2) / R.toDouble()); val bar = barAt(bt); val bq = floor(bt - info.bar).toInt(); if (bar >= k.score.from && bar < k.score.until) for (s in k.mixer.takes) { val (z, g) = v.takes[s.id] ?: continue; if (s.g == 0f || !s.on.getOrElse(bar) { false }) continue; val f = s.g * g / 32767 * (s.cut?.let { it[bq.coerceIn(0, it.size - 1)] } ?: 1f); if (f == 0f) continue; for (q in 0 until len) { y[q * 2] += z[(w + q) * 2] * f; y[q * 2 + 1] += z[(w + q) * 2 + 1] * f } } }
    }

    // ---- the drummer ----
    private class Note { var h: DjKit.Hit? = null; var p = 0.0; var step = 1.0; var slide = 0.0; var l = 0f; var r = 0f; var wait = 0; var left = 0; var age = 0; var low = false; var g = 1f; var down = 0f; var track = 0; var bus = 0; /** The slider of its track. */ var vol = 1f }
    private val lanes = Array(DjStudio.LANES) { DjLanePlayer() }
    private val notes = Array(48) { Note() }; private var done = Double.NaN
    /** What is played now, for the screen: null = the original. */
    @Volatile var now: DjScore.Place? = null; private set
    private val level = 10f.pow((info.lufs + 5.6f) / 20)

    private fun hush(frames: Int, lowOnly: Boolean = false) { for (v in notes) if (v.h != null && (!lowOnly || v.low)) v.down = v.g / frames }
    /** Plays the strokes between beats [b0] and [b1] of the song into these [n] frames, on top of it. */
    fun play(l: FloatArray, r: FloatArray, n: Int, b0: Double, b1: Double, rate: Double, going: Boolean) {
        // Slowly, so that nobody hears it move.
        liftV += (wantV - liftV) * 0.001f; liftT += (wantT - liftT) * 0.001f
        val s = score; val lag = mixer.late * info.rateAt(info.secAt(b0)); val c0 = b0 - lag; val c1 = b1 - lag
        if (s != null && going && b1 > b0) {
            if (done.isNaN() || abs(done - c0) > 0.25) { done = c0; hush(480, true) }
            val bar = barAt(b0); val here = if (on(bar)) s.at(bar) else null; if (here == null && now != null) hush(960, true); now = here
            var k = s.first(done)
            while (true) { val e = s.get(k) ?: break; if (e.beat >= c1) break; k++; val at = barAt(e.beat); if (!(on(at) || at >= s.from && at < s.until && s.plain(at)) || !mixer.on(e.track, at)) continue
                val off = ((e.beat - c0) / (c1 - c0) * n).toInt().coerceIn(0, n - 1); var h = e.hit; var semis = e.semis
                if (h == null) { val m = DjLoops.low(roots[barAt(e.beat)].let { if (it < 0) (if (info.key < 0) 9 else info.key % 12) else it }) + e.note; val (x, own) = DjLoops.string(e.low, m) ?: continue; h = x; semis = (m - own).toDouble(); hush(300, true) }
                val v = notes.firstOrNull { it.h == null } ?: notes.maxBy { it.age }; v.h = h; v.p = 0.0; v.step = 2.0.pow(semis / 12); v.slide = 2.0.pow(e.slide / 12) - 1; v.l = e.l * level / 32767; v.r = e.r * level / 32767; v.wait = off; v.age = 0; v.low = e.low.isNotEmpty(); v.track = e.track; v.bus = e.bus; v.vol = mixer.g[e.track]; v.g = 1f; v.down = 0f; v.left = if (e.long > 0) (e.long / rate * R).toInt() else Int.MAX_VALUE }
            done = max(done, c1)
        } else if (now != null || !done.isNaN()) { hush(960); now = null; done = Double.NaN }
        // The beats that were added run along with the song.
        val m0 = mixer; val b = barAt(b0); val live = s != null && going && b1 > b0 && b >= s.from && b < s.until
        for (k in lanes.indices) { val q = m0.lanes.getOrNull(k); val p = lanes[k]; if (q == null && !p.busy) continue
            val now = if (live && q != null) q.made.minByOrNull { abs(it.rate / it.per - rate) } else null; if (b1 > b0) { val lag2 = (q?.late ?: 0.0) * info.rateAt(info.secAt(b0)); p.play(l, r, n, now, if (now != null && q!!.on.getOrElse(b) { false }) q.g else 0f, b0 - lag2, b1 - lag2, info.bar + (q?.from?.getOrNull(b) ?: 0) * 4.0) } }
        // Tracks with plugins are collected first, each by itself.
        for ((t, x) in m0.live) if (notes.any { it.h != null && it.bus == t }) { bus[t]?.fill(0f) ?: run { bus[t] = FloatArray(n * 2 + 64) }; if (bus[t]!!.size < n * 2) bus[t] = FloatArray(n * 2); x.left = x.long } else if (x.left > 0) bus[t]?.fill(0f)
        for (v in notes) { val h = v.h ?: continue; val vol0 = v.vol; val vol1 = m0.g[v.track]; v.vol = vol1; val x = h.x; val c = h.ch; val m = h.n - 1; val own = if (m0.live.containsKey(v.bus)) bus[v.bus] else null
            var i = v.wait; v.wait = 0
            while (i < n) { val q = v.p.toInt(); if (q >= m || v.g <= 0f) { v.h = null; break }; val t = (v.p - q).toFloat(); if (v.left <= 480 && v.down == 0f) v.down = 1f / 480
                val a = x[q * c]; val b = x[q * c + c - 1]; val w = v.g * (vol0 + (vol1 - vol0) * i / n); val yl = (a + (x[(q + 1) * c] - a) * t) * v.l * w; val yr = (b + (x[(q + 1) * c + c - 1] - b) * t) * v.r * w; if (own != null) { own[i * 2] += yl; own[i * 2 + 1] += yr } else { l[i] += yl; r[i] += yr }
                v.p += if (v.slide == 0.0 || v.age > 4800) v.step else v.step * (1 + v.slide * (1 - v.age / 4800.0).let { it * it }); v.g -= v.down; v.left--; v.age++; i++ } }
        for ((t, x) in m0.live) { if (x.left <= 0) continue; val y = bus[t] ?: continue; x.left -= n; val u = if (b1 > b0) b0 else 0.0; val z = if (b1 > b0) b1 else n / R.toDouble() * 2; for (p in x.chain) p.run(y, 0, n, u, z); for (i in 0 until n) { l[i] += y[i * 2]; r[i] += y[i * 2 + 1] } }
    }
    private val bus = arrayOfNulls<FloatArray>(DjTrack.N + DjEdits.BUSES)
    val ringing get() = notes.any { it.h != null } || lanes.any { it.busy } || mixer.live.values.any { it.left > 0 }
    /** One stroke of a sound, to hear it. */
    fun knock(name: String, g: Float) { val h = DjKit.get(name) ?: return; val v = notes.firstOrNull { it.h == null } ?: return; v.h = h; v.p = 0.0; v.step = 1.0; v.slide = 0.0; v.l = g * h.trim * level / 32767; v.r = v.l; v.wait = 0; v.age = 0; v.low = false; v.track = h.track; v.bus = h.track; v.vol = mixer.g[h.track]; v.g = 1f; v.down = 0f; v.left = Int.MAX_VALUE }

    /** The speed this place of the song wants, null = nothing to say. */
    fun tempo(beat: Double): Double? { val s = score ?: return null; val b = barAt(beat + 1); return if (on(b)) s.at(b)!!.fit.tempo else if (b >= s.from) 1.0 else null }
}
