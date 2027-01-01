package com.hassasin.music

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The colours on the small screen, dark or light. */
private class WInk(val light: Boolean, val flat: Boolean) {
    private fun pick(l: Long, d: Long, flatL: Long, flatD: Long) = Color(if (flat) { if (light) flatL else flatD } else if (light) l else d)
    val top = pick(0xFFF1F4F8, 0xFF262A34, 0xFFFCFDFE, 0xFF10131B); val bottom = pick(0xFFDDE2E9, 0xFF15171E, 0xFFE4E8EE, 0xFF06070B)
    val hi = if (light) Color(0xFF14171D) else Color(0xFFF2F3F8); val mid = pick(0xFF49505C, 0xFFBCC1CF, 0xFF545B67, 0xFFB4B9C8); val low = pick(0xFF59616D, 0xFF9BA1B4, 0xFF636B77, 0xFF868CA0)
    val line = pick(0x1F000000, 0x66000000, 0x1F000000, 0x1AFFFFFF); val well = pick(0xFFC3CAD4, 0xFF0F1116, 0xFFCBD1DA, 0xFF262A36)
    /** The two edges of anything that stands out of the screen. */
    val edgeLight = if (light) Color(0xF2FFFFFF) else Color(0xFF3B414F); val edgeDark = if (light) Color(0x7A8592A5) else Color(0xE0050609)
    val signal: Color get() = if (light) C.AmberDeep else C.Amber
}

/** The Wheel look: a small screen in a metal body, and one wheel that works all of it. */
@Composable
fun WheelScreen(nav: Nav) {
    val set by AppState.settings.collectAsState(); val st by Playback.state.collectAsState(); val f = remember(set.wheelFinish) { WFinish.of(set.wheelFinish) }; val deep = wheelDeep(set); val surface = wheelSurface(set); val ink = remember(set.wheelLight, set.wheelFlat) { WInk(set.wheelLight, set.wheelFlat) }; val scope = rememberCoroutineScope()
    val t = st.current; val lib by AppState.library.collectAsState()
    // A song picked somewhere else (the library, a search) is shown when the wheel comes back.
    DisposableEffect(Unit) { Wheel.ready(); val id = Playback.state.value.current?.id ?: 0L; if (id != 0L && id != Wheel.seen) Wheel.now(); onDispose { Wheel.seen = Playback.state.value.current?.id ?: 0L; Wheel.letter = null } }
    LaunchedEffect(t == null) { if (t == null && Wheel.top.kind == Wheel.NOW) Wheel.back() }
    LaunchedEffect(Wheel.note) { if (Wheel.note.isNotEmpty()) { delay(2200); Wheel.note = "" } }
    LaunchedEffect(Unit) { if (!AppState.settings.value.wheelGuide) { AppState.update { it.copy(wheelGuide = true) }; delay(900); if (!Changelog.showing && !Tour.active) Tour.start() } }
    // Dark status-bar icons on a light metal, as long as this screen is up.
    val view = LocalView.current
    DisposableEffect(f.light) {
        val w = (view.context as? android.app.Activity)?.window; val c = w?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }; val was = c?.isAppearanceLightStatusBars ?: false; val wasNav = c?.isAppearanceLightNavigationBars ?: false
        c?.isAppearanceLightStatusBars = f.light; c?.isAppearanceLightNavigationBars = f.light; onDispose { c?.isAppearanceLightStatusBars = was; c?.isAppearanceLightNavigationBars = wasNav }
    }
    val page = Wheel.top; val hand = remember { WheelHand() }; hand.nav = nav
    hand.covers = remember(lib) { Abc.sort(lib.albums, { it.artist }, { it.title }) }
    BackHandler(enabled = Wheel.stack.size > 1) { hand.menu() }
    // Now playing goes back to its plain face when nobody turns anything.
    LaunchedEffect(Wheel.mode, hand.touched) { if (Wheel.mode != WMode.PLAY && Wheel.mode != WMode.WORDS) { delay(6000); hand.settle(); Wheel.mode = WMode.PLAY } }

    BoxWithConstraints(Modifier.fillMaxSize().metal(f, surface).statusBarsPadding().navigationBarsPadding()) {
        val wheel = minOf(maxWidth * 0.74f, maxHeight * 0.38f)
        Column(Modifier.fillMaxSize().padding(top = 10.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glass(f, ink, surface, deep, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp).tourTarget("display")) {
                Column(Modifier.fillMaxSize()) {
                    TitleLine(page, st, ink)
                    val depth = Wheel.stack.size; var was by remember { mutableIntStateOf(depth) }; val forward = depth >= was; SideEffect { was = depth }
                    AnimatedContent(page, Modifier.weight(1f).fillMaxWidth().clipToBounds(), transitionSpec = { (slideInHorizontally(tween(230)) { if (forward) it else -it }) togetherWith (slideOutHorizontally(tween(230)) { if (forward) -it else it }) }, label = "page") { p ->
                        when (p.kind) {
                            Wheel.NOW -> if (t != null) NowFace(st, t, ink, deep, hand) else Box(Modifier.fillMaxSize())
                            "covers" -> CoverRow(p, hand, ink)
                            else -> { val rows = wheelRows(p, nav); if (p === page) SideEffect { hand.rows = rows; if (p.sel > rows.lastIndex) p.sel = rows.lastIndex.coerceAtLeast(0) }
                                if (p.kind == "main" || p.kind == "music") Row(Modifier.fillMaxSize()) { Menu(p, rows, ink, st, Modifier.weight(1.5f), hand); Drift(t, lib, Modifier.weight(1f).fillMaxHeight(), hand.touched) }
                                else Menu(p, rows, ink, st, Modifier.fillMaxSize(), hand) }
                        }
                    }
                }
                Wheel.letter?.let { l -> Box(Modifier.align(Alignment.Center).size(112.dp).shadow(18.dp, RoundedCornerShape(26.dp)).background(Brush.verticalGradient(listOf(Color(0xF22C303B), Color(0xF2141720))), RoundedCornerShape(26.dp)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(26.dp)), contentAlignment = Alignment.Center) { Text(l, style = display(54.sp, color = Color.White)) } }
            }
            Spacer(Modifier.height(16.dp))
            Ring(f, surface, deep, wheel, hand, scope)
        }
    }
}

/** What the wheel does on each page. */
private class WheelHand {
    lateinit var nav: Nav; var rows: List<WRow> = emptyList(); var covers: List<Album> = emptyList()
    /** Counts every touch of the wheel, for the faces that go away by themselves. */
    var touched by mutableIntStateOf(0)
    /** Where the seek marker stands while it is moved, in ms. */
    var mark by mutableStateOf<Long?>(null)
    var volumeAt by mutableLongStateOf(0L)
    var wordsBy by mutableIntStateOf(0)
    private var names: Pair<List<WRow>, List<String>>? = null
    fun length() = when (Wheel.top.kind) { Wheel.NOW -> if (Wheel.mode == WMode.SEEK) 100 else 1; "covers" -> covers.size; else -> rows.size }
    fun lettered() = Wheel.top.kind != "covers" && rows.size >= WheelTurn.LETTERS_FROM && rows.last().letter?.invoke() != null

    fun turn(n: Int, byLetter: Boolean, fresh: Boolean) {
        val p = Wheel.top; touched++
        when {
            p.kind == Wheel.NOW -> now(n, fresh)
            else -> { val last = length() - 1; if (last < 0) return
                val to = if (byLetter) { val l = names?.takeIf { it.first === rows }?.second ?: rows.map { it.letter?.invoke() ?: "#" }.also { names = rows to it }; WheelTurn.letter(l, p.sel, n).also { Wheel.letter = l.getOrNull(it) } } else (p.sel + n).coerceIn(0, last)
                if (to == p.sel) { if (!edge) Haptics.bump(); edge = true } else { edge = false; p.sel = to; Wheel.notch(byLetter) } }
        }
    }
    private var edge = false

    private fun now(n: Int, fresh: Boolean) {
        val st = Playback.state.value; val t = st.current ?: return
        when (Wheel.mode) {
            WMode.PLAY -> { VolumeTwist.nudge(n, fresh); volumeAt = android.os.SystemClock.uptimeMillis(); Wheel.notch() }
            WMode.SEEK -> if (st.durationMs > 0) { mark = ((mark ?: st.positionMs) + n * (st.durationMs / 120).coerceIn(1000, 6000)).coerceIn(0, (st.durationMs - 500).coerceAtLeast(0)); Wheel.notch() }
            WMode.SHUFFLE -> if (st.shuffle != n > 0) { Playback.setShuffle(n > 0); Wheel.notch(true) }
            WMode.STARS -> { val a = AppState.stats.value[t.id]?.rating ?: 0; val b = (a + n).coerceIn(0, 5); if (a != b) { AppState.rate(t, b); Wheel.notch(true) } }
            WMode.WORDS -> { wordsBy += n; Wheel.notch() }
        }
    }
    /** The marker was moved: go there. */
    fun settle() { mark?.let { Playback.seekTo(it) }; mark = null }
    fun lifted() { Wheel.letter = null; if (Wheel.top.kind == Wheel.NOW && Wheel.mode == WMode.SEEK) settle() }

    fun menu() { touched++; settle(); if (!Wheel.back()) Haptics.bump() }
    fun centre() {
        touched++; val p = Wheel.top
        when (p.kind) {
            Wheel.NOW -> { settle(); val take = Takeover.isTakeover(Playback.state.value.current); val all = if (take) listOf(WMode.PLAY, WMode.SEEK) else WMode.entries; Wheel.mode = all[(all.indexOf(Wheel.mode) + 1) % all.size] }
            "covers" -> covers.getOrNull(p.sel)?.let { a -> Wheel.open(WPage("album", a.title, a.key)) }
            else -> rows.getOrNull(p.sel)?.go?.invoke()
        }
    }
    fun more() {
        val p = Wheel.top; val st = Playback.state.value
        val h = when (p.kind) { Wheel.NOW -> st.current?.takeIf { !Takeover.isTakeover(it) }?.let { t -> WRow(t.title, track = t) {} }; "covers" -> covers.getOrNull(p.sel)?.let { a -> WRow(a.title, album = a, tracks = { a.tracks }) {} }; "options" -> null; else -> rows.getOrNull(p.sel)?.takeIf { it.track != null || it.tracks != null } }
        if (h == null) { Haptics.bump(); return }
        Haptics.limit(); Wheel.held = h; Wheel.open(WPage("options", h.title))
    }
    private fun group(): List<Track>? { val p = Wheel.top; return if (p.kind == "covers") covers.getOrNull(p.sel)?.tracks else rows.getOrNull(p.sel)?.takeIf { p.kind != Wheel.NOW && p.kind != "options" }?.tracks?.invoke() }
    /** A lit song plays, and the rest of its list after it. */
    private fun song() = rows.getOrNull(Wheel.top.sel)?.takeIf { it.track != null && Wheel.top.kind != Wheel.NOW && Wheel.top.kind != "covers" && Wheel.top.kind != "options" }?.go
    fun play() { if (Playback.state.value.current != null) Playback.toggle() else song()?.invoke() ?: group()?.let { Wheel.play(it) } }
    fun playAll() { song()?.let { Haptics.limit(); it(); return }; val l = group(); if (l.isNullOrEmpty()) { Playback.toggle(); return }; Haptics.limit(); Wheel.play(l) }
}

// ---- the wheel ----

@Composable
private fun Ring(f: WFinish, surface: Int, deep: Float, d: Dp, hand: WheelHand, scope: kotlinx.coroutines.CoroutineScope) {
    var down by remember { mutableStateOf(WheelTurn.Zone.NONE) }; var finger by remember { mutableStateOf<Offset?>(null) }; val warm = C.Amber
    val pace by rememberUpdatedState(floatArrayOf(0.65f, 1f, 1.5f)[AppState.settings.collectAsState().value.wheelSpeed.coerceIn(0, 2)])
    Box(Modifier.size(d + 16.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(d).tourTarget("wheel").pointerInput(Unit) {
            val r = size.width / 2f; val rc = r * INNER; val turner = WheelTurn()
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false); val rel = { p: Offset -> p - Offset(r, r) }; val o = rel(first.position); val zone = WheelTurn.zone(o.x, o.y, r * 1.04f, rc)
                if (zone == WheelTurn.Zone.NONE) return@awaitEachGesture
                first.consume(); down = zone; if (zone != WheelTurn.Zone.CENTRE) finger = first.position; turner.down(WheelTurn.angle(o.x, o.y), first.uptimeMillis)
                var run: Job? = null; var held = false; var fresh = true; val since = first.uptimeMillis; var now = since
                try {
                    while (true) {
                        val e = if (!held && !turner.turning) try { withTimeout((HOLD - (now - since)).coerceAtLeast(1)) { awaitPointerEvent() } } catch (_: PointerEventTimeoutCancellationException) { null } else awaitPointerEvent()
                        if (e == null) { held = true; now = since + HOLD
                            when (zone) {
                                WheelTurn.Zone.MENU -> { Haptics.limit(); hand.settle(); Wheel.home() }; WheelTurn.Zone.CENTRE -> hand.more(); WheelTurn.Zone.PLAY -> hand.playAll()
                                // Running through the song, faster the longer it is held.
                                else -> run = scope.launch { Haptics.click(0.8f); var step = 2500L; while (true) { val st = Playback.state.value; if (st.durationMs > 0) Playback.seekTo((Playback.positionNow() + if (zone == WheelTurn.Zone.NEXT) step else -step).coerceIn(0, (st.durationMs - 800).coerceAtLeast(0)), byHand = false); Wheel.notch(); step = (step * 1.12f).toLong().coerceAtMost(12000); delay(260) } }
                            }
                            continue }
                        val c = e.changes.firstOrNull { it.id == first.id } ?: break; now = c.uptimeMillis
                        if (!c.pressed) { val taken = c.isConsumed; c.consume(); if (!taken && !held && !turner.turning) { Wheel.notch(true); when (zone) { WheelTurn.Zone.MENU -> hand.menu(); WheelTurn.Zone.CENTRE -> hand.centre(); WheelTurn.Zone.PLAY -> hand.play(); WheelTurn.Zone.NEXT -> { hand.touched++; if (Wheel.top.kind == "covers") hand.turn(1, false, true) else Wheel.skip(1) }; else -> { hand.touched++; if (Wheel.top.kind == "covers") hand.turn(-1, false, true) else Wheel.skip(-1) } } }; break }
                        c.consume(); if (zone == WheelTurn.Zone.CENTRE || held) continue
                        val q = rel(c.position); finger = c.position
                        // Close to the middle an angle says nothing.
                        if (q.getDistance() < rc * 0.45f) continue
                        val n = turner.move(WheelTurn.angle(q.x, q.y), c.uptimeMillis, hand.length(), pace, hand.length() >= WheelTurn.LETTERS_FROM && hand.lettered())
                        if (turner.turning && down != WheelTurn.Zone.NONE) down = WheelTurn.Zone.NONE
                        if (n != 0) { hand.turn(n, turner.letters, fresh); fresh = false }
                    }
                } finally { run?.cancel(); down = WheelTurn.Zone.NONE; finger = null; if (turner.turning) hand.lifted() }
            }
        }) {
            Box(Modifier.fillMaxSize().wheelFace(f, surface, deep, warm, { down }, { finger }))
            // Cut into the ring: a lit lower edge on a light ring, a dark upper edge on a dark one.
            val cut = if (deep == 0f) Color.Transparent else if (f.ringLight) Color.White else Color.Black.copy(alpha = 0.85f); val cutBy = with(androidx.compose.ui.platform.LocalDensity.current) { 1.2.dp.toPx() } * if (f.ringLight) 1 else -1
            val at = d * (0.5f * (1f + INNER) / 2f)
            Text("MENU", style = body(14.sp, FontWeight.Bold, f.print).copy(letterSpacing = 1.2.sp, shadow = Shadow(cut, Offset(0f, cutBy), 0.5f)), modifier = Modifier.align(Alignment.Center).offset(y = -at))
            Mark(NEXT, f.print, cut, if (f.ringLight) 1.2.dp else (-1.2).dp, Modifier.align(Alignment.Center).offset(x = at)); Mark(PREV, f.print, cut, if (f.ringLight) 1.2.dp else (-1.2).dp, Modifier.align(Alignment.Center).offset(x = -at)); Mark(PLAY, f.print, cut, if (f.ringLight) 1.2.dp else (-1.2).dp, Modifier.align(Alignment.Center).offset(y = at))
            // The same five buttons for screen readers.
            @Composable fun BoxScope.say(what: String, x: Dp, y: Dp, act: () -> Unit) { Box(Modifier.align(Alignment.Center).offset(x, y).size(56.dp).semantics { role = Role.Button; contentDescription = what; onClick { act(); true } }) }
            say("Menu, back", 0.dp, -at) { hand.menu() }; say("Next song", at, 0.dp) { Wheel.skip(1) }; say("Previous song", -at, 0.dp) { Wheel.skip(-1) }; say("Play or pause", 0.dp, at) { hand.play() }
            Box(Modifier.align(Alignment.Center).size(d * INNER).tourTarget("centre").semantics { role = Role.Button; contentDescription = "Choose"; onClick { hand.centre(); true } })
        }
    }
}

/** A mark cut into the ring. */
@Composable
private fun Mark(d: String, c: Color, edge: Color, by: Dp, m: Modifier) { Box(m) { Ico(d, edge, 24.dp, Modifier.offset(y = by), filled = true); Ico(d, c, 24.dp, filled = true) } }

private const val HOLD = 520L
private const val NEXT = "M3 6v12l8-6zM11 6v12l8-6zM19 6h2.4v12H19z"
private const val PREV = "M21 6v12l-8-6zM13 6v12l-8-6zM2.6 6H5v12H2.6z"
private const val PLAY = "M2.5 6v12l9-6zM14 6h2.8v12H14zM19 6h2.8v12H19z"

// ---- the screen ----

/** The glass over the small screen: sunk into the metal, with a little light across it. */
@Composable
private fun Glass(f: WFinish, ink: WInk, surface: Int, deep: Float, m: Modifier, content: @Composable BoxScope.() -> Unit) {
    val inn = RoundedCornerShape(17.dp)
    Box(m.screenFrame(f, surface, deep).padding(10.dp)) {
        Box(Modifier.fillMaxSize().clip(inn).background(Brush.linearGradient(listOf(ink.top, ink.bottom))).drawWithContent {
            drawContent(); drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = if (ink.light) 0.16f else 0.5f), Color.Transparent), endY = 10.dp.toPx())); if (!ink.flat) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = if (ink.light) 0.12f else 0.36f), Color.Transparent), endX = 8.dp.toPx()))
            drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.055f), 0.42f to Color.White.copy(alpha = 0.012f), 0.425f to Color.Transparent, start = Offset.Zero, end = Offset(size.width, size.height * 0.75f)))
        }, content = content)
    }
}

@Composable
private fun TitleLine(p: WPage, st: PlayState, ink: WInk) {
    Row(Modifier.fillMaxWidth().height(34.dp).drawBehind { drawRect(ink.line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Wheel.note.ifEmpty { p.title }, style = body(14.sp, FontWeight.Bold, if (Wheel.note.isEmpty()) ink.hi else ink.signal), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (p.kind == Wheel.NOW && st.current != null) { Text(if (Takeover.isTakeover(st.current!!)) "Live" else "${st.index + 1} of ${st.queue.size}", style = mono(12.sp, color = ink.mid), maxLines = 1); Spacer(Modifier.width(10.dp)) }
        if (st.shuffle) { Ico(I.Shuffle, ink.signal, 15.dp, Modifier.semantics { contentDescription = "Shuffle on" }); Spacer(Modifier.width(9.dp)) }
        if (st.repeat > 0) { Ico(I.Repeat, ink.signal, 15.dp, Modifier.semantics { contentDescription = "Repeat" }); if (st.repeat == 2) Text("1", style = mono(9.sp, FontWeight.Bold, ink.signal)); Spacer(Modifier.width(9.dp)) }
        if (st.current != null) Ico(if (st.playing) I.Play else I.Pause, if (st.playing) ink.signal else ink.mid, 14.dp, Modifier.semantics { contentDescription = if (st.playing) "Playing" else "Paused" }, filled = true)
    }
}

/** The chosen row stands out of the screen. */
private fun Modifier.litRow(ink: WInk) = if (ink.flat) background(Brush.verticalGradient(listOf(C.AmberLight, C.Amber, lerpColor(C.Amber, C.AmberDeep, 0.45f)))).drawBehind { drawRect(Color.White.copy(alpha = 0.45f), size = Size(size.width, 1.dp.toPx())); drawRect(Color.Black.copy(alpha = 0.22f), Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
    else drawBehind {
    val u = 1.dp.toPx(); val at = Offset(6 * u, 3 * u); val sz = Size(size.width - 12 * u, size.height - 6 * u); val r = 12 * u
    lift(at, sz, r, C.Amber, ink.edgeLight, ink.edgeDark, 3 * u, 6 * u); drawRoundRect(Brush.verticalGradient(listOf(lerpColor(C.Amber, C.AmberLight, 0.7f), C.Amber, lerpColor(C.Amber, C.AmberDeep, 0.45f)), at.y, at.y + sz.height), at, sz, CornerRadius(r))
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent, Color.Black.copy(alpha = 0.28f)), at.y, at.y + sz.height), at + Offset(0.6f * u, 0.6f * u), Size(sz.width - 1.2f * u, sz.height - 1.2f * u), CornerRadius(r), style = Stroke(1.2f * u))
}

@Composable
private fun Menu(p: WPage, rows: List<WRow>, ink: WInk, st: PlayState, m: Modifier, hand: WheelHand) {
    val two = rows.any { it.sub.isNotEmpty() || it.track != null }; val h = if (two) 54.dp else 46.dp; val list = rememberLazyListState(initialFirstVisibleItemIndex = (p.sel - 2).coerceAtLeast(0)); val nowId = st.current?.id
    if (rows.isEmpty()) { Box(m.padding(24.dp), contentAlignment = Alignment.Center) { Text(when (p.kind) { "playlists" -> "No playlists yet. Hold the middle on a song to put it in one."; "top" -> "Songs with 4 or 5 stars come here."; "most", "played" -> "Songs you play come here."; else -> "No songs here." }, style = body(15.sp, color = ink.mid).copy(lineHeight = 22.sp), textAlign = TextAlign.Center) }; return }
    // The lit row never leaves the screen.
    LaunchedEffect(p.sel, rows.size) {
        val i = list.layoutInfo; val see = i.viewportSize.height; if (see == 0) { list.scrollToItem((p.sel - 2).coerceAtLeast(0)); return@LaunchedEffect }
        val row = i.visibleItemsInfo.firstOrNull { it.index == p.sel }; val size = i.visibleItemsInfo.firstOrNull()?.size ?: return@LaunchedEffect
        if (row != null && row.offset >= 0 && row.offset + row.size <= see) return@LaunchedEffect
        if (p.sel <= list.firstVisibleItemIndex) list.scrollToItem(p.sel) else list.scrollToItem(p.sel, -(see - size))
    }
    Box(m) {
        LazyColumn(Modifier.fillMaxSize(), state = list) { itemsIndexed(rows) { i, r -> val on = i == p.sel; val text = if (on) C.OnAccent else ink.hi; val soft = if (on) C.OnAccent.copy(alpha = 0.82f) else ink.mid
            Row(Modifier.fillMaxWidth().height(h).then(if (on) Modifier.litRow(ink) else Modifier)
                .clickable(remember { MutableInteractionSource() }, null) { p.sel = i; Wheel.notch(true); hand.touched++; r.go() }.semantics { selected = on }.padding(start = if (r.album != null) 12.dp else 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (r.album != null) { Thumb(r.album, 38.dp); Spacer(Modifier.width(11.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = body(if (two) 16.sp else 17.sp, FontWeight.Bold, text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (on) Modifier.basicMarquee(initialDelayMillis = 1100) else Modifier)
                    if (two && (r.sub.isNotEmpty())) Text(r.sub, style = body(12.5.sp, FontWeight.Medium, soft), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (r.track != null && r.track.id == nowId) Ico(I.Volume, if (on) C.OnAccent else ink.signal, 17.dp, Modifier.padding(start = 8.dp).semantics { contentDescription = "Playing now" })
                if (r.value != null) Text(r.value, style = body(14.sp, FontWeight.SemiBold, soft), modifier = Modifier.padding(start = 8.dp))
                if (r.next) Ico(CHEVRON, if (on) C.OnAccent else ink.low, 16.dp, Modifier.padding(start = 6.dp), stroke = 2.6f)
            } } }
        // Where in a long list this is.
        if (rows.size * h.value > 420) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(4.dp).drawBehind { val i = list.layoutInfo; val n = i.totalItemsCount.coerceAtLeast(1); val see = i.visibleItemsInfo.size.coerceAtLeast(1); if (n > see) { val tall = (size.height * see / n).coerceAtLeast(26.dp.toPx()); val y = (size.height - tall) * (list.firstVisibleItemIndex / (n - see).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f); drawRoundRect(ink.mid.copy(alpha = 0.55f), Offset(0f, y), Size(3.dp.toPx(), tall), CornerRadius(3.dp.toPx())) } })
    }
}
private const val CHEVRON = "M9 5l7 7-7 7"

@Composable
private fun Thumb(a: Album, d: Dp) {
    val v = ArtRepo.version; val b by produceState<Bitmap?>(ArtRepo.cachedBitmap(a), a.key, v) { value = ArtRepo.bitmap(a, 400) }; val s = RoundedCornerShape(5.dp)
    Box(Modifier.size(d).shadow(3.dp, s).clip(s).background(Brush.linearGradient(listOf(Color(0xFF3A3F52), Color(0xFF1A1D28)))), contentAlignment = Alignment.Center) { b?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Ico(I.Note, Color(0xFF9AA0B4), d * 0.4f) }
}

/** Beside the first menus: covers from the library, drifting slowly. The playing song's comes first. It rests after half a minute without a touch: moving costs battery. */
@Composable
private fun Drift(t: Track?, lib: LibraryData, m: Modifier, touched: Int) {
    val with = remember(lib) { lib.albums.shuffled(java.util.Random(lib.albums.size.toLong())) }; val mine = remember(t, lib) { albumOf(t) }; var i by remember { mutableIntStateOf(0) }
    val k = remember { Animatable(0f) }
    LaunchedEffect(with.size, touched) { repeat(4) { n -> val to = if (k.value < 0.5f) 1f else 0f; k.animateTo(to, tween((9000 * abs(to - k.value)).toInt(), easing = LinearEasing)); if (n < 3) i++ } }
    val a = if (mine != null && (i % 3 == 0 || with.isEmpty())) mine else with.getOrNull(i % with.size.coerceAtLeast(1))
    Box(m.clipToBounds().background(Brush.verticalGradient(listOf(Color(0xFF2A2E3B), Color(0xFF12141C))))) {
        Crossfade(a, animationSpec = tween(900), label = "cover") { x -> val b = rememberArtBitmap(x, 700)
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.16f + 0.1f * k.value; scaleY = scaleX; translationX = (k.value - 0.5f) * size.width * 0.12f; translationY = (0.5f - k.value) * size.height * 0.05f }, contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Ico(I.Note, Color(0xFF8D93A8), 46.dp) } }
        Box(Modifier.fillMaxHeight().width(16.dp).background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))))
    }
}

/** All albums side by side; the one in the middle faces you. */
@Composable
private fun CoverRow(p: WPage, hand: WheelHand, ink: WInk) {
    val l = hand.covers; if (l.isEmpty()) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No albums here.", style = body(15.sp, color = ink.mid)) }; return }
    if (p.sel > l.lastIndex) p.sel = l.lastIndex
    val at by animateFloatAsState(p.sel.toFloat(), spring(dampingRatio = 0.9f, stiffness = 260f), label = "at"); val mid = at.roundToInt()
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF05060A), Color(0xFF191D29), Color(0xFF07080C))))) {
        val side = minOf(maxWidth * 0.68f, maxHeight * 0.59f, maxHeight - 140.dp).coerceAtLeast(80.dp)
        Box(Modifier.fillMaxWidth().padding(top = maxHeight * 0.05f).height(side * 1.3f), contentAlignment = Alignment.TopCenter) {
            for (i in (mid - 4).coerceAtLeast(0)..(mid + 4).coerceAtMost(l.lastIndex)) key(l[i].key) { val b = rememberArtBitmap(l[i], 700)
                Box(Modifier.zIndex(10f - abs(i - at)).size(side, side * 1.3f).graphicsLayer { flip(i - at, side.toPx()); transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.38f) }
                    .clickable(remember { MutableInteractionSource() }, null) { if (i == p.sel) hand.centre() else { p.sel = i; Wheel.notch(true) } }.semantics { contentDescription = "${l[i].title}, ${l[i].artist}" }) {
                    @Composable fun face(mm: Modifier) { Box(mm.size(side).background(Brush.linearGradient(listOf(Color(0xFF3A3F52), Color(0xFF1A1D28)))), contentAlignment = Alignment.Center) { if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Ico(I.Note, Color(0xFF9AA0B4), side * 0.3f) } }
                    face(Modifier.border(1.dp, Color.White.copy(alpha = 0.16f)))
                    // Its mirror image on the floor.
                    Box(Modifier.offset(y = side + 2.dp).height(side * 0.29f).clipToBounds()) { face(Modifier.requiredSize(side).offset(y = side * 0.355f).graphicsLayer { scaleY = -1f; alpha = 0.34f }); Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x3310131C), Color(0xFF12151E))))) }
                } }
        }
        val a = l[p.sel]
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(a.title, style = body(18.sp, FontWeight.Bold, Color(0xFFF2F3F8)), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(a.artist.ifBlank { "Unknown artist" }, style = body(14.sp, FontWeight.Medium, Color(0xFFB4B9C8)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${p.sel + 1} of ${l.size}", style = mono(11.sp, color = Color(0xFF8D93A8)), modifier = Modifier.padding(top = 5.dp))
        }
    }
}

// ---- Now playing ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NowFace(st: PlayState, t: Track, ink: WInk, deep: Float, hand: WheelHand) {
    val stats by AppState.stats.collectAsState(); val stars = stats[t.id]?.rating ?: 0; val take = Takeover.isTakeover(t)
    if (Wheel.mode == WMode.WORDS) { Words(st, t, ink, hand); return }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        // The cover gets all the room the words leave.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
            TurningCover(st, t, minOf(maxWidth, maxHeight), ink, deep)
            if (!take) Box(Modifier.align(Alignment.TopEnd).zIndex(20f).padding(6.dp)) { CueButton(t) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (take) t.title else ArtRepo.cleanSongTitle(t.title).ifBlank { t.title }, style = body(19.sp, FontWeight.Bold, ink.hi), maxLines = 1, modifier = Modifier.basicMarquee(initialDelayMillis = 1500))
            Text(listOf(t.artist.ifBlank { "Unknown artist" }, t.album).filter { it.isNotBlank() }.joinToString(" · "), style = body(14.sp, FontWeight.Medium, ink.mid), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp).heightIn(min = 46.dp), contentAlignment = Alignment.Center) { Foot(st, t, stars, ink, hand) }
        }
    }
}

/** One cover of the turn: its place in the row, and its song. */
private class Leaf(val n: Int, val t: Track)

/** The cover. Next and previous turn it away to the side while the other one swings in, the way the Covers page moves. */
@Composable
private fun TurningCover(st: PlayState, t: Track, side: Dp, ink: WInk, deep: Float) {
    val leaves = remember { mutableStateListOf(Leaf(0, t)) }; var aim by remember { mutableIntStateOf(0) }; var was by remember { mutableIntStateOf(st.index) }; val sharp = AppState.settings.collectAsState().value.artSharpness
    LaunchedEffect(t.id) {
        if (leaves.none { it.n == aim && it.t.id == t.id }) { val to = aim + Wheel.wayTo(was, st.index, st.queue.size, st.shuffle); leaves.removeAll { it.n == to || abs(it.n - to) > 3 }; leaves.add(Leaf(to, t)); aim = to }
        was = st.index
        // The covers on both sides are ready before anybody asks for them.
        delay(250); Playback.beside().mapNotNull { albumOf(it) }.distinctBy { it.key }.forEach { a -> ArtRepo.bitmap(a, 1000)?.let { b -> if (sharp != 0) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Sharpen.apply(a.key, b, sharp) } } }
    }
    val at by animateFloatAsState(aim.toFloat(), spring(dampingRatio = 0.9f, stiffness = 260f), label = "cover") { leaves.removeAll { it.n != aim } }
    val takeArt by Takeover.art.collectAsState(); val s = RoundedCornerShape(9.dp)
    leaves.forEach { l -> key(l.n) {
        val own = rememberArtBitmap(albumOf(l.t)); val art = if (Takeover.isTakeover(l.t)) takeArt else own; val front = l.n == aim
        var held by remember(l.t.id) { mutableStateOf(art) }; if (front) SideEffect { held = art }
        Box(Modifier.zIndex(10f - abs(l.n - at)).size(side).graphicsLayer { flip(l.n - at, side.toPx()); alpha = ((1f - abs(l.n - at)) / 0.45f).coerceIn(0f, 1f); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha }) {
            Crossfade(if (front) art else held, animationSpec = tween(320), label = "art") { b -> Box(Modifier.size(side).then(if (ink.flat) Modifier.shadow(16.dp, s) else Modifier.drawBehind { val u = 1.dp.toPx(); lift(Offset.Zero, size, 9 * u, ink.bottom, ink.edgeLight, ink.edgeDark, 5 * u * deep, 10 * u) }).clip(s).background(Brush.linearGradient(listOf(Color(0xFF3A3F52), Color(0xFF1A1D28)))).border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.35f))), s), contentAlignment = Alignment.Center) {
                if (b != null) Image(b.asImageBitmap(), if (front) "Cover" else null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Ico(I.Note, Color(0xFF9AA0B4), side * 0.3f) } }
        }
    } }
}

/** A cover [o] places from the middle: turned towards it, pushed aside and a little smaller. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.flip(o: Float, side: Float) { val e = o.coerceIn(-1f, 1f); translationX = (e * 0.62f + (o - e) * 0.26f) * side; rotationY = -e * 58f; val z = 1f - abs(e) * 0.14f; scaleX = z; scaleY = z; cameraDistance = 14f * density }

/** The line at the bottom: time, volume, or what the centre button chose. */
@Composable
private fun Foot(st: PlayState, t: Track, stars: Int, ink: WInk, hand: WheelHand) {
    var loud by remember { mutableStateOf(false) }; LaunchedEffect(hand.volumeAt) { if (hand.volumeAt > 0 && android.os.SystemClock.uptimeMillis() - hand.volumeAt < 1500) { loud = true; delay(1500) }; loud = false }
    when {
        Wheel.mode == WMode.SHUFFLE -> Row(Modifier.clip(RoundedCornerShape(14.dp)).background(ink.well).padding(4.dp), verticalAlignment = Alignment.CenterVertically) { listOf(false to "In order", true to "Shuffle").forEach { (on, n) -> val lit = st.shuffle == on; Box(Modifier.width(118.dp).height(36.dp).clip(RoundedCornerShape(11.dp)).then(if (lit) Modifier.background(Brush.verticalGradient(listOf(C.AmberLight, C.Amber))) else Modifier).clickable { Playback.setShuffle(on) }, contentAlignment = Alignment.Center) { Text(n, style = body(14.sp, FontWeight.Bold, if (lit) C.OnAccent else ink.mid)) } } }
        Wheel.mode == WMode.STARS -> Row(Modifier.semantics { contentDescription = "$stars of 5 stars" }, horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in 1..5) Box(Modifier.size(36.dp).clickable(remember { MutableInteractionSource() }, null) { AppState.rate(t, if (stars == i) i - 1 else i) }, contentAlignment = Alignment.Center) { Ico(I.Star, if (i <= stars) ink.signal else ink.low, 30.dp, filled = i <= stars) } }
        loud && Wheel.mode == WMode.PLAY -> Column(Modifier.semantics { contentDescription = "Volume ${VolumeTwist.percent()}" }) { Row(verticalAlignment = Alignment.CenterVertically) { Ico(I.Volume, ink.signal, 18.dp); Spacer(Modifier.width(10.dp)); Bar({ VolumeTwist.level() }, ink, Modifier.weight(1f), null); Text("${VolumeTwist.percent()}", style = mono(13.sp, FontWeight.Bold, ink.hi), textAlign = TextAlign.End, modifier = Modifier.width(38.dp)) } }
        else -> { val seek = Wheel.mode == WMode.SEEK; val d = st.durationMs.coerceAtLeast(1); val pos = hand.mark ?: st.positionMs
            Column { Bar({ (pos.toFloat() / d).coerceIn(0f, 1f) }, ink, Modifier.fillMaxWidth().then(if (seek) Modifier.padding(horizontal = 2.dp) else Modifier), if (seek) C.Amber else null)
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtTime(pos), style = mono(12.sp, FontWeight.Bold, if (seek) ink.signal else ink.mid))
                    Row(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        if (seek) Text("Turn to move", style = body(12.sp, FontWeight.SemiBold, ink.mid), maxLines = 1)
                        else { if (stars > 0) Text("★".repeat(stars) + "  ", style = body(12.sp, color = ink.signal), maxLines = 1); if (!Takeover.isTakeover(t)) Text(listOfNotNull(t.formatLabel, t.channels.takeIf { it > 0 }?.let(Channels::name)).joinToString(" · "), style = mono(11.sp, color = ink.low), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Text("-" + fmtTime((st.durationMs - pos).coerceAtLeast(0)), style = mono(12.sp, FontWeight.Bold, ink.mid)) } } }
    }
}

/** A sunk bar filled up to [at]; with a [grip] it can be moved. */
@Composable
private fun Bar(at: () -> Float, ink: WInk, m: Modifier, grip: Color?) {
    Box(m.height(if (grip != null) 20.dp else 12.dp).drawBehind {
        val h = 9.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val w = size.width * at()
        if (!ink.flat) drawRoundRect(if (ink.light) Color.White else Color.White.copy(alpha = 0.13f), Offset(0f, y + 1.dp.toPx()), Size(size.width, h), r); drawRoundRect(ink.well, Offset(0f, y), Size(size.width, h), r); drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), y, y + h), Offset(0f, y), Size(size.width, h), r)
        if (w > 1f) { drawRoundRect(Brush.verticalGradient(listOf(C.AmberLight, C.Amber, C.AmberDeep), y, y + h), Offset(0f, y), Size(w.coerceAtLeast(h), h), r); if (!ink.flat) drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(h * 0.4f, y + h * 0.18f), Size((w - h * 0.8f).coerceAtLeast(0f), h * 0.2f), CornerRadius(h)) }
        if (grip != null) { val x = w.coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()); val c = Offset(x, size.height / 2); drawCircle(Color.Black.copy(alpha = 0.35f), 10.5f.dp.toPx(), c.copy(y = c.y + 1.5.dp.toPx())); drawCircle(Brush.verticalGradient(listOf(Color.White, Color(0xFFC9CED6))), 9.5f.dp.toPx(), c); drawCircle(grip, 3.5f.dp.toPx(), c) }
    })
}

/** The words of the song; they follow it, and the wheel moves them by hand for a while. */
@Composable
private fun Words(st: PlayState, t: Track, ink: WInk, hand: WheelHand) {
    val context = LocalContext.current; val set by AppState.settings.collectAsState(); var done by remember(t.id) { mutableStateOf(false) }
    val w by produceState<Lyrics?>(null, t.id) { value = null; value = runCatching { LyricsRepo.find(context, t, set.autoLyrics && AppState.online(), force = false) }.getOrNull(); done = true }
    val lines = remember(w, set.lyricsHinglish) { val l = w?.synced ?: w?.plain?.lines()?.map { LyricLine(-1, it) } ?: emptyList(); if (set.lyricsHinglish) l.map { it.copy(text = Hinglish.convert(it.text)) } else l }
    if (lines.isEmpty()) { Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(if (!done) "Looking for the words…" else if (w?.instrumental == true) "No singing in this song." else "No lyrics found for this song.", style = body(15.sp, color = ink.mid), textAlign = TextAlign.Center) }; return }
    val timed = w?.synced != null; val late = remember(t.id) { LyricsRepo.offsetMs(t) }; var pos by remember { mutableLongStateOf(0L) }; LaunchedEffect(Unit) { while (true) { pos = Playback.positionNow() + late; delay(100) } }
    val on by remember(lines) { derivedStateOf { if (timed) lines.indexOfLast { it.timeMs <= pos }.coerceAtLeast(0) else -1 } }
    val list = rememberLazyListState(); var by by remember(t.id) { mutableStateOf<Int?>(null) }; var before by remember { mutableIntStateOf(hand.wordsBy) }
    LaunchedEffect(hand.wordsBy) { val n = hand.wordsBy - before; before = hand.wordsBy; if (n == 0) return@LaunchedEffect; by = ((by ?: list.firstVisibleItemIndex) + n).coerceIn(0, lines.lastIndex); list.scrollToItem(by!!); delay(4000); if (timed) by = null }
    LaunchedEffect(on, by == null) { if (by == null && on >= 0) list.animateScrollToItem((on - 2).coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { itemsIndexed(lines) { i, l -> Text(l.text.ifBlank { "♪" }, style = body(if (i == on) 20.sp else 17.sp, if (i == on) FontWeight.Bold else FontWeight.SemiBold, if (i == on) ink.signal else if (timed && i < on) ink.low else ink.hi).copy(lineHeight = 26.sp), modifier = Modifier.fillMaxWidth().then(if (timed) Modifier.clickable { Playback.seekTo((l.timeMs - late).coerceAtLeast(0)) } else Modifier)) } }
}

