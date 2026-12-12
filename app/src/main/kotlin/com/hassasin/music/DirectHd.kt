package com.hassasin.music

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File

/** The native Direct HD driver (cpp/hidirect.cpp): Android's private AudioTrack with the DIRECT flag. */
object DirectHdNative {
    val loaded: Boolean = runCatching { System.loadLibrary("usbaudio"); true }.getOrDefault(false)
    /** 17, 13 or 12: the AudioTrack interface found on this phone; 0: not usable. Reads memory only, calls nothing. */
    @JvmStatic external fun variant(): Int
    /** Why the driver cannot run on this phone ("" when it can). */
    @JvmStatic external fun whyNot(): String
    /** Every AudioTrack constructor and set() the phone exports, one per line (for diagnostics). */
    @JvmStatic external fun shapes(): String
    @JvmStatic external fun open(rate: Int, frameCount: Int): Long
    @JvmStatic external fun isDirect(handle: Long): Boolean
    @JvmStatic external fun start(handle: Long): Int
    @JvmStatic external fun pause(handle: Long)
    @JvmStatic external fun flush(handle: Long)
    @JvmStatic external fun write(handle: Long, data: ByteArray, offset: Int, length: Int): Int
    @JvmStatic external fun position(handle: Long): Long
    @JvmStatic external fun setVolume(handle: Long, volume: Float)
    @JvmStatic external fun close(handle: Long)
}

/**
 * Whether Direct HD may be used on this phone. The first time (per phone build) the whole path runs once in a
 * separate process (DirectHdProbeService) with a silent stream: if anything goes wrong there, only that process
 * dies, and Direct HD stays off for this build. The player never runs untested native calls.
 */
object DirectHd {
    private const val TAG = "DirectHD"
    private const val PREFS = "directhd"
    const val RESULT_FILE = "directhd-probe.txt"

    /** Proven to work on this phone build. */
    @Volatile var ready = false
        private set
    /** For the Test my setup page. */
    @Volatile var status = "Not tested yet"
        private set
    @Volatile private var started = false

    /** Per phone build; "probe2": the driver also tries DIRECT + DEEP_BUFFER (MIUI), so every phone tests once more. */
    private fun key() = "probe6:" + Build.FINGERPRINT.hashCode()

    /** The last test's raw answer, e.g. "ok 48000:direct 96000:mixed" (for reports). */
    @Volatile var lastResult = ""

    /** "Works" only when Android really gave a direct output; a driver that runs but lands on the mixer says so. */
    private fun statusFor(result: String) = when {
        result.contains(":direct") -> "Works on this phone (" + result.removePrefix("ok").trim().split(' ').filter { it.isNotBlank() }
            .joinToString(", ") { val (hz, how) = it.split(':') + listOf("", ""); "${khz(hz.toIntOrNull() ?: 0)} kHz $how" } + ")"
        result.contains(":mixed") -> "The driver runs, but Android puts its stream on the mixer on this phone"
        else -> "The driver could not set up its stream on this phone"
    }

    /** Once at app start (from the activity, so Android lets it start the test process). Off the main thread. */
    fun init(context: Context, retest: Boolean = false) {
        if (started && !retest) return
        started = true
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (retest) prefs.edit().remove(key()).commit()
        when (prefs.getString(key(), null)) {
            "ok" -> { lastResult = prefs.getString(key() + ":result", "") ?: ""; ready = true; status = if (lastResult.isBlank()) "Works on this phone" else statusFor(lastResult); return }
            "failed" -> { status = "Turned off: the test failed on this phone"; return }
            // The last test never finished (its process died): treat as failed.
            "started" -> { prefs.edit().putString(key(), "failed").apply(); status = "Turned off: the test failed on this phone"; return }
        }
        if (!AndroidDirectSession.supported || !DirectHdNative.loaded || DirectHdNative.variant() == 0) {
            prefs.edit().putString(key(), "unsupported").apply()
            status = notHere()
            Log.i(TAG, "not usable: $status")
            return
        }
        status = "Testing…"
        val out = File(app.filesDir, RESULT_FILE).also { it.delete() }
        prefs.edit().putString(key(), "started").commit()
        runCatching { app.startService(Intent(app, DirectHdProbeService::class.java)) }.onFailure {
            prefs.edit().remove(key()).apply(); status = "Not tested yet"; started = false; return
        }
        val until = SystemClock.elapsedRealtime() + 10_000
        while (!out.isFile && SystemClock.elapsedRealtime() < until) SystemClock.sleep(150)
        SystemClock.sleep(100)
        val result = runCatching { out.readText().trim() }.getOrDefault("")
        Log.i(TAG, "test result: ${result.ifBlank { "none (the test process died)" }}")
        lastResult = result
        prefs.edit().putString(key() + ":result", result).apply()
        if (result.startsWith("ok")) {
            prefs.edit().putString(key(), "ok").apply()
            ready = true
            status = statusFor(result)
            AndroidDirectSession.forget()
            AndroidDirectSession.knownDirectRates()   // which rates go direct here, tested now while nothing plays
        } else {
            prefs.edit().putString(key(), if (result.startsWith("unsupported")) "unsupported" else "failed").apply()
            status = if (result.startsWith("unsupported")) notHere() else "Turned off: the test failed on this phone"
        }
    }

    private fun notHere(): String = when {
        !AndroidDirectSession.supported -> "Not on this Android version (needs Android 12 or newer)"
        !DirectHdNative.loaded -> "Not available: the app's audio library did not load"
        else -> "Not on this Android version (" + runCatching { DirectHdNative.whyNot() }.getOrDefault("").ifBlank { "unknown" } + ")"
    }
}

/** Runs the Direct HD path once, silently, in its own process (":hdprobe"), and writes what happened. */
class DirectHdProbeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread {
            val out = File(filesDir, DirectHd.RESULT_FILE)
            val result = runCatching {
                if (!DirectHdNative.loaded || DirectHdNative.variant() == 0) "unsupported"
                else "ok " + listOf(48_000, 96_000).joinToString(" ") { hz ->
                    val h = DirectHdNative.open(hz, hz / 2)
                    if (h == 0L) "$hz:refused" else {
                        val direct = DirectHdNative.isDirect(h)
                        // A moment of silence through the whole path: write, play, pause, flush, close.
                        DirectHdNative.setVolume(h, 0f)
                        val silence = ByteArray(hz / 20 * 8)
                        DirectHdNative.write(h, silence, 0, silence.size)
                        DirectHdNative.start(h)
                        Thread.sleep(150)
                        DirectHdNative.position(h)
                        DirectHdNative.pause(h)
                        DirectHdNative.flush(h)
                        DirectHdNative.close(h)
                        "$hz:${if (direct) "direct" else "mixed"}"
                    }
                }
            }.getOrElse { "error ${it.javaClass.simpleName}" }
            runCatching { out.writeText(result) }
            stopSelf()
            Process.killProcess(Process.myPid())
        }.start()
        return START_NOT_STICKY
    }
}

/** Hi-Res Direct through the native Direct HD driver: 32-bit at the song's rate with the DIRECT flag. */
class NativeDirectSession private constructor() : DirectOut {
    override val kind = "android"
    override var outRate = 0
        private set
    override val outBits = 32
    override val outName = "Phone (Direct HD)"
    private var handle = 0L
    private var written = 0L
    private var headBase = 0L
    private var lastHead = 0L
    private var wraps = 0L
    private val soft = SoftGain()

    companion object {
        fun open(): NativeDirectSession? = if (DirectHd.ready) NativeDirectSession() else null

        /** In-process test of one rate (only after the separate-process test proved the driver safe). */
        fun isDirect(hz: Int): Boolean {
            val h = DirectHdNative.open(hz, hz / 10)
            if (h == 0L) return false
            val d = DirectHdNative.isDirect(h)
            DirectHdNative.close(h)
            return d
        }
    }

    override fun startAt(hz: Int): Boolean {
        release()
        var h = DirectHdNative.open(hz, hz * SoftGain.AHEAD_MS / 1000)   // small: its size is the volume knob's delay
        if (h == 0L) return false
        // The direct output takes one stream: right after the last song's stream (or another app's) it can still be
        // busy, and Android then mixes this one (amber in the chain, and quieter: the mixer applies the volume
        // differently). Give it a moment and ask again, up to 3 times.
        var tries = 0
        while (!DirectHdNative.isDirect(h) && tries < 3) {
            DirectHdNative.close(h)
            SystemClock.sleep(300)
            tries++
            h = DirectHdNative.open(hz, hz * SoftGain.AHEAD_MS / 1000)
            if (h == 0L) return false
        }
        if (tries > 0) android.util.Log.i("DirectHD", "$hz Hz: ${if (DirectHdNative.isDirect(h)) "direct" else "still mixed"} after $tries retr${if (tries == 1) "y" else "ies"}")
        handle = h
        outRate = hz
        written = 0; headBase = 0; lastHead = 0; wraps = 0
        // Android's volume is not used here: the app scales the samples itself (SoftGain).
        DirectHdNative.setVolume(h, 1f)
        AndroidDirectSession.lastDirect = DirectHdNative.isDirect(h)
        AndroidDirectSession.lastNative = true
        return true
    }

    private fun head(): Long {
        if (handle == 0L) return 0
        val h = DirectHdNative.position(handle) and 0xFFFFFFFFL
        if (h < lastHead) wraps += 1L shl 32
        lastHead = h
        return h + wraps - headBase
    }

    override fun write(data: ByteArray, offset: Int, length: Int): Int {
        if (handle == 0L) return -1
        val len = length
        val src = soft.prepare(data, offset, len, outRate)
        val n = DirectHdNative.write(handle, src, if (src === data) offset else 0, len)
        if (n > 0) { written += n / 8; soft.wrote(n / 8) }
        return n
    }

    override fun ringFrames(): Long = (written - head()).coerceAtLeast(0)
    override fun framesPlayed(): Long = head()
    override fun underruns(): Long = 0
    override fun maxGapUs(): Long = 0
    override fun isRunning(): Boolean = handle != 0L

    override fun setPaused(p: Boolean) {
        if (handle == 0L) return
        if (p) DirectHdNative.pause(handle) else DirectHdNative.start(handle)
    }

    override fun flush() {
        if (handle == 0L) return
        DirectHdNative.pause(handle)
        DirectHdNative.flush(handle)
        val h = DirectHdNative.position(handle) and 0xFFFFFFFFL
        lastHead = h; wraps = 0; headBase = h; written = 0
    }

    private fun release() {
        if (handle != 0L) {
            DirectHdNative.close(handle)
            handle = 0L
            SystemClock.sleep(250)
        }
    }

    override fun close() = release()
    override fun primeFrames(rate: Int) = SoftGain.prime(rate)

    override fun setVolumeDb(db: Double): Double {
        soft.set(db)
        return db
    }
}
