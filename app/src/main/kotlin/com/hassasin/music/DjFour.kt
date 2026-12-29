package com.hassasin.music

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A song in four: the singer, the drums, the bass and everything else (Hybrid Transformer Demucs by Meta, MIT). Much cleaner than [DjStems], but it takes a
 * while, so a song is done once and kept. This class does one window; no Android in here.
 */
class DjSplitter(model: String, threads: Int) : AutoCloseable {
    companion object {
        /** One window: 7.8 seconds, at the app's rate and at the network's. */
        const val FRAMES = 374_400; private const val L = 343_980
        /** The windows lie this far over each other. */
        const val OVER = 93_600; const val STEP = FRAMES - OVER
        /** So much is read before and after a window, for the change of rate. */
        const val PRE = 480
        const val VOICE = 0; const val DRUMS = 1; const val BASS = 2; const val REST = 3
        private const val N = 4096; private const val HOP = 1024; private const val T = 336; private const val F = 2048; private const val PAD = 1536
        /** Where the network puts what is wanted here: drums, bass, other, vocals. */
        private val FROM = intArrayOf(3, 0, 1)
    }
    private val env = OrtEnvironment.getEnvironment()
    private val net: OrtSession = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false); env.createSession(model, o) }
    private fun room(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val mix = room(2 * L); private val mag = room(4 * F * T); private val freq = room(16 * F * T); private val time = room(8 * L)
    private val fft = DjFft(N); private val w = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    override fun close() { net.close() }

    /** [x]: a window of stereo with [PRE] frames more on both sides. Back come voice, drums and bass, two channels each, [FRAMES] frames. */
    fun run(x: FloatArray): FloatArray {
        val a = DjRate(DjEngine.RATE, 44_100, 2); val y = FloatArray((L + 882 + 64) * 2); var k = 0
        fun take(n: Int) { val m = min(n * 2, y.size - k); if (m > 0) { a.out.copyInto(y, k, 0, m); k += m } }
        take(a.push(x, x.size / 2)); take(a.push(FloatArray(256), 128))
        val e = 441 // what PRE is at the network's rate
        for (c in 0..1) for (i in 0 until L) mix.put(c * L + i, y[(e + i) * 2 + c])
        val re = FloatArray(N); val im = FloatArray(N)
        // The first and last bit are mirrored, as the network has learnt it.
        fun at(i: Int) = if (i < 0) -i else if (i >= L) 2 * L - 2 - i else i
        for (t in 0 until T) {
            for (n in 0 until N) { val i = (e + at(t * HOP - PAD + n)) * 2; re[n] = y[i] * w[n]; im[n] = y[i + 1] * w[n] }
            fft.run(re, im)
            // Left and right went through together; here they are parted again.
            for (f in 0 until F) { val o = (N - f) and (N - 1); val s = 0.5f / 64
                mag.put(f * T + t, (re[f] + re[o]) * s); mag.put((F + f) * T + t, (im[f] - im[o]) * s); mag.put((2 * F + f) * T + t, (im[f] + im[o]) * s); mag.put((3 * F + f) * T + t, (re[o] - re[f]) * s) }
        }
        fun tensor(b: FloatBuffer, vararg s: Long): OnnxTensor { b.rewind(); return OnnxTensor.createTensor(env, b, s) }
        tensor(mix, 1, 2, L.toLong()).use { m -> tensor(mag, 1, 4, F.toLong(), T.toLong()).use { g -> tensor(freq, 1, 4, 4, F.toLong(), T.toLong()).use { f -> tensor(time, 1, 4, 2, L.toLong()).use { t ->
            net.run(mapOf("mix" to m, "mag" to g), emptySet<String>(), mapOf("freq" to f, "time" to t)).close() } } } }
        val out = FloatArray((L + 128) * 6)
        for ((s, q) in FROM.withIndex()) {
            for (t in 0 until T) {
                val b = q * 4 * F * T + t
                re.fill(0f); im.fill(0f)
                for (f in 0 until F) { val lr = freq.get(b + f * T); val li = freq.get(b + (F + f) * T); val rr = freq.get(b + (2 * F + f) * T); val ri = freq.get(b + (3 * F + f) * T); val o = (N - f) and (N - 1)
                    // Left + i right; run backwards by turning the sign around.
                    if (f == 0) { re[0] = lr; im[0] = -rr } else { re[f] = lr - ri; im[f] = -(li + rr); re[o] = lr + ri; im[o] = -(rr - li) } }
                fft.run(re, im)
                val g = 64f / N / 1.5f; for (n in 0 until N) { val i = t * HOP - PAD + n; if (i in 0 until L) { out[i * 6 + s * 2] += re[n] * w[n] * g; out[i * 6 + s * 2 + 1] -= im[n] * w[n] * g } }
            }
            for (c in 0..1) for (i in 0 until L) out[i * 6 + s * 2 + c] += time.get((q * 2 + c) * L + i)
        }
        val b = DjRate(44_100, DjEngine.RATE, 6); val z = FloatArray(FRAMES * 6); val n = b.push(out, L + 128); b.out.copyInto(z, 0, 0, min(n * 6, z.size)); return z
    }

    /** Takes [n] frames from [from] on apart, window by window, each faded into the next. [out] gets voice, drums, bass: from where, how many frames, the sound; false stops it. */
    fun all(from: Long, n: Long, read: (Long, FloatArray, Int) -> Unit, out: (Long, Int, FloatArray) -> Boolean) {
        val x = FloatArray((FRAMES + 2 * PRE) * 2); val b = FloatArray(8192); var tail: FloatArray? = null; var a = 0L
        while (a < n) {
            var i = 0; while (i < x.size / 2) { val m = min(4096, x.size / 2 - i); read(from + a - PRE + i, b, m); b.copyInto(x, i * 2, 0, m * 2); i += m }
            val y = run(x); val was = tail
            if (was != null) for (k in 0 until OVER) { val u = (k + 0.5f) / OVER; for (c in 0..5) { val q = k * 6 + c; y[q] = y[q] * u + was[q] * (1 - u) } }
            val last = a + FRAMES >= n; val m = (if (last) n - a else STEP.toLong()).toInt()
            if (!out(from + a, m, y) || last) return
            tail = y.copyOfRange(STEP * 6, FRAMES * 6); a += STEP
        }
    }
}

/** A song that was taken apart, on the phone's storage: voice, drums, bass and the rest, which together are exactly the song. */
class DjParts(private val f: File) {
    private val file = RandomAccessFile(f, "r"); private val map: MappedByteBuffer = file.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()).also { it.order(ByteOrder.LITTLE_ENDIAN) }
    val frames = map.getInt(4)
    /** How loud the singer is, every 1024 frames. */
    val loud: FloatArray = FloatArray((frames + 1023) / 1024) { map.getFloat(HEAD + frames * CH * 2 + it * 4) }
    /** Part [part] from frame [at] on, 16 bits, stereo. */
    fun read(part: Int, at: Long, n: Int): ShortArray { val y = ShortArray(n * 2); for (i in 0 until n) { val p = at + i; if (p in 0 until frames) { val q = HEAD + p.toInt() * CH * 2 + part * 4; y[i * 2] = map.getShort(q); y[i * 2 + 1] = map.getShort(q + 2) } }; return y }
    /** How loud each part is where it is loud. */
    val tops: List<Float> by lazy { (0..3).map { p -> val every = max(1, frames / 1024 / 300); val n = min(300, frames / 1024); val x = FloatArray(n * 2048); for (k in 0 until n) read(p, k.toLong() * every * 1024, 1024).let { s -> for (j in s.indices) x[k * 2048 + j] = s[j] / 32767f }; DjPlugs.level(x) } }
    /** The whole song. */
    fun mix(at: Long, x: FloatArray, n: Int) { for (i in 0 until n) { val p = at + i; var l = 0; var r = 0; if (p in 0 until frames) for (k in 0..3) { val q = HEAD + p.toInt() * CH * 2 + k * 4; l += map.getShort(q); r += map.getShort(q + 2) }; x[i * 2] = l / 32767f; x[i * 2 + 1] = r / 32767f } }
    fun used() { f.setLastModified(System.currentTimeMillis()) }

    /** How far the voice is let through every 1024 frames, so that nothing of the band is heard between the words. [how]: 1 = clean, 2 = also shortens the echo behind the words. */
    fun tidy(how: Int): FloatArray? {
        if (how <= 0 || loud.isEmpty()) return null
        val top = loud.sortedArray().let { it[it.size * 9 / 10] }.coerceAtLeast(0.01f); val edge = top * (if (how == 1) 0.10f else 0.17f); val low = if (how == 1) 0.05f else 0f
        val g = FloatArray(loud.size); var v = 0f
        for (k in loud.indices) {
            var on = false; for (j in max(0, k - (if (how == 1) 5 else 1))..min(loud.size - 1, k + 2)) if (loud[j] > edge) { on = true; break }
            val to = if (on) (if (how == 2) (loud[k] / (edge * 1.6f)).coerceIn(0.25f, 1f) else 1f) else low
            v = if (to > v) to else max(to, v - (if (how == 1) 0.12f else 0.3f)); g[k] = v }
        return g
    }

    /** Writes such a file piece by piece. */
    class Pen(private val f: File, private val frames: Int) : AutoCloseable {
        private val tmp = File(f.path + ".part").also { it.parentFile?.mkdirs(); it.delete() }; private val out = RandomAccessFile(tmp, "rw").channel; private val loud = FloatArray((frames + 1023) / 1024); private val n = IntArray(loud.size); private var whole = false
        /** [y]: voice, drums, bass; [x]: the song itself there. */
        fun put(at: Long, m: Int, y: FloatArray, x: FloatArray) {
            val b = ByteBuffer.allocate(m * CH * 2).order(ByteOrder.LITTLE_ENDIAN); fun s(v: Float) = (v * 32767).coerceIn(-32767f, 32767f).toInt()
            for (i in 0 until m) { val v0 = s(y[i * 6]); val v1 = s(y[i * 6 + 1]); val d0 = s(y[i * 6 + 2]); val d1 = s(y[i * 6 + 3]); val b0 = s(y[i * 6 + 4]); val b1 = s(y[i * 6 + 5])
                b.putShort(v0.toShort()); b.putShort(v1.toShort()); b.putShort(d0.toShort()); b.putShort(d1.toShort()); b.putShort(b0.toShort()); b.putShort(b1.toShort())
                b.putShort((s(x[i * 2]) - v0 - d0 - b0).coerceIn(-32767, 32767).toShort()); b.putShort((s(x[i * 2 + 1]) - v1 - d1 - b1).coerceIn(-32767, 32767).toShort())
                val k = ((at + i) / 1024).toInt(); if (k < loud.size) { loud[k] += y[i * 6] * y[i * 6] + y[i * 6 + 1] * y[i * 6 + 1]; n[k]++ } }
            b.flip(); var p = HEAD + at * CH * 2; while (b.hasRemaining()) p += out.write(b, p)
        }
        fun done() { val b = ByteBuffer.allocate(loud.size * 4).order(ByteOrder.LITTLE_ENDIAN); for (k in loud.indices) b.putFloat(sqrt(loud[k] / max(1, n[k]) / 2)); b.flip(); out.write(b, HEAD + frames.toLong() * CH * 2)
            val h = ByteBuffer.allocate(HEAD).order(ByteOrder.LITTLE_ENDIAN); h.putInt(MAGIC); h.putInt(frames); h.rewind(); out.write(h, 0); whole = true }
        override fun close() { out.close(); if (whole) { f.delete(); tmp.renameTo(f) } else tmp.delete() }
    }
    companion object {
        const val CH = 8; const val HEAD = 16; const val MAGIC = 0x34504a44
        fun bytes(frames: Long) = HEAD + frames * CH * 2 + frames / 256 + 8
        fun open(f: File): DjParts? = runCatching { if (f.length() < 1000) null else DjParts(f).takeIf { it.map.getInt(0) == MAGIC && f.length() >= HEAD + it.frames.toLong() * CH * 2 } }.getOrNull()
    }
}

/** Keeps songs taken apart, and does it. */
object DjFour {
    private const val URL = "https://huggingface.co/Ghilda/htdemucs-onnx/resolve/850cd89461d0817276337061c29e6abceb86d75f/htdemucs.onnx"
    private const val SIZE = 174_266_088L; private const val SHA = "e528a932a7d091e15938369135569884b62c2193fb11044c3d4a0d4c7b9221af"
    const val MB = 174
    /** Songs that were taken apart are kept until they fill this much. */
    private const val MOST = 2_500_000_000L

    private fun model(c: Context) = File(c.filesDir, "stems/htdemucs.onnx")
    /** The phone has the memory for it. */
    var able by mutableStateOf(false); private set
    var ready by mutableStateOf(false); private set
    var coming by mutableStateOf<Float?>(null); private set
    var problem by mutableStateOf(""); private set
    /** The song that is being taken apart, and how far. */
    var busy by mutableStateOf(0L); private set
    /** Songs in the studio are taken apart by themselves. */
    val wanted get() = ready
    var part by mutableStateOf(0f); private set
    fun look(c: Context) { val m = ActivityManager.MemoryInfo(); (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m); able = DjStems.able && m.totalMem > 7_000_000_000L; ready = able && model(c).length() == SIZE }
    private fun roomy(c: Context): Boolean { val m = ActivityManager.MemoryInfo(); (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m); return !m.lowMemory && m.availMem > 3_300_000_000L }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun fetch(c: Context) {
        if (!able || ready || coming != null) return
        coming = 0f; problem = ""
        scope.launch {
            val f = model(c); f.parentFile?.mkdirs(); val tmp = File(f.path + ".part"); val sum = MessageDigest.getInstance("SHA-256"); var done = 0L
            try {
                if (f.parentFile!!.usableSpace < SIZE + 300_000_000L) throw IOException("not enough free space")
                OkHttpClient().newCall(Request.Builder().url(URL).header("User-Agent", "music-player").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("the server answered ${r.code}")
                    val b = ByteArray(256 * 1024); r.body!!.byteStream().use { i -> tmp.outputStream().use { o -> while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); sum.update(b, 0, n); done += n; coming = done / SIZE.toFloat() } } }
                }
                if (sum.digest().joinToString("") { "%02x".format(it) } != SHA) throw IOException("the file came broken")
                if (!tmp.renameTo(f)) throw IOException("no room for it"); look(c)
            } catch (e: Exception) { problem = "Couldn't get it: ${e.message}. Tap to try again" } finally { tmp.delete(); coming = null }
        }
    }

    // One at a time, behind everything that plays or draws.
    private val room = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(8); r.run() }, "four") }.asCoroutineDispatcher()
    private var net: DjSplitter? = null; private var quiet: kotlinx.coroutines.Job? = null
    fun forgive() { problem = "" }
    fun rest() { scope.launch(room) { net?.close(); net = null } }
    private fun net(c: Context): DjSplitter? { net?.let { return it }; if (!roomy(c)) { Dj.dbg("four parts: not enough free memory now"); problem = "The phone is short of memory now. Close other apps, then try again."; return null }; quiet?.cancel(); val t0 = System.nanoTime(); return DjSplitter(model(c).path, 4).also { net = it; Dj.dbg("four parts: opened in ${(System.nanoTime() - t0) / 1_000_000} ms") } }

    private fun file(c: Context, t: Track) = File(c.cacheDir, "parts/${t.id}-${t.durationMs}.djp")
    private var last: Pair<Long, DjParts>? = null
    fun has(c: Context, t: Track) = last?.first == t.id || file(c, t).length() > 1000
    /** What is kept of a song; null = not taken apart yet. */
    @Synchronized fun of(c: Context, t: Track): DjParts? { last?.takeIf { it.first == t.id }?.let { return it.second }; return DjParts.open(file(c, t))?.also { last = t.id to it; it.used() } }

    /** Takes a whole song apart and keeps it. [go] = whether it is still wanted. */
    suspend fun song(c: Context, t: Track, frames: Long, read: (Long, FloatArray, Int) -> Unit, go: () -> Boolean): Boolean = withContext(room) {
        if (!ready) return@withContext false; if (of(c, t) != null) return@withContext true
        val f = file(c, t); val need = DjParts.bytes(frames); tidyUp(c, need); if (frames < 48_000 || frames > 48_000L * 60 * 12 || c.cacheDir.usableSpace < need + 500_000_000L) { problem = "Not enough free space to keep the parts of this song"; return@withContext false }
        busy = t.id; part = 0f; problem = ""; val t0 = System.nanoTime(); var whole = false
        try {
            DjParts.Pen(f, frames.toInt()).use { pen -> val x = FloatArray(DjSplitter.FRAMES * 2); val b = FloatArray(8192); var a = 0L; var tail: FloatArray? = null
                while (a < frames) {
                    if (!go()) return@withContext false
                    // Between two windows others may listen: the words, the pads.
                    val y = DjEars.turn.withLock { val s = net(c) ?: return@withContext false; val z = FloatArray((DjSplitter.FRAMES + 2 * DjSplitter.PRE) * 2); var i = 0; while (i < z.size / 2) { val m = min(4096, z.size / 2 - i); read(a - DjSplitter.PRE + i, b, m); b.copyInto(z, i * 2, 0, m * 2); i += m }
                        z.copyInto(x, 0, DjSplitter.PRE * 2, (DjSplitter.PRE + DjSplitter.FRAMES) * 2); s.run(z) }
                    val was = tail; if (was != null) for (k in 0 until DjSplitter.OVER) { val u = (k + 0.5f) / DjSplitter.OVER; for (q in k * 6 until k * 6 + 6) y[q] = y[q] * u + was[q] * (1 - u) }
                    val end = a + DjSplitter.FRAMES >= frames; pen.put(a, (if (end) frames - a else DjSplitter.STEP.toLong()).toInt(), y, x)
                    if (end) break; tail = y.copyOfRange(DjSplitter.STEP * 6, DjSplitter.FRAMES * 6); a += DjSplitter.STEP; part = a / frames.toFloat(); yield()
                }
                if (!go()) return@withContext false; pen.done(); whole = true }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Dj.dbg("four parts: ${e.javaClass.simpleName} ${e.message}"); problem = "This song could not be taken apart: ${e.message}" } finally { busy = 0L; net?.close(); net = null }
        if (whole) Dj.dbg("four parts of ${t.title}: ${frames / 48000} s in ${(System.nanoTime() - t0) / 1_000_000} ms"); whole
    }
    /** The oldest go when there is too much. */
    private fun tidyUp(c: Context, need: Long) { val l = File(c.cacheDir, "parts").listFiles().orEmpty().sortedBy { it.lastModified() }.toMutableList(); while (l.isNotEmpty() && l.sumOf { it.length() } + need > MOST) { val f = l.removeAt(0); if (last?.first?.let { f.name.startsWith("$it-") } == true) last = null; f.delete() } }

    /** [n] frames of a song from [at] on: from what is kept, or taken apart now. */
    suspend fun piece(c: Context, t: Track, at: Long, n: Int, read: (Long, FloatArray, Int) -> Unit): DjPiece? {
        fun f(s: ShortArray) = FloatArray(s.size) { s[it] / 32767f }
        of(c, t)?.let { p -> val x = FloatArray(n * 2); p.mix(at, x, n); return DjPiece(at, x, f(p.read(DjSplitter.VOICE, at, n)), f(p.read(DjSplitter.DRUMS, at, n)), f(p.read(DjSplitter.BASS, at, n))) }
        if (!ready) return null
        return withContext(room) { DjEars.turn.withLock { val s = net(c) ?: return@withLock null; val x = FloatArray(n * 2); val b = FloatArray(8192); var i = 0; while (i < n) { val m = min(4096, n - i); read(at + i, b, m); b.copyInto(x, i * 2, 0, m * 2); i += m }
            val v = FloatArray(n * 2); val d = FloatArray(n * 2); val a = FloatArray(n * 2)
            s.all(at, n.toLong(), read) { from, m, y -> val o = (from - at).toInt(); for (k in 0 until m) { val q = (o + k) * 2; v[q] = y[k * 6]; v[q + 1] = y[k * 6 + 1]; d[q] = y[k * 6 + 2]; d[q + 1] = y[k * 6 + 3]; a[q] = y[k * 6 + 4]; a[q + 1] = y[k * 6 + 5] }; true }
            // It holds a lot of memory: kept only as long as the next piece is likely.
            quiet?.cancel(); quiet = scope.launch { kotlinx.coroutines.delay(12000); withContext(room) { net?.close(); net = null } }
            DjPiece(at, x, v, d, a) } }
    }
}
