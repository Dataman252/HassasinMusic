package com.hassasin.music

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val INK = Color(0xFF07080D)
private val WHITE = Color(0xFFF2F4FA)
private val LIME = Color(0xFFE3F04A)
private val GRAY = Color(0xFF6E7282)

/** What is chosen on the timeline: these rows (see [DjEdits.key]) from beat [a] to beat [z]. [block]: one block that was tapped; dragging its ends trims it. */
internal data class Pick(val rows: Set<Int>, val a: Int, val z: Int, val block: Boolean = false)

/** Which stretch of the song the timeline shows. */
@Stable
internal class TimeView(wide: Boolean) {
    /** How wide a bar is, in dp. */
    var bar by mutableFloatStateOf(if (wide) 26f else 20f)
    /** What is scrolled away on the left, in pixels; -1 = not laid out yet. */
    var at by mutableFloatStateOf(-1f); var room by mutableFloatStateOf(1f); var density = 1f; var bars = 1
    /** The last time a finger moved it. */
    var touched = 0L; var busy by mutableStateOf(false)
    val px get() = bar * density
    /** What a finger holds on to: bars, and beats once they are wide enough. */
    val step get() = if (bar >= 100f) 1 else 4
    fun beat(x: Float) = (x + at) / px * 4
    fun x(beat: Float) = beat / 4 * px - at
    fun move(d: Float) { at = (at + d).coerceIn(0f, max(0f, bars * px - room)); touched = System.nanoTime() }
    fun zoom(by: Float, x: Float = room / 2) { val b = beat(x); bar = (bar * by).coerceIn(5f, 190f); at = 0f; move(b / 4 * px - x) }
    /** Beats [a] to [z] in the middle, with some room around them. */
    fun show(a: Float, z: Float) { if (room < 10) return; bar = (room * 0.6f / density / max(1f, z - a) * 4).coerceIn(5f, 190f); at = 0f; move((a + z) / 8 * px - room / 2) }
    /** Moves on while a finger is at the edge. */
    fun edge(x: Float) { val e = 34 * density; if (x < e) move(-(e - x).coerceAtMost(e) * 0.3f) else if (x > room - e) move((x - room + e).coerceAtMost(e) * 0.3f) }
}

/** One block as it is drawn. [by]: so many beats further on is what it plays. */
private class Block(val a: Int, val z: Int, val on: Boolean, val by: Int = 0, val k: Float = 1f, val fx: Boolean = false, val plain: Boolean = false, /** Silent at its ends, in beats. */ val i: Float = 0f, val o: Float = 0f, val name: String = "")

private fun blocks(s: DjStudio, row: Int, sheet: Sheet, bars: Int): List<Block> {
    val out = ArrayList<Block>(); val key = DjEdits.key(s, row)
    fun piece(e: DjEdit, plain: Boolean) = Block(e.a, e.z, !e.mute, e.src - e.a, DjStudio.gain(e.v), e.fx != null, plain && e.plain, e.i, e.o, DjPieces.of(s.cuts, e)?.name ?: "")
    if (row >= DjEdits.LANE) { val on = s.lanes.getOrNull(row - DjEdits.LANE)?.on ?: return out; var b = 0
        while (b < bars) { var e = b; while (e < bars && (e in on) == (b in on)) e++; if (b !in on || key == null) out += Block(b * 4, e * 4, b in on) else DjEdits.pieces(s.edits, key.first, key.second, b * 4, e * 4).mapTo(out) { piece(it, false) }; b = e } }
    else if (DjTrack.song(row)) for (e in DjEdits.pieces(s.edits, row, 0, 0, bars * 4)) { if (e.moved) out += piece(e, false) else for ((p, _, plain) in sheet.parts) { val a = max(e.a, p.from * 4); val z = min(e.z, p.to * 4); if (z > a) out += piece(e.cut(a, z), plain) } }
    else for ((p, _, plain) in sheet.parts) for (e in DjEdits.pieces(s.edits, row, 0, p.from * 4, min(p.to, bars) * 4)) if (!plain || DjTrack.song(row) || e.src != e.a && !e.mute) out += piece(e, plain)
    return out
}

@Composable
internal fun Tracks(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, wide: Boolean, view: TimeView, pick: Pick?, selecting: Boolean, /** A piece that waits for the tap that puts it down. */ carry: DjCut?, drop: (Int) -> Unit, modifier: Modifier, add: () -> Unit, fresh: () -> Unit, beat: (Int) -> Unit, plugs: (RackOf) -> Unit, drums: (String) -> Unit, choose: (DjSection) -> Unit, onPick: (Pick?) -> Unit) {
    val st = Dj.desk; val four = Dj.four != null; val every = DjTrack.shown(four); val many = st.lanes.size
    // What was added comes first; tracks for new sounds that have none are left out.
    val tr = every.filter { t -> DjTrack.song(t) || sheet.hits[t].isNotEmpty() || t in st.mute || t in st.solo || st.edits.any { it.t == t } }; val bars = max(1, (i.beats.size - 1 - i.bar) / 4); val end = bars * 4; val left = if (wide) 284.dp else 156.dp; val row = if (wide) 36.dp else 56.dp; val rule = 28.dp; val top = 56.dp; val n = tr.size + many
    view.density = LocalDensity.current.density; view.bars = bars; val ids = st.lanes.indices.map { DjEdits.LANE + it } + tr; val whole by rememberUpdatedState(every.toSet() + ids); val parts = remember(sheet) { sheet.parts.flatMap { listOf(it.first.from * 4, it.first.to * 4) }.distinct() }
    val drag = rememberScrollableState { d -> val was = view.at; view.move(-d); was - view.at }
    // It goes on with the song page by page, unless a finger has just moved it.
    val bar by remember(c, i) { derivedStateOf { frame.value; floor((Dj.engine.decks[c].beat - i.bar) / 4).toInt() } }
    LaunchedEffect(bar, view.room, i) { var x = bar * view.px; val d = Dj.engine.decks[c]
        // While something is chosen the view stays, and a loop is shown whole if there is room for it.
        val round = d.loopOn && (d.loopOut - d.loopIn) * i.bpm / 240 * view.px < view.room * 0.85f; if (round) x = (i.beatAt(d.loopIn) - i.bar).toFloat() / 4 * view.px
        if (view.room > 10 && (view.at < 0 || (pick == null || round) && !view.busy && !drag.isScrollInProgress && System.nanoTime() - view.touched > 4_000_000_000L && (x < view.at || x > view.at + view.room * 0.9f))) view.at = (x - view.room * 0.12f).coerceIn(0f, max(0f, bars * view.px - view.room)) }
    val scroll = rememberScrollState(); val text = rememberTextMeasurer(256); val shape = RoundedCornerShape(12.dp); val touch = LocalHapticFeedback.current
    /** Where the playhead is being dragged to, and what is being chosen, while the finger is down. */
    var scrub by remember(i) { mutableStateOf<Float?>(null) }; var ghost by remember(i) { mutableStateOf<Pick?>(null) }
    /** The strokes of the added beats, and how much faster than the song they go. */
    val beats = remember(st.lanes.map { it.loop to it.pad }, i) { st.lanes.map { l -> if (DjBeats.beat(l)) DjBeats.rows(l, i.key)?.let(DjBeats::strokes) else null } }; val pace = remember(i) { DjBeats.per(i.rateAt(i.durSec / 2.0)).toFloat() }
    val rows by remember(st, sheet, four, bars) { derivedStateOf { ids.map { blocks(st, it, sheet, bars) } } }
    // What the gestures need, always as it is now.
    val now by rememberUpdatedState(pick); val sel by rememberUpdatedState(selecting); val lines by rememberUpdatedState(ids); val desk by rememberUpdatedState(st); val done by rememberUpdatedState(onPick); val part by rememberUpdatedState(choose); val sheet2 by rememberUpdatedState(sheet); val edges by rememberUpdatedState(parts); val hold by rememberUpdatedState(carry); val put by rememberUpdatedState(drop)
    fun low(x: Float) = (floor(view.beat(x) / view.step).toInt() * view.step).coerceIn(0, end - view.step)
    fun near(x: Float) = ((view.beat(x) / view.step).roundToInt() * view.step).coerceIn(0, end)
    /** Follows a finger until it lets go, also while it rests at an edge. False: it was taken away. */
    suspend fun AwaitPointerEventScope.follow(id: PointerId, at: Offset, f: (Offset) -> Unit): Boolean { var o = at; view.busy = true
        try { while (true) { val e = withTimeoutOrNull(16) { awaitPointerEvent() }; if (e != null) { val q = e.changes.firstOrNull { it.id == id } ?: return false; o = q.position; q.consume(); if (!q.pressed) return true }; view.edge(o.x); f(o) } } finally { view.busy = false; view.touched = System.nanoTime() } }
    /** [all]: on every track. [h]: how high a row is. */
    suspend fun AwaitPointerEventScope.hand(all: Boolean, h: Float) {
        val p = awaitFirstDown(requireUnconsumed = false); val o = p.position; val was = now; val r = if (all) 0 else (o.y / h).toInt(); if (r >= lines.size) return; val id = lines[r]; val reach = 24.dp.toPx()
        val side = if (was == null || !all && id !in was.rows) 0 else { val a = view.x(was.a.toFloat()); val z = view.x(was.z.toFloat()); val within = min(16.dp.toPx(), (z - a) / 3); if (o.x > a - reach && o.x < a + within) 1 else if (o.x > z - within && o.x < z + reach) 2 else 0 }
        /** From where the finger went down to where it is. */
        suspend fun AwaitPointerEventScope.stretch() { val b0 = low(o.x); val g = { q: Offset -> val b = low(q.x); val r1 = if (all) 0 else (q.y / h).toInt().coerceIn(0, lines.size - 1); ghost = Pick(if (all) whole else lines.subList(min(r, r1), max(r, r1) + 1).toSet(), min(b0, b), max(b0, b) + view.step) }; g(o); if (follow(p.id, o, g)) done(ghost); ghost = null }
        if (side != 0) { p.consume(); val w = was!!; ghost = w
            val ok = follow(p.id, o) { q -> val b = near(q.x); ghost = if (side == 1) w.copy(a = min(b, w.z - view.step).coerceAtLeast(0)) else w.copy(z = max(b, w.a + view.step)) }; val g = ghost; ghost = null
            if (ok && g != null && g != w) { if (w.block) Dj.change { s -> w.rows.fold(s) { x, k -> DjEdits.trim(x, k, w.a, w.z, g.a, g.z) } }; done(g) }; return }
        // A tap, a finger that rests, one that moves on, or a second one.
        var kind = 0
        val quick = withTimeoutOrNull(if (sel) 100_000L else viewConfiguration.longPressTimeoutMillis) { while (true) { val e = awaitPointerEvent(); if (e.changes.count { it.pressed } >= 2) { kind = 3; break }; val q = e.changes.firstOrNull { it.id == p.id }; if (q == null) { kind = 5; break }; if (!q.pressed) { kind = if (q.isConsumed) 5 else 1; if (kind == 1) q.consume(); break }; if (q.isConsumed) { kind = 4; break }; if ((q.position - o).getDistance() > viewConfiguration.touchSlop) { kind = if (sel) 6 else 4; if (sel) q.consume(); break } }; true }
        if (quick == null) kind = 2
        // Scrolling can still become a pinch.
        while (kind == 4) { val e = awaitPointerEvent(); if (e.changes.count { it.pressed } >= 2) kind = 3 else if (e.changes.none { it.pressed }) kind = 5 }
        when (kind) {
            1 -> if (hold != null) put((view.beat(o.x) / 4).toInt().coerceIn(0, bars - 1) * 4) else { val b = view.beat(o.x).toInt().coerceIn(0, end - 1); if (all) sheet2.parts.firstOrNull { b / 4 >= it.first.from && b / 4 < it.first.to }?.let { part(it.first) } else { val x = DjEdits.block(desk, id, edges, end, b); val g = Pick(setOf(id), x.first, x.last + 1, true); done(if (g == was) null else g) } }
            2, 6 -> { if (kind == 2) touch.performHapticFeedback(HapticFeedbackType.LongPress); val b = view.beat(o.x)
                if (kind == 2 && was != null && (all || id in was.rows) && b >= was.a && b < was.z) { // It takes what is chosen along.
                    var by = 0; ghost = was; if (follow(p.id, o) { q -> by = (((view.beat(q.x) - b) / view.step).roundToInt() * view.step).coerceIn(-was.a, end - was.z); ghost = was.copy(a = was.a + by, z = was.z + by) } && by != 0) {
                        Dj.change { s -> val l = DjEdits.copy(s, was.rows, was.a, was.z, 0, ""); DjEdits.paste(DjEdits.silence(s, was.rows, was.a, was.z, true), l, was.a + by, end) }; done(was.copy(a = was.a + by, z = was.z + by)) }; ghost = null }
                else stretch() }
            3 -> { view.busy = true; var d0 = 0f; var x0 = 0f; while (true) { val e = awaitPointerEvent(); val l = e.changes.filter { it.pressed }; e.changes.forEach { it.consume() }; if (l.isEmpty()) break; if (l.size < 2) { d0 = 0f; continue }; val d = max(30f, (l[0].position - l[1].position).getDistance()); val x = (l[0].position.x + l[1].position.x) / 2; if (d0 > 0) { view.zoom(d / d0, x); view.move(x0 - x) }; d0 = d; x0 = x }; view.busy = false; view.touched = System.nanoTime() }
        }
    }
    Row(modifier.plate(shape, false, false).padding(5.dp)) {
        Column(Modifier.width(left)) {
            Row(Modifier.fillMaxWidth().height(top).padding(bottom = 6.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Slab("+ Beat", false, LIME, "Make a new beat", Modifier.weight(1f).fillMaxHeight(), lamp = false, small = !wide) { fresh() }
                Slab("+ Track", false, C.Violet, "Add a track: a piece of another song, a beat, or your voice", Modifier.weight(1f).fillMaxHeight(), lamp = false, small = !wide) { add() }
            }
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                st.lanes.forEachIndexed { k, l -> fun set(of: String = "", f: (DjLane) -> DjLane) = Dj.change(of) { s -> s.copy(lanes = s.lanes.mapIndexed { q, z -> if (q == k) f(z) else z }) }
                    Head(laneName(l), laneColor(l), l.v, l.mute, l.solo, wide, Modifier.fillMaxWidth().height(row), { onPick(null); Dj.change { s -> s.copy(lanes = s.lanes.filterIndexed { q, _ -> q != k }, edits = s.edits.filter { l.take == null || it.take != l.take.id }) } }, l.fx, { plugs(RackOf(-1, k)) }, if (DjBeats.beat(l)) ({ beat(k) }) else null, { set { it.copy(mute = !it.mute) } }, { set { it.copy(solo = !it.solo) } }) { v -> set("l$k") { it.copy(v = snap(v)) } } }
                for (t in tr) Head(DjTrack.name(t, four), if (DjTrack.song(t)) deckColor(c) else C.Violet, st.volume(t), t in st.mute, t in st.solo, wide, Modifier.fillMaxWidth().height(row), null, st.fx[t].orEmpty(), { plugs(RackOf(t, -1)) }, DjKits.of(t).let { r -> if (r.isEmpty()) null else ({ drums(r) }) },
                    { Dj.change { it.copy(mute = it.mute.flip(t)) } }, { Dj.change { it.copy(solo = it.solo.flip(t)) } }) { v -> Dj.change("v$t") { s -> s.copy(vol = List(DjTrack.N) { k -> if (k == t) snap(v) else s.volume(k) }) } }
            }
        }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f).clipToBounds()) {
            // The time: a tap goes there, and the playhead can be dragged.
            Box(Modifier.fillMaxWidth().height(rule)) { Canvas(Modifier.fillMaxSize().pointerInput(i) { awaitEachGesture { val p = awaitFirstDown(); p.consume(); fun set(o: Offset) { scrub = view.beat(o.x).roundToInt().coerceIn(0, end - 1).toFloat() }; set(p.position); if (follow(p.id, p.position, ::set)) scrub?.let { jump(c, i, it.toDouble()) }; scrub = null } }.semantics { contentDescription = "Time: tap to go there, or drag the playhead" }) {
                view.room = size.width; if (view.at < 0) return@Canvas; val px = view.px; val every = intArrayOf(1, 2, 4, 8, 16, 32).firstOrNull { it * view.bar >= 50 } ?: 64
                drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF05060A), Color(0xFF151722))), cornerRadius = CornerRadius(5.dp.toPx()))
                for (b in max(0, (view.at / px).toInt())..min(bars, ((view.at + size.width) / px).toInt() + 1)) { val x = b * px - view.at; val big = b % every == 0; if (big || view.bar >= 12) drawLine(Color.White.copy(alpha = if (big) 0.5f else 0.2f), Offset(x, size.height * (if (big) 0.5f else 0.72f)), Offset(x, size.height), 1.5f)
                    if (view.step == 1) for (q in 1..3) drawLine(Color.White.copy(alpha = 0.14f), Offset(x + q * px / 4, size.height * 0.8f), Offset(x + q * px / 4, size.height), 1f) }
                for (b in (view.at / px / every).toInt() * every..min(bars, ((view.at + size.width) / px).toInt() + 1) step every) say(text, mmss(i.secAt(i.bar + b * 4.0)), b * px - view.at + 4.dp.toPx(), 2.dp.toPx(), 10, C.TextMid, px * every - 4.dp.toPx())
            }
                Playhead(c, i, frame, view, scrub, Modifier.fillMaxSize()) }
            // The parts of the song.
            Canvas(Modifier.fillMaxWidth().height(top - rule).padding(vertical = 2.dp).scrollable(drag, Orientation.Horizontal).pointerInput(i) { awaitEachGesture { hand(true, size.height.toFloat()) } }.semantics { contentDescription = "The parts of the song: tap one to choose it on all tracks" }) {
                if (view.at < 0) return@Canvas; val px = view.px
                for ((s, g, plain) in sheet.parts) { val x = s.from * px - view.at; val w = (s.to - s.from) * px; if (x > size.width || x + w < 0) continue; val h = size.height; val col = if (plain) GRAY else C.Violet; val r = CornerRadius(5.dp.toPx()); val on = pick != null && pick.a <= s.from * 4 && pick.z >= s.to * 4 && pick.rows.containsAll(ids)
                    drawRoundRect(Brush.verticalGradient(listOf(lerpColor(col, Color.White, if (on) 0.35f else 0.1f), lerpColor(col, Color.Black, if (on) 0.1f else 0.5f)), 0f, h), Offset(x + 1, 0f), Size(w - 2, h), r)
                    val from = max(x, 0f); say(text, "${if (plain) "Original" else g.name} · ${DjSection.names[s.part]}", from + 5.dp.toPx(), h / 2 - 11.sp.toPx() * 0.68f, 11, if (on) INK else Color.White, x + w - from - 8.dp.toPx()) }
            }
            Box(Modifier.weight(1f).verticalScroll(scroll)) {
                Canvas(Modifier.fillMaxWidth().height(row * n).scrollable(drag, Orientation.Horizontal).pointerInput(i, row) { awaitEachGesture { hand(false, row.toPx()) } }.semantics { contentDescription = "Tracks over time: tap a block to choose it, hold and drag to choose a stretch" }) {
                    Dj.shapes; val own = Dj.shape?.takeIf { it.id == Dj.tracks[c]?.id }; val at = view.at; if (at < 0) return@Canvas; val px = view.px; val h = row.toPx(); val a = max(0, (at / px).toInt()); val z = min(bars - 1, ((at + size.width) / px).toInt()); val gap = 2.dp.toPx(); val r = CornerRadius(4.dp.toPx())
                    for (b in a..z + 1) { val x = b * px - at; if (view.bar >= 12 || b % 4 == 0) drawLine(Color.White.copy(alpha = if (b % 4 == 0) 0.13f else 0.05f), Offset(x, 0f), Offset(x, h * n), 1f); if (view.step == 1) for (q in 1..3) drawLine(Color.White.copy(alpha = 0.03f), Offset(x + q * px / 4, 0f), Offset(x + q * px / 4, h * n), 1f) }
                    val any = st.solo.isNotEmpty() || st.lanes.any { it.solo }; val asIs = Dj.remix.isEmpty()
                    for (t in 0 until min(n, rows.size)) { val lane = st.lanes.getOrNull(t); val id = tr.getOrElse(t - many) { -1 }; val own2 = beats.getOrNull(t); val song = lane == null && DjTrack.song(id); val col = if (lane != null) laneColor(lane) else if (song) deckColor(c) else C.Violet; val y = t * h + gap; val hh = h - 2 * gap
                        val quiet = if (lane != null) lane.mute || any && !lane.solo else id in st.mute || any && id !in st.solo; val hits = if (lane == null && !song) sheet.hits[id] else null; val thick = (hits?.size ?: 0) < bars * 8; drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, (t + 1) * h), Offset(size.width, (t + 1) * h), 1f)
                        for (b in rows[t]) { val x = b.a / 4f * px - at + 1; val w = (b.z - b.a) / 4f * px - 2; if (x > size.width || x + w < 0) continue; val dim = if (quiet || asIs && lane != null) 0.3f else 1f
                            // A track that has nothing to play here is empty.
                            val still = hits != null && hits.binarySearch(b.a - 0.01f).let { if (it < 0) -it - 1 else it }.let { it >= hits.size || hits[it] >= b.z - 0.01f }
                            if (!b.on || still) { drawRoundRect(Color.White.copy(alpha = 0.10f), Offset(x, y), Size(w, hh), r, style = Stroke(1f)); continue }
                            val k = if (b.plain) GRAY else if (b.name.isNotEmpty()) PIECE else col; drawRoundRect(Brush.verticalGradient(listOf(lerpColor(k, Color.Black, 0.45f), lerpColor(k, Color.Black, 0.72f)), y, y + hh), Offset(x, y), Size(w, hh), r, alpha = dim); drawLine(lerpColor(k, Color.White, 0.3f).copy(alpha = 0.7f * dim), Offset(x + 3, y + 1), Offset(x + w - 3, y + 1), 1.5f)
                            val ink = lerpColor(k, Color.White, 0.45f).copy(alpha = 0.9f * dim); val b0 = max(b.a, a * 4); val b1 = min(b.z, (z + 1) * 4); val big = b.k.coerceIn(0.05f, 1.5f)
                            clipRect(max(0f, x), y, min(size.width, x + w).coerceAtLeast(max(0f, x)), y + hh) {
                                if (hits != null) { var q = hits.binarySearch(b0 - 0.01f).let { if (it < 0) -it - 1 else it }; while (q < hits.size && hits[q] < b1 - 0.01f) { val g = hits[q] / 4 * px - at; drawLine(ink, Offset(g + 1.5f, y + hh * (0.85f - 0.6f * min(1f, big))), Offset(g + 1.5f, y + hh * 0.85f), if (thick) 2.dp.toPx() else max(1f, px / 40)); q++ } }
                                else if (song) ups(i, own, b0, b1, b.by, px, at, y, hh, id, ink, big)
                                else if (own2 != null) { val long = DjBeats.LONG / pace; var q = floor((b0 - b.a) / long).toInt(); while (b.a + q * long < b1) { val o = b.a + q * long; for ((s, kind) in own2) { val u = o + s / pace; if (u < b0 || u >= b1) continue; val g = u / 4 * px - at + 1.5f; val th = if (view.bar < 40) max(1.5f, px / 26) else 2.dp.toPx(); drawLine(if (kind == 2) ink.copy(alpha = ink.alpha * 0.6f) else ink, Offset(g, y + hh * (when (kind) { 0 -> 0.3f; 1 -> 0.5f; else -> 0.12f })), Offset(g, y + hh * (if (kind == 2) 0.24f else 0.88f)), th) }; q++ } }
                                else for (q in b0 until b1) { val g = q / 4f * px - at; if (view.bar >= 16 || q % 4 == 0) drawLine(ink, Offset(g + 1.5f, y + hh * (if (q % 4 == 0) 0.25f else 0.45f)), Offset(g + 1.5f, y + hh * 0.85f), 2.dp.toPx()) }
                                if (b.i > 0f) drawRect(INK.copy(alpha = 0.72f), Offset(x, y), Size(b.i / 4 * px, hh)); if (b.o > 0f) drawRect(INK.copy(alpha = 0.72f), Offset(x + w + 2 - b.o / 4 * px, y), Size(b.o / 4 * px, hh))
                                val tag = listOfNotNull(if (b.name.isNotEmpty()) b.name else if (b.by != 0) "from ${mmss(i.secAt(i.bar + (b.a + b.by).toDouble()))}" else null, if (b.fx) "FX" else null, if (b.k != 1f) "${if (b.k > 1) "+" else ""}${(20 * kotlin.math.log10(max(b.k, 0.001f))).roundToInt()} dB" else null).joinToString(" · ")
                                if (tag.isNotEmpty() && w > 24.dp.toPx()) { val f = max(x, 0f); val tw = min(tag.length * 5.6f.dp.toPx() + 6.dp.toPx(), x + w - f); drawRoundRect(INK.copy(alpha = 0.75f), Offset(f, y), Size(tw, 13.dp.toPx()), r); say(text, tag, f + 4.dp.toPx(), y - 0.5f.dp.toPx(), 9, Color.White, tw - 5.dp.toPx()) }
                            } } }
                }
                // What is chosen, the loop and the playhead.
                Canvas(Modifier.fillMaxWidth().height(row * n)) { frame.value; if (view.at < 0) return@Canvas; val d = Dj.engine.decks[c]; val h = row.toPx()
                    if (d.loopOn) { val a = view.x((i.beatAt(d.loopIn) - i.bar).toFloat()); val z = view.x((i.beatAt(d.loopOut) - i.bar).toFloat()); drawRect(Color.Black.copy(alpha = 0.35f), Offset(0f, 0f), Size(a.coerceIn(0f, size.width), size.height)); val q = z.coerceIn(0f, size.width); drawRect(Color.Black.copy(alpha = 0.35f), Offset(q, 0f), Size(size.width - q, size.height)) }
                    (ghost ?: pick)?.let { g -> val l = g.rows.map { ids.indexOf(it) }.filter { it >= 0 }; if (l.isEmpty()) return@let; val y = l.min() * h; val hh = (l.max() + 1) * h - y; val a = view.x(g.a.toFloat()); val z = view.x(g.z.toFloat()); val r = CornerRadius(5.dp.toPx())
                        drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(a, y), Size(z - a, hh), r); drawRoundRect(Color.White, Offset(a, y), Size(z - a, hh), r, style = Stroke(2.dp.toPx()))
                        for ((x, s) in listOf(a to -1, z to 1)) grip(x, y, hh, s, g.block) }
                    val x = view.x(scrub ?: (d.beat - i.bar).toFloat()); if (x in 0f..size.width) { drawLine(Color.White.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, size.height), 5.dp.toPx()); drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx()) } }
            }
        }
    }
}

/** Goes to a beat of the song; a loop that does not hold it ends. */
internal fun jump(c: Int, i: DjInfo, beat: Double) { val d = Dj.engine.decks[c]; val s = i.secAt(i.bar + beat).coerceAtLeast(0.0); if (d.loopOn && (s < d.loopIn - 0.02 || s >= d.loopOut - 0.02)) Dj.unloop(c); Dj.seek(c, s) }

/** The end of what is chosen: a square one trims, a round one only chooses more or less. */
internal fun DrawScope.grip(x: Float, y: Float, h: Float, side: Int, trim: Boolean) {
    val w = 13.dp.toPx(); val g = min(h, 30.dp.toPx()); val x0 = if (side < 0) x - w else x; val y0 = y + (h - g) / 2
    if (trim) { drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(x0, y0 + 2.dp.toPx()), Size(w, g), CornerRadius(4.dp.toPx())); drawRoundRect(Brush.verticalGradient(listOf(Color.White, Color(0xFFB9BECC)), y0, y0 + g), Offset(x0, y0), Size(w, g), CornerRadius(4.dp.toPx())); for (k in 0..1) { val q = x0 + w * (0.38f + 0.24f * k); drawLine(INK, Offset(q, y0 + g * 0.3f), Offset(q, y0 + g * 0.7f), 1.5.dp.toPx()) } }
    else { val o = Offset(x, y + h / 2); drawCircle(Color.Black.copy(alpha = 0.5f), 9.dp.toPx(), o.copy(y = o.y + 2.dp.toPx())); drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFB9BECC)), o, 9.dp.toPx()), 8.dp.toPx(), o); drawCircle(INK, 2.5.dp.toPx(), o) }
}

/** The song's own sound in a block, as it was heard: where the track rests the block is dark with a thin line. What was not heard yet is drawn faintly, from the whole song. [by]: it is a copy of what is so many beats further on. */
internal fun DrawScope.ups(i: DjInfo, own: DjShape?, a: Int, z: Int, by: Int, px: Float, at: Float, y: Float, h: Float, id: Int, c: Color, k: Float) {
    val part = DjShape.PARTS.indexOf(id); val pb = px / 4; val fine = 3.dp.toPx(); val mid = y + h / 2; val heard = own != null && part >= 0
    // As many strokes as there is room for; far away one stroke stands for several beats.
    val many = max(1, ceil(fine / pb).toInt()); val n = max(1, (pb * many / (if (heard) fine else 6f)).toInt()); val w = pb * many / n; var b = a
    while (b < z) { val s0 = i.secAt(i.bar + b + by.toDouble()); val s1 = i.secAt(i.bar + b + by + many.toDouble())
        for (j in 0 until n) { val u = s0 + (s1 - s0) * j / n; val v = s0 + (s1 - s0) * (j + 1) / n; val x = b * pb - at + j * w; if (x > size.width || x + w < 0) continue; val e = if (heard) own!!.at(part, u, v) else -1f
            if (e < 0) guess(i, u, v, x, mid, h, id, c.copy(alpha = c.alpha * (if (heard) 0.35f else 0.5f)), w, k)
            else if (own!!.still(part, u, v)) { drawRect(Color.Black.copy(alpha = 0.55f), Offset(x, y), Size(w + 0.7f, h)); drawLine(c.copy(alpha = c.alpha * 0.3f), Offset(x, mid), Offset(x + w, mid), 1f) }
            else { val q = min(h * 0.5f, Math.pow(e.toDouble(), 0.85).toFloat() * h * 0.47f * k); drawLine(c, Offset(x + w / 2, mid - q), Offset(x + w / 2, mid + q + 1), max(1.5f, w * 0.62f)) } }
        b += many }
}
private fun DrawScope.guess(i: DjInfo, a: Double, z: Double, x: Float, mid: Float, h: Float, id: Int, c: Color, w: Float, k: Float) {
    val band = if (id == DjTrack.RECORD || id == DjTrack.LOW) 0 else 1; val cols = i.wave.size / 3; val u = (a * DjInfo.WAVE_RATE).toInt(); var m = 0; for (q in u until max(u + 1, (z * DjInfo.WAVE_RATE).toInt())) if (q in 0 until cols) m = max(m, i.wave[q * 3 + band].toInt() and 255)
    val e = min(0.5f, (m / 255f).let { it * it } * 0.42f * k) * h; drawLine(c, Offset(x + w / 2, mid - e), Offset(x + w / 2, mid + e + 1), max(1.5f, w * 0.6f)) }

/** Drawn over the ruler: the loop, and where the song is, with its time; gray at the edge while it is out of sight. */
@Composable
internal fun Playhead(c: Int, i: DjInfo, frame: State<Long>, view: TimeView, scrub: Float?, modifier: Modifier) { val text = rememberTextMeasurer(64)
    Canvas(modifier) { frame.value; if (view.at < 0) return@Canvas; val d = Dj.engine.decks[c]; val h = size.height
        if (d.loopOn) { val a = max(0f, view.x((i.beatAt(d.loopIn) - i.bar).toFloat())); val z = min(size.width, view.x((i.beatAt(d.loopOut) - i.bar).toFloat())); if (z > a) { drawRect(Color.White.copy(alpha = 0.18f), Offset(a, 0f), Size(z - a, h)); drawRoundRect(WHITE, Offset(a, h - 4.dp.toPx()), Size(z - a, 4.dp.toPx()), CornerRadius(2.dp.toPx())); for (x in listOf(a, z - 3.dp.toPx())) drawRect(WHITE, Offset(x, h * 0.35f), Size(3.dp.toPx(), h * 0.65f)) } }
        val b = scrub?.toDouble() ?: (d.beat - i.bar); val x1 = view.x(b.toFloat()); val away = x1 < -1 || x1 > size.width + 1; val x = x1.coerceIn(0f, size.width); val s = if (scrub != null) i.secAt(i.bar + b) else d.sec; val w = 46.dp.toPx(); val hh = h - 7.dp.toPx(); val x0 = (x - w / 2).coerceIn(0f, max(0f, size.width - w))
        val p = Path().apply { moveTo(x - 6.dp.toPx(), hh - 1); lineTo(x + 6.dp.toPx(), hh - 1); lineTo(x, h); close() }
        drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(x0, 2.dp.toPx()), Size(w, hh), CornerRadius(5.dp.toPx())); if (!away) drawPath(p, Color(0xFFC9CDD9)); drawRoundRect(Brush.verticalGradient(if (away) listOf(Color(0xFF9BA0B0), Color(0xFF777C8C)) else listOf(Color.White, Color(0xFFC9CDD9)), 0f, hh), Offset(x0, 0f), Size(w, hh), CornerRadius(5.dp.toPx()))
        val z = s.coerceAtLeast(0.0); say(text, "%d:%04.1f".format((z / 60).toInt(), floor(z * 10) / 10 % 60), x0 + 6.dp.toPx(), hh / 2 - 11.sp.toPx() * 0.7f, 11, INK, w - 6.dp.toPx()) }
}

/** The bar under the tracks: in one line, or upright what is said above what can be done. */
@Composable
internal fun Bar(wide: Boolean, high: Boolean, start: @Composable androidx.compose.foundation.layout.RowScope.(Boolean) -> Unit, keys: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit, end: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val m = Modifier.fillMaxWidth().plate(RoundedCornerShape(12.dp), high, false).padding(6.dp); val gap = Arrangement.spacedBy(6.dp); val mid = Alignment.CenterVertically
    if (wide) Row(m.height(36.dp), gap, mid) { start(true); keys(); end() }
    else Column(m, gap) { Row(Modifier.fillMaxWidth().height(36.dp), gap, mid) { start(false); end() }; Row(Modifier.fillMaxWidth().height(40.dp), gap, mid) { keys() } }
}

/** What can be done with what is chosen. */
@Composable
internal fun EditBar(c: Int, i: DjInfo, frame: State<Long>, pick: Pick, view: TimeView, wide: Boolean, genre: (() -> Unit)?, plugs: (RackOf) -> Unit, beat: (Int) -> Unit, onPick: (Pick?) -> Unit) {
    val st = Dj.desk; val end = view.bars * 4; val v = C.Violet; val a = pick.a; val z = pick.z; val rows = pick.rows; val m = Modifier.fillMaxHeight(); var loud by remember(rows, a, z) { mutableStateOf(false) }
    val sec = { b: Int -> i.secAt(i.bar + b.toDouble()) }; val looped by remember(c, i, a, z) { derivedStateOf { frame.value; val d = Dj.engine.decks[c]; d.loopOn && abs(d.loopIn - sec(a)) < 0.02 && abs(d.loopOut - sec(z)) < 0.02 } }
    val head by remember(c, i) { derivedStateOf { frame.value; (Dj.engine.decks[c].beat - i.bar).roundToInt() } }
    val keyed = rows.filter { DjEdits.key(st, it) != null }; val first = keyed.firstOrNull(); val quiet = rows.all { DjEdits.silent(st, it, a, z) }; val name = if (rows.size > 1) (if (rows.size >= DjTrack.shown(Dj.four != null).size) "All tracks" else "${rows.size} tracks") else rows.first().let { r -> if (r >= DjEdits.LANE) st.lanes.getOrNull(r - DjEdits.LANE)?.let(::laneName) ?: "" else DjTrack.name(r, Dj.four != null) }
    val long = z - a; val title = name + ", " + mmss(sec(a)) + " – " + mmss(sec(z)); val changed = keyed.any { r -> val (t, k) = DjEdits.key(st, r)!!; DjEdits.pieces(st.edits, t, k, a, z).any { !it.plain } }
    fun copy() = DjEdits.copy(Dj.desk, rows, a, z, Dj.tracks[c]?.id ?: 0, title)
    Bar(wide, true, { w ->
        Column((if (w) Modifier.width(118.dp) else Modifier.weight(1f)).padding(start = 4.dp)) { Text("${mmss(sec(a))} – ${mmss(sec(z))}", style = mono(12.5.sp, FontWeight.Bold, C.TextHi), maxLines = 1); Text("$name, ${if (long % 4 == 0) "${long / 4} bar${if (long == 4) "" else "s"}" else "$long beat${if (long == 1) "" else "s"}"}", style = body(10.5.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }, {
        if (loud && first != null) { val (t, k) = DjEdits.key(st, first)!!; val x = DjEdits.pieces(st.edits, t, k, a, z).first().v
            Text("Volume here", style = body(12.sp, FontWeight.Bold)); Slide(x, v, "Volume of the stretch", Modifier.weight(1f).fillMaxHeight()) { n -> Dj.change("ev$a$rows") { s -> DjEdits.each(s, rows, a, z) { it.copy(v = snap(n), mute = false) } } }
            Text(if (x <= 0f) "Silent" else "${(20 * kotlin.math.log10(DjStudio.gain(x))).roundToInt().let { if (it > 0) "+$it" else "$it" }} dB", style = mono(12.sp, FontWeight.Bold, C.TextHi), modifier = Modifier.width(52.dp)); Opt("Done", false, v, m) { loud = false } }
        else Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { val one = if (rows.size == 1) rows.first() - DjEdits.LANE else -1; val lane = st.lanes.getOrNull(one); val rest = lane != null && quiet && keyed.isEmpty()
            if (rest) Opt("Play here", true, laneColor(lane!!), m) { Dj.change { DjEdits.silence(it, rows, a, z, false) } }
            if (lane != null && DjBeats.beat(lane)) Opt("Change the beat", !rest, LIME, m) { beat(one) }
            Opt("Loop", looped, WHITE, m) { if (looped) Dj.unloop(c) else { Dj.loop(c, i.bar + a.toDouble(), i.bar + z.toDouble()); if (!Dj.playing[c] || Dj.paused) { if (Dj.paused) Dj.resume(); if (!Dj.playing[c]) Dj.play(c) } } }
            Opt("Copy", false, v, m) { Dj.clip = copy(); onPick(null) }
            Dj.clip?.let { l -> Opt("Paste here", false, v, m) { Dj.change { DjEdits.paste(it, l, a, end) }; onPick(Pick(rows, a, min(end, a + l.long), rows.size == 1)) } }
            Box(Modifier.alpha(if (z < end) 1f else 0.4f)) { Opt("Repeat", false, v, m) { if (z < end) { val l = copy(); Dj.change { DjEdits.paste(it, l, z, end) }; onPick(pick.copy(a = z, z = min(end, z + long))) } } }
            if (!rest) Opt("Silence", quiet, C.Limit, m) { Dj.change { DjEdits.silence(it, rows, a, z, !quiet) } }
            if (keyed.isNotEmpty()) { val inside = head in a + 1 until z
                if (inside || !pick.block) Opt(if (inside) "Split at ${mmss(sec(head))}" else "Cut out", false, v, m) { if (inside) { Dj.change { s -> keyed.fold(s) { x, r -> DjEdits.split(x, r, head, z) } }; onPick(pick.copy(z = head, block = rows.size == 1)) } else { Dj.change { s -> DjEdits.each(s, keyed, a, z) { it } }; onPick(pick.copy(block = rows.size == 1)) } }
                Opt("Volume", false, v, m) { loud = true } }
            if (keyed.isNotEmpty()) for (by in listOf(-1, 1)) Opt(if (by < 0) "‹ Beat" else "Beat ›", false, v, m) { if (a + by >= 0 && z + by <= end) { Dj.change("shift$rows") { s -> val l = DjEdits.copy(s, rows, a, z, 0, ""); DjEdits.paste(DjEdits.silence(s, rows, a, z, true), l, a + by, end) }; onPick(pick.copy(a = a + by, z = z + by)) } }
            if (rows.size == 1) Opt("Plugins", false, v, m) { val r = rows.first(); plugs(if (first == null) RackOf(-1, r - DjEdits.LANE) else if (r >= DjEdits.LANE) RackOf(-1, r - DjEdits.LANE, a, z) else RackOf(r, -1, a, z)) }
            if (genre != null) Opt("Genre", false, v, m) { genre() }
            if (changed) Opt("As it was", false, v, m) { Dj.change { DjEdits.reset(it, keyed, a, z) } }
        }
    }) { PlainIconButton(I.Close, "Choose nothing", { onPick(null) }, C.TextMid, 40.dp, 16.dp); Zoom(view, (a + z) / 2f) }
}

@Composable
internal fun Zoom(view: TimeView, /** Stays where it is. */ on: Float) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Slab("–", false, C.Violet, "Show more of the song", Modifier.width(36.dp).fillMaxHeight(), lamp = false) { view.zoom(1 / 1.6f, view.x(on).takeIf { it in 0f..view.room } ?: (view.room / 2)) }; Slab("+", false, C.Violet, "Show it larger", Modifier.width(36.dp).fillMaxHeight(), lamp = false) { val x = view.x(on); if (x in 0f..view.room) view.zoom(1.6f, x) else { view.move(x - view.room / 2); view.zoom(1.6f, view.x(on)) } } }
