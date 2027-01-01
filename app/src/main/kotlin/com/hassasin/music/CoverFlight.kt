package com.hassasin.music

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The cover travels: from the small player up into Now playing and back, from an album in the library to its page and
 * back. Places on the screen say where their cover is ([coverPlace]); one light picture flies between two of them while
 * the pages change underneath, so nothing heavy has to move.
 */
object CoverFlight {
    private class Place(val at: LayoutCoordinates, val corner: Dp, val pic: Bitmap?)
    private val places = object : LinkedHashMap<String, Place>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Place>) = size > 90 }
    class Flight(val pic: Bitmap, val from: Rect, val corner: Dp, val to: String, val source: String)

    var now by mutableStateOf<Flight?>(null)

    /** How far it is, 0..1. */
    var way by mutableFloatStateOf(0f)

    fun put(key: String, at: LayoutCoordinates, corner: Dp, pic: Bitmap?) { places[key] = Place(at, corner, pic) }
    fun rect(key: String): Rect? = places[key]?.at?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }?.takeIf { it.width > 1 }
    fun corner(key: String): Dp = places[key]?.corner ?: 0.dp

    /** Starts when the old page is still there; without a picture or a place the pages change as they always did. */
    fun go(from: String, to: String, pic: Bitmap?) { val r = rect(from); val b = places[from]?.pic ?: pic; way = 0f; now = if (b == null || b.isRecycled || r == null) null else Flight(b, r, corner(from), to, from) }

    /** From page [a] to page [b]. */
    fun pages(a: Route, b: Route) {
        val cover = { Playback.state.value.current?.let(::albumOf)?.let { ArtRepo.cachedBitmap(it) } }
        fun album(key: String) = AppState.library.value.albums.firstOrNull { it.key == key }?.let { ArtRepo.cachedBitmap(it) }
        when {
            b == Route.Player && a != Route.Dj -> go("mini", "player", cover())
            a == Route.Player && b != Route.Dj -> go("player", "mini", cover())
            b is Route.AlbumDetail -> go("card:${b.key}", "album:${b.key}", album(b.key))
            a is Route.AlbumDetail -> go("album:${a.key}", "card:${a.key}", album(a.key))
            else -> now = null
        }
    }
}

/** This is where the cover called [key] is ([pic]: the picture, when it is at hand). It stays out of sight until the one in flight lands on it. */
fun Modifier.coverPlace(key: String, corner: Dp, pic: Bitmap? = null) = onGloballyPositioned { CoverFlight.put(key, it, corner, pic) }
    .drawWithContent { val f = CoverFlight.now; if (f == null || f.source != key && (f.to != key || CoverFlight.way > 0.97f)) drawContent() }

/** Draws the cover in flight, above every page. */
@Composable
fun CoverFlightLayer() {
    val f = CoverFlight.now ?: return
    val img = remember(f) { f.pic.asImageBitmap() }; val path = remember { Path() }
    LaunchedEffect(f) {
        // The new page needs a frame or two to be laid out.
        var n = 0; while (CoverFlight.rect(f.to) == null && n++ < 10) withFrameNanos { }
        if (CoverFlight.rect(f.to) != null) Animatable(0f).animateTo(1f, spring(dampingRatio = 0.92f, stiffness = 170f, visibilityThreshold = 0.002f)) { if (CoverFlight.now === f) CoverFlight.way = value }
        if (CoverFlight.now === f) CoverFlight.now = null
    }
    Canvas(Modifier.fillMaxSize()) {
        val v = CoverFlight.way; val to = CoverFlight.rect(f.to) ?: if (v == 0f) f.from else return@Canvas
        val x = v.coerceAtMost(1.02f); fun mid(a: Float, b: Float) = a + (b - a) * x
        val r = Rect(mid(f.from.left, to.left), mid(f.from.top, to.top), mid(f.from.right, to.right), mid(f.from.bottom, to.bottom)); if (r.width < 1 || r.height < 1) return@Canvas
        // It hands over to the real cover underneath in the last part of the way.
        val alpha = (1 - (v - 0.97f) / 0.03f).coerceIn(0f, 1f); val c = mid(f.corner.toPx(), CoverFlight.corner(f.to).toPx()).coerceAtLeast(0f)
        path.reset(); path.addRoundRect(RoundRect(r, CornerRadius(c)))
        // Filled like the covers themselves: cropped, never stretched.
        val s = maxOf(r.width / img.width, r.height / img.height); val w = r.width / s; val h = r.height / s
        clipPath(path) { drawImage(img, IntOffset(((img.width - w) / 2).roundToInt(), ((img.height - h) / 2).roundToInt()), IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)), IntOffset(r.left.roundToInt(), r.top.roundToInt()), IntSize(r.width.roundToInt(), r.height.roundToInt()), alpha = alpha) }
    }
}
