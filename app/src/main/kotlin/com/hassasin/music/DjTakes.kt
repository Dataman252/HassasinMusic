package com.hassasin.music

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Your own voice, recorded while the song plays. Kept in the app's own storage, 48 kHz, one side. */
object DjTakes {
    private const val R = DjEngine.RATE
    fun file(id: Long) = Store.file("takes/$id.pcm")
    private val open = HashMap<Long, ShortBuffer>()
    @Synchronized private fun sound(id: Long): ShortBuffer? = open[id] ?: runCatching { RandomAccessFile(file(id), "r").use { f -> f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer() } }.getOrNull()?.also { open[id] = it }
    /** [n] frames of [t], stereo, from frame [at] of the song on. */
    fun read(t: DjTake, at: Long, n: Int): FloatArray { val s = sound(t.id) ?: return FloatArray(n * 2); val a = at - (t.sec * R).toLong(); val m = s.limit(); return FloatArray(n * 2) { val p = a + it / 2; if (p in 0 until m) s.get(p.toInt()) / 32767f else 0f } }

    /** How loud the microphone is now, 0..1; null = not recording. */
    var level by mutableStateOf<Float?>(null); private set
    @Volatile private var going = false; private var thread: Thread? = null
    /** Records until [stop]. [place]: where in the song we are now, and how fast it runs. [done]: the recording, or null and why not. */
    @SuppressLint("MissingPermission")
    fun start(place: () -> Double, delay: Double, done: (DjTake?, String) -> Unit) {
        if (going) return; going = true; level = 0f
        thread = Thread({
            var out: DjTake? = null; var why = ""; val id = System.currentTimeMillis(); val f = file(id)
            try {
                val least = AudioRecord.getMinBufferSize(R, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val rec = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION).setAudioFormat(AudioFormat.Builder().setSampleRate(R).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()).setBufferSizeInBytes(max(least, R / 5 * 2)).build()
                val x = ShortArray(R * 60 * 8); var n = 0; var first = Double.NaN; var last = 0.0; var m0 = 0; val b = ShortArray(960); val ts = AudioTimestamp()
                try { rec.startRecording()
                    while (going && n < x.size) { val m = rec.read(b, 0, b.size); if (m <= 0) { why = "The microphone gives nothing"; break }; b.copyInto(x, n, 0, min(m, x.size - n)); n = min(x.size, n + m); var p = 0; for (k in 0 until m) p = max(p, abs(b[k].toInt())); level = p / 32767f
                        // The place in the song when the newest sample was sung: a little ago.
                        val lag = if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) ((System.nanoTime() - ts.nanoTime) / 1e9 - (n - ts.framePosition) / R.toDouble()).coerceIn(0.0, 0.5) else 0.02
                        last = place() - lag; if (first.isNaN() && n > R / 4) { first = last; m0 = n } }
                } finally { runCatching { rec.stop() }; rec.release() }
                if (n < R) why = why.ifEmpty { "That was too short" } else {
                    // In the song's own time: when the song ran faster than it was recorded, so does this.
                    val pace = if (n - m0 > R) ((last - first) / ((n - m0) / R.toDouble())).coerceIn(0.5, 2.0) else 1.0; val sec = first - m0 / R.toDouble() * pace - delay
                    val y = if (abs(pace - 1) < 0.003) x.copyOf(n) else DjStretch.run(FloatArray(n * 2) { x[it / 2] / 32767f }, pace).let { z -> ShortArray(z.size / 2) { (z[it * 2].coerceIn(-1f, 1f) * 32767).toInt().toShort() } }
                    // As loud as a singer in the songs.
                    val l = FloatArray(y.size / 1024) { k -> var s = 0f; for (j in k * 1024 until k * 1024 + 1024) { val v = y[j] / 32767f; s += v * v }; sqrt(s / 1024) }.sorted(); val top = l[l.size * 9 / 10]; var peak = 1; for (v in y) peak = max(peak, abs(v.toInt()))
                    if (top < 0.0008f) why = "Nothing was heard" else { val g = min(0.14f / top, 32000f / peak); f.parentFile?.mkdirs(); val o = ByteBuffer.allocate(y.size * 2).order(ByteOrder.LITTLE_ENDIAN); for (v in y) o.putShort((v * g).toInt().toShort()); f.writeBytes(o.array()); out = DjTake(id, "My voice", sec, y.size / R.toDouble(), top * g); why = "pace ${"%.3f".format(pace)}" }
                }
            } catch (e: Throwable) { why = "The microphone can't be used: ${e.message}" } finally { going = false; level = null }
            done(out, why)
        }, "take").also { it.start() }
    }
    fun stop() { going = false }
    @Synchronized fun forget(id: Long) { open -= id; file(id).delete() }
}
