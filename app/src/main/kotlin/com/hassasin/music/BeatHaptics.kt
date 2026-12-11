package com.hassasin.music

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.media3.common.C
import androidx.media3.common.Format
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Beat vibration: the phone thumps with the kick drum and the bass, in time with what you hear.
 *
 * Where: every buffer of PCM on its way to the speaker, earphones or USB DAC passes [feed] with its exact place
 * in the song (the same clock the player uses for the position). A beat found in it is stamped with that place.
 * The sink also reports, many times a second, which place is being heard right now ([clock]); a small thread
 * fires each beat's thump when the heard place reaches it. So the thump lands with the sound whatever the
 * output's delay. Bluetooth adds its own delay on top: [AppSettings.beatSyncMs] moves the thumps later or earlier.
 *
 * Not possible in Chip FLAC (the sound is decoded on the phone's audio chip, the app never hears it) or with DoP.
 */
object BeatHaptics {
    private class Beat(val atUs: Long, val strength: Float)

    private val queue = ArrayDeque<Beat>()
    private val lock = Object()
    @Volatile private var worker: Thread? = null

    // The heard place in the song, as last reported by the sink, and when.
    @Volatile private var posUs = Long.MIN_VALUE
    @Volatile private var posAt = 0L
    @Volatile private var lastMoveAt = 0L

    fun on(): Boolean = AppState.settings.value.let { it.beatVibe || it.bassFeel }
    private fun rumbleOn(): Boolean = AppState.settings.value.bassFeel

    // ---- Bass you can feel: the bass line's loudness every 20 ms, played as a steady rumble ----
    private class Level(val atUs: Long, val amp: Int)
    private const val MOTOR_LEAD_US = 30_000L
    private val levels = ArrayDeque<Level>()
    private val rLow = Biquad()
    private var rRate = 0
    private var rHop = 882
    private var rAcc = 0.0; private var rN = 0
    private var rPeak = 0.0
    private var rStartUs = 0L

    // ---- Detection (runs on the playback thread) ----
    private var rate = 0
    private var mode = ""
    private var lastFedUs = Long.MIN_VALUE
    // Two biquad filters: low (kick and bass) and a band for snares and claps ("Every beat").
    private val low = Biquad(); private val band = Biquad()
    private var hop = 256
    private var acc = 0.0; private var accN = 0
    private var avg = 0.0; private var prev = 0.0
    private var sinceBeat = Int.MAX_VALUE / 2
    private var scratch = FloatArray(0)

    private class Biquad {
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        fun lowPass(fs: Int, f: Double, q: Double = 0.707) = set(fs, f, q, true)
        fun bandPass(fs: Int, f: Double, q: Double) = set(fs, f, q, false)
        private fun set(fs: Int, f: Double, q: Double, lp: Boolean) {
            val w = 2 * PI * f / fs; val al = sin(w) / (2 * q); val c = cos(w); val a0 = 1 + al
            if (lp) { b0 = (1 - c) / 2 / a0; b1 = (1 - c) / a0; b2 = b0 } else { b0 = al / a0; b1 = 0.0; b2 = -al / a0 }
            a1 = -2 * c / a0; a2 = (1 - al) / a0; x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }
        fun run(x: Double): Double { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
    }

    /** Called by the sink for every PCM buffer before it is played. Reads only; the buffer is not changed. */
    fun feed(buffer: ByteBuffer, format: Format?, presentationTimeUs: Long) {
        if (!on()) return
        val f = format ?: return
        if (presentationTimeUs == lastFedUs) return // the same chunk offered again while the output is full
        lastFedUs = presentationTimeUs
        if (DsdPlayback.dopRate > 0 && f.sampleRate == DsdPlayback.dopRate) return
        val ch = f.channelCount.coerceAtLeast(1)
        val bytes = when (f.pcmEncoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4; else -> return }
        val m = AppState.settings.value.beatMode
        if (f.sampleRate != rate || m != mode) {
            rate = f.sampleRate; mode = m
            low.lowPass(rate, if (m == "all") 180.0 else 140.0)
            band.bandPass(rate, 2500.0, 0.8)
            hop = (rate / 200).coerceAtLeast(64) // 5 ms steps
            acc = 0.0; accN = 0; avg = 0.0; prev = 0.0
        }
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val frames = dup.remaining() / (bytes * ch)
        if (frames <= 0) return
        if (scratch.size < frames) scratch = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until ch) sum += when (f.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> dup.short / 32768f
                C.ENCODING_PCM_24BIT -> { val b0 = dup.get().toInt() and 0xFF; val b1 = dup.get().toInt() and 0xFF; val b2 = dup.get().toInt(); ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f }
                C.ENCODING_PCM_FLOAT -> dup.float
                else -> dup.int / 2147483648f
            }
            scratch[i] = sum / ch
        }
        if (rumbleOn()) { feedRumble(frames, presentationTimeUs); return }
        val all = mode == "all"
        val gapHops = if (all) 22 else 26 // at least 110–130 ms between thumps
        for (i in 0 until frames) {
            val x = scratch[i].toDouble()
            val lo = low.run(x)
            var e = lo * lo
            if (all) { val b = band.run(x); e += 0.35 * b * b }
            acc += e; accN++
            if (accN >= hop) {
                val energy = acc / accN
                acc = 0.0; accN = 0
                sinceBeat++
                // Slow average (about a second) of the energy: a beat is a sudden jump well above it.
                avg = if (avg == 0.0) energy else avg + (energy - avg) * 0.025
                val jump = if (avg > 1e-9) energy / avg else 0.0
                if (energy > 2e-6 && jump > 1.55 && energy > prev * 1.12 && sinceBeat >= gapHops) {
                    sinceBeat = 0
                    // A soft kick: a light thump. A hard drop: a heavy one. Loud passages feel heavier too.
                    val punch = ((jump - 1.4) / 2.6).coerceIn(0.2, 1.0)
                    val loud = (sqrt(energy) * 6).coerceIn(0.35, 1.0)
                    val atUs = presentationTimeUs + (i.toLong() * 1_000_000L / rate)
                    enqueue(Beat(atUs, (punch * loud).toFloat()))
                }
                prev = energy
            }
        }
    }

    private fun feedRumble(frames: Int, presentationTimeUs: Long) {
        if (rate != rRate) { rRate = rate; rLow.lowPass(rate, 120.0); rHop = (rate / 50).coerceAtLeast(64); rAcc = 0.0; rN = 0; rPeak = 0.0 }
        val level = (AppState.settings.value.bassFeelIntensity / 100.0).coerceIn(0.0, 1.0)
        for (i in 0 until frames) {
            if (rN == 0) rStartUs = presentationTimeUs + (i.toLong() * 1_000_000L / rate)
            val lo = rLow.run(scratch[i].toDouble())
            rAcc += lo * lo; rN++
            if (rN >= rHop) {
                val rms = sqrt(rAcc / rN)
                rAcc = 0.0; rN = 0
                // The loudest bass lately (fading over a few seconds): quiet songs rumble as well as loud ones.
                rPeak = maxOf(rms, rPeak * 0.995, 1e-4)
                val rel = rms / rPeak
                // Below a fifth of the recent peak: still. Above: rises faster than the bass, so hits stand out.
                val shaped = if (rel < 0.2) 0.0 else Math.pow((rel - 0.2) / 0.8, 1.4)
                val amp = (shaped * level * 255).toInt().coerceIn(0, 255)
                synchronized(lock) { levels.addLast(Level(rStartUs, amp)); while (levels.size > 600) levels.removeFirst() }
            }
        }
        val w = worker
        if (w == null || !w.isAlive) start() else LockSupport.unpark(w)
    }

    /** The sink says which place in the song is being heard now. */
    fun clock(positionUs: Long) {
        val now = SystemClock.elapsedRealtimeNanos()
        if (positionUs != posUs) lastMoveAt = now
        posUs = positionUs; posAt = now
    }

    /** A seek, a new song or a stop: beats waiting for the old place are dropped. */
    fun flush() {
        synchronized(lock) { queue.clear(); levels.clear() }
        rAcc = 0.0; rN = 0
        lastFedUs = Long.MIN_VALUE
        posUs = Long.MIN_VALUE
        sinceBeat = Int.MAX_VALUE / 2
    }

    private fun enqueue(b: Beat) {
        synchronized(lock) {
            queue.addLast(b)
            while (queue.size > 400) queue.removeFirst()
        }
        val w = worker
        if (w == null || !w.isAlive) start() else LockSupport.unpark(w)
    }

    // ---- Firing (its own thread, so a busy screen never delays a thump) ----
    @Synchronized private fun start() {
        if (worker?.isAlive == true) return
        worker = Thread({ loop() }, "beat-haptics").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
    }

    /** Where the song is heard now, moved on from the last report; null while paused (no movement lately). */
    private fun heardNowUs(): Long? {
        val p = posUs
        if (p == Long.MIN_VALUE) return null
        val now = SystemClock.elapsedRealtimeNanos()
        if (now - lastMoveAt > 250_000_000L) return null
        return p + (now - posAt) / 1000
    }

    private fun loop() {
        while (true) {
            if (!on()) { synchronized(lock) { queue.clear(); levels.clear() }; LockSupport.parkNanos(500_000_000L); continue }
            if (rumbleOn()) { rumbleStep(); continue }
            val next = synchronized(lock) { queue.firstOrNull() }
            if (next == null) { LockSupport.parkNanos(200_000_000L); continue }
            val heard = heardNowUs()
            if (heard == null) { LockSupport.parkNanos(20_000_000L); continue }
            val target = next.atUs + AppState.settings.value.beatSyncMs * 1000L
            val wait = target - heard
            when {
                wait < -80_000 -> synchronized(lock) { if (queue.firstOrNull() === next) queue.removeFirst() } // too late: skip it
                wait > 1_500 -> LockSupport.parkNanos((wait - 500).coerceAtMost(30_000) * 1000)
                else -> {
                    synchronized(lock) { if (queue.firstOrNull() === next) queue.removeFirst() }
                    thump(next.strength)
                }
            }
        }
    }

    /** Plays the next 100 ms of the bass line's loudness as one waveform, when the music reaches it. */
    private fun rumbleStep() {
        val first = synchronized(lock) { levels.firstOrNull() }
        if (first == null) { LockSupport.parkNanos(20_000_000L); return }
        val heard = heardNowUs()
        if (heard == null) { LockSupport.parkNanos(20_000_000L); return }
        // The motor starts about 35 ms after it is asked (measured on a vivo LRA): ask that much early.
        val wait = first.atUs + AppState.settings.value.beatSyncMs * 1000L - MOTOR_LEAD_US - heard
        when {
            wait < -60_000 -> synchronized(lock) { if (levels.firstOrNull() === first) levels.removeFirst() }
            wait > 1_500 -> LockSupport.parkNanos((wait - 500).coerceAtMost(30_000) * 1000)
            else -> {
                val chunk = synchronized(lock) { List(minOf(5, levels.size)) { levels.removeFirst() } }
                val v = vibrator ?: return
                runCatching {
                    if (chunk.all { it.amp == 0 }) v.cancel()
                    else if (amp) v.vibrate(VibrationEffect.createWaveform(LongArray(chunk.size) { 20L }, IntArray(chunk.size) { chunk[it].amp }, -1))
                }
                // Sleep until just before the next chunk is due.
                LockSupport.parkNanos((chunk.size * 20L - 4L).coerceAtLeast(1L) * 1_000_000L)
            }
        }
    }

    /** A sample rumble for the settings: one swell, at the chosen intensity. */
    fun previewRumble() {
        Thread {
            val v = vibrator ?: return@Thread
            val a = (AppState.settings.value.bassFeelIntensity / 100f * 255).toInt().coerceIn(1, 255)
            val amps = IntArray(15) { i -> val x = if (i < 6) i / 5f else (14 - i) / 8f; (a * x).toInt().coerceIn(0, 255) }
            runCatching { if (amp) v.vibrate(VibrationEffect.createWaveform(LongArray(15) { 40L }, amps, -1)) else v.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE)) }
        }.start()
    }

    // ---- The thump ----
    private val vibrator: Vibrator? by lazy {
        runCatching {
            val c = AppState.appContext
            if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }.getOrNull()?.takeIf { it.hasVibrator() }
    }
    private val amp by lazy { vibrator?.hasAmplitudeControl() == true }
    private val thudOk by lazy { Build.VERSION.SDK_INT >= 31 && vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) == true }

    /**
     * The thump: a hit that dies away smoothly, like a kick drum. 100 % intensity is close to full power on
     * every beat; a harder hit in the music adds the rest. The length setting stretches the same smooth fade.
     */
    private fun thump(strength: Float) {
        val v = vibrator ?: return
        val level = (AppState.settings.value.beatIntensity / 100f).coerceIn(0f, 1f)
        val s = (level * (0.72f + 0.28f * strength)).coerceIn(0f, 1f)
        if (s < 0.04f) return
        // short: the original 50 ms fade; medium and long stretch it.
        val k = when (AppState.settings.value.beatPulse) { "medium" -> 1.4f; "long" -> 1.9f; else -> 1f }
        runCatching {
            val e = when {
                amp -> {
                    val a = (s * 255).toInt().coerceIn(1, 255)
                    VibrationEffect.createWaveform(
                        longArrayOf((14 * k).toLong(), (12 * k).toLong(), (12 * k).toLong(), (12 * k).toLong()),
                        intArrayOf(a, (a * 0.7f).toInt().coerceAtLeast(1), (a * 0.4f).toInt().coerceAtLeast(1), (a * 0.18f).toInt().coerceAtLeast(1)), -1,
                    )
                }
                thudOk -> VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, s).compose()
                else -> VibrationEffect.createOneShot(((18 + 30 * s) * k).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)
            }
            v.vibrate(e)
        }
    }

    /** A sample thump for the settings, at the chosen intensity. */
    fun preview() { Thread { thump(1f) }.start() }
}
