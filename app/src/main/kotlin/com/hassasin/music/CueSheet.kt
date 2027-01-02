package com.hassasin.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The page where a song's own start and end are set. */
object CueSheet { var track by mutableStateOf<Track?>(null) }

/** 3:41.2 */
internal fun cueTime(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)

/** The button on Now playing; lit while this song has points of its own. */
@Composable
fun CueButton(t: Track) {
    val on = Cues.of(t) != null && Cues.all.collectAsState().value[t.path] != null
    Box(
        Modifier.size(44.dp).then(if (on) Modifier.amberSelected(CircleShape) else if (Look.soft) Modifier.raised(CircleShape) else Modifier.background(Color.Black.copy(alpha = 0.32f), CircleShape).border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape))
            .clip(CircleShape).clickable { CueSheet.track = t }.semantics { contentDescription = if (on) "Start and end: set" else "Start and end" },
        contentAlignment = Alignment.Center,
    ) { Ico(I.Cue, if (on) C.AmberText else Color.White, 20.dp) }
}

@Composable
fun CueSheetHost() {
    val open = CueSheet.track != null; var shown by remember { mutableStateOf<Track?>(null) }; CueSheet.track?.let { shown = it }
    fun close() { CueSheet.track = null }
    androidx.activity.compose.BackHandler(open) { close() }
    AnimatedVisibility(open, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null) { close() }) }
    AnimatedVisibility(open, modifier = Modifier.fillMaxSize(), enter = slideInVertically(tween(260)) { it }, exit = slideOutVertically(tween(200)) { it }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { shown?.let { t -> CueBody(t) { close() } } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CueBody(t: Track, close: () -> Unit) {
    val context = LocalContext.current; val all by Cues.all.collectAsState(); val st by Playback.state.collectAsState(); val set by AppState.settings.collectAsState()
    val c = all[t.path] ?: Cue(); val here = st.current?.id == t.id; val dur = if (here && st.durationMs > 0) st.durationMs else t.durationMs
    val peaks by produceState<FloatArray?>(null, t.id) { value = Waveform.peaks(context, t) }
    var pos by remember { mutableLongStateOf(0L) }; LaunchedEffect(here) { while (here) { pos = Playback.positionNow(); delay(50) } }
    // What Auto hears in this song: a good place to begin with.
    val ears by produceState<SongEdges?>(null, t.id) { value = AutoFade.listen(context, t) }
    fun put(n: Cue) = Cues.set(t, Cues.tidy(n, dur))
    /** Plays from [ms] on, also when the next song is already on. */
    fun hear(ms: Long) { val i = st.queue.indexOfFirst { it.id == t.id }; if (!here && i >= 0) Playback.jumpTo(i); Playback.seekTo(ms.coerceIn(0, dur), byHand = false); if (!st.playing) Playback.player.play() }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(Brush.verticalGradient(if (Look.soft) listOf(SoftSkin.now.backTop, SoftSkin.now.backBottom) else listOf(Color(0xFF1B1E2D), Color(0xFF0F111A))))
            .clickable(remember { MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.2f)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Start and end", style = display(20.sp))
                Text(ArtRepo.cleanSongTitle(t.title).ifBlank { t.title }, style = body(13.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (here) RoundButton(if (st.playing) I.Pause else I.Play, if (st.playing) "Pause" else "Play", { Playback.toggle() }, 48.dp)
        }
        CueWave(peaks, c, dur, if (here) pos else -1, { put(it) }) { if (here) Playback.seekTo(it, byHand = false) else hear(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Point("Start", c.start, 0, Modifier.weight(1f), here, { put(c.copy(start = it)) }, { put(c.copy(start = pos)) }) { put(c.copy(start = -1)) }
            Point("End", c.end, dur, Modifier.weight(1f), here, { put(c.copy(end = it)) }, { put(c.copy(end = pos)) }) { put(c.copy(end = -1)) }
        }
        ears?.let { e -> val s = e.loudAt; val z = e.loudEnd
            if (s != c.start || z != c.end) Row(Modifier.fillMaxWidth().recessed(RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("The music is there from ${cueTime(s)} to ${cueTime(z)}", style = body(13.sp, color = C.TextMid), modifier = Modifier.weight(1f).padding(end = 10.dp)); Chip("Use these", false) { put(c.copy(start = s, end = z)) }
            }
        }
        Text("Into the next song", style = body(14.sp, FontWeight.Bold))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Gapless", 2 to "2 s", 4 to "4 s", 6 to "6 s", 8 to "8 s").forEach { (k, l) -> Chip(l, c.end >= 0 && c.blend == k) { put(c.copy(blend = k, end = if (c.end < 0) (ears?.loudEnd ?: dur) else c.end)) } }
        }
        Text(
            when { c.none -> "Drag the two marks, or play and press Set here. Until then this song follows Settings › Playback (crossfade ${Crossfade.label(set.crossfadeSec)})."
                c.end < 0 -> "This song starts at ${cueTime(c.start)}. Its end follows Settings › Playback (crossfade ${Crossfade.label(set.crossfadeSec)})."
                else -> "Your points come before the crossfade setting" + (if (set.crossfadeSec == Crossfade.AUTO) " and Auto." else ".") + if (st.shuffle || st.repeat != 2) "" else " Repeat one plays the whole song." },
            style = body(12.sp, color = C.TextMid),
        )
        if (c.end >= 0) Row(Modifier.fillMaxWidth().recessed(RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) { Text("On the beat", style = body(14.sp, FontWeight.Bold)); Text("Moves the change by up to one beat, so the next song comes in on its beat and the rhythm goes on.", style = body(12.sp, color = C.TextMid)) }
            Chip(if (c.beat) "On" else "Off", c.beat) { put(c.copy(beat = !c.beat)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Hear the start", false) { hear(c.start.coerceAtLeast(0)) }
            // Long enough before it for the change to be got ready.
            Chip("Hear the change", false) { hear((if (c.end >= 0) c.end else ears?.loudEnd ?: dur) - c.blend * 1000L - 9000) }
        }
        if (!c.none) Row { Chip("Remove both", false) { Cues.set(t, Cue()) } }
    }
}

/** One of the two points: its time, small steps, and "here". */
@Composable
private fun Point(name: String, at: Long, rest: Long, m: Modifier, here: Boolean, to: (Long) -> Unit, now: () -> Unit, off: () -> Unit) {
    Column(m.raised(RoundedCornerShape(18.dp)).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = body(13.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.weight(1f).padding(start = 4.dp))
            if (at >= 0) Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = off).semantics { contentDescription = "Remove the ${name.lowercase()}" }, contentAlignment = Alignment.Center) { Ico(I.Close, C.TextMid, 14.dp) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val v = if (at >= 0) at else rest
            RoundButton(I.Minus, "$name 0.1 seconds earlier", { to((v - 100).coerceAtLeast(0)) }, 38.dp)
            Text(cueTime(v), style = mono(16.sp, FontWeight.Bold, if (at >= 0) C.AmberText else C.TextLow), modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
            RoundButton(I.Plus, "$name 0.1 seconds later", { to(v + 100) }, 38.dp)
        }
        val s = RoundedCornerShape(14.dp)
        Box(Modifier.fillMaxWidth().height(40.dp).recessed(s).clickable(enabled = here, onClick = now).semantics { contentDescription = "Set the ${name.lowercase()} here" }, contentAlignment = Alignment.Center) { Text("Set here", style = body(13.sp, FontWeight.Bold, if (here) C.TextHi else C.TextLow)) }
    }
}

/** The song as a picture: what is left out is dark, the two marks can be dragged, a tap elsewhere plays from there. */
@Composable
private fun CueWave(peaks: FloatArray?, c: Cue, dur: Long, pos: Long, put: (Cue) -> Unit, seek: (Long) -> Unit) {
    val now by rememberUpdatedState(c); val doPut by rememberUpdatedState(put); val doSeek by rememberUpdatedState(seek)
    // The mark under the finger moves at once; it is stored when the finger lifts.
    var held by remember { mutableStateOf<Pair<Boolean, Long>?>(null) }
    val s = held?.takeIf { it.first }?.second ?: c.start.coerceAtLeast(0); val e = held?.takeIf { !it.first }?.second ?: if (c.end >= 0) c.end else dur
    Column {
        Box(
            Modifier.fillMaxWidth().height(116.dp).recessed(RoundedCornerShape(18.dp)).semantics { contentDescription = "From ${cueTime(s)} to ${cueTime(e)}" }
                .pointerInput(dur) {
                    val side = 16.dp.toPx()
                    fun ms(x: Float) = ((x - side) / (size.width - 2 * side) * dur).toLong().coerceIn(0, dur)
                    fun x(ms: Long) = side + ms.toFloat() / dur * (size.width - 2 * side)
                    awaitEachGesture {
                        val d = awaitFirstDown(); val a = x(now.start.coerceAtLeast(0)); val z = x(if (now.end >= 0) now.end else dur); val da = abs(d.position.x - a); val dz = abs(d.position.x - z)
                        if (minOf(da, dz) > 26.dp.toPx()) { doSeek(ms(d.position.x)); d.consume(); drag(d.id) { it.consume() }; return@awaitEachGesture }
                        val first = da <= dz; val off = d.position.x - if (first) a else z; d.consume(); Haptics.tick(0.6f)
                        drag(d.id) { it.consume(); held = first to ms(it.position.x - off) }
                        held?.let { (f, v) -> doPut(if (f) now.copy(start = v) else now.copy(end = v)); Haptics.click(0.6f) }; held = null
                    }
                }
                .drawBehind {
                    val side = 16.dp.toPx(); val w = size.width - 2 * side; val mid = size.height * 0.52f; val tall = size.height * 0.36f
                    fun x(ms: Long) = side + ms.toFloat() / dur.coerceAtLeast(1) * w
                    val xs = x(s); val xe = x(e); val p = peaks; val n = p?.size ?: 112; val bw = w / n
                    drawRect(Brush.verticalGradient(listOf(C.Amber.copy(alpha = 0.20f), C.Amber.copy(alpha = 0.05f))), Offset(xs, 0f), Size((xe - xs).coerceAtLeast(0f), size.height))
                    for (i in 0 until n) { val h = ((p?.get(i) ?: 0.05f) * tall).coerceAtLeast(1.5.dp.toPx()); val bx = side + i * bw; val inside = bx + bw / 2 in xs..xe
                        drawRoundRect(if (inside) Brush.verticalGradient(listOf(C.Highlight, C.Amber, C.AmberDeep), mid - h, mid + h) else Brush.verticalGradient(listOf(Color(0xFF3A3D4C), Color(0xFF242632)), mid - h, mid + h), Offset(bx + bw * 0.18f, mid - h), Size(bw * 0.64f, h * 2), CornerRadius(bw * 0.3f)) }
                    if (pos >= 0) { val px = x(pos.coerceIn(0, dur)); drawLine(Color.White, Offset(px, 8.dp.toPx()), Offset(px, size.height - 8.dp.toPx()), 1.5.dp.toPx()); drawCircle(Color.White, 3.5.dp.toPx(), Offset(px, 8.dp.toPx())) }
                    // The marks: a steel post with a grip.
                    for ((mx, on) in listOf(xs to (c.start >= 0 || held?.first == true), xe to (c.end >= 0 || held?.first == false))) {
                        val g = 7.dp.toPx(); val gh = 40.dp.toPx(); val steel = if (on) listOf(Color(0xFFF4F6FB), Color(0xFFAEB4C4), Color(0xFF6E7484)) else listOf(Color(0xFF9197A8), Color(0xFF6A6F80), Color(0xFF474B58))
                        drawRect(Color.Black.copy(alpha = 0.45f), Offset(mx + 1.dp.toPx(), 0f), Size(2.5.dp.toPx(), size.height)); drawRect(steel[1], Offset(mx - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                        drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(mx - g, mid - gh / 2 + 2.dp.toPx()), Size(g * 2, gh), CornerRadius(g)); drawRoundRect(Brush.horizontalGradient(steel, mx - g, mx + g), Offset(mx - g, mid - gh / 2), Size(g * 2, gh), CornerRadius(g))
                        for (k in -1..1) drawLine(Color.Black.copy(alpha = 0.35f), Offset(mx - 3.dp.toPx(), mid + k * 5.dp.toPx()), Offset(mx + 3.dp.toPx(), mid + k * 5.dp.toPx()), 1.dp.toPx())
                    }
                },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp)) { Text(cueTime(s), style = mono(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.weight(1f)); if (pos >= 0) Text(cueTime(pos), style = mono(11.sp, FontWeight.Bold, C.TextHi)); Text(cueTime(e), style = mono(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End) }
    }
}
