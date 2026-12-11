package com.hassasin.music

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background

/**
 * Phone-wide sound effects (Dolby Atmos, DTS, Dirac, Android's spatial audio...) that can change the sound on
 * Android's normal output, where the music goes through the phone's mixer. Hi-Res Direct and USB Direct skip them.
 * Where the phone says whether one is switched on, that is shown; otherwise only that it is installed.
 */
object SystemEffects {
    /** [on]: true / false when the phone says, null when it only shows the effect is installed. */
    data class Found(val name: String, val on: Boolean?, val where: String = "")

    private val brands = listOf(
        "dolby" to "Dolby Atmos", "dts" to "DTS Audio", "dirac" to "Dirac", "waves" to "Waves", "maxxaudio" to "Waves MaxxAudio",
        "soundalive" to "Samsung SoundAlive", "mi sound" to "Mi Sound", "misound" to "Mi Sound", "harman" to "Harman",
        "clear audio" to "Sony ClearAudio+", "audiosphere" to "AudioSphere", "histen" to "Huawei Histen", "realme" to "Real Sound",
    )

    fun scan(context: Context): List<Found> {
        val out = LinkedHashMap<String, Found>()
        // 1. Dolby Atmos switches some phones keep in their settings (vivo, iQOO...): per speaker, headphones, Bluetooth.
        fun global(k: String) = runCatching { Settings.Global.getString(context.contentResolver, k) }.getOrNull()
        val dolby = listOf("dolby_speaker_switch" to "speaker", "dolby_head_switch" to "headphones", "dolby_a2sd_switch" to "Bluetooth")
            .mapNotNull { (k, w) -> global(k)?.let { w to (it == "1") } }
        if (dolby.isNotEmpty()) {
            val onFor = dolby.filter { it.second }.map { it.first }
            out["Dolby Atmos"] = Found("Dolby Atmos", onFor.isNotEmpty(), if (onFor.isEmpty()) "" else "on for " + onFor.joinToString(", "))
        }
        // 2. Android's spatial audio (Android 12L and later).
        if (Build.VERSION.SDK_INT >= 32) runCatching {
            val sp = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).spatializer
            if (sp.isAvailable) out["Spatial audio"] = Found("Spatial audio", sp.isEnabled)
        }
        // 3. Effects the phone has installed, by maker.
        runCatching {
            for (d in AudioEffect.queryEffects() ?: emptyArray()) {
                val text = (d.name + " " + d.implementor).lowercase()
                val hit = brands.firstOrNull { text.contains(it.first) }?.second ?: continue
                if (hit !in out) out[hit] = Found(hit, null)
            }
        }
        return out.values.toList()
    }
}

/** The card on the Output screen and in Test my setup. Shows nothing when the phone has no such effects. */
@Composable
fun SystemEffectsCard() {
    val context = LocalContext.current
    val found = remember { SystemEffects.scan(context) }
    if (found.isEmpty()) return
    val anyOn = found.any { it.on == true }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Phone sound effects", style = body(15.sp, FontWeight.Bold))
        found.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (dot, state) = when (f.on) {
                    true -> C.Amber to ("On" + if (f.where.isNotBlank()) " · ${f.where.removePrefix("on for ")}" else "")
                    false -> C.Ok to "Off"
                    null -> C.TextLow to "Installed (the phone doesn't say if it is on)"
                }
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(dot))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = body(13.sp, FontWeight.Bold))
                    Text(state, style = body(12.sp, color = C.TextMid))
                }
            }
        }
        Text(
            (if (anyOn) "These change the sound when music plays through Android's normal output (the phone's mixer). " else "These can change the sound when music plays through Android's normal output (the phone's mixer). ") +
                "Hi-Res Direct and USB Direct skip them. For the purest sound on the normal output, switch them off in the phone's sound settings.",
            style = body(12.sp, color = C.TextMid),
        )
        Text(
            "Open sound settings", style = body(13.sp, FontWeight.Bold, C.AmberText),
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                runCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }.padding(vertical = 6.dp, horizontal = 4.dp),
        )
        Spacer(Modifier.height(2.dp))
    }
}
