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
import androidx.compose.foundation.layout.FlowRow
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

private val INK = Color(0xFF07080D)
private val LANE = Color(0xFFE3F04A)
private val WHITE = Color(0xFFF2F4FA)

/** A sound of the kit in words. */
internal fun soundName(s: String): String { val n = s.takeLastWhile { it.isDigit() }; return when (s.dropLast(n.length)) {
    "k", "s", "c", "h", "o" -> NAMES[s] ?: s; "rim" -> "Rim $n".trim(); "snap" -> "Snap $n".trim(); "crash" -> "Crash $n".trim(); "fb" -> "Bass guitar"; "ep" -> "E-piano"; "pl" -> "Pluck"; "vb" -> "Vibes"
    "congahigh" -> "Conga high"; "congalow" -> "Conga low"; "tomhigh" -> "Tom high"; "tommid" -> "Tom mid"; "tomlow" -> "Tom low"; "rev" -> "Reverse"; "" -> "808 bass"
    else -> if (s.startsWith("t_")) "Tabla " + s.drop(2) else s.replaceFirstChar { it.uppercase() } } }

private val NAMES: Map<String, String> = buildMap {
    fun all(p: String, from: Int, vararg l: String) { l.forEachIndexed { k, n -> put("$p${from + k}", n) } }
    all("k", 1, "Kick, punchy", "Kick, deep", "Kick, short", "Kick, distorted", "Kick, round", "Kick, clicky", "Kick, boom bap", "Kick, trap", "Kick, soft", "Kick, big", "Hard kick 1", "Hard kick 2", "Hard kick 3", "Hard kick 4", "Punch kick 1", "Punch kick 2", "Punch kick 3", "Punch kick 4", "Knock kick 1", "Knock kick 2", "Knock kick 3", "Boom kick 1", "Boom kick 2", "Lo-fi kick 1", "Lo-fi kick 2", "Sub kick")
    all("s", 1, "Snare, tight", "Snare, fat", "Snare, crack", "Snare, roomy", "Snare, trap", "Snare, lo-fi", "Snare, rim", "Snare, big", "Snare, reverb", "Snare, snappy", "Crack snare 1", "Crack snare 2", "Crack snare 3", "Crack snare 4", "Fat snare 1", "Fat snare 2", "Fat snare 3", "Fat snare 4", "Lo-fi snare 1", "Lo-fi snare 2", "Lo-fi snare 3", "Gated snare 1", "Gated snare 2", "Stacked snare 1", "Stacked snare 2", "Tight snare 1", "Tight snare 2", "Tight snare 3")
    all("c", 1, "Clap, classic", "Clap, tight", "Clap, wide", "Clap, reverb", "Clap, low", "Clap, snap", "Tight clap 1", "Tight clap 2", "Tight clap 3", "Tight clap 4", "Wide clap 1", "Wide clap 2", "Wide clap 3")
    all("h", 1, "Hat, tight", "Hat, closed", "Hat, loose", "Hat, tick", "Hat, dark", "Hat, bright", "Hat, noisy", "Hat, trap", "Crisp hat 1", "Crisp hat 2", "Crisp hat 3", "Crisp hat 4", "Crisp hat 5", "Crisp hat 6")
    all("o", 1, "Open hat", "Open hat, long", "Open hat, short", "Open hat, dark", "Open hat, bright", "Crisp open 1", "Crisp open 2", "Crisp open 3", "Crisp open 4", "Crisp open 5")
}

/** The steps of a remix, in the order they are made. */
internal const val ARRANGE = 0; internal const val BEAT = 1; internal const val SYNC = 2; internal const val VOCALS = 3; internal const val PIECES = 4
private val STEPS = listOf(VOCALS to "Vocals", PIECES to "Pieces", BEAT to "Beat", ARRANGE to "Arrange")

/** What the timeline shows: the parts, and every stroke of every track. */
internal class Sheet(val parts: List<Triple<DjSection, DjGenre, Boolean>>, val hits: List<FloatArray>)

/**
 * The remix studio: the song and everything that is played new as tracks under each other, and the beat of every part step by step.
 */
@Composable
internal fun StudioScreen(frame: State<Long>) {
    if (!Dj.atWork) return
    val close = { DjBoard.leave(); Dj.atWork = false }; BackHandler(onBack = close)
    val c = Dj.current(); val i by remember(c) { derivedStateOf { frame.value; Dj.engine.decks[c].info } }; val info = i; val st = Dj.desk; val remix = Dj.remix; val song = Dj.tracks[c]?.id
    /** The step that is open, in the order a remix is made. A song that nothing was done to begins with the first one. */
    var tab by remember(song, Dj.sinceWork) { mutableIntStateOf(if (Dj.studio.touched) ARRANGE else VOCALS) }; var carry by remember(song) { mutableStateOf<DjCut?>(null) }; var soloed by remember(song) { mutableIntStateOf(-1) }; var chosen by remember(Dj.tracks[c]?.id) { mutableIntStateOf(-1) }; var adding by remember { mutableStateOf(false) }; var rack by remember(Dj.tracks[c]?.id) { mutableStateOf<RackOf?>(null) }; var kit by remember { mutableStateOf<String?>(null) }; var styles by remember { mutableStateOf(false) }
    /** The added beat that is open, whether fingers play it, and the panel for a new one: 1 = new, 2 = in place of the open one. */
    var beat by remember(Dj.tracks[c]?.id) { mutableIntStateOf(-1) }; var tapping by remember(Dj.tracks[c]?.id) { mutableStateOf(false) }; var fresh by remember { mutableIntStateOf(0) }; LaunchedEffect(Unit) { DjMine.load() }
    var pick by remember(song) { mutableStateOf<Pick?>(null) }; var selecting by remember { mutableStateOf(false) }; var ofPart by remember(song) { mutableStateOf(false) }; var view by remember(song) { mutableStateOf<TimeView?>(null) }
    /** Chooses a stretch. A loop that was around the last one moves along. */
    fun choose(p: Pick?) { val was = pick; val x = info; val d = Dj.engine.decks[c]; pick = p; selecting = false; ofPart = false; if (p != null) chosen = -1
        if (p != null && was != null && x != null && d.loopOn && abs(d.loopIn - x.secAt(x.bar + was.a.toDouble())) < 0.02 && abs(d.loopOut - x.secAt(x.bar + was.z.toDouble())) < 0.02) Dj.loop(c, x.bar + p.a.toDouble(), x.bar + p.z.toDouble()) }
    val sheet by produceState<Sheet?>(null, info, remix, st.genre, st.racks, st.edits, st.fill to st.gap) {
        val x = info ?: return@produceState; val base = if (remix.isEmpty()) "own" else remix; val s = if (remix.isEmpty()) DjStudio() else st
        value = withContext(Dispatchers.Default) { val z = DjScore.write(x, 0, DjGenre.of(base), null, s, base == "own"); val l = List(DjTrack.N) { ArrayList<Float>() }; for (k in 0 until z.size) { val e = z.get(k)!!; l[e.track] += (e.beat - x.bar).toFloat() }; Sheet(DjScore.plan(x, DjGenre.of(base), s, base == "own"), l.map { it.toFloatArray() }) }
    }
    /** Where something new plays: in what is chosen, else in the part that is heard. */
    fun bars(): Set<Int> { val p = pick; if (p != null) return (Math.floorDiv(p.a, 4) until -Math.floorDiv(-p.z, 4)).toSet(); val l = sheet?.parts.orEmpty(); val b = info?.let { floor((Dj.engine.decks[c].beat - it.bar) / 4).toInt() } ?: 0; return (l.firstOrNull { b >= it.first.from && b < it.first.to } ?: l.firstOrNull())?.let { (it.first.from until it.first.to).toSet() }.orEmpty() }
    fun edit(k: Int) { beat = k; tapping = false; tab = BEAT }
    /** To hear one track alone while it is cleaned or cut; that ends with the step. */
    fun alone(t: Int) { val on = Dj.studio.solo == setOf(t); soloed = if (on) -1 else t; Dj.change { it.copy(solo = if (on) emptySet() else setOf(t)) } }
    LaunchedEffect(tab) { if (tab != VOCALS && tab != PIECES && Dj.studio.solo.any { DjTrack.song(it) } && (soloed >= 0 || Dj.studio.solo == setOf(DjTrack.VOICE))) { soloed = -1; Dj.unloop(c); Dj.change { it.copy(solo = emptySet()) } }; if (tab != ARRANGE) carry = null }
    BackHandler(tapping || carry != null || tab == SYNC) { if (tapping) tapping = false else if (carry != null) carry = null else tab = ARRANGE }
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxSize().background(Color(0xFF08090B)).clickable(remember { MutableInteractionSource() }, null) {}) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().padding(6.dp)) {
            val wide = maxWidth > maxHeight
            @Composable fun steps(m: Modifier) = STEPS.forEachIndexed { n, (t, name) -> val on = tab == t || t == ARRANGE && tab == SYNC; Row(m.rubber(on, C.Violet, RoundedCornerShape(8.dp), 8.dp).clickable { tab = t }.padding(horizontal = 6.dp).semantics { contentDescription = "Step ${n + 1}: $name${if (on) ", open" else ""}" }, Arrangement.Center, Alignment.CenterVertically) { Text("${n + 1}", style = mono(13.sp, FontWeight.Bold, if (on) INK else lerpColor(C.Violet, Color.White, 0.35f))); Text(name, style = body(12.5.sp, FontWeight.Bold, if (on) INK else C.TextHi), maxLines = 1, modifier = Modifier.padding(start = 6.dp)) } }
            @Composable fun masters(m: Modifier, h: Dp) = Masters(m, h)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth().height(if (wide) 48.dp else 52.dp).plate(shape, true, false).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val on = Dj.playing[c] && !Dj.paused
                    RoundKey(40.dp, on, deckColor(c), if (on) "Pause" else "Play", { if (Dj.paused) Dj.resume() else Dj.play(c) }) { Ico(if (on) I.Pause else I.Play, it, 15.dp, filled = true) }
                    Column(Modifier.weight(1f)) { Text(Dj.tracks[c]?.title ?: "No song", style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(lateNote(st) ?: if (remix.isEmpty() && Dj.remixNote.isEmpty()) "The original. What you change is heard at once." else remixLine(frame), style = body(11.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (wide) { if (tab == ARRANGE) masters(Modifier.width(220.dp), 40.dp); steps(Modifier.width(92.dp).height(38.dp)) }
                    Box(Modifier.alpha(if (Dj.canUndo) 1f else 0.4f)) { Slab("Undo", false, C.Violet, "Undo the last change", Modifier.size(46.dp, 36.dp), lamp = false, small = true) { Dj.undo() } }
                    PlainIconButton(I.Close, "Close the studio", close, C.TextMid, 40.dp, 18.dp)
                }
                if (!wide) Row(Modifier.fillMaxWidth().height(42.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { steps(Modifier.weight(1f).fillMaxHeight()) }
                if (!wide && tab == ARRANGE) masters(Modifier.fillMaxWidth().plate(shape, false, false).padding(horizontal = 8.dp, vertical = 2.dp), 44.dp)
                PartsStrip(Modifier.fillMaxWidth())
                val x = info; val y = sheet
                if (x == null || !x.sure) Box(Modifier.fillMaxWidth().weight(1f).screen(shape), contentAlignment = Alignment.Center) { Text(if (Dj.tracks[c] == null) "Put a song on the deck first" else if (x == null) "Reading the song…" else "This song has no steady beat to build on", style = body(13.sp, color = C.TextMid)) }
                else if (y == null) Box(Modifier.fillMaxWidth().weight(1f).screen(shape))
                else if (tab == VOCALS) Rack(remember(song) { RackOf(DjTrack.VOICE, -1) }, frame, Modifier.fillMaxWidth().weight(1f), { m -> VoiceLine(c, x, frame, m) }) {}
                else if (tab == PIECES) PiecesStep(c, x, frame, wide, Modifier.fillMaxWidth().weight(1f), ::alone) { carry = it; choose(null); tab = ARRANGE }
                else if (tab == ARRANGE) {
                    val w = view ?: TimeView(wide).also { view = it }; val all = DjTrack.shown(Dj.four != null).toSet() + st.lanes.indices.map { DjEdits.LANE + it }
                    Tracks(c, x, y, frame, wide, w, pick, selecting, carry, { b -> carry?.let { q -> val end = w.bars * 4; Dj.change { DjPieces.place(it, q, b, end) }; val e = DjPieces.edit(q, DjPieces.shift(q, b, end)); carry = null; choose(Pick(setOf(q.t), e.a, e.z, true)) } }, Modifier.fillMaxWidth().weight(1f), { adding = true }, { fresh = 1 }, ::edit, { rack = it }, { kit = it }, { p -> if (chosen == p.from) { choose(null); chosen = -1 } else { choose(Pick(all, p.from * 4, p.to * 4)); chosen = p.from } }, ::choose)
                    val p = pick
                    if (p != null && !ofPart) EditBar(c, x, frame, p, w, wide, if (chosen >= 0) ({ ofPart = true }) else null, { rack = it }, ::edit, { q -> val k = chosen; choose(q); if (q == null) chosen = -1 else if (q.a == p.a && q.z == p.z) chosen = k })
                    else if (ofPart && chosen >= 0) Genres(i = x, sheet = y, wide = wide, chosen = chosen, back = { ofPart = false }) { edit(-1) }
                    else ArrangeBar(c, x, frame, w, wide, selecting, carry, { selecting = !selecting }, { carry = it; choose(null) }, { tab = it }, { a, z -> choose(Pick(all, a, z)) }, ::choose) }
                else if (tab == SYNC) SyncBoard(c, x, frame, wide, Modifier.fillMaxWidth().weight(1f))
                else Beats(c, x, y, frame, wide, chosen, beat, tapping, Modifier.fillMaxWidth().weight(1f), { beat = it; tapping = false }, { chosen = it }, { tapping = it }, { rack = it }, { fresh = 1 }, { styles = true }) { fresh = 2 }
            }
        }
        rack?.let { r -> Rack(r, frame) { rack = null } }
        kit?.let { r -> KitPicker(r) { kit = null } }
        if (styles) StylePicker(info, { kit = "k" }) { styles = false }
        if (adding) AddTrack(::bars, { fresh = 1 }) { adding = false }
        if (fresh > 0) NewBeat(frame, fresh == 2, { fresh = 0 }) { l, tap -> val swap = fresh == 2; fresh = 0; val n = Dj.desk.lanes.size
            if (swap) { val own = beatLanes(Dj.desk); val k = if (beat in own) beat else own.firstOrNull() ?: return@NewBeat; Dj.change { s -> s.copy(lanes = s.lanes.mapIndexed { q, z -> if (q == k) z.copy(loop = l.loop, pad = l.pad) else z }) }; beat = k }
            else if (n >= DjStudio.LANES) Dj.takeNote = "A song has room for ${DjStudio.LANES} added tracks. Remove one first." else { val on = bars(); Dj.change { it.copy(lanes = it.lanes + l.copy(on = on)) }; choose(null); edit(n); tapping = tap } }
        Recording(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
    }
}

/** Why a copy is not heard yet. */
private fun lateNote(s: DjStudio) = if (Dj.four == null && Dj.remix.isNotEmpty() && s.edits.any { !it.mute && it.t < DjTrack.N && DjTrack.song(it.t) && it.src != it.a }) (if (!DjFour.able) "Copies of the song's own tracks need a phone with 8 GB of memory" else if (!DjFour.ready) "Get the vocal cleaner to hear copies of the song's own tracks" else "Copies of the song's own tracks are heard once its vocals are cleaned") else null

/** The two big sliders: how loud the song is, and how loud what is played new. */
@Composable
internal fun Masters(modifier: Modifier, h: Dp) {
    val st = Dj.desk; val c = Dj.current()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("Song", style = body(12.sp, FontWeight.Bold, deckText(c))); Slide(st.song, deckColor(c), "Volume of the song", Modifier.weight(1f).height(h)) { v -> Dj.change("song") { it.copy(song = snap(v)) } }
        Text("Remix", style = body(12.sp, FontWeight.Bold, lerpColor(C.Violet, Color.White, 0.4f))); Slide(st.remix, C.Violet, "Volume of the remix", Modifier.weight(1f).height(h)) { v -> Dj.change("remix") { it.copy(remix = snap(v)) } }
    }
}
/** A slider rests a little where the sound is as it was. */
internal fun snap(v: Float) = if (abs(v - DjStudio.EVEN) < 0.03f) DjStudio.EVEN else if (v < 0.02f) 0f else v

internal fun <T> Set<T>.flip(x: T) = if (x in this) this - x else this + x

// ---- pieces of the timeline ----

/** Words in a drawing, cut off at [w]. */
internal fun DrawScope.say(m: TextMeasurer, s: String, x: Float, y: Float, size: Int, c: Color, w: Float) { if (w < 10) return; val l = m.measure(s, body(size.sp, FontWeight.Bold, c), TextOverflow.Ellipsis, maxLines = 1, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w.toInt())); drawText(l, topLeft = Offset(x, y)) }

/** The left end of a track: its name, silent, alone, and its volume. */
@Composable
internal fun Head(name: String, c: Color, v: Float, mute: Boolean, solo: Boolean, wide: Boolean, modifier: Modifier, remove: (() -> Unit)?, fx: List<DjFx>, onFx: () -> Unit, onName: (() -> Unit)?, onMute: () -> Unit, onSolo: () -> Unit, onVolume: (Float) -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    @Composable fun key(t: String, on: Boolean, col: Color, desc: String, tap: () -> Unit) = Box(Modifier.size(28.dp, 26.dp).rubber(on, col, shape, 6.dp).clickable(onClick = tap).semantics { contentDescription = "$name $desc${if (on) ", on" else ""}" }, contentAlignment = Alignment.Center) { Text(t, style = body(12.sp, FontWeight.Bold, if (on) INK else C.TextHi)) }
    @Composable fun label(m: Modifier) = Row(m, verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(3.dp, 20.dp).background(c, RoundedCornerShape(2.dp)))
        if (onName != null) Row(Modifier.padding(start = 3.dp).weight(1f).height(28.dp).rubber(false, c, shape, 6.dp).clickable(onClick = onName).padding(start = 5.dp, end = 3.dp).semantics { contentDescription = "$name: choose its sound" }, verticalAlignment = Alignment.CenterVertically) { Text(name, style = body(11.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Canvas(Modifier.size(7.dp, 5.dp)) { val p = androidx.compose.ui.graphics.Path(); p.moveTo(0f, 0f); p.lineTo(size.width, 0f); p.lineTo(size.width / 2, size.height); p.close(); drawPath(p, C.TextMid) } }
        else Text(name, style = body(11.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 5.dp).weight(1f)); if (remove != null) PlainIconButton(I.Close, "Remove $name", remove, C.TextMid, 26.dp, 12.dp) }
    if (wide) Row(modifier.padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { label(Modifier.width(88.dp)); key("FX", fx.any { it.on }, C.Violet, "plugins", onFx); key("M", mute, C.Limit, "silent", onMute); key("S", solo, Color(0xFFF2F4FA), "alone", onSolo); Slide(v, c, "Volume of $name", Modifier.weight(1f).fillMaxHeight(), onVolume) }
    else Column(modifier.padding(vertical = 1.dp)) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { label(Modifier.weight(1f)); key("M", mute, C.Limit, "silent", onMute); key("S", solo, Color(0xFFF2F4FA), "alone", onSolo) }; Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) { key("FX", fx.any { it.on }, C.Violet, "plugins", onFx); Slide(v, c, "Volume of $name", Modifier.weight(1f).fillMaxHeight(), onVolume) } }
}

/** What the chosen part is played as. */
@Composable
private fun Genres(i: DjInfo, sheet: Sheet, wide: Boolean, chosen: Int, back: () -> Unit, edit: () -> Unit) {
    val p = sheet.parts.firstOrNull { it.first.from == chosen } ?: return; val l = remember(i) { DjGenre.fitting(i) }; val v = C.Violet
    Bar(wide, false, { w -> Slab("Back", false, v, "Back to editing", Modifier.width(56.dp).fillMaxHeight(), lamp = false, small = true) { back() }; if (!w) Spacer(Modifier.weight(1f)) }, {
        Text("${DjSection.names[p.first.part]} at ${mmss(i.secAt(i.bar + p.first.from * 4.0))} as", style = body(12.sp, FontWeight.Bold), maxLines = 1)
        Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Opt("Original", p.third, v, Modifier.fillMaxHeight()) { Dj.partAs(chosen, "") }; Opt(DjGenre.mine.name, !p.third && p.second === DjGenre.mine, v, Modifier.fillMaxHeight()) { Dj.partAs(chosen, DjGenre.mine.id) }; l.forEach { g -> Opt(g.name, !p.third && p.second === g, v, Modifier.fillMaxHeight()) { Dj.partAs(chosen, g.id) } } }
    }) { if (!p.third) Slab("Change its beat", false, v, "Change the beat of this part step by step", Modifier.width(104.dp).fillMaxHeight(), lamp = false, small = true) { edit() } }
}

/** Under the timeline while nothing is chosen: the pieces that wait to be placed, and what helps to look around. */
@Composable
private fun ArrangeBar(c: Int, i: DjInfo, frame: State<Long>, view: TimeView, wide: Boolean, selecting: Boolean, carry: DjCut?, select: () -> Unit, take: (DjCut?) -> Unit, go: (Int) -> Unit, range: (Int, Int) -> Unit, onPick: (Pick?) -> Unit) {
    val st = Dj.desk; val end = view.bars * 4; val h = Modifier.fillMaxHeight()
    Bar(wide, carry != null, { w ->
        if (carry != null) { Text("Tap the bar where “${carry.name}” comes in", style = body(12.5.sp, FontWeight.Bold, lerpColor(PIECE, Color.White, 0.45f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (w) Modifier.padding(start = 6.dp) else Modifier.weight(1f).padding(start = 6.dp)); PlainIconButton(I.Close, "Don't place it", { take(null) }, C.TextMid, 34.dp, 13.dp); return@Bar }
        Opt(if (selecting) "Drag over the tracks" else "Select", selecting, WHITE, h) { select() }
        // Where the playhead is, by bars.
        val head by remember(c, i) { derivedStateOf { frame.value; ((Dj.engine.decks[c].beat - i.bar) / 4).roundToInt().coerceAtLeast(0) * 4 } }
        Dj.clip?.let { l -> if (head < end) Opt("Paste at ${mmss(i.secAt(i.bar + head.toDouble()))}", true, C.Violet, h) { val at = head; Dj.change { DjEdits.paste(it, l, at, end) }; onPick(Pick((l.l.map { e -> if (e.take == 0L) e.t else DjEdits.LANE + Dj.studio.lanes.indexOfFirst { it.take?.id == e.take } } + l.bars.keys).filter { it >= 0 && it != DjEdits.LANE - 1 }.toSet(), at, min(end, at + l.long)).let { it.copy(block = it.rows.size == 1) }) }; PlainIconButton(I.Close, "Forget what was copied", { Dj.clip = null }, C.TextMid, 30.dp, 12.dp) }
        val loop by remember(c, i) { derivedStateOf { frame.value; val d = Dj.engine.decks[c]; if (d.loopOn) (i.beatAt(d.loopIn) - i.bar).roundToInt() to (i.beatAt(d.loopOut) - i.bar).roundToInt() else null } }
        loop?.let { (a, z) -> Opt(if (w) "Loop ${mmss(i.secAt(i.bar + a.toDouble()))} – ${mmss(i.secAt(i.bar + z.toDouble()))}" else "Loop", false, WHITE, h) { range(a.coerceAtLeast(0), z.coerceIn(a + 1, end)) }; PlainIconButton(I.Close, "End the loop", { Dj.unloop(c) }, C.TextMid, 30.dp, 12.dp) }
        if (!w) Spacer(Modifier.weight(1f))
    }, {
        Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (st.cuts.isEmpty()) Opt("Cut pieces of the vocals first", false, PIECE, h) { go(PIECES) } else { Text("Place", style = body(12.sp, FontWeight.Bold)); st.cuts.forEach { p -> Opt(p.name, carry?.id == p.id, PIECE, h) { take(if (carry?.id == p.id) null else p) } } }
            if (DjPieces.any(st)) { val only = DjPieces.alone(st, end); Opt("Rest of the vocals ${if (only) "off" else "on"}", !only, deckColor(c), h) { Dj.change { if (only) DjPieces.all(it) else DjPieces.only(it, end) } } }
        }
    }) {
        Slab("Timing", false, C.Violet, "Line the beats up with the song", Modifier.width(58.dp).fillMaxHeight(), lamp = false, small = true) { go(SYNC) }
        val at by remember(c, i) { derivedStateOf { frame.value; floor((Dj.engine.decks[c].beat - i.bar) / 4).toFloat() * 4 } }; Zoom(view, at)
    }
}

// ---- the beat, step by step ----

internal val pencils = listOf('x' to "Hard", '5' to "Soft", 'r' to "Double", 't' to "Triple")

/** The beat of the genre in one part of the song. */
@Composable
internal fun BeatMaker(c: Int, i: DjInfo, sheet: Sheet, frame: State<Long>, wide: Boolean, p: Triple<DjSection, DjGenre, Boolean>, modifier: Modifier) {
    val v = C.Violet; val shape = RoundedCornerShape(12.dp); val g = p.second; val part = DjScore.kind(g, p.first.part); val key = DjStudio.key(g.id, part); val st = Dj.studio
    val rows = remember(g, part, st.racks, i) { DjScore.rack(g, part, i.key, st) }; var pen by remember { mutableStateOf('x') }; var page by remember { mutableIntStateOf(0) }; var picking by remember(key) { mutableIntStateOf(-2) }
    fun set(of: String = "", f: (List<DjRow>) -> List<DjRow>) = Dj.change(of) { s -> s.copy(racks = s.racks + (key to f(DjScore.rack(g, part, i.key, s)))) }
    fun row(k: Int, of: String = "", f: (DjRow) -> DjRow) = set(of) { l -> l.mapIndexed { q, r -> if (q == k) f(r) else r } }
    // Where the beat stands now, in steps of the pattern.
    val step by remember(c, i, sheet, p, part) { derivedStateOf { frame.value; val b = Dj.engine.decks[c].beat; val z = sheet.parts.firstOrNull { val q = (b - i.bar) / 4; q >= it.first.from && q < it.first.to }; if (z == null || z.third || z.second !== g || DjScore.kind(g, z.first.part) != part) -1f else ((b - i.bar - z.first.from * 4) * g.fit(i.bpm).per * 4).mod(32.0).toFloat() } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.fillMaxWidth().weight(1f).plate(shape, false, false).padding(5.dp)) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                rows.forEachIndexed { k, r -> BeatRow(r, i.key, v, wide, if (wide) 0 else page, if (wide) 2 else 1, pen, { step }, frame, { hear(r, i.key); picking = k }, { x -> row(k, "r$k") { it.copy(v = snap(x)) } }) { s -> row(k, "s$k") { s(it) } } }
                if (rows.isEmpty()) Text("Nothing plays here. Add a sound.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(10.dp))
            }
        }
        Row(Modifier.fillMaxWidth().height(44.dp).plate(shape, false, false).padding(5.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pencils.forEach { (ch, name) -> Opt(name, pen == ch, v, Modifier.fillMaxHeight()) { pen = ch } }
            if (!wide) for (b in 0..1) Opt("Bar ${b + 1}", page == b, Color(0xFFF2F4FA), Modifier.fillMaxHeight()) { page = b }
            Slab("Add a sound", false, v, "Add a sound to this beat", Modifier.width(92.dp).fillMaxHeight(), lamp = false, small = true) { picking = -1 }
            Slab("Play this part", false, v, "Go to the beginning of this part", Modifier.width(96.dp).fillMaxHeight(), lamp = false, small = true) { Dj.seek(c, i.secAt(i.bar + p.first.from * 4.0).coerceAtLeast(0.0)); if (!Dj.playing[c]) Dj.play(c) }
            if (key in st.racks) Slab(if (g === DjGenre.mine) "Empty it" else "Back to the ${g.name} beat", false, v, "Undo every change of this beat", Modifier.width(150.dp).fillMaxHeight(), lamp = false, small = true) { Dj.change { it.copy(racks = it.racks - key) } }
        }
    }
    if (picking > -2) Sounds(rows.getOrNull(picking), v, { picking = -2 }, { val k = picking; picking = -2; set { l -> l.filterIndexed { q, _ -> q != k } } }) { s -> val k = picking; picking = -2; if (k < 0) set { it + freshRow(s) } else row(k) { it.copy(s = s) } }
}
internal fun rowName(r: DjRow) = if (r.kind == DjRow.BASS && r.s == "808") "808 bass" else soundName(r.s)

/** Lines behind the steps and the light that runs over them. */
private fun DrawScope.grid(n: Int, beat: Int) { val w = size.width / n; for (b in 0..n / beat) if (b % 2 == 1) drawRect(Color.White.copy(alpha = 0.035f), Offset(b * beat * w, 0f), Size(beat * w, size.height)) }

/** The strokes of one sound: a tap puts one or takes it away, a finger that goes on draws more of the same. */
@Composable
internal fun Steps(r: DjRow, c: Color, from: Int, bars: Int, pen: Char, step: () -> Float, frame: State<Long>, modifier: Modifier, set: ((DjRow) -> DjRow) -> Unit) {
    val now by rememberUpdatedState(r); val put by rememberUpdatedState(set); val ink by rememberUpdatedState(pen); val bar = r.div * 4; val n = bar * bars; val first = from * bar
    Canvas(modifier.pointerInput(n, first) {
        awaitEachGesture {
            val d = awaitFirstDown(); val was = now.p.let { p -> val q = first + (d.position.x / size.width * n).toInt().coerceIn(0, n - 1); if (p.isEmpty()) '.' else p[q % p.length] }; val to = if (was == ink) '.' else ink; var last = -1; var moved = false
            fun at(x: Float) { val q = first + (x / size.width * n).toInt().coerceIn(0, n - 1); if (q == last) return; last = q; put { z -> val full = String(CharArray(bar * 2) { if (z.p.isEmpty()) '.' else z.p[it % z.p.length] }); z.copy(p = full.replaceRange(q, q + 1, to.toString())) } }
            while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; val m = e.position - d.position
                // A finger that goes up or down moves the list instead.
                if (!moved && abs(m.y) > 10.dp.toPx() && abs(m.y) > abs(m.x)) return@awaitEachGesture
                if (abs(m.x) > 8.dp.toPx()) { if (!moved) { moved = true; at(d.position.x) }; e.consume(); at(e.position.x) }
                if (!e.pressed) { if (!moved && !e.isConsumed) at(d.position.x); break } }
        }
    }.semantics { contentDescription = "Steps of ${rowName(r)}" }) {
        frame.value; val w = size.width / n; val h = size.height; val g = 1.5.dp.toPx(); grid(n, r.div); val s = step(); val run = if (s < 0) -1 else (s * r.div / 4).toInt()
        for (k in 0 until n) { val q = first + k; val ch = if (r.p.isEmpty()) '.' else r.p[q % r.p.length]; val here = run == q; val x = k * w + g; val ww = w - 2 * g; val rr = CornerRadius(3.dp.toPx())
            if (ch == '.') { drawRoundRect(Color(if (k / r.div % 2 == 0) 0xFF2A2D37 else 0xFF1D1F27), Offset(x, 3f), Size(ww, h - 6), rr); drawLine(Color.Black.copy(alpha = 0.6f), Offset(x + 2, 4f), Offset(x + ww - 2, 4f), 2f); if (here) drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(x, 3f), Size(ww, h - 6), rr); continue }
            val f = when (ch) { 'x', 'r', 't' -> 1f; else -> (ch - '0') / 9f }; val hh = (h - 6) * (0.35f + 0.65f * f); drawRoundRect(Color(0xFF15161C), Offset(x, 3f), Size(ww, h - 6), rr)
            drawRoundRect(Brush.verticalGradient(listOf(lerpColor(c, Color.White, if (here) 0.8f else 0.4f), lerpColor(c, Color.Black, if (here) 0f else 0.25f)), h - 3 - hh, h - 3), Offset(x, h - 3 - hh), Size(ww, hh), rr)
            val m = when (ch) { 'r' -> 2; 't' -> 3; else -> 1 }; for (j in 1 until m) drawLine(INK, Offset(x + ww * j / m, h - 3 - hh), Offset(x + ww * j / m, h - 3), 1.5.dp.toPx()) }
    }
}

/** The bass as notes: a tap on an empty place puts one, pulling it on makes it longer, a tap on a note takes it away. */
@Composable
internal fun Roll(r: DjRow, c: Color, from: Int, bars: Int, minor: Boolean, step: () -> Float, frame: State<Long>, modifier: Modifier, set: ((DjRow) -> DjRow) -> Unit) {
    val now by rememberUpdatedState(r); val put by rememberUpdatedState(set); val n = 16 * bars; val first = from * 16; val pitches = remember(r.notes, minor) { (listOf(-5, 0, if (minor) 3 else 4, 5, 7, if (minor) 10 else 9, 12) + r.notes.map { it[1] }).distinct().sortedDescending() }
    /** All notes of both bars, written out. */
    fun all(z: DjRow) = if (z.two || z.notes.any { it[0] >= 16 }) z.notes else z.notes + z.notes.map { listOf(it[0] + 16) + it.drop(1) }
    fun DjRow.with(l: List<List<Int>>) = copy(notes = l.sortedBy { it[0] }.let { s -> s.mapIndexed { k, v -> val next = s.getOrNull(k + 1)?.get(0) ?: 32; listOf(v[0], v[1], v[2].coerceIn(1, max(1, next - v[0]))) + v.drop(3) } }, two = true)
    Canvas(modifier.pointerInput(n, first, pitches) {
        awaitEachGesture {
            val d = awaitFirstDown(); fun col(x: Float): Int { return first + (x / size.width * n).toInt().coerceIn(0, n - 1) }; val q = col(d.position.x); val m = pitches[(d.position.y / size.height * pitches.size).toInt().coerceIn(0, pitches.size - 1)]
            val hit = all(now).firstOrNull { it[1] == m && q >= it[0] && q < it[0] + it[2] }; val start = hit?.get(0) ?: q; var moved = false; val base = all(now).filter { it[0] != start }; val kept = hit ?: listOf(q, m, 2)
            while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; val by = e.position - d.position
                if (!moved && abs(by.y) > 12.dp.toPx() && abs(by.y) > abs(by.x)) return@awaitEachGesture
                if (abs(by.x) > 8.dp.toPx()) moved = true; if (moved) { e.consume(); val len = (col(e.position.x) - start + 1).coerceAtLeast(1); put { it.with(base + listOf(listOf(start, kept[1], len) + kept.drop(3))) } }
                if (!e.pressed) { if (!moved && !e.isConsumed) put { it.with(if (hit != null) base else base + listOf(kept)) }; break } }
        }
    }.semantics { contentDescription = "Notes of the bass" }) {
        frame.value; val w = size.width / n; val h = size.height / pitches.size
        drawRoundRect(Color(0xFF101116), cornerRadius = CornerRadius(4.dp.toPx())); for ((k, m) in pitches.withIndex()) { if (m.mod(12) == 0) drawRect(c.copy(alpha = 0.13f), Offset(0f, k * h), Size(size.width, h)); drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, k * h), Offset(size.width, k * h), 1f) }
        for (k in 0..n) drawLine(Color.White.copy(alpha = if (k % 4 == 0) 0.22f else 0.06f), Offset(k * w, 0f), Offset(k * w, size.height), 1f)
        for (v in all(r)) { val x = (v[0] - first) * w; if (x < -w * 16 || x > size.width) continue; val y = pitches.indexOf(v[1]) * h; clipRect { drawRoundRect(Brush.verticalGradient(listOf(lerpColor(c, Color.White, 0.45f), lerpColor(c, Color.Black, 0.2f)), y, y + h), Offset(x + 1, y + 1.5f), Size(v[2] * w - 2, h - 3), CornerRadius(3.dp.toPx())); if (v.size > 3 && v[3] != 0) drawLine(INK, Offset(x + 3, y + h - 4), Offset(x + 3 + w, y + 4), 2.dp.toPx()) } }
        val s = step(); if (s >= 0) { val x = (s - first) * w; if (x in 0f..size.width) drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx()) }
    }
}

/** Where the chords are struck: a tap puts the one before again, or takes it away. */
@Composable
internal fun Chords(r: DjRow, c: Color, from: Int, bars: Int, step: () -> Float, frame: State<Long>, modifier: Modifier, set: ((DjRow) -> DjRow) -> Unit) {
    val put by rememberUpdatedState(set); val n = 16 * bars; val first = from * 16
    fun all(z: DjRow) = if (z.two || z.notes.any { it[0] >= 16 }) z.notes else z.notes + z.notes.map { listOf(it[0] + 16) + it.drop(1) }
    Canvas(modifier.pointerInput(n, first) { detectTapGestures { o -> val q = first + (o.x / size.width * n).toInt().coerceIn(0, n - 1); put { z -> val l = all(z); z.copy(two = true, notes = if (l.any { it[0] == q }) l.filter { it[0] != q } else (l + listOf(listOf(q) + (l.lastOrNull { it[0] < q } ?: l.firstOrNull())?.drop(1).orEmpty().ifEmpty { listOf(0, 3, 7) })).sortedBy { it[0] }) } } }.semantics { contentDescription = "Chords of ${rowName(r)}" }) {
        frame.value; val w = size.width / n; val h = size.height; val g = 1.5.dp.toPx(); grid(n, 4); val s = step().toInt(); val on = all(r).map { it[0] }.toSet()
        for (k in 0 until n) { val q = first + k; val lit = q in on; val x = k * w + g; val ww = w - 2 * g; val rr = CornerRadius(3.dp.toPx()); drawRoundRect(if (lit) lerpColor(c, Color.White, if (s == q) 0.7f else 0.2f) else Color(if (k / 4 % 2 == 0) 0xFF2A2D37 else 0xFF1D1F27), Offset(x, 3f), Size(ww, h - 6), rr); if (!lit && s == q) drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(x, 3f), Size(ww, h - 6), rr) }
    }
}

/** All sounds of the kit. A tap plays one; the key at the top takes it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun Sounds(was: DjRow?, v: Color, close: () -> Unit, remove: () -> Unit, take: (String) -> Unit) {
    BackHandler(onBack = close); var s by remember { mutableStateOf(was?.s ?: "") }; val shape = RoundedCornerShape(16.dp)
    val groups = remember(was) { val l = DjKit.names.groupBy { DjTrack.of(it) }; fun order(x: List<String>) = x.sortedWith(compareBy({ it.trimEnd { c -> c.isDigit() } }, { it.takeLastWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }))
        if (was != null && was.kind == DjRow.BASS) listOf("Bass" to listOf("808", "fb")) else if (was != null && was.kind == DjRow.KEYS) listOf("Keys" to listOf("ep", "pl", "vb")) else listOf(DjTrack.KICK, DjTrack.SNARE, DjTrack.HATS, DjTrack.PERC, DjTrack.FX).map { DjTrack.names[it] to order(l[it].orEmpty()) } + (if (was == null) listOf("Bass" to listOf("808", "fb")) else emptyList()) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).clickable(remember { MutableInteractionSource() }, null, onClick = close).systemBarsPadding().displayCutoutPadding().padding(14.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.94f).raised(shape).clickable(remember { MutableInteractionSource() }, null) {}.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (was == null) "Add a sound" else rowName(was), style = body(15.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (was != null) Slab("Remove", false, C.Limit, "Take ${rowName(was)} out of the beat", Modifier.size(72.dp, 36.dp), lamp = false, small = true) { remove() }
                if (s.isNotEmpty() && s != was?.s) Opt("Use ${if (s == "808") "808 bass" else soundName(s)}", true, v, Modifier.height(36.dp)) { take(s) }
                PlainIconButton(I.Close, "Close", close, C.TextMid, 36.dp, 16.dp)
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { (n, l) -> Text(n, style = body(12.sp, FontWeight.Bold, C.TextMid)); FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { l.forEach { x -> Opt(if (x == "808") "808 bass" else soundName(x), s == x, v, Modifier.height(40.dp)) { s = x; Dj.knock(when (x) { "808" -> "b33"; "fb" -> "fb33"; "ep" -> "ep55"; "pl" -> "pl55"; "vb" -> "vb63"; else -> x }) } } } }
            }
        }
    }
}

/** A panel over the studio with a title and a way out. */
@Composable
internal fun Board(title: String, close: () -> Unit, head: @Composable () -> Unit = {}, inside: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    BackHandler(onBack = close); val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).clickable(remember { MutableInteractionSource() }, null, onClick = close).systemBarsPadding().displayCutoutPadding().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.96f).raised(shape).clickable(remember { MutableInteractionSource() }, null) {}.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(title, style = body(15.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); head(); PlainIconButton(I.Close, "Close", close, C.TextMid, 40.dp, 16.dp) }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = inside)
        }
    }
}

/** The drum sounds of the whole remix: a kit at once, or each sound by itself. A tap plays it and uses it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun KitPicker(first: String, close: () -> Unit) {
    val st = Dj.studio; val v = C.Violet; var role by remember { mutableStateOf(first) }; val old = Dj.remix.isEmpty()
    fun use(m: Map<String, String>) { Dj.change { DjKits.take(it, m) } }
    Board("Drum sounds", close, { if (st.sounds.isNotEmpty()) Slab("As the genre", false, v, "Every genre gets its own sounds again", Modifier.size(100.dp, 36.dp), lamp = false, small = true) { Dj.change { it.copy(sounds = emptyMap()) } } }) {
        if (old) Text("The song plays as it is. Choose a genre or a DJ style first, then these sounds are heard in it.", style = body(12.sp, color = C.TextMid))
        Text("Whole kit", style = body(12.sp, FontWeight.Bold, C.TextMid))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { DjKits.kits.forEach { k -> Opt(k.name, k.sounds.all { st.sounds[it.key] == it.value }, v, Modifier.height(40.dp)) { use(k.sounds); Dj.knock(k.sounds[role] ?: k.sounds["k"]!!) } } }
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { DjKits.ROLES.forEach { r -> Opt(DjKits.names[r]!!, role == r, Color(0xFFF2F4FA), Modifier.weight(1f).fillMaxHeight()) { role = r } } }
        val l = remember(role) { DjKit.names.filter { DjKits.role(it) == role }.sortedBy { it.drop(role.length).toInt() } }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { l.forEach { x -> Opt(soundName(x), st.sounds[role] == x, v, Modifier.height(40.dp)) { use(mapOf(role to x)); Dj.knock(x) } } }
    }
}

/** A whole mix at one tap, and how it breathes, fills and stops. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StylePicker(i: DjInfo?, drums: () -> Unit, close: () -> Unit) {
    val st = Dj.studio; val v = C.Violet; val on = Dj.remix.isNotEmpty(); val l = remember(i) { i?.let { DjGenre.fitting(it) }.orEmpty() }
    Board("Inspiration", close, { Slab("Drum sounds", false, v, "Choose the kick, the snare, the clap and the hats", Modifier.size(96.dp, 36.dp), lamp = false, small = true) { drums() } }) {
        Text("The whole song as", style = body(12.sp, FontWeight.Bold, C.TextMid))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { (listOf("" to "Original", DjGenre.mine.id to DjGenre.mine.name, "journey" to "Journey") + l.map { it.id to it.name }).forEach { (id, n) -> Opt(n, Dj.remix == id, v, Modifier.height(38.dp)) { if (Dj.remix != id) Dj.remixAs(id) } } }
        Text("A whole mix, the way DJs make it", style = body(12.sp, FontWeight.Bold, C.TextMid))
        DjStyles.all.chunked(if (androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }) 3 else 1).forEach { r -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { r.forEach { x -> val lit = on && st.style == x.name && Dj.remix == x.genre; val s = RoundedCornerShape(10.dp)
            Column(Modifier.weight(1f).height(66.dp).then(if (lit) Modifier.raised(s, 5.dp).border(1.5.dp, v, s) else Modifier.raised(s, 3.dp)).clip(s).clickable { Dj.styled(x) }.padding(horizontal = 10.dp, vertical = 7.dp).semantics { contentDescription = "${x.name}: ${x.what}${if (lit) ", chosen" else ""}" }) {
                Text(x.name, style = body(13.sp, FontWeight.Bold, if (lit) lerpColor(v, Color.White, 0.5f) else C.TextHi), maxLines = 1); Text(x.what, style = body(11.sp, color = C.TextMid), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp) } }; repeat(if (r.size < 3 && DjStyles.all.size > 3 && r.size != 1) 3 - r.size else 0) { Spacer(Modifier.weight(1f)) } } }
        Text("Set it yourself", style = body(12.sp, FontWeight.Bold, C.TextMid))
        @Composable fun line(name: String, inside: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(name, style = body(12.sp, FontWeight.Bold), maxLines = 2, lineHeight = 14.sp, modifier = Modifier.width(104.dp)); inside() }
        val own = DjGenre.of(Dj.remix)?.pump ?: 0.3f; val pump = if (st.pump >= 0) st.pump else own
        line("Kick pushes the music away") { Slide(pump, v, "How far the music ducks under every kick", Modifier.weight(1f).height(40.dp)) { x -> Dj.change("pump") { it.copy(pump = x) } }; Text("${(pump * 100).roundToInt()}%", style = body(12.sp, color = C.TextMid), modifier = Modifier.width(38.dp)) }
        line("Drum fill every") { listOf(0 to "Never", 4 to "4 bars", 8 to "8 bars", 16 to "16 bars").forEach { (n, t) -> Opt(t, st.fill == n, v, Modifier.weight(1f).height(38.dp)) { Dj.change { it.copy(fill = n) } } } }
        line("Silence before the drop") { listOf(0 to "None", 1 to "1 beat", 2 to "2 beats", 4 to "A bar").forEach { (n, t) -> Opt(t, st.gap == n, v, Modifier.weight(1f).height(38.dp)) { Dj.change { it.copy(gap = n) } } } }
        if (Dj.four == null) Text(if (DjFour.ready || !DjFour.able) "The echo and the room on the voice come in once the vocals of this song are cleaned." else "The echo and the room on the voice need the vocal cleaner: it is offered at the top of the studio.", style = body(11.5.sp, color = C.TextMid))
    }
}
