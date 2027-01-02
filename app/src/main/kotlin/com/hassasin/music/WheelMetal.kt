package com.hassasin.music

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A metal for the player's body, with the ring and the middle button that go with it. Three tones each: lit, plain, shaded. */
class WFinish(val id: String, val name: String, val body: List<Color>, val ring: List<Color>, val print: Color, val hub: List<Color> = body, private val old: List<Color>? = null) {
    /** The ring of the flat style. */
    val flatRing get() = old ?: ring
    val light = body[0].luminance() > 0.32f
    val ringLight = ring[0].luminance() > 0.32f

    companion object {
        private fun f(id: String, name: String, b: List<Long>, r: List<Long>, print: Long, old: List<Long>? = null) = WFinish(id, name, b.map { Color(it) }, r.map { Color(it) }, Color(print), old = old?.map { Color(it) })
        val ALL = listOf(
            f("silver", "Silver", listOf(0xFFE4E7EB, 0xFFC5CAD1, 0xFF9FA6AF), listOf(0xFF3A3E46, 0xFF23262C), 0xFFE3E6EB),
            f("graphite", "Graphite", listOf(0xFF565A63, 0xFF33363D, 0xFF1B1D22), listOf(0xFF2A2D33, 0xFF17181C), 0xFFD5D8DF, listOf(0xFF1F2126, 0xFF111215)),
            f("gold", "Champagne", listOf(0xFFF0E3C9, 0xFFD3BE97, 0xFFA08759), listOf(0xFFFBF7EE, 0xFFE6DAC1), 0xFF6B5732),
            f("ocean", "Ocean", listOf(0xFF4F8FC9, 0xFF27598D, 0xFF122F50), listOf(0xFFF4F7FA, 0xFFD3DCE6), 0xFF35526F),
            f("ember", "Ember", listOf(0xFFD5554C, 0xFF9A2A2A, 0xFF551315), listOf(0xFF2F1A19, 0xFF190D0D), 0xFFF1D5D1, listOf(0xFF2A1615, 0xFF160B0B)),
            f("rose", "Rose gold", listOf(0xFFF6D9CF, 0xFFDDAE9F, 0xFFA97565), listOf(0xFFFDF5F2, 0xFFEED9D2), 0xFF7C4A3C),
            f("copper", "Copper", listOf(0xFFE2A277, 0xFFB26B3F, 0xFF6B3A1D), listOf(0xFF33221A, 0xFF1C120D), 0xFFF3DAC9),
            f("emerald", "Emerald", listOf(0xFF4FA287, 0xFF1F6B55, 0xFF0D382C), listOf(0xFF16302A, 0xFF0B1A16), 0xFFCFEBE1),
            f("violet", "Violet", listOf(0xFF8E7CC9, 0xFF56438F, 0xFF2B1F52), listOf(0xFFF5F3FB, 0xFFDAD4EB), 0xFF4D3F78),
            f("onyx", "Onyx", listOf(0xFF2E3036, 0xFF1A1B1F, 0xFF0C0D0F), listOf(0xFF24262B, 0xFF121316), 0xFFC9CDD6),
        )

        private fun tones(c: Color) = listOf(lerpColor(c, Color.White, 0.30f), c, lerpColor(c, Color.Black, 0.40f))
        private fun ringOf(c: Color) = listOf(lerpColor(c, Color.White, 0.10f), lerpColor(c, Color.Black, 0.26f))
        /** The marks on the ring: near white or near black, whichever reads better on it. */
        private fun printOn(c: Color) = if (c.luminance() < 0.18f) lerpColor(c, Color.White, 0.86f) else lerpColor(c, Color.Black, 0.80f)

        fun spec(body: Int, ring: Int, hub: Int) = "c:%06X:%06X:%06X".format(body and 0xFFFFFF, ring and 0xFFFFFF, hub and 0xFFFFFF)
        /** Body, wheel and middle of a metal of one's own; null for the ready ones. */
        fun colours(id: String): List<Int>? = if (!id.startsWith("c:")) null else runCatching { id.substring(2).split(':').map { 0xFF000000.toInt() or it.toInt(16) }.takeIf { it.size == 3 } }.getOrNull()
        /** The three colours to start from when a ready metal is taken over. */
        fun start(id: String): List<Int> = colours(id) ?: of(id).let { listOf(it.body[1].toArgb(), lerpColor(it.ring[0], it.ring[1], 0.35f).toArgb(), it.hub[1].toArgb()) }
        fun of(id: String): WFinish = ALL.firstOrNull { it.id == id } ?: colours(id)?.map { Color(it) }?.let { (b, r, h) -> WFinish(id, "My metal", tones(b), ringOf(r), printOn(lerpColor(r, Color.Black, 0.08f)), tones(h)) } ?: ALL.first()
        fun nameOf(id: String, mine: List<String>) = mine.indexOf(id).let { if (it >= 0) "My metal ${it + 1}" else of(id).name }
        fun after(id: String, mine: List<String>): String { val l = ALL.map { it.id } + mine; return l[(l.indexOf(id).coerceAtLeast(0) + 1) % l.size] }
    }
}

/** How far things stand out, from Settings: low, normal, high; 0 = the flat style. */
internal fun wheelDeep(s: AppSettings) = if (s.wheelFlat) 0f else floatArrayOf(0.55f, 1f, 1.45f)[s.wheelDepth.coerceIn(0, 2)]
/** 0 brushed, 1 satin, 2 flat (plain colour, no metal in it); -1 = the flat style, which has its own brushing. */
internal fun wheelSurface(s: AppSettings) = if (s.wheelFlat) -1 else s.wheelSurface.coerceIn(0, 2)

// ---- the flat style: the look of 0.27, thin edges and no thrown shadows ----

private fun Modifier.flatMetal(f: WFinish) = drawWithCache {
    val fill = Brush.verticalGradient(f.body); val sheen = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent, Color.Black.copy(alpha = 0.12f)), Offset.Zero, Offset(size.width, size.height * 0.8f))
    val rnd = java.util.Random(7); val step = 2.2f.dp.toPx(); val hair = List((size.height / step).toInt()) { rnd.nextFloat() - 0.5f }
    onDrawBehind { drawRect(fill); hair.forEachIndexed { i, a -> drawRect(if (a > 0) Color.White.copy(alpha = a * 0.09f) else Color.Black.copy(alpha = -a * 0.09f), Offset(0f, i * step), Size(size.width, 1f)) }; drawRect(sheen) }
}

private fun Modifier.flatFrame(f: WFinish, unit: Float) = drawBehind {
    val u = 1.dp.toPx() * unit; val a = 2 * u; val p = 1.5f * u; val w = size.width - 2 * a; val h = size.height - 2 * a
    drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.White.copy(alpha = if (f.light) 0.8f else 0.35f))), Offset(a - p, a - p), Size(w + 2 * p, h + 2 * p), CornerRadius(25 * u))
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF0A0B0E), Color(0xFF17191F))), Offset(a, a), Size(w, h), CornerRadius(24 * u))
}

private fun Modifier.flatFace(f: WFinish, warm: Color, down: () -> WheelTurn.Zone, finger: () -> Offset?) = drawWithCache {
    val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension / 2; val rc = r * INNER; val px = r / 144f
    val ring = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }; val hub = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, rc + 3 * px)) }
    val groove = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.White.copy(alpha = 0.45f)), 0f, size.height); val face = Brush.verticalGradient(f.flatRing)
    val shine = Brush.radialGradient(listOf(Color.White.copy(alpha = if (f.ringLight) 0.7f else 0.13f), Color.Transparent), Offset(c.x - r * 0.35f, c.y - r * 0.75f), r * 1.1f)
    val dish = Brush.verticalGradient(listOf(f.hub[2], f.hub[1], f.hub[0]), c.y - rc, c.y + rc); val dishDown = Brush.verticalGradient(listOf(lerpColor(f.hub[2], Color.Black, 0.35f), f.hub[2]), c.y - rc, c.y + rc)
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.3f)), c.y - rc, c.y + rc)
    onDrawBehind {
        drawCircle(Brush.radialGradient(0.86f to Color.Black.copy(alpha = 0.28f), 1f to Color.Transparent, center = c.copy(y = c.y + 5 * px), radius = r + 12 * px), r + 12 * px, c.copy(y = c.y + 5 * px))
        drawCircle(groove, r + 3 * px, c); drawPath(ring, face); drawPath(ring, shine)
        clipPath(ring) { clipPath(hub, ClipOp.Difference) {
            val a = when (down()) { WheelTurn.Zone.MENU -> -135f; WheelTurn.Zone.NEXT -> -45f; WheelTurn.Zone.PLAY -> 45f; WheelTurn.Zone.PREV -> 135f; else -> null }
            if (a != null) drawArc(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.34f), Color.Black.copy(alpha = 0.10f)), c, r), a, 90f, true, c - Offset(r, r), Size(r * 2, r * 2))
            finger()?.let { p -> drawCircle(Brush.radialGradient(listOf(warm.copy(alpha = 0.55f), Color.Transparent), p, r * 0.42f), r * 0.42f, p) }
        } }
        drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent, Color.Black.copy(alpha = 0.25f))), r - px, c, style = Stroke(1.5f * px))
        drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.White.copy(alpha = 0.28f)), c.y - rc, c.y + rc), rc + 3 * px, c)
        drawCircle(if (down() == WheelTurn.Zone.CENTRE) dishDown else dish, rc, c); drawCircle(rim, rc - 0.7f * px, c, style = Stroke(1.4f * px))
    }
}

// ---- light and shade: the light comes from the top left ----

/** Fine grain for the satin surface, one small tile. */
private val grain by lazy { val r = java.util.Random(11); ShaderBrush(ImageShader(Bitmap.createBitmap(IntArray(96 * 96) { val v = r.nextInt(256); android.graphics.Color.argb(if (v > 127) (v - 127) / 9 else (127 - v) / 7, if (v > 127) 255 else 0, if (v > 127) 255 else 0, if (v > 127) 255 else 0) }, 96, 96, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated)) }

/** The body. [surface]: 0 brushed, 1 satin, 2 flat: one colour from edge to edge, only the parts on it throw shadows. */
internal fun Modifier.metal(f: WFinish, surface: Int) = if (surface < 0) flatMetal(f) else if (surface == 2) drawBehind { drawRect(f.body[1]) } else drawWithCache {
    val fill = Brush.linearGradient(f.body, Offset(size.width * 0.15f, 0f), Offset(size.width * 0.85f, size.height))
    val glow = Brush.radialGradient(listOf(Color.White.copy(alpha = if (f.light) 0.40f else 0.20f), Color.Transparent), Offset(size.width * 0.12f, size.height * 0.02f), size.width * 1.25f)
    // The long sides fall away, so the body looks thick.
    val sides = Brush.horizontalGradient(0f to Color.White.copy(alpha = if (f.light) 0.55f else 0.22f), 0.012f to Color.White.copy(alpha = 0.05f), 0.05f to Color.Transparent, 0.90f to Color.Transparent, 0.985f to Color.Black.copy(alpha = 0.24f), 1f to Color.Black.copy(alpha = 0.42f))
    val foot = Brush.verticalGradient(0f to Color.Transparent, 0.86f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.26f))
    // Brushed: hair lines across, always the same ones.
    val rnd = java.util.Random(7); val step = 2.2f.dp.toPx(); val hair = if (surface == 0) List((size.height / step).toInt()) { rnd.nextFloat() - 0.5f } else emptyList()
    onDrawBehind {
        drawRect(fill); hair.forEachIndexed { i, a -> drawRect(if (a > 0) Color.White.copy(alpha = a * 0.10f) else Color.Black.copy(alpha = -a * 0.10f), Offset(0f, i * step), Size(size.width, 1f)) }
        if (surface == 1) drawRect(grain); drawRect(glow); drawRect(foot); drawRect(sides)
    }
}

/** A shape lifted off its ground: a light edge thrown to the top left, a dark one to the bottom right. */
internal fun DrawScope.lift(at: Offset, sz: Size, corner: Float, fill: Color, light: Color, dark: Color, dist: Float, blur: Float) = drawIntoCanvas { canvas ->
    fun pass(c: Color, d: Float) { val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = fill.toArgb(); setShadowLayer(blur, d, d, c.toArgb()) }; canvas.nativeCanvas.drawRoundRect(at.x, at.y, at.x + sz.width, at.y + sz.height, corner, corner, p) }
    pass(light, -dist * 0.75f); pass(dark, dist)
}

private fun edgeLight(f: WFinish, deep: Float) = Color.White.copy(alpha = ((if (f.light) 0.72f else 0.20f) * (0.6f + 0.4f * deep)).coerceAtMost(0.95f))
private fun edgeDark(f: WFinish, deep: Float) = Color.Black.copy(alpha = ((if (f.light) 0.42f else 0.66f) * (0.5f + 0.5f * deep)).coerceAtMost(0.9f))

/** The frame around the small screen: a raised lip of the same metal, then a dark step down to the glass. */
internal fun Modifier.screenFrame(f: WFinish, surface: Int, deep: Float, unit: Float = 1f) = if (deep == 0f) flatFrame(f, unit) else drawWithCache {
    val u = 1.dp.toPx() * unit; val end = Offset(size.width, size.height)
    val lip = if (surface == 2) androidx.compose.ui.graphics.SolidColor(f.body[1]) else Brush.linearGradient(listOf(lerpColor(f.body[0], Color.White, 0.30f), f.body[1], lerpColor(f.body[2], Color.Black, 0.12f)), Offset.Zero, end)
    val rim = Brush.linearGradient(listOf(Color.White.copy(alpha = if (f.light) 0.95f else 0.50f), Color.White.copy(alpha = 0.04f), Color.Black.copy(alpha = 0.40f)), Offset.Zero, end)
    val step = Brush.linearGradient(listOf(Color.Black.copy(alpha = 0.80f), Color.Black.copy(alpha = 0.35f), Color.White.copy(alpha = if (f.light) 0.75f else 0.32f)), Offset.Zero, end)
    val pit = Brush.verticalGradient(listOf(Color(0xFF050608), Color(0xFF14161B)))
    onDrawBehind {
        lift(Offset.Zero, size, 26 * u, f.body[1], edgeLight(f, deep), edgeDark(f, deep), 7 * u * deep, 15 * u * (0.6f + 0.4f * deep))
        drawRoundRect(lip, cornerRadius = CornerRadius(26 * u)); drawRoundRect(rim, Offset(0.6f * u, 0.6f * u), Size(size.width - 1.2f * u, size.height - 1.2f * u), CornerRadius(25.4f * u), style = Stroke(1.2f * u))
        drawRoundRect(step, Offset(4 * u, 4 * u), Size(size.width - 8 * u, size.height - 8 * u), CornerRadius(22 * u)); drawRoundRect(pit, Offset(5.4f * u, 5.4f * u), Size(size.width - 10.8f * u, size.height - 10.8f * u), CornerRadius(20.6f * u))
    }
}

/** A blurred disc behind a round thing: cheaper than a real blur, and it moves with the finger's redraws. */
private class Halo(private val c: Offset, private val solid: Float, private val blur: Float, col: Color) {
    private val out = solid + blur; private val b = Brush.radialGradient(((solid - blur * 0.45f) / out).coerceIn(0f, 0.98f) to col, (solid / out) to col.copy(alpha = col.alpha * 0.62f), ((solid + blur * 0.45f) / out) to col.copy(alpha = col.alpha * 0.20f), 1f to col.copy(alpha = 0f), center = c, radius = out)
    fun draw(s: DrawScope) = s.drawCircle(b, out, c)
}
/** Shade just inside the edge of a round hole, thrown from the top left. */
private class Hollow(private val c: Offset, private val r: Float, deep: Float, blur: Float, alpha: Float) {
    private val b = Brush.radialGradient(((r - blur) / (r + deep)).coerceIn(0f, 0.98f) to Color.Transparent, ((r - blur * 0.35f) / (r + deep)).coerceIn(0f, 0.99f) to Color.Black.copy(alpha = alpha * 0.45f), 1f to Color.Black.copy(alpha = alpha), center = c + Offset(deep, deep), radius = r + deep * 1.42f)
    fun draw(s: DrawScope) = s.drawCircle(b, r, c)
}

internal const val INNER = 0.37f

/** The wheel: a raised collar, a groove, the turned ring, and the middle button sitting in its own hole. */
internal fun Modifier.wheelFace(f: WFinish, surface: Int, deep: Float, warm: Color, down: () -> WheelTurn.Zone, finger: () -> Offset?) = if (deep == 0f) flatFace(f, warm, down, finger) else drawWithCache {
    val plain = surface == 2
    val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension / 2; val u = r / 144f; val rc = r * INNER; val collar = r + 6 * u; val hole = rc + 5 * u
    fun lit(rad: Float, vararg s: Pair<Float, Color>) = Brush.linearGradient(*s, start = c - Offset(rad * 0.71f, rad * 0.71f), end = c + Offset(rad * 0.71f, rad * 0.71f))
    val d = 8 * u * deep; val soft = 20 * u * (0.6f + 0.4f * deep)
    val under = listOf(Halo(c - Offset(d * 0.75f, d * 0.75f), collar, soft, edgeLight(f, deep)), Halo(c + Offset(d, d * 1.15f), collar, soft, edgeDark(f, deep)))
    val lip = if (plain) androidx.compose.ui.graphics.SolidColor(f.body[1]) else lit(collar, 0f to lerpColor(f.body[0], Color.White, 0.35f), 0.5f to f.body[1], 1f to lerpColor(f.body[2], Color.Black, 0.15f)); val lipRim = lit(collar, 0f to Color.White.copy(alpha = if (f.light) 0.95f else 0.55f), 0.5f to Color.White.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.45f))
    val groove = lit(r, 0f to Color.Black.copy(alpha = 0.85f), 1f to Color.Black.copy(alpha = 0.55f))
    val ring = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }; val inside = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, hole)) }
    val dark = f.ring[1]; val bright = f.ring[0]; val hi = if (f.ringLight) 0.85f else 0.17f
    val face = if (plain) androidx.compose.ui.graphics.SolidColor(lerpColor(bright, dark, 0.5f)) else lit(r, 0f to lerpColor(bright, Color.White, if (f.ringLight) 0.4f else 0.10f), 0.55f to lerpColor(bright, dark, 0.6f), 1f to lerpColor(dark, Color.Black, if (f.ringLight) 0.12f else 0.25f))
    // Rounded like a tyre: brightest in the middle of the band, falling away to both edges.
    val shade = if (f.ringLight) 0.16f else 0.42f
    val round = Brush.radialGradient(INNER to Color.Black.copy(alpha = shade), INNER + 0.13f to Color.Black.copy(alpha = shade * 0.25f), 0.68f to Color.White.copy(alpha = hi * 0.22f), 0.88f to Color.Transparent, 1f to Color.Black.copy(alpha = shade), center = c, radius = r)
    val spin = (if (surface == 0) 0.55f else 0.28f) * (if (f.ringLight) 0.9f else 0.30f); val dip = if (surface == 0) 0.12f else 0.05f
    fun turned(k: Float) = Brush.sweepGradient(0f to Color.Transparent, 0.125f to Color.White.copy(alpha = spin * 0.40f * k), 0.25f to Color.Transparent, 0.375f to Color.Black.copy(alpha = dip * k), 0.50f to Color.Transparent, 0.625f to Color.White.copy(alpha = (spin * k).coerceAtMost(1f)), 0.75f to Color.Transparent, 0.875f to Color.Black.copy(alpha = dip * k), 1f to Color.Transparent, center = c)
    val turnedRing = turned(1f); val turnedHub = turned(if (f.ringLight) 0.7f else 1.3f)
    val edge = lit(r, 0f to Color.White.copy(alpha = if (f.ringLight) 0.95f else 0.34f), 0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.40f))
    val pit = lit(hole, 0f to Color.Black.copy(alpha = 0.90f), 0.6f to Color.Black.copy(alpha = 0.62f), 1f to Color.Black.copy(alpha = 0.42f)); val pitRim = lit(hole, 0f to Color.Black.copy(alpha = 0.55f), 0.5f to Color.Transparent, 1f to Color.White.copy(alpha = if (f.ringLight) 0.95f else 0.34f))
    val hubDark = f.hub[1].luminance() < 0.18f
    val cap = lit(rc, 0f to lerpColor(f.hub[0], Color.White, 0.28f), 0.5f to f.hub[1], 1f to f.hub[2]); val capIn = lit(rc, 0f to lerpColor(f.hub[2], Color.Black, 0.25f), 0.6f to lerpColor(f.hub[1], Color.Black, 0.16f), 1f to f.hub[1])
    val cup = lit(rc * 0.84f, 0f to lerpColor(f.hub[2], Color.Black, 0.05f), 0.5f to f.hub[1], 1f to lerpColor(f.hub[0], Color.White, 0.18f)); val capRim = lit(rc, 0f to Color.White.copy(alpha = if (hubDark) 0.55f else 0.95f), 0.5f to Color.White.copy(alpha = 0.08f), 1f to Color.Black.copy(alpha = 0.40f))
    val capShade = Halo(c + Offset(2.5f * u * deep, 3.5f * u * deep), rc, 7 * u, Color.Black.copy(alpha = 0.62f)); val pressIn = Hollow(c, rc, 4 * u, 13 * u, 0.62f)
    onDrawBehind {
        under.forEach { it.draw(this) }
        drawCircle(lip, collar, c); drawCircle(lipRim, collar - 0.6f * u, c, style = Stroke(1.2f * u)); drawCircle(groove, r + 1.8f * u, c)
        drawPath(ring, face); if (!plain) { drawPath(ring, turnedRing); drawPath(ring, round) }
        // Turned on a lathe: fine circles.
        if (surface == 0) { var q = hole + 3 * u; var i = 0; while (q < r - 2 * u) { drawCircle(if (i % 2 == 0) Color.White.copy(alpha = if (f.ringLight) 0.30f else 0.030f) else Color.Black.copy(alpha = if (f.ringLight) 0.030f else 0.10f), q, c, style = Stroke(1f)); q += 2.6f * u; i++ } }
        clipPath(ring) { clipPath(inside, ClipOp.Difference) {
            val a = when (down()) { WheelTurn.Zone.MENU -> -135f; WheelTurn.Zone.NEXT -> -45f; WheelTurn.Zone.PLAY -> 45f; WheelTurn.Zone.PREV -> 135f; else -> null }
            if (a != null) drawArc(Brush.radialGradient(0.36f to Color.Black.copy(alpha = 0.42f), 0.6f to Color.Black.copy(alpha = 0.20f), 0.9f to Color.Black.copy(alpha = 0.16f), 1f to Color.Black.copy(alpha = 0.40f), center = c, radius = r), a, 90f, true, c - Offset(r, r), Size(r * 2, r * 2))
            finger()?.let { p -> drawCircle(Brush.radialGradient(listOf(warm.copy(alpha = 0.55f), Color.Transparent), p, r * 0.42f), r * 0.42f, p) }
        } }
        drawCircle(edge, r - 0.8f * u, c, style = Stroke(1.6f * u))
        drawCircle(pit, hole, c); drawCircle(pitRim, hole, c, style = Stroke(1.5f * u))
        if (down() == WheelTurn.Zone.CENTRE) { drawCircle(capIn, rc, c); pressIn.draw(this) }
        else { capShade.draw(this); if (plain) drawCircle(f.hub[1], rc, c) else { drawCircle(cap, rc, c); drawCircle(cup, rc * 0.84f, c); drawCircle(turnedHub, rc, c) }; drawCircle(capRim, rc - 0.8f * u, c, style = Stroke(1.6f * u)) }
    }
}

// ---- Settings › Look › Wheel ----

/** The player in small: shows a metal while its colours are being moved. */
@Composable
private fun SmallPlayer(f: WFinish, surface: Int, deep: Float) {
    val warm = C.Amber
    Row(Modifier.fillMaxWidth().height(164.dp).clip(RoundedCornerShape(20.dp)).metal(f, surface).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(118.dp).screenFrame(f, surface, deep, 0.62f).padding(6.dp)) {
            Column(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(listOf(Color(0xFF242832), Color(0xFF14161D)))).padding(vertical = 8.dp, horizontal = 7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(C.AmberLight, C.Amber)), RoundedCornerShape(6.dp)))
                listOf(0.7f, 0.5f, 0.62f).forEach { Box(Modifier.padding(start = 5.dp).fillMaxWidth(it).height(6.dp).background(Color(0x66FFFFFF), CircleShape)) }
            }
        }
        Spacer(Modifier.width(24.dp))
        Box(Modifier.size(124.dp).wheelFace(f, surface, deep, warm, { WheelTurn.Zone.NONE }, { null }))
    }
}

/** One round sample of a metal: body outside, ring and middle inside. */
@Composable
private fun Sample(f: WFinish, name: String, on: Boolean, pick: () -> Unit) {
    Box(Modifier.size(52.dp).clip(CircleShape).then(if (on) Modifier.border(2.5.dp, C.Amber, CircleShape) else Modifier).clickable { Haptics.tick(); pick() }.semantics { role = Role.RadioButton; selected = on; contentDescription = name }.padding(6.dp).drawBehind {
        val r = size.minDimension / 2; fun b(l: List<Color>, q: Float) = Brush.linearGradient(l, center - Offset(q, q), center + Offset(q, q))
        drawCircle(b(f.body, r * 0.7f), r); drawCircle(Color.Black.copy(alpha = 0.45f), r * 0.66f); drawCircle(b(f.ring, r * 0.45f), r * 0.63f); drawCircle(b(f.hub, r * 0.2f), r * 0.25f)
        drawCircle(b(listOf(Color.White.copy(alpha = 0.6f), Color.Transparent, Color.Black.copy(alpha = 0.4f)), r * 0.7f), r - 0.7.dp.toPx(), style = Stroke(1.4.dp.toPx()))
    })
}

/** A slider on a coloured track. */
@Composable
internal fun Tone(name: String, value: Float, track: List<Color>, thumb: Color, range: ClosedFloatingPointRange<Float>, done: () -> Unit, change: (Float) -> Unit) {
    Column {
        Text(name, style = body(13.sp, FontWeight.SemiBold))
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(16.dp).background(Brush.horizontalGradient(track), CircleShape).border(1.dp, Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.White.copy(alpha = 0.25f))), CircleShape))
            Slider(value, change, valueRange = range, onValueChangeFinished = done, colors = SliderDefaults.colors(thumbColor = Color(0xFFF2F4F8), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent), modifier = Modifier.semantics { contentDescription = name })
        }
    }
}

private val METALS = listOf("Steel" to 0xFFB9C0C9, "Titanium" to 0xFF8C8780, "Gunmetal" to 0xFF3C424B, "Black" to 0xFF17181B, "White" to 0xFFF1F2F4, "Gold" to 0xFFD0A646, "Brass" to 0xFFB08D3C, "Bronze" to 0xFF7C5734, "Copper" to 0xFFB5663B, "Rose" to 0xFFD9A79A, "Red" to 0xFFA42828, "Blue" to 0xFF2C62A8, "Green" to 0xFF2A7355, "Purple" to 0xFF5B4596)

/** Make a metal: body, wheel and middle, each with its own colour. The small player above shows it while a slider moves; it is kept when the finger lifts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetalMaker(id: String, surface: Int, deep: Float, save: (String) -> Unit, remove: () -> Unit) {
    var part by remember { mutableIntStateOf(0) }; val c = remember(id) { mutableStateListOf<Int>().apply { addAll(WFinish.start(id)) } }
    val hsv = remember(id, part) { FloatArray(3).also { android.graphics.Color.colorToHSV(c[part], it) } }
    var h by remember(id, part) { mutableFloatStateOf(hsv[0]) }; var s by remember(id, part) { mutableFloatStateOf(hsv[1]) }; var v by remember(id, part) { mutableFloatStateOf(hsv[2]) }
    fun col(hh: Float = h, ss: Float = s, vv: Float = v) = Color(android.graphics.Color.HSVToColor(floatArrayOf(hh, ss, vv)))
    fun live() { c[part] = col().toArgb() }
    fun keep() { save(WFinish.spec(c[0], c[1], c[2])) }
    fun set(argb: Int) { Haptics.tick(); c[part] = argb; keep() }
    var sure by remember(id) { mutableStateOf(false) }
    SmallPlayer(WFinish.of(WFinish.spec(c[0], c[1], c[2])), surface, deep)
    Segmented(listOf("Body", "Wheel", "Middle"), part) { part = it }
    Tone("Colour", h, List(13) { col(it * 30f % 360f, 0.85f, 0.95f) }, col(), 0f..359f, ::keep) { h = it; live() }
    Tone("Strength", s, listOf(col(ss = 0f), col(ss = 1f)), col(), 0f..1f, ::keep) { s = it; live() }
    Tone("Brightness", v, listOf(Color.Black, col(vv = 1f)), col(), 0.06f..1f, ::keep) { v = it; live() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { METALS.forEach { (n, a) -> val m = Color(a)
        Box(Modifier.size(40.dp).padding(2.dp).background(Brush.linearGradient(listOf(lerpColor(m, Color.White, 0.35f), m, lerpColor(m, Color.Black, 0.35f))), CircleShape).border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape).clip(CircleShape).clickable { set(m.toArgb()) }.semantics { role = Role.Button; contentDescription = n }) } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("From cover", false) { set(Look.tint.toArgb()) }; Chip(if (sure) "Tap again to remove" else "Remove", sure) { if (sure) remove() else sure = true } }
}

private const val MOST = 8

/** Settings › Look, the Wheel part. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WheelLook(s: AppSettings) {
    val head = body(14.sp, FontWeight.Bold); val mm = Modifier.padding(top = 6.dp); val own = WFinish.colours(s.wheelFinish) != null; val deep = wheelDeep(s); val surface = wheelSurface(s)
    Text("Style", style = head, modifier = mm); Segmented(listOf("Raised", "Flat"), if (s.wheelFlat) 1 else 0) { i -> AppState.update { it.copy(wheelFlat = i == 1) } }
    Text("Metal: ${WFinish.nameOf(s.wheelFinish, s.wheelMine)}", style = head, modifier = mm)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WFinish.ALL.forEach { f -> Sample(f, f.name, f.id == s.wheelFinish) { AppState.update { it.copy(wheelFinish = f.id) } } }
        s.wheelMine.forEachIndexed { i, id -> Sample(remember(id) { WFinish.of(id) }, "My metal ${i + 1}", id == s.wheelFinish) { AppState.update { it.copy(wheelFinish = id) } } }
        if (s.wheelMine.size < MOST) Box(Modifier.size(52.dp).padding(6.dp).recessed(CircleShape).clickable { Haptics.tick(); AppState.update { val n = fresh(it); it.copy(wheelMine = it.wheelMine + n, wheelFinish = n) } }.semantics { role = Role.Button; contentDescription = "Make your own metal" }, contentAlignment = Alignment.Center) { Ico("M12 5v14M5 12h14", C.AmberText, 20.dp) }
    }
    if (!own) { SmallPlayer(remember(s.wheelFinish) { WFinish.of(s.wheelFinish) }, surface, deep); Text(if (s.wheelMine.size < MOST) "Tap + to make a metal of your own. It starts from the one you have now." else "You have $MOST metals of your own. Remove one to make another.", style = body(12.sp, color = C.TextMid)) }
    else MetalMaker(s.wheelFinish, surface, deep, { n -> AppState.update { a -> if (n == a.wheelFinish || n in a.wheelMine) a else a.copy(wheelFinish = n, wheelMine = a.wheelMine.map { if (it == a.wheelFinish) n else it }) } }) { AppState.update { it.copy(wheelMine = it.wheelMine - it.wheelFinish, wheelFinish = "silver") } }
    if (!s.wheelFlat) {
        Text("Surface", style = head, modifier = mm); Segmented(listOf("Brushed", "Satin", "Flat"), s.wheelSurface.coerceIn(0, 2)) { i -> AppState.update { it.copy(wheelSurface = i) } }
        Text("Depth", style = head, modifier = mm); Segmented(listOf("Low", "Normal", "High"), s.wheelDepth.coerceIn(0, 2)) { i -> AppState.update { it.copy(wheelDepth = i) } }
    }
    Text("Screen", style = head, modifier = mm); Segmented(listOf("Dark", "Light"), if (s.wheelLight) 1 else 0) { i -> AppState.update { it.copy(wheelLight = i == 1) } }
    Text("How far a turn goes", style = head, modifier = mm); Segmented(listOf("Slow", "Normal", "Fast"), s.wheelSpeed.coerceIn(0, 2)) { i -> AppState.update { it.copy(wheelSpeed = i) } }
    Text("Click sound", style = head, modifier = mm); Segmented(listOf("Off", "On"), if (s.wheelSound) 1 else 0) { i -> AppState.update { it.copy(wheelSound = i == 1) } }
}

/** A new metal from the one in use, one step off when that one is already there. */
internal fun fresh(s: AppSettings): String { val (b, r, h) = WFinish.start(s.wheelFinish); var n = WFinish.spec(b, r, h); var i = 1; while (n in s.wheelMine) { n = WFinish.spec(b, r, (h and 0xFFFF00) or (((h and 0xFF) + i++) and 0xFF)) }; return n }
