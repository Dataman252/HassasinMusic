package com.hassasin.music

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * The cover travels: from a song's row (or the small player) up into Now playing and back to its row, from an album in
 * the library to its page and back; the song's name goes along. Places on the screen say where their cover and their
 * words are ([coverPlace], [wordsPlace]); one light picture flies between two of them, driven by [Pages].
 */
object CoverFlight {
    private class Place(val at: LayoutCoordinates, val corner: Dp, val pic: Bitmap?, val sp: Float)
    private val places = object : LinkedHashMap<String, Place>(128, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Place>) = size > 240 }
    /** [row]: the song whose name flies along; [up]: towards the player. */
    class Flight(val pic: Bitmap?, val from: Rect, val corner: Dp, val to: String, val source: String, val row: Track?, val up: Boolean, val nameAt: Rect?, val nameSp: Float)

    var now by mutableStateOf<Flight?>(null)
    /** The flight that has just landed: its picture melts into the real cover, which lies in the same place. */
    var rest by mutableStateOf<Flight?>(null)
    fun landed(there: Boolean) { rest = if (there) now else null; now = null }
    /** How much larger than its frame the cover on Now playing is drawn (room for the 3D tilt). */
    fun overscan(): Float { val t = Tilt.mode(); return (if (t == "layers") LAYER_OVERSCAN else 1f) * (if (Look.flow && t != "off") 1.05f else 1f) }
    /** The song whose row was just touched: the player opens for it before it has changed songs. */
    var tapped: Track? = null
    /** The player was pulled up by the small player: the cover leaves from there. */
    var fromBar = false
    /** The height the small player takes at the bottom, px. */
    var bar = 0

    fun put(key: String, at: LayoutCoordinates, corner: Dp, pic: Bitmap?, sp: Float = 0f) { places[key] = Place(at, corner, pic, sp) }
    fun rect(key: String): Rect? = places[key]?.at?.takeIf { it.isAttached }?.let { c ->
        // The true place on the screen, also while its page is zoomed; a page kept ready stands beside the screen.
        val a = c.positionInRoot(); val b = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
        val aside = ASIDE * Pages.width; val dx = if (a.x >= aside * 0.9f) aside else 0f
        Rect(a.x - dx, a.y, b.x - dx, b.y)
    }?.takeIf { it.width > 1 }
    fun corner(key: String): Dp = places[key]?.corner ?: 0.dp
    fun sp(key: String): Float = places[key]?.sp ?: 0f

    private fun seen(key: String): Boolean { val r = rect(key) ?: return false; val y = r.center.y; return y > Pages.height * 0.10f && y < Pages.height - bar }

    private fun go(from: String, to: String, pic: Bitmap?, song: Track?, up: Boolean) {
        // Smaller copies for the small end of the way, or the picture would glitter while it shrinks.
        val r = rect(from); val b = (places[from]?.pic ?: pic)?.takeIf { !it.isRecycled }?.also { it.setHasMipMap(true) }
        rest = null
        now = if (r == null) null else Flight(b, r, corner(from), to, from, song, up, if (song == null) null else rect("name"), sp("name"))
    }

    /** From page [a] to page [b]; gives the middle of the album the pages zoom around. */
    fun start(a: Route, b: Route, forward: Boolean): Offset? {
        val cur = tapped.takeIf { b == Route.Player } ?: Playback.state.value.current; val bar = fromBar; tapped = null; fromBar = false
        fun pic(t: Track?) = albumOf(t)?.let { ArtRepo.cachedBitmap(it) }
        fun album(key: String) = AppState.library.value.albums.firstOrNull { it.key == key }?.let { ArtRepo.cachedBitmap(it) }
        val row = cur?.let { "pic:s${it.id}" }
        // Only a row in sight is a place to fly from or to.
        val inSight = row != null && seen(row) && rect("txt:s${cur.id}") != null
        now = null
        when {
            forward && b == Route.Player && a != Route.Dj -> if (inSight && !bar) go(row!!, "player", pic(cur), cur, true) else go("mini", "player", pic(cur), null, true)
            !forward && a == Route.Player && b != Route.Dj -> if (inSight && Pages.library(b)) go("player", row!!, pic(cur), cur, false) else go("player", "mini", pic(cur), null, false)
            forward && b is Route.AlbumDetail -> { go("card:${b.key}", "album:${b.key}", album(b.key), null, true); return now?.from?.center }
            !forward && a is Route.AlbumDetail -> { go("album:${a.key}", "card:${a.key}", album(a.key), null, false); return rect("card:${a.key}")?.center }
        }
        return null
    }

    /** How visible the real cover called [key] is while its picture is in the air. */
    fun shown(key: String): Float {
        val f = now ?: return 1f
        return if (f.source == key) { if (Pages.way < 0.012f) 1f else 0f } else if (f.to == key) 0f else 1f
    }

    /** The same for the words of a row ("txt:…") and the name on the player ("name"). */
    fun words(key: String): Float {
        val f = now ?: return 1f; val t = f.row ?: return 1f
        // q: 0 at the player, 1 at the row.
        val q = if (f.up) 1f - Pages.way else Pages.way
        return if (key == "name") 1f - ramp(q, 0f, 0.16f) else if (key == "txt:s${t.id}") 0f else 1f
    }
}

/** This is where the cover called [key] is ([pic]: the picture, when it is at hand). It stays out of sight while it is in the air. */
fun Modifier.coverPlace(key: String, corner: Dp, pic: Bitmap? = null) = onPlaced { CoverFlight.put(key, it, corner, pic) }.graphicsLayer { alpha = CoverFlight.shown(key) }

/** This is where a song's name is written, in letters of [sp]. */
fun Modifier.wordsPlace(key: String, sp: Float) = onPlaced { CoverFlight.put(key, it, 0.dp, null, sp) }.graphicsLayer { alpha = CoverFlight.words(key) }

/** Draws the cover and the name in flight, above every page. */
@Composable
fun CoverFlightLayer() {
    val done = CoverFlight.rest; val melt = remember(done) { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(done) { if (done != null) { melt.animateTo(0f, androidx.compose.animation.core.tween(160)); if (CoverFlight.rest === done) CoverFlight.rest = null } }
    val f = CoverFlight.now ?: done ?: return; val landed = CoverFlight.now == null
    val img = remember(f) { f.pic?.asImageBitmap() }; val path = remember { Path() }
    val m = rememberTextMeasurer(4); val d = LocalDensity.current; val over = remember(f) { CoverFlight.overscan() }
    Canvas(Modifier.fillMaxSize()) {
        val x = if (landed) 1f else Pages.way.coerceIn(0f, 1f); fun mid(a: Float, b: Float) = a + (b - a) * x
        val to = CoverFlight.rect(f.to) ?: if (landed) return@Canvas else f.from
        val r = Rect(mid(f.from.left, to.left), mid(f.from.top, to.top), mid(f.from.right, to.right), mid(f.from.bottom, to.bottom))
        val alpha = if (landed) melt.value else ramp(x, 0f, 0.012f)
        if (img != null && r.width >= 1 && r.height >= 1 && alpha > 0f) {
            val c = mid(f.corner.toPx(), CoverFlight.corner(f.to).toPx()).coerceAtLeast(0f)
            path.reset(); path.addRoundRect(RoundRect(r, CornerRadius(c)))
            // Filled like the covers themselves: cropped, never stretched; drawn to the fraction of a pixel, so it glides to the very end.
            val near = if (f.to == "player") x else if (f.source == "player") 1f - x else 0f
            val s = maxOf(r.width / img.width, r.height / img.height) * (1f + (over - 1f) * near)
            // The Soft look's disc has turned: it comes upright on its way to the list, and back again.
            val lean = if (Look.soft && near > 0f) (f.row ?: Playback.state.value.current)?.let { Disc.lean(it.id) * near } ?: 0f else 0f
            fun DrawScope.cover() = clipPath(path) {
                withTransform({ if (lean != 0f) rotate(lean, r.center); translate(r.center.x - img.width * s / 2, r.center.y - img.height * s / 2); scale(s, s, Offset.Zero) }) { drawImage(img, alpha = alpha) }
            }
            // On the Flow look the cover melts into the page at its lower edge; that edge becomes solid as it leaves.
            val soft = if (Look.flow) ramp(near, 0.45f, 1f) else 0f
            if (soft < 0.01f) cover() else {
                drawContext.canvas.saveLayer(r, Paint()); cover()
                drawRect(Brush.verticalGradient(0.55f to Color.Black, 1f to Color.Black.copy(alpha = 1f - soft), startY = r.top, endY = r.bottom), r.topLeft, r.size, blendMode = BlendMode.DstIn)
                drawContext.canvas.restore()
            }
        }
        // The name: from the middle of the player to its row, growing smaller on the way.
        if (landed) return@Canvas
        val t = f.row ?: return@Canvas; val key = "txt:s${t.id}"
        val rowAt = CoverFlight.rect(key) ?: return@Canvas; val nameAt = (if (f.up) CoverFlight.rect("name") else f.nameAt) ?: return@Canvas
        val q = if (f.up) 1f - x else x; val a = ramp(q, 0.02f, 0.20f); if (a < 0.01f) return@Canvas
        val rowSp = CoverFlight.sp(key).takeIf { it > 0 } ?: 15f; val bigSp = CoverFlight.sp("name").takeIf { it > 0 } ?: 22f
        val wide = Constraints(maxWidth = with(d) { (Pages.width - 130.dp.toPx()).roundToInt() }.coerceAtLeast(100))
        fun line(s: String, size: Float, bold: Boolean): TextLayoutResult = m.measure(s, body(size.sp, if (bold) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = wide)
        val one = line(t.title, rowSp, true); val k = 1f + (bigSp / rowSp - 1f) * (1f - q)
        // It stays below the cover at first, and lands beside it.
        val besides = ramp(q, 0.30f, 0.80f)
        val left = ((nameAt.center.x - one.size.width * (bigSp / rowSp) / 2) * (1f - q) + rowAt.left * q).let { it + (r.right + 8.dp.toPx() - it).coerceAtLeast(0f) * besides * (1f - ramp(q, 0.80f, 1f)) }
        val top = (nameAt.top * (1f - q) + rowAt.top * q).let { it + (r.bottom + 6.dp.toPx() - it).coerceAtLeast(0f) * (1f - besides) }
        withTransform({ translate(left, top); scale(k, k, Offset.Zero) }) {
            drawText(one, lerpColor(C.TextHi, C.Amber, q).copy(alpha = a))
            if (t.artist.isNotBlank()) drawText(line(t.artist, (rowSp * 0.8f).coerceAtLeast(11f), false), C.TextMid.copy(alpha = a * 0.9f * ramp(q, 0.35f, 0.60f)), Offset(0f, one.size.height.toFloat()))
        }
    }
}
