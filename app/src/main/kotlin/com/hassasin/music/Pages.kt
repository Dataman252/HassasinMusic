package com.hassasin.music

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs

/** 0 below [a], 1 above [b], an even curve between. */
internal fun ramp(x: Float, a: Float, b: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/** From 0 to 1 in the time 0..1, setting off with the speed [push] and standing still at the end. */
internal fun glide(s: Float, push: Float): Float = s * s * (3 - 2 * s) + push * s * (1 - s) * (1 - s)

/** False for a page that is kept ready behind the one on screen. */
val LocalPageLive = compositionLocalOf { true }

/** The id of the song playing now: a page that only marks it is not rebuilt with every step of the clock. */
@Composable
fun nowPlayingId(): Long? = remember { Playback.state.map { it.current?.id }.distinctUntilChanged() }.collectAsState(Playback.state.value.current?.id).value

/**
 * The movement between pages. One number, [way], runs from the page that is [here] (0) to the [other] one (1), and
 * everything on the screen (both pages, the cover and the title in flight, the small player) is drawn from it. A finger
 * can hold that number, so a page follows the finger, can be caught on its way, and goes back when it is let go early.
 */
object Pages {
    var here by mutableStateOf<Route>(Route.Home); private set
    var other by mutableStateOf<Route?>(null); private set
    /** The one of the two that lies deeper (a page opened from the other). */
    var deeper by mutableStateOf<Route?>(null); private set
    var way by mutableFloatStateOf(0f); private set
    /** The page underneath, kept ready so a swipe has it at once. */
    var kept by mutableStateOf<Route?>(null)
    /** A page that will probably be wanted in a moment (a finger came down on the small player). */
    var warm by mutableStateOf<Route?>(null)
    /** Where the page underneath zooms into: the album that was touched. */
    private var origin = TransformOrigin.Center
    /** The side a back swipe goes to: 1 right, -1 left, 0 none. */
    private var side = 0f
    private var goal = -1f
    private var speed = 0f
    /** How fast it moves now, ways per second. */
    private var pace = 0f
    var tick by mutableIntStateOf(0); private set
    var width = 1f; var height = 1f

    fun library(r: Route) = r == Route.Home || r is Route.Category || r is Route.AlbumDetail || r is Route.Tracks || r == Route.Folders || r == Route.Playlists || r is Route.PlaylistDetail
    private fun full(r: Route) = r == Route.Player || r == Route.Dj

    val moving get() = other != null

    /** The app went to [r]. */
    fun to(r: Route, forward: Boolean) {
        if (r == other) { if (goal != 1f) run(1f, 0f); return }
        if (r == here) { if (other != null && goal != 0f) run(0f, 0f); return }
        if (other != null) land(goal == 1f)
        if (r == here) return
        start(r, forward); run(1f, 0f)
    }

    /** A finger takes hold of the way to [r]. False: there is nowhere to go. */
    fun hold(r: Route, forward: Boolean, toSide: Float = 0f): Boolean {
        if (other == r) { side = toSide; goal = -1f; tick++; return true }
        if (other != null) land(goal == 1f)
        if (here == r) return false
        start(r, forward); side = toSide; tick++
        return true
    }

    fun drag(to: Float) { if (goal < 0f && other != null) way = to.coerceIn(0f, 1f) }

    /** Let go: on to the other page, or back; [v] in ways per second. */
    fun release(go: Boolean, v: Float = 0f) { if (goal < 0f && other != null) run(if (go) 1f else 0f, v.coerceIn(-9f, 9f)) }

    private fun start(r: Route, forward: Boolean) {
        other = r; deeper = if (forward) r else here; way = 0f; goal = -1f; side = 0f
        val a = CoverFlight.start(here, r, forward)
        origin = if (a == null) TransformOrigin.Center else TransformOrigin((a.x / width).coerceIn(0f, 1f), (a.y / height).coerceIn(0f, 1f))
        if (r == Route.Player) Tilt.live = 0f; pace = 0f
    }

    private fun run(g: Float, v: Float) { goal = g; speed = if (v != 0f) v else pace; tick++ }

    private fun land(there: Boolean) {
        val old = here; val o = other
        if (there && o != null) { here = o; kept = if (deeper == o && library(old)) old else if (kept == o) null else kept }
        CoverFlight.landed(there)
        other = null; deeper = null; way = 0f; goal = -1f; side = 0f; pace = 0f; warm = null
    }

    /** Runs to where it was sent, from wherever the finger left it. */
    suspend fun play() {
        val g = goal; if (g < 0f || other == null) return
        // It takes over the finger's speed and comes to a full stop at a set moment: no slow last stretch in which every pixel step shows.
        val from = way; val d = g - from
        if (abs(d) > 0.0005f) {
            val time = 0.22f + 0.20f * abs(d); val push = (speed * time / d).coerceIn(if (speed == 0f) 1.7f else 0.9f, 3f); var t0 = -1L
            while (goal == g) {
                val t = withFrameNanos { it }; if (t0 < 0) t0 = t - 8_000_000L
                val s = ((t - t0) / 1e9f / time).coerceAtMost(1f); val was = way; way = from + d * glide(s, push)
                pace = d * (glide(minOf(1f, s + 0.01f), push) - glide(s, push)) / (0.01f * time); if (s >= 1f) break
                if (was == way && s > 0.9f) break
            }
        }
        if (goal == g) { val player = (if (g == 1f) other else here) == Route.Player; land(g == 1f); if (!player) Tilt.live = 1f else if (Tilt.live < 1f) animate(Tilt.live, 1f, animationSpec = tween(700)) { v, _ -> Tilt.live = v } }
    }

    /** How much of the deeper page is there, 0..1. */
    fun depth(): Float = if (deeper == other) way else 1f - way

    /** How a page stands at this moment. */
    fun GraphicsLayerScope.pose(r: Route) {
        // Until the landed cover has melted away the page stays one finished picture too.
        val o = other ?: run { if (r == here && CoverFlight.rest != null) compositingStrategy = CompositingStrategy.Offscreen; return }
        if (r != here && r != o) return
        val u = depth().coerceIn(0f, 1f)
        // Each page moves as one finished picture: nothing in it is drawn again, and its letters cannot tremble.
        compositingStrategy = CompositingStrategy.Offscreen
        if (deeper == Route.Player) {
            // The player fades over the library, which comes closer underneath; the cover and the title fly between them.
            if (r == deeper) { alpha = ramp(u, 0.38f, 0.86f); translationY = (1 - u) * size.height * 0.04f }
            else { val s = 1f - 0.10f * u; scaleX = s; scaleY = s }
        } else {
            // In depth: the page that opens grows out of the one underneath, which moves past the eye.
            transformOrigin = TransformOrigin((MARGIN + origin.pivotFractionX) / (1 + 2 * MARGIN), (MARGIN + origin.pivotFractionY) / (1 + 2 * MARGIN))
            if (r == deeper) { alpha = ramp(u, 0.04f, 0.52f); val s = 0.90f + 0.10f * u; scaleX = s; scaleY = s; translationX = side * (1 - u) * size.width * 0.05f }
            else { val s = 1f + 0.18f * u; scaleX = s; scaleY = s }
        }
    }

    /** How far the small player is out of the picture: it has no place on the player and in DJ mode. */
    fun barGone(): Float {
        val a = full(here); val o = other ?: return if (a) 1f else 0f; val b = full(o)
        return if (a == b) (if (a) 1f else 0f) else if (b) ramp(way, 0.30f, 0.90f) else 1f - ramp(way, 0.45f, 1f)
    }
    fun barWanted(): Boolean = !full(here) || other?.let { !full(it) } == true
}

/** Where Back would go, and if that is a way forward (from the library's first page to the player). */
private fun Nav.backTo(hasSong: Boolean): Pair<Route, Boolean>? = when {
    stack.size == 1 -> if (hasSong) Route.Player to true else null
    top.isSheet -> null
    else -> (stack.toList().dropLast(1).lastOrNull { !it.isSheet } ?: Route.Home) to false
}

/** Shows the page on top of [nav], and moves between pages. */
@Composable
fun PageHost(nav: Nav, hasSong: Boolean, page: @Composable (Route) -> Unit) {
    val base = nav.base
    val depth = nav.stack.count { !it.isSheet }
    val last = remember { intArrayOf(depth) }; val was = remember { arrayOf<Route?>(null) }
    if (base != was[0] || Pages.other == null && Pages.here != base) Pages.to(base, depth >= last[0])
    last[0] = depth; was[0] = base
    LaunchedEffect(Pages.tick) { Pages.play(); if (Pages.other == null && nav.base != Pages.here) Pages.to(nav.base, true) }
    // The page underneath is made ready a moment after this one has come to rest.
    val under = if (base == Route.Player) nav.libraryUnder() else nav.backTo(false)?.first
    LaunchedEffect(base, under) {
        val u = under?.takeIf { Pages.library(it) && it != base }
        if (Pages.kept != u && Pages.kept != Pages.other) { if (Pages.other == null) Pages.kept = null; delay(900); Pages.kept = u }
    }
    val holder = rememberSaveableStateHolder()
    val shown = listOfNotNull(Pages.kept, Pages.here, Pages.other, Pages.warm).distinct()
    val before = remember { mutableSetOf<Route>() }
    LaunchedEffect(shown) { (before - shown.toSet() - nav.stack.toSet()).forEach { holder.removeState(it.toString()); before -= it }; before += shown }
    val song by rememberUpdatedState(hasSong)
    // Back follows the finger where the phone shows it, and runs by itself everywhere else.
    val playerOnLibrary = nav.stack.size == 2 && nav.stack.last() == Route.Player
    PredictiveBackHandler(enabled = (nav.stack.size > 1 && !playerOnLibrary) || (nav.stack.size == 1 && hasSong)) { events ->
        val to = nav.backTo(song); var held = false
        try {
            events.collect { e ->
                if (!held && to != null && e.progress > 0f) held = Pages.hold(to.first, to.second, if (e.swipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 1f else -1f)
                if (held) Pages.drag(e.progress * 0.45f)
            }
            if (held) Pages.release(true, 1.5f)
            if (nav.stack.size == 1) nav.go(Route.Player) else nav.back()
        } catch (e: CancellationException) { if (held) Pages.release(false); throw e }
    }
    Box(
        Modifier.fillMaxSize().onSizeChanged { Pages.width = it.width.toFloat(); Pages.height = it.height.toFloat() }
            // Inside the library a swipe to the right anywhere goes back, with the page under the finger.
            .pointerInput(nav) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val r = nav.top
                    if (nav.stack.size < 2 || !(Pages.library(r) || r == Route.Search) || Select.active) return@awaitEachGesture
                    var over = 0f
                    val c = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, o -> if (o > 0) { over = o; ch.consume() } } ?: return@awaitEachGesture
                    val to = nav.backTo(false)?.first ?: return@awaitEachGesture
                    if (!Pages.hold(to, false, 1f)) return@awaitEachGesture
                    val t = VelocityTracker(); t.addPosition(c.uptimeMillis, c.position)
                    var dx = over; val full = size.width * 0.75f; var felt = false
                    val done = horizontalDrag(c.id) { ch ->
                        dx += ch.positionChange().x; t.addPosition(ch.uptimeMillis, ch.position); ch.consume(); Pages.drag(dx / full)
                        val past = dx / full > 0.33f; if (past != felt) { felt = past; Haptics.tick(0.7f) }
                    }
                    val v = t.calculateVelocity().x
                    if (done && (v > 500.dp.toPx() || dx / full > 0.33f && v > -300.dp.toPx())) { Pages.release(true, v / full); nav.back() } else Pages.release(false, v / full)
                }
            },
    ) {
        shown.forEach { r ->
            key(r) {
                val size = remember { IntArray(2) }
                Box(
                    Modifier.fillMaxSize().zIndex(if (r == Pages.deeper) 1f else 0f)
                        // A page that is only kept ready stands beside the screen.
                        // Its picture reaches past the screen on all sides, so no frame shows while it stands smaller.
                        .layout { m, c ->
                            val w = c.maxWidth; val h = c.maxHeight; size[0] = w; size[1] = h; val mx = (w * MARGIN).toInt(); val my = (h * MARGIN).toInt()
                            val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w + 2 * mx, h + 2 * my))
                            layout(w, h) { p.place((if (r == Pages.here || r == Pages.other) 0 else ASIDE * w) - mx, -my) }
                        }
                        .graphicsLayer { with(Pages) { pose(r) } }
                        .layout { m, c ->
                            val w = size[0]; val h = size[1]
                            val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                            layout(c.maxWidth, c.maxHeight) { p.place((w * MARGIN).toInt(), (h * MARGIN).toInt()) }
                        },
                ) {
                    CompositionLocalProvider(LocalPageLive provides (r == base)) {
                        if (r == Route.Player || r == Route.Dj) page(r) else holder.SaveableStateProvider(r.toString()) { page(r) }
                    }
                }
            }
        }
    }
}

internal const val ASIDE = 3
/** How far a page's picture reaches past the screen, in parts of its size. */
internal const val MARGIN = 0.08f

/**
 * A list that is kept ready behind the player follows the music: when the song changes there, [at] gives its place
 * in the list and [scroll] goes to it, so the cover can fly home to its own row.
 */
@Composable
fun FollowSong(at: (Long) -> Int, scroll: suspend (Int) -> Unit) {
    val live = LocalPageLive.current; val now = nowPlayingId()
    val seen = remember { arrayOf<Any?>(if (live) now else "new") }
    LaunchedEffect(live, now) {
        if (live) seen[0] = now
        else if (now != null && seen[0] != now) { seen[0] = now; val i = at(now); if (i >= 0) runCatching { scroll(i) }.onFailure { if (it is CancellationException) throw it } }
    }
}
