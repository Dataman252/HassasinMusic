package com.hassasin.music

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build

/**
 * Hi-Res Direct: Android's own output, fed 32-bit integer PCM at the song's own rate. On many phones
 * (Qualcomm chips especially) Android routes this format to a DIRECT output: no mixer, no resampling,
 * the samples reach the phone's DAC as they are. This is the path Poweramp's Hi-Res output and UAPP's
 * direct driver use (seen on a Poco X3: DIRECT thread, 44.1 kHz, PCM_32_BIT, wired headset). Android
 * decides the route: where a phone has no direct path for the format, the stream is mixed as usual.
 */
class AndroidDirectSession private constructor() : DirectOut {
    override val kind = "android"
    override var outRate = 0
        private set
    override val outBits = 32
    override val outName = "Phone (direct)"
    private var track: AudioTrack? = null
    private var written = 0L
    private var headBase = 0L
    private var lastHead = 0L
    private var wraps = 0L
    private val soft = SoftGain()

    companion object {
        /** 32-bit integer PCM for apps arrived in Android 12. */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= 31

        private fun attrs() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

        private fun format(hz: Int) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_32BIT).setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()

        fun open(): AndroidDirectSession? = if (supported) AndroidDirectSession() else null

        /** Whether the stream playing now really runs on Android's direct output (null: not playing this way). */
        @Volatile var lastDirect: Boolean? = null
        /** The stream playing now goes through the native Direct HD driver. */
        @Volatile var lastNative = false

        private val probed = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        /**
         * True when Android gives a 32-bit stream at [hz] its DIRECT output on the device in use now. Android refuses
         * to change the rate of a direct (or offloaded) stream, so asking it to is a reliable test. Tested once per
         * device and rate (a stream is created, not played).
         */
        /** One of our direct streams is open: the phone's direct output takes one stream, so tests would all say "mixed". */
        private fun busy() = UsbLive.active && UsbLive.kind == "android"

        fun isDirect(hz: Int): Boolean {
            if (!supported) return false
            // While a direct stream plays, use what is known; otherwise try the rate (what Android gives is shown after).
            if (busy()) return probed["${OutputNow.key}:$hz"] ?: true
            return probed.getOrPut("${OutputNow.key}:$hz") {
                // A direct output the previous test (or song) used may not be released yet: a "mixed" answer is
                // checked once more a moment later.
                testOnce(hz) || run { android.os.SystemClock.sleep(300); testOnce(hz) }
            }
        }

        private fun testOnce(hz: Int): Boolean {
            // With the Direct HD driver (proven safe on this phone), test with it: it asks for the direct output.
            if (DirectHd.ready) return NativeDirectSession.isDirect(hz)
            run {
                val t = runCatching {
                    val min = AudioTrack.getMinBufferSize(hz, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_32BIT)
                    AudioTrack.Builder().setAudioAttributes(attrs()).setAudioFormat(format(hz)).setBufferSizeInBytes(maxOf(min, hz * 8 / 10))
                        .setTransferMode(AudioTrack.MODE_STREAM).build()
                }.getOrNull()
                val direct = t != null && t.state == AudioTrack.STATE_INITIALIZED && probe(t, hz)
                t?.release()
                return direct
            }
        }

        @Volatile private var knownFor = ""
        @Volatile private var known: List<Int>? = null
        /** Bumped when the tested rates arrive, so screens showing them redraw. */
        private val knownVersionState = androidx.compose.runtime.mutableIntStateOf(0)
        val knownVersion: Int get() = knownVersionState.intValue
        @Volatile private var testing = false

        /**
         * The rates that go direct on the output in use, once tested (null while the test runs in the background:
         * screens never wait for it).
         */
        fun knownDirectRates(): List<Int>? {
            val key = OutputNow.key
            if (knownFor == key) return known
            if (!testing && supported && !busy()) {
                testing = true
                Thread {
                    val r = RATES.filter { isDirect(it) }
                    // A direct stream that started meanwhile spoils the answers: test again later.
                    if (!busy()) { known = r; knownFor = key; android.os.Handler(android.os.Looper.getMainLooper()).post { knownVersionState.intValue++ } } else probed.clear()
                    testing = false
                }.start()
            }
            return null
        }

        /**
         * Asks for a slightly different rate (Android answers OK at once when asked for the same one): a mixed stream
         * accepts it (and is set back), a direct one is refused.
         */
        private fun probe(t: AudioTrack, hz: Int): Boolean {
            val r = t.setPlaybackRate(hz - 1)
            if (r == AudioTrack.SUCCESS) t.setPlaybackRate(hz)
            android.util.Log.i("HiResDirect", "probe $hz Hz: setPlaybackRate answered $r (${if (r == AudioTrack.ERROR_INVALID_OPERATION) "direct" else "mixed"})")
            return r == AudioTrack.ERROR_INVALID_OPERATION
        }

        /** Forget the tests (the output device changed). */
        fun forget() { probed.clear(); knownFor = "" }

        /** Rates worth testing, low to high. */
        val RATES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000)

        /**
         * The rate to send a song at: its own when that is routed direct; otherwise, with [upsample], the lowest
         * whole multiple of it (×2, ×4, ×8) that is; otherwise its own (Android mixes it).
         */
        fun rateFor(inRate: Int, upsample: Boolean): Int {
            if (!supported || inRate <= 0) return inRate
            if (isDirect(inRate)) return inRate
            if (!upsample) return inRate
            return listOf(2, 4, 8).map { inRate * it }.filter { it <= 384_000 }.firstOrNull { isDirect(it) } ?: inRate
        }

        /** Rates Android reports a direct (unmixed) path for, in 32-bit PCM, on the output in use now. */
        fun directRates(): List<Int> {
            if (!supported) return emptyList()
            return listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000).filter { hz ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= 33) AudioManager.getDirectPlaybackSupport(format(hz), attrs()) != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED
                    else @Suppress("DEPRECATION") AudioTrack.isDirectPlaybackSupported(format(hz), attrs())
                }.getOrDefault(false)
            }
        }
    }

    override fun startAt(hz: Int): Boolean {
        release()
        val min = AudioTrack.getMinBufferSize(hz, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_32BIT)
        if (min <= 0) return false
        val t = runCatching {
            AudioTrack.Builder().setAudioAttributes(attrs()).setAudioFormat(format(hz))
                // At least half a second: the player starts once a quarter of a second is waiting.
                .setBufferSizeInBytes(maxOf(min, hz * 8 / 2))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrNull() ?: return false
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); return false }
        // Android's volume is not used here: the app scales the samples itself (SoftGain).
        t.setVolume(1f)
        // Android refuses rate changes on a direct stream: that tells whether this one got the direct output.
        lastDirect = probe(t, hz)
        lastNative = false
        track = t
        outRate = hz
        written = 0; headBase = 0; lastHead = 0; wraps = 0
        return true
    }

    /** Frames played since the start (or the last flush); Android's counter is 32-bit and wraps. */
    private fun head(): Long {
        val t = track ?: return 0
        val h = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (h < lastHead) wraps += 1L shl 32
        lastHead = h
        return h + wraps - headBase
    }

    override fun write(data: ByteArray, offset: Int, length: Int): Int {
        val t = track ?: return -1
        val src = soft.prepare(data, offset, length)
        val n = t.write(src, if (src === data) offset else 0, length, AudioTrack.WRITE_NON_BLOCKING)
        if (n > 0) { written += n / 8; soft.wrote(n / 8) }
        return n
    }

    override fun ringFrames(): Long = (written - head()).coerceAtLeast(0)
    override fun framesPlayed(): Long = head()
    override fun underruns(): Long = track?.underrunCount?.toLong() ?: 0
    override fun maxGapUs(): Long = 0
    override fun isRunning(): Boolean = track != null

    override fun setPaused(p: Boolean) {
        val t = track ?: return
        runCatching { if (p) t.pause() else t.play() }
    }

    override fun flush() {
        val t = track ?: return
        runCatching { t.pause(); t.flush() }
        val h = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        lastHead = h; wraps = 0; headBase = h; written = 0
    }

    private fun release() {
        track?.let { t -> runCatching { t.pause(); t.flush(); t.stop() }; t.release() }
        track = null
    }

    override fun close() = release()

    override fun setVolumeDb(db: Double): Double {
        soft.set(db)
        return db
    }
}

/**
 * The app's volume applied to the 32-bit samples themselves. Many phones' direct outputs ignore Android's
 * volume and the track's volume (found on a vivo phone: media volume at 0, music still loud), so this is
 * the volume that always works there. A change is ramped over about 40 ms so it never clicks. At full
 * volume the samples pass untouched (bit-perfect); at 0 they are silence.
 */
internal class SoftGain {
    @Volatile private var target = 1.0
    private var now = 1.0
    private var buf = ByteArray(0)
    private val ramp = 2048.0

    fun set(db: Double) { target = if (db <= -119.0) 0.0 else Math.pow(10.0, db / 20.0).coerceIn(0.0, 1.0) }

    /** The bytes to write: [data] itself at full volume, otherwise a scaled copy (starting at 0). */
    fun prepare(data: ByteArray, offset: Int, length: Int): ByteArray {
        val t = target
        if (t == 1.0 && now == 1.0) return data
        if (buf.size < length) buf = ByteArray(length)
        if (t == 0.0 && now == 0.0) { java.util.Arrays.fill(buf, 0, length, 0); return buf }
        var i = 0
        for (f in 0 until length / 8) {
            val g = now + (t - now) * minOf(1.0, f / ramp)
            repeat(2) {
                val o = offset + i
                val v = (data[o].toInt() and 0xFF) or ((data[o + 1].toInt() and 0xFF) shl 8) or ((data[o + 2].toInt() and 0xFF) shl 16) or (data[o + 3].toInt() shl 24)
                val w = Math.round(v * g).toInt()
                buf[i] = w.toByte(); buf[i + 1] = (w shr 8).toByte(); buf[i + 2] = (w shr 16).toByte(); buf[i + 3] = (w shr 24).toByte()
                i += 4
            }
        }
        return buf
    }

    /** [frames] of the prepared bytes reached the output: the ramp moves on by that much. */
    fun wrote(frames: Int) {
        val t = target
        now = if (frames >= ramp) t else now + (t - now) * (frames / ramp)
        if (Math.abs(now - t) < 1e-6) now = t
    }
}
