package com.hassasin.music

import android.content.Context
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Takes a song apart into the voice and the music, on the phone (Spleeter's 2-stem network, MIT). For the Peak buttons. */
object DjStems {
    private class Part(val name: String, val size: Long, val sha: String)
    private const val BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-spleeter-2stems-fp16/resolve/main/"
    private val parts = listOf(
        Part("vocals.fp16.onnx", 19_681_017L, "24cef84aedcd1fe87c0b743ef3370ad34dc1fabf6c9014d6128a75a538c7b668"),
        Part("accompaniment.fp16.onnx", 19_681_024L, "d14cea55793cc531a5875f5f4da08207d1c5ab9292e8e0099a104eecb014fcc0"),
    )
    /** The network hears this many frames at a time; the ones at either end miss their neighbours and are thrown away. */
    private const val WHOLE = 512 * 1024
    private const val EDGE = 32 * 1024
    const val STEP = WHOLE - 2 * EDGE

    @JvmStatic private external fun open(voice: String, music: String): Long
    @JvmStatic private external fun close(h: Long)
    @JvmStatic private external fun run(h: Long, pcm: FloatArray, voice: FloatArray, threads: Int)

    val able get() = DjEars.able
    private fun file(c: Context, p: Part) = File(c.filesDir, "stems/${p.name}")
    var ready by mutableStateOf(false); private set
    var coming by mutableStateOf<Float?>(null); private set
    var problem by mutableStateOf(""); private set
    fun look(c: Context) { ready = able && parts.all { file(c, it).length() == it.size } }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun fetch(c: Context) {
        if (!able || ready || coming != null) return
        coming = 0f; problem = ""
        scope.launch {
            var done = 0L; val all = parts.sumOf { it.size }.toFloat()
            try {
                for (p in parts) {
                    val f = file(c, p); if (f.length() == p.size) { done += p.size; continue }
                    f.parentFile?.mkdirs(); val part = File(f.path + ".part"); val sum = MessageDigest.getInstance("SHA-256")
                    try {
                        OkHttpClient().newCall(Request.Builder().url(BASE + p.name).header("User-Agent", "music-player").build()).execute().use { r ->
                            if (!r.isSuccessful) throw IOException("the server answered ${r.code}")
                            val b = ByteArray(256 * 1024)
                            r.body!!.byteStream().use { i -> part.outputStream().use { o -> while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); sum.update(b, 0, n); done += n; coming = done / all } } }
                        }
                        if (sum.digest().joinToString("") { "%02x".format(it) } != p.sha) throw IOException("the file came broken")
                        if (!part.renameTo(f)) throw IOException("no room for it")
                    } finally { part.delete() }
                }
                look(c)
            } catch (e: Exception) { problem = "Couldn't get it: ${e.message}. Tap to try again" } finally { coming = null }
        }
    }

    // One at a time, behind everything that plays or draws.
    private val room = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(6); r.run() }, "stems") }.asCoroutineDispatcher()
    private var h = 0L
    fun rest() { scope.launch(room) { if (h != 0L) { close(h); h = 0 } } }

    /** The voice in the [STEP] frames from [at] on, as 16-bit stereo. [read] gives the sound: place, where to, frames. */
    suspend fun voice(c: Context, at: Long, read: (Long, FloatArray, Int) -> Unit): ShortArray? = withContext(room) { DjEars.turn.withLock {
        if (!ready) return@withLock null
        if (h == 0L) h = open(file(c, parts[0]).path, file(c, parts[1]).path); if (h == 0L) return@withLock null
        val t0 = System.nanoTime(); val x = FloatArray(WHOLE * 2); val y = FloatArray(WHOLE * 2); val b = FloatArray(4096 * 2); var i = 0
        while (i < WHOLE) { val n = min(4096, WHOLE - i); read(at - EDGE + i, b, n); b.copyInto(x, i * 2, 0, n * 2); i += n }
        val t1 = System.nanoTime(); run(h, x, y, 3)
        Dj.dbg("voice and music apart: %.1f s of sound in %d ms (read %d ms)".format(STEP / 48000.0, (System.nanoTime() - t1) / 1_000_000, (t1 - t0) / 1_000_000))
        ShortArray(STEP * 2) { (y[EDGE * 2 + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }
    } }
}

/** Where the song on a deck is sung, listened to a little ahead. Only the times are kept; the song itself is never changed. */
class DjStem {
    // How loud the voice is, every 1024 frames.
    private val loud = ConcurrentHashMap<Int, FloatArray>()
    @Volatile private var full = 0.02f
    fun has(k: Int) = loud.containsKey(k)
    fun put(k: Int, v: ShortArray) {
        loud[k] = FloatArray(DjStems.STEP / 1024) { var s = 0.0; for (j in it * 2048 until it * 2048 + 2048) { val x = v[j] / 32767.0; s += x * x }; kotlin.math.sqrt(s / 2048).toFloat() }
        val all = loud.values.flatMap { it.asList() }.sorted(); full = maxOf(0.03f, all[all.size * 9 / 10])
    }
    /** Whether somebody sings between two places; null = not listened to yet. */
    fun sings(a: Long, b: Long): Boolean? {
        var n = 0; var on = 0; var p = Math.floorDiv(a, 1024L)
        while (p * 1024 < b) { val l = loud[Math.floorDiv(p, (DjStems.STEP / 1024).toLong()).toInt()] ?: return null; if (l[Math.floorMod(p, (DjStems.STEP / 1024).toLong()).toInt()] > full * 0.2f) on++; n++; p++ }
        return on * 4 >= n
    }
}

/** A short piece of sound in memory. */
class DjMem(private val x: ShortArray) : DjPcm {
    override val ready get() = x.size / 2L
    override val total get() = x.size / 2L
    override fun read(pos: Long, dst: FloatArray, n: Int) { for (i in 0 until n) { val p = pos + i; if (p in 0 until total) { val q = (p * 2).toInt(); dst[i * 2] = x[q] / 32767f; dst[i * 2 + 1] = x[q + 1] / 32767f } else { dst[i * 2] = 0f; dst[i * 2 + 1] = 0f } } }
}

/** A few bars of a song, cut out to be laid over another one. */
class DjClip(
    val info: DjInfo, val pcm: DjPcm,
    /** The beat of the clip that is the first of a bar. */
    val line: Int,
    /** It goes round after this many beats. */
    val beats: Int,
    /** How loud it is where it is strong. */
    val loud: Float = 0.1f,
    /** It begins this many beats after [line]; a singer often starts a little before the bar. */
    val from: Double = 0.0,
    /** Beats after its beginning where the singer is quiet, so it can stop there without cutting a word; the last one is the end of the line. */
    val ends: List<Double> = emptyList(),
    /** Its drums fall this many beats later than those of the song it is made for. */
    var late: Double = 0.0,
) {
    /** Which stop to use when [room] beats are free, counted in beats from the beginning; null = nothing fits. A whole line is best, and as often as it fits. */
    fun fits(room: Double): Double? {
        val end = ends.lastOrNull() ?: return null; val n = ((room - end) / beats).let { if (it < 0) -1 else it.toInt() }
        val more = ends.lastOrNull { (n + 1) * beats + it <= room && it >= 2.5 }
        return if (more != null) (n + 1) * beats + more else if (n >= 0) n * beats + end else null
    }
}

/** The strongest line and the strongest loop of a song that suits the one playing. */
class DjPeak(val host: Long, val track: Track, val voice: DjClip, val music: DjClip, val words: String, /** Moved this many semitones to sing in the same key. */ val shift: Int, /** Made for this many beats a second. */ val rate: Double = 0.0, /** Why this line. */ val why: String = "")

/** A piece of a song: its sound from [at] (frames) on, and the voice in it. */
class DjPiece(val at: Long, val mix: FloatArray, val voice: FloatArray, /** Only when it was taken apart into four. */ val drums: FloatArray? = null, val bass: FloatArray? = null)

object DjPeaks {
    /** The loop: two bars. */
    const val LOOP = 8
    /** Clips are being cut: other listening waits. */
    @Volatile var cutting = false
    /** A voice this far (dB) under the music that was on top of it does not come out clean: better another line, or another song. */
    private const val MUDDY = -4.0
    internal var tell: (String) -> Unit = { Dj.dbg(it) }
    /** How many semitones [b] has to move to go with [a]; the fewest that do. And how well the keys go together then. */
    fun shift(a: Int, b: Int): Pair<Int, Float> = (-1..1).map { s -> val k = if (b >= 12) 12 + Math.floorMod(b - 12 + s, 12) else Math.floorMod(b + s, 12); s to DjInfo.keyDistance(a, k) }.minBy { it.second + abs(it.first) * 0.08f }

    private fun bars(i: DjInfo): List<Int> { val z = i.beatAt(i.end.toDouble()).toInt() - 20; val a = max(i.bar + 8, i.nearestBar(i.introEnd.toDouble())); return (a..z step 4).toList() }
    /** The best few that are not next to each other. */
    private fun best(l: List<Int>, n: Int, score: (Int) -> Float): List<Pair<Int, Float>> { val out = ArrayList<Pair<Int, Float>>(); for (x in l.map { it to score(it) }.sortedByDescending { it.second }) { if (out.none { abs(it.first - x.first) < 8 }) out += x; if (out.size == n) break }; return out }

    /** Bars where the singer is at the strongest: at full power, from the start of a line, best the line that comes again and again. With the words. */
    fun lines(i: DjInfo, words: List<DjLine>, like: (Int) -> Float = { 0f }): List<Triple<Int, Float, String>> {
        val often = words.groupingBy { it.keys.joinToString(" ") }.eachCount(); val on = HashMap<Int, DjLine>()
        for (l in words) { val b = i.beatAt(l.sec); val q = i.bar + Math.round((b + 0.4 - i.bar) / 4).toInt() * 4; if (b - q in -1.6..2.5) on.putIfAbsent(q, l) }
        fun score(q: Int): Float {
            val l = on[q]
            return i.sung(q, 8) * 0.8f + min(1.1f, i.power(q, 4)) * 1.1f + (if (i.isPhrase(q)) 0.2f else 0f) + (if (!i.sings(q - 2)) 0.2f else 0f) +
                (if (l != null) 0.2f + min(3, (often[l.keys.joinToString(" ")] ?: 1) - 1) * 0.12f else 0f) + i.chorus(q, 2) * 0.6f + like(q)
        }
        val sung = bars(i).filter { i.sung(it, 8) >= 0.4f }
        // Also lines with little under them, after a break: they come out cleanest.
        val bare = best(sung.filter { i.sung(it, 8) >= 0.6f && i.drums(it, 2) < 0.6f }, 2) { score(it) - i.drums(it, 2) }.map { it.first to score(it.first) }
        return (bare + best(sung, 4, ::score)).distinctBy { it.first }.take(5).map { (q, s) -> Triple(q, s, on[q]?.let { l -> (l.said ?: l.words).joinToString(" ") } ?: "") }
    }
    /** Bars where the music is at the strongest and nobody sings: drums and tune at full power. */
    fun loops(i: DjInfo, like: (Int) -> Float = { 0f }) = best(bars(i), 3) { q -> i.chorus(q, 2) * 0.2f + like(q) * 0.4f + min(1.15f, i.power(q, 2)) + min(1.1f, i.drums(q, 2)) * 0.6f - i.sung(q, LOOP) * 1.2f + (if (i.isPhrase(q)) 0.15f else 0f) }

    /** How the drums of the song that plays sit in its bars, over the four bars around a beat. */
    fun drums(i: DjInfo, beat: Int, read: (Long, FloatArray, Int) -> Unit): FloatArray {
        val q = max(i.bar, i.bar + Math.floorDiv(beat - i.bar, 4) * 4 - 8); val a = i.secAt(q.toDouble()); val n = ((i.secAt(q + 16.0) - a) * DjEngine.RATE).toInt(); val x = FloatArray(n * 2); val b = FloatArray(8192); var k = 0; val at = (a * DjEngine.RATE).toLong()
        while (k < n) { val m = min(4096, n - k); read(at + k, b, m); b.copyInto(x, k * 2, 0, m * 2); k += m }
        return DjHits.fold(DjHits.of(x)) { t -> i.beatAt(a + t) - q }
    }
    /** How many beats of a song that plays [mine] beats a second go on one of a song with [other]. */
    fun per(mine: Double, other: Double): Double { val m = mine * DjInfo.tempoRatio(mine, other) / other; return if (m < 0.71) 0.5 else if (m > 1.41) 2.0 else 1.0 }
    /** The loop whose drums fit best, and everything made for the song that plays. */
    fun fit(i: DjInfo, line: DjRaw, loops: List<DjRaw>, host: FloatArray, rate: Double, shift: Int): Pair<DjClip, DjClip> {
        fun late(r: DjRaw): Pair<Double, Float> { val d = r.drums(i, host, per(i.rateAt(i.secAt(r.q.toDouble())), rate)); return if (d.second > 0.2f) d else 0.0 to d.second }
        fun make(r: DjRaw, l: Double) = r.clip(i, shift, DjInfo.tempoRatio(i.rateAt(i.secAt(r.q.toDouble())), rate), l)
        val v = late(line); val l = loops.map { it to late(it) }; val (m, d) = l.maxBy { it.first.score + it.second.second * 0.8f }
        tell("drums: line ${"%+.0f".format(v.first / i.rateAt(0.0) * 1000)} ms, ${"%.2f".format(v.second)} alike; loops " + l.joinToString { (r, x) -> "${"%.1f".format(i.secAt(r.q.toDouble()))} s ${"%+.0f".format(x.first / i.rateAt(0.0) * 1000)} ms, ${"%.2f".format(x.second)}" + (if (r === m) " taken" else "") })
        // Listened to once more as it will play: another tempo moves the strokes by a few milliseconds.
        val loop = make(m, d.first); if (d.second > 0.2f) { val x = FloatArray((loop.pcm.total * 2).toInt()); loop.pcm.read(0, x, x.size / 2); val p = per(loop.info.rateAt(0.0), rate); val e = DjHits.late(host, DjHits.fold(DjHits.of(x)) { t -> (loop.info.beatAt(t) - loop.line) / p }); if (e.second > 0.2f) loop.late = e.first * p }
        return make(line, v.first) to loop
    }

    /** [DjStems.STEP] frames from [at] on, with the voice in them. */
    suspend fun piece(c: Context, at: Long, read: (Long, FloatArray, Int) -> Unit): DjPiece? {
        val v = DjStems.voice(c, at, read) ?: return null; val n = DjStems.STEP; val x = FloatArray(n * 2); val b = FloatArray(8192); var k = 0
        while (k < n) { val m = min(4096, n - k); read(at + k, b, m); b.copyInto(x, k * 2, 0, m * 2); k += m }
        return DjPiece(at, x, FloatArray(n * 2) { v[it] / 32767f })
    }

    /** What was cut out of a song, as it was recorded; [clip] makes it fit another one. */
    class DjRaw(val q: Int, val at: Double, internal val sound: ShortArray, val beats: Int, val from: Double, val ends: List<Double>, /** The strokes of the drums in the song there. */ private val hits: FloatArray, val words: String = "", val score: Float = 0f) {
        /** How its drums sit in the bar, for a song in which [per] of its beats are one. */
        private fun fold(i: DjInfo, per: Double) = DjHits.fold(hits) { t -> (i.beatAt(at + t) - q) / per }
        /** Against the drums of the song that plays ([host], folded): how many beats late it is, and how alike. */
        fun drums(i: DjInfo, host: FloatArray, per: Double) = DjHits.late(host, fold(i, per)).let { it.first * per to it.second }
        /** [tempo] times as fast, [shift] semitones higher. */
        fun clip(i: DjInfo, shift: Int, tempo: Double, late: Double = 0.0) = make(i, q, at, FloatArray(sound.size) { sound[it] / 32767f }, shift, tempo, beats, from, ends, late)
    }
    private fun short(x: FloatArray) = ShortArray(x.size) { (x[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }

    /** One line of the song, only its voice, from its first word to its last. Of the strongest lines the one that can be taken out cleanest. */
    suspend fun vocal(i: DjInfo, words: List<DjLine>, like: (Int) -> Float = { 0f }, piece: suspend (Long) -> DjPiece?): DjRaw? {
        var top: DjCut? = null; var said = ""
        for ((n, line) in lines(i, words, like).withIndex()) {
            if (n >= 2 && top != null && top.clean > 3) break // clean enough
            val (q, s, w) = line
            val p = piece((max(0.0, i.secAt(q - 2.5)) * DjEngine.RATE).toLong()) ?: return null
            val x = cut(i, q, p) ?: continue; x.score += s; tell("peak line at ${"%.1f".format(i.secAt(q.toDouble()))} s “$w”: ${"%.1f".format(x.clean)} dB clean, ${"%.1f".format(x.from)} to ${"%.1f".format(x.from + x.ends.last())} beats, score ${"%.2f".format(x.score)}")
            if (x.clean > MUDDY && (top == null || x.score > top.score)) { top = x; said = w }
            if (x.clean > 3 && x.whole) break
        }
        val x = top ?: return null
        return DjRaw(x.q, x.at, short(x.x), if (x.ends.last() <= 7.8) 8 else 16, x.from, x.ends, x.hits, said)
    }
    /** Two bars of its music, from up to three places, so the one whose drums go best with the other song can be taken. The sound of the record itself where nobody sings; only a song that is sung all through gets its voice taken out. */
    suspend fun loop(i: DjInfo, like: (Int) -> Float = { 0f }, piece: suspend (Long) -> DjPiece?): List<DjRaw>? {
        val out = ArrayList<DjRaw>()
        for ((q, s) in loops(i, like)) {
            val a = max(0.0, i.secAt(q - 0.6)); val p = piece((a * DjEngine.RATE).toLong()) ?: return null
            val o = ((i.secAt(q.toDouble()) - a) * DjEngine.RATE).toInt() * 2; val z = min(p.mix.size, ((i.secAt(q + LOOP.toDouble()) - a) * DjEngine.RATE).toInt() * 2)
            var vv = 1e-9; var xx = 1e-9; for (k in o until z) { vv += p.voice[k] * p.voice[k]; xx += p.mix[k] * p.mix[k] }; val v = 10 * kotlin.math.log10(vv / xx)
            val score = s - max(0.0, v + 22).toFloat() * 0.05f; tell("peak loop at ${"%.1f".format(i.secAt(q.toDouble()))} s: voice ${"%.0f".format(v)} dB, score ${"%.2f".format(score)}")
            val x = if (v < -11) p.mix else FloatArray(p.mix.size) { p.mix[it] - p.voice[it] }
            out += DjRaw(q, p.at / DjEngine.RATE.toDouble(), short(x), LOOP, -0.05, emptyList(), DjHits.of(p.mix), "", score) // joined just before the drum, not on it
        }
        return out.takeIf { it.isNotEmpty() }
    }

    internal fun levels(x: FloatArray) = FloatArray(x.size / 2048) { var s = 0.0; for (j in it * 2048 until it * 2048 + 2048) s += x[j] * x[j]; kotlin.math.sqrt(s / 2048).toFloat() }
    internal fun strong(x: FloatArray): Float { val l = levels(x).also { it.sort() }; return if (l.isEmpty()) 0.1f else max(0.01f, l[l.size * 9 / 10]) }
    /** What the splitter left of drums and bass goes: nothing below the voice, and nothing between the words. */
    internal fun clean(x: FloatArray) {
        // Two steps of low cut at 110 Hz.
        val a = (1 / (1 + 2 * Math.PI * 110 / DjEngine.RATE)).toFloat()
        repeat(2) { for (c in 0..1) { var last = 0f; var y = 0f; var i = c; while (i < x.size) { val v = x[i]; y = a * (y + v - last); last = v; x[i] = y; i += 2 } } }
        val l = levels(x); if (l.isEmpty()) return; val full = strong(x)
        // A word is let in a little before it starts and goes out slowly after it.
        val open = BooleanArray(l.size) { k -> (max(0, k - 7)..min(l.size - 1, k + 3)).any { l[it] > full * 0.14f } }
        var g = if (open[0]) 1f else 0.03f
        for (i in 0 until x.size / 2) { val to = if (open[min(l.size - 1, i / 1024)]) 1f else 0.03f; g += (to - g) * (if (to > g) 0.002f else 0.0004f); x[i * 2] *= g; x[i * 2 + 1] *= g }
    }

    internal class DjCut(val q: Int, val at: Double, val x: FloatArray, val from: Double, val ends: List<Double>, val clean: Double, /** It starts and ends in a pause. */ val whole: Boolean, val hits: FloatArray, var score: Float)
    /** The line that starts around beat [q]: from the pause before its first word to a pause after its last one, silent outside. */
    internal fun cut(i: DjInfo, q: Int, p: DjPiece): DjCut? {
        val x = p.voice.copyOf(); clean(x); val l = levels(x); val full = strong(x); val a = p.at.toDouble() / DjEngine.RATE; val w = 1024.0 / DjEngine.RATE
        val on = BooleanArray(l.size) { l[it] > full * 0.16f }
        // A breath of a tenth of a second is not a pause.
        var k = 0; while (k < on.size) { if (!on[k]) { var z = k; while (z < on.size && !on[z]) z++; if (k > 0 && z < on.size && z - k <= 5) for (j in k until z) on[j] = true; k = z } else k++ }
        fun beat(k: Int) = i.beatAt(a + k * w) - q
        val begin = (1 until on.size).filter { on[it] && !on[it - 1] && beat(it) in -1.6..1.05 }.minByOrNull { abs(beat(it) + 0.1) }; val soft = begin != null
        val s = begin ?: (0 until on.size).filter { beat(it) in -0.6..0.2 }.minByOrNull { l[it] } ?: return null
        class Stop(val k: Int, val gap: Double)
        val stops = (s + 1 until on.size).filter { !on[it] && on[it - 1] }.map { k -> var z = k; while (z < on.size && !on[z]) z++; Stop(k, (z - k) * w * (if (z == on.size) 2 else 1)) }.filter { it.gap >= 0.1 }
        fun len(k: Int) = beat(k) - beat(s)
        val good = stops.filter { len(it.k) in 3.4..7.8 }.maxByOrNull { min(0.6, it.gap) * 2 + len(it.k) * 0.12 } ?: stops.firstOrNull { len(it.k) in 7.8..15.6 }
        val e = good?.k ?: (s until on.size).filter { len(it) in 5.5..7.8 }.minByOrNull { l[it] } ?: return null
        // Its own strength against what was on top of it there: the more voice there was the cleaner it came out.
        var vv = 1e-9; var mm = 1e-9; for (k in s until e) if (on[k]) for (j in k * 2048 until k * 2048 + 2048) { val v = p.voice[j]; val m = p.mix[j] - v; vv += v * v; mm += m * m }; val clean = 10 * kotlin.math.log10(vv / mm)
        val sung = (s until e).count { on[it] } / (e - s).toFloat(); if (sung < 0.4f) return null
        val f0 = max(0, (s - (if (soft) 2 else 0)) * 1024); val f1 = min(x.size / 2, (e + (if (good != null) 3 else 0)) * 1024); val up = if (soft) 720 else 2400; val down = if (good != null) 1440 else 4800
        for (n in 0 until x.size / 2) { val g = if (n < f0 || n >= f1) 0f else min(1f, min((n - f0).toFloat() / up, (f1 - n).toFloat() / down)); x[n * 2] *= g; x[n * 2 + 1] *= g }
        val from = i.beatAt(a + f0 / DjEngine.RATE.toDouble()) - q; val ends = (stops.filter { it.k < e && it.gap >= 0.12 }.map { it.k } + e).map { i.beatAt(a + min(f1, (it + 3) * 1024) / DjEngine.RATE.toDouble()) - q - from }
        return DjCut(q, a, x, from, ends, clean, soft && good != null, DjHits.of(p.mix), clean.toFloat().coerceIn(-8f, 8f) * 0.1f + (if (soft) 0.35f else 0f) + (if (good != null) 0.35f else 0f) + sung * 0.4f)
    }

    /** The clip from its sound [x], which begins [at] seconds into the song; beat [q] is the first of a bar. */
    internal fun make(i: DjInfo, q: Int, at: Double, x: FloatArray, shift: Int, /** This much faster than it was recorded. */ tempo: Double, beats: Int, from: Double = 0.0, ends: List<Double> = emptyList(), late: Double = 0.0): DjClip {
        // Longer first, then played faster: that is higher, and as fast as wanted.
        val p = 2.0.pow(shift / 12.0); val z = DjStretch.run(x, p / tempo); val n = z.size / 2; val y = if (shift == 0) z else { val r = DjRate((DjEngine.RATE * p).roundToInt(), DjEngine.RATE, 2); val o = FloatArray((n / p).toInt() * 2 + 128); var w = 0; var k = 0
            while (k < n) { val m = min(4096, n - k); val g = r.push(z.copyOfRange(k * 2, (k + m) * 2), m); val t = min(g * 2, o.size - w); r.out.copyInto(o, w, 0, t); w += t; k += m }; o.copyOf(w) }
        val first = kotlin.math.ceil(i.beatAt(at)).toInt(); val grid = (first..q + beats + 4).map { ((i.secAt(it.toDouble()) - at) / tempo).toFloat() }.toFloatArray(); val line = q - first; val dur = grid.last()
        val info = DjInfo(dur, (i.bpm * tempo).toFloat(), i.confidence, i.steady, grid, Math.floorMod(line, 4), 0, i.key, i.lufs, 0f, dur, 0f, dur, 0f, i.energy, ByteArray(0))
        return DjClip(info, DjMem(ShortArray(y.size) { (y[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }), line, beats, strong(y), from, ends, late)
    }
}
