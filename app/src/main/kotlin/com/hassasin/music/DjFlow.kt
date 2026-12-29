package com.hassasin.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val INK = Color(0xFF07080D)
private val WHITE = Color(0xFFF2F4FA)
/** Pieces have the colour of a voice wherever they are. */
internal val PIECE = padColor(DjPad.VOICE)

/** Seconds with tenths. */
internal fun fine(s: Double): String { val t = Math.round(s.coerceAtLeast(0.0) * 10); return "%d:%02d.%d".format(t / 600, t / 10 % 60, t % 10) }

/** The whole of the singing in one line: a tap or a drag goes there. */
@Composable
internal fun VoiceLine(c: Int, i: DjInfo, frame: State<Long>, modifier: Modifier) {
    val text = rememberTextMeasurer(32); val clean = Dj.four != null; var hold by remember(i) { mutableStateOf<Float?>(null) }
    Canvas(modifier.screen(RoundedCornerShape(10.dp)).pointerInput(i) { awaitEachGesture { val d = awaitFirstDown(); d.consume(); fun f(x: Float): Float { return (x / size.width).coerceIn(0f, 0.999f) }; hold = f(d.position.x); while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; e.consume(); hold = f(e.position.x); if (!e.pressed) { Dj.unloop(c); Dj.seek(c, hold!! * i.durSec.toDouble()); break } }; hold = null } }.semantics { contentDescription = "The vocals of the song: tap to go there" }) {
        frame.value; Dj.shapes; val own = Dj.shape?.takeIf { it.id == Dj.tracks[c]?.id }; val w = 3.dp.toPx(); val n = (size.width / w).toInt().coerceAtLeast(1); val mid = size.height / 2; val col = deckColor(c); val f = hold ?: (Dj.engine.decks[c].sec / i.durSec).toFloat()
        for (k in 0 until n) { val a = k * i.durSec.toDouble() / n; val z = (k + 1) * i.durSec.toDouble() / n; val x = k * w; val e = own?.at(0, a, z) ?: -1f; val past = (k + 0.5f) / n <= f
            if (e < 0) drawLine(Color.White.copy(alpha = 0.12f), Offset(x, mid), Offset(x + w * 0.6f, mid), 2f)
            else if (own!!.still(0, a, z)) drawLine(col.copy(alpha = 0.3f), Offset(x, mid), Offset(x + w, mid), 1f)
            else { val h = max(2f, Math.pow(e.toDouble(), 0.8).toFloat() * mid * 0.86f); drawLine(if (past) col else lerpColor(col, Color.Black, 0.45f), Offset(x + w / 2, mid - h), Offset(x + w / 2, mid + h), w * 0.62f) } }
        val x = f * size.width; drawLine(Color.White.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, size.height), 5.dp.toPx()); drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
        say(text, if (clean) "Vocals, cleaned" else "Vocals, not cleaned yet", 8.dp.toPx(), 4.dp.toPx(), 10, C.TextHi, size.width); if (hold != null) say(text, fine(f * i.durSec.toDouble()), (x + 6.dp.toPx()).coerceAtMost(size.width - 60.dp.toPx()), size.height - 17.dp.toPx(), 11, Color.White, 80.dp.toPx())
    }
}

/** Cutting: the singing large, every line of it ready to be tapped, and the pieces that were kept. */
@Composable
internal fun PiecesStep(c: Int, i: DjInfo, frame: State<Long>, wide: Boolean, modifier: Modifier, solo: (Int) -> Unit, place: (DjCut) -> Unit) {
    val st = Dj.desk; val song = Dj.tracks[c]; val v = PIECE; val shape = RoundedCornerShape(12.dp); var from by remember(song?.id) { mutableStateOf(DjTrack.VOICE) }; val view = remember(song?.id) { TimeView(wide).also { it.bar = if (wide) 70f else 46f } }
    /** What is being cut, in beats, and which kept piece that is (0 = none yet). */
    var sel by remember(song?.id) { mutableStateOf<Pair<Double, Double>?>(null) }; var id by remember(song?.id) { mutableLongStateOf(0L) }; var name by remember(song?.id) { mutableStateOf("") }; var naming by remember { mutableStateOf(false) }
    val words by produceState(emptyList<DjLine>(), song?.id, i) { value = song?.let { Dj.lines(it) }.orEmpty() }; val part = DjShape.PARTS.indexOf(from).coerceAtLeast(0)
    val lines by produceState(emptyList<DjPieces.Phrase>(), song?.id, Dj.shapes, words, part, Dj.four != null) { val s = Dj.shape?.takeIf { it.id == song?.id }; value = if (s == null) emptyList() else withContext(Dispatchers.Default) { DjPieces.phrases(s, part, if (part == 0) words else emptyList()) } }
    val open = st.cuts.firstOrNull { it.id == id }; val now = sel; val d = Dj.engine.decks[c]
    fun sec(b: Double) = i.secAt(i.bar + b)
    fun beat(s: Double) = i.beatAt(s) - i.bar
    val looped by remember(c, i) { derivedStateOf { frame.value; d.loopOn } }
    fun play(a: Double, z: Double) { Dj.loop(c, i.bar + a, i.bar + z); if (Dj.paused) Dj.resume(); if (!Dj.playing[c]) Dj.play(c) }
    fun set(a: Double, z: Double) { sel = a to z; if (id != 0L) Dj.change("cut$id") { DjPieces.trim(it, id, a, z) }; if (looped) Dj.loop(c, i.bar + a, i.bar + z) }
    fun take(p: DjPieces.Phrase) { id = 0; name = p.name; val a = beat(p.a).coerceAtLeast(0.0); val z = beat(p.z); sel = a to z; if (looped || Dj.playing[c]) play(a, z) }
    fun keep() { val s = sel ?: return; val n = System.currentTimeMillis(); val title = name.ifEmpty { "Piece ${st.cuts.size + 1}" }; Dj.change { it.copy(cuts = it.cuts + DjCut(n, title, s.first, s.second, from)) }; id = n }
    LaunchedEffect(open == null, id) { if (id != 0L && open == null) { id = 0; sel = null } }

    @Composable fun source(m: Modifier) = Row(m, horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(DjTrack.VOICE to "Vocals", DjTrack.TUNE to "Music", DjTrack.RECORD to "Drums", DjTrack.LOW to "Bass").filter { Dj.four != null || it.first <= DjTrack.TUNE }.forEach { (t, n) -> Opt(n, from == t, deckColor(c), Modifier.fillMaxHeight()) { if (from != t) { from = t; sel = null; id = 0L } } }
        Opt("Alone", st.solo == setOf(from), WHITE, Modifier.fillMaxHeight()) { solo(from) } }
    @Composable fun RowScope.nudge(end: Boolean) { val (a, z) = now ?: return; val by = beat(sec(a) + 0.02) - a
        for (k in listOf(-1, 1)) Slab(if (k < 0) "−" else "+", false, v, "${if (end) "End" else "Start"} a little ${if (k < 0) "earlier" else "later"}", Modifier.width(38.dp).fillMaxHeight(), lamp = false) { if (end) set(a, max(a + 0.25, z + k * by)) else set((a + k * by).coerceIn(0.0, z - 0.25), z) } }
    @Composable fun trim(m: Modifier) { if (now != null) Row(m, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Text("Start", style = body(12.sp, FontWeight.Bold)); nudge(false); Text("${fine(sec(now.first))} – ${fine(sec(now.second))}", style = mono(12.5.sp, FontWeight.Bold, C.TextHi), maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp)); nudge(true); Text("End", style = body(12.sp, FontWeight.Bold)) } }
    @Composable fun keys(m: Modifier) = Row(m, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { val h = Modifier.fillMaxHeight()
        if (now == null) Text(if (lines.isEmpty()) (if (Dj.four == null) "The lines show up here once the vocals are clean. You can already hold and drag over the wave." else "Listening for the lines…") else "Tap a line below, or hold and drag over the wave", style = body(12.sp, color = C.TextMid), maxLines = 2)
        else { Opt(if (looped) "Stop" else "Hear it", looped, WHITE, h) { if (looped) { Dj.unloop(c); if (Dj.playing[c]) Dj.play(c) } else play(now.first, now.second) }
            if (open == null) Opt("Keep this piece", true, v, h) { keep() }
            else { Opt("Place it", true, v, h) { place(open) }; Opt("Name", false, v, h) { naming = true }; Opt("Delete", false, C.Limit, h) { Dj.change { s -> s.copy(cuts = s.cuts.filter { it.id != open.id }) }; id = 0; sel = null } } } }
    @Composable fun kept(m: Modifier) = Row(m.plate(shape, false, false).padding(5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Text("Your pieces", style = body(12.sp, FontWeight.Bold), modifier = Modifier.padding(start = 6.dp))
        if (st.cuts.isEmpty()) Text("None yet. What you keep waits here, and in step 4.", style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { st.cuts.forEach { p -> Opt(p.name, p.id == id, v, Modifier.fillMaxHeight()) { from = p.t; id = p.id; name = p.name; sel = p.a to p.z; view.show(p.a.toFloat(), p.z.toFloat()); if (looped) play(p.a, p.z) } } } }
    @Composable fun found(m: Modifier) = Row(m.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { lines.forEach { p -> val on = now != null && abs(sec(now.first) - p.a) < 0.05; Opt("${mmss(p.a)}  ${p.name}", on, deckColor(c), Modifier.fillMaxHeight()) { take(p); view.show(beat(p.a).toFloat(), beat(p.z).toFloat()) } } }
    val wave = @Composable { m: Modifier -> CutWave(c, i, frame, view, from, now, id == 0L, lines, m, ::set, { a, z -> id = 0; name = ""; sel = a to z; if (looped) play(a, z) }, ::take) }
    val mid = Modifier.fillMaxWidth()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (wide) { wave(mid.weight(1f)); Row(mid.height(40.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { keys(Modifier.weight(1f).fillMaxHeight()); trim(Modifier.fillMaxHeight()); if (now == null) source(Modifier.fillMaxHeight()) } }
        else { source(mid.height(38.dp)); wave(mid.weight(1f)); trim(mid.height(42.dp)); keys(mid.height(44.dp)) }
        if (lines.isNotEmpty()) found(mid.height(40.dp)); kept(mid.height(48.dp))
    }
    if (naming && open != null) Naming("Name of the piece", open.name, v, { naming = false }) { n -> naming = false; Dj.change { s -> s.copy(cuts = s.cuts.map { if (it.id == open.id) it.copy(name = n) else it }) } }
}

/** The wave that is cut: tap a line to take it, pull its ends to trim, hold and drag to choose freely, two fingers to look closer. */
@Composable
private fun CutWave(c: Int, i: DjInfo, frame: State<Long>, view: TimeView, track: Int, sel: Pair<Double, Double>?, fresh: Boolean, lines: List<DjPieces.Phrase>, modifier: Modifier, set: (Double, Double) -> Unit, free: (Double, Double) -> Unit, take: (DjPieces.Phrase) -> Unit) {
    val bars = max(1, (i.beats.size - 1 - i.bar) / 4); val end = bars * 4.0; view.density = LocalDensity.current.density; view.bars = bars; val text = rememberTextMeasurer(128); val touch = LocalHapticFeedback.current; val drag = rememberScrollableState { d -> val was = view.at; view.move(-d); was - view.at }
    val now by rememberUpdatedState(sel); val found by rememberUpdatedState(lines); val put by rememberUpdatedState(set); val any by rememberUpdatedState(free); val took by rememberUpdatedState(take); val part = DjShape.PARTS.indexOf(track).coerceAtLeast(0); val col = deckColor(c)
    fun beat(s: Double) = i.beatAt(s) - i.bar
    val bar by remember(c, i) { derivedStateOf { frame.value; floor((Dj.engine.decks[c].beat - i.bar) / 4).toInt() } }
    LaunchedEffect(bar, view.room, i) { val x = bar * view.px; if (view.room > 10 && (view.at < 0 || sel == null && !view.busy && !drag.isScrollInProgress && System.nanoTime() - view.touched > 4_000_000_000L && (x < view.at || x > view.at + view.room * 0.9f))) view.at = (x - view.room * 0.12f).coerceIn(0f, max(0f, bars * view.px - view.room)) }
    Canvas(modifier.screen(RoundedCornerShape(12.dp)).scrollable(drag, Orientation.Horizontal).pointerInput(i) { awaitEachGesture {
        val d = awaitFirstDown(requireUnconsumed = false); val o = d.position; val s = now; val reach = 26.dp.toPx()
        fun at(x: Float) = view.beat(x).toDouble().coerceIn(0.0, end)
        /** The nearest beginning or end of a line, if one is near. */
        fun snap(b: Double, first: Boolean): Double { val near = found.map { beat(if (first) it.a else it.z) }.minByOrNull { abs(it - b) } ?: return b; return if (abs(near - b) / 4 * view.px < 7.dp.toPx()) near else b }
        suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.follow(f: (Float) -> Unit) { var x = o.x; view.busy = true; try { while (true) { val e = withTimeoutOrNull(16) { awaitPointerEvent() }; if (e != null) { val q = e.changes.firstOrNull { it.id == d.id } ?: return; q.consume(); x = q.position.x; if (!q.pressed) return }; view.edge(x); f(x) } } finally { view.busy = false; view.touched = System.nanoTime() } }
        if (s != null) { val a = view.x(s.first.toFloat()); val z = view.x(s.second.toFloat()); val inside = min(18.dp.toPx(), (z - a) / 3); val side = if (o.x > a - reach && o.x < a + inside) 1 else if (o.x > z - inside && o.x < z + reach) 2 else 0
            if (side != 0) { d.consume(); follow { x -> val b = snap(at(x), side == 1); if (side == 1) put(min(b, s.second - 0.25), s.second) else put(s.first, max(b, s.first + 0.25)) }; return@awaitEachGesture } }
        var kind = 0
        val quick = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { while (true) { val e = awaitPointerEvent(); if (e.changes.count { it.pressed } >= 2) { kind = 3; break }; val q = e.changes.firstOrNull { it.id == d.id }; if (q == null) { kind = 5; break }; if (!q.pressed) { kind = if (q.isConsumed) 5 else 1; break }; if (q.isConsumed || (q.position - o).getDistance() > viewConfiguration.touchSlop) { kind = 4; break } }; true }
        if (quick == null) kind = 2
        while (kind == 4) { val e = awaitPointerEvent(); if (e.changes.count { it.pressed } >= 2) kind = 3 else if (e.changes.none { it.pressed }) kind = 5 }
        when (kind) {
            1 -> { val b = at(o.x); val t = i.secAt(i.bar + b); val p = found.firstOrNull { t >= it.a && t < it.z }; if (p != null) took(p) else { Dj.unloop(c); Dj.seek(c, t.coerceAtLeast(0.0)) } }
            2 -> { touch.performHapticFeedback(HapticFeedbackType.LongPress); val b0 = at(o.x); follow { x -> val b = at(x); if (abs(b - b0) > 0.25) any(snap(min(b0, b), true), snap(max(b0, b), false)) } }
            3 -> { view.busy = true; var d0 = 0f; var x0 = 0f; while (true) { val e = awaitPointerEvent(); val l = e.changes.filter { it.pressed }; e.changes.forEach { it.consume() }; if (l.isEmpty()) break; if (l.size < 2) { d0 = 0f; continue }; val w = max(30f, (l[0].position - l[1].position).getDistance()); val x = (l[0].position.x + l[1].position.x) / 2; if (d0 > 0) { view.zoom(w / d0, x); view.move(x0 - x) }; d0 = w; x0 = x }; view.busy = false; view.touched = System.nanoTime() }
        }
    } }.semantics { contentDescription = "The wave to cut: tap a line to take it, pull its ends to trim it" }) {
        frame.value; Dj.shapes; view.room = size.width; if (view.at < 0) return@Canvas; val own = Dj.shape?.takeIf { it.id == Dj.tracks[c]?.id }; val px = view.px; val top = 20.dp.toPx(); val h = size.height - top - 4.dp.toPx(); val a = max(0, (view.at / px).toInt()); val z = min(bars - 1, ((view.at + size.width) / px).toInt())
        for (b in a..z + 1) { val x = b * px - view.at; drawLine(Color.White.copy(alpha = if (b % 4 == 0) 0.2f else 0.09f), Offset(x, 0f), Offset(x, size.height), 1f); if (view.bar >= 60f) for (q in 1..3) drawLine(Color.White.copy(alpha = 0.04f), Offset(x + q * px / 4, top), Offset(x + q * px / 4, size.height), 1f) }
        // Every line that was found, as a plate behind its wave.
        for (p in lines) { val x = view.x(beat(p.a).toFloat()); val w = view.x(beat(p.z).toFloat()) - x; if (x > size.width || x + w < 0) continue; drawRoundRect(col.copy(alpha = 0.13f), Offset(x, top), Size(w, h), CornerRadius(5.dp.toPx())); val f = max(x, 0f); say(text, p.name, f + 4.dp.toPx(), 3.dp.toPx(), 11, C.TextHi, x + w - f - 6.dp.toPx()) }
        ups(i, own, a * 4, (z + 1) * 4, 0, px, view.at, top, h, track, lerpColor(col, Color.White, 0.2f), 1f)
        sel?.let { (p, q) -> val x = view.x(p.toFloat()); val y = view.x(q.toFloat()); clipRect(max(0f, x), top, min(size.width, y).coerceAtLeast(max(0f, x)), top + h) { drawRect(PIECE.copy(alpha = 0.24f), Offset(x, top), Size(y - x, h)); ups(i, own, max(0, floor(p).toInt()), min(bars * 4, q.toInt() + 1), 0, px, view.at, top, h, track, Color.White, 1f) }
            drawRoundRect(PIECE, Offset(x, top), Size(y - x, h), CornerRadius(5.dp.toPx()), style = Stroke(2.dp.toPx())); grip(x, top, h, -1, true); grip(y, top, h, 1, true) }
        val x = view.x((Dj.engine.decks[c].beat - i.bar).toFloat()); if (x in 0f..size.width) { drawLine(Color.White.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, size.height), 5.dp.toPx()); drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx()) }
    }
}
