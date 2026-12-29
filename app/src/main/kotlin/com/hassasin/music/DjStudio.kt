package com.hassasin.music

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.max
import kotlinx.serialization.Serializable

/** The tracks of a remix. Those of the [song] come from the record, the others are played new. */
object DjTrack {
    const val VOICE = 0; const val TUNE = 1; const val RECORD = 2; const val KICK = 3; const val SNARE = 4; const val HATS = 5; const val PERC = 6; const val BASS = 7; const val KEYS = 8; const val FX = 9
    /** The bass of the record: only when the song was taken apart into four. Until then [RECORD] has both. */
    const val LOW = 10
    const val N = 11
    val names = listOf("Vocals", "Music", "Original beat", "Kick", "Snare, clap", "Hats", "Percussion", "Bass", "Keys", "Effects", "Song's bass")
    fun song(t: Int) = t <= RECORD || t == LOW
    /** In the order they are shown. */
    fun shown(four: Boolean) = if (four) listOf(VOICE, TUNE, RECORD, LOW, KICK, SNARE, HATS, PERC, BASS, KEYS, FX) else (0..FX).toList()
    fun name(t: Int, four: Boolean) = if (four && t == RECORD) "Song's drums" else names[t]
    private val numbered = Regex("[a-z]+\\d+")
    /** Which track a sound of the kit belongs to. */
    fun of(hit: String): Int = when {
        hit.isEmpty() || hit.startsWith("crash") || hit == "rev" -> FX
        hit.startsWith("snap") -> SNARE; hit == "ride" -> HATS; hit.startsWith("rim") -> PERC
        hit.startsWith("t_") -> PERC
        numbered.matches(hit) -> when (hit.trimEnd { it.isDigit() }) { "k" -> KICK; "s", "c" -> SNARE; "h", "o" -> HATS; "b", "fb" -> BASS; else -> KEYS }
        else -> PERC
    }
}

/** One line of a beat: a sound and when it is struck (see [DjLoops.Pen.line]), or a bass with its notes. */
@Serializable
data class DjRow(
    val s: String, val g: Float, val p: String = "", val pan: Float = 0f, val swing: Double = 0.0, val tune: Double = 0.0, val div: Int = 4,
    /** A bass: step, half-tones above the root, length, 1 = slides there. Keys: step and the notes struck together. */
    val notes: List<List<Int>> = emptyList(), val kind: Int = HIT, val long: Double = 0.0,
    /** Its own volume, as the sliders have it. */
    val v: Float = 0.75f,
    /** The notes last two bars, also when there are none in the second. */
    val two: Boolean = false,
) {
    companion object { const val HIT = 0; const val BASS = 1; const val KEYS = 2 }
    val track get() = if (kind == BASS) DjTrack.BASS else if (kind == KEYS) DjTrack.KEYS else DjTrack.of(s)
    /** Written out over a bar at least, so that one step can be changed alone. */
    fun wide(): DjRow { val bar = div * 4; if (kind != HIT || p.length >= bar && p.length % bar == 0) return this; val n = if (p.isEmpty()) bar else if (bar % p.length == 0) bar else bar * 2; return copy(p = String(CharArray(n) { if (p.isEmpty()) '.' else p[it % p.length] })) }
}

/** A track that was added: a beat of the catalogue, a [pad] = a piece of any song, or a [take] = your own voice. In which bars it plays, and what is on it. */
@Serializable
data class DjLane(val loop: String, val on: Set<Int> = emptySet(), val v: Float = 0.75f, val mute: Boolean = false, val solo: Boolean = false, val fx: List<DjFx> = emptyList(),
    /** Moved against the song, in milliseconds: + = later. */
    val late: Float = 0f, val pad: DjPad? = null, val take: DjTake? = null)
/** A recording that was made while the song played: it begins at [sec] of the song. */
@Serializable
data class DjTake(val id: Long, val name: String, val sec: Double, val long: Double, /** How loud the singer is. */ val top: Float = 0.1f)

/** What a person made of a remix. Kept for every song. */
@Serializable
data class DjStudio(
    /** What it began as: a genre, "journey", or "own" = every part chosen by hand. */
    val base: String = "",
    /** The record against everything new; sliders, [EVEN] = as it is. */
    val song: Float = EVEN, val remix: Float = EVEN,
    /** The sliders of the tracks. The beat of the record is silent at first. */
    val vol: List<Float> = START, val mute: Set<Int> = emptySet(), val solo: Set<Int> = emptySet(),
    /** Bars in which a track is silent. */
    val off: Map<Int, Set<Int>> = emptyMap(),
    /** What was cut, copied and changed on the timeline. They do not overlap on a track. */
    val edits: List<DjEdit> = emptyList(),
    /** Pieces cut out of the song, ready to be placed. */
    val cuts: List<DjCut> = emptyList(),
    /** The genre of the part that begins at this bar; "" = the record itself. */
    val genre: Map<Int, String> = emptyMap(),
    /** Beats that were changed, by genre and part. */
    val racks: Map<String, List<DjRow>> = emptyMap(),
    val lanes: List<DjLane> = emptyList(),
    /** The plugins on each track. */
    val fx: Map<Int, List<DjFx>> = emptyMap(),
    /** Sounds that take the place of the genre's own, by [DjKits.role]. */
    val sounds: Map<String, String> = emptyMap(),
    /** All that is played new, moved against the song, in milliseconds. */
    val late: Float = 0f,
    /** The [DjStyles.Style] it was set to last. */
    val style: String = "",
    /** How far the tune ducks under the kick; less than 0 = as the genre has it. */
    val pump: Float = -1f,
    /** A drum fill at the end of so many bars, 0 = none. */
    val fill: Int = 8,
    /** So many beats of silence before the drop. */
    val gap: Int = 1,
) {
    companion object {
        const val EVEN = 0.75f; const val LANES = 12
        val START = List(DjTrack.N) { if (it == DjTrack.RECORD || it == DjTrack.LOW) 0f else EVEN }
        /** What a slider does to the sound: up to eight decibels more, down to nothing. */
        fun gain(v: Float) = if (v <= EVEN) (v / EVEN).let { it * it } else 10f.pow((v - EVEN) / (1 - EVEN) * 8 / 20)
        fun key(genre: String, part: Int) = "$genre/$part"
        /** A remix put together by hand, beginning with one part of the song. */
        fun own(s: DjStudio, bar: Int, id: String) = s.copy(base = "own", genre = (if (s.base == "own") s.genre else emptyMap()) + (bar to id))
    }
    fun volume(t: Int) = vol.getOrElse(t) { START[t] }
    private fun struck() = edits.filter { !DjTrack.song(it.t) && it.t < DjTrack.N }
    /** Something was made of it. All of the song's own tracks as they are is still the song. */
    val touched get() = this != DjStudio(base = base) && this != DjStudio(base = base, vol = List(DjTrack.N) { EVEN })
    /** Whether the strokes are others than in [o], not only how loud they are. */
    fun plays(o: DjStudio?) = o != null && genre == o.genre && racks == o.racks && sounds == o.sounds && fill == o.fill && gap == o.gap && struck() == o.struck()
}

/** Drum kits: which sound plays the kick, the snare, the clap and the hats. */
object DjKits {
    /** What a sound does in a beat: "k", "s", "c", "h", "o" (an open hat), or "" when it is something else. */
    fun role(s: String): String { val r = s.trimEnd { it.isDigit() }; return if (r.length < s.length && r in ROLES) r else "" }
    val ROLES = listOf("k", "s", "c", "h", "o"); val names = mapOf("k" to "Kick", "s" to "Snare", "c" to "Clap", "h" to "Closed hat", "o" to "Open hat")
    fun of(track: Int) = when (track) { DjTrack.KICK -> "k"; DjTrack.SNARE -> "s"; DjTrack.HATS -> "h"; else -> "" }
    class Kit(val name: String, vararg s: String) { val sounds = s.associateBy { role(it) } }
    val kits = listOf(Kit("Punchy", "k16", "s24", "c11", "h9", "o6"), Kit("Hard", "k11", "s13", "c12", "h12", "o8"), Kit("Trap", "k20", "s13", "c7", "h10", "o9"), Kit("Boom bap", "k25", "s12", "c10", "h13", "o7"), Kit("Dusty", "k24", "s19", "c8", "h5", "o4"),
        Kit("Deep 808", "k23", "s16", "c9", "h10", "o10"), Kit("Tight club", "k18", "s26", "c8", "h11", "o6"), Kit("Eighties", "k15", "s22", "c12", "h14", "o2"), Kit("Knock", "k21", "s18", "c10", "h12", "o7"), Kit("Classic", "k2", "s2", "c3", "h1", "o3"))
    /** The rows of a beat with other sounds. */
    fun swap(l: List<DjRow>, m: Map<String, String>) = if (m.isEmpty()) l else l.map { r -> val s = if (r.kind == DjRow.HIT) m[role(r.s)] else null; if (s == null) r else r.copy(s = s) }
    /** The whole remix gets these sounds, the beats that were changed by hand too. */
    fun take(s: DjStudio, m: Map<String, String>) = s.copy(sounds = s.sounds + m, racks = s.racks.mapValues { swap(it.value, m) })
}

/** Ways to make a whole mix, set with one tap: a genre with its drums, what is on the singer, how it breathes and when it stops. Every one of them can be changed afterwards. */
object DjStyles {
    class Style(val name: String, val what: String, val genre: String, /** A chain of [DjPlugs.chains] with these changes, or none. */ val voice: List<DjFx>, val sounds: Map<String, String> = emptyMap(), val tune: Float = DjStudio.EVEN, val pump: Float = -1f, val fill: Int = 8, val gap: Int = 1)
    private fun f(id: String, vararg p: Float) = DjFx(id, p.toList())
    private fun voice(echo: Float, room: Float, more: List<DjFx> = emptyList()) = listOf(f("clean", 0.7f, 0.25f, 0.4f), f("eq", 0.35f, 0.42f, 0.56f, 0.6f), f("comp", 0.5f, 0.25f, 1f), f("echo", 0.75f, 0.35f, echo), f("space", 0.55f, room, 0.4f)) + more
    val all = listOf(
        Style("Afro desi", "Afro house under a Hindi or Punjabi voice: congas, log drum, long echoes", "afrohouse", voice(0.2f, 0.2f), pump = 0.5f, fill = 16),
        Style("Desi disco", "Disco drums and octave bass, most of the song's own music stays", "disco", voice(0.1f, 0.14f), tune = 0.82f, pump = 0.2f, gap = 0),
        Style("Indie dance", "Driving bass and tight drums, less of the song's music", "indie", voice(0.16f, 0.16f), tune = 0.62f, pump = 0.55f),
        Style("Sunset", "Melodic house: soft drums, the tune up front, a big room on the voice", "melodic", voice(0.26f, 0.32f), tune = 0.85f, pump = 0.55f, fill = 16, gap = 2),
        Style("Arabic drop", "Darbuka and claps, a hard stop before every drop", "arabic", voice(0.14f, 0.16f), pump = 0.15f, gap = 2),
        Style("Moombahton", "Slow and heavy, reggaeton snares", "moombah", voice(0.12f, 0.12f), pump = 0.2f),
        Style("Bollywood club", "Big kick, dhol and claps, a fill every eight bars", "club", voice(0.12f, 0.14f), pump = 0.5f),
        Style("Sufi techno", "Dark and hard, a wide echo on the voice", "techno", voice(0.3f, 0.34f), tune = 0.6f, pump = 0.7f, fill = 16, gap = 2),
        Style("Desi bass", "Trap drums and 808s, the voice in front", "trap", voice(0.12f, 0.1f, listOf(f("wide", 0.3f, 0.3f))), tune = 0.62f, pump = 0.2f, fill = 4),
    )
    /** Everything the style decides; tracks that were added, and what was changed in single parts and beats, stays. */
    fun take(s: DjStudio, x: Style) = s.copy(base = x.genre, style = x.name, genre = emptyMap(), fx = if (x.voice.isEmpty()) s.fx - DjTrack.VOICE else s.fx + (DjTrack.VOICE to x.voice.sortedBy { a -> DjPlugs.all.indexOfFirst { it.id == a.id } }), sounds = x.sounds, vol = List(DjTrack.N) { if (it == DjTrack.TUNE) x.tune else DjStudio.START[it] }, pump = x.pump, fill = x.fill, gap = x.gap)
}

/** The mixer as the sound thread sees it. It never changes; a new one takes its place. */
class DjMixer(s: DjStudio, bars: Int, val lanes: List<Lane> = emptyList(), /** Recordings that run with the song: which one, how loud, in which bars. */ val takes: List<Take> = emptyList(), /** Plugins on what is struck this moment, by track. */ val live: Map<Int, Live> = emptyMap()) {
    /** [made]: the beat, for every tempo the song goes at. [late] in seconds of the song. */
    class Lane(val g: Float, val on: BooleanArray, val made: List<DjPadSound>, val late: Double = 0.0) {
        /** The bar in which the block began that each bar belongs to. */
        val from = IntArray(on.size).also { f -> for (b in on.indices) f[b] = if (b > 0 && on[b] && on[b - 1]) f[b - 1] else b }
    }
    class Take(val id: Long, val g: Float, val on: BooleanArray, /** By beat. */ val cut: FloatArray? = null)
    class Live(val l: List<DjFx>, w: DjPlace) { val chain = DjPlugs.make(l, w, true); /** Rings on for so many frames. */ val long = if (l.any { it.on && (it.id == "echo" || it.id == "space" || it.id == "repeat") }) 5 * DjEngine.RATE else 4800; var left = 0 }
    val late = s.late / 1000.0; val pump = s.pump; val gap = s.gap.coerceIn(0, 4)
    val g = FloatArray(DjTrack.N).also { val any = s.solo.isNotEmpty() || s.lanes.any { l -> l.solo }
        for (t in it.indices) it[t] = if (t in s.mute || any && t !in s.solo) 0f else DjStudio.gain(s.volume(t)) * DjStudio.gain(if (DjTrack.song(t)) s.song else s.remix) }
    /** The record where the song is left as it is. */
    val plain = DjStudio.gain(s.song)
    private val off = Array(DjTrack.N) { t -> s.off[t]?.takeIf { it.isNotEmpty() }?.let { l -> BooleanArray(bars) { it in l } } }
    /** Volumes of single beats of the song's own tracks; null = all as they are. */
    private val cuts = Array(DjTrack.N) { t -> if (DjTrack.song(t)) cuts(s.edits, t, 0, bars) else null }
    fun cut(t: Int, beat: Int) = cuts[t]?.let { it[beat.coerceIn(0, it.size - 1)] } ?: 1f
    /** Bars in which one of the song's own tracks was changed. */
    val edited = BooleanArray(bars).also { b -> for (e in s.edits) if (e.t < DjTrack.N && DjTrack.song(e.t) && !e.plain) for (q in Math.floorDiv(e.a, 4)..Math.floorDiv(e.z - 1, 4)) if (q in 0 until bars) b[q] = true }
    fun on(t: Int, bar: Int) = off[t]?.getOrElse(bar) { false } != true
    fun at(t: Int, bar: Int) = if (on(t, bar)) g[t] else 0f

    companion object {
        fun cuts(l: List<DjEdit>, t: Int, take: Long, bars: Int): FloatArray? { val e = DjEdits.on(l, t, take).filter { it.mute || it.v != DjStudio.EVEN }; if (e.isEmpty()) return null; val g = FloatArray(bars * 4) { 1f }; for (x in e) for (q in max(0, x.a) until minOf(x.z, g.size)) g[q] = if (x.mute) 0f else DjStudio.gain(x.v); return g }
        /** The volume of each added beat: silent when it is muted or something else is alone. */
        fun lane(s: DjStudio, l: DjLane) = if (l.mute || (s.solo.isNotEmpty() || s.lanes.any { it.solo }) && !l.solo) 0f else DjStudio.gain(l.v) * DjStudio.gain(s.remix)
    }
}

/** Plays a [DjPadSound] along with the song, exactly where the song is, and changes over to another one without a click. */
internal class DjLanePlayer {
    private var s: DjPadSound? = null; private var g = 0f
    val busy get() = g > 0f
    private var from = 0.0
    /** [bar]: the beat the block began with, where the sound begins too. */
    fun play(l: FloatArray, r: FloatArray, n: Int, next: DjPadSound?, to: Float, b0: Double, b1: Double, bar: Double) {
        val was = s
        if (next !== was || to > 0f && bar != from) { if (was != null && g > 0f) mix(l, r, n, was, g, 0f, b0, b1, from); s = next; g = 0f }
        if (to > 0f) from = bar
        if (next != null && (g > 0f || to > 0f)) mix(l, r, n, next, g, to, b0, b1, from); g = if (next == null) 0f else to
    }
    private fun mix(l: FloatArray, r: FloatArray, n: Int, s: DjPadSound, a: Float, z: Float, b0: Double, b1: Double, bar: Double) {
        val m = s.frames; if (m < 4 || s.rate <= 0) return; val per = s.per
        if (!s.round) {
            // Heard once from where its block begins.
            var p = ((b0 - bar) * per - s.b0) / s.rate * DjEngine.RATE; val step = (b1 - b0) * per / s.rate * DjEngine.RATE / n; if (step <= 0 || step > 4) return; val x = s.x; val f = s.gain / 32767
            for (k in 0 until n) { if (p >= 0 && p < m - 1) { val q = p.toInt(); val t = (p - q).toFloat(); val v = (a + (z - a) * k / n) * f; l[k] += (x[q * 2] + (x[q * 2 + 2] - x[q * 2]) * t) * v; r[k] += (x[q * 2 + 1] + (x[q * 2 + 3] - x[q * 2 + 1]) * t) * v }; p += step }
            return
        }
        fun at(b: Double) = ((b - bar) * per - s.b0).let { it - floor(it / s.beats) * s.beats } / s.beats * m
        var p = at(b0); val step = (b1 - b0) * per / s.beats * m / n; if (step <= 0 || step > 4) return; val x = s.x; val f = s.gain / 32767
        for (k in 0 until n) { val q = p.toInt().coerceIn(0, m - 1); val e = if (q + 1 < m) q + 1 else 0; val t = (p - q).toFloat(); val v = (a + (z - a) * k / n) * f
            l[k] += (x[q * 2] + (x[e * 2] - x[q * 2]) * t) * v; r[k] += (x[q * 2 + 1] + (x[e * 2 + 1] - x[q * 2 + 1]) * t) * v
            p += step; if (p >= m) p -= m }
    }
}
