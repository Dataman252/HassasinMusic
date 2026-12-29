package com.hassasin.music

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** When each word of a line is really sung, in seconds of the song. */
class DjHeard(val starts: List<Double>, val ends: List<Double>)

/**
 * Hears where the words of a song are sung. Lyrics from the internet say when a line begins, often a second off, sometimes for
 * another recording altogether; word play needs the word itself. A small speech model on the phone checks that the words really
 * are there and finds each one. Nothing leaves the phone.
 */
object DjEars {
    private const val URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin"
    private const val SIZE = 59_707_625L
    private const val SHA = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
    /** Below this the sound says nothing for the words: 0.3 to 1.3 where they are sung, up to 0.1 where they are not. */
    private const val SURE = 0.22f
    /** Words in English letters surprise the model more, so any sound makes them likelier: up to 0.9 where they are not sung. */
    private const val SURE_LATIN = 1f

    @JvmStatic private external fun open(model: String): Long
    @JvmStatic private external fun close(h: Long)
    @JvmStatic private external fun listen(h: Long, pcm: FloatArray, n: Int, threads: Int): Boolean
    @JvmStatic private external fun find(h: Long, n: Int, lang: String, text: ByteArray, threads: Int): FloatArray?

    /** Can this phone do it? */
    val able: Boolean by lazy {
        Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && runCatching { File("/proc/cpuinfo").readText().let { "asimddp" in it && "asimdhp" in it } }.getOrDefault(false) && runCatching { System.loadLibrary("ears") }.isSuccess
    }
    private fun file(c: Context) = File(c.filesDir, "ears/base-q5_1.bin")
    var ready by mutableStateOf(false); private set
    /** 0..1 while the model is on its way. */
    var coming by mutableStateOf<Float?>(null); private set
    var problem by mutableStateOf(""); private set
    fun look(c: Context) { ready = able && file(c).length() == SIZE }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun fetch(c: Context) {
        if (!able || ready || coming != null) return
        coming = 0f; problem = ""
        scope.launch {
            val f = file(c); val part = File(f.path + ".part")
            try {
                f.parentFile?.mkdirs(); val sum = MessageDigest.getInstance("SHA-256")
                OkHttpClient().newCall(Request.Builder().url(URL).header("User-Agent", "music-player").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("the server answered ${r.code}")
                    var done = 0L; val b = ByteArray(256 * 1024)
                    r.body!!.byteStream().use { i -> part.outputStream().use { o -> while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); sum.update(b, 0, n); done += n; coming = done / SIZE.toFloat() } } }
                }
                if (sum.digest().joinToString("") { "%02x".format(it) } != SHA) throw IOException("the file came broken")
                if (!part.renameTo(f)) throw IOException("no room for it")
                look(c)
            } catch (e: Exception) { part.delete(); problem = "Couldn't get it: ${e.message}. Tap to try again" } finally { coming = null }
        }
    }

    // One at a time, a little behind everything that plays or draws.
    /** Listening and taking songs apart both keep the processor busy: one at a time, so the sound never has to wait. */
    internal val turn = kotlinx.coroutines.sync.Mutex()
    private val room = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(4); r.run() }, "ears") }.asCoroutineDispatcher()
    private var h = 0L
    /** Gives the memory back. */
    fun rest() { scope.launch(room) { if (h != 0L) { close(h); h = 0 } } }

    private val memory = HashMap<Long, HashMap<String, List<Float>>>()

    /** When the words of [l] are sung in [t], or null = they aren't there. [pcm]: its sound, if a deck has it. */
    suspend fun words(c: Context, t: Track, l: DjLine, pcm: DjPcm?): DjHeard? = withContext(room) { while (DjPeaks.cutting) kotlinx.coroutines.delay(100); turn.withLock {
        val said = l.said ?: return@withContext null
        val name = "ears/${t.id}-${t.sizeBytes}-2.json"; val known = memory.getOrPut(t.id) { Store.load(name, HashMap()) }; val key = "%.2f %s".format(l.sec, said.joinToString(" "))
        val got = known[key] ?: run {
            if (!ready) return@withContext null
            if (h == 0L) h = open(file(c).path); if (h == 0L) return@withContext null
            val from = max(0.0, l.sec - 4); val sec = min(13.0, l.sec - from + max(5.0, min(l.next, l.sec + 6) - l.sec + 3))
            val x = sound(c, t, from, sec, pcm) ?: return@withContext null; val t0 = System.nanoTime()
            val text = said.joinToString("") { " $it" }; val lang = lang(text); if (!listen(h, x, x.size, 3)) return@withContext null
            val r = find(h, x.size, lang, text.toByteArray(), 3) ?: return@withContext null
            val n = r.size / 3; var gain = 0f; for (i in 0 until n) gain += r[i * 3 + 1]; gain /= n
            // Each piece covers some letters; a word begins with the piece that holds its first one.
            val starts = ArrayList<Float>(); var at = 0; var piece = 0; var seen = 0
            for (w in said) { while (piece < n - 1 && seen + r[piece * 3 + 2] <= at) { seen += r[piece * 3 + 2].toInt(); piece++ }; starts += r[piece * 3] + from.toFloat(); at += w.toByteArray().size + 1 }
            val end = r.last() + from.toFloat(); val sure = gain >= (if (lang == "en") SURE_LATIN else SURE) * (if (l.ends != null) 0.6f else 1f)
            Dj.dbg("heard “${text.trim()}” in ${t.title} near ${"%.1f".format(l.sec)}: ${"%.2f".format(gain)} ${if (sure) "yes, " + starts.joinToString(" ") { "%.1f".format(it) } else "no"} (${(System.nanoTime() - t0) / 1_000_000} ms)")
            val v = if (sure) starts + end else emptyList(); known[key] = v; Store.file(name).parentFile?.mkdirs(); Store.save(name, known); v
        }
        if (got.size != said.size + 1) return@withContext null
        // Lyrics timed word by word know it even better.
        if (l.ends != null && l.starts != null) return@withContext DjHeard(l.starts, l.ends)
        DjHeard(got.dropLast(1).map { it.toDouble() }, said.indices.map { k -> min(got[k + 1].toDouble(), got[k] + 0.3 + said[k].length * 0.09) })
    } }

    private fun lang(s: String) = when { s.any { it in '\u0900'..'\u097F' } -> "hi"; s.any { it in '\u0A00'..'\u0A7F' } -> "pa"; s.any { it in '\u0600'..'\u06FF' } -> "ur"; else -> "en" }

    /** [sec] seconds of the song from [from] on, one channel, 16 kHz. */
    private fun sound(c: Context, t: Track, from: Double, sec: Double, pcm: DjPcm?): FloatArray? {
        val n = (sec * DjEngine.RATE).toInt(); val at = (from * DjEngine.RATE).toLong(); val st = FloatArray(n * 2); var have = 0
        if (pcm != null && pcm.ready >= min(at + n, pcm.total)) { val b = FloatArray(8192); while (have < n) { val k = min(4096, n - have); pcm.read(at + have, b, k); b.copyInto(st, have * 2, 0, k * 2); have += k } }
        else runCatching { DjDecoder.decode(c, t, from) { x, k -> val m = min(k, n - have); x.copyInto(st, have * 2, 0, m * 2); have += m; have < n } }.onFailure { if (it !is DjDecoder.Stopped && have < n / 2) return null }
        if (have < n / 2) return null
        val mono = FloatArray(have) { (st[it * 2] + st[it * 2 + 1]) / 2 }; val r = DjRate(DjEngine.RATE, 16000, 1); val out = FloatArray(have / 3 + 64); var o = 0; var i = 0
        while (i < have) { val k = min(4096, have - i); val m = r.push(mono.copyOfRange(i, i + k), k); val g = min(m, out.size - o); r.out.copyInto(out, o, 0, g); o += g; i += k }
        var peak = 0f; for (k in 0 until o) peak = max(peak, kotlin.math.abs(out[k])); if (peak > 0.0001f) for (k in 0 until o) out[k] *= 0.9f / peak
        return out.copyOf(o)
    }
}
