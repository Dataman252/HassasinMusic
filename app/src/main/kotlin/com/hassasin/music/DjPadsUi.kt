package com.hassasin.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.lerp as lerpColor

/** What a pad has on it, by colour: a voice, music, everything, a beat, or a built-in sound. */
internal fun padColor(kind: Int) = when (kind) { DjPad.VOICE -> Color(0xFFFF5F93); DjPad.MUSIC -> Color(0xFF4F8DFF); DjPad.ALL -> Color(0xFF3DDC84); DjPad.BEAT, DjPad.DRUMS -> Color(0xFFE3F04A); DjPad.LOW -> Color(0xFFB98CFF); else -> Color(0xFFFF8A3D) }
private val INK = Color(0xFF07080D)

/** Eight pads to play with the fingers, from one of three banks. [side]: which half of the desk they are on. */
@Composable
internal fun PadBoard(side: Int, frame: State<Long>, modifier: Modifier) {
    var edit by remember { mutableStateOf(false) }; val cutting = DjBoard.cutting; val note = DjBoard.note; val bank = DjBoard.bank[side]
    val any by remember { derivedStateOf { frame.value; Dj.engine.pads.busy } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (note.isNotEmpty() || edit) Text(note.ifEmpty { "Tap the pad to change" }, style = body(12.sp, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
            else {
                DjBoard.banks.forEachIndexed { n, name -> Box(Modifier.weight(1f).fillMaxHeight().rubber(false, C.Violet, RoundedCornerShape(8.dp), 8.dp, tint = bank == n).then(if (bank == n) Modifier.border(1.dp, C.Violet, RoundedCornerShape(8.dp)) else Modifier).clickable { DjBoard.bank[side] = n }.semantics { contentDescription = "$name pads${if (bank == n) ", chosen" else ""}" }, contentAlignment = Alignment.Center) { Text(name, style = body(11.sp, FontWeight.Bold, if (bank == n) C.TextHi else C.TextMid), maxLines = 1) } }
            }
            if (any) Slab("Stop", true, C.Limit, "Stop all pads", Modifier.width(42.dp).fillMaxHeight(), lamp = false, small = true) { DjBoard.stop() }
            else if (bank == 1 && !edit) Slab("All", false, padColor(DjPad.BEAT), "All beats: listen and put them on the pads", Modifier.width(38.dp).fillMaxHeight(), lamp = false, small = true) { DjBoard.shop = true }
            else if (bank == 0 && !cutting && !edit) Slab("Kit", false, C.Violet, "Fill the pads from songs that fit", Modifier.width(38.dp).fillMaxHeight(), lamp = false, small = true) { DjBoard.kit() }
            Slab("Edit", edit, C.Violet, "Change pads", Modifier.width(40.dp).fillMaxHeight(), lamp = false, small = true) { edit = !edit }
        }
        for (r in 0..1) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp)) { for (c in 0..3) PadCell(bank * 8 + r * 4 + c, frame, edit, Modifier.weight(1f).fillMaxHeight()) { edit = false } }
    }
}

@Composable
private fun PadCell(k: Int, frame: State<Long>, edit: Boolean, modifier: Modifier, edited: () -> Unit) {
    val p = DjBoard.pads[k]; val shape = RoundedCornerShape(10.dp); val e = Dj.engine.pads; val state by remember(k) { derivedStateOf { frame.value; e.on[k] } }; val ed by rememberUpdatedState(edit)
    val touch = Modifier.pointerInput(k, p?.id) {
        awaitEachGesture {
            val d = awaitFirstDown(); d.consume()
            if (ed || DjBoard.pads[k] == null) { var up = false; while (true) { val x = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; x.consume(); if (!x.pressed) { up = (x.position - d.position).getDistance() < 30.dp.toPx(); break } }; if (up) { DjBoard.editing = k; edited() }; return@awaitEachGesture }
            DjBoard.down(k)
            try { while (true) { val x = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; x.consume(); if (!x.pressed) break } } finally { DjBoard.up(k) }
        }
    }
    if (p == null) {
        Box(modifier.clip(shape).background(Color(0xFF0A0B0F)).border(1.dp, Color.White.copy(alpha = 0.10f), shape).then(touch).semantics { contentDescription = "Pad ${k + 1}, empty: put a piece of a song on it" }, contentAlignment = Alignment.Center) { Ico(I.Plus, C.TextMid, 18.dp) }
        return
    }
    val c = padColor(p.kind); val on = state == 2; val ready = DjBoard.fit[k]
    Box(modifier.rubber(on, c, shape, 10.dp, tint = true).then(if (state == 1 || edit) Modifier.border(1.5.dp, if (edit) C.Violet else c, shape) else Modifier).then(touch)
        .drawBehind {
            frame.value; if (on) { val f = e.part[k].coerceIn(0f, 1f); drawRect(Color.Black.copy(alpha = 0.28f), Offset(0f, size.height - 5.dp.toPx()), Size(size.width, 5.dp.toPx())); drawRect(Color.White, Offset(0f, size.height - 5.dp.toPx()), Size(size.width * f, 5.dp.toPx())) }
            else { val w = size.width - 16.dp.toPx(); drawRoundRect(c.copy(alpha = if (ready) 0.28f else 0.1f), Offset(5.dp.toPx(), 4.dp.toPx()), Size(w + 6.dp.toPx(), 8.dp.toPx()), CornerRadius(9f)); drawRoundRect(if (ready) c else c.copy(alpha = 0.35f), Offset(8.dp.toPx(), 6.5.dp.toPx()), Size(w, 3.dp.toPx()), CornerRadius(9f)) }
        }.semantics { contentDescription = "Pad ${k + 1}: ${p.name}${if (on) ", playing" else ""}" }, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 3.dp).padding(top = 8.dp, bottom = 4.dp).alpha(if (ready) 1f else 0.5f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(p.name, style = body(10.5.sp, FontWeight.Bold, if (on) INK else C.TextHi), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            val how = listOfNotNull(if (p.play == DjPad.HELD) "hold" else if (p.play == DjPad.ROUND) "loop" else null, p.fx.takeIf { it.isNotEmpty() && it != "thin" }).joinToString(" ")
            if (how.isNotEmpty()) Text(how, style = body(10.sp, FontWeight.Medium, if (on) INK else lerpColor(c, Color.White, 0.72f)), maxLines = 1)
        }
    }
}

// ---- making a pad ----

private class Bit(val sec: Double, val text: String, val voice: Boolean)

/** Chooses the piece for a pad: which song, where, how long, what of it, and how it plays. */
@Composable
internal fun PadEditor(frame: State<Long>, pickSong: ((Track) -> Unit) -> Unit) {
    val k = DjBoard.editing; if (k < 0) return; val lane = k == DjBoard.LANE
    val lib by AppState.library.collectAsState(); val first = Dj.tracks[1 - Dj.current()] ?: Dj.tracks[Dj.current()] ?: lib.tracks.firstOrNull()
    var p by remember(k) { mutableStateOf(DjBoard.pads.getOrNull(k) ?: DjPad(0, "", first?.id ?: 0, first?.title ?: "", DjPad.VOICE, sec = -1.0)) }
    val t = lib.tracks.firstOrNull { it.id == p.track }; val built = p.built
    var unread by remember(t?.id) { mutableStateOf(false) }
    val info by produceState(t?.let { Dj.known[it.id] }, t?.id) { value = t?.let { Dj.info(it) }; unread = t != null && value == null }
    val bits by produceState(emptyList<Bit>(), t?.id, info) { val i = info; value = if (t == null || i == null) emptyList() else { val w = Dj.lines(t)
        DjPeaks.lines(i, w).map { (q, _, s) -> Bit(i.secAt(q.toDouble()), s.ifEmpty { "Strong line" }, true) } + DjPeaks.loops(i).map { (q, _) -> Bit(i.secAt(q.toDouble()), "Music alone", false) } + i.choruses.take(2).map { Bit(i.secAt(it.first.toDouble()), "Chorus", true) } } }
    val i = info; if (i != null && p.sec < 0) p = p.copy(sec = bits.firstOrNull { it.voice }?.sec ?: i.secAt(i.nearestBar(i.hook.toDouble()).toDouble()))
    val close = { DjBoard.leave() }; BackHandler(onBack = close)
    fun name(): String = p.name.ifEmpty { if (p.kind == DjPad.BEAT) DjLoops.of(p).name else if (built) DjSamples.names[p.sound] else bits.firstOrNull { kotlin.math.abs(it.sec - p.sec) < 0.4 && it.voice && it.text != "Strong line" && it.text != "Chorus" && p.kind == DjPad.VOICE }?.text?.split(" ")?.take(4)?.joinToString(" ") ?: p.title.substringBefore(" - ") }
    val can = built && (p.sound >= 0 || p.kind == DjPad.BEAT) || i != null && p.sec >= 0; val fresh = DjBoard.pads.getOrNull(k)
    val shape = RoundedCornerShape(16.dp)

    @Composable fun song() {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (t != null) { ArtBox(albumOf(t), 40.dp, 8.dp); Spacer(Modifier.width(10.dp)) }
            Column(Modifier.weight(1f)) { Text(if (lane) "New track" else "Pad ${k + 1}", style = body(11.sp, FontWeight.Bold, lerpColor(padColor(p.kind), Color.White, 0.4f))); Text(if (p.kind == DjPad.BEAT) "A beat, made for the song that plays" else if (built) "A built-in sound" else t?.title ?: "Choose a song", style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Slab(if (built) "Use a song" else "Change song", false, C.Violet, "Choose a song", Modifier.width(96.dp).height(38.dp), lamp = false) { pickSong { p = p.copy(track = it.id, title = it.title, sec = -1.0, name = "", kind = if (built) DjPad.ALL else p.kind, sound = -1, play = if (built) DjPad.ROUND else p.play) } }
        }
    }
    @Composable fun place(m: Modifier) {
        if (p.kind == DjPad.BEAT) { BeatList(frame, DjLoops.of(p).id, m, false) { l -> val b = DjBoard.beat(l); p = p.copy(loop = l.id, name = if (DjBeats.own(b)) b.name else "", beats = b.beats, play = b.play, rows = b.rows) }; return }
        if (built) { val names = DjSamples.names
            Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) { for (r in 0 until names.size / 4) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (c in 0..3) { val n = r * 4 + c; Opt(names[n], p.sound == n, padColor(p.kind), Modifier.weight(1f).fillMaxHeight()) { p = p.copy(sound = n, name = "") } } } }; return }
        Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (i == null) { Box(Modifier.fillMaxWidth().weight(1f).screen(shape), contentAlignment = Alignment.Center) { Text(if (t == null) "Choose a song first" else if (unread) "This song can't be read. Choose another one." else "Reading the song…", style = body(13.sp, color = C.TextMid)) }; return@Column }
            Piece(i, p, frame, Modifier.fillMaxWidth().weight(1f).screen(RoundedCornerShape(10.dp))) { sec, beats -> p = p.copy(sec = sec, beats = beats, name = if (sec == p.sec) p.name else "") }
            val end = i.secAt(i.beatAt(p.sec) + p.beats); Row(Modifier.fillMaxWidth()) { Text("Pull the ends to trim, the middle to move", style = body(11.sp, color = C.TextMid), maxLines = 1, modifier = Modifier.weight(1f)); Text("${mmss(p.sec)} to ${mmss(end)}, ${"%.1f".format(end - p.sec)} s", style = mono(11.sp, FontWeight.Bold, C.TextHi), maxLines = 1) }
            Whole(i, p, Modifier.fillMaxWidth().height(30.dp).screen(RoundedCornerShape(8.dp))) { p = p.copy(sec = it, name = "") }
        }
    }
    @Composable fun good() { if (!built && bits.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { bits.forEach { b -> Opt("${mmss(b.sec)}  ${b.text}", kotlin.math.abs(b.sec - p.sec) < 0.05, padColor(if (b.voice) DjPad.VOICE else DjPad.MUSIC), Modifier.height(36.dp)) { p = p.copy(sec = b.sec, name = "", kind = if (b.voice && p.kind == DjPad.MUSIC) DjPad.VOICE else if (!b.voice) DjPad.MUSIC else p.kind) } } } }
    @Composable fun row(title: String, items: List<Pair<String, Boolean>>, color: (Int) -> Color, choose: (Int) -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Text(title, style = body(11.sp, FontWeight.Bold, C.TextMid))
            val w = if (items.size == 5) 5 else 4
            items.chunked(w).forEachIndexed { r, l -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) { l.forEachIndexed { c, (s, on) -> Opt(s, on, color(r * w + c), Modifier.weight(1f).height(34.dp)) { choose(r * w + c) } }; repeat(w - l.size) { if (items.size > w) Spacer(Modifier.weight(1f)) } } } }
    }
    // Drums and bass alone need the song taken apart into four.
    val KINDS = remember(DjFour.ready, lane) { listOf("Vocals" to DjPad.VOICE, "Music" to DjPad.MUSIC, "All" to DjPad.ALL) + (if (DjFour.ready) listOf("Drums" to DjPad.DRUMS, "Bass" to DjPad.LOW) else emptyList()) + (if (lane) emptyList() else listOf("Sound" to DjPad.SOUND, "Beat" to DjPad.BEAT)) }
    @Composable fun choices() {
        row("What", KINDS.map { it.first to (p.kind == it.second) }, { padColor(KINDS[it].second) }) { n -> val it = KINDS[n].second; p = p.copy(kind = it, name = "", beats = if (it == DjPad.BEAT && p.beats != 4) 8 else p.beats, sound = if (it == p.kind) p.sound else if (it == DjPad.SOUND) 0 else -1, loop = if (it == DjPad.BEAT) p.loop.ifEmpty { "808" } else p.loop, play = if (it == p.kind) p.play else if (it == DjPad.MUSIC || it == DjPad.ALL || it == DjPad.BEAT || it == DjPad.DRUMS || it == DjPad.LOW) DjPad.ROUND else if (it == DjPad.VOICE || it == DjPad.SOUND) DjPad.ONCE else p.play, fx = if (it == DjPad.SOUND) "" else p.fx) }
        if (p.kind != DjPad.SOUND) { val per = i?.rateAt(p.sec.coerceAtLeast(0.0)) ?: 2.0; val l = listOf(1, 2, 4, 8, 16).filter { if (p.kind == DjPad.BEAT) it >= 4 && it <= max(8, DjLoops.of(p).beats) else if (built) it == 4 || it == 8 else it <= 4 || it / per <= DjPadMaker.ROOM }; Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Text("Beats: ${p.beats}", style = body(11.sp, FontWeight.Bold, C.TextMid)); Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) { l.forEach { b -> Opt("$b", p.beats == b, padColor(p.kind), Modifier.weight(1f).height(34.dp)) { p = p.copy(beats = b) } } } } }
        if (lane) row("Plays", listOf("Once in each block" to (p.play == DjPad.ONCE), "Again and again" to (p.play != DjPad.ONCE)), { padColor(p.kind) }) { p = p.copy(play = if (it == 0) DjPad.ONCE else DjPad.ROUND) }
        else row("Plays", listOf("Once", "While held", "Loop").mapIndexed { n, s -> s to (p.play == n) }, { padColor(p.kind) }) { p = p.copy(play = it) }
        if (p.kind != DjPad.SOUND && !lane) row("Effect", DjPadMaker.FX.map { it.second to (p.fx == it.first) }, { padColor(p.kind) }) { p = p.copy(fx = DjPadMaker.FX[it].first) }
        if (!lane) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Text("Volume", style = body(11.sp, FontWeight.Bold, C.TextMid)); Slide(p.level, padColor(p.kind), "Pad volume", Modifier.fillMaxWidth().height(34.dp)) { p = p.copy(level = it) } }
    }
    @Composable fun keys(m: Modifier) {
        val on by remember { derivedStateOf { frame.value; Dj.engine.pads.on[DjPadPlayer.TRY] != 0 } }
        Row(m.height(44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Slab(if (on) "Stop" else if (DjBoard.cutting) "Cutting…" else "Preview", on, padColor(p.kind), "Preview the piece", Modifier.weight(1f).fillMaxHeight()) { if (on) DjBoard.quiet() else if (can) DjBoard.listen(p.copy(name = name())) }
            if (fresh != null) Slab("Clear", false, C.Limit, "Empty this pad", Modifier.weight(0.8f).fillMaxHeight()) { DjBoard.clear(k); close() }
            Box(Modifier.weight(1.2f).fillMaxHeight().rubber(can && !DjBoard.cutting, padColor(p.kind), RoundedCornerShape(9.dp)).clickable { if (!can) Unit else if (lane) DjBoard.lane(p.copy(name = name())) { x -> Dj.change { s -> s.copy(lanes = s.lanes + DjLane("", DjBoard.laneBars, pad = x)) }; if (Dj.remix.isEmpty()) Dj.remixAs("own"); close() } else DjBoard.save(k, p.copy(name = name())) { close() } }.semantics { contentDescription = if (lane) "Add it as a track" else "Put it on the pad" }, contentAlignment = Alignment.Center) { Text(if (lane) "Add as a track" else "Put on pad", style = body(13.sp, FontWeight.Bold, if (can && !DjBoard.cutting) INK else C.TextMid), maxLines = 1) }
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF08090B)).clickable(remember { MutableInteractionSource() }, null) {}) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(6.dp)) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1.25f).fillMaxHeight().plate(shape, true, false).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { song(); place(Modifier.fillMaxWidth().weight(1f)); good() }
                Column(Modifier.weight(1f).fillMaxHeight().plate(shape, false, false).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) { Text(DjBoard.note.ifEmpty { if (can) name() else "" }, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); PlainIconButton(I.Close, if (lane) "Close without a new track" else "Close without changing the pad", close, C.TextMid, 34.dp, 17.dp) }
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) { choices() }
                    keys(Modifier.fillMaxWidth())
                }
            } else Column(Modifier.fillMaxSize().plate(shape, true, false).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(DjBoard.note.ifEmpty { if (can) name() else "" }, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); PlainIconButton(I.Close, if (lane) "Close without a new track" else "Close without changing the pad", close, C.TextMid, 44.dp, 18.dp) }
                song(); place(Modifier.fillMaxWidth().height(190.dp)); good()
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { choices() }
                keys(Modifier.fillMaxWidth())
            }
        }
    }
}

/** All the beats there are, by kind. A tap on the round key plays one with the song that is on; a tap on its name chooses it. */
@Composable
internal fun BeatList(frame: State<Long>, chosen: String, modifier: Modifier, wide: Boolean, /** What the key on every beat says that takes it; empty = a tap chooses one. */ add: String = "", choose: (DjLoops.Loop) -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { DjMine.load() }; val mine = DjMine.all.toList(); var sure by remember { mutableStateOf(0L) }
    var group by remember { mutableStateOf(DjLoops.all.firstOrNull { it.id == chosen }?.group ?: if (chosen.startsWith(DjBeats.OWN) || add.isNotEmpty() && mine.isNotEmpty()) DjLoops.MINE else DjLoops.groups[0]) }; val y = padColor(DjPad.BEAT)
    val host = Dj.engine.decks[Dj.current()].let { d -> remember(Dj.tracks[Dj.current()]?.id) { d.info } }; val on by remember { derivedStateOf { frame.value; if (Dj.engine.pads.on[DjPadPlayer.TRY] != 0) DjBoard.heard?.loop ?: "" else "" } }
    // Beats that are played for the song fit it always; of the recorded ones those come first that have to change least.
    val list = if (group == DjLoops.MINE) mine.map(DjLoops::mine) else remember(group, host) { DjLoops.all.filter { it.group == group }.sortedBy { l -> if (!l.paced || host == null) 0.0 else abs(DjInfo.tempoRatio(l.bpm.toDouble(), host.bpm.toDouble()) - 1) } }
    @Composable fun kinds() = (listOf(DjLoops.MINE) + DjLoops.groups).forEach { g -> Opt(g, g == group, y, if (wide) Modifier.fillMaxWidth().height(32.dp) else Modifier.height(36.dp)) { group = g } }
    @Composable fun rows(m: Modifier) = Column(m.recessed(RoundedCornerShape(12.dp)).padding(5.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (list.isEmpty()) Text("Every beat you make or change is kept here, for all your songs.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(12.dp))
        list.forEach { l ->
            val sel = l.id == chosen; val s = RoundedCornerShape(10.dp)
            Row(Modifier.fillMaxWidth().height(48.dp).then(if (sel) Modifier.raised(s, 4.dp).border(1.5.dp, y, s) else Modifier.raised(s, 3.dp)).clip(s).clickable { if (add.isEmpty()) choose(l) else if (on == l.id) DjBoard.quiet() else DjBoard.listen(DjBoard.beat(l)) }.padding(start = 6.dp, end = if (add.isEmpty()) 12.dp else 6.dp).semantics { contentDescription = "Beat ${l.name}${if (sel) ", chosen" else ""}" }, verticalAlignment = Alignment.CenterVertically) {
                val play = on == l.id
                Box(Modifier.size(38.dp).rubber(play, y, RoundedCornerShape(19.dp), 19.dp).clickable { if (play) DjBoard.quiet() else DjBoard.listen(DjBoard.beat(l)) }.semantics { contentDescription = if (play) "Stop ${l.name}" else "Preview ${l.name}" }, contentAlignment = Alignment.Center) { Ico(if (play) I.Pause else I.Play, if (play) INK else C.TextHi, 15.dp, filled = true) }
                Spacer(Modifier.width(10.dp)); Text(l.name, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val far = l.paced && host != null && abs(DjInfo.tempoRatio(l.bpm.toDouble(), host.bpm.toDouble()) - 1) > 0.2
                Text(if (l.once) "plays once" else if (!l.paced) (if (l.tuned) "in the song's key" else "any tempo") else "${l.bpm.roundToInt()} BPM" + (if (far) ", far off" else ""), style = body(11.sp, FontWeight.Medium, if (far) C.TextMid else C.TextHi), maxLines = 1)
                if (group == DjLoops.MINE) { val id = l.id.drop(DjBeats.OWN.length).toLongOrNull() ?: 0L; val ask = sure == id; Spacer(Modifier.width(8.dp)); if (ask) Opt("Delete?", true, C.Limit, Modifier.height(36.dp)) { mine.firstOrNull { it.loop == l.id }?.let { DjMine.forget(it.id) }; sure = 0L } else PlainIconButton(I.Trash, "Delete ${l.name} from your beats", { sure = id }, C.TextMid, 36.dp, 15.dp) }
                if (add.isNotEmpty()) { Spacer(Modifier.width(8.dp)); Opt(add, true, y, Modifier.width(56.dp).height(36.dp)) { choose(l) } }
            }
        }
    }
    if (wide) Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.width(104.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) { kinds() }; rows(Modifier.weight(1f).fillMaxHeight()) }
    else Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { kinds() }; rows(Modifier.fillMaxWidth().weight(1f)) }
}

/** The catalogue: choose a beat, listen to it with the song that is on, tap a pad to put it there. */
@Composable
internal fun BeatShop(frame: State<Long>) {
    if (!DjBoard.shop) return
    var l by remember { mutableStateOf<DjLoops.Loop?>(null) }; val close = { DjBoard.leave(); DjBoard.shop = false }; BackHandler(onBack = close); val shape = RoundedCornerShape(16.dp); val y = padColor(DjPad.BEAT)
    @Composable fun head() = Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) { Text("Beats", style = body(17.sp, FontWeight.Bold), modifier = Modifier.weight(1f).padding(start = 4.dp)); PlainIconButton(I.Close, "Close the beats", close, C.TextMid, 44.dp, 18.dp) }
    @Composable fun pads(m: Modifier, cols: Int) = Column(m, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(l?.let { "Tap a pad to put “${it.name}” on it" } ?: "Choose a beat, then tap a pad", style = body(12.sp, FontWeight.Bold, if (l != null) C.TextHi else C.TextMid), maxLines = 2)
        for (r in 0 until 8 / cols) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp)) { for (c in 0 until cols) { val k = 8 + r * cols + c; val p = DjBoard.pads[k]; val s = RoundedCornerShape(10.dp); val same = p != null && l != null && p.kind == DjPad.BEAT && DjLoops.of(p).id == l?.id
            Box(Modifier.weight(1f).fillMaxHeight().rubber(same, y, s, 10.dp, tint = true).then(if (l != null) Modifier.border(1.5.dp, y.copy(alpha = 0.7f), s) else Modifier).clickable(enabled = l != null) { l?.let { DjBoard.place(k, it) } }.padding(4.dp).semantics { contentDescription = "Pad ${k - 7}: ${p?.name ?: "empty"}" }, contentAlignment = Alignment.Center) { Text(p?.name ?: "Empty", style = body(11.sp, FontWeight.Bold, if (same) INK else if (p == null) C.TextMid else C.TextHi), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } } }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF08090B)).clickable(remember { MutableInteractionSource() }, null) {}) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(6.dp)) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BeatList(frame, l?.id ?: "", Modifier.weight(1.5f).fillMaxHeight().plate(shape, true, false).padding(10.dp), true) { l = it }
                Column(Modifier.weight(1f).fillMaxHeight().plate(shape, false, false).padding(10.dp)) { head(); pads(Modifier.fillMaxWidth().weight(1f), 2) }
            } else Column(Modifier.fillMaxSize().plate(shape, true, false).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { head(); BeatList(frame, l?.id ?: "", Modifier.fillMaxWidth().weight(1f), false) { l = it }; pads(Modifier.fillMaxWidth().height(170.dp), 4) }
        }
    }
}

// ---- remixes ----

/** What the song is turned into: the genres that suit it first, or a journey through several. */
@Composable
internal fun RemixKeys(frame: State<Long>, cols: Int, modifier: Modifier, high: androidx.compose.ui.unit.Dp) {
    val c = Dj.current(); val info by remember(c) { derivedStateOf { frame.value; Dj.engine.decks[c].info } }; val i = info; val l = remember(i) { if (i == null) DjGenre.all else DjGenre.fitting(i) }
    val now by remember(c) { derivedStateOf { frame.value; Dj.engine.decks[c].layer?.now?.genre?.id } }
    @Composable fun key(id: String, name: String, under: String, m: Modifier) { val want = Dj.remix == id; val on = want && (now == id || id == "journey" && now != null); val s = RoundedCornerShape(10.dp); val heard = Dj.remix == "journey" && now == id
        Box(m.height(high).rubber(on, C.Violet, s, 10.dp).then(if (want && !on || heard) Modifier.border(1.5.dp, C.Violet, s) else Modifier).clickable { Dj.remixAs(id) }.semantics { contentDescription = "Remix as $name${if (on) ", on" else if (want) ", coming" else ""}" }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(name, style = body(12.5.sp, FontWeight.Bold, if (on) INK else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (want && !on) "coming" else under, style = body(10.5.sp, FontWeight.Medium, if (on) INK else C.TextMid), maxLines = 1) } } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        val all = listOf(Triple("journey", "Journey", "genre by genre")) + l.map { g -> Triple(g.id, g.name, if (i == null || !i.sure) "${g.lo.toInt()} to ${g.hi.toInt()} BPM" else g.fit(i.bpm).let { "${(i.bpm * it.tempo * it.per).roundToInt()} BPM" }) }
        all.chunked(cols).forEach { r -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) { r.forEach { (id, name, u) -> key(id, name, u, Modifier.weight(1f)) }; repeat(cols - r.size) { Spacer(Modifier.weight(1f)) } } }
    }
}

/** One line on what is heard and what comes. */
@Composable
internal fun remixLine(frame: State<Long>): String {
    val c = Dj.current(); val text by remember(c) { derivedStateOf { frame.value; val d = Dj.engine.decks[c]; val y = d.layer; val s = y?.score; val i = d.info; val p = y?.now ?: if (Dj.paused && y != null && s != null && y.on(y.barAt(d.beat))) s.at(y.barAt(d.beat)) else null
        if (y == null || s == null || i == null) "" else { val b = y.barAt(d.beat); fun left(bar: Int) = ((i.secAt(i.bar + bar * 4.0) - d.sec) / d.speed.coerceAtLeast(0.3)).toInt().let { "%d:%02d".format(it / 60, it % 60) }
 val here = s.places.firstOrNull { b >= it.s.from && b < it.s.to }
            if (here?.plain == true && p == null && b < s.until) { val n = s.places.firstOrNull { it.s.from > b && !it.plain }; "The original" + (if (n != null) ". ${DjSection.names[n.s.part]} as ${n.genre.name} in ${left(n.s.from)}" else "") }
            else if (p == null && here != null && b < s.until && b >= s.from) "Taking this part apart…" else if (p != null) { val n = s.at(p.s.to); "${DjSection.names[p.s.part]} as ${p.genre.name}" + (if (n != null && p.s.to < s.until) ". ${DjSection.names[n.s.part]}${if (n.genre !== p.genre) " as ${n.genre.name}" else ""} in ${left(p.s.to)}" else "") } else if (b < s.from) "Starts in ${left(s.from)}" else "The end of the remix" } } }
    return Dj.remixNote.ifEmpty { text }.ifEmpty { if (Dj.remix.isNotEmpty()) "Taking the song apart…" else "The singer and the tune stay, the drums and the bass are new" }
}

/** One of several to choose from. */
@Composable
internal fun Opt(text: String, on: Boolean, c: Color, modifier: Modifier, tap: () -> Unit) = Box(modifier.rubber(on, c, RoundedCornerShape(8.dp), 8.dp).clickable(onClick = tap).padding(horizontal = 8.dp).semantics { contentDescription = text + if (on) ", chosen" else "" }, contentAlignment = Alignment.Center) { Text(text, style = body(12.sp, FontWeight.Bold, if (on) INK else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis) }

private fun androidx.compose.ui.graphics.drawscope.DrawScope.wave(i: DjInfo, a: Double, z: Double, inside: ClosedFloatingPointRange<Double>, c: Color) {
    val n = (size.width / 3).toInt(); val cols = i.wave.size / 3; val m = size.height / 2
    for (k in 0 until n) { val s = a + (z - a) * k / n; val u = (s * DjInfo.WAVE_RATE).toInt(); val v = ((s + (z - a) / n) * DjInfo.WAVE_RATE).toInt().coerceAtLeast(u + 1); var b = 0; var h = 0; val step = ((v - u) / 24).coerceAtLeast(1); var q = u; while (q < v) { if (q in 0 until cols) { b = maxOf(b, i.wave[q * 3].toInt() and 255); h = maxOf(h, i.wave[q * 3 + 1].toInt() and 255) }; q += step }
        val on = s in inside; for ((x, col) in listOf(b to (if (on) lerpColor(c, Color.Black, 0.3f) else Color(0xFF3A3D49)), h to (if (on) lerpColor(c, Color.White, 0.35f) else Color(0xFF6A6E7E)))) { val e = x / 255f; val y = e * e * m * (if (x == b) 0.92f else 0.6f); drawLine(col, Offset(k * 3f, m - y), Offset(k * 3f, m + y + 1), 2.4f) } }
}

/** The piece close up: its ends are pulled to trim it, its middle to move it, beat by beat. */
@Composable
private fun Piece(i: DjInfo, p: DjPad, frame: State<Long>, modifier: Modifier, set: (Double, Int) -> Unit) {
    val now by rememberUpdatedState(p); val put by rememberUpdatedState(set); val c = padColor(p.kind)
    // While an end is pulled the picture stands still under the finger.
    var held by remember(i) { mutableStateOf<Pair<Double, Double>?>(null) }; val (b0, span) = held ?: ((i.beatAt(p.sec) - max(2.0, p.beats * 0.5)) to p.beats + max(4.0, p.beats.toDouble()))
    Canvas(modifier.pointerInput(i) {
        awaitEachGesture {
            val d = awaitFirstDown(); d.consume(); val q0 = i.beatAt(now.sec); val n0 = now.beats; val view = (q0 - max(2.0, n0 * 0.5)) to n0 + max(4.0, n0.toDouble()); val per = view.second / size.width
            val x0 = (q0 - view.first) / per; val x1 = (q0 + n0 - view.first) / per; val x = d.position.x; val reach = 26.dp.toPx(); val what = if (abs(x - x0) < reach && abs(x - x0) <= abs(x - x1)) 0 else if (abs(x - x1) < reach) 1 else 2
            val most = max(4, floor(DjPadMaker.ROOM * i.rateAt(now.sec)).toInt()).coerceAtMost(32); val last = i.beatAt(i.end.toDouble()); if (what < 2) held = view
            try { while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; e.consume(); if (!e.pressed) break; val by = ((e.position.x - x) * per).roundToInt()
                when (what) {
                    0 -> { val n = (n0 - by).coerceIn(1, most); val q = q0 + n0 - n; if (q >= 0) put(i.secAt(q).coerceAtLeast(0.0), n) }
                    1 -> put(now.sec, (n0 + by).coerceIn(1, most))
                    else -> put(i.secAt((q0 - by).coerceIn(0.0, max(0.0, last - n0))).coerceAtLeast(0.0), n0)
                } } } finally { held = null }
        }
    }.semantics { contentDescription = "The piece, ${p.beats} beats: pull an end to trim it, the middle to move it" }) {
        frame.value
        val q = i.beatAt(p.sec); val a = i.secAt(b0); val z = i.secAt(b0 + span); val w = size.width; val x0 = ((q - b0) / span * w).toFloat(); val x1 = ((q + p.beats - b0) / span * w).toFloat()
        drawRect(c.copy(alpha = 0.13f), Offset(x0, 0f), Size(x1 - x0, size.height))
        var b = kotlin.math.ceil(b0).toInt(); while (b <= b0 + span) { val x = ((b - b0) / span * w).toFloat(); val bar = i.isBar(b); drawLine(Color.White.copy(alpha = if (bar) 0.35f else 0.12f), Offset(x, 0f), Offset(x, size.height), if (bar) 2.5f else 1.5f); b++ }
        wave(i, a, z, p.sec..i.secAt(q + p.beats), c)
        drawRoundRect(c, Offset(x0, 2f), Size(x1 - x0, size.height - 4), CornerRadius(10f), style = Stroke(2.dp.toPx()))
        // Handles for the finger, with a grip.
        for (x in listOf(x0, x1)) { val h = min(56.dp.toPx(), size.height * 0.7f); drawRoundRect(lerpColor(c, Color.White, 0.25f), Offset(x - 7.dp.toPx(), size.height / 2 - h / 2), Size(14.dp.toPx(), h), CornerRadius(7.dp.toPx())); for (g in -1..1) drawLine(INK.copy(alpha = 0.7f), Offset(x + g * 3.dp.toPx(), size.height / 2 - 8.dp.toPx()), Offset(x + g * 3.dp.toPx(), size.height / 2 + 8.dp.toPx()), 1.dp.toPx()) }
        val e = Dj.engine.pads; if (e.on[DjPadPlayer.TRY] == 2) { val x = x0 + (x1 - x0) * e.part[DjPadPlayer.TRY].coerceIn(0f, 1f); drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()) }
    }
}

/** The whole song: a tap takes the piece from there. The bright stretches are its choruses. */
@Composable
private fun Whole(i: DjInfo, p: DjPad, modifier: Modifier, set: (Double) -> Unit) {
    val put by rememberUpdatedState(set)
    Canvas(modifier.pointerInput(i) { detectTapGestures { o -> put(i.secAt(floor(i.beatAt(o.x.toDouble() / size.width * i.durSec)).coerceAtLeast(0.0)).coerceAtLeast(0.0)) } }.semantics { contentDescription = "The whole song: tap a place" }) {
        val c = padColor(p.kind); for (r in i.choruses) { val a = (i.secAt(r.first.toDouble()) / i.durSec * size.width).toFloat(); val z = (i.secAt(r.last + 1.0) / i.durSec * size.width).toFloat(); drawRect(C.Violet.copy(alpha = 0.22f), Offset(a, 0f), Size(z - a, size.height)) }
        val end = i.secAt(i.beatAt(p.sec) + p.beats); wave(i, 0.0, i.durSec.toDouble(), p.sec..end, c); val x = (p.sec / i.durSec * size.width).toFloat(); val y = (end / i.durSec * size.width).toFloat(); drawRect(c, Offset(x - 2, 0f), Size((y - x).coerceAtLeast(4f) + 4, size.height), style = Stroke(1.5.dp.toPx()))
    }
}
