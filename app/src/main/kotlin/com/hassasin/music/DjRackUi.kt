package com.hassasin.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext

private val INK = Color(0xFF07080D)
private val LANE = Color(0xFFE3F04A)
private val WHITE = Color(0xFFF2F4FA)

/** What an added track is called, and its colour: what is on it. */
internal fun laneName(l: DjLane) = l.take?.name ?: l.pad?.let { p -> p.name.ifEmpty { p.title } } ?: DjLoops.all.firstOrNull { it.id == l.loop }?.name ?: l.loop
internal fun laneColor(l: DjLane) = if (l.take != null) padColor(DjPad.VOICE) else l.pad?.let { padColor(it.kind) } ?: LANE

/** Says how the song is being taken apart, and gets what is needed for it. Nothing once it is done. */
@Composable
internal fun PartsStrip(modifier: Modifier) {
    val c = LocalContext.current; val v = C.Violet; if (!DjFour.able || Dj.four != null) return; val go = DjFour.coming; val shape = RoundedCornerShape(10.dp)
    val say = when { go != null -> "Getting the vocal cleaner, ${(go * 100).roundToInt()}%"; DjFour.problem.isNotEmpty() -> DjFour.problem; !DjFour.ready -> "Cleaner vocals, with the song's drums and bass as tracks of their own"; DjFour.busy != 0L -> "Cleaning the vocals of this song, ${(DjFour.part * 100).roundToInt()}%. You can go on meanwhile."; else -> return }
    Row(modifier.height(40.dp).plate(shape, false, false).drawBehind { val p = go ?: if (DjFour.busy != 0L) DjFour.part else 0f; if (p > 0) drawRect(Brush.horizontalGradient(listOf(v.copy(alpha = 0.35f), v.copy(alpha = 0.6f))), size = Size(size.width * p, size.height)) }.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(say, style = body(12.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (go == null && !DjFour.ready) Opt("Get it (${DjFour.MB} MB, once)", true, v, Modifier.fillMaxHeight()) { DjFour.fetch(c.applicationContext) }
        else if (go == null && DjFour.problem.isNotEmpty()) Opt("Try again", false, v, Modifier.fillMaxHeight()) { Dj.apartAgain() }
    }
}

// ---- the plugins of a track ----

/** Which track's plugins are open: a track of the remix, or (lane >= 0) an added one. */
internal class RackOf(val track: Int, val lane: Int, /** Only from this beat to that one. */ val a: Int = 0, val z: Int = 0) { val row get() = if (lane >= 0) DjEdits.LANE + lane else track; val part get() = z > a }

@Composable
internal fun Rack(of: RackOf, frame: State<Long>, /** As a step of the studio instead of a page of its own, with this above it. */ page: Modifier? = null, wave: @Composable (Modifier) -> Unit = {}, close: () -> Unit) {
    BackHandler(page == null, close); val st = Dj.desk; val c = Dj.current(); val l = st.lanes.getOrNull(of.lane); if (of.lane >= 0 && l == null) { LaunchedEffect(Unit) { close() }; return }
    val name = l?.let(::laneName) ?: DjTrack.name(of.track, Dj.four != null); val col = l?.let(::laneColor) ?: if (DjTrack.song(of.track)) deckColor(c) else C.Violet; val fits = Dj.fits(of.track, of.lane); val chain = if (of.part) Dj.chain(of.row, of.a, of.z) else Dj.chain(of.track, of.lane); val v = C.Violet
    val live = of.lane < 0 && !DjTrack.song(of.track); val need = of.lane < 0 && DjTrack.song(of.track) && Dj.four == null
    var sel by remember(of) { mutableStateOf(chain.firstOrNull()?.id ?: "") }; var found by remember(of) { mutableStateOf<DjCheck.Found?>(null) }; val shape = RoundedCornerShape(14.dp)
    fun set(k: String = "", f: (List<DjFx>) -> List<DjFx>) { if (of.part) { val n = f(Dj.chain(of.row, of.a, of.z)); Dj.change(k) { s -> DjEdits.each(s, listOf(of.row), of.a, of.z) { it.copy(fx = n) } } } else Dj.chain(of.track, of.lane, k, f) }
    val can = DjPlugs.all.filter { it.fits and fits != 0 && (!live || it.live) }
    val solo = if (l != null) l.solo else of.track in st.solo
    @Composable fun top() = Row(Modifier.fillMaxWidth().height(48.dp).plate(shape, true, false).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val on = Dj.playing[c] && !Dj.paused; RoundKey(38.dp, on, deckColor(c), if (on) "Pause" else "Play", { if (Dj.paused) Dj.resume() else Dj.play(c) }) { Ico(if (on) I.Pause else I.Play, it, 14.dp, filled = true) }
        Box(Modifier.size(4.dp, 26.dp).background(col, RoundedCornerShape(2.dp))); Text("Plugins on $name" + (if (of.part) Dj.engine.decks[c].info?.let { ", ${mmss(it.secAt(it.bar + of.a.toDouble()))} – ${mmss(it.secAt(it.bar + of.z.toDouble()))}" } ?: "" else ""), style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Opt("Alone", solo, WHITE, Modifier.height(36.dp)) { Dj.change { s -> if (l != null) s.copy(lanes = s.lanes.mapIndexed { k, z -> if (k == of.lane) z.copy(solo = !z.solo) else z }) else s.copy(solo = if (solo) s.solo - of.track else s.solo + of.track) } }
        if (chain.isNotEmpty()) Opt(if (chain.any { it.on }) "On" else "Off", chain.any { it.on }, v, Modifier.height(36.dp)) { val on2 = chain.any { it.on }; set { x -> x.map { it.copy(on = !on2) } } }
        Opt(if (Dj.checking) "Listening…" else "Check", Dj.checking, C.Teal, Modifier.height(36.dp)) { Dj.check(of.track, of.lane) { found = it } }
        PlainIconButton(I.Close, "Close the plugins", close, C.TextMid, 40.dp, 18.dp)
    }
    /** What is on the track, in the order the sound goes through it. */
    @Composable fun list(m: Modifier) = Column(m.recessed(shape).padding(6.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        chain.forEach { f -> val k = f.kind ?: return@forEach; val s = RoundedCornerShape(9.dp); val on = sel == f.id
            Row(Modifier.fillMaxWidth().height(42.dp).then(if (on) Modifier.raised(s, 4.dp).border(1.5.dp, v, s) else Modifier.raised(s, 3.dp)).clip(s).clickable { sel = f.id }.semantics { contentDescription = "${k.name}${if (f.on) ", on" else ", off"}" }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clickable { set { DjPlugs.with(it, f.copy(on = !f.on)) } }.semantics { contentDescription = if (f.on) "Switch ${k.name} off" else "Switch ${k.name} on" }, contentAlignment = Alignment.Center) { Lamp(f.on) }
                Text(k.name, style = body(13.sp, FontWeight.Bold, if (f.on) C.TextHi else C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); PlainIconButton(I.Close, "Take ${k.name} off", { set { x -> x.filter { it.id != f.id } } }, C.TextMid, 36.dp, 12.dp) } }
        if (chain.isEmpty()) Text("Nothing on it yet. Tap Check, a style, or add one plugin.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(8.dp))
        val left = can.filter { k -> chain.none { it.id == k.id } }; if (left.isNotEmpty()) Text("Add", style = body(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        left.chunked(2).forEach { r -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) { r.forEach { k -> Opt(k.name, false, v, Modifier.weight(1f).height(36.dp)) { set { DjPlugs.with(it, DjPlugs.new(k.id)) }; sel = k.id } }; if (r.size == 1) Spacer(Modifier.weight(1f)) } }
    }
    @Composable fun styles() = Row(Modifier.fillMaxWidth().height(44.dp).plate(shape, false, false).padding(5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Styles", style = body(12.sp, FontWeight.Bold), modifier = Modifier.padding(start = 6.dp)); Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Opt(if (page != null) "As it is" else "Clean", chain.isEmpty(), v, Modifier.fillMaxHeight()) { set { emptyList() } }
            DjPlugs.chains.filter { it.fits and fits != 0 }.forEach { q -> val x = q.l.filter { f -> can.any { it.id == f.id } }; Opt(q.name, chain == x, v, Modifier.fillMaxHeight()) { set { x }; sel = x.firstOrNull()?.id ?: ""; found = null } } }
        // The same plugins on another track, or on another stretch.
        if (of.part && DjEdits.key(st, of.row)?.let { (t, k) -> DjEdits.pieces(st.edits, t, k, of.a, of.z).any { it.fx != null } } == true) Opt("As the track", false, v, Modifier.fillMaxHeight()) { Dj.change { s -> DjEdits.each(s, listOf(of.row), of.a, of.z) { it.copy(fx = null) } } }
        if (chain.isNotEmpty()) Opt("Copy all", false, C.Teal, Modifier.fillMaxHeight()) { Dj.chainClip = chain }
        Dj.chainClip?.let { x -> val y = x.filter { q -> can.any { it.id == q.id } }; if (y.isNotEmpty() && y != chain) Opt("Paste ${y.size}", false, C.Teal, Modifier.fillMaxHeight()) { set { y }; sel = y.first().id; found = null } }
    }
    @Composable fun one(m: Modifier) { val f = chain.firstOrNull { it.id == sel } ?: chain.firstOrNull(); val r = found
        Column(m.plate(shape, false, false).padding(10.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (r != null) {
                Text("What the check heard", style = body(14.sp, FontWeight.Bold)); r.why.forEach { Row { Box(Modifier.padding(top = 6.dp, end = 8.dp).size(5.dp).background(C.Teal, RoundedCornerShape(3.dp))); Text(it, style = body(12.5.sp, FontWeight.Medium, C.TextHi)) } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { val x = r.l.filter { q -> can.any { it.id == q.id } }; if (x.isNotEmpty()) Opt("Put these ${x.size} plugins on", true, v, Modifier.height(40.dp)) { set { x }; sel = x.first().id; found = null }; Opt("Leave it as it is", false, v, Modifier.height(40.dp)) { found = null } }
                return@Column }
            val k = f?.kind; if (f == null || k == null) { Text(if (fits == DjPlugs.VOICE) "Check listens to the voice and puts on what it needs: clean-up, Autotune, EQ, compressor and room." else "Check listens to this track and puts on what it needs.", style = body(13.sp, color = C.TextMid)); return@Column }
            Text(k.name, style = body(15.sp, FontWeight.Bold)); Text(k.what, style = body(12.sp, color = C.TextMid))
            if (k.styles.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { k.styles.forEach { (n, p) -> Opt(n, f.p == p, v, Modifier.height(36.dp)) { set { DjPlugs.with(it, f.copy(p = p, on = true)) } } } }
            k.knobs.forEachIndexed { q, z -> val x = DjPlugs.knob(f, q)
                Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) { Text(z.name, style = body(12.sp, FontWeight.Bold), maxLines = 1, modifier = Modifier.width(98.dp)); Slide(x, v, "${k.name}: ${z.name}", Modifier.weight(1f).fillMaxHeight()) { n -> set("${of.track}/${of.lane}/${k.id}$q") { y -> val g = y.firstOrNull { it.id == k.id } ?: f; DjPlugs.with(y, g.copy(p = List(k.knobs.size) { j -> if (j == q) (if (abs(n - z.start) < 0.02f) z.start else n) else DjPlugs.knob(g, j) })) } }
                    Text(z.show(x), style = mono(12.sp, FontWeight.Bold, C.TextHi), maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(84.dp)) } }
        } }
    @Composable fun short() { val h = Modifier.fillMaxHeight(); Opt("Alone", solo, WHITE, h) { Dj.change { s -> s.copy(solo = if (solo) s.solo - of.track else setOf(of.track)) } }; if (chain.isNotEmpty()) Opt(if (chain.any { it.on }) "Plugins on" else "Plugins off", chain.any { it.on }, v, h) { val on2 = chain.any { it.on }; set { x -> x.map { it.copy(on = !on2) } } }; Opt(if (Dj.checking) "Listening…" else "Check and clean", !Dj.checking && chain.isEmpty(), C.Teal, h) { Dj.check(of.track, of.lane) { found = it } } }
    if (page != null) BoxWithConstraints(page) { val wide = maxWidth > maxHeight; val g = Arrangement.spacedBy(6.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = g) {
            if (wide) Row(Modifier.fillMaxWidth().height(58.dp), g, Alignment.CenterVertically) { wave(Modifier.weight(1f).fillMaxHeight()); short() } else { wave(Modifier.fillMaxWidth().height(84.dp)); Row(Modifier.fillMaxWidth().height(42.dp), g) { short() } }
            styles(); if (wide) Row(Modifier.fillMaxWidth().weight(1f), g) { list(Modifier.width(276.dp).fillMaxHeight()); one(Modifier.weight(1f).fillMaxHeight()) } else { one(Modifier.fillMaxWidth().weight(1.2f)); list(Modifier.fillMaxWidth().weight(1f)) } } }
    else Box(Modifier.fillMaxSize().background(Color(0xFF08090B)).clickable(remember { MutableInteractionSource() }, null) {}) { BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(6.dp)) { val wide = maxWidth > maxHeight
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            top(); if (need) { PartsStrip(Modifier.fillMaxWidth()); Text(if (!DjFour.able) "Plugins on the song's own tracks need a phone with 8 GB of memory. They work on new beats, pieces and your own voice." else "Plugins on the song's own tracks begin as soon as the song is taken apart. You can set them now.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 8.dp)) }
            styles(); if (wide) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { list(Modifier.width(276.dp).fillMaxHeight()); one(Modifier.weight(1f).fillMaxHeight()) } else { one(Modifier.fillMaxWidth().weight(1.2f)); list(Modifier.fillMaxWidth().weight(1f)) }
        } } }
}
/** A small lamp: lit while something is on. */
@Composable
internal fun Lamp(on: Boolean) = Canvas(Modifier.size(16.dp)) { val r = size.minDimension / 2; drawCircle(Color.Black, r); if (on) { drawCircle(C.Violet.copy(alpha = 0.35f), r * 1.5f); drawCircle(Brush.radialGradient(listOf(Color.White, C.Violet), center.copy(x = center.x - r * 0.25f, y = center.y - r * 0.25f), r), r * 0.72f) } else drawCircle(Color(0xFF3A3D49), r * 0.72f) }

// ---- a new track ----

@Composable
internal fun AddTrack(bars: () -> Set<Int>, beat: () -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current; val shape = RoundedCornerShape(16.dp)
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) { Dj.record(); close() } else Dj.takeNote = "Without the microphone your voice can't be recorded" }
    BackHandler(onBack = close)
    @Composable fun way(col: Color, icon: String, title: String, what: String, m: Modifier, tap: () -> Unit) = Row(m.raised(RoundedCornerShape(12.dp), 5.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = tap).padding(12.dp).semantics { contentDescription = title }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).rubber(true, col, RoundedCornerShape(21.dp), 21.dp), contentAlignment = Alignment.Center) { Ico(icon, INK, 20.dp) }; Column(Modifier.padding(start = 12.dp).weight(1f)) { Text(title, style = body(14.sp, FontWeight.Bold), maxLines = 1); Text(what, style = body(12.sp, color = C.TextMid), maxLines = 3, lineHeight = 15.sp) } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).clickable(remember { MutableInteractionSource() }, null, onClick = close).systemBarsPadding().displayCutoutPadding().padding(14.dp), contentAlignment = Alignment.Center) { BoxWithConstraints { val wide = maxWidth > maxHeight
        Column(Modifier.fillMaxWidth(if (wide) 0.86f else 1f).plate(shape, true, false).clickable(remember { MutableInteractionSource() }, null) {}.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("What goes on the new track?", style = body(16.sp, FontWeight.Bold), modifier = Modifier.weight(1f)); PlainIconButton(I.Close, "Close", close, C.TextMid, 38.dp, 17.dp) }
            val m = if (wide) Modifier.height(88.dp) else Modifier.fillMaxWidth().height(84.dp)
            val ways = listOf<@Composable (Modifier) -> Unit>(
                { way(padColor(DjPad.VOICE), I.Artist, "A piece of a song", "Vocals, music, drums or bass, from this song or any other. You choose the part and trim it.", it) { DjBoard.editing = DjBoard.LANE; DjBoard.laneBars = bars(); close() } },
                { way(LANE, I.Pencil, "A beat", "Tapped with your fingers, placed step by step, or a ready one that you change.", it) { close(); beat() } },
                { way(padColor(DjPad.VOICE), I.Artist, "Your own voice", "The song plays and you sing or speak. Wear headphones, so only you are recorded.", it) { if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) { Dj.record(); close() } else mic.launch(android.Manifest.permission.RECORD_AUDIO) } })
            if (wide) ways.chunked(2).forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { r.forEach { it(m.weight(1f)) } } } else ways.forEach { it(m) }
        } } }
}

/** While your voice is recorded: how loud, and the key that ends it. */
@Composable
internal fun Recording(modifier: Modifier) { val x = DjTakes.level; val note = Dj.takeNote; val red = C.Limit; val s = RoundedCornerShape(12.dp)
    if (x != null) Row(modifier.height(52.dp).plate(s, true, false).border(1.5.dp, red, s).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Recording you", style = body(13.sp, FontWeight.Bold)); Canvas(Modifier.width(120.dp).height(12.dp)) { drawRoundRect(Color.Black, cornerRadius = CornerRadius(6f)); val w = size.width * x.let { kotlin.math.sqrt(it) }.coerceIn(0f, 1f); drawRoundRect(if (x > 0.95f) red else C.Ok, size = Size(w, size.height), cornerRadius = CornerRadius(6f)) }
        Text(if (x > 0.95f) "Too loud" else if (x < 0.01f) "Too quiet" else "Good", style = body(12.sp, FontWeight.Medium, C.TextMid), modifier = Modifier.width(62.dp)); Opt("Stop and keep it", true, red, Modifier.height(38.dp)) { DjTakes.stop() } }
    else if (note.isNotEmpty()) { LaunchedEffect(note) { kotlinx.coroutines.delay(6000); Dj.takeNote = "" }; Text(note, style = body(13.sp, FontWeight.Bold), modifier = modifier.plate(s, true, false).clickable { Dj.takeNote = "" }.padding(12.dp)) }
}

// ---- in time ----

/** Every track's strokes in one bar laid over each other, against those of the song. */
@Composable
internal fun SyncBoard(c: Int, i: DjInfo, frame: State<Long>, wide: Boolean, modifier: Modifier) {
    val st = Dj.studio; val v = C.Violet; val shape = RoundedCornerShape(12.dp); val g = Dj.grid
    val rows by produceState<List<Dj.Timing>?>(null, i, st.lanes.map { Triple(it.loop, it.pad, it.late) to it.take }, st.late, st.racks, st.genre, Dj.remix, Dj.four) { kotlinx.coroutines.delay(120); value = Dj.timing(c, i) }
    @Composable fun fold(f: FloatArray?, col: Color, m: Modifier) = Canvas(m.screen(RoundedCornerShape(8.dp))) {
        for (b in 0..3) { val x = size.width * b / 4; drawLine(Color.White.copy(alpha = if (b == 0) 0.75f else 0.4f), Offset(x + 1, 0f), Offset(x + 1, size.height), (if (b == 0) 2.dp else 1.dp).toPx()); for (q in 1..3) drawLine(Color.White.copy(alpha = 0.1f), Offset(x + size.width * q / 16, 0f), Offset(x + size.width * q / 16, size.height), 1f) }
        if (f != null) { val top = f.max().coerceAtLeast(1e-6f); val w = size.width / f.size; for (k in f.indices) { val h = (f[k] / top).coerceIn(0f, 1f) * size.height * 0.9f; if (h > 1) drawLine(col, Offset((k + 0.5f) * w, size.height), Offset((k + 0.5f) * w, size.height - h), w + 0.6f) } }
        frame.value; val p = ((Dj.engine.decks[c].beat - i.bar) / 4).let { it - floor(it) }.toFloat() * size.width; drawLine(Color.White, Offset(p, 0f), Offset(p, size.height), 1.5.dp.toPx())
    }
    @Composable fun tell(t: Dj.Timing) { val ms = t.late; val ok = ms != null && abs(ms) <= 6; val col = if (ms == null) C.TextMid else if (ok) C.OkText else C.WarnText
        Row(verticalAlignment = Alignment.CenterVertically) { if (ms != null) Ico(if (ok) I.Check else I.Clock, col, 13.dp); Text(if (ms == null) t.why else if (ok) "In time" else "${abs(ms).roundToInt()} ms ${if (ms > 0) "late" else "early"}", style = body(12.sp, FontWeight.Bold, col), maxLines = 2, modifier = Modifier.padding(start = 4.dp)) } }
    @Composable fun nudge(by: Float, say: String, name: String, tap: () -> Unit) = Slab(say, false, v, "$name ${if (by < 0) "earlier" else "later"} by ${abs(by).roundToInt()} milliseconds", Modifier.size(44.dp, 34.dp), lamp = false, small = true) { tap() }
    @Composable fun tracks(m: Modifier) = Column(m.plate(shape, false, false).padding(6.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val l = rows; if (l == null) { Text("Listening to the strokes…", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(8.dp)); return@Column }
        l.forEach { t -> val col = if (t.lane == Dj.SONG) deckColor(c) else if (t.lane == Dj.NEW) v else st.lanes.getOrNull(t.lane)?.let(::laneColor) ?: LANE
            val move = { by: Float -> if (t.lane == Dj.NEW) Dj.change("late") { it.copy(late = (it.late + by).coerceIn(-300f, 300f)) } else Dj.change("late${t.lane}") { s -> s.copy(lanes = s.lanes.mapIndexed { k, z -> if (k == t.lane) z.copy(late = (z.late + by).coerceIn(-500f, 500f)) else z }) } }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(3.dp, 20.dp).background(col, RoundedCornerShape(2.dp))); Text(t.name, style = body(12.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); tell(t)
                    if (t.lane != Dj.SONG) { nudge(-5f, "− 5", t.name) { move(-5f) }; Text("%+.0f ms".format(t.moved), style = mono(11.sp, FontWeight.Bold, C.TextHi), textAlign = TextAlign.Center, modifier = Modifier.width(56.dp)); nudge(5f, "+ 5", t.name) { move(5f) }; val ms = t.late; if (ms != null && abs(ms) > 1.5f) Opt("Line up", abs(ms) > 6, v, Modifier.height(34.dp)) { move(-ms) } }
                }
                fold(t.fold, lerpColor(col, Color.White, 0.25f), Modifier.fillMaxWidth().height(46.dp))
            } }
    }
    @Composable fun grid(m: Modifier) = Column(m.plate(shape, false, false).padding(10.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Beats of the song", style = body(14.sp, FontWeight.Bold)); Text("Listen to the click. It should fall on the drums, and its high tone on the first beat.", style = body(12.sp, color = C.TextMid))
        val on by remember { derivedStateOf { frame.value; Dj.engine.pads.on[DjPadPlayer.TRY] != 0 && DjBoard.heard?.loop == "click" } }; Slab(if (on) "Stop the click" else "Hear the click", on, v, "Hear the click", Modifier.fillMaxWidth().height(40.dp)) { if (on) DjBoard.quiet() else { if (!Dj.playing[c]) Dj.play(c); DjBoard.listen(DjPad(-1000L, "Click", kind = DjPad.BEAT, loop = "click", play = DjPad.ROUND, beats = 4)) } }
        @Composable fun row(name: String, a: String, b: String, da: String, dbb: String, ta: () -> Unit, tb: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(name, style = body(12.sp, FontWeight.Bold), modifier = Modifier.weight(1f)); Slab(a, false, v, da, Modifier.size(68.dp, 36.dp), lamp = false, small = true) { ta() }; Slab(b, false, v, dbb, Modifier.size(68.dp, 36.dp), lamp = false, small = true) { tb() } }
        row("First beat of the bar", "Before", "After", "The first beat is one beat earlier", "The first beat is one beat later", { Dj.regrid { it.copy(beats = it.beats - 1) } }) { Dj.regrid { it.copy(beats = it.beats + 1) } }
        row("All beats" + (if (g.ms != 0f) ", %+.0f ms".format(g.ms) else ""), "− 5 ms", "+ 5 ms", "All beats 5 milliseconds earlier", "All beats 5 milliseconds later", { Dj.regrid { it.copy(ms = it.ms - 5) } }) { Dj.regrid { it.copy(ms = it.ms + 5) } }
        Text("Counted as ${i.bpm.roundToInt()} BPM", style = body(12.sp, FontWeight.Bold)); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Half" to -1, "As found" to 0, "Double" to 1).forEach { (s, k) -> Opt(s, g.times == k, v, Modifier.weight(1f).height(36.dp)) { Dj.regrid { it.copy(times = k) } } } }
        if (!g.none) Slab("Back to the beats that were found", false, v, "Back to the beats that were found", Modifier.fillMaxWidth().height(36.dp), lamp = false, small = true) { Dj.regrid { DjGrid() } }
    }
    if (wide) Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) { tracks(Modifier.weight(1f).fillMaxHeight()); grid(Modifier.width(286.dp).fillMaxHeight()) }
    else Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) { tracks(Modifier.fillMaxWidth().weight(1.3f)); grid(Modifier.fillMaxWidth().weight(1f)) }
}
