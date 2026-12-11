@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.hassasin.music

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.wrapContentHeight
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pinch the library to resize it, the way Poweramp does (measured on a phone, Dec 2026):
 * one size per pinch, and the list morphs under the fingers while pinching, each cover and title travelling
 * from its old place to its new one. Let go past a third of the way and it finishes; before that it springs back.
 * Songs: two columns of titles, titles only, roomy titles, title + artist, small / medium / large cover, then
 * grids 4, 3, 2 across (and 1 across, which Poweramp does not have). Albums and Artists: the same without the
 * two columns. Each keeps its own size. The same steps are under Sort and Settings › Library.
 */
object LibSize {
    /** One size: a list ([cols] 0) with a row height, cover size and lines, or a grid of [cols] across. */
    class L(val name: String, val cols: Int = 0, val twoCol: Boolean = false, val row: Dp = 0.dp, val art: Dp = 0.dp, val lines: Int = 2, val big: Boolean = false)

    private val LISTS = listOf(
        L("Titles only", row = 34.dp, lines = 1),
        L("Titles · roomy", row = 44.dp, lines = 1),
        L("Title + artist", row = 49.dp, lines = 2),
        L("Small cover", row = 56.dp, art = 32.dp, lines = 2),
        L("Medium cover", row = 96.dp, art = 80.dp, lines = 3),
        L("Large cover", row = 137.dp, art = 120.dp, lines = 3, big = true),
    )
    private val GRIDS = listOf(4, 3, 2, 1).map { L("Grid · $it across", cols = it) }
    /** Songs, smallest first (11 sizes). Default: Medium cover. */
    val SONG = listOf(L("Titles · 2 columns", twoCol = true, row = 34.dp, lines = 1)) + LISTS + GRIDS
    /** Albums and artists, smallest first (10 sizes). Defaults: 2 across and 3 across. */
    val GROUP = LISTS + GRIDS

    fun levels(kind: String) = if (kind == "albums" || kind == "artists") GROUP else SONG
    fun level(kind: String, s: AppSettings = AppState.settings.value): Int = when (kind) {
        "albums" -> s.albumZoom; "artists" -> s.artistZoom; else -> s.songZoom
    }.coerceIn(0, levels(kind).lastIndex)

    /** Where each list was scrolled to, so changing size keeps your place. */
    val anchor = HashMap<String, Int>()

    // Taps are ignored during a pinch and just after it, so lifting the fingers never plays a song.
    @Volatile var pinching = false
    @Volatile var pinchEnd = 0L
    fun tapOk() = !pinching && android.os.SystemClock.uptimeMillis() - pinchEnd > 350

    // The floating size name while pinching.
    var shown by mutableStateOf<String?>(null)
    var shownAt by mutableIntStateOf(0)
    fun show(name: String) { shown = name; shownAt++ }

    /** Sets the size of [kind] to [n]; the list animates to it. */
    fun set(kind: String, n: Int) {
        val s0 = AppState.settings.value
        val v = n.coerceIn(0, levels(kind).lastIndex)
        val s1 = when (kind) { "albums" -> s0.copy(albumZoom = v); "artists" -> s0.copy(artistZoom = v); else -> s0.copy(songZoom = v) }
        if (s1 != s0) AppState.update { s1 }
        show(levels(kind)[v].name)
    }

    /** One step without pinching (Sort menu, Settings): +1 = bigger, -1 = smaller. */
    fun step(kind: String, d: Int) {
        val l = level(kind); val n = (l + d).coerceIn(0, levels(kind).lastIndex)
        if (n != l) Haptics.tick()
        set(kind, n)
    }
}

/** One thing in a resizable library list: a song, an album or an artist. */
class ZItem(
    val key: String, val title: String, val sub: String, val meta: String,
    val hiRes: Boolean = false, val playing: Boolean = false, val picked: Boolean = false,
    val onClick: () -> Unit, val onLong: (() -> Unit)? = null, val actions: List<MenuAction> = emptyList(),
    val pic: @Composable (Modifier, Dp, Dp) -> Unit,
)

// Seekable, so a linear tween: the finger (or the settle spring below) sets the pace.
private val Bounds = BoundsTransform { _, _ -> tween(300, easing = LinearEasing) }
/** After the fingers lift: glide the rest of the way (or back), no jump. */
private val Settle = spring<Float>(dampingRatio = 1f, stiffness = 140f)
private const val COMMIT = 0.33f

/**
 * A library list that resizes with a pinch. [itemAt] builds item i; [header] (count, sort, Play) sits above.
 * The pinch drives a seekable transition between the current size and the next one, with shared covers and
 * titles, so the change follows the fingers like Poweramp.
 */
@Composable
fun ZoomPane(
    kind: String, count: Int, keyOf: (Int) -> Any, itemAt: @Composable (Int) -> ZItem,
    header: (@Composable (inset: Dp) -> Unit)? = null, letter: ((Int) -> String?)? = null,
    pad: PaddingValues = PaddingValues(bottom = 24.dp),
) {
    val set by AppState.settings.collectAsState()
    val level = LibSize.level(kind, set)
    val levels = LibSize.levels(kind)
    val seek = remember(kind) { SeekableTransitionState(level) }
    // Settled size changed (pinch let go past the commit point, Sort menu, Settings): finish the animation there.
    // Size changed elsewhere (Sort menu, Settings): animate there. A pinch already drives the seek to its target.
    LaunchedEffect(level) { if (seek.targetState != level) seek.animateTo(level, tween(560, easing = FastOutSlowInEasing)) }
    val cur by rememberUpdatedState(level)
    val scope = rememberCoroutineScope()
    val transition = rememberTransition(seek, label = "zoom $kind")
    Box(
        Modifier.fillMaxSize().clipToBounds().pointerInput(kind, seek) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var zoom = 1f; var target = -1; var f = 0f; var two = false; var felt = false
                // The newest finger position only (conflated): one updater draws it, nothing is cancelled midway.
                var ch: Channel<Pair<Float, Int>>? = null; var job: Job? = null
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.changes.none { it.pressed }) { if (two) ev.changes.forEach { it.consume() }; break }
                    if (two) LibSize.pinching = true
                    if (ev.changes.count { it.pressed } < 2) { if (two) ev.changes.forEach { it.consume() }; continue }
                    // Two fingers: the list is ours until every finger lifts (no scrolling, taps or long presses).
                    two = true; LibSize.pinching = true
                    zoom *= ev.calculateZoom()
                    ev.changes.forEach { it.consume() }
                    val from = cur
                    val t = (from + if (zoom >= 1f) 1 else -1).coerceIn(0, levels.lastIndex)
                    // A full change takes a real pinch: fingers 1.8× apart, or 0.55× as close.
                    f = (if (zoom >= 1f) (zoom - 1f) / 0.8f else (1f - zoom) / 0.45f).coerceIn(0f, 1f)
                    if (t == from) { target = -1; continue }
                    if (t != target) { target = t; felt = false; LibSize.show(levels[t].name) }
                    // A click where letting go will keep the new size.
                    if (!felt && f >= COMMIT) { felt = true; Haptics.tick() } else if (felt && f < COMMIT) felt = false
                    if (ch == null) {
                        val c = Channel<Pair<Float, Int>>(Channel.CONFLATED); ch = c
                        job = scope.launch { for ((ff, tt) in c) seek.seekTo(ff, tt) }
                    }
                    ch!!.trySend(f to t)
                }
                if (two) {
                    LibSize.pinching = false; LibSize.pinchEnd = android.os.SystemClock.uptimeMillis()
                    val t = target
                    ch?.close(); val j = job
                    if (t >= 0 && f >= COMMIT) { LibSize.set(kind, t); scope.launch { j?.join(); seek.animateTo(t, Settle) } }
                    else scope.launch { j?.join(); seek.animateTo(seek.currentState, Settle) }
                }
            }
        },
    ) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            transition.AnimatedContent(
                Modifier.fillMaxSize(),
                transitionSpec = { (fadeIn(tween(300, easing = LinearEasing)) togetherWith fadeOut(tween(220, easing = LinearEasing))).using(null) },
                contentKey = { it },
            ) { l -> ZoomLevel(kind, levels[l], count, keyOf, itemAt, header, letter, pad, this@SharedTransitionLayout, this) }
        }
        PinchLabel()
    }
}

@Composable
private fun ZoomLevel(
    kind: String, z: LibSize.L, count: Int, keyOf: (Int) -> Any, itemAt: @Composable (Int) -> ZItem,
    header: (@Composable (Dp) -> Unit)?, letter: ((Int) -> String?)?, pad: PaddingValues,
    sts: SharedTransitionScope, avs: AnimatedVisibilityScope,
) {
    val off = if (header != null) 1 else 0
    val lab: ((Int) -> String?)? = letter?.let { lf -> { i: Int -> lf(i - off) } }
    val top = pad.calculateTopPadding(); val bottom = pad.calculateBottomPadding()
    // While changing size, lay out four screens of items so every song on screen has a place to travel to
    // (otherwise rows that would be off screen are never built, and their covers just pop or fade).
    val moving = avs.transition.currentState != EnterExitState.Visible || avs.transition.targetState != EnterExitState.Visible
    if (z.cols > 0 || z.twoCol) {
        val cols = if (z.twoCol) 2 else z.cols
        val gs = rememberAnchoredGrid(kind)
        val gap = if (z.twoCol) 8.dp else if (cols >= 4) 10.dp else 14.dp
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val card = (maxWidth - 40.dp - gap * (cols - 1)) / cols
            val tall = if (moving) Modifier.wrapContentHeight(Alignment.Top, unbounded = true).height(maxHeight * 4) else Modifier.fillMaxSize()
            LazyVerticalGrid(
                GridCells.Fixed(cols), modifier = tall, state = gs, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top, bottom = bottom),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(if (z.twoCol) 0.dp else 16.dp),
            ) {
                if (header != null) item(key = "~header", span = { GridItemSpan(maxLineSpan) }) { header(0.dp) }
                items(count, key = keyOf) { i ->
                    val it = itemAt(i)
                    if (z.twoCol) ZRow(it, z, sts, avs, 0.dp) else ZTile(it, card, cols, sts, avs)
                }
            }
            if (!moving) GridScrollBar(gs, lab)
        }
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        val ls = rememberAnchoredList(kind)
        val tall = if (moving) Modifier.wrapContentHeight(Alignment.Top, unbounded = true).height(maxHeight * 4) else Modifier.fillMaxSize()
        LazyColumn(tall, state = ls, contentPadding = PaddingValues(top = top, bottom = bottom)) {
            if (header != null) item(key = "~header") { header(20.dp) }
            items(count, key = keyOf) { i -> ZRow(itemAt(i), z, sts, avs, 20.dp) }
        }
        if (!moving) ListScrollBar(ls, lab)
    }
}

@Composable
private fun SharedTransitionScope.picMod(key: String, avs: AnimatedVisibilityScope): Modifier =
    Modifier.sharedElement(rememberSharedContentState("pic-$key"), avs, boundsTransform = Bounds)

@Composable
private fun SharedTransitionScope.textMod(key: String, avs: AnimatedVisibilityScope): Modifier =
    Modifier.sharedBounds(rememberSharedContentState(key), avs, boundsTransform = Bounds, resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds())

/** A list row: optional cover, title, then artist and time / format on one or two lines. */
@Composable
private fun ZRow(it: ZItem, z: LibSize.L, sts: SharedTransitionScope, avs: AnimatedVisibilityScope, inset: Dp) = with(sts) {
    Row(
        Modifier.fillMaxWidth().height(z.row)
            .then(if (it.picked) Modifier.background(C.Amber.copy(alpha = 0.10f)) else Modifier)
            .combinedClickable(onClick = { if (LibSize.tapOk()) it.onClick() }, onLongClick = it.onLong?.let { l -> { if (LibSize.tapOk()) l() } })
            .padding(start = inset, end = if (it.actions.isEmpty() || z.twoCol) inset else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (z.art > 0.dp) {
            val corner = if (z.art <= 32.dp) 6.dp else if (z.art <= 80.dp) 12.dp else 16.dp
            it.pic(picMod(it.key, avs), z.art, corner)
            Spacer(Modifier.width(if (z.art >= 80.dp) 16.dp else 12.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (z.lines == 3) 3.dp else 0.dp)) {
            Text(
                it.title, style = body(if (z.big) 19.sp else 15.sp, FontWeight.SemiBold, if (it.playing) C.Amber else C.TextHi),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = textMod("t-${it.key}", avs),
            )
            if (z.lines == 2) Row(verticalAlignment = Alignment.CenterVertically) {
                Sub(it, z, Modifier.weight(1f).then(textMod("s-${it.key}", avs)))
                Meta(it, z, textMod("m-${it.key}", avs))
            }
            if (z.lines == 3) {
                Sub(it, z, textMod("s-${it.key}", avs))
                Meta(it, z, textMod("m-${it.key}", avs))
            }
        }
        if (z.lines == 1) Meta(it, z, textMod("m-${it.key}", avs))
        if (it.actions.isNotEmpty() && !z.twoCol) More(it, 40.dp)
    }
}

@Composable
private fun Sub(it: ZItem, z: LibSize.L, m: Modifier) {
    if (it.sub.isNotBlank()) Text(it.sub, style = body(if (z.big) 14.sp else 12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
}

@Composable
private fun Meta(it: ZItem, z: LibSize.L, m: Modifier) {
    Row(m.padding(start = if (z.lines == 3) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (it.hiRes && !z.twoCol) {
            Text("HI-RES", style = mono(9.sp, FontWeight.Bold, C.AmberText), modifier = Modifier.background(C.Amber.copy(alpha = 0.12f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
            Spacer(Modifier.width(6.dp))
        }
        // Two columns: just the time, so the title has room (like Poweramp).
        val meta = if (z.twoCol) it.meta.substringBefore(" · ") else it.meta
        if (meta.isNotBlank()) Text(meta, style = mono(if (z.big) 12.sp else 11.sp, color = C.TextLow), maxLines = 1)
    }
}

/** A grid tile: cover, title, artist; ⋮ when there is room. */
@Composable
private fun ZTile(it: ZItem, size: Dp, cols: Int, sts: SharedTransitionScope, avs: AnimatedVisibilityScope) = with(sts) {
    val corner = if (cols >= 4) 10.dp else 14.dp
    val shape = RoundedCornerShape(corner)
    Column(Modifier.width(size).clip(shape).combinedClickable(onClick = { if (LibSize.tapOk()) it.onClick() }, onLongClick = it.onLong?.let { l -> { if (LibSize.tapOk()) l() } })) {
        Box {
            it.pic(picMod(it.key, avs).then(if (it.playing) Modifier.border(2.dp, C.Amber, shape) else Modifier), size, corner)
            if (it.picked) Box(Modifier.matchParentSize().background(C.Amber.copy(alpha = 0.35f), shape), contentAlignment = Alignment.Center) {
                Text("✓", style = body(22.sp, FontWeight.Bold, Color.Black))
            }
            if (it.hiRes && cols <= 2) Text(
                "HI-RES", style = mono(9.sp, FontWeight.Bold, C.AmberText),
                modifier = Modifier.padding(8.dp).background(Color(0xBF05060C), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp).align(Alignment.BottomStart),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Kept clear of the tile's rounded bottom corners, so no letter is cut.
            Column(Modifier.weight(1f).padding(start = 4.dp, end = if (cols <= 3 && it.actions.isNotEmpty()) 0.dp else 4.dp, top = 6.dp, bottom = corner / 2 + 2.dp)) {
                Text(
                    it.title, style = body(if (cols >= 4) 11.sp else if (cols == 1) 16.sp else 13.sp, FontWeight.Bold, if (it.playing) C.Amber else C.TextHi),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = textMod("t-${it.key}", avs),
                )
                if (it.sub.isNotBlank()) Text(
                    it.sub, style = body(if (cols == 1) 13.sp else 11.sp, color = C.TextMid),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = textMod("s-${it.key}", avs),
                )
            }
            if (cols <= 3 && it.actions.isNotEmpty()) More(it, 36.dp)
        }
    }
}

@Composable
private fun More(it: ZItem, size: Dp) {
    var menu by remember { mutableStateOf(false) }
    Box {
        PlainIconButton(I.More, "More for ${it.title}", { menu = true }, size = size, iconSize = 18.dp)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Color(0xFF171925)) {
            it.actions.forEach { a -> DropdownMenuItem(text = { Text(a.label, style = body(14.sp)) }, onClick = { menu = false; a.action() }) }
        }
    }
}

/** "Grid · 3 across" floats over the list while pinching, then fades. */
@Composable
fun BoxScope.PinchLabel() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(LibSize.shownAt) {
        if (LibSize.shownAt == 0) return@LaunchedEffect
        visible = true; delay(900); visible = false
    }
    AnimatedVisibility(visible, Modifier.align(Alignment.TopCenter).padding(top = 18.dp), enter = fadeIn(tween(90)), exit = fadeOut(tween(260))) {
        Text(
            LibSize.shown ?: "", style = body(14.sp, FontWeight.Bold, C.AmberText),
            modifier = Modifier.shadow(14.dp, RoundedCornerShape(20.dp)).background(Color(0xE6121420), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

/** − Medium cover + : one size step at a time, for one hand and screen readers. */
@Composable
fun SizeStepper(title: String, kind: String, s: AppSettings) {
    val l = LibSize.level(kind, s); val max = LibSize.levels(kind).lastIndex
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = body(13.sp, FontWeight.SemiBold))
            Text(LibSize.levels(kind)[l].name, style = body(12.sp, color = C.AmberText))
        }
        RoundButton(I.Minus, "Smaller $title", { LibSize.step(kind, -1) }, 40.dp, tint = if (l > 0) C.TextHi else C.TextLow)
        Spacer(Modifier.width(10.dp))
        RoundButton(I.Plus, "Bigger $title", { LibSize.step(kind, +1) }, 40.dp, tint = if (l < max) C.TextHi else C.TextLow)
    }
}

/** "6:18 · FLAC · ▶ 3" for a song row. */
fun songMeta(t: Track, plays: Int): String =
    listOfNotNull(fmtTime(t.durationMs), t.path.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..5 }, if (plays > 0) "▶ $plays" else null).joinToString(" · ")

/** "12 songs · 48:10 · 2015" for an album row. */
fun albumMeta(a: Album): String =
    listOfNotNull("${a.tracks.size} song${if (a.tracks.size == 1) "" else "s"}", fmtTime(a.tracks.sumOf { it.durationMs }), a.year.takeIf { it > 0 }?.toString()).joinToString(" · ")
