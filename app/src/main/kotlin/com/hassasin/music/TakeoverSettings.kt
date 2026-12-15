package com.hassasin.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Settings › Takeover: how the other app is silenced, the one-time setup, and a test of every way. */
object TakeoverWays {
    fun name(w: String) = when (w) {
        "perapp" -> "Per-app volume"
        "alarm" -> "Alarm channel"
        "ring" -> "Ringtone channel"
        "assistant" -> "Assistant channel"
        "media" -> "Media volume"
        "direct" -> "Direct output"
        else -> "Auto"
    }

    /** One line for the player's chooser. */
    fun short(w: String) = when (w) {
        "perapp" -> "Other app's own slider to 0; full loudness, phone tuning"
        "alarm" -> "Alarm volume (full, or what you set above); speaker only, no music tuning"
        "ring" -> "Ringtone volume (full, or what you set above); speaker only"
        "assistant" -> "Assistant volume; headphones"
        "media" -> "Nothing silences the other app; both heard"
        else -> ""
    }

    fun about(w: String) = when (w) {
        "perapp" -> "The phone's own per-app slider takes the other app to 0. Hassasin plays as normal music, full loudness, with the phone's tuning."
        "alarm" -> "Hassasin plays on the alarm volume, set to full; the media volume goes to 0. Speaker only. Loud, without the phone's music tuning."
        "ring" -> "Like the alarm channel, on the ringtone volume. Speaker only, not on silent."
        "assistant" -> "With headphones: Hassasin plays on the Assistant volume; the media volume goes to 0."
        "media" -> "Nothing silences the other app: both are heard. Pause or mute it there."
        else -> ""
    }
}

object TakeoverTest {
    /** status: "works", "skipped", "failed". */
    data class Line(val way: String, val status: String, val detail: String)

    val lines = MutableStateFlow<List<Line>>(emptyList())
    val running = MutableStateFlow(false)
    val volumes = MutableStateFlow("")
    private val main = Handler(Looper.getMainLooper())

    private fun add(l: Line) { lines.value = lines.value + l }

    fun run(context: Context) {
        if (running.value) return
        val ctx = context.applicationContext
        lines.value = emptyList()
        ChannelScan.run(ctx)
        if (Takeover.active) { add(Line("", "skipped", "Stop Takeover first: the test uses the same volumes.")); return }
        running.value = true
        val why = Takeover.blocked(ctx, "perapp")
        if (why != null) { add(Line("perapp", "skipped", why.replaceFirstChar { it.uppercase() } + ".")); channels(ctx); return }
        AppVolume.silence(ctx) { r ->
            when {
                !r.ok -> { add(Line("perapp", "failed", "Didn't silence: ${r.why}.")); AppVolume.restore(ctx) { channels(ctx) } }
                r.apps.isEmpty() && r.why == "no other app is playing" -> { add(Line("perapp", "skipped", "No other app is playing. Start a song in another app, then test again.")); channels(ctx) }
                r.apps.isEmpty() -> { add(Line("perapp", "works", "The other apps are already at 0 %.")); channels(ctx) }
                else -> main.postDelayed({
                    AppVolume.restore(ctx) { b ->
                        add(Line("perapp", if (b.ok) "works" else "failed",
                            "Slid ${r.apps.joinToString()} to 0 % and back." + if (b.ok) "" else " Putting it back: ${b.why}."))
                        channels(ctx)
                    }
                }, 1500)
            }
        }
    }

    /** Each volume channel: a short soft beep on it at full volume, then the volume back where it was. */
    private fun channels(ctx: Context) = Thread {
        val am = ctx.getSystemService(AudioManager::class.java)
        for ((w, usage, stream) in listOf(
            Triple("alarm", AudioAttributes.USAGE_ALARM, AudioManager.STREAM_ALARM),
            Triple("ring", AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioManager.STREAM_RING),
            Triple("assistant", AudioAttributes.USAGE_ASSISTANT, Takeover.STREAM_ASSISTANT),
        )) {
            val why = Takeover.blocked(ctx, w)
            if (why != null) { main.post { add(Line(w, "skipped", why.replaceFirstChar { it.uppercase() } + ".")) }; continue }
            val l = beep(ctx, am, w, usage, stream)
            main.post { add(l) }
        }
        main.post {
            add(Line("media", "last", "Always there: both apps are heard."))
            volumes.value = volumesNow(ctx)
            running.value = false
        }
    }.start()

    private fun beep(ctx: Context, am: AudioManager, w: String, usage: Int, stream: Int): Line {
        val before = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream)
        // The assistant volume can't be set by an app; alarm and ringtone go to full like in Takeover.
        if (w != "assistant") runCatching { am.setStreamVolume(stream, max, 0) }
        val level = am.getStreamVolume(stream)
        val out = runCatching {
            val sr = 48000; val n = sr * 6 / 10; val buf = ShortArray(n * 2)
            for (i in 0 until n) {
                val env = minOf(1.0, i / 2400.0, (n - i) / 2400.0)
                val v = (Math.sin(2 * Math.PI * 660 * i / sr) * 0.03 * env * 32767).toInt().toShort(); buf[2 * i] = v; buf[2 * i + 1] = v
            }
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(buf.size * 2).build()
            t.write(buf, 0, buf.size); t.play()
            Thread.sleep(400)
            val played = t.playbackHeadPosition
            val dev = t.routedDevice
            Thread.sleep(300)
            t.stop(); t.release()
            Triple(played, dev, sr)
        }
        if (w != "assistant") {
            runCatching { am.setStreamVolume(stream, before, 0) }
            if (am.getStreamVolume(stream) != before) VolumeRestore.want(ctx, stream, before)
        }
        val (played, dev, _) = out.getOrNull() ?: return Line(w, "failed", "Android refused the sound: ${out.exceptionOrNull()?.message}.")
        if (played <= 0 || dev == null) return Line(w, "failed", "The sound did not play (nothing reached an output).")
        val db = if (Build.VERSION.SDK_INT >= 28) runCatching { am.getStreamVolumeDb(stream, level, dev.type) }.getOrNull() else null
        val where = when (dev.type) { AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"; AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headphones"; else -> dev.productName?.toString() ?: "output" }
        val rate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "48000"
        val dbText = db?.let { if (it.isInfinite()) "silent" else "%.0f dB".format(it) } ?: "?"
        val status = if (db != null && db.isInfinite()) "failed" else "works"
        return Line(w, status, "Volume $level of $max ($dbText) · $where · mixed at ${rate.toInt() / 1000} kHz")
    }

    fun volumesNow(ctx: Context): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        fun v(s: Int) = "${am.getStreamVolume(s)}/${am.getStreamMaxVolume(s)}"
        return "Media ${v(AudioManager.STREAM_MUSIC)} · Alarm ${v(AudioManager.STREAM_ALARM)} · Ringtone ${v(AudioManager.STREAM_RING)} · Assistant ${v(Takeover.STREAM_ASSISTANT)}"
    }
}

/**
 * Every sound channel Android has, on any phone: its volume, how loud it is (dB now and at full), where it plays,
 * the mixer's rate and whether a track on it is mixed or could go direct. Plays silence only, changes nothing.
 */
object ChannelScan {
    data class Ch(val name: String, val level: String, val detail: String)

    val rows = MutableStateFlow<List<Ch>>(emptyList())
    val running = MutableStateFlow(false)

    private val USAGES = listOf(
        "Media (music, video)" to AudioAttributes.USAGE_MEDIA,
        "Game" to AudioAttributes.USAGE_GAME,
        "Alarm" to AudioAttributes.USAGE_ALARM,
        "Ringtone" to AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
        "Notification" to AudioAttributes.USAGE_NOTIFICATION,
        "Event (reminders)" to AudioAttributes.USAGE_NOTIFICATION_EVENT,
        "System sounds" to AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
        "Navigation voice" to AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
        "Accessibility" to AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
        "Assistant" to AudioAttributes.USAGE_ASSISTANT,
        "Call voice" to AudioAttributes.USAGE_VOICE_COMMUNICATION,
        "Call tones (DTMF)" to AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
        "Unknown" to AudioAttributes.USAGE_UNKNOWN,
    )

    private fun streamName(s: Int) = when (s) {
        AudioManager.STREAM_MUSIC -> "Media"; AudioManager.STREAM_ALARM -> "Alarm"; AudioManager.STREAM_RING -> "Ringtone"
        AudioManager.STREAM_NOTIFICATION -> "Notification"; AudioManager.STREAM_SYSTEM -> "System"; AudioManager.STREAM_VOICE_CALL -> "Call"
        AudioManager.STREAM_DTMF -> "Dial tones"; AudioManager.STREAM_ACCESSIBILITY -> "Accessibility"; Takeover.STREAM_ASSISTANT -> "Assistant"
        else -> "stream $s"
    }

    fun run(context: Context) {
        if (running.value) return
        val ctx = context.applicationContext
        running.value = true; rows.value = emptyList()
        Thread {
            val am = ctx.getSystemService(AudioManager::class.java)
            val music = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            for ((name, usage) in USAGES) {
                val r = runCatching { probe(am, name, usage, music) }.getOrElse { Ch(name, "silent", "Android refused a track here: ${it.message}") }
                rows.value = rows.value + r
            }
            running.value = false
        }.start()
    }

    private fun probe(am: AudioManager, name: String, usage: Int, music: Int): Ch {
        val attrs = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val stream = attrs.volumeControlStream
        val vol = runCatching { am.getStreamVolume(stream) }.getOrDefault(-1)
        val max = runCatching { am.getStreamMaxVolume(stream) }.getOrDefault(-1)
        // A silent track: where Android sends this channel, at what rate, with what buffer.
        val sr = 48000
        val fmt = AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val frames = sr * 3 / 10
        val t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(frames * 4).build()
        t.write(ShortArray(frames * 2), 0, frames * 2); t.play()
        Thread.sleep(250)
        val dev = t.routedDevice
        val played = t.playbackHeadPosition
        t.stop(); t.release()
        val mixRate = runCatching { AudioTrack.getNativeOutputSampleRate(stream) }.getOrDefault(0)
        val devType = dev?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        fun db(i: Int) = if (Build.VERSION.SDK_INT >= 28 && i >= 0) runCatching { am.getStreamVolumeDb(stream, i, devType) }.getOrNull() else null
        val now = db(vol); val top = db(max)
        fun f(x: Float?) = when { x == null -> "?"; x.isInfinite() -> "silent"; else -> "%.0f dB".format(x) }
        // Direct (not mixed): only when the phone has an output that takes this channel's sound untouched.
        val direct = if (Build.VERSION.SDK_INT >= 29) listOf(192000, 96000, 48000).firstOrNull { rate ->
            listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_16BIT).any { enc ->
                runCatching { AudioTrack.isDirectPlaybackSupported(AudioFormat.Builder().setSampleRate(rate).setEncoding(enc).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(), attrs) }.getOrDefault(false)
            }
        } else null
        val where = when (dev?.type) {
            null -> "no output"; AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"; AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"; AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth call"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headphones"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"; else -> dev.productName?.toString() ?: "output"
        }
        val follows = stream == AudioManager.STREAM_MUSIC && usage != AudioAttributes.USAGE_MEDIA
        val level = when {
            played <= 0 || dev == null -> "silent"
            vol == 0 || now?.isInfinite() == true -> "silent"
            now != null && now < -20f -> "quiet"
            else -> "loud"
        }
        // A normal track always goes through the phone's mixer; "direct" is only what the phone says it could offer.
        val mix = "mixed${if (mixRate > 0) " at ${mixRate / 1000} kHz" else ""}"
        val offer = if (direct != null) "Phone offers a direct output up to ${direct / 1000} kHz for this channel (only used when an app asks for it, like Hi-Res Direct)" else "No direct output for this channel: always mixed"
        val detail = buildString {
            append("${streamName(stream)} volume $vol of $max · ${f(now)} now, ${f(top)} at full\n")
            append("$where · $mix\n$offer")
            if (follows) append("\nFollows the Media volume, so it can't play louder than Media")
            if (played <= 0) append("\nThe track did not start: this channel is blocked here")
        }
        return Ch(name, level, detail)
    }
}

private fun statusColor(st: String) = when (st) { "works", "ready", "loud" -> C.Ok; "failed", "silent" -> C.Limit; else -> C.Warn }
private fun statusText(st: String) = when (st) { "works" -> "Works"; "ready" -> "Ready"; "failed" -> "Didn't work"; "skipped" -> "Skipped"; "fallback" -> "Fallback"; "last" -> "Last resort"; "loud" -> "Full"; "quiet" -> "Quiet"; "silent" -> "Silent"; else -> "Needs setup" }

@Composable
private fun StatusPill(st: String) {
    val c = statusColor(st)
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(5.dp))
        Text(statusText(st), style = body(11.sp, FontWeight.Bold, c))
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.height(36.dp).amberSelected(shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, style = body(12.sp, FontWeight.Bold, C.AmberText))
    }
}

@Composable
private fun WideButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().height(50.dp).then(if (enabled) Modifier.amberSelected(shape) else Modifier.raised(shape, 2.dp)).clip(shape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = body(14.sp, FontWeight.Bold, if (enabled) C.AmberText else C.TextLow)) }
}

fun LazyListScope.takeoverItems(s: AppSettings, ctx: Context) {
    item {
        // Re-read the phone's settings every second (they change in other screens).
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
        val on by Takeover.on.collectAsState()
        val wayNow by Takeover.way.collectAsState()
        val perWhy by Takeover.perAppWhy.collectAsState()
        tick.let { }
        val w = if (on && wayNow.isNotEmpty()) wayNow else Takeover.wouldUse(ctx)
        val good = w == "perapp" || w == "direct"
        Column(Modifier.fillMaxWidth().recessed(RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (on) "SILENCING THE OTHER APP WITH" else "TAKEOVER WILL SILENCE THE OTHER APP WITH", style = eyebrow())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(TakeoverWays.name(w), style = body(22.sp, FontWeight.Bold, C.AccentWhite), modifier = Modifier.weight(1f))
                StatusPill(if (good) "ready" else if (w == "media") "failed" else "fallback")
            }
            Text(if (w == "direct") "Hassasin's own direct output ignores the media volume, so the media volume goes to 0." else TakeoverWays.about(w), style = body(12.sp, color = C.TextMid))
            if (on && perWhy.isNotEmpty() && s.takeoverMethod in listOf("auto", "perapp")) Text("Per-app volume didn't work this time: $perWhy.", style = body(12.sp, color = C.WarnText))
        }
    }
    item { Text("ONE-TIME SETUP", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
        tick.let { }
        val phone = AppVolume.phoneSetting(ctx)
        val helper = AppVolume.helperOn(ctx) && AppVolume.service != null
        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("App-specific volume", style = body(14.sp, FontWeight.Bold)); Spacer(Modifier.width(8.dp)); StatusPill(when (phone) { 1 -> "ready"; -1 -> "skipped"; else -> "setup" }) }
                    Text(when (phone) {
                        1 -> "On. The phone gives each app its own slider."
                        -1 -> "This phone has no per-app volume (found on vivo). The other ways still work."
                        else -> "In Sound settings, turn on App-specific volume (vivo: Settings › Sound & vibration)."
                    }, style = body(12.sp, color = C.TextMid))
                }
                if (phone == 0) SmallButton("Open") { AppVolume.openSoundSettings(ctx) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Volume helper", style = body(14.sp, FontWeight.Bold)); Spacer(Modifier.width(8.dp)); StatusPill(if (helper) "ready" else "setup") }
                    Text(if (helper) "On. It moves the other app's slider only while Takeover runs, and puts it back."
                    else "Turn on \"Hassasin Music Takeover volume\" in Accessibility (Downloaded apps). It only moves volume sliders.", style = body(12.sp, color = C.TextMid))
                }
                if (!helper) SmallButton("Turn on") { AppVolume.openHelperSettings(ctx) }
            }
        }
    }
    item { Text("METHOD", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item {
        ChoiceRow("Silence the other app with", listOf("auto" to "Auto", "perapp" to "Per-app volume", "alarm" to "Alarm channel", "ring" to "Ringtone channel", "assistant" to "Assistant channel", "media" to "Media volume"), s.takeoverMethod,
            if (s.takeoverMethod == "auto") "Auto uses the first way that works, in the order below, and moves to the next by itself if one stops working mid-song."
            else "${TakeoverWays.about(s.takeoverMethod)} If it can't work right now, Takeover moves on in the order below.") { k -> Takeover.choose(k) }
    }
    item { Text(if (s.takeoverMethod == "auto") "ORDER AUTO TRIES" else "ORDER", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
        tick.let { }
        val order = if (s.takeoverMethod in Takeover.ORDER) listOf(s.takeoverMethod) + Takeover.ORDER.filter { it != s.takeoverMethod } else Takeover.ORDER
        Column(Modifier.fillMaxWidth().raised().padding(vertical = 6.dp)) {
            order.forEachIndexed { i, w ->
                val why = Takeover.blocked(ctx, w)
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(C.Track), contentAlignment = Alignment.Center) { Text("${i + 1}", style = mono(11.sp, FontWeight.Bold, C.TextHi)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(TakeoverWays.name(w), style = body(14.sp, FontWeight.Bold))
                        Text(why?.replaceFirstChar { it.uppercase() } ?: if (w == "media") "Always there; both apps are heard" else "Can be used now", style = body(11.sp, color = C.TextMid))
                    }
                    StatusPill(if (why == null) (if (w == "media") "last" else "ready") else if (w == "perapp") "setup" else "skipped")
                }
            }
        }
    }
    item {
        val running by TakeoverTest.running.collectAsState()
        val lines by TakeoverTest.lines.collectAsState()
        val vols by TakeoverTest.volumes.collectAsState()
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WideButton(if (running) "Testing…" else if (lines.isEmpty()) "Test the methods" else "Test again", !running) { TakeoverTest.run(ctx) }
            if (lines.isEmpty() && !running) Text("Start a song in another app first. Each way is tried: the other app's slider goes to 0 and back, and each channel plays a short soft beep. Volumes are put back after.", style = body(12.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 4.dp))
            if (lines.isNotEmpty()) Column(Modifier.fillMaxWidth().raised().padding(vertical = 6.dp)) {
                lines.forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(if (l.way.isEmpty()) "Test" else TakeoverWays.name(l.way), style = body(14.sp, FontWeight.Bold))
                            Text(l.detail, style = body(12.sp, color = C.TextMid))
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(l.status)
                    }
                }
                if (vols.isNotEmpty() && !running) Text("VOLUMES NOW  $vols", style = mono(10.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
    item {
        val rows by ChannelScan.rows.collectAsState()
        val scanning by ChannelScan.running.collectAsState()
        Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ALL SOUND CHANNELS ON THIS PHONE", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            if (rows.isEmpty()) {
                WideButton(if (scanning) "Scanning…" else "Scan all channels", !scanning) { ChannelScan.run(ctx) }
                Text("Every channel Android has, even silent ones: its volume, how loud it is now and at full, where it plays, and whether it is mixed or can go direct. Plays silence only and changes nothing.", style = body(12.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 4.dp))
            } else Column(Modifier.fillMaxWidth().raised().padding(vertical = 6.dp)) {
                rows.forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = body(14.sp, FontWeight.Bold))
                            Text(c.detail, style = mono(11.sp, color = C.TextMid))
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(c.level)
                    }
                }
                if (scanning) Text("Scanning…", style = body(12.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                else Text("Full / Quiet / Silent is the loudness at the volume set now. Dial tones and system sounds often share the Ringtone volume; Accessibility often follows Media.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
            if (rows.isNotEmpty() && !scanning) WideButton("Scan again") { ChannelScan.run(ctx) }
        }
    }
    item {
        val saved by AppVolume.saved.collectAsState()
        LaunchedEffect(Unit) { AppVolume.load(ctx) }
        Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            WideButton("Put other apps' volume back", saved.isNotEmpty() && !Takeover.active) { AppVolume.restore(ctx) }
            Text(if (saved.isEmpty()) "Nothing waiting: every slider Takeover moved is back where it was."
            else "Waiting: ${saved.entries.joinToString { "${it.key} to ${it.value} %" }}. A slider shows only while its app plays, so play it, then tap this (or just press a volume key).",
                style = body(12.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}
