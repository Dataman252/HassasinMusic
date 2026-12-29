package com.hassasin.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val INK = Color(0xFF07080D)
private val LIME = Color(0xFFE3F04A)
private val WHITE = Color(0xFFF2F4FA)

/** One stroke of a line of a beat; a bass sounds on the root of the song. */
internal fun hear(r: DjRow, key: Int) = Dj.knock(when (r.s) { "808" -> "b${DjLoops.low(if (key < 0) 9 else key % 12)}"; "fb" -> "fb33"; "ep" -> "ep55"; "pl" -> "pl55"; "vb" -> "vb63"; else -> r.s })

/** The tracks that are beats, by their place in the studio. */
internal fun beatLanes(s: DjStudio) = s.lanes.indices.filter { DjBeats.beat(s.lanes[it]) }

// ---- a new beat ----

/** How a beat begins: empty, tapped in, or one that is there already. [swap]: it takes the place of another one. */
@Composable
internal fun NewBeat(frame: State<Long>, swap: Boolean, close: () -> Unit, take: (DjLane, Boolean) -> Unit) {
    val end = { DjBoard.leave(); close() }; BackHandler(onBack = end); val shape = RoundedCornerShape(16.dp)
    fun name() = DjBeats.free(DjMine.all.map { it.name } + Dj.desk.lanes.mapNotNull { it.pad?.name })
    fun use(l: DjLoops.Loop) { val p = DjBoard.beat(l); DjBoard.leave()
        // Twice the same beat of your own in one song: the second one is a beat of its own.
        take(if (!DjBeats.own(p)) DjLane(l.id) else { val id = p.loop.drop(DjBeats.OWN.length).toLongOrNull() ?: 0L; if (Dj.desk.lanes.any { it.pad?.loop == p.loop }) DjBeats.twin(DjLane("", pad = p)) else DjLane("", pad = p.copy(id = id)) }, false) }
    @Composable fun way(icon: String, title: String, what: String, m: Modifier, tap: () -> Unit) = Row(m.raised(RoundedCornerShape(12.dp), 5.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = tap).padding(horizontal = 10.dp).semantics { contentDescription = title }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).rubber(true, LIME, RoundedCornerShape(19.dp), 19.dp), contentAlignment = Alignment.Center) { Ico(icon, INK, 18.dp) }; Column(Modifier.padding(start = 10.dp).weight(1f)) { Text(title, style = body(13.5.sp, FontWeight.Bold), maxLines = 1); Text(what, style = body(11.sp, color = C.TextMid), maxLines = 2, lineHeight = 13.5.sp) } }
    Box(Modifier.fillMaxSize().background(Color(0xFF08090B)).clickable(remember { MutableInteractionSource() }, null) {}) { BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(6.dp)) { val wide = maxWidth > maxHeight
        Column(Modifier.fillMaxSize().plate(shape, true, false).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) { Text(if (swap) "Swap for another beat" else "New beat", style = body(16.sp, FontWeight.Bold), modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1); PlainIconButton(I.Close, "Close", end, C.TextMid, 40.dp, 18.dp) }
            if (!swap) { val empty = { DjBoard.leave(); take(DjLane("", pad = DjBeats.empty(name())), false) }; val tapped = { DjBoard.leave(); take(DjLane("", pad = DjBeats.empty(name())), true) }
                @Composable fun a(m: Modifier) = way(I.Artist, "Tap it in", "Play it with your fingers while the song runs. Every stroke lands on the beat.", m, tapped)
                @Composable fun b(m: Modifier) = way(I.Pencil, "Empty grid", "Place the kick, the snare and the hats step by step.", m, empty)
                if (wide) Row(Modifier.fillMaxWidth().height(58.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.weight(1f).fillMaxHeight()) } else { a(Modifier.fillMaxWidth().height(64.dp)); b(Modifier.fillMaxWidth().height(64.dp)) }
                Text("Or begin with one that is ready and change it", style = body(12.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.padding(start = 4.dp)) }
            BeatList(frame, "", Modifier.fillMaxWidth().weight(1f), wide, add = if (swap) "Use" else "Add") { use(it) }
        }
    } }
}

// ---- all beats of the song ----

/** Every beat this song has: the ones that were added, and those of the genre. One of them is open. */
@Composable
internal fun Beats(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, wide: Boolean, chosen: Int, lane: Int, tapping: Boolean, modifier: Modifier, open: (Int) -> Unit, choose: (Int) -> Unit, tap: (Boolean) -> Unit, plugs: (RackOf) -> Unit, fresh: () -> Unit, ideas: () -> Unit, swap: () -> Unit) {
    val st = Dj.desk; val own = beatLanes(st); val genre = remember(sheet) { sheet.parts.filter { !it.third && it.first.part != DjSection.BUILD }.distinctBy { it.second.id to DjScore.kind(it.second, it.first.part) } }
    val k = if (lane in own) lane else if (genre.isEmpty()) own.firstOrNull() ?: -1 else -1; val shape = RoundedCornerShape(12.dp)
    val part = if (k < 0) partOf(c, i, sheet, frame, chosen) else null
    @Composable fun list(m: Modifier) { Opt("+ New beat", false, LIME, m) { fresh() }; Opt("Inspiration", false, C.Violet, m) { ideas() }
        own.forEach { q -> Opt(laneName(st.lanes[q]), q == k, LIME, m) { open(q) } }
        genre.forEach { q -> val on = part != null && !part.third && q.second === part.second && DjScore.kind(q.second, q.first.part) == DjScore.kind(part.second, part.first.part); Opt(if (q.second === DjGenre.mine) "Your grid" else "${q.second.name} ${DjSection.names[q.first.part]}", on, C.Violet, m) { open(-1); choose(q.first.from) } } }
    @Composable fun one(m: Modifier) { if (k >= 0) BeatEditor(c, i, sheet, frame, wide, k, tapping, m, { open(it) }, tap, plugs, swap)
        else if (part == null || part.third) Column(m.screen(shape).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) { Text(if (genre.isEmpty()) "No beat yet. Make your own, or let a genre or a DJ style lay one under the whole song." else "This part plays as it is. Choose a beat, or make a new one.", style = body(13.sp, color = C.TextMid), textAlign = TextAlign.Center); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Opt("Make a beat", true, LIME, Modifier.height(44.dp).width(140.dp)) { fresh() }; Opt("Inspiration", true, C.Violet, Modifier.height(44.dp).width(140.dp)) { ideas() } } }
        else BeatMaker(c, i, sheet, frame, wide, part, m) }
    if (wide) Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Column(Modifier.width(124.dp).fillMaxHeight().plate(shape, false, false).padding(5.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) { list(Modifier.fillMaxWidth().height(36.dp)) }; one(Modifier.weight(1f).fillMaxHeight()) }
    else Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) { Row(Modifier.fillMaxWidth().height(40.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { list(Modifier.fillMaxHeight()) }; one(Modifier.fillMaxWidth().weight(1f)) }
}

/** The part that was chosen, or the one that is heard. */
@Composable
private fun partOf(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, chosen: Int): Triple<DjSection, DjGenre, Boolean>? {
    val bar by remember(c, i) { derivedStateOf { frame.value; floor((Dj.engine.decks[c].beat - i.bar) / 4).toInt() } }
    return sheet.parts.firstOrNull { it.first.from == chosen } ?: sheet.parts.firstOrNull { bar >= it.first.from && bar < it.first.to && !it.third } ?: sheet.parts.firstOrNull { !it.third }
}

// ---- one beat ----

/** Everything about one added beat in one place: its name, how loud, where it plays, and its strokes. */
@Composable
private fun BeatEditor(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, wide: Boolean, k: Int, tapping: Boolean, modifier: Modifier, open: (Int) -> Unit, tap: (Boolean) -> Unit, plugs: (RackOf) -> Unit, swap: () -> Unit) {
    val st = Dj.desk; val l = st.lanes.getOrNull(k) ?: return; val rows = remember(l.loop, l.pad, i) { DjBeats.rows(l, i.key) }; val v = LIME; val shape = RoundedCornerShape(12.dp); val name = laneName(l)
    var pen by remember { mutableStateOf('x') }; var page by remember { mutableIntStateOf(0) }; var picking by remember(k) { mutableIntStateOf(-2) }; var naming by remember(k) { mutableStateOf(false) }; var hint by remember(k) { mutableStateOf("") }
    fun set(of: String = "", f: (DjLane) -> DjLane) = Dj.change(if (of.isEmpty()) "" else "b$k$of") { s -> s.copy(lanes = s.lanes.mapIndexed { q, z -> if (q == k) f(z) else z }) }
    fun strokes(of: String = "", f: (List<DjRow>) -> List<DjRow>) = set(of) { DjBeats.with(it, i.key, f) }
    fun row(q: Int, of: String = "", f: (DjRow) -> DjRow) = strokes(of) { x -> x.mapIndexed { n, r -> if (n == q) f(r) else r } }
    // What was changed is kept for every other song too.
    val was = remember(k) { l.pad }; val pad by rememberUpdatedState(l.pad); LaunchedEffect(l.pad) { delay(1500); l.pad?.let { if (it != was) DjMine.keep(it) } }
    DisposableEffect(k) { onDispose { pad?.let { if (it != was) DjMine.keep(it) } } }
    LaunchedEffect(rows?.map { it.s }) { withContext(Dispatchers.Default) { rows?.forEach { DjKit.get(it.s) } } }
    fun per(): Double { val d = Dj.engine.decks[c]; return DjBeats.per(i.rateAt(d.sec) * d.tempo) }
    val step by remember(c, i, k) { derivedStateOf { frame.value; val on = Dj.studio.lanes.getOrNull(k)?.on.orEmpty(); val b = Dj.heardBeat(); if (floor(b / 4).toInt() !in on) -1f else (DjBeats.at(on, b, per()) * 4).toFloat() } }
    /** Two bars of the beat where it plays now, else where it plays next. */
    fun round(): Pair<Int, Int>? { val h = Dj.heardBeat(); val b = DjBeats.block(l.on, floor(h / 4).toInt()) ?: return null; val long = (DjBeats.LONG / per()).toInt(); var a = b.first * 4; val z = b.last * 4 + 4; if (h >= a && h < z) a += (floor((h - a) / long) * long).toInt(); return a to min(z, a + long) }
    val looped by remember(c, i) { derivedStateOf { frame.value; Dj.engine.decks[c].loopOn } }
    fun play() { if (Dj.paused) Dj.resume(); if (!Dj.playing[c]) Dj.play(c) }
    fun around() { val r = round(); if (r == null) hint = "Choose where it plays first"; else { Dj.loop(c, i.bar + r.first.toDouble(), i.bar + r.second.toDouble()); play() } }
    LaunchedEffect(tapping, k) { if (tapping && l.on.isNotEmpty()) around() }
    LaunchedEffect(hint) { if (hint.isNotEmpty()) { delay(3500); hint = "" } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The beat as a whole.
        @Composable fun title(m: Modifier) = Row(m.fillMaxHeight().rubber(false, v, RoundedCornerShape(8.dp), 8.dp).clickable { naming = true }.padding(horizontal = 9.dp).semantics { contentDescription = "$name: change its name" }, verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(3.dp, 18.dp).background(v, RoundedCornerShape(2.dp))); Text(name, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 7.dp).weight(1f, fill = false)); Ico(I.Pencil, C.TextMid, 13.dp) }
        @Composable fun manage() { val m = Modifier.fillMaxHeight()
            Opt("Swap", false, v, m) { swap() }
            Opt("Duplicate", false, v, m) { if (st.lanes.size < DjStudio.LANES) { Dj.change { s -> s.copy(lanes = s.lanes + DjBeats.twin(l)) }; open(Dj.studio.lanes.size - 1) } else hint = "A song has room for ${DjStudio.LANES} added tracks" }
            Opt("Remove", false, C.Limit, m) { tap(false); Dj.change { s -> s.copy(lanes = s.lanes.filterIndexed { q, _ -> q != k }) }; open(-1) } }
        @Composable fun loud(m: Modifier) { val h = Modifier.fillMaxHeight(); Opt("Mute", l.mute, C.Limit, h) { set { it.copy(mute = !it.mute) } }; Opt("Alone", l.solo, WHITE, h) { set { it.copy(solo = !it.solo) } }; Opt(if (l.fx.any { it.on }) "Plugins ${l.fx.count { it.on }}" else "Plugins", l.fx.any { it.on }, C.Violet, h) { plugs(RackOf(-1, k)) }; Slide(l.v, v, "Volume of $name", m.fillMaxHeight()) { x -> set("v") { it.copy(v = snap(x)) } } }
        val gap = Arrangement.spacedBy(6.dp); val mid = Alignment.CenterVertically
        if (wide) Row(Modifier.fillMaxWidth().height(38.dp), gap, mid) { title(Modifier.weight(1f)); loud(Modifier.width(150.dp)); manage() }
        else { Row(Modifier.fillMaxWidth().height(40.dp), gap, mid) { title(Modifier.weight(1f)); manage() }; Row(Modifier.fillMaxWidth().height(40.dp), gap, mid) { loud(Modifier.weight(1f)) } }
        Where(c, i, sheet, frame, l.on, hint.ifEmpty { if (l.on.isEmpty()) "Tap the parts where it should play" else "" }) { on -> set { it.copy(on = on) } }

        if (rows == null) Column(Modifier.fillMaxWidth().weight(1f).screen(shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) { Text("This one is a recording or an effect, so it has no steps to change. Its volume, its plugins and where it plays can.", style = body(13.sp, color = C.TextMid), textAlign = TextAlign.Center); Opt("Swap for a beat with steps", true, v, Modifier.height(42.dp)) { swap() } }
        else if (tapping) Fingers(rows, i.key, { step }, frame, wide, Modifier.fillMaxWidth().weight(1f)) { q -> val d = Dj.engine.decks[c]; val b = Dj.heardBeat(); val on = Dj.studio.lanes.getOrNull(k)?.on.orEmpty()
            if (!Dj.playing[c] || Dj.paused || d.sec <= 0) hint = "Press play, then your strokes are written down" else if (floor(b / 4).toInt() !in on) hint = "The beat does not play in this part" else { val at = DjBeats.at(on, b, per()); row(q, "tap") { DjBeats.strike(it, at) } } }
        else Column(Modifier.fillMaxWidth().weight(1f).plate(shape, false, false).padding(5.dp)) { Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEachIndexed { q, r -> BeatRow(r, i.key, v, wide, if (wide) 0 else page, if (wide) 2 else 1, pen, { step }, frame, { hear(r, i.key); picking = q }, { x -> row(q, "r$q") { it.copy(v = snap(x)) } }) { s -> row(q, "s$q") { s(it) } } }
            if (rows.isEmpty()) Text("Nothing plays here. Add a sound.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(10.dp)) } }

        if (rows != null) { val m = Modifier.fillMaxHeight(); val bar = Modifier.fillMaxWidth().height(44.dp).plate(shape, false, false).padding(5.dp)
            @Composable fun first() { Opt(if (tapping) "Done tapping" else "Tap it in", tapping, v, m) { tap(!tapping) }; Opt("Loop it", looped, WHITE, m) { if (looped) Dj.unloop(c) else around() } }
            @Composable fun more() { Opt("Add a sound", false, v, m) { picking = -1 }; Opt("Bar 2 like bar 1", false, v, m) { strokes { DjBeats.again(it) } }; Opt("Clear", false, C.Limit, m) { strokes { DjBeats.wipe(it) } } }
            @Composable fun pens() = pencils.forEach { (ch, n) -> Opt(n, pen == ch, v, m) { pen = ch } }
            if (wide) Row(bar.horizontalScroll(rememberScrollState()), gap, mid) { first(); if (!tapping) { Box(Modifier.width(8.dp)); pens(); Box(Modifier.width(8.dp)) }; more() }
            else { if (!tapping) Row(bar, gap, mid) { pens(); Box(Modifier.weight(1f)); for (b in 0..1) Opt("Bar ${b + 1}", page == b, WHITE, m) { page = b } }; Row(bar.horizontalScroll(rememberScrollState()), gap, mid) { first(); more() } } }
    }
    if (picking > -2 && rows != null) Sounds(rows.getOrNull(picking), v, { picking = -2 }, { val q = picking; picking = -2; strokes { x -> x.filterIndexed { n, _ -> n != q } } }) { s -> val q = picking; picking = -2; if (q < 0) strokes { it + freshRow(s) } else row(q) { it.copy(s = s) } }
    if (naming) Naming("Name of the beat", name, v, { naming = false }) { n -> naming = false; if (rows != null) set { DjBeats.named(it, i.key, n) } else hint = "This one keeps its name" }
}

/** A sound that was just added, without strokes. */
internal fun freshRow(s: String) = if (s == "808" || s == "fb") DjRow(s, 0.45f, kind = DjRow.BASS, two = true) else DjRow(s, if (DjTrack.of(s) == DjTrack.HATS || DjTrack.of(s) == DjTrack.PERC) 0.2f else 0.5f, "................")

/** One sound of a beat: its name, how loud, and its strokes. */
@Composable
internal fun BeatRow(r: DjRow, key: Int, c: Color, wide: Boolean, from: Int, bars: Int, pen: Char, step: () -> Float, frame: State<Long>, onName: () -> Unit, onVolume: (Float) -> Unit, set: ((DjRow) -> DjRow) -> Unit) = Row(Modifier.fillMaxWidth().height(if (r.kind == DjRow.BASS) 128.dp else 38.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    Row(Modifier.width(if (wide) 190.dp else 116.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (wide) 88.dp else 58.dp).height(34.dp).rubber(false, c, RoundedCornerShape(7.dp), 7.dp).clickable(onClick = onName).padding(horizontal = 5.dp).semantics { contentDescription = "${rowName(r)}: hear it or change the sound" }, contentAlignment = Alignment.CenterStart) { Text(rowName(r), style = body(11.sp, FontWeight.Bold), maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis, lineHeight = 12.sp) }
        Slide(r.v, c, "Volume of ${rowName(r)}", Modifier.weight(1f).height(36.dp), onVolume)
    }
    val m = Modifier.weight(1f).fillMaxHeight()
    when (r.kind) { DjRow.HIT -> Steps(r, c, from, bars, pen, step, frame, m, set); DjRow.BASS -> Roll(r, c, from, bars, key < 0 || key >= 12, step, frame, m, set); else -> Chords(r, c, from, bars, step, frame, m, set) }
}

/** The parts of the song: lit where the beat plays, a tap changes that. */
@Composable
private fun Where(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, on: Set<Int>, hint: String, set: (Set<Int>) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val bar by remember(c, i) { derivedStateOf { frame.value; floor((Dj.engine.decks[c].beat - i.bar) / 4).toInt() } }; val all = remember(sheet) { sheet.parts.flatMap { it.first.from until it.first.to }.toSet() }; val every = all.isNotEmpty() && on.containsAll(all); val v = LIME
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Opt("Whole song", every, v, Modifier.fillMaxHeight()) { set(if (every) emptySet() else all) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) { val room = maxWidth; val total = max(1, sheet.parts.sumOf { it.first.to - it.first.from }); val s = RoundedCornerShape(7.dp)
            Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) { sheet.parts.forEach { (p, _, _) -> val bars = (p.from until p.to).toSet(); val n = bars.count { it in on }; val lit = n > 0 && n == bars.size; val here = bar in bars; val ink = if (lit) INK else C.TextHi; val at = mmss(i.secAt(i.bar + p.from * 4.0))
                Box(Modifier.width(maxOf(50.dp, room * (bars.size / total.toFloat()) - 3.dp)).fillMaxHeight().rubber(lit, v, s, 7.dp).clickable { set(if (lit) on - bars else on + bars) }.semantics { contentDescription = "${DjSection.names[p.part]} at $at${if (lit) ", plays here" else if (n > 0) ", plays in some of it" else ""}" }) {
                    // Only some bars of this part.
                    if (n > 0 && !lit) Canvas(Modifier.fillMaxSize()) { val w = size.width / bars.size; bars.forEachIndexed { q, b -> if (b in on) drawRect(v, Offset(q * w, size.height - 5.dp.toPx()), Size(w + 1, 5.dp.toPx())) } }
                    if (here) Canvas(Modifier.fillMaxSize()) { drawRoundRect(if (lit) INK else Color.White, Offset(size.width * 0.25f, 2.5.dp.toPx()), Size(size.width * 0.5f, 2.dp.toPx()), CornerRadius(2f)) }
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) { Text(DjSection.names[p.part], style = body(11.sp, FontWeight.Bold, ink), maxLines = 1, lineHeight = 13.sp); Text(at, style = mono(9.5.sp, FontWeight.Medium, if (lit) INK else C.TextMid), maxLines = 1, lineHeight = 12.sp) } } } } }
    }
    if (hint.isNotEmpty()) Text(hint, style = body(12.sp, FontWeight.Bold, C.WarnText), modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

/** Pads for the fingers: each one sounds at once, and is written down where the song is. */
@Composable
private fun Fingers(rows: List<DjRow>, key: Int, step: () -> Float, frame: State<Long>, wide: Boolean, modifier: Modifier, hit: (Int) -> Unit) {
    val shape = RoundedCornerShape(12.dp); val now by rememberUpdatedState(hit); val lines by rememberUpdatedState(rows); val n = rows.size; val cols = if (wide) (if (n <= 6) max(1, n) else (n + 1) / 2) else (if (n <= 4) 2 else 3)
    Column(modifier.plate(shape, false, false).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (n == 0) { Text("Add a sound first.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(10.dp)); return@Column }
        // Both bars of what is there already, one thin line for each sound.
        Canvas(Modifier.fillMaxWidth().height(if (wide) 46.dp else 64.dp).screen(RoundedCornerShape(8.dp))) { frame.value; val h = size.height / n; val s = step()
            for (q in 0..8) drawLine(Color.White.copy(alpha = if (q % 4 == 0) 0.4f else 0.12f), Offset(size.width * q / 8, 0f), Offset(size.width * q / 8, size.height), 1f)
            lines.forEachIndexed { k, r -> val lit = LIME; if (r.kind == DjRow.HIT) { if (r.p.isNotEmpty()) for (q in 0 until r.div * 8) if (r.p[q % r.p.length] != '.') drawRoundRect(lit, Offset(size.width * q / (r.div * 8) + 1, k * h + 1.5f), Size(max(4f, size.width / (r.div * 8) - 3), h - 3), CornerRadius(3f)) }
                else { val a = r.notes; (if (r.two || a.any { it[0] >= 16 }) a else a + a.map { listOf(it[0] + 16) + it.drop(1) }).forEach { drawRoundRect(lit, Offset(size.width * it[0] / 32 + 1, k * h + 1.5f), Size((if (r.kind == DjRow.BASS) it[2] else 1) * size.width / 32 - 3, h - 3), CornerRadius(3f)) } } }
            if (s >= 0) drawLine(Color.White, Offset(size.width * s / 32, 0f), Offset(size.width * s / 32, size.height), 2.dp.toPx()) }
        rows.indices.chunked(cols).forEach { l -> Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { l.forEach { k -> var down by remember(k) { mutableStateOf(false) }; val s = RoundedCornerShape(12.dp); val r = rows[k]
            Box(Modifier.weight(1f).fillMaxHeight().rubber(down, LIME, s, 12.dp).pointerInput(k, key) { awaitEachGesture { awaitFirstDown().consume(); down = true; lines.getOrNull(k)?.let { hear(it, key) }; now(k); waitForUpOrCancellation(); down = false } }.semantics { contentDescription = "Pad ${rowName(r)}" }, contentAlignment = Alignment.Center) { Text(rowName(r), style = body(13.sp, FontWeight.Bold, if (down) INK else C.TextHi), textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(4.dp)) } }
            repeat(cols - l.size) { Box(Modifier.weight(1f)) } } }
    }
}

@Composable
internal fun Naming(title: String, was: String, c: Color, close: () -> Unit, take: (String) -> Unit) { var t by remember { mutableStateOf(was) }; val done = { if (t.isNotBlank()) take(t.trim().take(28)) else close() }
    Board(title, close, { Opt("Save", t.isNotBlank(), c, Modifier.height(36.dp).width(64.dp)) { done() } }) {
        Row(Modifier.fillMaxWidth().height(48.dp).recessed().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { BasicTextField(t, { t = it.take(28) }, singleLine = true, textStyle = body(15.sp), cursorBrush = SolidColor(c), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }), modifier = Modifier.weight(1f)); if (t.isNotEmpty()) PlainIconButton(I.Close, "Empty the name", { t = "" }, C.TextMid, 36.dp, 13.dp) } }
}
