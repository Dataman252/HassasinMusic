package com.hassasin.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Changes the sample rate of interleaved sound as it comes in (the app's own windowed sinc). */
internal class DjRate(inRate: Int, outRate: Int, private val ch: Int) {
    private val same = inRate == outRate
    private val step = inRate.toDouble() / outRate
    private val taps = 48
    private val table = if (same) DoubleArray(0) else AppResampler.table("sharp", inRate, outRate)
    private var hist = FloatArray(1 shl 16); private var have = taps / 2 - 1 // half a filter of silence first
    private var pos = (taps / 2 - 1).toDouble()
    var out = FloatArray(1 shl 15); private set

    /** Returns how many frames are in [out]. */
    fun push(x: FloatArray, n: Int): Int {
        if (same) { if (out.size < n * ch) out = FloatArray(n * ch); x.copyInto(out, 0, 0, n * ch); return n }
        if ((have + n) * ch > hist.size) hist = hist.copyOf(max(hist.size * 2, (have + n) * ch))
        x.copyInto(hist, have * ch, 0, n * ch); have += n
        val most = ((have - pos) / step).toInt() + 2
        if (out.size < most * ch) out = FloatArray(most * ch)
        var o = 0
        while (true) {
            val i = pos.toInt()
            if (i + taps / 2 >= have) break
            val ph = ((pos - i) * AppResampler.PHASES + 0.5).toInt() * taps
            val s = (i - taps / 2 + 1) * ch
            for (c in 0 until ch) { var a = 0.0; var k = 0; var q = s + c; while (k < taps) { a += hist[q] * table[ph + k]; k++; q += ch }; out[o * ch + c] = a.toFloat() }
            o++; pos += step
        }
        val drop = pos.toInt() - taps / 2 + 1
        if (drop > 0) { System.arraycopy(hist, drop * ch, hist, 0, (have - drop) * ch); have -= drop; pos -= drop }
        return o
    }
}

/** Turns any song the app can play into plain 48 kHz stereo, as fast as the phone can. */
object DjDecoder {
    class Stopped : Exception()

    /** [out] gets the sound piece by piece (interleaved stereo, frame count); it returns false to stop. */
    fun decode(context: Context, t: Track, out: (FloatArray, Int) -> Boolean) = decode(context, t, 0.0, out)
    /** The same from [from] seconds on. */
    fun decode(context: Context, t: Track, from: Double, out: (FloatArray, Int) -> Boolean) {
        var given = 0L; val skip = Skip()
        val count = { x: FloatArray, n: Int -> val s = min(skip.left, n.toLong()).toInt(); if (s > 0) { skip.left -= s; x.copyInto(x, 0, s * 2, n * 2) }; given += n - s; if (s == n) true else out(x, n - s) }
        if (t.mime !in Playback.softwareOnly && t.mime != "audio/dsd" && t.ext !in setOf("DFF", "DSF", "APE", "WMA")) {
            try { codec(context, t, from, skip, count); return }
            catch (e: Stopped) { throw e }
            catch (e: Exception) { if (given > 0) throw e; Dj.dbg("the phone's decoder can't read ${t.formatLabel}: using the app's (${e.javaClass.simpleName}: ${e.message})") }
        }
        skip.left = 0; software(context, t, from, skip, count)
    }

    /** Frames (48 kHz) still to be thrown away: files can only be entered at certain places. Shared, because the app's decoder has its own thread. */
    private class Skip { @Volatile var left = 0L }

    private class Feed(rate: Int, private val out: (FloatArray, Int) -> Boolean) {
        private val r = DjRate(rate, DjEngine.RATE, 2)
        private var st = FloatArray(0)
        fun push(x: FloatArray, frames: Int, ch: Int) {
            if (st.size < frames * 2) st = FloatArray(frames * 2)
            when {
                ch == 1 -> for (i in 0 until frames) { st[i * 2] = x[i]; st[i * 2 + 1] = x[i] }
                ch == 2 -> x.copyInto(st, 0, 0, frames * 2)
                // Surround: front pair plus the centre.
                else -> for (i in 0 until frames) { val c = x[i * ch + 2] * 0.7f; st[i * 2] = (x[i * ch] + c) * 0.7f; st[i * 2 + 1] = (x[i * ch + 1] + c) * 0.7f }
            }
            val n = r.push(st, frames)
            if (n > 0 && !out(r.out, n)) throw Stopped()
        }
    }

    /** Samples of any PCM kind as floats; returns the frame count. */
    private fun floats(b: ByteBuffer, enc: Int, ch: Int, into: FloatArray?): Pair<FloatArray, Int> {
        val width = when (enc) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4; else -> throw IOException("sound format $enc") }
        b.order(ByteOrder.LITTLE_ENDIAN)
        val n = b.remaining() / width
        val x = if (into != null && into.size >= n) into else FloatArray(n)
        when (enc) {
            C.ENCODING_PCM_16BIT -> { val s = b.asShortBuffer(); for (i in 0 until n) x[i] = s.get(i) / 32768f }
            C.ENCODING_PCM_FLOAT -> b.asFloatBuffer().get(x, 0, n)
            C.ENCODING_PCM_32BIT -> { val s = b.asIntBuffer(); for (i in 0 until n) x[i] = s.get(i) / 2147483648f }
            else -> { val p = b.position(); for (i in 0 until n) { val q = p + i * 3; x[i] = ((b.get(q).toInt() and 255) or ((b.get(q + 1).toInt() and 255) shl 8) or (b.get(q + 2).toInt() shl 16)) / 8388608f } }
        }
        return x to n / ch
    }

    private fun kind(enc: Int) = when (enc) { AudioFormat.ENCODING_PCM_FLOAT -> C.ENCODING_PCM_FLOAT; AudioFormat.ENCODING_PCM_16BIT -> C.ENCODING_PCM_16BIT; 21 -> C.ENCODING_PCM_24BIT; 22 -> C.ENCODING_PCM_32BIT; else -> 0 }

    /** Sound that was labelled as the wrong kind shows up as impossible values. */
    private fun sane(x: FloatArray, n: Int) { for (i in 0 until n) if (!(x[i] < 16f && x[i] > -16f)) throw IOException("the sound came out broken") }

    private fun codec(context: Context, t: Track, from: Double, skip: Skip, out: (FloatArray, Int) -> Boolean) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, t.uri, null)
            val i = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            ex.selectTrack(i)
            if (from > 0) { ex.seekTo((from * 1e6).toLong(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC); skip.left = max(0L, ((from - ex.sampleTime / 1e6) * DjEngine.RATE).toLong()) }
            val fmt = ex.getTrackFormat(i); val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            if (mime in Playback.softwareOnly) throw IOException("needs the app's decoder")
            val rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); val ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            // Android's reader has already decoded FLAC and WAV: the pieces are plain sound, in the kind it names.
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                val kind = kind(if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT)
                // (Many phones hand a 24-bit FLAC over in 16 bits here: 96 dB, far below what a mix lets through.)
                val feed = Feed(rate, out); var x: FloatArray? = null
                val b = ByteBuffer.allocateDirect(max(1 shl 18, if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0))
                while (true) {
                    b.clear(); val n = ex.readSampleData(b, 0); if (n < 0) { if (x == null) throw IOException("no sound came out"); return }
                    b.position(0); b.limit(n)
                    val (y, k) = floats(b.slice(), kind, ch, x); x = y
                    sane(y, k * ch); feed.push(y, k, ch); ex.advance()
                }
            }
            // Hi-res files keep their depth.
            if (t.bits > 16) fmt.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
            pump(fmt, out, { ex.readSampleData(it, 0) }, { ex.sampleTime }, { ex.advance() })
        } finally { ex.release() }
    }

    /** Runs the pieces of a song through Android's decoder. */
    private fun pump(fmt: MediaFormat, out: (FloatArray, Int) -> Boolean, read: (ByteBuffer) -> Int, time: () -> Long, next: () -> Unit) {
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var enc = AudioFormat.ENCODING_PCM_16BIT
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                c.configure(fmt, null, null, 0); c.start()
                var feed: Feed? = null; var x: FloatArray? = null; var fed = false; val info = MediaCodec.BufferInfo(); var idle = 0
                while (true) {
                    if (!fed) {
                        val b = c.dequeueInputBuffer(2000)
                        if (b >= 0) {
                            val n = read(c.getInputBuffer(b)!!)
                            if (n < 0) { c.queueInputBuffer(b, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(b, 0, n, time(), 0); next() }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 2000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = c.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        enc = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    } else if (o >= 0) {
                        idle = 0
                        if (info.size > 0) {
                            val b = c.getOutputBuffer(o)!!; b.position(info.offset); b.limit(info.offset + info.size)
                            val (y, n) = floats(b.slice(), kind(enc), ch, x); x = y
                            sane(y, n * ch)
                            (feed ?: Feed(rate, out).also { feed = it }).push(y, n, ch)
                        }
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { if (feed == null) throw IOException("no sound came out"); break }
                    } else if (++idle > 3000) throw IOException("the decoder stopped")
                }
            } finally { runCatching { c.stop() }; c.release() }
    }

    /** Catches what the app's player decodes instead of playing it, so DSD, ALAC, APE and the rest work on the decks too. */
    @OptIn(UnstableApi::class)
    private class Catch(context: Context, private val out: (FloatArray, Int) -> Boolean, private val first: (Long) -> Unit, private val end: (Exception?) -> Unit) : ForwardingAudioSink(DefaultAudioSink.Builder(context).setEnableFloatOutput(true).build()) {
        private var f: Format? = null; private var feed: Feed? = null; private var x: FloatArray? = null; private var us = 0L; private var over = false; private var begun = false
        override fun supportsFormat(format: Format) = format.sampleMimeType == "audio/raw"
        override fun getFormatSupport(format: Format) = if (supportsFormat(format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) { if (f?.sampleRate != inputFormat.sampleRate) feed = null; f = inputFormat }
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val g = f ?: return true
            try {
                val (y, n) = floats(buffer.slice(), g.pcmEncoding, g.channelCount, x); x = y
                if (!begun) { begun = true; first(presentationTimeUs) }
                (feed ?: Feed(g.sampleRate, out).also { feed = it }).push(y, n, g.channelCount)
                us = presentationTimeUs + n * 1_000_000L / g.sampleRate
            } catch (e: Exception) { end(e) }
            buffer.position(buffer.limit()); return true
        }
        override fun getCurrentPositionUs(sourceEnded: Boolean) = us
        override fun play() {} ; override fun pause() {} ; override fun flush() { over = false } ; override fun reset() {}
        // The last sound has been given: no need to wait until the player's clock gets there too.
        override fun playToEndOfStream() { over = true; end(null) }
        override fun isEnded() = over
        override fun hasPendingData() = !over
        override fun handleDiscontinuity() {}
    }

    @OptIn(UnstableApi::class)
    private fun software(context: Context, t: Track, from: Double, skip: Skip, out: (FloatArray, Int) -> Boolean) {
        val th = HandlerThread("dj-decode").apply { start() }; val h = Handler(th.looper)
        val done = CountDownLatch(1); var error: Exception? = null; var p: ExoPlayer? = null
        h.post {
            try {
                val factory = object : DefaultRenderersFactory(context) {
                    init { setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON); setEnableDecoderFallback(true); setMediaCodecSelector { m, s, u -> if (m in Playback.softwareOnly) emptyList() else MediaCodecUtil.getDecoderInfos(m, s, u) } }
                    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink = Catch(context, out, { us -> if (from > 0) { val d = from - (us - 1_000_000_000_000L) / 1e6; if (d in 0.0..2.0) skip.left = (d * DjEngine.RATE + 0.5).toLong() else Dj.dbg("piece of ${t.formatLabel} begins ${"%.3f".format(-d)} s off") } }) { e -> if (done.count > 0) { error = e; done.countDown() } }
                }
                p = ExoPlayer.Builder(context, factory).setLooper(th.looper).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context), Playback.extractors)).build().apply {
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) done.countDown() }
                        override fun onPlayerError(e: PlaybackException) { error = e; done.countDown() }
                    })
                    setMediaItem(MediaItem.fromUri(t.uri)); if (from > 0) seekTo(max(0L, (from * 1000).toLong() - 300)); prepare(); play()
                }
            } catch (e: Exception) { error = e; done.countDown() }
        }
        done.await()
        h.post { p?.release(); th.quitSafely() }
        error?.let { throw it }
    }
}

/** A song decoded into a file in the app's cache; nothing of it stays in memory, and the file goes when the deck lets go of it. */
class DjFilePcm(dir: File, expected: Long) : DjPcm {
    private val file = File(dir, "deck-${System.nanoTime()}.pcm")
    private val raf = RandomAccessFile(file, "rw")
    private val chan = raf.channel
    @Volatile override var ready = 0L; private set
    @Volatile override var total = expected; private set
    @Volatile var closed = false; private set
    private val wb = ByteBuffer.allocateDirect(1 shl 17).order(ByteOrder.LITTLE_ENDIAN)
    private val rb = ByteBuffer.allocateDirect(1 shl 17).order(ByteOrder.LITTLE_ENDIAN)

    // Open files keep working after their name is removed, and disappear by themselves, also after a crash.
    init { file.delete() }

    fun write(x: FloatArray, n: Int): Boolean {
        var i = 0
        while (i < n * 2) {
            if (closed) return false
            val k = min(n * 2 - i, wb.capacity() / 4)
            wb.clear(); wb.asFloatBuffer().put(x, i, k); wb.limit(k * 4)
            var at = ready * 8 + i * 4L
            runCatching { while (wb.hasRemaining()) at += chan.write(wb, at) }.onFailure { if (closed) return false else throw it }
            i += k
        }
        ready += n
        if (ready > total) total = ready
        return true
    }
    fun finish() { total = ready }

    override fun read(pos: Long, dst: FloatArray, n: Int) {
        java.util.Arrays.fill(dst, 0, n * 2, 0f)
        val a = max(0L, pos); val z = min(ready, pos + n)
        if (z <= a || closed) return
        synchronized(rb) {
            var f = a
            while (f < z) {
                val k = min(z - f, (rb.capacity() / 8).toLong()).toInt()
                rb.clear(); rb.limit(k * 8); var at = f * 8
                val ok = runCatching { while (rb.hasRemaining()) { val g = chan.read(rb, at); if (g <= 0) break; at += g } }.isSuccess
                if (!ok) return
                rb.flip(); val got = rb.remaining() / 4
                rb.asFloatBuffer().get(dst, ((f - pos) * 2).toInt(), got)
                f += k
            }
        }
    }
    override fun close() { closed = true; runCatching { raf.close() } }
}

/** DJ mode: two decks, Automix, the sound output and everything around it. */
object Dj {
    /** What DJ mode did, in a small file (this phone hides app logs). No song names. */
    fun dbg(m: String) {
        Log.i("Dj", m)
        runCatching { val f = File(ctx.getExternalFilesDir(null), "dj.log"); if (f.length() > 200_000) f.delete(); f.appendText("${System.currentTimeMillis() % 100000000} $m\n") }
    }
    /** Longer than this is a recorded set, not a song: it plays on a deck but Automix leaves it out. */
    private const val LONGEST_MS = 12 * 60_000L

    val engine = DjEngine()
    private lateinit var ctx: Context
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val reader = Executors.newFixedThreadPool(2) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE); r.run() }, "dj-read") }.asCoroutineDispatcher()

    // ---- what the screen shows ----
    val tracks = mutableStateListOf<Track?>(null, null)
    /** 0..1 while a deck's song is being read, -1 when it is ready. */
    val loading = mutableStateListOf(-1f, -1f)
    val cues = Array(2) { mutableStateListOf<Double?>(null, null, null, null, null, null, null, null) }
    val playing = mutableStateListOf(false, false)
    var paused by mutableStateOf(false); private set
    var active by mutableStateOf(false); private set
    var auto by mutableStateOf(false); private set
    var source by mutableStateOf(""); private set
    var upcoming by mutableStateOf<List<Track>>(emptyList()); private set
    var plan by mutableStateOf<DjMix?>(null); private set
    var note by mutableStateOf(""); private set
    var error by mutableStateOf("")
    /** Songs whose beats and key are known, for the lists (id → info). */
    val known = mutableStateMapOf<Long, DjInfo>()
    /** Sound still in the phone's output, in seconds: the picture waits for it. */
    @Volatile var lag = 0.0; private set
    @Volatile var gaps = 0; private set

    private fun dir() = File(ctx.filesDir, "dj").apply { mkdirs() }
    private fun infoFile(t: Track) = File(dir(), "${t.id}-${t.sizeBytes}.dji")

    fun init(context: Context) {
        if (::ctx.isInitialized) return
        ctx = context.applicationContext
        engine.onMixed = { d -> main.post { if (!auto) plan = null; commands.trySend(Cmd.Mixed(d)); refresh() } }
        engine.onEnded = { d -> main.post { commands.trySend(Cmd.Ended(d)); refresh() } }
        applySettings()
        scope.launch {
            val lib = AppState.library.value.tracks
            val got = withContext(reader) { val have = dir().list()?.toSet().orEmpty(); lib.filter { "${it.id}-${it.sizeBytes}.dji" in have }.mapNotNull { t -> DjInfo.load(infoFile(t))?.let { t.id to it } } }
            grids = withContext(Dispatchers.IO) { Store.load("dj-grid.json", emptyMap<Long, DjGrid>()) }; for ((k, v) in got) known[k] = v.right(k)
            beats(); crawl(); DjEars.look(ctx); DjStems.look(ctx); DjFour.look(ctx); DjBoard.init(ctx)
        }
    }

    fun applySettings() {
        val s = AppState.settings.value
        engine.curve = s.djCurve
        engine.decks.forEach { it.keyLock = s.djKeyLock }
    }

    // ---- beats put right by hand ----
    private var grids = emptyMap<Long, DjGrid>()
    private fun DjInfo.right(id: Long) = grids[id]?.let { with(it) } ?: this
    /** What was put right about the beats of the song on now. */
    var grid by mutableStateOf(DjGrid()); private set
    private var plainInfo: Pair<Long, DjInfo>? = null
    private fun gridOf(id: Long) { grid = grids[id] ?: DjGrid() }
    fun regrid(f: (DjGrid) -> DjGrid) {
        val c = current(); val t = tracks[c] ?: return; val d = engine.decks[c]; val g = f(grid).let { it.copy(beats = Math.floorMod(it.beats, 4), ms = it.ms.coerceIn(-250f, 250f), times = it.times.coerceIn(-1, 1)) }; if (g == grid) return; grid = g
        scope.launch {
            val base = plainInfo?.takeIf { it.first == t.id }?.second ?: withContext(reader) { DjInfo.load(infoFile(t)) }?.also { plainInfo = t.id to it } ?: return@launch; if (grid != g) return@launch
            grids = if (g.none) grids - t.id else grids + (t.id to g); val m = grids; withContext(Dispatchers.IO) { Store.save("dj-grid.json", m) }
            val i = base.with(g); known[t.id] = i; dbg("beats of ${t.title} put right: $g"); engine.post { if (d.info != null && tracks[c]?.id == t.id) d.regrid(i) }
        }
    }

    private fun refresh() { for (i in 0..1) playing[i] = engine.decks[i].playing; DjService.update(ctx) }

    // ---- reading songs ----

    private val reading = HashMap<Long, CompletableDeferred<DjInfo?>>()

    /** Beats, key and mix points of a song: from the cache, or read now (a few seconds). Null = it can't be read. */
    suspend fun info(t: Track): DjInfo? {
        known[t.id]?.let { return it }
        withContext(reader) { DjInfo.load(infoFile(t)) }?.right(t.id)?.let { known[t.id] = it; return it }
        return read(t, null)
    }

    private suspend fun read(t: Track, pcm: DjFilePcm?, progress: (Float) -> Unit = {}): DjInfo? {
        if (pcm == null) reading[t.id]?.let { return it.await() }
        val job = CompletableDeferred<DjInfo?>(); reading[t.id] = job
        val r = withContext(reader) {
            runCatching {
                val t0 = System.nanoTime()
                val old = DjInfo.load(infoFile(t))?.takeIf { it.searched }
                val want = t.durationMs.coerceIn(1000, 15 * 60_000L)
                val down = DjRate(DjEngine.RATE, DjAnalyzer.RATE, 1)
                var mono = if (old == null) FloatArray(((want + 3000) * DjAnalyzer.RATE / 1000).toInt()) else FloatArray(0)
                var m = 0; var one = FloatArray(1 shl 15); var frames = 0L; val all = max(1L, t.durationMs * 48)
                DjDecoder.decode(ctx, t) { x, n ->
                    frames += n; progress((frames.toFloat() / all).coerceIn(0f, 1f))
                    if (old == null && m < mono.size) {
                        if (one.size < n) one = FloatArray(n)
                        for (i in 0 until n) one[i] = (x[i * 2] + x[i * 2 + 1]) * 0.5f
                        val k = min(down.push(one, n), mono.size - m); down.out.copyInto(mono, m, 0, k); m += k
                    }
                    pcm?.write(x, n) ?: true
                }
                pcm?.finish()
                val t1 = System.nanoTime()
                if (old == null && m < DjAnalyzer.RATE) throw IOException("only $m samples came out")
                val info = old ?: DjAnalyzer.analyze(mono, m).also { it.save(infoFile(t)) }
                mono = FloatArray(0)
                Dj.dbg("read ${t.durationMs / 1000} s ${t.formatLabel}: decode ${(t1 - t0) / 1000000} ms, analysis ${(System.nanoTime() - t1) / 1000000} ms, ${info.bpm} BPM conf ${info.confidence} steady ${info.steady} ${info.camelot} intro ${info.introEnd} outro ${info.outroStart} end ${info.end}")
                info
            }.onFailure { if (it !is DjDecoder.Stopped) dbg("can't read ${t.formatLabel}: ${it.stackTraceToString().take(900)}") }.getOrNull()?.right(t.id)
        }
        if (r != null) known[t.id] = r
        reading.remove(t.id); job.complete(r)
        return r
    }

    private val loadJobs = arrayOfNulls<Job>(2)
    private val turn = IntArray(2)

    /** Puts a song on a deck. It can play as soon as its first seconds are decoded, when its beats are already known. */
    fun load(deck: Int, t: Track, then: (Boolean) -> Unit = {}) {
        start()
        if (!auto && engine.mix != null) { engine.cancelMix(); plan = null }
        loadJobs[deck]?.cancel(); val my = ++turn[deck]
        tracks[deck] = t; loading[deck] = 0f; loopStart[deck] = null; cues[deck].indices.forEach { cues[deck][it] = null }
        engine.load(deck, null, null, 0.0, 0f)
        loadJobs[deck] = scope.launch {
            val free = ctx.cacheDir.usableSpace
            val need = t.durationMs * 48 * 8
            if (free < need + 200_000_000L) { fail(deck, my, "Not enough free space on the phone to open this song on a deck."); then(false); return@launch }
            val pcm = withContext(reader) { DjFilePcm(ctx.cacheDir, t.durationMs * 48) }
            var early = false
            fun place(i: DjInfo) {
                val trim = if (AppState.settings.value.djLevel) (-11f - i.lufs).coerceIn(-12f, 5f) else 0f
                engine.load(deck, i, pcm, cueStart(i), trim)
                engine.post { engine.decks[deck].keyLock = AppState.settings.value.djKeyLock }
            }
            val before = known[t.id] ?: withContext(reader) { DjInfo.load(infoFile(t)) }?.right(t.id)?.also { known[t.id] = it }
            val r = read(t, pcm) { f -> main.post { if (turn[deck] == my) { loading[deck] = f; if (!early && before != null && pcm.ready > 48000 * 12) { early = true; place(before); then(true) } } } }
            if (turn[deck] != my) { pcm.close(); return@launch }
            if (r == null) { pcm.close(); fail(deck, my, "“${t.title}” can't be opened on a deck (${t.formatLabel})."); if (!early) then(false); return@launch }
            loading[deck] = -1f
            if (!early) { place(r); then(true) }
            refresh()
        }
    }

    private fun fail(deck: Int, my: Int, why: String) { if (turn[deck] == my) { tracks[deck] = null; loading[deck] = -1f; error = why; engine.load(deck, null, null, 0.0, 0f) } }

    /** The first bar of the song: where Cue goes at first. */
    fun cueStart(i: DjInfo): Double = if (!i.sure) i.start.toDouble() else { var k = i.nearestBar(i.start.toDouble()); while (i.secAt(k.toDouble()) < i.start - 0.05) k += 4; i.secAt(k.toDouble()).coerceAtLeast(0.0) }

    private suspend fun loadAnd(deck: Int, t: Track): Boolean { val d = CompletableDeferred<Boolean>(); load(deck, t) { d.complete(it) }; return d.await() }

    // ---- the desk ----

    /** A song put on by hand plays at once: the first one alone, the next one in time with it, ready to be faded in. */
    fun put(deck: Int, t: Track, go: Boolean = true) {
        if (auto || !go) { load(deck, t); return }
        load(deck, t) { ok ->
            val a = engine.decks[deck]; val o = engine.decks[1 - deck]
            if (ok) engine.post { main.post {
                if (a.playing || tracks[deck]?.id != t.id) return@post
                if (o.playing && !paused && a.info?.sure == true && o.info?.sure == true) { o.sync = false; engine.sync(deck) }
                play(deck)
            } }
        }
    }

    // ---- sound pads ----
    /** A pad is hit: the sound has to be on, also when no song is. */
    fun padsOn() {
        start(); focus()
        // Paused from outside: the records stay where they are, only the pad sounds.
        if (paused) { engine.post { engine.decks.forEach { it.playing = false } }; playing[0] = false; playing[1] = false; engine.paused = false; paused = false }
        wake()
    }
    fun sample(n: Int) { padsOn(); scope.launch(Dispatchers.Default) { DjSamples.get(n); engine.sampler.play(n); wake() } }
    /** Songs that can be laid over the one on now, best first. */
    suspend fun partners(): List<Track> = withContext(Dispatchers.Default) { guests(current()) }
    /** The sung lines of a song, when their times are right. */
    suspend fun lines(t: Track): List<DjLine> { hear(t); val i = known[t.id] ?: return emptyList(); return sung[t.id].orEmpty().let { if (it.isNotEmpty() && timed(t, it, i)) it else emptyList() } }

    fun play(deck: Int) {
        val d = engine.decks[deck]
        // The only song playing must be heard: the crossfader comes over if it stands on the empty side.
        if (!auto && !engine.decks[1 - deck].playing && Math.abs(engine.cross - deck) > 0.6f) engine.post { engine.cross = deck.toFloat() }
        if (tracks[deck] == null || !d.loaded) return
        start()
        if (paused) { resume(); if (d.playing) return }
        val on = !d.playing
        if (on) { focus(); engine.post { d.playing = true } } else engine.post { d.playing = false }
        playing[deck] = on; wake(); DjService.update(ctx)
    }
    val cuePoint = doubleArrayOf(Double.NaN, Double.NaN)

    /** Cue: back to the cue point and stop there; pressed while stopped it sets the point here, on the beat. */
    fun cue(deck: Int) {
        val d = engine.decks[deck]; val i = d.info ?: return
        if (d.playing) { val at = cuePoint[deck].takeIf { !it.isNaN() } ?: cueStart(i); engine.post { d.playing = false; d.jump(at * DjEngine.RATE) }; playing[deck] = false }
        else cuePoint[deck] = snap(i, d.sec)
        wake()
    }
    private fun snap(i: DjInfo, sec: Double) = if (i.sure) i.secAt(Math.rint(i.beatAt(sec))) else sec
    fun hot(deck: Int, n: Int) {
        val d = engine.decks[deck]; val i = d.info ?: return
        val at = cues[deck][n]
        if (at == null) cues[deck][n] = snap(i, d.sec) else { seek(deck, at); if (!d.playing) play(deck) }
    }
    fun seek(deck: Int, sec: Double) { Replays.moved(tracks[deck], engine.decks[deck].sec, sec); engine.seek(deck, sec); wake(); commands.trySend(Cmd.Replan) }

    /** A hand is on a record: the output wakes up if it was resting. */
    fun touched() { if (!active) start(); if (paused && engine.decks.none { it.playing }) resume(); wake() }
    fun moved() { commands.trySend(Cmd.Replan) }

    /** Loops the next [beats] beats from here; the same length again lets go. */
    fun loop(deck: Int, beats: Double) {
        val d = engine.decks[deck]; val i = d.info ?: return
        if (d.loopOn && Math.abs(i.beatAt(d.loopOut) - i.beatAt(d.loopIn) - beats) < 0.02) { d.loopOn = false; return }
        engine.post {
            val b = i.beatAt(d.sec); val a = if (d.loopOn) i.beatAt(d.loopIn) else if (beats >= 1) Math.rint(b) else Math.floor(b / beats) * beats
            d.loopIn = i.secAt(a); d.loopOut = i.secAt(a + beats); d.loopOn = true
            if (d.sec >= d.loopOut) d.jump((d.loopIn + (d.sec - d.loopIn) % (d.loopOut - d.loopIn)) * DjEngine.RATE)
        }
    }
    // Loops set by hand: In, then Out, both on the beat.
    val loopStart = mutableStateListOf<Double?>(null, null)
    fun loopIn(deck: Int) { val d = engine.decks[deck]; val i = d.info ?: return; d.loopOn = false; loopStart[deck] = snap(i, d.sec) }
    fun loopOut(deck: Int) {
        val d = engine.decks[deck]; val i = d.info ?: return
        if (d.loopOn) { d.loopOn = false; return }
        val a = loopStart[deck] ?: run { error = "Tap In where the loop starts, then Out where it ends."; return }
        val b = snap(i, d.sec)
        if (b - a < 0.05) { error = "Out has to come after In."; return }
        loopStart[deck] = null
        engine.post { d.loopIn = a; d.loopOut = b; d.loopOn = true; if (d.sec >= b) d.jump((a + (d.sec - a) % (b - a)) * DjEngine.RATE) }
    }
    /** Repeats what is between two beats; a place outside of it begins at its start. */
    fun loop(deck: Int, a: Double, z: Double) = engine.post { val d = engine.decks[deck]; val i = d.info; if (i != null && z - a > 0.1) { d.loopIn = i.secAt(a); d.loopOut = i.secAt(z); d.loopOn = true; if (d.sec >= d.loopOut || d.sec < d.loopIn - 0.01) d.jump(d.loopIn * DjEngine.RATE) } }
    fun unloop(deck: Int) = engine.post { engine.decks[deck].loopOn = false }
    /** Loop roll: repeats while the finger is down, and the song goes on where it would have been. */
    fun roll(deck: Int, beats: Double) = engine.post { val d = engine.decks[deck]; if (d.playing && d.info != null) d.roll(beats) }
    fun rollOff(deck: Int) = engine.post { engine.decks[deck].slipOff() }
    fun loopScale(deck: Int, by: Double) = engine.post {
        val d = engine.decks[deck]; val i = d.info
        if (i != null && d.loopOn) {
            val a = i.beatAt(d.loopIn); val len = (i.beatAt(d.loopOut) - a) * by
            if (len in 0.12..64.5) { d.loopOut = i.secAt(a + len); if (d.sec >= d.loopOut) d.jump((d.loopIn + (d.sec - d.loopIn) % (d.loopOut - d.loopIn)) * DjEngine.RATE) }
        }
    }

    /** The side the crossfader is moving to by itself, -1 = it stands still. */
    var gliding by mutableIntStateOf(-1); private set
    private var glide: Job? = null
    fun glide(to: Int) {
        val was = gliding; glide?.cancel(); gliding = -1
        if (was == to) return
        cross(engine.cross); gliding = to
        glide = scope.launch {
            val from = engine.cross; val on = engine.decks.firstOrNull { it.playing && it.info?.sure == true }
            val ms = (if (on != null) 16.0 / on.rate * 1000 else 8000.0) * Math.abs(to - from); val t0 = android.os.SystemClock.uptimeMillis()
            while (gliding == to) { val p = if (ms < 1) 1.0 else ((android.os.SystemClock.uptimeMillis() - t0) / ms).coerceAtMost(1.0); engine.cross = (from + (to - from) * p).toFloat(); if (p >= 1) break; delay(15) }
            gliding = -1
        }
    }

    fun sync(deck: Int) {
        val d = engine.decks[deck]
        if (d.sync) { d.sync = false; return }
        val o = engine.decks[1 - deck]; val a = d.info; val b = o.info
        if (a == null || b == null) { error = if (b == null) "Put a song on deck ${"BA"[deck]} first." else "This song is still being read."; return }
        if (a.beats.size <= 16 || b.beats.size <= 16) { error = "There is no beat in ${if (a.beats.size <= 16) "this song" else "the other song"} to go by."; return }
        engine.sync(deck)
        val off = Math.round((DjInfo.tempoRatio(a.rateAt(d.sec), b.rateAt(o.sec) * o.tempo) - 1) * 100).toInt()
        if (!a.sure || !b.sure) error = "The beat of ${if (!a.sure) "this song" else "the other song"} is hard to hear, so this is a best guess. Use Tempo, then Hold back or Push, to line it up."
        else if (Math.abs(off) > 10) error = "These two are far apart: this song now plays ${Math.abs(off)}% ${if (off > 0) "faster" else "slower"} than recorded."

    }
    /** The hand on the crossfader: Automix lets go of the desk. */
    fun cross(x: Float) { glide?.cancel(); gliding = -1; if (auto || engine.mix != null) { stopAuto(true); engine.cancelMix(); plan = null }; engine.post { engine.cross = x } }

    fun toggle() { if (!active) return; if (paused || engine.decks.none { it.playing }) { if (engine.decks.none { it.playing }) { val d = if (engine.cross > 0.5f) 1 else 0; if (tracks[d] != null) play(d) } else resume() } else pause() }
    fun pause() { if (!paused) arcHeld = now(); engine.paused = true; paused = true; DjService.update(ctx) }
    fun resume() { if (paused) arcBase += now() - arcHeld; focus(); engine.paused = false; paused = false; wake(); DjService.update(ctx) }

    // ---- a mix from here, and the good places for one ----

    /** Good moments to leave the song that plays now for the one on the other deck, in order of time. */
    var spots by mutableStateOf<List<DjSpot>>(emptyList()); private set
    private fun taste() = AppState.settings.value.let { DjTaste(it.djBeats, it.djPart, it.djPartSec.toDouble(), it.djEnergy, it.djVoices, it.djTricks, styles.toList(), it.djBeat != "off") }
    private suspend fun scout() {
        var a: DjInfo? = null; var b: DjInfo? = null; var w: DjInfo? = null; var heard = -1; var tick = 0
        while (active) {
            if (engine.progress < 0 && tick++ % 4 == 0) { val i = engine.decks[current()].info; if (i !== w || heard != sung.size && tick % 40 == 1 || tick % 60 == 1) { w = i; heard = sung.size; findWords() } }
            val c = current(); val x = engine.decks[c].info; val y = engine.decks[1 - c].info
            if (engine.progress < 0 && (x !== a || y !== b)) {
                a = x; b = y; spots = emptyList()
                if (x != null && y != null) { val t = taste(); val p = tracks[c]; val q = tracks[1 - c]; p?.let { hear(it, true) }; q?.let { hear(it, true) }; suspend fun list() { val l = links(p, q); val got = withContext(Dispatchers.Default) { DjPlan.spots(x, y, t, l) }; if (a === x && b === y) { spots = got; dbg("moments: " + got.joinToString { "%.0f s %s (%s, %.2f)".format(it.sec, it.why, it.style, it.cost) }) } }
                    list(); val l = if (p != null && q != null) check(p, q, withContext(Dispatchers.Default) { rough(p, q) }, true) else emptyList()
                    if (auto && l.isNotEmpty() && !byHand && engine.progress < 0 && plan?.style != DjStyle.WORD) commands.trySend(Cmd.Replan)
                    if (l.isNotEmpty()) list() }
            }
            delay(500)
        }
    }

    /** The song on [deck] was put to a place by hand: it comes in from there. */
    fun brought(deck: Int): Boolean { val d = engine.decks[deck]; val i = d.info ?: return false; return !d.playing && i.sure && Math.abs(d.sec - cueStart(i)) > 1 }

    /** A moment that has passed: the song goes back to shortly before it, and the mix is made there. */
    fun backTo(spot: DjSpot) {
        if (engine.progress >= 0) return; val c = current(); val d = engine.decks[c]; engine.cancelMix()
        engine.post { d.jump(max(0.0, spot.sec - 10) * DjEngine.RATE) }; scope.launch { delay(120); mixAt(spot) }
    }

    /** Over to the other deck: at [spot], or at the next bar. By hand and in Automix alike. */
    fun mixAt(spot: DjSpot?) {
        if (auto) { if (spot == null) mixNow() else commands.trySend(Cmd.At(spot)); return }
        if (engine.progress >= 0) return
        val c = current(); val a = engine.decks[c]; val b = engine.decks[1 - c]; val x = a.info ?: return; val y = b.info
        if (y == null) { error = "Put a song on deck ${"BA"[c]} first."; return }
        if (!a.playing) { error = "Start deck ${"AB"[c]} first."; return }
        if (paused) resume()
        // Both are heard already: only the fader has to move.
        if (b.playing && engine.cross in 0.12f..0.88f) { glide(1 - c); return }
        var m = if (spot?.link != null) DjPlan.word(x, y, spot.link, a.sec, taste(), a.tempo) else DjPlan.plan(x, y, a.sec, taste(), 0.0, spot == null, spot?.beat, a.tempo, spot?.sec?.takeIf { spot.beat == null }, if (brought(1 - c)) Math.rint(b.beat).toInt() else null)
        // A song set to a place by hand comes in from there.
        if (spot?.link == null && brought(1 - c)) if (m.into != y.secAt(Math.rint(b.beat))) m = m.copy(startB = y.secAt(Math.rint(b.beat)), into = y.secAt(Math.rint(b.beat)), swap = 0.5f, duck = -1f)
        b.sync = false; plan = m; engine.post { engine.cross = c.toFloat() }; engine.schedule(m, c); even(m, c); styles += m.style
        dbg("by hand: ${m.style} at ${"%.1f".format(m.startA)} (now ${"%.1f".format(a.sec)}) into ${"%.1f".format(m.into)}${loops(m)}: ${m.why}")
    }
    /** Listens to both songs around the change, once they are decoded, so that the next one comes in exactly as loud. */
    private fun even(m: DjMix, from: Int) {
        if (!m.together && m.style != DjStyle.BRIDGE || !AppState.settings.value.djLevel) return
        val a = engine.decks[from]; val b = engine.decks[1 - from]; val ia = a.info ?: return; val ib = b.info ?: return; val pa = a.pcm ?: return; val pb = b.pcm ?: return
        scope.launch {
            repeat(60) {
                if (plan !== m || engine.progress >= 0) return@launch
                val v = withContext(Dispatchers.IO) { runCatching { DjPlan.even(ia, pa, a.trimDb, ib, pb, b.trimDb, m) }.getOrNull() }
                if (v != null) { engine.post { if (engine.mix === m) engine.even = v }; dbg("level at the change: %.1f dB".format(v)); return@launch }
                delay(500)
            }
        }
    }
    private fun loops(m: DjMix) = (if (m.loopB >= 0) ", its beat looped" else "") + (if (m.loopA >= 0) ", old beat looped" else "") + ", level %.1f dB".format(m.lift)

    /** The planned mix is called off; the song plays on. */
    fun callOff() { if (auto) stopAuto() ; if (engine.progress < 0) { engine.cancelMix(); plan = null } }

    // ---- Automix ----

    private sealed interface Cmd { data class Mixed(val deck: Int) : Cmd; data class Ended(val deck: Int) : Cmd; data object Now : Cmd; data class At(val spot: DjSpot) : Cmd; data object Other : Cmd; data object Replan : Cmd; data object Look : Cmd }
    private val commands = Channel<Cmd>(Channel.UNLIMITED)
    private var job: Job? = null
    private var ahead: Job? = null
    private var pool: List<Track> = emptyList()
    private val past = ArrayList<Long>()
    private val broken = HashSet<Long>()
    @Volatile private var hurry = false
    /** Transitions done so far, and the names of the songs played, newest last. */
    private val styles = ArrayList<DjStyle>()
    private val titles = ArrayList<String>()
    private val artists = ArrayList<String>()
    private var lifted = 9
    private var tick: Job? = null; private var carried = 0.0
    /** The list has an order of its own that counts for something. */
    private var ordered = false

    // ---- the party arc ----
    private fun now() = android.os.SystemClock.elapsedRealtime()
    private var arcBase = 0L; private var arcHeld = 0L
    /** Where the party is, 0..1; the clock stands while Automix is paused. */
    fun arcAt(): Float { val m = AppState.settings.value.djArc; if (m == 0 || !auto) return 0f; return (((if (paused) arcHeld else now()) - arcBase) / (m * 60_000f)).coerceIn(0f, 1f) }
    /** The floor says otherwise: on to this part of the party now. */
    fun arcTo(stage: Int) {
        val m = AppState.settings.value.djArc; if (m == 0 || !auto) return
        arcBase = (if (paused) arcHeld else now()) - ((DjArc.stages[stage].from + 0.005f) * m * 60_000).toLong()
        commands.trySend(Cmd.Other)
    }
    /** The same song in another version (remix, "from the heart", film version) counts as the same song. */
    private fun bare(t: Track) = t.title.lowercase().replace(Regex("[(\\[].*?[)\\]]"), " ").replace(Regex("^[\\d\\s.\\-]+(?=\\p{L})"), "").replace(Regex("\\s+-\\s+.*"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** DJ mode was opened from the player: the song that plays there is the first one, from where it is. */
    var carry by mutableStateOf<Long?>(null)
    /** Automix over [songs]. With a deck already playing it goes on from there. */
    fun startAuto(songs: List<Track>, label: String, shuffled: Boolean) {
        val ok = songs.filter(::mixable).distinctBy { it.id }
        carried = if (carry != null && Playback.isReady()) Playback.player.currentPosition / 1000.0 else 0.0
        if (ok.size < 2) { error = "Automix needs at least two songs (45 seconds to 12 minutes long)."; return }
        start(); job?.cancel(); engine.cancelMix()
        pool = ok; source = label; past.clear(); styles.clear(); titles.clear(); artists.clear(); lifted = 9; held = false; ordered = !shuffled; arcBase = now(); arcHeld = arcBase; auto = true; plan = null
        while (commands.tryReceive().isSuccess) { /* old news */ }
        val now = engine.decks.firstOrNull { it.playing }?.let { tracks[it.id] }
        upcoming = (if (shuffled) ok.shuffled() else ok).filter { it.id != now?.id }
        for (d in engine.decks) { d.eqLow = 1f; d.eqMid = 1f; d.eqHigh = 1f; d.filter = 0f; d.fxOn = false; d.level = 1f; d.loopOn = false }
        resume()
        tick?.cancel(); val tick = scope.launch { while (true) { delay(12_000); commands.trySend(Cmd.Look) } }.also { this.tick = it }
        job = scope.launch { try { run() } finally { tick?.cancel(); if (job == null || !isActive) plan = null } }
    }

    /** Automix off. A mix under way is finished first, unless a hand took over the crossfader ([cut]). */
    fun stopAuto(cut: Boolean = false) {
        if (!auto) return
        auto = false; job?.cancel(); job = null; plan = null; note = ""
        if (held) { held = false; engine.post { engine.decks.forEach { it.loopOn = false } } }
        if (cut || engine.progress < 0) engine.cancelMix()
        main.postDelayed({ refresh() }, 100)
    }
    fun mixNow() { hurry = true; commands.trySend(Cmd.Now) }
    fun otherSong() { commands.trySend(Cmd.Other) }
    fun remove(t: Track) { upcoming = upcoming.filter { it.id != t.id }; sortQueue() }
    fun next(t: Track) { upcoming = listOf(t) + upcoming.filter { it.id != t.id }; pinned = t.id; if (tracks[1 - current()]?.id != t.id) commands.trySend(Cmd.Other) }
    private var pinned = 0L; private var pinnedBefore = 0L; private var byHand = false
    fun current(): Int {
        if (engine.progress >= 0 || engine.mix != null) return engine.from
        // Both turn: the one on the crossfader's side is the one people hear.
        val on = engine.decks.filter { it.playing }
        return if (on.size == 1) on[0].id else if (engine.cross > 0.5f) 1 else 0
    }

    /** The best of the places still ahead: a slightly better one minutes later is not worth the wait. */
    fun bestOf(l: List<DjSpot>, sec: Double): DjSpot? = l.minByOrNull { it.cost + (it.sec - sec) / 60 * 0.08 }

    private fun mixable(t: Track) = t.durationMs in 45_000..LONGEST_MS && !Takeover.isTakeover(t)
    /** Songs Automix and the decks can choose from, and how many of them have been read. */
    val songs get() = AppState.library.value.tracks.filter(::mixable)
    /** Is the DJ screen in front? */
    @Volatile var watched = false

    /** Reads every song's beat, key and feel, one at a time, the coming ones first: only a song that has been read can be chosen for fitting. Once per song, ever. */
    private var fetching: Job? = null
    /** Gets the words of the songs on the decks, the coming ones and then all the others, without waiting for every song to be read. */
    private fun fetchWords() {
        fetching?.cancel(); fetching = scope.launch {
            var said = 0L
            while (true) {
                val s = AppState.settings.value
                if (!watched && (!active || paused) || !s.djWords || !s.autoLyrics || !withContext(Dispatchers.IO) { Net.allowed(ctx, s.onlineOnWifiOnly) }) { delay(3000); continue }
                val first = tracks.filterNotNull() + upcoming.take(20); val ids = first.map { it.id }.toSet()
                val t = withContext(Dispatchers.IO) { (first.asSequence() + songs.asSequence().filter { it.id !in ids && known[it.id] != null } + songs.asSequence().filter { it.id !in ids && known[it.id] == null }).firstOrNull { it.id !in asked && LyricsRepo.needsLookup(it) } }
                if (t == null) { if (said != asked.size.toLong()) { said = asked.size.toLong(); dbg("words looked up for ${asked.size} songs, $withWords with times") }; delay(15_000); continue }
                asked += t.id; withContext(Dispatchers.IO) { runCatching { LyricsRepo.find(ctx, t, online = true) } }
                noWords -= t.id; if (known[t.id] != null) hear(t, true); delay(250)
            }
        }
    }
    private val asked = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())

    private fun crawl() {
        fetchWords(); ahead?.cancel()
        ahead = scope.launch {
            val power = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager; var n = 0
            while (true) {
                if (!watched && (!active || paused)) { delay(2000); continue }
                if (DjPeaks.cutting || loading.any { it >= 0f } || !power.isCharging && power.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..15) { delay(700); continue }
                fun want(l: List<Track>) = l.firstOrNull { known[it.id] == null && it.id !in broken && mixable(it) }
                val t = want(upcoming.take(40)) ?: want(pool) ?: want(AppState.library.value.tracks)
                val quiet = AppState.library.value.tracks.firstOrNull { known[it.id] != null && !sung.containsKey(it.id) && it.id !in noWords }
                if (quiet != null) { hear(quiet); continue }
                // Words with the wrong times: those of the songs on now and the coming ones at once, the others in between.
                if (!looking && (t == null || n % 4 == 1)) { val sick = withContext(Dispatchers.Default) { ailing() }; if (sick != null) { heal(sick); n++; delay(300); continue } }
                // Songs read before the chorus was looked for: once more.
                val again = (upcoming.take(10) + pool).firstOrNull { known[it.id]?.searched == false && it.id !in broken } ?: if (t == null) AppState.library.value.tracks.firstOrNull { known[it.id]?.searched == false && it.id !in broken } else null
                if (again != null && (t == null || n % 3 == 2)) { if (read(again, null) == null) broken += again.id; n++; delay(120); continue }
                if (t == null) { if (n > 0) { dbg("all songs read"); n = 0 }; delay(20_000); noWords.clear(); continue }
                if (info(t) == null) broken += t.id
                n++; delay(120)
            }
        }
    }

    // ---- what goes with what ----

    /** What the tags say on top of the sound: the same years and the same kind of music belong together. */
    private fun tags(a: Track, b: Track): Float {
        var v = 0f
        if (a.year in 1900..2100 && b.year in 1900..2100) v += min(Math.abs(a.year - b.year) / 30f, 1f) * 0.35f
        fun kinds(t: Track) = t.genre.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it != "music" && it != "indian" }
        val g = kinds(a); val h = kinds(b); if (g.isNotEmpty() && h.isNotEmpty()) v += if (g.any { it in h }) -0.05f else 0.1f
        return v
    }
    /** The sung lines of songs with timed lyrics; an empty list = none. */
    private val sung = java.util.concurrent.ConcurrentHashMap<Long, List<DjLine>>()
    private suspend fun hear(t: Track, again: Boolean = false) {
        if (!again && sung.containsKey(t.id)) return
        val l = withContext(Dispatchers.IO) { runCatching { LyricsRepo.find(ctx, t, online = false)?.also { if (it.source == LyricsRepo.OTHER_VERSION) other += t.id }?.takeIf { it.source != LyricsRepo.OTHER_VERSION }?.synced?.let { l -> val o = LyricsRepo.offsetMs(t); DjWords.lines(if (o == 0L) l else l.map { it.copy(timeMs = it.timeMs - o, marks = it.marks.map { m -> m.first to m.second - o }) }) } }.getOrNull().orEmpty() }
        if (again && sung[t.id]?.size != l.size) dbg("words of ${t.title}, ${LyricsRepo.about(t)}: " + l.take(40).joinToString(" ") { "%.1f=%s".format(it.sec, it.words.take(2).joinToString("_")) })
        // Its words may still be on their way from the internet: ask again later.
        if (l.isEmpty() && withContext(Dispatchers.IO) { LyricsRepo.needsLookup(t) }) { sung.remove(t.id); noWords += t.id } else sung[t.id] = l
    }
    private val noWords = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())
    /** Songs whose words, with their times, are here. */
    val withWords get() = sung.values.count { it.isNotEmpty() }
    /** Do the times of [t]'s words belong to this recording? Worked out once for every set of words. */
    private fun timed(t: Track, l: List<DjLine>, i: DjInfo): Boolean { checked[t.id]?.let { if (it.first === l) return it.second }; val ok = DjWords.fits(l, i); checked[t.id] = l to ok; if (!ok) dbg("words of ${t.title} are timed for another recording: ${DjWords.timing(l, i)}"); return ok }
    private val checked = java.util.concurrent.ConcurrentHashMap<Long, Pair<List<DjLine>, Boolean>>()

    // Lyrics whose times belong to another recording are replaced by a version that is heard to fit this one.
    private val other = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())
    private val hits = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())
    private val misses = java.util.concurrent.ConcurrentHashMap<Long, MutableSet<Double>>()
    private val healed = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())
    private fun ill(t: Track): Boolean { val i = known[t.id] ?: return false; if (t.id in healed || !i.sure) return false; val l = sung[t.id] ?: return false
        return if (l.isEmpty()) t.id in other else t.id !in hits && (misses[t.id]?.size ?: 0) >= 2 || !timed(t, l, i) }
    /** The next song whose words need another look, the one playing first. */
    private fun ailing(): Track? {
        val s = AppState.settings.value; if (!DjEars.ready || !s.djWords || !s.autoLyrics || !Net.allowed(ctx, s.onlineOnWifiOnly)) return null
        return (tracks.filterNotNull() + upcoming.take(20) + AppState.library.value.tracks).firstOrNull { ill(it) }
    }
    private suspend fun heal(t: Track) {
        healed += t.id; val i = known[t.id] ?: return
        withContext(Dispatchers.IO) { LyricsRepo.heard(t) }?.let { if (it.raw != null || it.logic >= HEAL && System.currentTimeMillis() - it.at < 14L * 24 * 3600 * 1000) return }
        val own = withContext(Dispatchers.IO) { runCatching { LyricsRepo.find(ctx, t, online = false)?.synced }.getOrNull() }
        val all = listOfNotNull(own?.let { 0.0 to it }) + runCatching { LyricsRepo.versions(t) }.getOrDefault(emptyList())
        class Try(val lines: List<LyricLine>, val by: Double, val fit: Float)
        fun moved(l: List<LyricLine>, by: Double) = l.map { it.copy(timeMs = it.timeMs + (by * 1000).toLong(), marks = emptyList()) }
        val tries = withContext(Dispatchers.Default) { all.flatMap { (_, l) -> val (at, best, now) = DjWords.timing(DjWords.lines(l), i); listOfNotNull(Try(l, 0.0, now), if (Math.abs(at) > 0.75 && best > now + 0.03f) Try(l, at, best) else null) } }.sortedByDescending { it.fit }.take(6)
        val pcm = (0..1).firstOrNull { tracks[it]?.id == t.id }?.let { engine.decks[it].pcm }; var best: Pair<Try, Double>? = null; val say = ArrayList<String>()
        for (x in tries) {
            val l = DjWords.lines(moved(x.lines, x.by)).filter { it.sec > i.start && it.sec < i.end - 8 && it.keys.size >= 3 && it.keys.any(DjWords::tells) }.distinctBy { it.keys }
            if (l.size < 5) continue
            // Five lines from all over the song: three have to be sung where they should be.
            val off = ArrayList<Double>(); var no = 0
            for (k in listOf(2, 0, 3, 1, 4)) { val y = l[(l.size - 1) * (2 * k + 1) / 10]; val h = DjEars.words(ctx, t, y, pcm); if (h != null) off += h.starts[1] - DjWords.said(y, 1, y.next) else no++; if (no >= 3 || off.size >= 4) break }
            say += "%+.1f s fit %.2f heard %d of %d".format(x.by, x.fit, off.size, off.size + no)
            if (off.size >= 3) { val m = off.sorted()[off.size / 2]; best = x to (if (Math.abs(m) > 0.6 && off.count { Math.abs(it - m) < 1 } >= 3) m else 0.0); break }
        }
        dbg("other words for ${t.title}: ${all.size} versions; ${say.joinToString("; ")} -> ${best?.let { "kept, moved %.1f s".format(it.first.by + it.second) } ?: "none fits"}")
        val b = best
        withContext(Dispatchers.IO) { LyricsRepo.setHeard(t, b?.let { moved(it.first.lines, it.first.by + it.second) }, HEAL) }
        if (b == null) return
        checked.remove(t.id); misses.remove(t.id); heardIn.keys.filter { k -> k.split("-").any { it == "${t.id}" } }.forEach { heardIn.remove(it); thorough.remove(it) }; hear(t, true); hits += t.id
    }
    private val HEAL = 1

    /** Words both sing. */
    private fun links(a: Track?, b: Track?): List<DjLink> = if (a == null || b == null || !AppState.settings.value.djWords) emptyList() else heardIn["${a.id}-${b.id}"].orEmpty()
    private val heardIn = java.util.concurrent.ConcurrentHashMap<String, List<DjLink>>()
    private val thorough = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** Listens whether both really sing the words they should share, and where exactly. Only what was heard is used. */
    private suspend fun check(a: Track, b: Track, l: List<DjLink>, /** Every place there is, not just a good one. */ all: Boolean = false): List<DjLink> {
        val name = "${a.id}-${b.id}"; heardIn[name]?.let { if (!all || name in thorough) return it }
        val ia = known[a.id] ?: return emptyList(); val ib = known[b.id] ?: return emptyList(); val out = ArrayList<DjLink>(); if (!DjEars.ready) return out
        fun pcm(t: Track) = (0..1).firstOrNull { tracks[it]?.id == t.id }?.let { engine.decks[it].pcm }
        for (x in l.take(if (all) 16 else 5)) {
            suspend fun at(t: Track, l: DjLine) = DjEars.words(ctx, t, l, pcm(t)).also { if (it != null) hits += t.id else misses.getOrPut(t.id) { java.util.concurrent.ConcurrentHashMap.newKeySet() } += l.sec }
            val p = at(a, x.a ?: continue) ?: continue; val q = at(b, x.b ?: continue) ?: continue
            DjWords.exact(x, p, q, ia, ib)?.let { out += it; dbg("word “${it.word}” ${a.title} -> ${b.title}: ${if (it.mine) "said here" else "said there"}, out ${"%.2f".format(it.outSec)} in ${"%.2f".format(it.inSec)}, change at ${"%.2f".format(ia.secAt(it.out + it.late.toDouble()))}, weight ${"%.2f".format(it.weight)}") }; if (!all && out.size >= 2) break
        }
        if (all) thorough += name
        out.sortByDescending { it.weight }; heardIn[name] = out; return out
    }
    /** Words both should sing by their lyrics. */
    private fun rough(a: Track?, b: Track?): List<DjLink> {
        if (a == null || b == null || !AppState.settings.value.djWords || bare(a) == bare(b)) return emptyList()
        val la = sung[a.id].orEmpty(); val lb = sung[b.id].orEmpty(); val ia = known[a.id] ?: return emptyList(); val ib = known[b.id] ?: return emptyList()
        if (la.isEmpty() || lb.isEmpty() || !timed(a, la, ia) || !timed(b, lb, ib)) return emptyList()
        return DjWords.links(la, lb, ia, ib)
    }
    /** The one to use without being asked: far enough into the song, and not one trick after the other. */
    private fun wordFor(l: List<DjLink>, a: DjInfo, now: Double, entered: Double): DjLink? {
        if (styles.lastOrNull() == DjStyle.WORD) return null
        val s = AppState.settings.value; val want = entered + s.djPartSec
        return l.firstOrNull { val t = a.secAt(it.out.toDouble()); t > now + 8 && if (s.djPart) t in want - 40..want + 40 else t > max(a.end * 0.45, entered + 60) }
    }

    /** How well [t] follows the song on [deck], 1..99. Null = one of them hasn't been read. */
    fun match(deck: Int, t: Track): Int? { val a = tracks[deck] ?: return null; return DjPlan.percent(DjPlan.cost(known[a.id] ?: return null, known[t.id] ?: return null) + tags(a, t)) }
    /** The songs that would follow the one on [deck] best. */
    fun fitting(deck: Int, n: Int): List<Track> { val on = tracks.mapNotNull { it?.id }; return songs.filter { it.id !in on }.mapNotNull { t -> match(deck, t)?.let { t to it } }.sortedByDescending { it.second }.map { it.first }.distinctBy { bare(it) }.take(n) }

    private fun refill() {
        if (upcoming.size > 1) return
        // Round again, the songs heard longest ago first.
        val recent = past.takeLast(max(1, pool.size / 2)).toSet()
        val on = tracks.mapNotNull { it?.id }.toSet()
        upcoming = upcoming + pool.filter { it.id !in recent && it.id !in on && it.id !in broken && upcoming.none { u -> u.id == it.id } }.shuffled()
    }

    /** How badly a song would go on after [from] at this point of the night: 0 = perfect. The number is its place in the list. */
    private fun scorer(from: Track, a: DjInfo, titles: List<String> = this.titles, artists: List<String> = this.artists, ahead: Int = 0): (Int, Track) -> Float {
        val s = AppState.settings.value; val p = if (s.djArc == 0) 0f else (arcAt() + ahead * (if (s.djPart) s.djPartSec / 60f else 3.5f) / (s.djArc * 60)).coerceIn(0f, 1f); val arc = s.djArc > 0
        val levels = pool.mapNotNull { known[it.id]?.takeIf { k -> k.sure }?.energy }.sorted()
        fun rank(e: Float): Float { if (levels.size < 6) return e; val k = levels.binarySearch(e).let { if (it < 0) -it - 1 else it }; return k.toFloat() / levels.size }
        val way = if (arc) DjArc.way(p) else 0
        val wish = DjWish(if (arc) DjArc.want(p) else null, ::rank, way, s.djLift && way >= 0 && lifted >= (if (way > 0) 3 else 4))
        val stats = AppState.stats.value; val last = arc && DjArc.stage(p) == DjArc.stages.lastIndex
        return f@{ i, t ->
            val b = known[t.id] ?: return@f 99f + i
            var v = DjPlan.cost(a, b, wish) + tags(from, t) + min(i, 30) * (if (ordered) 0.015f else 0.002f)
            val who = t.artist.lowercase(); if (who.isNotBlank()) { val k = artists.size - artists.lastIndexOf(who); if (artists.contains(who) && k <= 3) v += 0.5f - k * 0.1f }
            if (bare(t).let { it.isNotEmpty() && it in titles.takeLast(25) }) v += 2f
            // The end of the night: songs everybody knows, as far as we can tell from what you love and play.
            if (last && (stats[t.id]?.rating ?: 0) >= 5) v -= 0.3f
            v
        }
    }
    /** The one of [list] that follows best; one that goes on from a word of this song has a long start. */
    private fun best(list: List<Track>, from: Track, a: DjInfo, score: (Int, Track) -> Float, not: Long = 0): Track? =
        list.withIndex().filter { it.value.id !in broken && known[it.value.id] != null && it.value.id != not }.minByOrNull { (i, t) ->
            // A shared word counts from wherever the song stands in the queue.
            if (DjPlan.fits(a, known[t.id]!!) && wordFor(links(from, t), a, 0.0, 0.0) != null) score(0, t) - WORDY else score(i, t) }?.value
    /** How much a word both sing makes up for: a song that fits a little less, but goes on with the sentence. */
    private val WORDY = 1.0f

    /** What the list shows about a song: how well it follows the one before it, and the word they share. */
    class Step(val match: Int, val word: String?)
    var steps by mutableStateOf<Map<Long, Step>>(emptyMap()); private set
    private var routed = 0L; private var sorting: Job? = null

    /** Puts the coming songs in the order they will be played: each one the best match for the one before it. */
    private fun sortQueue() {
        if (!auto || !smart()) { steps = emptyMap(); routed = 0; return }
        sorting?.cancel(); sorting = scope.launch {
            delay(150); refill()
            val cur = current(); val from = tracks[1 - cur]?.takeIf { plan != null } ?: tracks[cur] ?: return@launch; val a0 = known[from.id] ?: return@launch
            val was = upcoming; val pin = pinned; val ts = titles + listOfNotNull(tracks[cur], from).map(::bare); val ar = artists + listOfNotNull(tracks[cur], from).map { it.artist.lowercase() }
            val (order, info) = withContext(Dispatchers.Default) {
                val rest = was.toMutableList(); val order = ArrayList<Track>(); val info = HashMap<Long, Step>(); var f: Track = from; var a = a0; val t2 = ts.toMutableList(); val a2 = ar.toMutableList()
                for (n in 0 until min(12, was.size)) {
                    if (!isActive) break
                    val t = rest.firstOrNull { n == 0 && it.id == pin } ?: best(rest, f, a, scorer(f, a, t2, a2, n + 1)) ?: break
                    val b = known[t.id] ?: break
                    info[t.id] = Step(DjPlan.percent(DjPlan.cost(a, b) + tags(f, t)), if (DjPlan.fits(a, b)) wordFor(links(f, t), a, 0.0, 0.0)?.word else null)
                    order += t; rest.removeAll { it.id == t.id }; t2 += bare(t); a2 += t.artist.lowercase(); f = t; a = b
                }
                order to info
            }
            val still = upcoming.map { it.id }.toSet(); val o = order.filter { it.id in still }; val ids = o.map { it.id }.toSet()
            upcoming = o + upcoming.filter { it.id !in ids }; steps = info; routed = from.id
        }
    }

    /** A song that says a word again which the song on now has just said, [at] seconds into it. */
    class WordPick(val track: Track, val word: String, val at: Double, val match: Int, val fits: Boolean)
    var wordy by mutableStateOf<List<WordPick>>(emptyList()); private set
    /** Has the song on now timed lyrics? Null = not known yet. */
    var hasWords by mutableStateOf<Boolean?>(null); private set
    private var forWord = 0L
    private suspend fun findWords() {
        val c = current(); val on = tracks[c] ?: return; val a = known[on.id] ?: return; val now = engine.decks[c].sec; val list = songs.filter { it.id != on.id }
        if (!DjEars.ready) { wordy = emptyList(); return }
        hear(on); hasWords = sung[on.id]?.let { it.isNotEmpty() && timed(on, it, a) } ?: if (on.id in noWords) null else false
        if (!AppState.settings.value.djWords || sung[on.id].isNullOrEmpty()) { wordy = emptyList(); if (mute != on.id) { mute = on.id; dbg("no words for ${on.title}: ${LyricsRepo.about(on)}, asked ${on.id in asked}, still to look up ${LyricsRepo.needsLookup(on)}") }; return }
        val may = withContext(Dispatchers.Default) {
            list.mapNotNull { t -> val b = known[t.id] ?: return@mapNotNull null
                val x = rough(on, t).filter { a.secAt(it.out.toDouble()) > now + 25 }; if (x.isEmpty()) return@mapNotNull null
                val cost = DjPlan.cost(a, b) + tags(on, t); if (DjPlan.percent(cost) < 10) return@mapNotNull null
                Triple(t, x, cost - x[0].weight * 0.6f + (if (DjPlan.fits(a, b)) 0f else 0.5f)) }
                .sortedBy { it.third }.distinctBy { bare(it.first) }.take(70)
        }
        fun show() {
            val at = engine.decks[c].sec
            wordy = may.mapNotNull { (t, _, _) -> val b = known[t.id] ?: return@mapNotNull null; val x = links(on, t).firstOrNull { a.secAt(it.out.toDouble()) > at + 20 } ?: return@mapNotNull null
                WordPick(t, x.word, a.secAt(x.out.toDouble()), DjPlan.percent(DjPlan.cost(a, b) + tags(on, t)), DjPlan.fits(a, b)) }.take(40)
        }
        show(); if (searched === a && seeking?.isActive == true) return
        // Everything has been listened to already, and nothing new came in: no need to do it again.
        val next0 = tracks[1 - c]?.takeIf { auto && plan != null }?.id ?: 0L
        if (searched === a && aheadOf == next0 && (wordy.size >= 40 || may.all { heardIn["${on.id}-${it.first.id}"] != null })) return
        searched = a; aheadOf = next0; seeking?.cancel(); seeking = scope.launch {
            looking = true
            try { for ((t, x, _) in may) { if (wordy.size >= 40) break; if (heardIn["${on.id}-${t.id}"] == null) { check(on, t, x); show() } } } finally { looking = false }
            dbg("words after ${on.title}, heard in ${wordy.size} of ${may.size}: ${wordy.joinToString { "${it.track.title} “${it.word}” ${"%.1f".format(it.at)} s ${it.match}%${if (it.fits) "" else " cut"}" }}; $withWords songs with timed lyrics")
            if (auto) commands.trySend(Cmd.Look)
            // The coming song's words too, so its follower is known the moment it starts.
            val nx = tracks[1 - c]?.takeIf { auto && plan != null } ?: return@launch; val b0 = known[nx.id] ?: return@launch; hear(nx)
            val then = withContext(Dispatchers.Default) { songs.filter { it.id != nx.id && it.id != on.id }.mapNotNull { t -> val b = known[t.id]?.takeIf { DjPlan.fits(b0, it) } ?: return@mapNotNull null; val x = rough(nx, t); if (x.isEmpty()) null else Triple(t, x, DjPlan.cost(b0, b) + tags(nx, t) - x[0].weight * 0.6f) }.sortedBy { it.third }.take(20) }
            for ((t, x, _) in then) check(nx, t, x)
            dbg("words after ${nx.title}, ahead: ${then.count { links(nx, it.first).isNotEmpty() }} of ${then.size}")
        }
    }
    private var mute = 0L
    private var aheadOf = 0L
    private var searched: DjInfo? = null; private var seeking: Job? = null
    /** Listening to songs for words right now. */
    var looking by mutableStateOf(false); private set
    /** The song whose word the mix is wanted on, put on the decks by hand. */
    var wordFor by mutableStateOf(0L); private set
    private var wordJob: Job? = null
    /** Puts the song on the other deck and sets the mix on the word both sing, as soon as it is known exactly. */
    fun onWord(p: WordPick) {
        if (auto) { nextOnWord(p.track); return }; if (engine.progress >= 0) return
        val c = current(); if (engine.mix != null) { engine.cancelMix(); plan = null }; if (tracks[1 - c]?.id != p.track.id) put(1 - c, p.track, false); wordFor = p.track.id; wordJob?.cancel()
        wordJob = scope.launch {
            var s: DjSpot? = null
            for (k in 0 until 150) { delay(200); val a = engine.decks[c]; if (tracks[1 - c]?.id != p.track.id && k > 25 || current() != c || engine.mix != null) break
                if (tracks[1 - c]?.id == p.track.id && engine.decks[1 - c].info != null) s = spots.filter { it.link != null && it.sec > a.sec + 2 }.let { l -> l.firstOrNull { it.link?.word == p.word && Math.abs(it.sec - p.at) < 8 } ?: (if (k > 60) l.minByOrNull { Math.abs(it.sec - p.at) } else null) }
                if (s != null) break }
            dbg("word play by hand: ${p.track.title} on “${p.word}” ${"%.1f".format(p.at)}: ${s?.let { "set at %.1f".format(it.sec) } ?: "no place found"}")
            if (s != null) { if (engine.decks[c].playing) mixAt(s) } else if (tracks[1 - c]?.id == p.track.id && engine.mix == null) error = "“${p.word}” has gone by. Choose another place under MIX."
            wordFor = 0L
        }
    }
    /** Plays [t] next and changes over on the word they share. */
    fun nextOnWord(t: Track) { forWord = t.id; val here = tracks[1 - current()]?.id == t.id; next(t); if (here) commands.trySend(Cmd.Replan) }

    // ---- Peak ----

    /** The song whose best lines and best music wait behind the Peak button. */
    var peak by mutableStateOf<DjPeak?>(null); private set
    /** Its two clips are cut. */
    var peakReady by mutableStateOf(false); private set
    var peakNote by mutableStateOf(""); private set
    private var wish = 0L; private val broke = HashSet<Long>()
    /** Songs that can be laid over the one on now: the same beat within a few percent, a key that fits or can be made to, best match first. */
    private fun guests(c: Int): List<Track> {
        val on = tracks[c] ?: return emptyList(); val a = known[on.id] ?: return emptyList(); val rate = a.rateAt(engine.decks[c].sec)
        fun good(t: Track): Boolean { val b = known[t.id] ?: return false; return t.id != on.id && t.id !in broke && bare(t) != bare(on) && b.sure && abs(DjInfo.tempoRatio(b.bpm / 60.0, rate) - 1) <= DjPlan.MAX_CLIMB && DjPeaks.shift(a.key, b.key).second <= 0.35f && b.voice.count { (it.toInt() and 255) >= 153 } > 48 }
                // The less has to be done to a song the cleaner it sounds: the same key and nearly the same tempo come first.
        val l = (listOfNotNull(tracks[1 - c]) + fitting(c, 60)).filter(::good).distinctBy { it.id }
        return l.withIndex().sortedBy { (n, t) -> val b = known[t.id]!!; val s = DjPeaks.shift(a.key, b.key); abs(s.first) * 0.6f + s.second * 0.8f + abs(DjInfo.tempoRatio(b.bpm / 60.0, rate) - 1).toFloat() * 8 + n * 0.01f }.map { it.value }
    }
    /** The songs the Fill button can take from, best first; and the one to take from now. */
    suspend fun fillSongs(): List<Track> = withContext(Dispatchers.Default) { guests(current()) }
    fun fillWith(t: Track) { wish = t.id }
    internal fun reader(t: Track): (Long, FloatArray, Int) -> Unit {
        val p = (0..1).firstOrNull { tracks[it]?.id == t.id }?.let { engine.decks[it].pcm }?.takeIf { it.ready >= it.total }
        if (p != null) return { at, x, n -> p.read(at, x, n) }
        // Only the piece that is asked for is decoded, a good stretch at a time.
        var base = 0L; var have = FloatArray(0); val stretch = 12 * DjEngine.RATE
        return { at, x, n ->
            if (at < base || at + n > base + have.size / 2) {
                base = max(0L, at); val y = FloatArray(stretch * 2); var k = 0
                runCatching { DjDecoder.decode(ctx, t, base / DjEngine.RATE.toDouble()) { z, m -> val g = min(m, stretch - k); z.copyInto(y, k * 2, 0, g * 2); k += g; k < stretch } }.onFailure { if (it !is DjDecoder.Stopped) throw it }
                have = y
            }
            for (i in 0 until n) { val q = (at + i - base) * 2; if (q >= 0 && q + 1 < have.size) { x[i * 2] = have[q.toInt()]; x[i * 2 + 1] = have[q.toInt() + 1] } else { x[i * 2] = 0f; x[i * 2 + 1] = 0f } }
        }
    }
    // What was cut out of the last few songs: the line and the loop.
    private val cuts = LinkedHashMap<Long, Pair<DjPeaks.DjRaw, List<DjPeaks.DjRaw>>>()
    internal suspend fun cut(t: Track): Pair<DjPeaks.DjRaw, List<DjPeaks.DjRaw>>? = cuts[t.id] ?: try {
        DjPeaks.cutting = true; val t0 = System.nanoTime(); hear(t); val b = known[t.id] ?: return null; val w = sung[t.id].orEmpty().let { if (it.isNotEmpty() && timed(t, it, b)) it else emptyList() }
        // What you go back to in this song counts most.
        val like = { q: Int -> min(1f, Replays.over(t, b.secAt(q.toDouble()), b.secAt(q + 8.0)) * 0.35f) }
        withContext(Dispatchers.IO) { val r = reader(t); DjPeaks.vocal(b, w, like) { DjPeaks.piece(ctx, it, r) }?.let { v -> DjPeaks.loop(b, like) { DjPeaks.piece(ctx, it, r) }?.let { v to it } } }?.also { cuts[t.id] = it; if (cuts.size > 5) cuts.remove(cuts.keys.first()); dbg("cut out of ${t.title}: line at ${"%.1f".format(b.secAt(it.first.q.toDouble()))} s “${it.first.words}”, ${it.second.size} loops, in ${(System.nanoTime() - t0) / 1_000_000} ms") }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { dbg("peak: ${e.javaClass.simpleName} ${e.message}"); null } finally { DjPeaks.cutting = false }
    private suspend fun peaks() {
        while (active) {
            delay(400); if (remix.isNotEmpty()) { peakReady = false; peak = null; peakNote = "Fill rests while the song is a remix"; continue }
            if (!DjStems.ready || !watched || paused || engine.progress >= 0) { if (engine.progress >= 0) peakReady = false; continue }
            val c = current(); val on = tracks[c] ?: continue; val d = engine.decks[c]; val a = d.info ?: continue; val p = d.pcm ?: continue
            if (!a.sure) { peak = null; peakReady = false; peakNote = "This song has no steady beat to lay another one on"; continue }
            val l = withContext(Dispatchers.Default) { guests(c) }; val was = peak
            val t = l.firstOrNull { it.id == wish } ?: was?.takeIf { it.host == on.id && l.any { x -> x.id == it.track.id } }?.track ?: l.firstOrNull()
            if (t == null) { peak = null; peakReady = false; peakNote = "No song read so far has the same beat and a key that fits"; continue }
            val rate = d.rate
            // Two short clips of the other song are cut once and kept. Nothing is done to the song that plays.
            if (was?.host != on.id || was.track.id != t.id || engine.peak == 0 && abs(rate / was.rate - 1) > 0.006) {
                peakNote = "Cutting the best parts out of ${t.title}…"; val got = cut(t); val b = known[t.id]
                if (got == null || b == null) { broke += t.id; if (wish == t.id) wish = 0; continue }
                val (shift, _) = DjPeaks.shift(a.key, b.key); val made = withContext(Dispatchers.Default) { val x = DjPeaks.fit(b, got.first, got.second, DjPeaks.drums(a, d.beat.toInt()) { at, z, n -> p.read(at, z, n) }, rate, shift)
                    DjPeak(on.id, t, x.first, x.second, got.first.words, shift, rate, if (Replays.over(t, b.secAt(got.first.q.toDouble()), b.secAt(got.first.q + 8.0)) > 0.3f) "The part you go back to" else if (b.chorus(got.first.q, 2) > 0.7f) "From the chorus" else "") }
                if (tracks[current()]?.id == on.id) { peak = made; peakNote = ""; dbg("peak of ${t.title} for ${on.title}: $shift semitones, ${"%.1f".format(b.bpm)} on ${"%.1f".format(a.bpm)} BPM") }
                continue
            }
            peakReady = true
            // Auto has to know where the singer here pauses: it listens a few seconds ahead. Only the times are kept.
            val s = d.stem ?: DjStem().also { d.stem = it }; val k = Math.floorDiv((d.sec * DjEngine.RATE).toLong(), DjStems.STEP.toLong()).toInt()
val j = (k..k + 1).firstOrNull { !s.has(it) && p.ready >= min(p.total, (it + 2L) * DjStems.STEP) && it.toLong() * DjStems.STEP < p.total }
            if (j != null) { DjStems.voice(ctx, j.toLong() * DjStems.STEP) { at, x, n -> p.read(at, x, n) }?.let { s.put(j, it) }; continue }
            // The next song's Peak is cut before that song comes.
            if (tracks[1 - c] != null) withContext(Dispatchers.Default) { guests(1 - c) }.firstOrNull()?.let { if (it.id !in cuts && cut(it) == null) broke += it.id }
        }
    }
    // ---- remixes ----

    /** What the song on now is wanted as: a genre's id, "journey" = one after the other, "" = itself. */
    var remix by mutableStateOf(""); private set
    var remixNote by mutableStateOf(""); private set
    private var remixOf = 0L; private var remixLate = 0; private var sinceRemix = 9
    fun remixAs(id: String) {
        if (id.isNotEmpty() && !DjStems.ready) { DjStems.fetch(ctx); remixNote = "Getting the voice model first (40 MB)…"; return }
        val next = if (remix == id) "" else id; if (next.isNotEmpty() && next != studio.base) change { val was = it.base; it.copy(base = next, genre = emptyMap(), vol = drums(it, next == DjGenre.mine.id, was == DjGenre.mine.id)) }; remix = next; if (next.isEmpty()) plainOf = studioId; remixLate = 0; remixNote = ""; touched()
    }

    /** With only your own tracks the drums and the bass of the song stay; a genre brings its own. */
    private fun drums(s: DjStudio, mine: Boolean, was: Boolean) = List(DjTrack.N) { t -> val v = s.volume(t); if (t != DjTrack.RECORD && t != DjTrack.LOW || mine == was) v else if (mine && v == 0f) DjStudio.EVEN else if (!mine && v == DjStudio.EVEN) 0f else v }

    /** The song as a whole mix in one of the [DjStyles]. */
    fun styled(x: DjStyles.Style) {
        if (!DjStems.ready) { DjStems.fetch(ctx); remixNote = "Getting the voice model first (40 MB)…"; return }
        change { DjStyles.take(it, x) }; if (remix != x.genre) { remix = x.genre; remixLate = 0; remixNote = "" }; touched()
    }

    // ---- what the song's own tracks look like ----

    /** How loud each part of the song on now is over time, for the studio. [shapes] counts what was added. */
    var shape by mutableStateOf<DjShape?>(null); private set
    var shapes by mutableIntStateOf(0); private set
    private suspend fun shaper() {
        var saved = 0
        while (active) {
            delay(250); if (!atWork || engine.progress >= 0) continue
            val c = current(); val t = tracks[c] ?: continue; val d = engine.decks[c]; val p = d.pcm ?: continue; val n = DjShape.size(p.total); val f = File(ctx.cacheDir, "shapes/${t.id}")
            var s = shape
            if (s == null || s.id != t.id || s.n != n) { s = withContext(Dispatchers.IO) { DjShape.read(f, t.id, n) } ?: DjShape(t.id, n); saved = 0; shape = s; shapes++ }
            val x = four
            if (x != null && fourOf == t.id) { if (!s.four) { withContext(Dispatchers.Default) { DjShape.hear(s, x) }; shapes++; withContext(Dispatchers.IO) { runCatching { s.save(f) } } }; continue }
            // The four parts will say it better; until then the stretches from here on, when nothing else needs the voice model.
            if (s.whole || !DjStems.ready || taking?.isActive == true) continue
            val st = DjStems.STEP; val u = st / DjShape.UNIT; val here = (d.sec * DjEngine.RATE / st).toInt(); val y = d.layer
            if (remix.isNotEmpty() && !paused && (here..here + 2).any { it.toLong() * st < p.total && y?.has(it) != true }) continue
            val many = ((p.total + st - 1) / st).toInt(); val k = (0 until many).map { (it + here).mod(many) }.firstOrNull { k -> s.v[0].getOrElse(k * u) { 0f } < 0 && p.ready >= min(p.total, (k + 1L) * st + 40000) } ?: continue
            val v = DjStems.voice(ctx, k.toLong() * st) { at, z, m -> p.read(at, z, m) }; if (v == null) { delay(2000); continue }
            withContext(Dispatchers.Default) { val z = FloatArray(st * 2); val b = FloatArray(8192); var q = 0; while (q < st) { val m = min(4096, st - q); p.read(k.toLong() * st + q, b, m); b.copyInto(z, q * 2, 0, m * 2); q += m }; DjShape.hear(s, k.toLong() * st, z, v) }
            shapes++; if (s.whole || ++saved % 6 == 0) withContext(Dispatchers.IO) { runCatching { s.save(f) } }
        }
    }

    // ---- the remix studio ----

    /** What was made of the remix of the song on now: volumes, parts, beats. */
    var studio by mutableStateOf(DjStudio()); private set
    /** The studio is open. */
    var atWork by mutableStateOf(false)
    private var studioId = 0L; private val before = mutableStateListOf<DjStudio>(); private var changed = 0L; private var what = ""
    private val edits = Channel<Unit>(Channel.CONFLATED); private val writing = Mutex()
    private fun paper(id: Long) = "remix-$id.json"
    /** Changes something in the studio. Moves of one slider ([of]) are one step to undo. */
    fun change(of: String = "", f: (DjStudio) -> DjStudio) { val s = if (atWork) desk else studio; val n = f(s); if (n == s) return; val t = SystemClock.elapsedRealtime(); if (of.isEmpty() || of != what || t - changed > 1500) { before += studio; if (before.size > 40) before.removeAt(0) }; what = of; changed = t; studio = n
        // What is done to a song that plays as it is has to be heard too.
        if (atWork && remix.isEmpty() && studioId != 0L) begin(); edits.trySend(Unit) }
    /** The studio as it is worked on: as long as nothing was chosen the song has all its own tracks. */
    val desk get() = studio.let { s -> if (remix.isEmpty() && s.base.isEmpty()) s.copy(base = DjGenre.mine.id, vol = drums(s, true, false)) else s }
    private fun begin() { if (!DjStems.ready) { DjStems.fetch(ctx); remixNote = "Getting the voice model first (40 MB)…"; return }; remix = studio.base.ifEmpty { DjGenre.mine.id }; remixLate = 0; remixNote = "" }
    private var plainOf = 0L
    /** Opens the studio. What was made of this song before is there again, unless the original was chosen since. */
    var sinceWork by mutableStateOf(0); private set
    fun work() { atWork = true; sinceWork++; if (remix.isEmpty() && studioId != 0L && plainOf != studioId && studio.touched && studio.base.isNotEmpty()) { begin(); edits.trySend(Unit) } }
    val canUndo get() = before.isNotEmpty()
    fun undo() { val s = before.removeLastOrNull() ?: return; what = ""; studio = s; if (remix.isNotEmpty()) remix = s.base; if (remix.isEmpty()) remixNote = ""; edits.trySend(Unit) }
    /** The part that begins with [bar] as genre [id]; "" = as the record has it. */
    fun partAs(bar: Int, id: String) {
        if (remix.isEmpty()) { if (id.isEmpty()) return; if (!DjStems.ready) { remixAs("own"); return }; change { DjStudio.own(it, bar, id).copy(vol = drums(it, false, it.base == DjGenre.mine.id)) }; remix = "own"; remixLate = 0; remixNote = ""; touched() }
        else change { it.copy(genre = it.genre + (bar to id)) }
    }

    // ---- the timeline ----

    /** What was copied on the timeline, and plugins that were copied. */
    var clip by mutableStateOf<DjClipboard?>(null); var chainClip by mutableStateOf<List<DjFx>?>(null)
    /** The plugins of a stretch, else those of its track. */
    fun chain(row: Int, a: Int, z: Int): List<DjFx> { val (t, k) = DjEdits.key(studio, row) ?: return emptyList(); return DjEdits.pieces(studio.edits, t, k, a, z).first().fx ?: if (row >= DjEdits.LANE) chain(-1, row - DjEdits.LANE) else chain(t) }

    // ---- plugins on the tracks ----

    /** The plugins of track [t]; [lane] = of the added track with that number instead. */
    fun chain(t: Int, lane: Int = -1): List<DjFx> = if (lane >= 0) studio.lanes.getOrNull(lane)?.fx.orEmpty() else studio.fx[t].orEmpty()
    fun chain(t: Int, lane: Int, of: String = "", f: (List<DjFx>) -> List<DjFx>) = change(of) { s -> if (lane >= 0) s.copy(lanes = s.lanes.mapIndexed { k, l -> if (k == lane) l.copy(fx = f(l.fx)) else l }) else s.copy(fx = f(s.fx[t].orEmpty()).let { if (it.isEmpty()) s.fx - t else s.fx + (t to it) }) }
    /** What suits a track: a voice, a beat, or music. */
    fun fits(t: Int, lane: Int): Int { val l = studio.lanes.getOrNull(lane); return if (l != null) { if (l.take != null || l.pad?.kind == DjPad.VOICE || l.pad == null && DjLoops.all.firstOrNull { it.id == l.loop }?.sung == true) DjPlugs.VOICE else if (l.pad?.kind == DjPad.MUSIC || l.pad?.kind == DjPad.ALL) DjPlugs.MUSIC else DjPlugs.BEAT } else when (t) { DjTrack.VOICE -> DjPlugs.VOICE; DjTrack.TUNE, DjTrack.KEYS -> DjPlugs.MUSIC; else -> DjPlugs.BEAT } }
    var checking by mutableStateOf(false); private set
    /** Listens to a track as it is without plugins and says what it needs. */
    fun check(t: Int, lane: Int, done: (DjCheck.Found) -> Unit) {
        if (checking) return; checking = true; val d = engine.decks[current()]; val i = d.info; val l = studio.lanes.getOrNull(lane); val x = four; val kind = fits(t, lane)
        scope.launch { try {
            val r = withContext(Dispatchers.Default) {
                val sound: FloatArray? = if (i == null) null else if (l?.take != null) DjTakes.read(l.take, (l.take.sec * 48000).toLong(), min(30.0, l.take.long).times(48000).toInt()) else if (l != null) lane(l.copy(fx = emptyList()), 1.0, i)?.let { s -> FloatArray(s.x.size) { k -> s.x[k] / 32767f * s.gain } }
                else if (x != null && DjTrack.song(t)) { val part = when (t) { DjTrack.VOICE -> DjSplitter.VOICE; DjTrack.TUNE -> DjSplitter.REST; DjTrack.LOW -> DjSplitter.BASS; else -> DjSplitter.DRUMS }; val n = min(x.frames, 30 * 48000); val from = if (t == DjTrack.VOICE) loudest(x, n) else ((i.hook * 48000).toLong()).coerceIn(0, (x.frames - n).toLong()); x.read(part, from, n).let { s -> FloatArray(s.size) { k -> s[k] / 32767f } } } else null
                if (sound == null) null else DjCheck.look(sound, kind, i!!.key)
            }
            done(r ?: DjCheck.Found(emptyList(), listOf(if (DjTrack.song(t)) "The song has to be taken apart first." else "Nothing to listen to yet.")))
        } finally { checking = false } }
    }
    private fun loudest(x: DjParts, n: Int): Long { val w = n / 1024; var s = 0f; var top = -1f; var best = 0; for (k in x.loud.indices) { s += x.loud[k]; if (k >= w) s -= x.loud[k - w]; if (k >= w - 1 && s > top) { top = s; best = k - w + 1 } }; return best * 1024L }

    // ---- in time ----

    const val SONG = -1; const val NEW = -2
    /** One track against the song's drums: [late] in milliseconds, null = can't be told and [why]. [moved]: by hand. */
    class Timing(val name: String, val lane: Int, val fold: FloatArray?, val late: Float?, val why: String, val moved: Float)
    internal suspend fun timing(c: Int, i: DjInfo): List<Timing> = withContext(Dispatchers.Default) {
        val d = engine.decks[c]; val s = studio; val rate = i.rateAt(d.sec); val ms = { b: Double -> (b / rate * 1000).toFloat() }; val out = ArrayList<Timing>(); val x = four
        // The song's own drums over sixteen bars around here.
        val q0 = max(i.bar, i.bar + Math.floorDiv(d.beat.toInt() - i.bar, 4) * 4 - 16); val a = i.secAt(q0.toDouble()); val n = ((i.secAt(q0 + 64.0) - a) * DjEngine.RATE).toInt().coerceIn(48000, 48000 * 45); val at = (a * DjEngine.RATE).toLong()
        val z = if (x != null) x.read(DjSplitter.DRUMS, at, n).let { r -> FloatArray(r.size) { r[it] / 32767f } } else FloatArray(n * 2).also { y -> val b = FloatArray(8192); var k = 0; val p = d.pcm; while (p != null && k < n) { val m = min(4096, n - k); p.read(at + k, b, m); b.copyInto(y, k * 2, 0, m * 2); k += m } }
        val song = DjHits.fold(DjHits.of(z)) { t -> i.beatAt(a + t) - q0 }
        // Against the beat lines themselves: a stroke on every half beat, the whole ones harder.
        fun lines(at: List<Pair<Double, Float>>): FloatArray { val f = FloatArray(song.size); for ((b, g) in at) { val k = b.mod(4.0) / 4 * f.size; for (j in -4..4) f[Math.floorMod(Math.round(k).toInt() + j, f.size)] += g * kotlin.math.exp(-((Math.round(k) + j - k) / 1.6).let { it * it }).toFloat() }; val m = f.average().toFloat(); var e = 1e-9f; for (k in f.indices) { f[k] -= m; e += f[k] * f[k] }; e = kotlin.math.sqrt(e); for (k in f.indices) f[k] /= e; return f }
        val g = lines((0..7).map { it / 2.0 to (if (it % 2 == 0) 1f else 0.4f) }); val (l0, k0) = DjHits.late(g, song); out += Timing("The song's drums", SONG, song, if (k0 > 0.22f) ms(l0) else null, "No clear drums here", 0f)
        val w = d.layer?.score; if (w != null) { val b = lines((0 until w.size).mapNotNull { w.get(it) }.filter { it.track in DjTrack.KICK..DjTrack.PERC && it.hit != null }.let { l -> val near = l.filter { it.beat >= q0 && it.beat < q0 + 64 }; near.ifEmpty { l.take(400) } }.map { (it.beat - i.bar + s.late / 1000 * rate) to (it.l + it.r) })
            if (b.any { it != 0f }) { val (l, k) = DjHits.late(song, b); out += Timing("The new beat", NEW, b, if (k > 0.2f) ms(l) else null, "Another rhythm", s.late) } }
        val pace = w?.places?.firstOrNull { !it.plain }?.fit?.tempo ?: 1.0
        for ((k, l) in s.lanes.withIndex()) { if (l.take != null) { out += Timing(laneName(l), k, null, null, "Move it by ear", l.late); continue }
            val p = withContext(Dispatchers.Main) { lane(l.copy(fx = emptyList()), pace, i) }; if (p == null || p.rate <= 0) { out += Timing(laneName(l), k, null, null, "Not ready", l.late); continue }
            val f = DjHits.fold(DjHits.of(FloatArray(p.x.size) { p.x[it] / 32767f })) { t -> (p.b0 + t * p.rate) / p.per + l.late / 1000 * rate }; val (b, like) = DjHits.late(song, f); out += Timing(laneName(l), k, f, if (like > 0.2f) ms(b) else null, if (l.pad?.kind == DjPad.VOICE) "Move it by ear" else "Another rhythm", l.late) }
        out
    }

    // ---- your own voice ----

    var takeNote by mutableStateOf("")
    fun record() {
        if (DjTakes.level != null) { DjTakes.stop(); return }
        val c = current(); val t = tracks[c] ?: return; val d = engine.decks[c]; val i = d.info ?: return; if (!playing[c]) play(c); takeNote = ""
        DjTakes.start({ d.sec - lag * d.speed }, 0.0) { r, why -> main.post { dbg("recorded: ${r?.sec} ${r?.long} $why"); if (r == null) takeNote = why else if (tracks[current()]?.id == t.id && studio.lanes.size < DjStudio.LANES) {
            val a = floor((i.beatAt(r.sec) - i.bar) / 4).toInt(); val z = floor((i.beatAt(r.sec + r.long) - i.bar) / 4).toInt(); change { it.copy(lanes = it.lanes + DjLane("", (a..z).toSet(), take = r, fx = DjPlugs.chains[0].l)) }; if (remix.isEmpty()) remixAs(DjGenre.mine.id) } } }
    }

    /** One stroke of a sound, to hear it. */
    fun knock(name: String) { val s = struck.getOrPut(name) { val h = DjKit.get(name) ?: return; DjPadSound(ShortArray(h.n * 2) { h.x[it / 2 * h.ch + (if (h.ch > 1) it % 2 else 0)].toInt().coerceIn(-32767, 32767).toShort() }, 0.0, 0.0, 1, false, DjPad.ONCE, false, h.trim * 0.5f) }; padsOn(); engine.post { engine.pads.strike(s) } }
    private val struck = HashMap<String, DjPadSound>()
    /** The beat of the song that is heard this moment, from its first bar on: the sound in the phone's output is still to come. */
    fun heardBeat(): Double { val d = engine.decks[current()]; val i = d.info ?: return 0.0; return i.beatAt(max(0.0, d.sec - lag * d.speed)) - i.bar }
    /** What the last score was written for: from which bar on, and what plays until then. */
    private class Draft(val layer: DjLayer, val name: String, val from: Int, val prior: DjScore?) { var whole = false; var made: DjStudio? = null }
    private var draft: Draft? = null
    /** Whether the remix is written for the whole song now: once it was reached, in the studio at once, and in a loop that ends before it. */
    private fun begun(d: DjDeck, i: DjInfo, q: Draft, bar: Int) = bar > q.from || atWork || d.loopOn && i.bar + q.from * 4.0 >= i.beatAt(d.loopOut) - 0.01
    private suspend fun compose(d: DjDeck, y: DjLayer, i: DjInfo, w: String): DjScore? = writing.withLock {
        val q = draft?.takeIf { it.layer === y && it.name == w } ?: return@withLock null; val s = studio; val bar = y.barAt(d.beat); val whole = q.whole || begun(d, i, q, bar)
        val z = withContext(Dispatchers.Default) { DjScore.write(i, if (whole) 0 else q.from, DjGenre.of(w), if (whole) null else q.prior, s, w == "own") }
        if (remix != w || draft !== q) return@withLock null; q.whole = whole; q.made = s; engine.post { if (d.layer === y) d.rewrite(z) }; z
    }
    private val loops = HashMap<String, DjPadSound>(); private var loopsOf = 0L; private var hostDrums: Pair<DjInfo, FloatArray>? = null
    /** Recordings and other tracks with their plugins, as the layer wants them. */
    private var fourOf = 0L; private var fourPlace = DjPlace(); private var lives = emptyMap<Int, DjMixer.Live>()
    /** What the song on now is taken apart into, once it is; null = not yet. */
    var four by mutableStateOf<DjParts?>(null); private set
    private var taking: Job? = null
    /** Takes the song on now apart into four, when that is wanted and possible. */
    private fun takeApart(t: Track, p: DjPcm) {
        if (fourOf != t.id) { fourOf = t.id; four = null; taking?.cancel(); taking = null }
        if (four != null) return
        if (DjFour.has(ctx, t)) { if (taking?.isActive == true) return; taking = scope.launch { val x = withContext(Dispatchers.IO) { DjFour.of(ctx, t) } ?: return@launch; val pl = withContext(Dispatchers.Default) { DjPlace(known[t.id]?.key ?: -1, x.loud.sortedArray().let { it[it.size * 9 / 10] }.coerceAtLeast(0.01f), pitch(x)) }; if (fourOf == t.id) { fourPlace = pl; four = x; edits.trySend(Unit) } }; return }
        if (!DjFour.ready || !DjFour.wanted || taking?.isActive == true || p.ready < p.total || broken4 == t.id) return
        taking = scope.launch { val ok = DjFour.song(ctx, t, p.total, { at, x, n -> p.read(at, x, n) }) { active && engine.decks.any { it.pcm === p } && (remix.isNotEmpty() || atWork || DjFour.part > 0.3f) }; if (!ok && fourOf == t.id && (remix.isNotEmpty() || atWork)) broken4 = t.id }
    }
    private var broken4 = 0L
    fun apartAgain() { broken4 = 0L; DjFour.forgive() }
    /** How far the singer's own tuning is from the usual one: from the loudest half minute. */
    private fun pitch(x: DjParts): Float { val w = 30 * 48000 / 1024; if (x.loud.size < w) return 0f; var best = 0; var top = 0f; var s = 0f; for (k in x.loud.indices) { s += x.loud[k]; if (k >= w) s -= x.loud[k - w]; if (k >= w && s > top) { top = s; best = k - w } }
        val v = x.read(DjSplitter.VOICE, best * 1024L, 30 * 48000); return DjTuner.tuning(DjTuner.notes(FloatArray(v.size) { v[it] / 32767f })) }
    private fun gear(): DjLayer.Kit? { val x = four ?: return null; val s = studio; return DjLayer.Kit(x, s.fx, fourPlace, s.lanes.mapNotNull { l -> l.take?.let { it.copy(sec = it.sec + l.late / 1000) to l.fx } }, DjTakes::read, s.edits) }
    /** The sound of a lane: made for every tempo the remix goes at, with its plugins on. */
    private suspend fun lane(l: DjLane, t: Double, i: DjInfo): DjPadSound? {
        val fx = l.fx.filter { it.on }; val name = "${l.loop} ${l.pad} ${(t * 1000).toInt()}"; val whole = "$name $fx"; loops[whole]?.let { return it }
        val base = loops[name] ?: withContext(Dispatchers.Default) { val rate = i.rateAt(i.durSec / 2.0) * t; val h = hostDrums?.takeIf { it.first === i }?.second
            runCatching { val p = l.pad; val s = if (p != null && !p.built) DjBoard.laneRaw(p.id)?.let { DjPadMaker.sound(p, it, i, rate, -10f, h) } else (p ?: DjLoops.all.firstOrNull { it.id == l.loop }?.let { DjBoard.beat(it) })?.let { DjPadMaker.beat(it, i, rate, -10f, h) }; s?.also { it.per = if (it.rate > 0) DjPeaks.per(it.rate, rate) else 1.0 } }.onFailure { dbg("track ${l.loop}: $it") }.getOrNull() }?.also { loops[name] = it } ?: return null
        if (fx.isEmpty()) return base
        return withContext(Dispatchers.Default) { val x = FloatArray(base.x.size) { base.x[it] / 32767f * base.gain }; val beats = if (base.round) base.beats / base.per else base.frames * base.rate / DjEngine.RATE / base.per; val w = DjPlace(i.key, DjPlugs.level(x)); val y = if (base.round) DjPlugs.round(fx, w, x, beats) else DjPlugs.once(fx, w, x, beats)
            var top = 1f; for (v in y) top = max(top, abs(v)); DjPadSound(ShortArray(y.size) { (y[it] / top * 32767).toInt().toShort() }, base.rate, base.b0, base.beats, base.round, base.play, base.along, top, base.deep).also { it.per = base.per } }.also { if (loops.size > 60) loops.clear(); loops[whole] = it }
    }
    /** Brings what is changed in the studio to the sound at once. */
    private suspend fun studioWork() {
        for (e in edits) {
            val d = engine.decks[current()]; val i = d.info; val s = studio; val id = studioId
            if (id != 0L) scope.launch { delay(900); if (studio === s && studioId == id) withContext(Dispatchers.IO) { if (s.touched && s.base.isNotEmpty()) Store.save(paper(id), s) else Store.file(paper(id)).delete() } }
            val y = d.layer; if (i == null || y == null || remix.isEmpty()) continue
            if (loopsOf != id) { loops.clear(); loopsOf = id }
            val q = draft; if (q != null && q.layer === y && q.name == remix && q.made != null && !s.plays(q.made)) compose(d, y, i, remix)
            // A beat that was added is made once for every tempo the remix goes at.
            val paces = (y.score?.places?.map { it.fit.tempo } ?: emptyList()).plus(1.0).distinct(); val much = 10f.pow((i.lufs + 11) / 20)
            if (s.lanes.any { it.take == null } && hostDrums?.first !== i) d.pcm?.let { p -> hostDrums = withContext(Dispatchers.IO) { runCatching { i to DjPeaks.drums(i, d.beat.toInt()) { at, x, n -> p.read(at, x, n) } }.getOrNull() }; loops.clear() }
            val lanes = s.lanes.filter { it.take == null }.map { l -> DjMixer.Lane(DjMixer.lane(s, l) * much, BooleanArray(y.bars) { it in l.on }, paces.mapNotNull { lane(l, it, i) }, l.late / 1000.0) }
            val takes = s.lanes.filter { it.take != null }.map { l -> DjMixer.Take(l.take!!.id, DjMixer.lane(s, l), BooleanArray(y.bars) { it in l.on }, DjMixer.cuts(s.edits, DjEdit.TAKE, l.take.id, y.bars)) }
            // A chain that did not change goes on ringing.
            lives = (s.fx + DjEdits.buses(s).map { (k, n) -> n to k.second }).filter { (t, l) -> !DjTrack.song(t) && l.any { it.on } }.mapValues { (t, l) -> lives[t]?.takeIf { it.l == l } ?: DjMixer.Live(l, DjPlace(i.key, 0.2f)) }
            val m = DjMixer(s, y.bars, lanes, takes, lives); engine.post { if (d.layer === y) d.blend(m) }; delay(25)
        }
    }

    /** Takes the song that plays apart a little ahead of it, and writes the remix for it. */
    private suspend fun remixer() {
        var wrote = ""; var pre: Pair<Int, FloatArray>? = null; var picked = true; var since = 0L; var own = false
        while (active) {
            delay(150); val c = current(); val d = engine.decks[c]; val t = tracks[c] ?: continue; val i = d.info ?: continue; val p = d.pcm ?: continue; val s = AppState.settings.value
            if (engine.progress >= 0) continue
            if (remix.isNotEmpty() || atWork) takeApart(t, p)
            if (remixOf != t.id) { gridOf(t.id); remixOf = t.id; wrote = ""; pre = null; remix = ""; remixNote = ""; sinceRemix++; draft = null; studioId = 0L; before.clear(); studio = withContext(Dispatchers.IO) { DjEdits.modern(Store.load(paper(t.id), DjStudio())) }; studioId = t.id; if (clip?.song != t.id) clip = null; if (atWork) work(); picked = false; own = false; since = SystemClock.elapsedRealtime() }
            // Automix picks a remix only when it knows how long this song still plays, and that is long enough for one.
            val left = plan?.let { (it.startA - d.sec) / d.speed.coerceAtLeast(0.3) }
            if (!picked && (left != null || SystemClock.elapsedRealtime() - since > 8000)) { picked = true
                if (remix.isEmpty() && auto && DjStems.ready && i.sure && s.djSelf > 0 && sinceRemix >= (if (s.djSelf == 1) 3 else 1)) {
                    if (left != null && left < 40) dbg("no remix: only ${"%.0f".format(left)} s to the next mix")
                    else { sinceRemix = 0; remixLate = 4; own = true; remix = studio.base.takeIf { it.isNotEmpty() && studio.touched } ?: s.djRemixAs.let { if (it == "auto") DjGenre.fitting(i).take(3).random().id else it }; if (studio.base != remix) studio = studio.copy(base = remix) } } }
            val y0 = d.layer; val bar = Math.floorDiv(floor(d.beat).toInt() - i.bar, 4)
            if (remix.isEmpty()) { val z = y0?.score; if (z != null && z.until > bar + 1) { engine.post { z.until = bar + 1; d.fresh() }; dbg("remix ends") }; wrote = ""
                if (z != null && bar > z.until + 3 && abs(d.tempo - 1) < 1e-3 && !y0.ringing) { engine.post { if (d.layer === y0) d.wear(null) }; pre = null }; continue }
            if (!i.sure) { remixNote = "This song has no steady beat to build on"; remix = ""; continue }
            val y = y0?.takeIf { it.info === i } ?: DjLayer(i).also { n -> engine.post { if (d.info === i) d.wear(n) } }; if (y0 !== y) { wrote = ""; pre = null; draft = null; edits.trySend(Unit); delay(60); continue }
            val st = DjStems.STEP; val here = Math.floorDiv((d.sec * DjEngine.RATE).toLong(), st.toLong()).toInt().coerceAtLeast(0)
            // What a loop goes back to stays ready.
            val back = if (d.loopOn) (d.loopIn * DjEngine.RATE / st).toInt().let { listOf(it, it + 1) } else emptyList(); val keep = (here - 1..here + 3) + back
            y.settle(bar, keep, atWork || d.loopOn)
            val kit = gear()
            if (kit != null) {
                // From the four parts: what is missing, and what was made with other plugins; the stretch that is heard first.
                val k = (listOf(here, here + 1) + back + listOf(here + 2, here - 1)).firstOrNull { it >= 0 && it.toLong() * st < p.total && y.made(it) != kit.name }
                if (k != null) { val t0 = System.nanoTime(); withContext(Dispatchers.Default) { y.take(k, kit) }; if (k <= here + 1) engine.post { if (d.layer === y) d.fresh() }; y.settle(bar, keep, atWork || d.loopOn); val ms = (System.nanoTime() - t0) / 1_000_000; if (ms > 400) dbg("remix: stretch $k from its parts in $ms ms") }
            }
            val j = if (kit != null) null else ((here..here + 2) + back).firstOrNull { it >= 0 && !y.has(it) && it.toLong() * st < p.total }
            if (j != null && (!paused || atWork)) {
                if (p.ready < min(p.total, (j + 1L) * st + 40000)) continue
                val read = { at: Long, x: FloatArray, n: Int -> p.read(at, x, n) }; val v = DjStems.voice(ctx, j.toLong() * st, read) ?: continue; d.stem?.put(j, v)
                withContext(Dispatchers.Default) { val t0 = System.nanoTime(); val x = FloatArray(st * 2); val b = FloatArray(8192); var k = 0; while (k < st) { val m = min(4096, st - k); p.read(j.toLong() * st + k, b, m); b.copyInto(x, k * 2, 0, m * 2); k += m }
                    y.take(j, x, v, pre?.takeIf { it.first == j - 1 }?.second); pre = j to x.copyOfRange((st - DjLayer.LEAD * 2) * 2, st * 2); if (y.score == null || (System.nanoTime() - t0) > 2_000_000_000L) dbg("remix: stretch $j in ${(System.nanoTime() - t0) / 1_000_000} ms") }
                y.settle(bar, keep, atWork || d.loopOn)
            }
            // What is wanted can change at any moment while this works; what it began with is what it writes, or nothing.
            val w = remix; if (w.isEmpty()) continue
            if (wrote != w) {
                // It starts with a part of the song if one is near, else with the next four bars that are ready.
                val parts = withContext(Dispatchers.Default) { DjScore.pieces(i) }; val now = Math.floorDiv(floor(d.beat).toInt() - i.bar, 4); val a = now + 2; fun can(b: Int) = y.ready(b) && y.ready(b + 1)
                val from = (a..a + 6 + remixLate).firstOrNull { b -> b >= now + remixLate && parts.any { it.from == b && it.part != DjSection.REST } } ?: (a..a + 6 + remixLate).firstOrNull { b -> b >= now + remixLate && parts.any { it.from <= b && it.to > b && (b - it.from) % 4 == 0 } }.let { b -> if (!atWork) b else (now + 1..now + 9).firstOrNull { can(it) } ?: b ?: a.takeIf { it < y.bars - 1 } }
                if (from == null) { if (a > y.bars - 12) { remixNote = "Too close to the end of the song"; remix = "" }; continue }
                // Four bars of it have to be heard before the next song comes, else it isn't worth it.
                if (!atWork && plan?.let { i.secAt(i.bar + (from + 6) * 4.0) > it.startA } == true) { dbg("no remix: the next mix comes first"); remix = ""; if (own) sinceRemix = 9 else remixNote = "The next song comes before the remix could start"; continue }
                if (!can(from)) { remixNote = if (y0.score == null) "Taking the song apart…" else "Changing at the next part…"; continue }
                draft = Draft(y, w, from, y.score?.takeIf { it.until > now + 1 }); val z = compose(d, y, i, w) ?: continue; wrote = w; remixNote = ""; remixLate = 0; edits.trySend(Unit)
                dbg("remix as $w from ${"%.1f".format(i.secAt(i.bar + from * 4.0))} s (now ${"%.1f".format(d.sec)}): " + z.places.joinToString { "${"%.0f".format(i.secAt(i.bar + it.s.from * 4.0))} ${DjSection.names[it.s.part]} ${if (it.plain) "original" else it.genre.id} ${"%.0f".format(i.bpm * it.fit.tempo * it.fit.per)}" })
            }
            // Once it has begun it is written for the whole song, so that going back in the song stays in the remix.
            else if (draft?.let { it.layer === y && !it.whole && begun(d, i, it, bar) } == true) compose(d, y, i, w)
        }
        remix = ""; remixOf = 0L
    }
    /** Where the beats come from: files that belong to the app. */
    private fun beats() {
        DjKit.open = { n -> runCatching { ctx.assets.open("beats/$n") }.getOrNull() }
        DjKit.loop = { n -> runCatching { ctx.assets.openFd("beats/$n.ogg").use { f ->
            val e = MediaExtractor(); e.setDataSource(f.fileDescriptor, f.startOffset, f.length); val fmt = e.getTrackFormat(0); e.selectTrack(0); val m = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!); val out = java.io.ByteArrayOutputStream(1 shl 21)
            try { m.configure(fmt, null, null, 0); m.start(); val bi = MediaCodec.BufferInfo(); var fed = false; var end = false
                while (!end) { if (!fed) { val k = m.dequeueInputBuffer(5000); if (k >= 0) { val n2 = e.readSampleData(m.getInputBuffer(k)!!, 0); if (n2 < 0) { m.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { m.queueInputBuffer(k, 0, n2, e.sampleTime, 0); e.advance() } } }
                    val k = m.dequeueOutputBuffer(bi, 5000); if (k >= 0) { if (bi.size > 0) { val b = m.getOutputBuffer(k)!!; val y = ByteArray(bi.size); b.position(bi.offset); b.get(y); out.write(y) }; m.releaseOutputBuffer(k, false); if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) end = true } } } finally { runCatching { m.stop() }; m.release(); e.release() }
            val s = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); FloatArray(s.remaining()) { s.get(it) / 32768f } } }.onFailure { dbg("beat $n: $it") }.getOrNull() }
    }
    /** A Peak button goes down: 0 = auto, 1 = their vocals, 2 = their music. */
    fun peakDown(way: Int) { val p = peak ?: return; if (!peakReady || p.host != tracks[current()]?.id) return; touched(); engine.peakOn(p.voice, p.music, current(), way); dbg("peak down ${listOf("auto", "vocals", "music")[way]}") }
    fun peakTurn(way: Int) { engine.peakTurn(way) }
    fun peakUp(tap: Boolean = false) { engine.peakOff(tap); if (tap) scope.launch { delay(9000); dbg("tapped: ${engine.peakTold}") } else dbg("peak up: ${engine.peakTold}") }

    private fun smart() = AppState.settings.value.let { it.djSmart || it.djArc > 0 }

    private suspend fun choose(after: Track?, deck: Int, not: Long = 0): Track? {
        refill()
        upcoming = upcoming.filter { it.id !in broken }
        val a = after?.let { info(it) }
        val first = upcoming.firstOrNull() ?: return null
        if (first.id == pinned || !smart() || a == null) { if (first.id == pinned) pinnedBefore = pinned; pinned = 0; return first }
        val left = { val d = engine.decks[deck]; (a.end - d.sec) }
        note = "Reading the next songs…"
        for (t in upcoming.take(24)) {
            // Enough to choose from, or no time left.
            if ((hurry || left() < 75) && known[t.id] == null) continue
            if (known[t.id] == null && t.id !in broken) { if (upcoming.count { known[it.id] != null } >= 14) break; if (info(t) == null) broken += t.id }
        }
        note = ""
        // The list already stands in the best order for this song.
        if (not == 0L && routed == after.id) upcoming.firstOrNull { it.id in steps && it.id !in broken }?.let { return it }
        // Every song that has been read can be next, not only the first few of the list.
        val score = scorer(after, a)
        return (best(upcoming, after, a, score, if (upcoming.size > 1) not else 0L) ?: upcoming.firstOrNull { it.id !in broken })?.also { t ->
            val b = known[t.id]; if (b != null) dbg("chose ${b.bpm.toInt()} BPM ${b.camelot} energy ${"%.2f".format(b.energy)} after ${a.bpm.toInt()} ${a.camelot} ${"%.2f".format(a.energy)}, feel ${"%.2f".format(DjSound.distance(a.sound, b.sound))}, tags ${"%.2f".format(tags(after, t))}, score ${"%.2f".format(score(0, t))} = ${match(deck, t)}%${if (AppState.settings.value.djArc > 0) ", ${DjArc.stages[DjArc.stage(arcAt())].name}" else ""}${if (DjPlan.lifts(a.key, b.key)) ", key lift" else ""}; ${known.size} known")
        }
    }

    /** While the next song is still being got ready, a song that comes to its end goes round its last full bars instead of running out. */
    private suspend fun <T> holding(cur: Int, work: suspend () -> T): T = kotlinx.coroutines.coroutineScope {
        val guard = launch { while (true) { delay(60); hold(cur) } }
        try { work() } finally { guard.cancel() }
    }
    private var held = false; private var readThen = 0
    private fun hold(cur: Int) {
        val d = engine.decks[cur]; val i = d.info ?: return
        if (held || !i.sure || !d.playing || d.loopOn || d.slipping || engine.mix != null) return
        val last = i.beatAt(i.end.toDouble()); val beat = i.beatAt(d.sec)
        val from = min(i.nearestBar(i.outroStart.toDouble()) - 8, Math.floor(last - 28).toInt().let { it - Math.floorMod(it - i.bar, 4) })
        if (beat < from) return
        var a = max(from, Math.floor(beat).toInt().let { it - Math.floorMod(it - i.bar, 4) }); if (a + 8 < beat) a += 4
        if (a + 12 > last) return
        held = true; note = "Holding the ending until the next song is ready…"
        engine.post { d.loopIn = i.secAt(a.toDouble()); d.loopOut = i.secAt(a + 8.0); d.loopOn = true }
        dbg("holding ${"%.1f".format(i.secAt(a.toDouble()))}–${"%.1f".format(i.secAt(a + 8.0))} s of ${"%.1f".format(i.end)}")
    }

    private suspend fun run() {
        var cur = engine.decks.firstOrNull { it.playing }?.id ?: -1
        var entered = 0.0; var not = 0L
        if (cur < 0) {
            val here = carry?.let { id -> AppState.library.value.tracks.firstOrNull { it.id == id && mixable(it) } }; val at = carried; carry = null
            if (here != null) { upcoming = listOf(here) + upcoming.filter { it.id != here.id } }
            while (true) {
                // The first one sets the tone: one whose beat is certain, when the order is free.
                val t = (if (here != null && here.id !in broken) here else if (smart() && !ordered) upcoming.take(40).firstOrNull { known[it.id]?.sure == true } else null) ?: upcoming.firstOrNull() ?: run { error = "None of these songs can be opened on a deck."; stopAuto(); return }
                upcoming = upcoming.filter { it.id != t.id }; note = "Opening the first song…"
                if (loadAnd(0, t)) break
                broken += t.id
            }
            note = ""; cur = 0
            val d = engine.decks[0]; val i = known[tracks[0]!!.id]
            val s = AppState.settings.value
            entered = if (here?.id == tracks[0]?.id && at > 0 && (i == null || at < i.end - 45)) at else if (s.djPart && i != null) i.secAt(i.nearestBar(i.hook.toDouble()).toDouble()) else 0.0
            engine.post { engine.cross = 0f; d.jump(entered * DjEngine.RATE); d.playing = true }
            focus(); wake(); playing[0] = true; DjService.update(ctx)
        } else { engine.cross = cur.toFloat(); entered = engine.decks[cur].sec }
        while (auto) {
            val other = 1 - cur
            tracks[cur]?.let { past += it.id; val n = bare(it); if (titles.lastOrNull() != n) { titles += n; artists += it.artist.lowercase() } }
            val t = holding(cur) { choose(tracks[cur], cur, not) } ?: run { note = "No more songs to mix."; stopAuto(); return }
            not = 0L; upcoming = upcoming.filter { it.id != t.id }
            if (!holding(cur) { loadAnd(other, t) }) { broken += t.id; continue }
            val a = engine.decks[cur].info; val b = known[t.id]
            if (a == null || b == null) { broken += t.id; continue }
            byHand = t.id == pinnedBefore
            var soon = hurry || held; hurry = false
            if (held) { held = false; note = ""; engine.post { engine.decks[cur].loopOn = false } }
            fun schedule(place: DjSpot? = null) {
                val said = place?.link ?: (if (forWord == t.id && place == null && !soon) links(tracks[cur], t).firstOrNull { a.secAt(it.out.toDouble()) > engine.decks[cur].sec + 14 } else null) ?: if (place == null && !soon && DjPlan.fits(a, b)) wordFor(links(tracks[cur], t), a, engine.decks[cur].sec, entered) else null
                val p = if (said != null) DjPlan.word(a, b, said, engine.decks[cur].sec, taste()) else DjPlan.plan(a, b, engine.decks[cur].sec, taste(), entered, soon && place == null, place?.beat, at = place?.sec?.takeIf { place.beat == null })
                plan = p; engine.schedule(p, cur); even(p, cur)
                Dj.dbg("next: ${p.style} at ${"%.1f".format(p.startA)} s (now ${"%.1f".format(engine.decks[cur].sec)}) into ${"%.1f".format(p.into)} s, ${p.beats} beats${loops(p)}: ${p.why}")
            }
            schedule(); sortQueue()
            var again = false; var planned: DjStyle? = null
            while (true) {
                val c = commands.receive()
                if (c is Cmd.Mixed) { entered = plan?.into ?: 0.0; planned = plan?.style; break }
                if (c is Cmd.Ended && c.deck == cur && engine.progress < 0) {
                    // The song ran out before its mix: go straight on.
                    val at = cueStart(b); entered = at
                    engine.schedule(null, cur); engine.post { engine.cross = other.toFloat(); engine.decks[other].jump(at * DjEngine.RATE); engine.decks[other].playing = true }; break
                }
                if (engine.progress >= 0) continue
                if (c is Cmd.Replan && engine.decks[cur].loopOn) continue
                if (c is Cmd.Now) { soon = true; hurry = false; schedule() }
                if (c is Cmd.At && c.spot in spots) { soon = false; schedule(c.spot); byHand = true }
                if (c is Cmd.Replan) schedule()
                if (c is Cmd.Look) {
                    if (known.size != readThen) { readThen = known.size; sortQueue() }
                    // More songs have been read since: a clearly better one takes over while there is time.
                    val left = (plan?.startA ?: 0.0) - engine.decks[cur].sec; val from = tracks[cur]
                    if (byHand || soon || left < 45 || from == null || !smart() || pinned != 0L) continue
                    val plain = scorer(from, a); val here = engine.decks[cur].sec
                    val says = { x: Track -> known[x.id]?.let { DjPlan.fits(a, it) } == true && wordFor(links(from, x), a, here + 20, entered) != null }; val score = { n: Int, x: Track -> if (says(x)) plain(0, x) - WORDY else plain(n, x) }; val better = upcoming.withIndex().filter { known[it.value.id] != null && it.value.id !in broken }.minByOrNull { score(it.index, it.value) } ?: continue
                    if (score(better.index, better.value) + (if (says(better.value) && !says(t)) 0.02f else 0.3f) >= score(0, t)) continue; routed = 0
                    dbg("a better song turned up: ${better.value.title}${if (says(better.value)) ", it shares a word" else ""}"); engine.schedule(null, cur); upcoming = upcoming + t; again = true; break
                }
                if (c is Cmd.Other) { engine.schedule(null, cur); not = t.id; if (pinned == 0L) upcoming = upcoming + t; again = true; break }
            }
            plan = null
            if (again) continue
            planned?.let { styles += it }; lifted = if (DjPlan.lifts(a.key, b.key)) 0 else lifted + 1
            Dj.dbg("mixed into ${b.bpm} BPM, gaps $gaps")
            cur = other; hurry = false; refresh()
        }
    }

    // ---- sound out ----

    private val lock = Object()
    private var thread: Thread? = null
    @Volatile private var asleep = false

    /** Opens DJ mode's output; the normal player is stopped where it is and lets go of a USB DAC. */
    fun start() {
        if (active) return
        init(AppState.app)
        active = true; gaps = 0; DjSamples.prepare(); kotlin.concurrent.thread(isDaemon = true) { DjDrums.prepare() }; engine.kit = AppState.settings.value.djBeat
        // A song that is ready only after the output went to rest still has to reach its deck.
        engine.onPost = { if (asleep) wake() }
        if (Playback.isReady()) { if (Takeover.active) Takeover.stop(); Playback.player.pause(); Playback.player.stop() }
        scope.launch { scout() }; scope.launch { peaks() }; scope.launch { remixer() }; scope.launch { studioWork() }; scope.launch { shaper() }
        thread = Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO); sound() }, "dj-sound").apply { start() }
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    /** Ends the session: decks empty, output closed, your queue back in the player (paused). */
    fun close() {
        if (!active) return
        seeking?.cancel(); searched = null; wordy = emptyList(); DjEars.rest(); engine.peakOff(); peak = null; DjStems.rest(); DjFour.rest(); fourOf = 0L; four = null; DjTakes.stop()
        stopAuto(); active = false; spots = emptyList(); plan = null; wake()
        thread?.join(600); thread = null
        for (i in 0..1) { loadJobs[i]?.cancel(); turn[i]++; tracks[i] = null; loading[i] = -1f; engine.load(i, null, null, 0.0, 0f); cuePoint[i] = Double.NaN; playing[i] = false }
        engine.render(FloatArray(512), 256) // runs the unloads now that no one else does
        engine.paused = false; paused = false; engine.cross = 0f; engine.split = false
        runCatching { ctx.unregisterReceiver(noisy) }
        focusRequest?.let { (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it) }; focusRequest = null
        ctx.stopService(Intent(ctx, DjService::class.java))
        if (Playback.isReady() && Playback.player.mediaItemCount > 0) Playback.player.prepare()
    }

    private fun wake() { synchronized(lock) { asleep = false; lock.notifyAll() } }

    private fun sound() {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(DjEngine.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val least = AudioTrack.getMinBufferSize(DjEngine.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = runCatching { AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(max(least, DjEngine.RATE * 8 / 8)).build() }
            .getOrElse { main.post { error = "The phone did not open its sound output for DJ mode."; close() }; return }
        // Short enough for scratching (about 45 ms), longer by itself if the phone can't keep up. While Automix
        // plays and no hand is on a deck nothing needs the speed, so it keeps 100 ms: the phone is busy after a mix.
        var need = DjEngine.RATE * 45 / 1000; var asked = need; var under = 0
        t.setBufferSizeInFrames(need)
        val x = FloatArray(512 * 2); var written = 0L; var quiet = 0; var n = 0
        t.play()
        while (active) {
            engine.master = if (Dvc.on()) Dvc.gain() else 1f
            engine.render(x, 512)
            if (t.write(x, 0, x.size, AudioTrack.WRITE_BLOCKING) < 0) { dbg("output lost"); break }
            written += 512
            if (++n % 16 == 0) {
                lag = ((written - (t.playbackHeadPosition.toLong() and 0xffffffffL)).toDouble() / DjEngine.RATE).coerceIn(0.0, 0.5)
                val u = t.underrunCount
                if (u > under) { gaps += u - under; under = u; need = min(need + 960, t.bufferCapacityInFrames); Dj.dbg("output gap $u, buffer now $need frames") }
                val want = if (auto && engine.decks.none { it.held }) max(need, DjEngine.RATE / 10) else need
                if (want != asked) { asked = want; t.setBufferSizeInFrames(want) }
            }
            quiet = if (engine.paused || !engine.sampler.busy && !engine.pads.busy && engine.decks.all { it.silent && !it.held }) quiet + 1 else 0
            if (quiet > 300) {
                // Three seconds of nothing: let the phone rest until a deck moves again.
                t.pause(); t.flush(); written = 0; asleep = true
                synchronized(lock) { while (asleep && active) { if (engine.waiting || engine.sampler.busy || engine.pads.busy || engine.decks.any { it.playing && !engine.paused || it.held }) asleep = false else lock.wait(500) } }
                quiet = 0; if (active) t.play(); under = t.underrunCount; written = 0
            }
        }
        runCatching { t.pause(); t.flush() }; t.release()
    }

    private var focusRequest: AudioFocusRequest? = null
    private var resumeLater = false
    private fun focus() {
        if (focusRequest != null) return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener({ f ->
                when (f) {
                    AudioManager.AUDIOFOCUS_LOSS -> { focusRequest = null; resumeLater = false; if (active) pause() }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (active && !paused) { pause(); resumeLater = true }
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeLater) { resumeLater = false; if (active) resume() }
                }
            }, main).build()
        if (am.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focusRequest = r
    }

    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (active && !paused) pause() } }
}

/** Keeps DJ mode playing with the screen off, with its own media card: play/pause, mix now, stop. */
class DjService : Service() {
    companion object {
        @Volatile private var me: DjService? = null
        fun update(c: Context) {
            if (!Dj.active) return
            val s = me
            if (s != null) s.show() else if (Dj.playing.any { it }) runCatching { c.startForegroundService(Intent(c, DjService::class.java)) }.onFailure { Log.w("Dj", "service: $it") }
        }
    }
    private var session: MediaSession? = null
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate(); me = this
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel("dj") == null) nm.createNotificationChannel(NotificationChannel("dj", "DJ mode", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "HassasinDJ").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { Dj.toggle() }
                override fun onPause() { Dj.toggle() }
                override fun onSkipToNext() { Dj.mixNow() }
                override fun onStop() { Dj.close() }
            }, Handler(Looper.getMainLooper()))
            isActive = true
        }
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hassasin:dj").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) { "toggle" -> Dj.toggle(); "mix" -> Dj.mixNow(); "stop" -> { Dj.close(); stopSelf(); return START_NOT_STICKY } }
        show(); return START_NOT_STICKY
    }

    fun show() {
        val on = !Dj.paused && Dj.playing.any { it }
        val t = Dj.tracks[Dj.current()] ?: Dj.tracks.firstOrNull { it != null }
        val next = Dj.plan?.let { Dj.tracks[1 - Dj.current()] }
        val line = if (Dj.auto) (next?.let { "Next: ${it.title}" } ?: "Automix · ${Dj.source}") else "DJ mode"
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t?.title ?: "DJ mode").putString(MediaMetadata.METADATA_KEY_ARTIST, line).build())
        session?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or if (Dj.auto) PlaybackState.ACTION_SKIP_TO_NEXT else 0L)
            .setState(if (on) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
        fun act(icon: Int, name: String, a: String) = Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), name, PendingIntent.getService(this, a.hashCode(), Intent(this, DjService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)).build()
        val open = PendingIntent.getActivity(this, 77, Intent(this, MainActivity::class.java).setAction("dj").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, "dj").setSmallIcon(R.drawable.ic_stat_hassasin).setContentTitle(t?.title ?: "DJ mode").setContentText(line).setContentIntent(open).setOngoing(on)
            .addAction(act(if (on) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (on) "Pause" else "Play", "toggle"))
        if (Dj.auto) b.addAction(act(android.R.drawable.ic_media_next, "Mix now", "mix"))
        b.addAction(act(android.R.drawable.ic_menu_close_clear_cancel, "Stop", "stop"))
        b.setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1))
        val n = b.build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(4343, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(4343, n)
        if (on) wake?.acquire(4 * 3600_000L) else if (wake?.isHeld == true) wake?.release()
    }

    override fun onTaskRemoved(i: Intent?) { if (Dj.paused || Dj.playing.none { it }) { Dj.close(); stopSelf() } }
    override fun onDestroy() { me = null; session?.release(); if (wake?.isHeld == true) wake?.release(); super.onDestroy() }
}
