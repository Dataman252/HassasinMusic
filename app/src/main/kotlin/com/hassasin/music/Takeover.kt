package com.hassasin.music

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaMetadata
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C as MC
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Takeover: whatever another app plays (YouTube, YouTube Music, …) comes out through Hassasin instead, so it gets
 * the app's output (Hi-Res Direct, USB DAC), its sound settings and its volume knob.
 *
 * How: Android's playback capture (asks for consent every time) hands the app the other apps' sound. It is fed to
 * the player as a live stream ("takeover://live", a WAV of unknown end), so the whole normal path applies. The other
 * app's own sound is silenced with Android's media volume: the app's direct outputs ignore that volume, the other
 * app's normal output follows it. Your own queue is kept and comes back when Takeover stops.
 */
object Takeover {
    private const val TAG = "Takeover"

    /** Debug lines, also to a small file (this phone hides app logs). */
    fun dbg(m: String) {
        Log.i(TAG, m)
        runCatching { val f = java.io.File(ctx.getExternalFilesDir(null), "takeover.log"); if (f.length() > 200_000) f.delete(); f.appendText("${System.currentTimeMillis() % 100000000} $m\n") }
    }
    const val ID = -4242L
    val URI: Uri = Uri.parse("takeover://live")
    private const val CHANNEL = "takeover"
    private const val NOTE_ID = 4242

    /** True while sound is being taken over. */
    val on = MutableStateFlow(false)
    /** The other app's name ("YouTube Music"), when known. */
    val source = MutableStateFlow("")
    val art = MutableStateFlow<Bitmap?>(null)
    @Volatile var artBytes: ByteArray? = null
        private set
    /** Something the listener should do ("lower the media volume"), or null. */
    val note = MutableStateFlow<String?>(null)
    /** The other app can still be heard by itself (Android's media volume is above 0): two copies at once. */
    val loud = MutableStateFlow(false)
    /** Notification access is missing: no song, cover or buttons for the other app. */
    val noAccess = MutableStateFlow(false)

    /**
     * The seek bar's waveform for the other app's song. There is no file to read, so it is drawn from the sound
     * as it is heard: each part of the bar fills in when that part of the song plays (112 bars, like a song's).
     */
    val wave = MutableStateFlow<FloatArray?>(null)
    private const val BARS = 112
    private val waveSum = DoubleArray(BARS)
    private val waveCount = IntArray(BARS)
    private var waveFor = ""
    private val levelLock = Any()
    private var levelSum = 0.0
    private var levelN = 0
    private var lvlSum = 0.0; private var lvlN = 0L; private var lvlAt = 0L

    private fun resetWave(key: String) {
        waveFor = key
        java.util.Arrays.fill(waveSum, 0.0); java.util.Arrays.fill(waveCount, 0)
        wave.value = null
    }

    /** Twice a second: the sound heard since last time goes into the bar at the song's position. */
    private fun feedWave() {
        val (sum, n) = synchronized(levelLock) { val r = levelSum to levelN; levelSum = 0.0; levelN = 0; r }
        if (n > 0) { lvlSum += sum; lvlN += n }
        if (SystemClock.uptimeMillis() - lvlAt > 10_000 && lvlN > 0) {
            dbg("level ${"%.1f".format(10 * kotlin.math.log10(lvlSum / lvlN + 1e-12))} dBFS rms, media volume ${ctx.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)}, app volume ${Dvc.step()}/${Dvc.top()}")
            lvlAt = SystemClock.uptimeMillis(); lvlSum = 0.0; lvlN = 0
        }
        val d = remoteDuration() ?: return
        val pos = remotePosition() ?: return
        val key = "${Sessions.title}|$d"
        if (key != waveFor) resetWave(key)
        if (n == 0 || remotePlaying() != true) return
        // The sound reaches the speaker a little after the other app's clock says; place it a bit earlier.
        val i = (((pos - 200).coerceAtLeast(0)).toDouble() / d * BARS).toInt().coerceIn(0, BARS - 1)
        waveSum[i] += sum; waveCount[i] += n
        val rms = FloatArray(BARS) { if (waveCount[it] == 0) 0f else kotlin.math.sqrt(waveSum[it] / waveCount[it]).toFloat() }
        val peak = rms.maxOrNull()?.coerceAtLeast(1e-4f) ?: return
        wave.value = FloatArray(BARS) { (rms[it] / peak).coerceIn(0f, 1f) }
    }

    @Volatile var active = false
        private set
    @Volatile var rate = 48000
        private set
    @Volatile var float = true
        private set
    val bytesPerFrame get() = if (float) 8 else 4

    private val main = Handler(Looper.getMainLooper())
    private var record: AudioRecord? = null
    private var projection: MediaProjection? = null
    private var thread: Thread? = null
    @Volatile private var generation = 0
    private lateinit var ctx: Context

    // --- the live stream: capture thread writes, the player's reader takes ---
    private val lock = Object()
    private var ring = ByteArray(0)
    private var wPos = 0L
    private var rPos = 0L
    @Volatile private var skipBytes = 0L
    private var lastLower = 0L

    /**
     * Phone output: how the other app is silenced while Hassasin plays its sound.
     * "perapp": the phone's per-app volume slides the other app to 0 (the Volume helper does it); Hassasin plays on
     * Media as normal, at full loudness. "alarm" / "ring" / "assistant": Hassasin plays on that volume channel and
     * the media volume goes to 0. "media": nothing here can silence the other app, both are heard. "direct": Hassasin's
     * own direct output or USB DAC ignores the media volume, which goes to 0.
     */
    val way = MutableStateFlow("")
    /** Why per-app volume is not used this time, when it was wanted ("" = fine). */
    val perAppWhy = MutableStateFlow("")
    @Volatile var sideStream = false
        private set
    private var mediaBefore = -1
    /** Android's Assistant volume channel (hidden constant AudioSystem.STREAM_ASSISTANT). */
    const val STREAM_ASSISTANT = 11

    /** The usage Hassasin plays with while on a side channel (alarm, ringtone or assistant). */
    @Volatile var sideUsage = androidx.media3.common.C.USAGE_ASSISTANT
        private set

    /** The ways in the order Auto tries them. */
    val ORDER = listOf("perapp", "alarm", "ring", "assistant", "media")

    fun speakerOnly(context: Context): Boolean {
        val am = context.getSystemService(AudioManager::class.java)
        val ear = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_LINE_ANALOG,
        ) + (if (Build.VERSION.SDK_INT >= 31) setOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER) else emptySet())
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in ear }
    }
    private fun speakerOnly() = speakerOnly(ctx)

    /** Whether a way can work right now (and if not, why). Null = it can. */
    fun blocked(context: Context, w: String): String? {
        val am = context.getSystemService(AudioManager::class.java)
        val spk = speakerOnly(context)
        return when (w) {
            "perapp" -> when {
                AppVolume.phoneSetting(context) == -1 -> "this phone has no per-app volume"
                AppVolume.phoneSetting(context) != 1 -> "App-specific volume is off"
                !AppVolume.helperOn(context) -> "the Volume helper is off"
                else -> null
            }
            "alarm" -> if (!spk) "alarms would also ring on the speaker; headphones are in" else null
            "ring" -> when {
                !spk -> "ringtones would also ring on the speaker; headphones are in"
                am.ringerMode != AudioManager.RINGER_MODE_NORMAL -> "the phone is on silent or vibrate"
                else -> null
            }
            "assistant" -> when {
                spk -> "speaker only: the phone keeps the Assistant volume at 0 on the speaker"
                am.getStreamVolume(STREAM_ASSISTANT) == 0 -> "the Assistant volume is 0 (raise it in Sound settings)"
                else -> null
            }
            else -> null
        }
    }

    /** The listener picked a channel: use it now (a per-app failure earlier is forgotten, so it is tried again). */
    fun choose(method: String) {
        perAppWhy.value = ""; perAppTries = 0
        AppState.update { it.copy(takeoverMethod = method) }
        if (active) runOnMain { chooseStream() }
    }

    /** The way Takeover would use now on the phone's own output (for Settings). */
    fun wouldUse(context: Context): String {
        val pref = AppState.settings.value.takeoverMethod
        val order = if (pref in ORDER) listOf(pref) + ORDER.filter { it != pref } else ORDER
        return order.first { blocked(context, it) == null }
    }

    private fun pickWay(): String {
        if (ownPath()) return "direct"
        val pref = AppState.settings.value.takeoverMethod
        val order = if (pref in ORDER) listOf(pref) + ORDER.filter { it != pref } else ORDER
        return order.first { w -> if (w == "perapp") perAppWhy.value.isEmpty() && blocked(ctx, w) == null else blocked(ctx, w) == null }
    }

    private fun usageOf(w: String) = when (w) {
        "alarm" -> androidx.media3.common.C.USAGE_ALARM
        "ring" -> androidx.media3.common.C.USAGE_NOTIFICATION_RINGTONE
        else -> androidx.media3.common.C.USAGE_ASSISTANT
    }

    // The side channel's own volume goes to full while it is used, and back when it is not.
    private var sideVol = -1
    private var sideBefore = -1

    private fun useSideVolume(am: AudioManager, stream: Int) {
        if (stream == sideVol) return
        if (sideVol >= 0 && sideBefore >= 0) {
            runCatching { am.setStreamVolume(sideVol, sideBefore, 0) }
            VolumeRestore.want(ctx, sideVol, sideBefore)
        }
        sideVol = stream; sideBefore = -1; sideTarget = -1
        if (stream < 0) return
        sideBefore = VolumeRestore.claim(ctx, stream) ?: am.getStreamVolume(stream)
        runCatching { am.setStreamVolume(stream, am.getStreamMaxVolume(stream), 0) }
        dbg("channel $stream volume $sideBefore -> ${am.getStreamVolume(stream)} (will be put back)")
    }

    private var lastRaise = 0L

    /** The side channel kept at full while Takeover uses it (some phones take the change only every few seconds). */
    private fun raiseSide(am: AudioManager) {
        val st = sideVol
        if (!sideStream || st < 0) return
        val v = am.getStreamVolume(st); val m = am.getStreamMaxVolume(st)
        // Full, unless the listener picked a level on the player's channel slider.
        val target = if (sideTarget >= 0) sideTarget.coerceAtMost(m) else m
        if (v == target || SystemClock.uptimeMillis() - lastRaise < 900) return
        lastRaise = SystemClock.uptimeMillis()
        runCatching { am.setStreamVolume(st, target, 0) }
        if (v < target) runCatching { am.adjustStreamVolume(st, AudioManager.ADJUST_RAISE, 0) }
    }

    /** The level the listener picked for the side channel (-1 = full). */
    private var sideTarget = -1

    /** The phone volume Takeover plays at now; -1 when it is Hassasin's own direct output (its knob sets the level). */
    fun channelStream(w: String = way.value): Int = when (w) {
        "alarm" -> AudioManager.STREAM_ALARM
        "ring" -> AudioManager.STREAM_RING
        "assistant" -> STREAM_ASSISTANT
        "perapp", "media" -> AudioManager.STREAM_MUSIC
        else -> -1
    }

    /** The player's channel slider: sets that volume, and Takeover keeps it there (alarm and ringtone included). */
    fun setChannelVolume(context: Context, stream: Int, index: Int) {
        val am = context.getSystemService(AudioManager::class.java)
        if (stream == sideVol) sideTarget = index
        runCatching { am.setStreamVolume(stream, index, 0) }
    }

    private fun channelNote(am: AudioManager) {
        val w = way.value
        val v = am.getStreamVolume(STREAM_ASSISTANT); val m = am.getStreamMaxVolume(STREAM_ASSISTANT)
        val text = when {
            w == "assistant" && v < m -> "With headphones Takeover plays at the Assistant volume ($v of $m). Raise it in Sound settings for full level."
            w == "media" -> "With headphones Takeover can't silence the other app here: both are heard. Turn on per-app volume in Settings › Takeover, or raise the Assistant volume."
            else -> null
        }
        if (text != null) note.value = text else if (note.value?.startsWith("With headphones Takeover") == true) note.value = null
    }

    /** Picks the way for the current output; switches when the output, headphones or a setting change. */
    private fun chooseStream() {
        if (!active) return
        val am = ctx.getSystemService(AudioManager::class.java)
        val w = pickWay()
        if (w == way.value) { channelNote(am); return }
        val before = way.value
        way.value = w
        dbg("way $before -> $w")
        // The other app stays silenced by its own slider on every channel but "media" (both heard, by choice).
        if (w == "media" && AppVolume.saved.value.isNotEmpty()) AppVolume.restore(ctx) { r -> dbg("per-app put back: ${r.apps} ${r.why}") }
        sideStream = w == "alarm" || w == "ring" || w == "assistant"
        if (sideStream) sideUsage = usageOf(w)
        useSideVolume(am, when (w) { "alarm" -> AudioManager.STREAM_ALARM; "ring" -> AudioManager.STREAM_RING; else -> -1 })
        channelNote(am)
        Playback.takeoverAttrs()
        Dvc.applyNow()
        if (silenceable()) quietOthers() else restoreMedia()
        if (w == "perapp" || (w != "media" && AppVolume.ready(ctx))) silenceApps()
    }

    private var perAppTries = 0

    /** The other apps' sliders to 0; if that does not work, the next way. */
    private fun silenceApps() {
        AppVolume.silence(ctx) { r ->
            dbg("per-app: ok=${r.ok} ${r.apps} (${r.why})")
            if (!active || way.value == "media") return@silence
            when {
                r.ok && r.why == "no other app is playing" && perAppTries++ < 2 -> main.postDelayed({ if (active && way.value != "media") silenceApps() }, 4000)
                !r.ok && way.value == "perapp" -> { perAppWhy.value = r.why; chooseStream() }
            }
        }
    }

    /** The other app changed (a new app started playing): silence it too. */
    internal fun sourceChanged() {
        if (active && way.value != "media" && (way.value == "perapp" || AppVolume.ready(ctx))) { perAppTries = 0; main.postDelayed({ if (active && way.value != "media") silenceApps() }, 800) }
    }

    private fun restoreMedia() {
        if (mediaBefore < 0) return
        val am = ctx.getSystemService(AudioManager::class.java)
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, mediaBefore, 0) }
        VolumeRestore.want(ctx, AudioManager.STREAM_MUSIC, mediaBefore)
        mediaBefore = -1
    }

    /** The other app can be silenced with the media volume without silencing Hassasin. */
    private fun silenceable() = ownPath() || sideStream
    private var lastSkip = 0L

    fun track(title: String = "", artist: String = ""): Track = Track(
        ID, URI, "takeover://live", title.ifBlank { "Takeover" }, artist.ifBlank { source.value.ifBlank { "Sound from your other apps" } },
        "", "", "", 0, 0, 0, 0, "audio/wav", 0, 0, 0, rate, 0,
    )

    fun isTakeover(t: Track?) = t?.id == ID

    /** The other app's package (for its streaming format). */
    fun sourcePackage(): String? = Sessions.controller?.packageName

    /**
     * What the other app streams. Android does not tell other apps the codec, so this is what the service is known to
     * send: [lossy] true = never lossless, false = can be lossless (depends on the user's plan and settings), null = unknown.
     */
    data class SourceFormat(val codec: String, val detail: String, val lossy: Boolean?)

    fun sourceFormat(pkg: String?): SourceFormat {
        val p = pkg.orEmpty().lowercase()
        return when {
            "youtube.music" in p || p.endsWith(".apps.youtube.music") -> SourceFormat("AAC/Opus", "Lossy: AAC or Opus, up to 256 kbps (YouTube Music never streams lossless)", true)
            "youtube" in p -> SourceFormat("Opus/AAC", "Lossy: Opus about 130-160 kbps, or AAC 128 kbps (YouTube never streams lossless)", true)
            "spotify" in p -> SourceFormat("Vorbis/AAC/FLAC", "Lossy Ogg Vorbis / AAC up to 320 kbps, or FLAC up to 24-bit/44.1 kHz with Spotify Lossless switched on", false)
            "apple.android.music" in p -> SourceFormat("AAC/ALAC", "AAC 256 kbps, or ALAC lossless up to 24-bit/192 kHz when Lossless is switched on", false)
            "amazon.mp3" in p || "amazon.music" in p -> SourceFormat("Opus/FLAC", "HD / Ultra HD FLAC up to 24-bit/192 kHz on lossless plans, else Opus/AAC", false)
            "tidal" in p -> SourceFormat("FLAC/AAC", "FLAC up to 24-bit/192 kHz (Max), or AAC", false)
            "qobuz" in p -> SourceFormat("FLAC", "FLAC up to 24-bit/192 kHz, or MP3 320 kbps", false)
            "deezer" in p -> SourceFormat("MP3/FLAC", "MP3 128-320 kbps, or FLAC 16-bit/44.1 kHz on HiFi", false)
            "soundcloud" in p -> SourceFormat("AAC/Opus", "Lossy: AAC 256 kbps (Go+) or Opus/MP3 about 128-160 kbps", true)
            "jiosaavn" in p || "saavn" in p || "gaana" in p || "wynk" in p -> SourceFormat("AAC", "Lossy: AAC up to 320 kbps", true)
            "netflix" in p || "primevideo" in p || "hotstar" in p || "disney" in p -> SourceFormat("AAC/E-AC-3", "Lossy video sound: AAC or Dolby Digital Plus", true)
            else -> SourceFormat("", "Unknown: the app does not tell Android its format", null)
        }
    }

    // --- starting and stopping ---

    fun consentIntent(context: Context): Intent {
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        // The whole screen: sharing "one app" would capture only that app's sound.
        return if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
    }

    /** After the consent dialog: the capture runs in a foreground service (Android requires one). */
    fun startService(context: Context, code: Int, data: Intent) {
        val i = Intent(context, TakeoverService::class.java).putExtra("code", code).putExtra("data", data)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
    }

    /** Called by the service once it is in the foreground. */
    fun begin(context: Context, mp: MediaProjection): Boolean {
        ctx = context.applicationContext
        stopCapture()
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stop() } }
        }, main)
        val rec = openRecord(mp) ?: run { note.value = "Android did not allow the capture."; stop(); return false }
        record = rec
        synchronized(lock) { ring = ByteArray(rate * bytesPerFrame * 2); wPos = 0; rPos = 0; skipBytes = 0 }
        generation++
        val gen = generation
        active = true
        on.value = true
        perAppWhy.value = ""; perAppTries = 0; way.value = ""
        rec.startRecording()
        thread = Thread({ captureLoop(rec, gen) }, "takeover-capture").apply { priority = Thread.MAX_PRIORITY; start() }
        Log.i(TAG, "capturing ${rate} Hz ${if (float) "float" else "16-bit"}")
        Sessions.start(ctx)
        runOnMain {
            chooseStream()
            Playback.takeoverStart(track(Sessions.title, Sessions.artist))
            main.postDelayed({ quietOthers() }, 1500)
            main.postDelayed(drift, 1000)
        }
        return true
    }

    /** Stops Takeover; [restore] puts your own queue back (paused). */
    fun stop(restore: Boolean = true) {
        runOnMain {
            if (!active && projection == null) return@runOnMain
            active = false
            on.value = false
            generation++
            main.removeCallbacks(drift)
            stopCapture()
            Sessions.stop()
            source.value = ""; art.value = null; artBytes = null; note.value = null; loud.value = false; noAccess.value = false
            resetWave("")
            Playback.takeoverStop(restore)
            // Volumes back to how they were before Takeover.
            val am = ctx.getSystemService(AudioManager::class.java)
            sideStream = false
            useSideVolume(am, -1)
            AppVolume.load(ctx)
            if (AppVolume.saved.value.isNotEmpty()) AppVolume.restore(ctx) { r -> dbg("per-app put back: ${r.apps} ${r.why}") }
            way.value = ""
            restoreMedia()
            Dvc.applyNow()
            runCatching { ctx.stopService(Intent(ctx, TakeoverService::class.java)) }
        }
    }

    private fun runOnMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }

    private fun stopCapture() {
        synchronized(lock) { lock.notifyAll() }
        record?.let { r -> runCatching { r.stop() }; r.release() }
        record = null
        thread = null
        projection?.let { p -> projection = null; runCatching { p.stop() } }
    }

    private fun openRecord(mp: MediaProjection): AudioRecord? {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val cfg = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            // Never the app's own sound (that would loop back into itself).
            .excludeUid(Process.myUid())
            .build()
        // 32-bit float first (Android mixes in float); 16-bit where float capture is refused.
        for (enc in intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)) {
            val fmt = AudioFormat.Builder().setEncoding(enc).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, enc)
            val r = runCatching {
                @Suppress("MissingPermission")
                AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(maxOf(min, 48000 * 8 / 5)).setAudioPlaybackCaptureConfig(cfg).build()
            }.getOrNull()
            if (r != null && r.state == AudioRecord.STATE_INITIALIZED) {
                rate = r.sampleRate.takeIf { it > 0 } ?: 48000
                float = enc == AudioFormat.ENCODING_PCM_FLOAT
                return r
            }
            r?.release()
        }
        return null
    }

    private fun captureLoop(rec: AudioRecord, gen: Int) {
        val bpf = bytesPerFrame
        val chunk = rate / 100 * bpf      // 10 ms
        val bb = java.nio.ByteBuffer.allocateDirect(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val tmp = ByteArray(chunk)
        while (gen == generation) {
            bb.clear()
            val n = rec.read(bb, chunk, AudioRecord.READ_BLOCKING)
            if (n <= 0) { if (gen != generation) break; SystemClock.sleep(5); continue }
            val m = n - n % bpf
            // Loudness for the seek bar's waveform (sum of squares of the left+right average).
            var sq = 0.0; var cnt = 0
            if (float) { var k = 0; while (k + 8 <= m) { val v = (bb.getFloat(k) + bb.getFloat(k + 4)) * 0.5; sq += v * v; cnt++; k += 8 } }
            else { var k = 0; while (k + 4 <= m) { val v = (bb.getShort(k) + bb.getShort(k + 2)) / 65536.0; sq += v * v; cnt++; k += 4 } }
            synchronized(levelLock) { levelSum += sq; levelN += cnt }
            bb.get(tmp, 0, m)
            synchronized(lock) {
                for (i in 0 until m) ring[((wPos + i) % ring.size).toInt()] = tmp[i]
                wPos += m
                // Never more than the ring holds: the oldest goes.
                if (wPos - rPos > ring.size) rPos = wPos - ring.size
                lock.notifyAll()
            }
        }
    }

    /**
     * For the player's reader: copies up to [len] bytes. Waits a little for sound; when none comes (nothing playing
     * in the other app), gives silence so the stream keeps going. -1 once Takeover stopped.
     */
    internal fun pull(dst: ByteArray, off: Int, len: Int, atFrame: Boolean, gen: Int): Int {
        val bpf = bytesPerFrame
        synchronized(lock) {
            val until = SystemClock.uptimeMillis() + 40
            while (true) {
                if (!active || gen != generation) return -1
                // Catching up after the queue grew (the two clocks drift): skip whole frames.
                if (skipBytes > 0 && atFrame && rPos % bpf == 0L) {
                    val k = minOf(skipBytes, wPos - rPos).let { it - it % bpf }
                    rPos += k; skipBytes -= k
                    if (wPos - rPos < bpf) skipBytes = 0
                }
                val avail = wPos - rPos
                if (avail > 0) {
                    val n = minOf(len.toLong(), avail).toInt()
                    for (i in 0 until n) dst[off + i] = ring[((rPos + i) % ring.size).toInt()]
                    rPos += n
                    return n
                }
                val left = until - SystemClock.uptimeMillis()
                if (left <= 0 && atFrame) {
                    val n = minOf(len, rate / 100 * bpf).let { it - it % bpf }.coerceAtLeast(minOf(len, bpf))
                    java.util.Arrays.fill(dst, off, off + n, 0)
                    return n
                }
                lock.wait(left.coerceAtLeast(5))
            }
        }
    }

    internal fun currentGeneration() = generation

    /** A WAV header for a stream that does not end (about 3 hours, then the player starts it again). */
    internal fun header(): ByteArray {
        val bpf = bytesPerFrame
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val data = 0xFFFFFFF0L - 0xFFFFFFF0L % bpf
        b.put("RIFF".toByteArray()); b.putInt((data + 36).toInt()); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(if (float) 3 else 1); b.putShort(2)
        b.putInt(rate); b.putInt(rate * bpf); b.putShort(bpf.toShort()); b.putShort(if (float) 32 else 16)
        b.put("data".toByteArray()); b.putInt(data.toInt())
        return b.array()
    }

    /** Keeps the delay short: the capture clock and the output clock never run at exactly the same speed. */
    private val drift = object : Runnable {
        override fun run() {
            if (!active) return
            if (Playback.isReady()) {
                val p = Playback.player
                val ahead = p.bufferedPosition - p.currentPosition
                val now = SystemClock.uptimeMillis()
                if (p.isPlaying && ahead > 600 && now - lastSkip > 3000) {
                    skipBytes = (ahead - 200) * rate / 1000 * bytesPerFrame
                    lastSkip = now
                    Log.i(TAG, "delay ${ahead} ms: catching up")
                }
            }
            watch()
            feedWave()
            main.postDelayed(this, 500)
        }
    }

    /** Twice a second: is the other app still heard by itself, and did notification access arrive? */
    private fun watch() {
        val am = ctx.getSystemService(AudioManager::class.java)
        chooseStream()
        raiseSide(am)
        val wasLoud = loud.value
        loud.value = silenceable() && am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
        // While the other app is heard, the volume keys lower Android's media volume (the phone takes that from a key).
        if (loud.value != wasLoud) Playback.onDvcChanged()
        // vivo takes only a few steps down at a time: keep asking, one step a second, while the other app is heard.
        if (loud.value && SystemClock.uptimeMillis() - lastLower > 900) {
            lastLower = SystemClock.uptimeMillis()
            lowerOnce(am)
        }
        if (!loud.value && note.value?.startsWith("Lower") == true) note.value = null
        val allowed = listenerAllowed(ctx)
        noAccess.value = !allowed
        if (allowed && !Sessions.running) Sessions.start(ctx)
        Sessions.retryArt()
    }

    /**
     * One step down of the media volume. Some phones (vivo) ignore an app's own request, so each way is tried in turn
     * and the one that works is kept: the app's request, Android's "suggested" volume, the other app's own session.
     */
    private var lowerTurn = 0
    private fun lowerOnce(am: AudioManager) {
        val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (before <= 0) return
        // vivo throttles an app's volume requests but takes these two ways now and then; alternate them.
        val viaSession = lowerTurn++ % 2 == 1 && Sessions.controller != null
        runCatching {
            if (viaSession) Sessions.controller?.adjustVolume(AudioManager.ADJUST_LOWER, 0)
            else am.adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER, AudioManager.STREAM_MUSIC, 0)
        }
        main.postDelayed({
            val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (after < before) dbg("media volume $before -> $after by ${if (viaSession) "session" else "suggested"}")
        }, 80)
    }

    private fun ownPath() = UsbLive.active && (UsbLive.kind == "usb" || UsbLive.kind == "android" || UsbLive.kind == "phone")

    /** Android's volume panel, where Media can be slid to 0 (when the phone refuses the app's own request). */
    fun openVolumePanel(context: Context) {
        // Sound settings, not the volume panel: on some phones (vivo) the panel has no Media slider.
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { if (Build.VERSION.SDK_INT >= 29) runCatching { context.startActivity(Intent(android.provider.Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun openAccess(context: Context) {
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * Silences the other app with Android's media volume. Only when the app plays through its own direct output or
     * USB DAC (those ignore media volume); on the phone's normal output that would silence Hassasin too.
     */
    private fun quietOthers() {
        if (!active) return
        if (!silenceable()) return
        val am = ctx.getSystemService(AudioManager::class.java)
        if (mediaBefore < 0) mediaBefore = VolumeRestore.claim(ctx, AudioManager.STREAM_MUSIC) ?: am.getStreamVolume(AudioManager.STREAM_MUSIC)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
        // Some phones (vivo) refuse a jump to 0 but take single steps down, a moment apart.
        var tries = 0
        val step = object : Runnable {
            override fun run() {
                if (!active) return
                val v = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (v > 0 && tries++ < 3) {
                    lowerOnce(am)
                    main.postDelayed(this, 500)
                } else {
                    if (v == 0 && note.value?.startsWith("Lower") == true) note.value = null
                    Log.i(TAG, "media volume now $v after $tries steps")
                }
            }
        }
        main.post(step)
    }

    // --- the other app's song and buttons ---

    fun listenerAllowed(context: Context): Boolean =
        android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")?.contains(context.packageName) == true

    /** The other app's song position (ms), counted on from its last report; null when unknown. */
    fun remotePosition(): Long? {
        val ps = Sessions.controller?.playbackState ?: return null
        if (ps.position < 0) return null
        val run = if (ps.state == PlaybackState.STATE_PLAYING) ((SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime) * ps.playbackSpeed).toLong() else 0L
        val d = remoteDuration()
        return (ps.position + run).let { if (d != null) it.coerceAtMost(d) else it }.coerceAtLeast(0)
    }

    fun remoteDuration(): Long? = Sessions.controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }

    /** Whether the other app is playing; null when unknown (no notification access). */
    fun remotePlaying(): Boolean? = Sessions.controller?.playbackState?.state?.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

    /** Seeks the other app. False when it cannot be reached. */
    fun seek(ms: Long): Boolean {
        val c = Sessions.controller ?: return false
        c.transportControls.seekTo(ms.coerceAtLeast(0))
        return true
    }

    /** Play / pause / next / previous for the other app. False when it cannot be reached (then the app's own player acts). */
    fun control(cmd: String): Boolean {
        val c = Sessions.controller ?: return false
        val t = c.transportControls
        when (cmd) {
            "toggle" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            "play" -> t.play()
            "pause" -> t.pause()
            "next" -> t.skipToNext()
            "previous" -> t.skipToPrevious()
            else -> return false
        }
        return true
    }

    /** The other apps' media sessions (needs notification access): song, cover and buttons. */
    private object Sessions {
        var running = false
        var controller: MediaController? = null
        var title = ""; var artist = ""
        private var msm: MediaSessionManager? = null
        private val cb = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { show() }
            override fun onPlaybackStateChanged(state: PlaybackState?) { pick(); Playback.takeoverTick() }
            override fun onSessionDestroyed() { pick() }
        }
        private val changed = MediaSessionManager.OnActiveSessionsChangedListener { pick() }

        fun start(context: Context) {
            if (!listenerAllowed(context)) return
            val m = context.getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(context, TakeoverListener::class.java)
            if (runCatching { m.addOnActiveSessionsChangedListener(changed, cn, main) }.isFailure) return
            msm = m
            running = true
            main.post { pick() }
        }

        fun stop() {
            runCatching { msm?.removeOnActiveSessionsChangedListener(changed) }
            msm = null
            running = false
            controller?.unregisterCallback(cb); controller = null
            title = ""; artist = ""
        }

        private fun pick() {
            val m = msm ?: return
            val list = runCatching { m.getActiveSessions(ComponentName(ctx, TakeoverListener::class.java)) }.getOrDefault(emptyList())
                .filter { it.packageName != ctx.packageName }
            val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull { it.packageName == controller?.packageName } ?: list.firstOrNull()
            if (best?.sessionToken != controller?.sessionToken) {
                if (best != null && best.packageName != controller?.packageName && controller != null) sourceChanged()
                controller?.unregisterCallback(cb)
                controller = best
                best?.registerCallback(cb, main)
            }
            show()
        }

        private fun show() {
            val c = controller
            val app = c?.packageName?.let { p -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p) } ?: ""
            val md = c?.metadata
            val a = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.ifBlank { null } ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
            // Some apps put the channel in the title field; the description's title is the song then.
            val t = listOfNotNull(md?.getString(MediaMetadata.METADATA_KEY_TITLE), md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE), md?.description?.title?.toString())
                .map { it.trim() }.filter { it.isNotBlank() }.let { l -> l.firstOrNull { !it.equals(a, true) } ?: l.firstOrNull() }.orEmpty()
                .let { videoTitle(it, a) }
            val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val songChanged = t != title || a != artist || app != source.value
            if (songChanged) dbg("song info from ${c?.packageName}: keys ${md?.keySet()?.sorted()}, picture ${bmp?.let { "${it.width}x${it.height}" } ?: "none"}")
            if (!songChanged && (bmp == null || bmp === art.value)) return
            title = t; artist = a; source.value = app
            when {
                bmp != null -> setArt(bmp)
                songChanged -> { setArt(null); findArt(c, md) }
            }
            if (active) Playback.takeoverUpdate(track(t, if (a.isNotBlank()) "$a · $app" else app))
        }

        /** "Artist - Song (Official Music Video)" from video apps becomes "Song". */
        private fun videoTitle(raw: String, artist: String): String {
            var t = raw
            val dash = Regex("\\s+[-–—|]\\s+|:\\s+").find(t)
            if (dash != null) {
                val left = t.substring(0, dash.range.first).trim(); val right = t.substring(dash.range.last + 1).trim()
                if (right.isNotBlank() && (artist.isBlank() || left.equals(artist, true) || left.contains(artist, true) || artist.contains(left, true))) t = right
            }
            t = t.replace(Regex("\\s*[(\\[][^)\\]]*(official|video|audio|lyric|visuali[sz]er|music|hd|4k)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()
            return t.ifBlank { raw }
        }

        private var lastTry = 0L

        /** No cover yet: the other app may post its notification picture a little after the song starts; ask again. */
        fun retryArt() {
            if (art.value != null || controller == null) return
            if (SystemClock.uptimeMillis() - lastTry < 2000) return
            lastTry = SystemClock.uptimeMillis()
            findArt(controller, controller?.metadata)
        }

        private fun setArt(b: Bitmap?) {
            if (b === art.value) return
            art.value = b
            artBytes = b?.let { x -> java.io.ByteArrayOutputStream().also { o -> Bitmap.createScaledBitmap(x, minOf(x.width, 720), minOf(x.height, 720), true).compress(Bitmap.CompressFormat.JPEG, 90, o) }.toByteArray() }
        }

        /**
         * No picture in the song info (YouTube gives a link instead): load the link, or take the large picture from
         * the app's own media notification.
         */
        private fun findArt(c: MediaController?, md: MediaMetadata?) {
            val want = title
            val uri = listOf(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                .firstNotNullOfOrNull { k -> md?.getString(k)?.takeIf { it.isNotBlank() } }
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                var b: Bitmap? = null
                if (uri != null) b = runCatching {
                    val bytes = if (uri.startsWith("http")) Net.bytes(uri) else ctx.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
                    bytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                }.getOrNull()
                if (b == null) b = TakeoverListener.pictureFor(c?.packageName)
                dbg("cover: link ${uri != null}, found ${b?.let { "${it.width}x${it.height}" } ?: "nothing"}")
                main.post { if (title == want && b != null) { setArt(b); if (active) Playback.takeoverUpdate(track(title, if (artist.isNotBlank()) "$artist · ${source.value}" else source.value)) } }
            }
        }
    }
}

/** The player reads "takeover://live" from here, everything else from the normal reader. */
@UnstableApi
class TakeoverAwareDataSourceFactory(context: Context) : DataSource.Factory {
    private val normal = DefaultDataSource.Factory(context)
    override fun createDataSource(): DataSource = object : DataSource {
        private var cur: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
        override fun open(dataSpec: DataSpec): Long {
            val d = if (dataSpec.uri.scheme == "takeover") TakeoverDataSource() else normal.createDataSource()
            listeners.forEach { d.addTransferListener(it) }
            cur = d
            return d.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = cur!!.read(buffer, offset, length)
        override fun getUri(): Uri? = cur?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = cur?.responseHeaders ?: emptyMap()
        override fun close() { cur?.close(); cur = null }
    }
}

@UnstableApi
private class TakeoverDataSource : BaseDataSource(true) {
    private var uri: Uri? = null
    private var head = ByteArray(0)
    private var headPos = 0
    private var out = 0L
    private var gen = 0
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        gen = Takeover.currentGeneration()
        if (!Takeover.active) throw java.io.IOException("Takeover is off")
        head = if (dataSpec.position == 0L) Takeover.header() else ByteArray(0)
        headPos = 0
        out = 0
        opened = true
        transferStarted(dataSpec)
        return MC.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (headPos < head.size) {
            val n = minOf(length, head.size - headPos)
            System.arraycopy(head, headPos, buffer, offset, n)
            headPos += n
            bytesTransferred(n)
            return n
        }
        val n = Takeover.pull(buffer, offset, length, out % Takeover.bytesPerFrame == 0L, gen)
        if (n < 0) return MC.RESULT_END_OF_INPUT
        out += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri
    override fun close() {
        if (opened) { opened = false; transferEnded() }
        uri = null
    }
}

/** Android requires a foreground service of the "media projection" kind for the capture. */
class TakeoverService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { Takeover.stop(); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("takeover") == null)
            nm.createNotificationChannel(NotificationChannel("takeover", "Takeover", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, TakeoverService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "takeover") else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_stat_hassasin)
            .setContentTitle("Takeover is on")
            .setContentText("Other apps' sound plays through Hassasin")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(4242, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(4242, n)
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra("data")
        val mp = data?.let { runCatching { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, it) }.getOrNull() }
        if (mp == null || !Takeover.begin(this, mp)) { Takeover.stop(); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() { Takeover.stop(); super.onDestroy() }
}

/** Only so the app may read other apps' "now playing" (song, cover) and press their buttons during Takeover. */
class TakeoverListener : NotificationListenerService() {
    companion object {
        @Volatile private var instance: TakeoverListener? = null

        /** The big picture in [pkg]'s media notification (YouTube puts the video thumbnail there). */
        fun pictureFor(pkg: String?): Bitmap? {
            val me = instance ?: run { Takeover.dbg("cover: notification reader not connected"); return null }
            if (pkg == null) return null
            val ctx: Context = me
            return runCatching {
                val all = me.activeNotifications
                Takeover.dbg("cover: ${all.size} notifications, ${all.count { it.packageName == pkg }} from $pkg, large icon ${all.filter { it.packageName == pkg }.map { it.notification.getLargeIcon()?.type }}")
                all.filter { it.packageName == pkg }.sortedByDescending { it.postTime }.firstNotNullOfOrNull { sbn ->
                    val n = sbn.notification
                    (n.extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE))
                        ?: n.getLargeIcon()?.loadDrawable(ctx)?.let { d -> (d as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: android.graphics.Bitmap.createBitmap(maxOf(1, d.intrinsicWidth), maxOf(1, d.intrinsicHeight), Bitmap.Config.ARGB_8888).also { bm -> val cv = android.graphics.Canvas(bm); d.setBounds(0, 0, cv.width, cv.height); d.draw(cv) } }
                }
            }.onFailure { Takeover.dbg("cover: failed $it") }.getOrNull()
        }
    }
    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
}

/** Turns Takeover on (microphone permission if needed, then Android's consent) or off. */
@Composable
fun rememberTakeoverToggle(): (Boolean) -> Unit {
    val context = LocalContext.current
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == Activity.RESULT_OK && d != null) Takeover.startService(context, r.resultCode, d)
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) consent.launch(Takeover.consentIntent(context)) else Takeover.note.value = "Takeover needs the microphone permission (Android's rule for capturing sound). Nothing is recorded from the mic."
    }
    return { want ->
        if (!want) Takeover.stop()
        else {
            Takeover.note.value = null
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) consent.launch(Takeover.consentIntent(context))
            else mic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

/** Output screen: the Takeover switch. */
@Composable
fun TakeoverCard() {
    val on by Takeover.on.collectAsState()
    val src by Takeover.source.collectAsState()
    val note by Takeover.note.collectAsState()
    val context = LocalContext.current
    val flip = rememberTakeoverToggle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("TAKEOVER", style = eyebrow())
        SettingRow(
            "Play other apps through Hassasin",
            if (on) "On${if (src.isNotBlank()) " · from $src" else ""}. YouTube, YouTube Music and most apps; some (Spotify, Netflix) block it."
            else "YouTube, YouTube Music and other apps play through this app's output, sound settings and volume knob. Android asks each time.",
            onClick = { flip(!on) },
        ) { Toggle(on, "Takeover") { flip(it) } }
        if (!Takeover.listenerAllowed(context)) Text(
            "Show the song and cover, and let the buttons control the other app: allow notification access",
            style = body(12.sp, FontWeight.Bold, C.AmberText),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }.padding(horizontal = 4.dp, vertical = 6.dp),
        )
        note?.let { Text(it, style = body(12.sp, FontWeight.Bold, C.WarnText), modifier = Modifier.padding(horizontal = 4.dp)) }
    }
}

/** Player: "Takeover · YouTube Music · <channel> ▾ · Stop"; the channel opens a chooser. Plus what still needs doing. */
@Composable
fun TakeoverChip(modifier: Modifier = Modifier) {
    val src by Takeover.source.collectAsState()
    val loud by Takeover.loud.collectAsState()
    val noAccess by Takeover.noAccess.collectAsState()
    val way by Takeover.way.collectAsState()
    val settings by AppState.settings.collectAsState()
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val context = LocalContext.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).raised(RoundedCornerShape(16.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.clickable { open = !open }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Takeover${if (src.isNotBlank()) " · $src" else ""}  ·  ", style = body(12.sp, FontWeight.Bold, C.AmberText))
                WayDot(way)
                Text(" ${TakeoverWays.name(way.ifEmpty { "auto" })} ${if (open) "▴" else "▾"}", style = body(12.sp, FontWeight.Bold, C.TextHi))
            }
            Text("·  Stop", style = body(12.sp, color = C.TextMid), modifier = Modifier.clickable { Takeover.stop() }.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp))
        }
        if (open) WayChooser(way, settings.takeoverMethod) { k -> Takeover.choose(k); open = false }
        if (loud) TakeoverAsk("${src.ifBlank { "The other app" }} still plays aloud too: press volume down until it is silent", "Settings") { Takeover.openVolumePanel(context) }
        if (noAccess) TakeoverAsk("To see the song and cover and use the buttons, allow notification access", "Allow") { Takeover.openAccess(context) }
    }
}

/** Green: the other app is silenced cleanly. Yellow: a side channel (louder, no phone tuning). Red: both apps heard. */
@Composable
private fun WayDot(w: String) {
    val c = when (w) { "perapp", "direct" -> C.Ok; "media" -> C.Limit; "" -> C.TextLow; else -> C.Warn }
    androidx.compose.foundation.layout.Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c))
}

/** Pick the channel Takeover plays on; each shows whether it can work right now. */
@Composable
private fun WayChooser(now: String, picked: String, pick: (String) -> Unit) {
    val context = LocalContext.current
    // Capped and scrolling, so the Takeover bar above it never goes under the status bar.
    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).raised(RoundedCornerShape(16.dp)).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        ChannelVolume(now)
        Text("PLAY TAKEOVER ON", style = eyebrow(), modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp))
        (listOf("auto") + Takeover.ORDER).forEach { k ->
            val why = if (k == "auto") null else Takeover.blocked(context, k)
            val sel = picked == k
            val running = k == now
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)
                    .then(if (running) Modifier.amberSelected(shape) else Modifier).clip(shape)
                    .clickable { pick(k) }.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (k == "auto") androidx.compose.foundation.layout.Box(Modifier.size(7.dp)) else WayDot(if (why == null || running) k else "")
                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(TakeoverWays.name(k), style = body(13.sp, FontWeight.Bold, if (running) C.AmberText else C.TextHi))
                        if (running) Text("  PLAYING NOW", style = mono(10.sp, FontWeight.Bold, C.AmberText))
                    }
                    Text(
                        when {
                            k == "auto" -> if (picked == "auto") "Picks the best one that works, in this order" else "The best one that works, in this order"
                            why != null && !running -> why.replaceFirstChar { it.uppercase() }
                            else -> TakeoverWays.short(k)
                        },
                        style = body(11.sp, color = if (running) C.TextHi.copy(alpha = 0.85f) else C.TextMid),
                    )
                }
                if (sel) Text("✓", style = body(14.sp, FontWeight.Bold, C.AmberText))
            }
        }
        Text("✓ is your choice; the lit row is the channel playing now.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        if (now == "direct") Text("Hassasin plays through its own direct output now, so the other app is silenced with the media volume; the choice applies on the phone's normal output.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** The volume of the channel Takeover plays on, at the top of the chooser. */
@Composable
private fun ChannelVolume(now: String) {
    val context = LocalContext.current
    val am = androidx.compose.runtime.remember { context.getSystemService(AudioManager::class.java) }
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(700); tick++ } }
    tick.let { }
    val stream = Takeover.channelStream(now)
    val label = when (now) { "perapp", "media" -> "Media"; "" -> "—"; else -> TakeoverWays.name(now).removeSuffix(" channel") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text("VOLUME · ${label.uppercase()}", style = eyebrow())
        if (stream < 0) {
            Text(if (now == "direct") "Hassasin's own direct output ignores the phone volumes: use the volume knob on the player." else "Starting…", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(top = 4.dp))
            return@Column
        }
        val max = runCatching { am.getStreamMaxVolume(stream) }.getOrDefault(0)
        val min = if (Build.VERSION.SDK_INT >= 28) runCatching { am.getStreamMinVolume(stream) }.getOrDefault(0) else 0
        val cur = runCatching { am.getStreamVolume(stream) }.getOrDefault(0)
        var drag by androidx.compose.runtime.remember(stream) { androidx.compose.runtime.mutableStateOf<Int?>(null) }
        androidx.compose.runtime.LaunchedEffect(drag) { if (drag != null) { kotlinx.coroutines.delay(1200); drag = null } }
        val shown = drag ?: cur
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Text("$shown / $max", style = mono(13.sp, FontWeight.Bold, C.AmberText), modifier = Modifier.weight(1f))
            Text(Mixer.db(am, stream, shown), style = mono(11.sp, color = C.TextMid))
        }
        if (stream == STREAM_ASSISTANT_PUBLIC) {
            Text("Android doesn't let apps change the Assistant volume: set it in the phone's Sound settings.", style = body(11.sp, color = C.WarnText))
        } else if (max > min) {
            androidx.compose.material3.Slider(
                value = shown.toFloat(),
                onValueChange = { v -> val i = Math.round(v).coerceIn(min, max); if (i != shown) { drag = i; Takeover.setChannelVolume(context, stream, i) } },
                valueRange = min.toFloat()..max.toFloat(),
                steps = (max - min - 1).coerceAtLeast(0),
                colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = C.AmberLight, activeTrackColor = C.Amber, inactiveTrackColor = C.Track),
            )
            if (now == "perapp") Text("Hassasin plays on Media; the other app stays at 0 on its own slider.", style = body(11.sp, color = C.TextLow))
            if (now == "media") Text("Both apps are on Media, so this moves both.", style = body(11.sp, color = C.TextLow))
        }
    }
}

private const val STREAM_ASSISTANT_PUBLIC = Takeover.STREAM_ASSISTANT

@Composable
private fun TakeoverAsk(text: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).raised(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = body(12.sp, color = C.WarnText), modifier = Modifier.weight(1f))
        Text(action, style = body(13.sp, FontWeight.Bold, C.Warn), modifier = Modifier.padding(start = 10.dp))
    }
}


/**
 * Puts volumes back after Takeover, one step at a time (some phones, vivo, take an app's volume change only every
 * few seconds). The targets are saved, so a restore cut short (app closed) finishes on the next start.
 */
object VolumeRestore {
    private const val PREFS = "volume_restore"
    private val last = HashMap<Int, Long>()
    private val tries = HashMap<Int, Int>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun want(ctx: Context, stream: Int, target: Int) {
        if (target < 0) return
        prefs(ctx).edit().putInt("s$stream", target).apply()
        tries[stream] = 0
    }

    /** Takeover starts again before a restore finished: the saved level is still the one to come back to. */
    fun claim(ctx: Context, stream: Int): Int? {
        val p = prefs(ctx)
        if (!p.contains("s$stream")) return null
        val v = p.getInt("s$stream", -1)
        p.edit().remove("s$stream").apply()
        return v.takeIf { it >= 0 }
    }

    /** Called a few times a second; does nothing while Takeover runs or when nothing is pending. */
    fun tick(ctx: Context) {
        if (Takeover.active) return
        val p = prefs(ctx)
        if (p.all.isEmpty()) return
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        for ((key, value) in p.all) {
            val stream = key.removePrefix("s").toIntOrNull() ?: continue
            val target = (value as? Int) ?: continue
            val cur = runCatching { am.getStreamVolume(stream) }.getOrDefault(target)
            val n = tries[stream] ?: 0
            if (cur == target || n > 200) { p.edit().remove(key).apply(); tries.remove(stream); continue }
            val now = android.os.SystemClock.uptimeMillis()
            if (now - (last[stream] ?: 0L) < 900) continue
            last[stream] = now
            tries[stream] = n + 1
            val dir = if (cur < target) android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER
            if (stream == android.media.AudioManager.STREAM_MUSIC) {
                // Media: the "suggested" request is the one vivo takes (now and then).
                if (cur < target) runCatching { am.adjustStreamVolume(stream, android.media.AudioManager.ADJUST_UNMUTE, 0) }
                runCatching { am.adjustSuggestedStreamVolume(dir, stream, 0) }
            } else {
                runCatching { am.setStreamVolume(stream, target, 0) }
                if (runCatching { am.getStreamVolume(stream) }.getOrDefault(target) != target) runCatching { am.adjustStreamVolume(stream, dir, 0) }
            }
        }
    }
}
