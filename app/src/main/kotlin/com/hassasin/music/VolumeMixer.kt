package com.hassasin.music

import android.app.NotificationManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Volume mixer: every phone volume, set from inside the app, and (with per-app volume and the Volume helper) every
 * playing app's own level.
 */
object Mixer {
    data class Ch(val name: String, val stream: Int, val note: String = "")

    val CHANNELS = listOf(
        Ch("Media", AudioManager.STREAM_MUSIC, "Music, videos and games"),
        Ch("Alarm", AudioManager.STREAM_ALARM),
        Ch("Ringtone", AudioManager.STREAM_RING, "At 0 the phone goes to vibrate"),
        Ch("Notification", AudioManager.STREAM_NOTIFICATION),
        Ch("Call", AudioManager.STREAM_VOICE_CALL, "The other person's voice in calls"),
        Ch("System sounds", AudioManager.STREAM_SYSTEM, "Taps, keyboard, screen lock"),
        Ch("Dial tones", AudioManager.STREAM_DTMF, "Keypad tones in the dialer"),
        Ch("Accessibility", AudioManager.STREAM_ACCESSIBILITY, "Screen reader voice"),
        Ch("Assistant", Takeover.STREAM_ASSISTANT, "Voice assistant"),
    )

    fun db(am: AudioManager, stream: Int, index: Int): String {
        if (Build.VERSION.SDK_INT < 28) return ""
        val dev = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET) }?.type
            ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val d = runCatching { am.getStreamVolumeDb(stream, index, dev) }.getOrNull() ?: return ""
        return if (d.isInfinite()) "silent" else "%.0f dB".format(d)
    }

    /** Why a change did not take, best guess. */
    fun why(ctx: Context, stream: Int): String {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val dnd = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        return when {
            stream == Takeover.STREAM_ASSISTANT -> "Android doesn't let apps change this one; use the phone's Sound settings."
            stream == AudioManager.STREAM_ACCESSIBILITY && !AppVolume.helperOn(ctx) -> "Turn on the Volume helper to change this."
            (stream == AudioManager.STREAM_RING || stream == AudioManager.STREAM_NOTIFICATION || stream == AudioManager.STREAM_SYSTEM) && dnd -> "Do Not Disturb is on; it holds this volume."
            else -> "The phone didn't take the change."
        }
    }
}

@Composable
private fun StreamRow(ctx: Context, ch: Mixer.Ch, tick: Int) {
    val am = remember { ctx.getSystemService(AudioManager::class.java) }
    tick.let { }
    val max = runCatching { am.getStreamMaxVolume(ch.stream) }.getOrDefault(0)
    val min = if (Build.VERSION.SDK_INT >= 28) runCatching { am.getStreamMinVolume(ch.stream) }.getOrDefault(0) else 0
    val now = runCatching { am.getStreamVolume(ch.stream) }.getOrDefault(0)
    var drag by remember { mutableStateOf<Int?>(null) }
    var err by remember { mutableStateOf("") }
    val shown = drag ?: now
    LaunchedEffect(drag) {
        val d = drag ?: return@LaunchedEffect
        delay(700)
        val got = am.getStreamVolume(ch.stream)
        err = if (got != d) Mixer.why(ctx, ch.stream) else ""
        drag = null
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(ch.name, style = body(14.sp, FontWeight.Bold))
                if (ch.note.isNotEmpty()) Text(ch.note, style = body(11.sp, color = C.TextLow))
            }
            Text("$shown / $max", style = mono(12.sp, FontWeight.Bold, C.AmberText))
            Spacer(Modifier.width(8.dp))
            Text(Mixer.db(am, ch.stream, shown), style = mono(11.sp, color = C.TextMid))
        }
        if (max > min) Slider(
            value = shown.toFloat(),
            onValueChange = { v ->
                val i = Math.round(v).coerceIn(min, max)
                if (i != shown) { drag = i; runCatching { am.setStreamVolume(ch.stream, i, 0) }.onFailure { err = it.message ?: Mixer.why(ctx, ch.stream) } }
            },
            valueRange = min.toFloat()..max.toFloat(),
            steps = (max - min - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(thumbColor = C.AmberLight, activeTrackColor = C.Amber, inactiveTrackColor = C.Track),
        )
        if (err.isNotEmpty()) Text(err, style = body(11.sp, color = C.WarnText))
    }
}

@Composable
private fun AppRow(ctx: Context, label: String, pct: Int, own: Boolean) {
    var drag by remember { mutableStateOf<Int?>(null) }
    var msg by remember { mutableStateOf("") }
    LaunchedEffect(drag) {
        val d = drag ?: return@LaunchedEffect
        delay(600)
        msg = "Setting…"
        AppVolume.set(ctx, label, d) { r -> msg = if (r.ok) "" else "Didn't change: ${r.why}."; drag = null }
    }
    val shown = drag ?: pct
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label + if (own) " (this app)" else "", style = body(14.sp, FontWeight.Bold), modifier = Modifier.weight(1f))
            Text("$shown %", style = mono(12.sp, FontWeight.Bold, C.AmberText))
        }
        Slider(
            value = shown.toFloat(),
            onValueChange = { v -> drag = (Math.round(v / 10f) * 10).coerceIn(0, 100) },
            valueRange = 0f..100f, steps = 9,
            colors = SliderDefaults.colors(thumbColor = C.AmberLight, activeTrackColor = C.Amber, inactiveTrackColor = C.Track),
        )
        if (msg.isNotEmpty()) Text(msg, style = body(11.sp, color = if (msg.startsWith("Didn't")) C.WarnText else C.TextLow))
    }
}

fun LazyListScope.mixerItems(s: AppSettings, ctx: Context) {
    item { Text("ON THE PLAYER", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
    item { SettingRow("Two-finger volume twist", "On the player, put two fingers down and twist: clockwise is louder. A steel knob shows the exact volume", onClick = { val v = !(s.fiveFingerVolume); AppState.update { it.copy(fiveFingerVolume = v) } }) { Toggle(s.fiveFingerVolume, "Two-finger volume twist") { v -> AppState.update { it.copy(fiveFingerVolume = v) } } } }
    item { Text("PHONE VOLUMES", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
        Column(Modifier.fillMaxWidth().raised().padding(vertical = 8.dp)) {
            Mixer.CHANNELS.forEach { StreamRow(ctx, it, tick) }
            Text("Some phones tie volumes together (on vivo, Dial tones and System sounds follow Ringtone, Accessibility follows Media): moving one moves the other.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
    }
    item {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
        tick.let { }
        val am = ctx.getSystemService(AudioManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val mode = am.ringerMode
        var err by remember { mutableStateOf("") }
        ChoiceRow("Ring mode", listOf("2" to "Sound", "1" to "Vibrate", "0" to "Silent"), mode.toString(),
            err.ifEmpty { "Silent needs Do Not Disturb access on most phones." }) { k ->
            val m = k.toInt()
            err = if (m == AudioManager.RINGER_MODE_SILENT && !nm.isNotificationPolicyAccessGranted) "Silent needs Do Not Disturb access for Hassasin Music (Settings › Apps › Special access)."
            else runCatching { am.ringerMode = m; "" }.getOrElse { "The phone refused: ${it.message}" }
        }
    }
    item { Text("APPS PLAYING NOW", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item {
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
        tick.let { }
        val levels by AppVolume.levels.collectAsState()
        val phone = AppVolume.phoneSetting(ctx)
        val ready = AppVolume.ready(ctx)
        var reading by remember { mutableStateOf(false) }
        var msg by remember { mutableStateOf("") }
        val own = remember { AppVolume.ownLabel(ctx) }
        fun readNow() { reading = true; msg = ""; AppVolume.read(ctx) { r -> reading = false; msg = if (r.ok) "" else r.why.replaceFirstChar { it.uppercase() } + "." } }
        LaunchedEffect(ready) { if (ready) readNow() }
        Column(Modifier.fillMaxWidth().raised().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                phone == -1 -> Text("This phone has no per-app volume (found on vivo), so apps can't be set one by one here.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(14.dp))
                !ready -> Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Each playing app gets its own slider here once App-specific volume${if (phone == 1) " is on (done)" else ""} and the Volume helper are on.", style = body(12.sp, color = C.TextMid))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (phone != 1) Chip("App-specific volume", false) { AppVolume.openSoundSettings(ctx) }
                        if (!AppVolume.helperOn(ctx)) Chip("Volume helper", false) { AppVolume.openHelperSettings(ctx) }
                    }
                }
                else -> {
                    if (levels.isEmpty() && !reading) Text("No app is playing right now. Start one, then read again.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                    levels.toSortedMap().forEach { (label, pct) -> AppRow(ctx, label, pct, label == own) }
                    if (msg.isNotEmpty()) Text(msg, style = body(11.sp, color = C.WarnText), modifier = Modifier.padding(horizontal = 14.dp))
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { Chip(if (reading) "Reading…" else "Read again", false) { if (!reading) readNow() } }
                    Text("The phone lists an app only while it plays. Reading or moving a slider shows the phone's volume panel for a moment; levels move in 10 % steps.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                }
            }
        }
    }
}
