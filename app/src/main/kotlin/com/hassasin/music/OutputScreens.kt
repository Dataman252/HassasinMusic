package com.hassasin.music

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ACTION_USB_PERMISSION = "com.hassasin.music.USB_PERMISSION"

@Composable
fun OutputScreen(nav: Nav, sheet: Boolean = false) {
    val st by Playback.state.collectAsState()
    val s by AppState.settings.collectAsState()
    val context = LocalContext.current
    val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { Playback.onDacMaybeChanged() } }
        val f = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(r, f)
        onDispose { context.unregisterReceiver(r) }
    }
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    ScreenShell(sheet, Color(0xFF3A1E08), C.Amber) {
        LazyColumn(Modifier.fillMaxSize().then(if (sheet) Modifier else Modifier.statusBarsPadding()), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (!sheet) item {
                Header("Output", { nav.back() }) {
                    when {
                        st.usb && st.untouched -> StatusDot("Bit-perfect")
                        st.usb -> StatusDot("32-bit effects", C.Amber, C.AmberText)
                        else -> StatusDot("Phone", C.TextLow, C.TextMid)
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutputChainCard()
                    SystemEffectsCard()
                    Text("OUTPUT", style = eyebrow())
                    Outputs.shown().filter { !it.more }.forEach { m -> OutputChoice(m, s.output == m.key) { Playback.setOutput(m.key) } }
                    var more by remember { mutableStateOf(Outputs.of(s.output).more) }
                    Text(
                        if (more) "Fewer options" else "More options",
                        style = body(13.sp, FontWeight.Bold, C.AmberText),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { more = !more }.padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    if (more) Outputs.shown().filter { it.more }.forEach { m -> OutputChoice(m, s.output == m.key) { Playback.setOutput(m.key) } }
                    TakeoverCard()
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    VolumeDial(s.dacVolumeDb, s.dacMaxDb, enabled = st.usb) { Playback.setDacVolume(it) }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        RoundButton(I.Minus, "DAC volume down", { Playback.setDacVolume(s.dacVolumeDb - 0.5) }, 44.dp)
                        Text(if (st.usb) "0.5 dB steps · volume keys: 1 dB" else "DAC volume works while USB Direct plays", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 12.dp))
                        RoundButton(I.Plus, "DAC volume up", { Playback.setDacVolume(s.dacVolumeDb + 0.5) }, 44.dp)
                    }
                    // The DAC card.
                    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).raised(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Ico(I.Plug, C.AmberText, 20.dp) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (st.dacPresent) st.dacName.ifBlank { "USB DAC" } else "No USB DAC plugged in", style = body(15.sp, FontWeight.Bold))
                                Text(
                                    when {
                                        !st.dacPresent -> "Plug in your DAC; the sound moves to it by itself."
                                        !st.dacAllowed -> "Android needs your OK before the app can use it."
                                        st.usb -> st.usbPath
                                        else -> "Ready. Play a song to start USB Direct."
                                    },
                                    style = body(12.sp, color = C.TextMid), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (st.dacPresent && !st.dacAllowed) {
                            Box(
                                Modifier.fillMaxWidth().height(48.dp).amberOrb(RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).clickable {
                                    UsbDacProbe.findDac(usb)?.let { d ->
                                        val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), PendingIntent.FLAG_MUTABLE)
                                        usb.requestPermission(d, pi)
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) { Text("Allow USB access", style = body(15.sp, FontWeight.Bold, C.OnAccent)) }
                        }
                        if (st.usb) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatTile(khz(st.dacRate) + "k", "Rate", Modifier.weight(1f))
                            StatTile(st.dacBits.toString(), "Bits", Modifier.weight(1f))
                            StatTile("30ms", "Buffer", Modifier.weight(1f))
                            StatTile(st.gaps.toString(), "Dropouts", Modifier.weight(1f))
                        }
                    }
                    SettingRow("Volume limit", "Highest DAC volume allowed: %.0f dB".format(s.dacMaxDb)) {
                        RoundButton(I.Minus, "Lower the limit", { AppState.update { it.copy(dacMaxDb = (it.dacMaxDb - 1).coerceAtLeast(-60.0), dacVolumeDb = minOf(it.dacVolumeDb, it.dacMaxDb - 1)) }; Playback.setDacVolume(AppState.settings.value.dacVolumeDb) }, 40.dp)
                        Spacer(Modifier.width(8.dp))
                        RoundButton(I.Plus, "Raise the limit", { AppState.update { it.copy(dacMaxDb = (it.dacMaxDb + 1).coerceAtMost(0.0)) } }, 40.dp)
                    }
                    val micGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    SettingRow(
                        "Open automatically on plug-in",
                        if (micGranted) "Done. Tick “Always” the next time Android offers this app for the DAC."
                        else "DACs with a microphone need the microphone permission before Android lets you tick “Always”. The app never records.",
                    ) {
                        if (!micGranted) Text("Allow", style = body(14.sp, FontWeight.Bold, C.Amber), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { micAsk.launch(Manifest.permission.RECORD_AUDIO) }.padding(8.dp))
                        else Ico(I.Check, C.Ok, 20.dp)
                    }
                }
            }
        }
    }
}

/** The DAC volume dial: lit ticks up to the volume, a red mark at the limit. Drag around it to turn. */
@Composable
private fun VolumeDial(db: Double, maxDb: Double, enabled: Boolean, onChange: (Double) -> Unit) {
    val min = -74.0
    val frac = ((db - min) / (0 - min)).toFloat().coerceIn(0f, 1f)
    val cap = ((maxDb - min) / (0 - min)).toFloat()
    val measurer = rememberTextMeasurer()
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.size(272.dp)
            .pointerInput(Unit) {
                fun valueAt(p: Offset): Double {
                    var a = Math.toDegrees(atan2((p.y - size.height / 2).toDouble(), (p.x - size.width / 2).toDouble()))
                    a = (a - 135 + 360) % 360
                    if (a > 270) a = if (a > 315) 0.0 else 270.0
                    return min + a / 270.0 * (0 - min)
                }
                detectDragGestures { change2, _ -> change(valueAt(change2.position)) }
            }
            .pointerInput(Unit) { detectTapGestures {} }
            .semantics { contentDescription = "DAC volume ${"%.1f".format(db)} dB, limit ${"%.0f".format(maxDb)} dB" },
    ) {
        val c = center
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Color(0xFF1D1F2C), C.Well), center = c - Offset(0f, r * 0.2f), radius = r), r, c)
        drawCircle(C.Amber.copy(alpha = if (enabled) 0.20f else 0.06f), r * 0.75f, c)
        val n = 61
        for (t in 0 until n) {
            val f = t / (n - 1f)
            val a = Math.toRadians(135.0 + f * 270.0)
            val r1 = r * 0.74f; val r2 = if (t % 5 == 0) r * 0.9f else r * 0.84f
            val p1 = Offset(c.x + cos(a).toFloat() * r1, c.y + sin(a).toFloat() * r1)
            val p2 = Offset(c.x + cos(a).toFloat() * r2, c.y + sin(a).toFloat() * r2)
            val lit = f <= frac && enabled
            if (lit) drawLine(C.Amber.copy(alpha = 0.4f), p1, p2, 9f, StrokeCap.Round)
            drawLine(if (lit) C.AmberLight else Color(0xFF2C2F40), p1, p2, if (lit) 4f else 3f, StrokeCap.Round)
        }
        val ca = Math.toRadians(135.0 + cap * 270.0)
        drawLine(C.Limit, Offset(c.x + cos(ca).toFloat() * r * 0.72f, c.y + sin(ca).toFloat() * r * 0.72f), Offset(c.x + cos(ca).toFloat() * r * 0.94f, c.y + sin(ca).toFloat() * r * 0.94f), 5f, StrokeCap.Round)
        drawCircle(Color.Black.copy(alpha = 0.6f), r * 0.64f, c + Offset(0f, 6f))
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3B3E52), Color(0xFF191B27), Color(0xFF0B0C13)), center = c - Offset(r * 0.1f, r * 0.25f), radius = r * 0.8f), r * 0.62f, c)
        val da = Math.toRadians(135.0 + frac * 270.0)
        val dot = Offset(c.x + cos(da).toFloat() * r * 0.52f, c.y + sin(da).toFloat() * r * 0.52f)
        if (enabled) drawCircle(C.Amber.copy(alpha = 0.45f), 13f, dot)
        drawCircle(if (enabled) C.Highlight else C.TextLow, 7f, dot)
        fun text(s: String, style: TextStyle, y: Float) {
            val l = measurer.measure(s, style)
            drawText(l, topLeft = Offset(c.x - l.size.width / 2, y - l.size.height / 2))
        }
        text("DAC VOLUME", TextStyle(fontFamily = F.Body, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = C.TextMid, letterSpacing = 1.5.sp), c.y - r * 0.2f)
        text("%.1f".format(db).replace("-", "−"), TextStyle(fontFamily = F.Mono, fontSize = 38.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF7F2E8)), c.y + r * 0.08f)
        text("dB · limit %.0f".format(maxDb).replace("-", "−"), TextStyle(fontFamily = F.Mono, fontSize = 12.sp, color = C.AmberText), c.y + r * 0.3f)
    }
}

@Composable
fun FixArtScreen(nav: Nav, albumKey: String?) {
    val lib by AppState.library.collectAsState()
    if (albumKey == null) return FixArtList(nav, lib)
    val album = remember(lib, albumKey) { AppState.albumByKey(albumKey) } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searchNo by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    val candidates by produceState<List<ArtCandidate>?>(null, searchNo) {
        value = null
        value = if (AppState.online()) ArtRepo.candidates(album, query.takeIf { it.isNotBlank() }) else emptyList()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { if (ArtRepo.chooseUri(context, album, uri)) nav.back() else status = "Couldn't read that picture." }
    }
    val choice = ArtRepo.choice(album.key)
    Backdrop(Color(0xFF2A1F5C)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
            item { Header("Fix album art", { nav.back() }) }
            item {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtBox(album, 120.dp, 16.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(album.title, style = body(16.sp, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(album.artist, style = body(13.sp, color = C.TextMid), maxLines = 1)
                        val inf = ArtRepo.infoOf(album)
                        Text(inf?.let { "Now: from ${it.source.lowercase()} · ${it.width}×${it.height}" } ?: "Now: no picture", style = mono(11.sp))
                    }
                }
            }
            item {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Pick from gallery", false) { gallery.launch("image/*") }
                        Chip("Keep current", choice?.source == "Keep") { scope.launch { ArtRepo.keep(album); nav.back() } }
                    }
                    if (choice != null && choice.source != "Keep") Chip("Back to the file's own picture", false) { scope.launch { ArtRepo.reset(album) } }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().height(48.dp).recessed().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text("Search (song, album, artist)", style = body(14.sp, color = C.TextMid))
                            BasicTextField(query, { query = it }, singleLine = true, textStyle = body(14.sp), cursorBrush = SolidColor(C.Amber), modifier = Modifier.fillMaxWidth())
                        }
                        Text("Search", style = body(14.sp, FontWeight.Bold, C.Amber), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { searchNo++ }.padding(8.dp))
                    }
                    if (status.isNotBlank()) Text(status, style = body(13.sp, color = C.Limit))
                    Text(
                        when {
                            !AppState.online() -> "Offline: connect to the internet to search for covers."
                            candidates == null -> "Looking for matching albums…"
                            candidates!!.isEmpty() -> "No matches. Try a shorter search."
                            else -> "Matches from Apple and MusicBrainz, best first. Tap a cover to use it."
                        },
                        style = body(13.sp, color = C.TextMid),
                    )
                }
            }
            items(candidates ?: emptyList(), key = { it.releaseId }) { c ->
                val thumb by produceState<Bitmap?>(null, c.thumbUrl) { value = ArtRepo.thumb(c.thumbUrl) }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp).raised().clip(RoundedCornerShape(16.dp))
                        .clickable {
                            status = "Downloading…"
                            scope.launch { if (ArtRepo.chooseCandidate(album, c)) nav.back() else status = "That release has no cover picture." }
                        }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF151922)), contentAlignment = Alignment.Center) {
                        val b = thumb
                        if (b != null) Image(b.asImageBitmap(), c.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Text("No cover", style = body(10.sp, color = C.TextLow))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.title, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.artist, style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(c.date, if (c.trackCount > 0) "${c.trackCount} tracks" else "").filter { it.isNotBlank() }.joinToString(" · "), style = mono(10.sp))
                    }
                    Text("${(c.score * 100).roundToInt()}%", style = mono(13.sp, FontWeight.Bold, if (c.score >= 0.85) C.OkText else C.WarnText))
                }
            }
        }
    }
}

@Composable
private fun FixArtList(nav: Nav, lib: LibraryData) {
    val status by AppState.artStatus.collectAsState()
    val version = ArtRepo.version
    val problems by produceState<List<ArtProblem>?>(null, lib.albums, version) { value = ArtRepo.problems(AppState.artTargets()) }
    Backdrop(Color(0xFF2A1F5C)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
            item { Header("Fix art", { nav.back() }) }
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when (val p = problems) { null -> "Checking ${lib.albums.size} albums…"; else -> if (p.isEmpty()) "Every album has a good picture." else "${p.size} album${if (p.size == 1) "" else "s"} to look at" },
                        style = display(15.sp, FontWeight.Medium),
                    )
                    Text("Checks: no picture, a tiny picture, or the same picture on albums with different names (often a wrong cover). Fixed pictures are kept in the app; your music files are never changed.", style = body(12.sp, color = C.TextMid).copy(lineHeight = 18.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Fix all automatically", false) { AppState.findMissingArt(problems?.map { it.album.key }?.toSet() ?: emptySet()) }
                        Chip("Missing only", false) { AppState.findMissingArt() }
                    }
                    Text("Automatic fixing only uses sure matches (85% or more). Open an album to pick from all matches.", style = body(12.sp, color = C.TextMid))
                    if (status.isNotBlank()) Text(status, style = body(12.sp, color = C.AmberText))
                    Spacer(Modifier.height(4.dp))
                }
            }
            items(problems ?: emptyList(), key = { it.album.key }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { nav.go(Route.FixArt(p.album.key)) }.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtBox(p.album, 56.dp, 10.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.album.title, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(p.reason, style = body(12.sp, color = C.AmberText), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Ico(I.Back, C.TextLow, 18.dp, Modifier.semantics { contentDescription = "Open" })
                }
            }
        }
    }
}

/** One settings page and what it holds, for the section list and the search. */
private data class SettingsSection(val key: String, val title: String, val about: String, val icon: String, val words: List<String>, val group: String, val go: Route? = null)

/** Settings in 6 groups, each setting in one place only. */
private val SECTIONS = listOf(
    SettingsSection("audio", "Sound quality", "Output, Hi-Res Direct, test my setup", I.HiRes, listOf("Sound quality", "Audiophile", "Output", "Hi-Res Direct", "USB DAC", "Bit-perfect", "Purity", "Pure mode", "Test my setup", "Best sound setup", "DAC test", "Direct Volume Control", "DVC", "Volume", "App resampler", "Resampling", "Upsampling", "Rates", "Resampler filter", "Minimum phase", "Dither", "Bit depth", "Headroom", "Limiter", "DSD", "Output chain", "Battery", "Test tones", "Left and right", "Polarity", "Frequency sweep", "Noise floor", "Dolby", "Dolby Atmos", "DTS", "Spatial audio", "Phone sound effects", "Mixer"), "SOUND"),
    SettingsSection("fx", "Equalizer & effects", "EQ, bass, earphones, HRTF, effects", I.Eq, listOf("Equalizer", "EQ", "Bass", "Tone", "Tuning", "Effects", "Earphones", "AutoEQ", "Earphone correction", "HRTF", "Crossfeed", "Speakers in headphones", "3D sound", "Convolver"), "SOUND", Route.Sound(0)),
    SettingsSection("playback", "Playback", "Crossfade, gapless, ReplayGain, headphones", I.Play, listOf("Crossfade", "Gapless", "ReplayGain", "Loudness", "Resume with headphones", "Auto crossfade", "Keep albums gapless", "Pre-amp", "Start and end points", "Speed", "Pitch", "Sleep timer"), "PLAYING"),
    SettingsSection("dj", "DJ mode", "Two decks, and Automix that mixes by itself", I.Decks, listOf("DJ", "DJ mode", "Automix", "Auto mix", "Mix songs", "Decks", "Crossfader", "BPM", "Beat sync", "Key lock", "Scratch", "Loops", "Hot cues", "Party", "NAUX"), "PLAYING"),
    SettingsSection("mixer", "Volume", "Two-finger twist, phone and app volumes", I.Volume, listOf("Two-finger volume", "Volume twist", "Volume knob", "Volume mixer", "Volumes", "Alarm volume", "Ringtone volume", "Notification volume", "Call volume", "System sounds", "Dial tones", "Accessibility volume", "Assistant volume", "Ring mode", "Vibrate", "Silent", "App volume", "Per-app volume"), "VOLUME & OTHER APPS"),
    SettingsSection("takeover", "Takeover", "Play other apps through Hassasin", I.Takeover, listOf("Takeover", "Per-app volume", "App-specific volume", "Volume helper", "Silence the other app", "Alarm channel", "Ringtone channel", "Assistant channel", "Test the methods", "Put other apps' volume back"), "VOLUME & OTHER APPS"),
    SettingsSection("look", "Look", "Theme, accent colour, visualizer, seek bar", I.Image, listOf("Look", "Glow", "Soft", "Rubber", "Classic soft", "Grain", "Scratch the record", "Record turns", "Flow", "Wheel", "Theme", "Accent", "Accent colour", "Purple", "Metal", "Make a metal", "Wheel speed", "Click sound", "Visualizer", "Seek bar", "Waveform"), "LOOK & FEEL"),
    SettingsSection("cover", "Album cover", "3D tilt, layers, song change, sharpness", I.Layers, listOf("Album cover", "Cover on song change", "Cover animation", "3D turn", "Page turn", "Cover sharpness", "3D tilt", "Parallax", "Depth", "Tilt", "Layers that move", "3D layers", "Subject", "Text layer"), "LOOK & FEEL"),
    SettingsSection("lock", "Lock screen & notification", "Lock player, buttons, widget", I.Phone, listOf("Lock screen player", "Notification player", "Second line", "Live lyrics", "Notification buttons", "Widget"), "LOOK & FEEL"),
    SettingsSection("haptics", "Haptics", "Touch strength, beat vibration, bass rumble", I.Vibrate, listOf("Haptics", "Touch strength", "Haptic strength", "Haptic feel", "Vibration", "Vibration intensity", "Beat vibration", "Bass vibration", "Beat sync", "Bass you can feel", "Rumble"), "LOOK & FEEL"),
    SettingsSection("library", "Library", "Tabs, sizes, folders, shortest song, refresh", I.Folder, listOf("Library tabs", "Arrange tabs", "Tab order", "Library sizes", "Bigger rows", "Music folders", "Hidden folders", "Shortest song", "Voice notes", "Read the library again", "Refresh", "Playlists"), "LIBRARY"),
    SettingsSection("lyrics", "Lyrics & covers", "Find them online, fix covers, Hinglish", I.Lyrics, listOf("Lyrics online", "Hinglish", "Album pictures", "Fix covers", "Missing covers", "Wrong cover", "Album art online", "Covers from Apple", "Wi-Fi only", "Online"), "LIBRARY"),
    SettingsSection("about", "Help & about", "Updates, what's new, tour, support", I.Star, listOf("Take the tour", "Updates", "Older versions", "Go back to a version", "What's new", "Changelog", "Help improve", "Diagnostics", "Report", "Share the app", "Support the developer", "Credits"), "APP"),
)

@Composable
fun SettingsScreen(nav: Nav) {
    var query by remember { mutableStateOf("") }
    Backdrop(Color(0xFF1B1F4A)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Header("Settings", { nav.back() }) }
            item {
                Row(Modifier.fillMaxWidth().height(48.dp).recessed().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ico(I.Search, C.TextMid, 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text("Search settings", style = body(14.sp, color = C.TextMid))
                        androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true, textStyle = body(14.sp), cursorBrush = SolidColor(C.Amber), modifier = Modifier.fillMaxWidth())
                    }
                    if (query.isNotEmpty()) Text("Clear", style = body(13.sp, FontWeight.Bold, C.AmberText), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { query = "" }.padding(6.dp))
                }
            }
            if (query.isBlank()) {
                SECTIONS.groupBy { it.group }.forEach { (group, secs) ->
                    item { Text(group, style = mono(11.sp, FontWeight.Bold, C.TextHi.copy(alpha = 0.78f)), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    secs.forEach { sec ->
                        item {
                            // Sound quality stands out: the place for the best sound, lit in the accent.
                            val star = sec.key == "audio"
                            val shape = RoundedCornerShape(if (star) 20.dp else 16.dp)
                            Row(
                                Modifier.fillMaxWidth().then(if (star) Modifier.amberSelected(shape) else Modifier.raised()).clip(shape).clickable { nav.go(sec.go ?: Route.SettingsPage(sec.key)) }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(if (star) 44.dp else 38.dp).clip(RoundedCornerShape(12.dp)).background(if (star) C.Amber else C.Amber.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    Ico(sec.icon, if (star) C.OnAccent else C.AmberText, if (star) 22.dp else 20.dp)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(sec.title, style = body(if (star) 16.sp else 15.sp, FontWeight.Bold))
                                    Text(sec.about, style = body(12.sp, color = if (star) C.TextHi.copy(alpha = 0.8f) else C.TextMid))
                                }
                                Text("›", style = body(22.sp, color = if (star) C.AmberText else C.TextLow))
                            }
                        }
                    }
                }
            } else {
                val q = query.trim().lowercase()
                val hits = SECTIONS.flatMap { sec -> sec.words.filter { it.lowercase().contains(q) }.map { it to sec } }
                if (hits.isEmpty()) item { Text("Nothing matches “$query”.", style = body(13.sp, color = C.TextMid)) }
                hits.forEach { (word, sec) ->
                    item {
                        Row(
                            Modifier.fillMaxWidth().raised().clip(RoundedCornerShape(14.dp)).clickable { nav.go(sec.go ?: Route.SettingsPage(sec.key)) }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(word, style = body(14.sp, FontWeight.Bold))
                                Text("In ${sec.title}", style = body(12.sp, color = C.TextMid))
                            }
                            Text("›", style = body(20.sp, color = C.TextLow))
                        }
                    }
                }
            }
            item { Text("Hassasin Music ${BuildConfig.VERSION_NAME}", style = mono(11.sp, color = C.TextLow), modifier = Modifier.padding(top = 6.dp, start = 4.dp)) }
        }
    }
}

@Composable
fun ChoiceRow(title: String, options: List<Pair<String, String>>, selected: String, about: String? = null, pick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = body(14.sp, FontWeight.Bold))
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (k, label) -> Chip(label, selected == k) { pick(k) } }
        }
        about?.let { Text(it, style = body(12.sp, color = C.TextMid)) }
    }
}

/** One section of Settings. */
@Composable
fun SettingsPageScreen(nav: Nav, key: String) {
    val s by AppState.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    val sec = SECTIONS.firstOrNull { it.key == key } ?: SECTIONS.first()
    Backdrop(Color(0xFF1B1F4A)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Header(sec.title, { nav.back() }) }
            when (key) {
                "look" -> {
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Look", style = body(14.sp, FontWeight.Bold))
                            Segmented(listOf("Glow", "Soft", "Flow", "Wheel"), when (s.theme) { "soft" -> 1; "flow" -> 2; "wheel" -> 3; else -> 0 }) { i -> AppState.update { it.copy(theme = listOf("glow", "soft", "flow", "wheel")[i]) } }
                            Text("Glow takes its light from each cover. Soft is dark rubber in a colour you choose; turn the edge of its record to scratch. Flow fills the screen with the cover and tints everything in its colour. Wheel turns the player into a metal pocket player: turn the wheel to scroll, press the middle to choose.", style = body(12.sp, color = C.TextMid))
                            if (s.theme == "wheel") WheelLook(s) else if (s.theme == "soft") SoftLook(s)
                            Text("Accent", style = body(14.sp, FontWeight.Bold), modifier = Modifier.padding(top = 6.dp))
                            Segmented(listOf("Amber", "Purple", "Custom"), when (s.accent) { "purple" -> 1; "custom" -> 2; else -> 0 }) { i -> AppState.update { it.copy(accent = listOf("amber", "purple", "custom")[i]) } }
                            Text(if (s.theme == "soft" && !s.softOwnAccent) "For Glow, Flow and Wheel. Choose My accent above to use it here too." else "The colour of buttons, sliders and what is playing. Purple matches the dragon logo; Custom is any colour you like.", style = body(12.sp, color = C.TextMid))
                            if (s.accent == "custom") AccentPicker(s.accentCustom, s.accentRecent) { c -> AppState.update { it.copy(accent = "custom", accentCustom = c, accentRecent = (listOf(c) + it.accentRecent).distinctBy { x -> x and 0xFFFFFF }.take(6)) } }
                        }
                    }
                    item { ChoiceRow("Visualizer", listOf("off" to "Off", "wave" to "Wave", "bars" to "Bars", "mirror" to "Mirror"), s.vizStyle) { k -> AppState.update { it.copy(vizStyle = k) } } }
                    item { ChoiceRow("Seek bar", SeekStyles.ALL, s.seekStyle, "Sits behind the play controls; tap or drag anywhere on it to move through the song.") { k -> AppState.update { it.copy(seekStyle = k) } } }
                }
                "cover" -> {
                    item {
                        ChoiceRow("3D tilt", listOf("off" to "Off", "whole" to "Whole cover", "layers" to "Layers"), s.tilt3d,
                            "Tilt the phone on the player: only the album art moves. Whole cover turns the picture as one piece; Layers lifts the cover's main subject and its printed text off the picture so they float at their own depth (worked out on the phone, once per album). Off stops the motion sensor.") { k -> AppState.update { it.copy(tilt3d = k) } }
                    }
                    if (s.tilt3d == "layers") item {
                        val on = s.tiltLayers.split(',').filter { it.isNotBlank() }.toSet()
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Layers that move", style = body(14.sp, FontWeight.Bold))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("back" to "Background", "subject" to "Subject", "text" to "Text").forEach { (k, label) ->
                                    Chip(label, k in on) {
                                        val next = if (k in on) on - k else on + k
                                        AppState.update { it.copy(tiltLayers = listOf("back", "subject", "text").filter { x -> x in next }.joinToString(",")) }
                                    }
                                }
                            }
                            Text("A layer that is off stays flat on the picture. Turn Text off if a cover's lettering splits oddly.", style = body(11.sp, color = C.TextLow))
                        }
                    }
                    item { ChoiceRow("Cover on song change", listOf("turn" to "3D turn", "slide" to "Slide", "fade" to "Fade", "zoom" to "Zoom", "flip" to "Page turn", "mask" to "Circle reveal", "wipe" to "Straight reveal"), s.coverAnim) { k -> AppState.update { it.copy(coverAnim = k) } } }
                    item { Column(Modifier.fillMaxWidth().raised().padding(14.dp)) { CoverSharpness(s.artSharpness) } }
                    item { Text("Cut a cover into your own 3D layers: hold the cover on the player and drop it on 3D layers.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 4.dp)) }
                }
                "haptics" -> {
                    item { Text("WHEN YOU TOUCH", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
                    item {
                        ChoiceRow("Touch strength", listOf("off" to "Off", "light" to "Light", "medium" to "Medium", "strong" to "Strong", "max" to "Max"), if (!s.haptics) "off" else s.hapticStrength,
                            "How hard you feel every tap, every row as you scroll, the seek bar and the volume knob. Pick one to feel it.") { k ->
                            AppState.update { if (k == "off") it.copy(haptics = false) else it.copy(haptics = true, hapticStrength = k) }
                        }
                    }
                    item { Text("WITH THE MUSIC", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Beat vibration", style = body(14.sp, FontWeight.Bold))
                                    Text("Feel the kick and bass in your hand, in time with the music", style = body(12.sp, color = C.TextMid))
                                }
                                Toggle(s.beatVibe, "Beat vibration") { v -> AppState.update { it.copy(beatVibe = v, bassFeel = if (v) false else it.bassFeel) }; if (v) BeatHaptics.preview() }
                            }
                            if (s.beatVibe) {
                                ParamSlider("Intensity", s.beatIntensity.toDouble(), 5.0..100.0, 5.0, { "${it.toInt()} %" }) { v -> val n = v.toInt(); if (n != AppState.settings.value.beatIntensity) { AppState.update { it.copy(beatIntensity = n) }; BeatHaptics.preview() } }
                                Text("Feel", style = body(13.sp, FontWeight.Bold))
                                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("kick" to "Kick only", "all" to "Every beat").forEach { (k, label) -> Chip(label, s.beatMode == k) { AppState.update { it.copy(beatMode = k) } } }
                                }
                                Text("Length", style = body(13.sp, FontWeight.Bold))
                                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("short" to "Short", "medium" to "Medium", "long" to "Long").forEach { (k, label) -> Chip(label, s.beatPulse == k) { AppState.update { it.copy(beatPulse = k) }; BeatHaptics.preview() } }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Sync ${if (s.beatSyncMs > 0) "+" else ""}${s.beatSyncMs} ms", style = body(13.sp, FontWeight.Bold))
                                        Text("For Bluetooth: move the thumps later until they land with the kick", style = body(11.sp, color = C.TextMid))
                                    }
                                    RoundButton(I.Minus, "Thumps earlier", { AppState.update { it.copy(beatSyncMs = (it.beatSyncMs - 10).coerceAtLeast(-200)) } }, 36.dp)
                                    Spacer(Modifier.width(8.dp))
                                    RoundButton(I.Plus, "Thumps later", { AppState.update { it.copy(beatSyncMs = (it.beatSyncMs + 10).coerceAtMost(200)) } }, 36.dp)
                                }
                                Text("Not in Chip FLAC: there the sound is decoded on the phone's audio chip, where the app can't hear it. Uses some battery.", style = body(11.sp, color = C.TextLow))
                            }
                        }
                    }
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Bass you can feel", style = body(14.sp, FontWeight.Bold))
                                    Text("A steady rumble that follows the bass line", style = body(12.sp, color = C.TextMid))
                                }
                                Toggle(s.bassFeel, "Bass you can feel") { v -> AppState.update { it.copy(bassFeel = v, beatVibe = if (v) false else it.beatVibe) }; if (v) BeatHaptics.previewRumble() }
                            }
                            if (s.bassFeel) {
                                ParamSlider("Intensity", s.bassFeelIntensity.toDouble(), 5.0..100.0, 5.0, { "${it.toInt()} %" }) { v -> val n = v.toInt(); if (n != AppState.settings.value.bassFeelIntensity) { AppState.update { it.copy(bassFeelIntensity = n) }; BeatHaptics.previewRumble() } }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Sync ${if (s.beatSyncMs > 0) "+" else ""}${s.beatSyncMs} ms", style = body(13.sp, FontWeight.Bold))
                                        Text("For Bluetooth: move the rumble later until it lands with the bass", style = body(11.sp, color = C.TextMid))
                                    }
                                    RoundButton(I.Minus, "Rumble earlier", { AppState.update { it.copy(beatSyncMs = (it.beatSyncMs - 10).coerceAtLeast(-200)) } }, 36.dp)
                                    Spacer(Modifier.width(8.dp))
                                    RoundButton(I.Plus, "Rumble later", { AppState.update { it.copy(beatSyncMs = (it.beatSyncMs + 10).coerceAtMost(200)) } }, 36.dp)
                                }
                            }
                            Text("One at a time: turning this on turns Beat vibration off. Not in Chip FLAC. The motor runs through the song, so it uses more battery than Beat vibration.", style = body(11.sp, color = C.TextLow))
                        }
                    }
                    item { HapticsCompare() }
                }
                "playback" -> {
                    item {
                        val autoLine by AutoFade.line.collectAsState()
                        ChoiceRow("Crossfade between songs", Crossfade.STEPS.map { it.toString() to Crossfade.label(it) }, s.crossfadeSec.toString(),
                            if (s.crossfadeSec == Crossfade.AUTO) "Listens ahead for quiet endings, silences and slow starts, and changes songs where the music stays loud. The length is chosen for each pair of songs. On USB and direct outputs, which take one song at a time, it jumps from the last loud moment to the first." + autoLine.let { if (it.isEmpty()) "" else "\n\n$it" }
                            else "The end of a song and the start of the next play together. Next and Previous fade too, in up to 3 seconds. On USB and direct outputs, which take one song at a time, the end fades out and the next song fades in; not in bit-perfect USB mode.") { k -> AppState.update { it.copy(crossfadeSec = k.toInt()) } }
                    }
                    if (s.crossfadeSec != 0) item {
                        SettingRow("Keep albums gapless", if (s.crossfadeKeepAlbums) "On: songs that follow each other on an album play straight on" else "Off: album songs crossfade too", onClick = { AppState.update { it.copy(crossfadeKeepAlbums = !it.crossfadeKeepAlbums) } }) { Toggle(s.crossfadeKeepAlbums, "Keep albums gapless") { on -> AppState.update { it.copy(crossfadeKeepAlbums = on) } } }
                    }
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("ReplayGain", style = body(14.sp, FontWeight.Bold))
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("off" to "Off", "track" to "Per song", "album" to "Per album").forEach { (k, label) -> Chip(label, s.replayGain == k) { AppState.update { it.copy(replayGain = k) } } }
                            }
                            if (s.replayGain != "off") Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Pre-amp ${"%+.0f".format(s.replayGainPreampDb)} dB", style = body(13.sp), modifier = Modifier.weight(1f))
                                RoundButton(I.Minus, "Pre-amp down", { AppState.update { it.copy(replayGainPreampDb = (it.replayGainPreampDb - 1).coerceAtLeast(-15.0)) } }, 36.dp)
                                Spacer(Modifier.width(8.dp))
                                RoundButton(I.Plus, "Pre-amp up", { AppState.update { it.copy(replayGainPreampDb = (it.replayGainPreampDb + 1).coerceAtMost(6.0)) } }, 36.dp)
                            }
                            Text("Plays songs (or whole albums) at the same loudness, from the ReplayGain values in their tags. Only turns down, never past a song's peak.", style = body(12.sp, color = C.TextMid))
                        }
                    }
                    item { SettingRow("Resume with headphones", "Start again when headphones or Bluetooth reconnect within 30 minutes of being unplugged", onClick = { val v = !(s.autoResume); AppState.update { it.copy(autoResume = v) } }) { Toggle(s.autoResume, "Resume with headphones") { v -> AppState.update { it.copy(autoResume = v) } } } }
                    item { Text("Speed, pitch and the sleep timer are in the player's ⋯ menu. A song's own start and end are on the player too.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 4.dp)) }
                }
                "audio" -> audiophileItems(nav, s, ctx)
                "takeover" -> takeoverItems(s, ctx)
                "mixer" -> mixerItems(s, ctx)
                "dj" -> djItems(nav, s)
                "lyrics" -> {
                    item { Text("LYRICS", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
                    item { SettingRow("Find lyrics online", "From LRCLIB, when the file has none", onClick = { val on = !(s.autoLyrics); AppState.update { it.copy(autoLyrics = on) } }) { Toggle(s.autoLyrics, "Find lyrics online") { on -> AppState.update { it.copy(autoLyrics = on) } } } }
                    item { SettingRow("Hinglish", "Show lyrics in Indian scripts and Urdu in Roman letters", onClick = { val on = !(s.lyricsHinglish); AppState.update { it.copy(lyricsHinglish = on) } }) { Toggle(s.lyricsHinglish, "Hinglish") { on -> AppState.update { it.copy(lyricsHinglish = on) } } } }
                    item { Text("COVERS", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    item { SettingRow("Album pictures", "See and fix covers that are missing or wrong", onClick = { nav.go(Route.FixArt()) }) { RoundButton(I.Image, "Album pictures", { nav.go(Route.FixArt()) }, 40.dp) } }
                    item { SettingRow("Find album art online", "Missing pictures from MusicBrainz, sure matches only", onClick = { val on = !(s.autoArt); AppState.update { it.copy(autoArt = on) }; if (on) AppState.findMissingArt() }) { Toggle(s.autoArt, "Find album art online") { on -> AppState.update { it.copy(autoArt = on) }; if (on) AppState.findMissingArt() } } }
                    item { SettingRow("Covers from Apple's catalogue", "Best for Indian releases. Apple's terms allow its artwork for promoting its store; fine for personal use", onClick = { val on = !(s.artFromApple); AppState.update { it.copy(artFromApple = on) } }) { Toggle(s.artFromApple, "Covers from Apple's catalogue") { on -> AppState.update { it.copy(artFromApple = on) } } } }
                    item { Text("BOTH", style = eyebrow(), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    item { SettingRow("Online on Wi-Fi only", "No art or lyrics look-ups on mobile data", onClick = { val on = !(s.onlineOnWifiOnly); AppState.update { it.copy(onlineOnWifiOnly = on) } }) { Toggle(s.onlineOnWifiOnly, "Online on Wi-Fi only") { on -> AppState.update { it.copy(onlineOnWifiOnly = on) } } } }
                }
                "library" -> {
                    item {
                        SettingRow("Library tabs", LibTabs.visible(s).joinToString(", ") { it.label }, onClick = { nav.tab(Route.Home); Arrange.open = true }) {
                            RoundButton(I.Pencil, "Arrange library tabs", { nav.tab(Route.Home); Arrange.open = true }, 40.dp)
                        }
                    }
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Library sizes", style = body(14.sp, FontWeight.Bold))
                            Text("Or pinch the library: two fingers apart for bigger, together for smaller.", style = body(12.sp, color = C.TextMid))
                            SizeStepper("Songs", "songs", s)
                            SizeStepper("Albums", "albums", s)
                            SizeStepper("Artists", "artists", s)
                        }
                    }
                    item { SettingRow("Music folders", if (s.musicFolders.isEmpty()) "Playing from every folder" else "Playing from ${s.musicFolders.size} chosen folder${if (s.musicFolders.size == 1) "" else "s"}", onClick = { nav.go(Route.Folders) }) { RoundButton(I.Folder, "Music folders", { nav.go(Route.Folders) }, 40.dp) } }
                    item {
                        Column(Modifier.fillMaxWidth().raised().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Hidden folders", style = body(14.sp, FontWeight.Bold))
                            Text(if (s.hiddenFolders.isEmpty()) "No folder is hidden." else "Songs in folders with these names are left out (voice notes, ringtones). Tap one to show its songs again.", style = body(12.sp, color = C.TextMid))
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                s.hiddenFolders.forEach { name -> Chip("$name  ×", true) { AppState.update { it.copy(hiddenFolders = it.hiddenFolders - name) }; scanning = true; scope.launch { AppState.rescan(ctx); scanning = false } } }
                                if (s.hiddenFolders != AppSettings().hiddenFolders) Chip("Hide the usual ones again", false) { AppState.update { it.copy(hiddenFolders = AppSettings().hiddenFolders) }; scanning = true; scope.launch { AppState.rescan(ctx); scanning = false } }
                            }
                        }
                    }
                    item {
                        SettingRow("Shortest song", "Leave out files under ${s.minDurationSec} s (voice notes, ringtones)") {
                            RoundButton(I.Minus, "Shorter", { AppState.update { it.copy(minDurationSec = (it.minDurationSec - 15).coerceAtLeast(0)) } }, 40.dp)
                            Spacer(Modifier.width(8.dp))
                            RoundButton(I.Plus, "Longer", { AppState.update { it.copy(minDurationSec = (it.minDurationSec + 15).coerceAtMost(300)) } }, 40.dp)
                        }
                    }
                    item {
                        SettingRow("Read the library again", if (scanning) "Reading…" else "After adding or deleting music", onClick = { scanning = true; scope.launch { AppState.rescan(ctx); scanning = false } }) {
                            RoundButton(I.Reset, "Read the library again", { scanning = true; scope.launch { AppState.rescan(ctx); scanning = false } }, 40.dp)
                        }
                    }
                    item { SettingRow("Playlists", "Make, import and export playlists", onClick = { nav.go(Route.Playlists) }) { RoundButton(I.Playlist, "Playlists", { nav.go(Route.Playlists) }, 40.dp) } }
                }
                "lock" -> {
                    item { LockScreenRow(s.lockScreen) }
                    item { ChoiceRow("Notification: second line", listOf("quality" to "Artist · quality", "lyrics" to "Live lyrics", "artist" to "Artist only"), s.notifLine) { k -> AppState.update { it.copy(notifLine = k) } } }
                    item { ChoiceRow("Notification: buttons", NotifButtons.CHOICES, s.notifButtons, "Your phone draws this card itself; the app fills it in. Songs without a picture get a cover made for them.") { k -> AppState.update { it.copy(notifButtons = k) } } }
                    item { Text("Widget: long-press your home screen, choose Widgets and find Hassasin Music.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 4.dp)) }
                }
                else -> {
                    item { UpdateRow() }
                    item { SettingRow("What's new & credits", "Hassasin Music ${BuildConfig.VERSION_NAME} · changes in every version, who and what made it", onClick = { nav.go(Route.Credits) }) { RoundButton(I.Star, "What's new & credits", { nav.go(Route.Credits) }, 40.dp) } }
                    item { SettingRow("Take the tour", "A 30-second walk around the player", onClick = { nav.tab(Route.Player); Tour.start() }) { RoundButton(I.Play, "Take the tour", { nav.tab(Route.Player); Tour.start() }, 40.dp) } }
                    item { SettingRow("Share the app", "Send friends the download link", onClick = { ShareApp.share(ctx) }) { RoundButton(I.Share, "Share the app", { ShareApp.share(ctx) }, 40.dp) } }
                    item { SettingRow("Support the developer", "A coffee by UPI keeps new versions coming", onClick = { Donate.showing = true }) { RoundButton(I.Star, "Support the developer", { Donate.showing = true }, 40.dp) } }
                    item { HelpImproveRow() }
                }
            }
        }
    }
}


/** Cover sharpness slider with a live preview of the playing song's cover. */
@Composable
private fun CoverSharpness(saved: Int) {
    var v by remember(saved) { mutableStateOf(saved.toFloat()) }
    val album = albumOf(Playback.state.collectAsState().value.current)
    val raw by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, album?.key) { value = album?.let { ArtRepo.bitmap(it, 360) } }
    val shown by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, raw, v.toInt() / 10) {
        val b = raw
        value = if (b == null || v.toInt() == 0) b else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Sharpen.process(b, v / 100f) }
    }
    Text("Cover sharpness", style = body(14.sp, FontWeight.Bold))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
            shown?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                ?: Ico(I.Note, C.TextLow, 28.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(when { v.toInt() == 0 -> "As is"; v < 0 -> "Softer (${-v.toInt()}%)"; else -> "Sharper (+${v.toInt()}%)" }, style = body(13.sp, FontWeight.SemiBold, if (v.toInt() == 0) C.TextMid else C.AmberText))
            androidx.compose.material3.Slider(
                value = v, onValueChange = { v = (it / 10f).roundToInt() * 10f }, valueRange = -100f..200f,
                onValueChangeFinished = { AppState.update { it.copy(artSharpness = v.toInt()) } },
                colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = C.Amber, activeTrackColor = C.Amber, inactiveTrackColor = Color.White.copy(alpha = 0.15f)),
                modifier = Modifier.semantics { contentDescription = "Cover sharpness" },
            )
            Row {
                Text("Softer", style = body(11.sp, color = C.TextLow), modifier = Modifier.weight(1f))
                Text("Reset", style = body(11.sp, FontWeight.Bold, C.Amber), modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { v = 0f; AppState.update { it.copy(artSharpness = 0) } }.padding(horizontal = 6.dp))
                Text("Sharper", style = body(11.sp, color = C.TextLow), modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
    Text("Brings out detail in small or soft covers on the player and lock screen. The pictures themselves are not changed.", style = body(12.sp, color = C.TextMid))
}

/** Lock-screen player switch; asks for Android's "full-screen" permission when it is missing. */
@Composable
private fun LockScreenRow(on: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var allowed by remember { mutableStateOf(LockScreen.canShow(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { allowed = LockScreen.canShow(context); onPauseOrDispose { } }
    SettingRow(
        "Lock screen player",
        when { !on -> "Off: Android's own lock-screen controls only"; allowed -> "The player, in your look, over the lock screen while music plays"; else -> "Needs Android's \"full-screen notifications\" permission: tap Allow" },
    ) {
        if (on && !allowed) {
            Chip("Allow", false) { LockScreen.askPermission(context) }
            Spacer(Modifier.width(8.dp))
        }
        Toggle(on, "Lock screen player") { v -> AppState.update { it.copy(lockScreen = v) } }
    }
}


/** One output on the Output tab: a radio card with what it does and what it keeps. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OutputChoice(m: OutputMode, on: Boolean, onPick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val st by Playback.state.collectAsState()
    // The USB outputs need a DAC plugged in: without one they are greyed out and cannot be picked.
    val usbOff = m.key in setOf("usb", "usb_android") && !st.dacPresent
    // Hi-Res Direct where Android gives no rate a direct output (or the driver can't run): shown, greyed, with why.
    val directRates = if (m.key == "hidirect") remember(AndroidDirectSession.knownVersion) { AndroidDirectSession.knownDirectRates() } else null
    val hiOff = m.key == "hidirect" && !on && directRates != null && directRates.isEmpty()
    val noDac = usbOff || hiOff
    Row(
        Modifier.fillMaxWidth()
            .then(if (on && !noDac) Modifier.amberSelected(shape) else Modifier.raised(shape, 6.dp))
            .clip(shape).then(if (noDac) Modifier else Modifier.clickable(onClick = onPick))
            .alpha(if (noDac) 0.45f else 1f)
            .padding(14.dp)
            .semantics { contentDescription = "${m.title}${if (on) ", selected" else ""}${if (usbOff) ", not available: no USB DAC plugged in" else if (hiOff) ", not available on this phone" else ""}" },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 2.dp).size(20.dp).clip(RoundedCornerShape(10.dp)).background(if (on) C.Amber else Color.White.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(C.OnAccent))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.title, style = body(15.sp, FontWeight.Bold, if (on) C.AmberText else C.TextHi))
            Text(m.line, style = body(12.sp, color = C.TextMid).copy(lineHeight = 17.sp))
            val ctx = LocalContext.current
            val here = if (hiOff) "Not available on this phone: ${DirectHd.status.replaceFirstChar { it.lowercase() }}. Send a report from Output chain so it can be fixed."
                else if (noDac) (if (on) "No USB DAC plugged in: playing on the phone until one is" else "Plug in a USB DAC to use this")
                else remember(m.key, st.usb, st.dacPresent, st.dacAllowed, AndroidDirectSession.knownVersion) { Outputs.onThisPhone(ctx, m.key, st) }
            if (here.isNotBlank()) Text(here, style = body(12.sp, FontWeight.SemiBold, if (on) C.AmberText else C.TextHi.copy(alpha = 0.8f)).copy(lineHeight = 17.sp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (m.tags + if (!m.effects) listOf("No app effects") else emptyList()).forEach { tag ->
                    Text(
                        tag, style = mono(10.sp, FontWeight.Bold, if (tag == "No app effects") C.TextLow else C.AmberText),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (tag == "No app effects") Color.White.copy(alpha = 0.06f) else C.Amber.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}


/** Beat vibration next to Bass you can feel, so the choice is easy. */
@Composable
private fun HapticsCompare() {
    val rows = listOf(
        Triple("", "Beat vibration", "Bass you can feel"),
        Triple("Feels like", "Thumps on the beat", "Rumble under the music"),
        Triple("Best for", "Drums, EDM, hip-hop", "Bass lines, film songs"),
        Triple("Battery", "Low: short taps", "Higher: motor keeps running"),
    )
    Column(Modifier.fillMaxWidth().raised().padding(14.dp)) {
        Text("WHICH ONE?", style = eyebrow(), modifier = Modifier.padding(bottom = 6.dp))
        rows.forEachIndexed { i, (k, a, b) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val head = i == 0
                Text(k, style = body(12.sp, color = C.TextMid), modifier = Modifier.width(72.dp))
                Text(a, style = body(12.sp, if (head) FontWeight.Bold else FontWeight.Normal, if (head) C.TextHi else C.TextMid), modifier = Modifier.weight(1f))
                Text(b, style = body(12.sp, if (head) FontWeight.Bold else FontWeight.Normal, if (head) C.TextHi else C.TextMid), modifier = Modifier.weight(1f))
            }
        }
    }
}
