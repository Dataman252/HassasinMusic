package com.hassasin.music

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * Chip FLAC: FLAC played by Android's own media player, the way Sony's player does it. Where the phone can hand FLAC
 * to its audio chip (Qualcomm "compress offload", e.g. Xiaomi/POCO), Android does so and the chip decodes it at the
 * song's own rate and depth, past the 48 kHz mixer. On phones that can't, Android's player plays it normally.
 *
 * The app's player (queue, notification, seek bar, lyrics) keeps running: this sink takes its FLAC frames without
 * playing them, works out which file and position they belong to (STREAMINFO + the frame's sample number), and plays
 * that file in Android's player, in step. The player's clock follows Android's player. Other formats pass through.
 */
@OptIn(UnstableApi::class)
class ChipFlacSink(private val context: Context, inner: AudioSink, private val onTake: () -> Unit = {}) : ForwardingAudioSink(inner) {
    companion object {
        private const val TAG = "ChipFlac"
        /** "FLAC 96 kHz 24-bit → Android's player" while active, for the output chain and the player. */
        @Volatile var active: String = ""
        /** Android's player failed on this phone: normal playback until the app restarts. */
        @Volatile var broken = false

        fun on(): Boolean = AppState.settings.value.output == "chipflac" && !Playback.callActive && !broken &&
            !(UsbLive.active && UsbLive.kind == "usb")   // the app's own USB DAC driver has the sound

        /** File key (STREAMINFO bytes) → its address, so each file is looked up once. */
        private val uriCache = java.util.concurrent.ConcurrentHashMap<String, Uri>()
    }

    /** One FLAC file as Media3 describes it. */
    private class Song(val key: String, val rate: Int, val bits: Int, val channels: Int, val block: Int)

    private var song: Song? = null            // the FLAC the app's player is feeding now (null: not Chip FLAC)
    private var cur: MediaPlayer? = null
    private var curSong: Song? = null
    private var curOffsetUs = 0L              // player time minus song time, for the current file
    private var curDone = false
    private var next: MediaPlayer? = null      // the following song, prepared and chained for no gap
    private var nextSong: Song? = null
    private var nextOffsetUs = 0L
    private var feedingNext = false
    private var lastSample = -1L
    private var needSeek = false
    private var playing = false
    private var draining = false
    private var volume = 1f
    private var innerDrained = true

    private fun wanted(format: Format): Boolean {
        if (format.sampleMimeType != MimeTypes.AUDIO_FLAC || !on()) return false
        val h = format.initializationData.firstOrNull() ?: return false
        return h.size >= 42 && h[0] == 'f'.code.toByte() && h[1] == 'L'.code.toByte()
    }

    override fun supportsFormat(format: Format): Boolean = wanted(format) || super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (wanted(format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else super.getFormatSupport(format)

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        if (!wanted(inputFormat)) {
            song = null
            return super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }
        onTake()
        Log.i(TAG, "FLAC ${inputFormat.sampleRate} Hz ${inputFormat.channelCount}ch → Android's player")
        val h = inputFormat.initializationData.first()
        val info = h.copyOfRange(8, 42)   // STREAMINFO: block sizes, rate, depth, total samples, MD5 of the audio
        val maxBlock = ((info[2].toInt() and 0xFF) shl 8) or (info[3].toInt() and 0xFF)
        val bits = (((info[12].toInt() and 0x01) shl 4) or ((info[13].toInt() and 0xF0) ushr 4)) + 1
        song = Song(info.joinToString("") { "%02x".format(it) }, inputFormat.sampleRate, bits, inputFormat.channelCount, maxBlock)
        // Something else was playing through the normal output: let it finish before Android's player starts.
        innerDrained = false
    }

    /** The FLAC frame header's first sample (frame number × block size for fixed-size frames), or null. */
    private fun frameSample(b: ByteBuffer, s: Song): Long? {
        val p = b.position()
        if (b.remaining() < 6) return null
        if (b.get(p).toInt() and 0xFF != 0xFF || b.get(p + 1).toInt() and 0xFE != 0xF8) return null
        val variable = b.get(p + 1).toInt() and 1 == 1
        val first = b.get(p + 4).toInt() and 0xFF
        val extra = when {
            first and 0x80 == 0 -> 0
            first and 0xE0 == 0xC0 -> 1
            first and 0xF0 == 0xE0 -> 2
            first and 0xF8 == 0xF0 -> 3
            first and 0xFC == 0xF8 -> 4
            first and 0xFE == 0xFC -> 5
            first == 0xFE -> 6
            else -> return null
        }
        if (b.remaining() < 5 + extra) return null
        var v = if (extra == 0) first.toLong() else (first and (0x3F ushr extra)).toLong()
        for (i in 1..extra) {
            val c = b.get(p + 4 + i).toInt() and 0xFF
            if (c and 0xC0 != 0x80) return null
            v = (v shl 6) or (c and 0x3F).toLong()
        }
        return if (variable) v else v * s.block
    }

    /** The queue's file whose FLAC STREAMINFO matches (nearby songs first). */
    private fun uriFor(s: Song): Uri? {
        uriCache[s.key]?.let { return it }
        val st = Playback.state.value
        val near = (st.index - 1..st.index + 3).mapNotNull { st.queue.getOrNull(it) }
        for (t in (near + st.queue).distinctBy { it.id }.take(600)) {
            if (!t.path.endsWith(".flac", true) && !t.formatLabel.startsWith("FLAC")) continue
            val k = runCatching { streamInfoKey(t.uri) }.getOrNull() ?: continue
            uriCache.putIfAbsent(k, t.uri)
            if (k == s.key) return t.uri
        }
        return null
    }

    private fun streamInfoKey(uri: Uri): String? = context.contentResolver.openInputStream(uri)?.use { inp ->
        val head = ByteArray(10)
        if (inp.readNBytesCompat(head) < 10) return null
        var magic = head
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            // An ID3 tag before the FLAC: skip it (syncsafe size).
            val size = ((head[6].toInt() and 0x7F) shl 21) or ((head[7].toInt() and 0x7F) shl 14) or ((head[8].toInt() and 0x7F) shl 7) or (head[9].toInt() and 0x7F)
            var left = size.toLong()
            while (left > 0) { val n = inp.skip(left); if (n <= 0) break; left -= n }
            magic = ByteArray(10)
            if (inp.readNBytesCompat(magic) < 10) return null
        }
        if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() || magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()) return null
        // magic[4..7] is the STREAMINFO block header; magic[8..9] its first two bytes.
        val rest = ByteArray(32)
        if (inp.readNBytesCompat(rest) < 32) return null
        (magic.copyOfRange(8, 10) + rest).joinToString("") { "%02x".format(it) }
    }

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun open(uri: Uri, startMs: Long): MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
        setDataSource(context, uri)
        prepare()
        if (startMs > 0) seekTo(startMs, MediaPlayer.SEEK_CLOSEST)
        setVolume(volume, volume)
        setOnCompletionListener { onCompleted(it) }
        setOnErrorListener { mp, what, extra -> Log.w(TAG, "Android's player error $what/$extra"); if (mp === cur) fail("player error $what"); true }
    }

    private fun onCompleted(mp: MediaPlayer) {
        if (mp !== cur) return
        val n = next
        if (n != null) {
            // Android has already started the chained next song: it becomes the current one.
            runCatching { mp.release() }
            cur = n; curSong = nextSong; curOffsetUs = nextOffsetUs; curDone = false
            next = null; nextSong = null
            feedingNext = false
            describe(curSong)
        } else curDone = true
    }

    private fun describe(s: Song?) {
        active = if (s == null) "" else "FLAC ${khz(s.rate)} kHz ${s.bits}-bit → Android's player"
    }

    private fun fail(why: String) {
        Log.w(TAG, "$why: normal playback from here")
        broken = true
        closeAll()
        Playback.rebuildAudioLater("Chip FLAC failed")
    }

    private fun closeAll() {
        cur?.let { runCatching { it.release() } }
        next?.let { runCatching { it.release() } }
        cur = null; next = null; curSong = null; nextSong = null
        curDone = false; feedingNext = false; lastSample = -1; needSeek = false
        active = ""
    }

    private fun startCurrent(s: Song, mediaUs: Long, pts: Long): Boolean {
        val uri = uriFor(s) ?: run { fail("file not found in the queue"); return false }
        cur?.let { runCatching { it.release() } }
        next?.let { runCatching { it.release() } }
        next = null; nextSong = null; feedingNext = false
        val mp = runCatching { open(uri, mediaUs / 1000) }.getOrElse { fail("Android's player would not open it: ${it.message}"); return false }
        cur = mp; curSong = s; curOffsetUs = pts - mediaUs; curDone = false; needSeek = false
        if (playing) mp.start()
        describe(s)
        Log.i(TAG, "playing ${active} from ${mediaUs / 1000} ms")
        return true
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val s = song
        if (s == null) {
            // Back to normal output: the FLAC in Android's player finishes first (unless the user moved on).
            if (cur != null) { if (!curDone && !needSeek) return false; closeAll() }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (!innerDrained) {
            // A song through the normal output is still sounding: let it end first.
            if (cur == null && super.hasPendingData() && !super.isEnded()) { super.playToEndOfStream(); return false }
            innerDrained = true
        }
        val sample = frameSample(buffer, s)
        val mediaUs = when {
            sample != null -> sample * 1_000_000L / s.rate
            feedingNext -> presentationTimeUs - nextOffsetUs
            else -> presentationTimeUs - curOffsetUs
        }
        val c = cur
        when {
            c == null -> if (!startCurrent(s, mediaUs, presentationTimeUs)) return consume(buffer)
            needSeek -> {
                if (curSong?.key == s.key && !feedingNext) {
                    runCatching { c.seekTo(mediaUs / 1000, MediaPlayer.SEEK_CLOSEST) }
                    curOffsetUs = presentationTimeUs - mediaUs; curDone = false; needSeek = false
                    if (playing && !c.isPlaying) runCatching { c.start() }
                } else if (!startCurrent(s, mediaUs, presentationTimeUs)) return consume(buffer)
            }
            else -> {
                val feedKey = if (feedingNext) nextSong?.key else curSong?.key
                val newSong = feedKey != s.key || (sample != null && lastSample >= 0 && sample + s.block < lastSample)
                if (newSong) {
                    // A third song while the next one waits: hold it until Android moves on.
                    if (feedingNext) return false
                    if (curDone) { if (!startCurrent(s, mediaUs, presentationTimeUs)) return consume(buffer) }
                    else {
                        val uri = uriFor(s)
                        val mp = uri?.let { runCatching { open(it, mediaUs / 1000) }.getOrNull() }
                        if (mp == null) { fail("next song would not open"); return consume(buffer) }
                        next = mp; nextSong = s; nextOffsetUs = presentationTimeUs - mediaUs
                        runCatching { c.setNextMediaPlayer(mp) }
                        feedingNext = true
                    }
                }
            }
        }
        if (sample != null) lastSample = sample
        return consume(buffer)
    }

    /** The frames themselves are not needed: Android's player reads the file. */
    private fun consume(buffer: ByteBuffer): Boolean { buffer.position(buffer.limit()); return true }

    override fun play() {
        playing = true
        cur?.let { if (!curDone) runCatching { it.start() } }
        super.play()
    }

    override fun pause() {
        playing = false
        cur?.let { if (it.isPlaying) runCatching { it.pause() } }
        super.pause()
    }

    override fun playToEndOfStream() { if (song != null) draining = true else super.playToEndOfStream() }

    override fun isEnded(): Boolean = when {
        song != null -> draining && (cur == null || (curDone && next == null))
        cur != null -> false
        else -> super.isEnded()
    }

    override fun hasPendingData(): Boolean = when {
        cur != null -> !curDone || next != null
        song != null -> false
        else -> super.hasPendingData()
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val c = cur ?: return if (song != null) AudioSink.CURRENT_POSITION_NOT_SET else super.getCurrentPositionUs(sourceEnded)
        val ms = runCatching { c.currentPosition.toLong() }.getOrDefault(0L)
        return curOffsetUs + ms * 1000
    }

    override fun flush() {
        // A seek: the next buffer says where to. A chained next song is dropped.
        next?.let { runCatching { cur?.setNextMediaPlayer(null); it.release() } }
        next = null; nextSong = null; feedingNext = false
        lastSample = -1
        draining = false
        if (cur != null) { needSeek = true; runCatching { if (cur!!.isPlaying) cur!!.pause() } }
        super.flush()
    }

    override fun handleDiscontinuity() { if (song == null) super.handleDiscontinuity() }

    override fun setVolume(volume: Float) {
        this.volume = volume
        cur?.let { runCatching { it.setVolume(volume, volume) } }
        next?.let { runCatching { it.setVolume(volume, volume) } }
        super.setVolume(volume)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) { super.setPlaybackParameters(playbackParameters) }
    override fun getPlaybackParameters(): PlaybackParameters = if (song != null) PlaybackParameters.DEFAULT else super.getPlaybackParameters()

    override fun reset() { closeAll(); song = null; draining = false; super.reset() }
    override fun release() { closeAll(); song = null; super.release() }

}
