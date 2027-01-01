@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.hassasin.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pinch the library to resize it, the way Poweramp does (measured on a phone, Dec 2026):
 * one size per pinch, and the list morphs under the fingers while pinching: each cover travels and grows or
 * shrinks to its new place, and the text slides with it. Let go past a third of the way and it glides on to the
 * new size; before that it glides back. Songs: two columns of titles, titles only, roomy titles, title + artist,
 * small / medium / large cover, then grids 4, 3, 2 across (and 1 across, which Poweramp does not have).
 * Albums and Artists: the same without the two columns. Each keeps its own size.
 *
 * How the morph stays smooth: when a pinch starts, the place of every visible item is worked out for both sizes
 * (the layouts are plain rows and grids, so this is arithmetic), and a light copy of those items is built once.
 * Each frame then only moves and scales those copies (no layout, no recomposition), so it keeps up with the
 * fingers. At the end the real list is shown at exactly the place the copies ended.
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

    /** Text area under a grid cover; fixed, so every tile (and the morph) knows its height. */
    fun tileText(cols: Int): Dp = when (cols) { 4 -> 48.dp; 1 -> 62.dp; else -> 54.dp }

    /** Where each list was scrolled to (first visible item and its offset), so changing size keeps your place. */
    val anchor = HashMap<String, Int>()
    val anchorOff = HashMap<String, Int>()
    /** The measured height of the header above the songs (count, sort, Play), in px. */
    val headerH = HashMap<String, Int>()

    // Taps are ignored during a pinch and just after it, so lifting the fingers never plays a song.
    @Volatile var pinching = false
    @Volatile var pinchEnd = 0L
    fun tapOk() = !pinching && android.os.SystemClock.uptimeMillis() - pinchEnd > 350

    // The floating size name while pinching.
    var shown by mutableStateOf<String?>(null)
    var shownAt by mutableIntStateOf(0)
    fun show(name: String) { shown = name; shownAt++ }

    /** Saves the size of [kind]. */
    fun set(kind: String, n: Int) {
        val s0 = AppState.settings.value
        val v = n.coerceIn(0, levels(kind).lastIndex)
        val s1 = when (kind) { "albums" -> s0.copy(albumZoom = v); "artists" -> s0.copy(artistZoom = v); else -> s0.copy(songZoom = v) }
        if (s1 != s0) AppState.update { s1 }
    }

    /** One step without pinching (Sort menu, Settings): +1 = bigger, -1 = smaller. The list morphs to it. */
    fun step(kind: String, d: Int) {
        val l = level(kind); val n = (l + d).coerceIn(0, levels(kind).lastIndex)
        if (n != l) Haptics.tick()
        set(kind, n); show(levels(kind)[n].name)
    }
}

/** One thing in a resizable library list: a song, an album or an artist. */
class ZItem(
    val key: String, val title: String, val sub: String, val meta: String,
    val hiRes: Boolean = false, val playing: Boolean = false, val picked: Boolean = false,
    val onClick: () -> Unit, val onLong: (() -> Unit)? = null, val actions: List<MenuAction> = emptyList(),
    val pic: @Composable (Modifier, Dp, Dp) -> Unit,
) {
    /** Songs: where their cover and words are, for the flight to the player and back. */
    fun place(corner: Dp) = if (key[0] == 's' && !LibSize.pinching) Modifier.coverPlace("pic:$key", corner) else Modifier
    fun words(sp: Float) = if (key[0] == 's' && !LibSize.pinching) Modifier.wordsPlace("txt:$key", sp) else Modifier

    /** The same item without its picture (the morph draws the pictures itself). */
    fun blank() = ZItem(key, title, sub, meta, hiRes, playing, picked, {}, null, actions) { m, s, _ -> Spacer(m.size(s)) }
}

/** The places of items at one size, in px, worked out from the size alone. Item tops include the top padding. */
private class Geo(private val z: LibSize.L, w: Float, val top: Float, hh: Float, val header: Boolean, private val d: Density, val count: Int) {
    private fun px(v: Dp) = with(d) { v.toPx() }
    private val grid = z.cols > 0
    val list = !grid && !z.twoCol
    val cols = if (z.twoCol) 2 else if (grid) z.cols else 1
    private val side = px(20.dp)
    private val gapH = px(if (z.twoCol) 8.dp else if (cols >= 4) 10.dp else 14.dp)
    val gapV = if (grid) px(16.dp) else 0f
    val cellW = if (list) w else (w - 2 * side - gapH * (cols - 1)) / cols
    val rowH = if (grid) cellW + px(LibSize.tileText(cols)) else px(z.row)
    private val first = top + (if (header) hh + gapV else 0f)
    val pitch = rowH + gapV
    private val art = px(z.art)
    private val textX = side + (if (art > 0f) art + px(if (z.art >= 80.dp) 16.dp else 12.dp) else 0f)
    private val dp4 = px(4.dp); private val dp14 = px(14.dp)
    private val off = if (header) 1 else 0

    fun rowTop(i: Int) = first + (i / cols) * pitch
    fun x(i: Int) = if (list) 0f else side + (i % cols) * (cellW + gapH)
    /** Cover: left, top, size. Sizes without covers: a point at the row's left middle (covers grow from there). */
    fun cover(i: Int): FloatArray = when {
        grid -> floatArrayOf(x(i), rowTop(i), cellW)
        list && art > 0f -> floatArrayOf(side, rowTop(i) + (rowH - art) / 2, art)
        else -> floatArrayOf(if (list) side else x(i), rowTop(i) + rowH / 2, 0f)
    }
    /** Where the title starts: the point the text slides between sizes. */
    fun text(i: Int): Offset = if (grid) Offset(x(i) + dp4, rowTop(i) + cellW + dp14) else Offset(if (list) textX else x(i), rowTop(i) + rowH / 2)
    /** Scroll (px of content above the screen) for a lazy list at [index] + [offset]. */
    fun scrollOf(index: Int, offset: Int): Float = (if (header && index == 0) top else rowTop((index - off).coerceAtLeast(0))) + offset - top
    /** The lazy list position (index, offset) that shows scroll [s]. */
    fun stateOf(s: Float): Pair<Int, Int> {
        val y = s + top
        if (header && y < first - gapV) return 0 to (y - top).roundToInt().coerceAtLeast(0)
        val r = floor((y - first) / pitch).toInt().coerceAtLeast(0)
        return (off + r * cols) to (y - (first + r * pitch)).roundToInt().coerceIn(0, rowH.roundToInt())
    }
    fun maxScroll(viewH: Float, bottom: Float) = max(0f, first + ((count + cols - 1) / cols) * pitch - gapV + bottom - viewH)
    /** The first item at or under scroll [s] (or -1 while the header is at the top). */
    fun itemAt(s: Float): Int { val y = s + top; return if (header && y < first - gapV) -1 else (floor((y - first) / pitch).toInt().coerceAtLeast(0) * cols).coerceAtMost(count - 1) }
    fun range(s: Float, viewH: Float): IntRange {
        val r0 = floor((s + top - first) / pitch).toInt().coerceAtLeast(0)
        val r1 = floor((s + top + viewH - first) / pitch).toInt().coerceAtLeast(0)
        return (r0 * cols)..minOf(count - 1, (r1 + 1) * cols - 1)
    }
}

/** One morph from size [from] to [to]: both layouts, both scrolls, and the items to draw. */
private class Morph(val from: Int, val to: Int, val a: Geo, val b: Geo, val sA: Float, val sB: Float, val range: IntRange)

private const val COMMIT = 0.33f
/** After the fingers lift: a slow, even glide the rest of the way (or back). */
private val Settle = spring<Float>(dampingRatio = 1f, stiffness = 60f)

/**
 * A library list that resizes with a pinch. [itemAt] builds item i; [header] (count, sort, Play) sits above.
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
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // The size the real list shows; the morph (if any) runs from it to the next.
    var shown by remember(kind) { mutableIntStateOf(level) }
    var morph by remember(kind) { mutableStateOf<Morph?>(null) }
    var p by remember(kind) { mutableFloatStateOf(0f) }
    var glide by remember(kind) { mutableStateOf<Job?>(null) }
    val top = with(density) { pad.calculateTopPadding().toPx() }
    val bottom = with(density) { pad.calculateBottomPadding().toPx() }
    val shownNow by rememberUpdatedState(shown)

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val w = constraints.maxWidth.toFloat(); val viewH = constraints.maxHeight.toFloat()
        fun geo(l: Int) = Geo(levels[l], w, top, (LibSize.headerH[kind] ?: 0).toFloat(), header != null, density, count)
        fun begin(from: Int, to: Int) {
            glide?.cancel(); glide = null
            val a = geo(from); val b = geo(to)
            val sA = a.scrollOf(LibSize.anchor[kind] ?: 0, LibSize.anchorOff[kind] ?: 0)
            // Keep the item at the top of the screen in place (by its share of a row), like Poweramp.
            val i = a.itemAt(sA)
            val sB = (if (i < 0) sA else b.rowTop(i) - top + (sA - (a.rowTop(i) - top)) * b.pitch / a.pitch)
                .coerceIn(0f, b.maxScroll(viewH, bottom))
            val ra = a.range(sA, viewH); val rb = b.range(sB, viewH)
            morph = Morph(from, to, a, b, sA, sB, minOf(ra.first, rb.first)..maxOf(ra.last, rb.last))
            p = 0f
        }
        suspend fun finish(keep: Boolean) {
            val m = morph ?: return
            if (keep) {
                val (idx, off) = m.b.stateOf(m.sB)
                LibSize.anchor[kind] = idx; LibSize.anchorOff[kind] = off
                shown = m.to
                LibSize.set(kind, m.to)
                // Let the real list lay out at the new size before the copies go away.
                withFrameNanos { }; withFrameNanos { }
            }
            morph = null; p = 0f
        }

        // Size changed elsewhere (Sort menu, Settings): morph there at an even pace.
        LaunchedEffect(level) {
            if (level != shown && morph == null) {
                begin(shown, level)
                animate(0f, 1f, animationSpec = tween(650, easing = FastOutSlowInEasing)) { v, _ -> p = v }
                finish(true)
            }
        }

        Box(
            Modifier.fillMaxSize().pointerInput(kind) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var zoom = 1f; var target = -1; var f = 0f; var two = false; var felt = false
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.none { it.pressed }) { if (two) ev.changes.forEach { it.consume() }; break }
                        if (ev.changes.count { it.pressed } < 2) { if (two) ev.changes.forEach { it.consume() }; continue }
                        // Two fingers: the list is ours until every finger lifts (no scrolling, taps or long presses).
                        two = true; LibSize.pinching = true
                        zoom *= ev.calculateZoom()
                        ev.changes.forEach { it.consume() }
                        val from = shownNow
                        val t = (from + if (zoom >= 1f) 1 else -1).coerceIn(0, levels.lastIndex)
                        // A full change takes a real pinch: fingers 1.8× apart, or 0.55× as close.
                        f = (if (zoom >= 1f) (zoom - 1f) / 0.8f else (1f - zoom) / 0.45f).coerceIn(0f, 1f)
                        if (t == from) { if (morph != null) { morph = null; p = 0f }; target = -1; continue }
                        if (t != target || morph?.to != t) { target = t; felt = false; begin(from, t); LibSize.show(levels[t].name) }
                        // A click where letting go keeps the new size.
                        if (!felt && f >= COMMIT) { felt = true; Haptics.tick() } else if (felt && f < COMMIT) felt = false
                        p = f
                    }
                    if (two) {
                        LibSize.pinching = false; LibSize.pinchEnd = android.os.SystemClock.uptimeMillis()
                        if (morph != null) {
                            val keep = target >= 0 && f >= COMMIT
                            glide = scope.launch {
                                animate(p, if (keep) 1f else 0f, animationSpec = Settle) { v, _ -> p = v }
                                finish(keep)
                            }
                        }
                    }
                }
            },
        ) {
            // The real list, hidden while the copies morph.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (morph == null) 1f else 0f }) {
                key(shown) { ZoomLevel(kind, levels[shown], count, keyOf, itemAt, header, letter, pad) }
            }
            morph?.let { m -> MorphLayer(m, levels, itemAt, header, top) { p } }
            PinchLabel()
        }
    }
}

/** The light copies: each item's text at both sizes (crossfading as it slides) and its cover moving between them. */
@Composable
private fun MorphLayer(m: Morph, levels: List<LibSize.L>, itemAt: @Composable (Int) -> ZItem, header: (@Composable (Dp) -> Unit)?, top: Float, p: () -> Float) {
    val d = LocalDensity.current
    fun dp(v: Float) = with(d) { v.toDp() }
    Box(Modifier.fillMaxSize()) {
        // The header (count, sort, Play) rides along with the list.
        if (header != null) Box(Modifier.offset { val v = p(); IntOffset(0, (top - m.sA + (m.sA - m.sB) * v).roundToInt()) }) { header(20.dp) }
        for (i in m.range) key(i) {
            val blank = itemAt(i).blank()
            for (isA in listOf(true, false)) {
                val g = if (isA) m.a else m.b; val s = if (isA) m.sA else m.sB
                val og = if (isA) m.b else m.a; val os = if (isA) m.sB else m.sA
                val z = levels[if (isA) m.from else m.to]
                val here = g.text(i); val there = og.text(i)
                val dx = there.x - here.x; val dy = (there.y - os) - (here.y - s)
                val x0 = g.x(i); val y0 = g.rowTop(i) - s
                Box(
                    Modifier
                        .offset {
                            // A's text slides towards B's place as p grows; B's text arrives from A's place.
                            val q = if (isA) p() else p() - 1f
                            IntOffset((x0 + dx * (if (isA) q else -q)).roundToInt().let { if (isA) it else (x0 - dx * (1f - p())).roundToInt() },
                                (y0 + dy * (if (isA) q else 0f)).roundToInt().let { if (isA) it else (y0 - dy * (1f - p())).roundToInt() })
                        }
                        .size(dp(g.cellW), dp(g.rowH))
                        .graphicsLayer {
                            val v = p()
                            alpha = if (isA) (1f - v / 0.6f).coerceIn(0f, 1f) else ((v - 0.4f) / 0.6f).coerceIn(0f, 1f)
                        },
                ) {
                    if (z.cols > 0) ZTile(blank, dp(g.cellW), z.cols) else ZRow(blank, z, if (z.twoCol) 0.dp else 20.dp)
                }
            }
        }
        for (i in m.range) key("c$i") {
            val ca = m.a.cover(i).also { it[1] -= m.sA }; val cb = m.b.cover(i).also { it[1] -= m.sB }
            val big = max(ca[2], cb[2])
            if (big > 0f) {
                val item = itemAt(i)
                val corner = if (big >= with(d) { 150.dp.toPx() }) 14.dp else if (big >= with(d) { 80.dp.toPx() }) 12.dp else 8.dp
                Box(
                    Modifier
                        .offset { val v = p(); IntOffset((ca[0] + (cb[0] - ca[0]) * v).roundToInt(), (ca[1] + (cb[1] - ca[1]) * v).roundToInt()) }
                        .graphicsLayer {
                            val v = p(); val sz = ca[2] + (cb[2] - ca[2]) * v
                            scaleX = sz / big; scaleY = sz / big; transformOrigin = TransformOrigin(0f, 0f)
                        },
                ) { item.pic(Modifier, dp(big), corner) }
            }
        }
    }
}

/** The real list at one size. */
@Composable
private fun ZoomLevel(
    kind: String, z: LibSize.L, count: Int, keyOf: (Int) -> Any, itemAt: @Composable (Int) -> ZItem,
    header: (@Composable (Dp) -> Unit)?, letter: ((Int) -> String?)?, pad: PaddingValues,
) {
    val off = if (header != null) 1 else 0
    val lab: ((Int) -> String?)? = letter?.let { lf -> { i: Int -> lf(i - off) } }
    val top = pad.calculateTopPadding(); val bottom = pad.calculateBottomPadding()
    val head: (@Composable (Dp) -> Unit)? = header?.let { h -> @Composable { inset: Dp -> Box(Modifier.onSizeChanged { LibSize.headerH[kind] = it.height }) { h(inset) } } }
    if (z.cols > 0 || z.twoCol) {
        val cols = if (z.twoCol) 2 else z.cols
        val gs = rememberAnchoredGrid(kind)
        FollowSong({ id -> if (kind == "albums" || kind == "artists") -1 else (0 until count).firstOrNull { keyOf(it) == id }?.plus(off) ?: -1 }) { i ->
            val l = gs.layoutInfo; val v = l.visibleItemsInfo.firstOrNull { it.index == i }
            if (v == null || v.offset.y < 0 || v.offset.y + v.size.height > l.viewportEndOffset) gs.scrollToItem(i, -l.viewportEndOffset / 3)
        }
        val gap = if (z.twoCol) 8.dp else if (cols >= 4) 10.dp else 14.dp
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val card = (maxWidth - 40.dp - gap * (cols - 1)) / cols
            LazyVerticalGrid(
                GridCells.Fixed(cols), state = gs, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = top, bottom = bottom),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(if (z.twoCol) 0.dp else 16.dp),
            ) {
                if (head != null) item(key = "~header", span = { GridItemSpan(maxLineSpan) }) { head(0.dp) }
                items(count, key = keyOf) { i ->
                    val it = itemAt(i)
                    if (z.twoCol) ZRow(it, z, 0.dp) else ZTile(it, card, cols)
                }
            }
            GridScrollBar(gs, lab)
        }
    } else Box(Modifier.fillMaxSize()) {
        val ls = rememberAnchoredList(kind)
        FollowSong({ id -> if (kind == "albums" || kind == "artists") -1 else (0 until count).firstOrNull { keyOf(it) == id }?.plus(off) ?: -1 }) { i -> ls.bringIn(i) }
        LazyColumn(state = ls, contentPadding = PaddingValues(top = top, bottom = bottom)) {
            if (head != null) item(key = "~header") { head(20.dp) }
            items(count, key = keyOf) { i -> ZRow(itemAt(i), z, 20.dp) }
        }
        ListScrollBar(ls, lab)
    }
}

/** A list row: optional cover, title, then artist and time / format on one or two lines. */
@Composable
private fun ZRow(it: ZItem, z: LibSize.L, inset: Dp) {
    Row(
        Modifier.fillMaxWidth().height(z.row)
            .then(if (it.picked) Modifier.background(C.Amber.copy(alpha = 0.10f)) else Modifier)
            .combinedClickable(onClick = { if (LibSize.tapOk()) it.onClick() }, onLongClick = it.onLong?.let { l -> { if (LibSize.tapOk()) l() } })
            .padding(start = inset, end = if (it.actions.isEmpty() || z.twoCol) inset else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (z.art > 0.dp) {
            val corner = if (z.art <= 32.dp) 6.dp else if (z.art <= 80.dp) 12.dp else 16.dp
            it.pic(it.place(corner), z.art, corner)
            Spacer(Modifier.width(if (z.art >= 80.dp) 16.dp else 12.dp))
        }
        Column(Modifier.weight(1f).then(it.words(if (z.big) 19f else 15f)), verticalArrangement = Arrangement.spacedBy(if (z.lines == 3) 3.dp else 0.dp)) {
            Text(it.title, style = body(if (z.big) 19.sp else 15.sp, FontWeight.SemiBold, if (it.playing) C.Amber else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (z.lines == 2) Row(verticalAlignment = Alignment.CenterVertically) {
                Sub(it, z, Modifier.weight(1f))
                Meta(it, z)
            }
            if (z.lines == 3) { Sub(it, z, Modifier); Meta(it, z) }
        }
        if (z.lines == 1) Meta(it, z)
        if (it.actions.isNotEmpty() && !z.twoCol) More(it, 40.dp)
    }
}

@Composable
private fun Sub(it: ZItem, z: LibSize.L, m: Modifier) {
    if (it.sub.isNotBlank()) Text(it.sub, style = body(if (z.big) 14.sp else 12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
}

@Composable
private fun Meta(it: ZItem, z: LibSize.L) {
    Row(Modifier.padding(start = if (z.lines == 3) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (it.hiRes && !z.twoCol) {
            Text("HI-RES", style = mono(9.sp, FontWeight.Bold, C.AmberText), modifier = Modifier.background(C.Amber.copy(alpha = 0.12f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
            Spacer(Modifier.width(6.dp))
        }
        // Two columns: just the time, so the title has room (like Poweramp).
        val meta = if (z.twoCol) it.meta.substringBefore(" · ") else it.meta
        if (meta.isNotBlank()) Text(meta, style = mono(if (z.big) 12.sp else 11.sp, color = C.TextLow), maxLines = 1)
    }
}

/** A grid tile: cover, title, artist; ⋮ when there is room. Fixed height, so the morph knows where it sits. */
@Composable
private fun ZTile(it: ZItem, size: Dp, cols: Int) {
    val corner = if (cols >= 4) 10.dp else 14.dp
    val shape = RoundedCornerShape(corner)
    Column(
        Modifier.width(size).height(size + LibSize.tileText(cols)).clip(shape)
            .combinedClickable(onClick = { if (LibSize.tapOk()) it.onClick() }, onLongClick = it.onLong?.let { l -> { if (LibSize.tapOk()) l() } }),
    ) {
        Box {
            it.pic(it.place(corner).then(if (it.playing) Modifier.border(2.dp, C.Amber, shape) else Modifier), size, corner)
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
            Column(Modifier.weight(1f).padding(start = 4.dp, end = if (cols <= 3 && it.actions.isNotEmpty()) 0.dp else 4.dp, top = 6.dp).then(it.words(if (cols >= 4) 11f else if (cols == 1) 16f else 13f))) {
                Text(it.title, style = body(if (cols >= 4) 11.sp else if (cols == 1) 16.sp else 13.sp, FontWeight.Bold, if (it.playing) C.Amber else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (it.sub.isNotBlank()) Text(it.sub, style = body(if (cols == 1) 13.sp else 11.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    listOfNotNull(fmtTime(t.durationMs), t.path.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..5 }, Channels.tag(t.channels), if (plays > 0) "▶ $plays" else null).joinToString(" · ")

/** "12 songs · 48:10 · 2015" for an album row. */
fun albumMeta(a: Album): String =
    listOfNotNull("${a.tracks.size} song${if (a.tracks.size == 1) "" else "s"}", fmtTime(a.tracks.sumOf { it.durationMs }), a.year.takeIf { it > 0 }?.toString()).joinToString(" · ")
