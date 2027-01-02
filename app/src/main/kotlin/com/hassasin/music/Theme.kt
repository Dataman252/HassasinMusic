package com.hassasin.music

import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours. Amber = the signal (active, playing); green = bit-perfect only; red = limits. */
/** The chosen look. Read by colours and surfaces; the root recomposes everything when it changes. */
object Look {
    @Volatile var soft = false
    /** Flow look: everything tinted with the playing song's cover colour. */
    @Volatile var flow = false
    /** The playing song's cover colour (set by the player). */
    var tint by androidx.compose.runtime.mutableStateOf(Color(0xFF5B3A8A))
}

/**
 * Colours. The accent ("Amber" in code: amber, purple or the user's own colour in Glow and Flow (see Accent), indigo in Soft) marks what is active or playing;
 * green = bit-perfect, Warn (yellow) = changed/processed, red = limits.
 */
object C {
    val Ground: Color get() = if (Look.soft) SoftSkin.now.ground else Color(0xFF07080D)
    val TextHi: Color get() = if (Look.soft) Color(0xFFE6E7EB) else Color(0xFFF2F3F8)
    val TextMid: Color get() = if (Look.soft) SoftSkin.now.textMid else Color(0xFFB9BCD6)
    val TextLow: Color get() = if (Look.soft) SoftSkin.now.textLow else Color(0xFF8D92AC)
    val Amber: Color get() = if (Look.soft) SoftSkin.now.accent.base else Accent.now.base
    val AmberLight: Color get() = if (Look.soft) SoftSkin.now.accent.light else Accent.now.light
    val AmberDeep: Color get() = if (Look.soft) SoftSkin.now.accent.deep else Accent.now.deep
    val AmberText: Color get() = if (Look.soft) SoftSkin.now.accent.text else Accent.now.text
    /** Text/icons drawn on the accent fill. */
    val OnAccent: Color get() = if (Look.soft) SoftSkin.now.accent.on else Accent.now.on
    /** Bright highlight of the accent (the lit dot on knobs, the orb's shine). */
    val Highlight: Color get() = (if (Look.soft) SoftSkin.now.accent else Accent.now).highlight
    /** Whitish text tinted with the accent (the big volume number). */
    val AccentWhite: Color get() = (if (Look.soft) SoftSkin.now.accent else Accent.now).white
    /** Status yellow: "changed / processed", between green bit-perfect and red limits. Never the accent. */
    val Warn = Color(0xFFFFB547)
    val WarnText = Color(0xFFFFCF85)
    val Indigo = Color(0xFF6D5BFF)
    val Violet = Color(0xFF8C7BFF)
    val Teal = Color(0xFF2FD4E0)
    val Ok = Color(0xFF4ADE80)
    val OkText = Color(0xFF6FF0A0)
    val Limit = Color(0xFFFF6B5A)
    val Track: Color get() = if (Look.soft) SoftSkin.now.track else Color(0xFF2E3146)
    val PanelTop: Color get() = if (Look.soft) SoftSkin.now.panelTop else Color(0xFF1C1E2E)
    val PanelBottom: Color get() = if (Look.soft) SoftSkin.now.panelBottom else Color(0xFF0F101A)
    val Well: Color get() = if (Look.soft) SoftSkin.now.well else Color(0xFF05060A)
    /** Soft theme: the light edge and the dark edge of a raised shape. */
    val SoftLight: Color get() = SoftSkin.now.light
    val SoftDark: Color get() = SoftSkin.now.dark
}

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

object F {
    val Display = FontFamily(variable(R.font.unbounded, 500), variable(R.font.unbounded, 700))
    val Body = FontFamily(variable(R.font.manrope, 400), variable(R.font.manrope, 500), variable(R.font.manrope, 600), variable(R.font.manrope, 700))
    val Mono = FontFamily(variable(R.font.jetbrains_mono, 500), variable(R.font.jetbrains_mono, 700))
}

fun body(size: TextUnit = 14.sp, weight: FontWeight = FontWeight.Normal, color: Color = C.TextHi) =
    TextStyle(fontFamily = F.Body, fontSize = size, fontWeight = weight, color = color)

fun display(size: TextUnit = 22.sp, weight: FontWeight = FontWeight.Bold, color: Color = C.TextHi) =
    TextStyle(fontFamily = F.Display, fontSize = size, fontWeight = weight, color = color, letterSpacing = (-0.2).sp)

fun mono(size: TextUnit = 11.sp, weight: FontWeight = FontWeight.Medium, color: Color = C.TextMid) =
    TextStyle(fontFamily = F.Mono, fontSize = size, fontWeight = weight, color = color)

fun eyebrow(color: Color = if (Look.flow) C.TextHi.copy(alpha = 0.78f) else C.TextMid) = TextStyle(fontFamily = F.Body, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = color, letterSpacing = 1.5.sp)

// ---- depth ----

/** Soft theme: a shape lifted off the surface, lit from the top-left (light edge) and shaded bottom-right. */
fun Modifier.softRaised(shape: Shape, radius: Dp = 16.dp, distance: Dp = 6.dp) = this.drawBehind {
    val r = radius.toPx() * SoftSkin.now.deep; val d = distance.toPx() * SoftSkin.now.deep
    val outline = shape.createOutline(size, layoutDirection, this)
    val bounds = outline.bounds
    drawIntoCanvas { canvas ->
        fun pass(color: Color, dx: Float) {
            val paint = Paint().asFrameworkPaint().apply {
                isAntiAlias = true
                this.color = C.Ground.toArgb()
                setShadowLayer(r, dx, dx, color.toArgb())
            }
            val cr = if (outline is Outline.Rounded) outline.roundRect.topLeftCornerRadius.x else if (shape == CircleShape) size.minDimension / 2 else 0f
            canvas.nativeCanvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, cr, cr, paint)
        }
        pass(C.SoftDark, d)
        pass(C.SoftLight, -d)
    }
}

private val fine by lazy { grained(1f) }
private val coarse by lazy { grained(1.9f) }
/** The grain of the surface in use; none on Classic and Smooth. */
private val grain: Brush? get() = SoftSkin.now.let { if (it.classic || it.grain == 0) null else if (it.grain == 1) fine else coarse }

/** The grain of rubber: fine light and dark specks, one small tile repeated. */
private fun grained(strong: Float) = run {
    val n = 192; val half = n / 2; val rnd = java.util.Random(7)
    val coarse = FloatArray(half * half) { rnd.nextGaussian().toFloat() }
    val px = IntArray(n * n) { val v = coarse[(it / n / 2) * half + (it % n) / 2] * (if (strong > 1f) 0.9f else 0.6f) + rnd.nextGaussian().toFloat() * 0.6f
        (kotlin.math.abs(v) * 11f * strong).toInt().coerceIn(0, 60) shl 24 or if (v > 0) 0xFFFFFF else 0 }
    val b = android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888)
    androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(b.asImageBitmap(), androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated))
}

/** An edge that turns away evenly: ten lines from [wide] dp down to a hair, which add up to [dark]. */
private fun softSteps(wide: Float, dark: Float) = (1..10).map { val k = it / 10f; (wide * k * k).coerceAtLeast(0.4f) to dark * (1.5f - k) / 9.5f }

/** Only the grain, over a plain ground. */
fun Modifier.rubberGrain(): Modifier = drawBehind { grain?.let { drawRect(it) } }

/**
 * Draws a surface once and keeps it as a picture on the graphics chip: its many soft lines would
 * otherwise be drawn again in every frame of a movement. [margin] is what may lie outside its edge.
 */
private fun androidx.compose.ui.draw.CacheDrawScope.kept(margin: Float, draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit): androidx.compose.ui.draw.DrawResult {
    val m = kotlin.math.ceil(margin).toInt()
    val layer = obtainGraphicsLayer().apply {
        compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
        topLeft = androidx.compose.ui.unit.IntOffset(-m, -m)
        record(size = androidx.compose.ui.unit.IntSize(kotlin.math.ceil(this@kept.size.width).toInt() + 2 * m, kotlin.math.ceil(this@kept.size.height).toInt() + 2 * m)) {
            inset(m.toFloat(), m.toFloat(), this.size.width - m - this@kept.size.width, this.size.height - m - this@kept.size.height) { draw() }
        }
    }
    return onDrawBehind { drawLayer(layer) }
}

/** Soft theme: a moulded rubber key. It sits in a tight groove, its edge rolls over, and light spreads on it wide and dull. */
fun Modifier.rubber(shape: Shape, radius: Dp = 16.dp, distance: Dp = 6.dp, top: Color = SoftSkin.now.top, bottom: Color = SoftSkin.now.bottom): Modifier =
    if (SoftSkin.now.classic) this.softRaised(shape, radius, distance).background(Brush.linearGradient(listOf(top, bottom)), shape)
    else this.softRaised(shape, radius, distance).drawWithCache {
        val line = shape.createOutline(size, layoutDirection, this@drawWithCache); val path = Path().apply { addOutline(line) }
        val end = Offset(size.width, size.height); val px = 1.dp.toPx(); val specks = grain
        val skin = Brush.linearGradient(listOf(top, lerpColor(top, bottom, 0.55f), bottom), Offset.Zero, end)
        val sheen = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.028f), Color.White.copy(alpha = 0.008f), Color.Transparent), Offset(size.width * 0.28f, 0f), size.maxDimension * 0.75f)
        // Several soft lines over one another, widest first, make the edge look round.
        val roll = softSteps(minOf(10f, size.minDimension / px * 0.20f), 0.17f * SoftSkin.now.deep).map { (w, a) ->
            Stroke(w * 2 * px) to Brush.linearGradient(0f to Color.White.copy(alpha = a * 0.30f), 0.30f to Color.Transparent, 0.55f to Color.Black.copy(alpha = a * 1.5f), 1f to Color.Black.copy(alpha = a * 4f), start = Offset.Zero, end = end) }
        kept(3f * px) {
            drawOutline(line, Color.Black.copy(alpha = 0.30f), style = Stroke(5f * px)); drawOutline(line, Color.Black.copy(alpha = 0.50f), style = Stroke(2.5f * px))
            drawOutline(line, skin); drawOutline(line, sheen)
            clipPath(path) { roll.forEach { (s, b) -> drawOutline(line, b, style = s) } }
            specks?.let { drawOutline(line, it) }
        }
    }

/** Soft theme: a key that gives way under the finger and springs back, like rubber. */
fun Modifier.squish(): Modifier = if (!Look.soft || SoftSkin.now.classic) this else composed {
    val v = remember { androidx.compose.animation.core.Animatable(0f) }; val scope = androidx.compose.runtime.rememberCoroutineScope()
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            scope.launch { v.animateTo(1f, spring(0.7f, 1500f)) }
            waitForUpOrCancellation(PointerEventPass.Initial)
            // A quick tap still goes in before it comes out.
            scope.launch { if (v.value < 0.75f) v.animateTo(0.9f, tween(60)); v.animateTo(0f, spring(0.34f, 380f)) }
        }
    }.graphicsLayer { val k = 1f - 0.09f * v.value; scaleX = k; scaleY = k }
}

/** A raised control: lit from the top, with a soft shadow below (Glow) or a soft neumorphic lift (Soft). */
fun Modifier.raised(shape: Shape = RoundedCornerShape(16.dp), elevation: Dp = 8.dp): Modifier =
    if (Look.soft) this.rubber(shape, radius = elevation * 2.2f, distance = elevation * 0.9f)
    else this
        .shadow(elevation, shape, ambientColor = Color.Black, spotColor = Color.Black)
        .background(Brush.verticalGradient(listOf(C.PanelTop, C.PanelBottom)), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f))), shape)

/** A glass panel over the glow behind it (Glow), or a softly raised card (Soft). */
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp)): Modifier =
    if (Look.soft) this.rubber(shape, 18.dp, 7.dp, SoftSkin.now.panelTop, SoftSkin.now.panelBottom)
    else this
        // No elevation shadow: under a see-through panel Android draws it as a dark box inside the card.
        .drawBehind {
            drawRoundRect(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black.copy(alpha = 0.35f)), startY = size.height * 0.5f, endY = size.height + 18.dp.toPx()),
                topLeft = Offset(6.dp.toPx(), 10.dp.toPx()), size = Size(size.width - 12.dp.toPx(), size.height + 4.dp.toPx()),
                cornerRadius = CornerRadius(24.dp.toPx()),
            )
        }
        .background(Brush.verticalGradient(listOf(Color(0xFF1E2030).copy(alpha = 0.92f), Color(0xFF12131D).copy(alpha = 0.92f))), shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.01f))), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.04f))), shape)

/** A sunken well: darker at the top edge, a faint light line at the bottom. */
fun Modifier.recessed(shape: Shape = RoundedCornerShape(16.dp)): Modifier =
    if (Look.soft && SoftSkin.now.classic) this
        .background(SoftSkin.now.recess, shape)
        .clip(shape)
        .drawWithContent {
            drawContent()
            // Pressed in: shade along the top-left inner edge, light along the bottom-right.
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), endY = 12.dp.toPx()))
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.30f), Color.Transparent), endX = 10.dp.toPx()))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.05f)), startY = size.height - 8.dp.toPx()))
        }
    else if (Look.soft) this.clip(shape).drawWithCache {
        val line = shape.createOutline(size, layoutDirection, this@drawWithCache); val well = C.Well; val specks = grain
        val end = Offset(size.width, size.height); val px = 1.dp.toPx()
        // Pressed into the rubber: shade rolls in from the top-left, a dull light lies on the lower right edge.
        val roll = softSteps(minOf(13f, size.minDimension / px * 0.30f), 0.60f * SoftSkin.now.deep.coerceAtMost(1.3f)).map { (w, a) ->
            Stroke(w * 2 * px) to Brush.linearGradient(0f to Color.Black.copy(alpha = a), 0.5f to Color.Black.copy(alpha = a * 0.5f), 0.8f to Color.Transparent, 1f to Color.White.copy(alpha = a * 0.05f), start = Offset.Zero, end = end) }
        kept(0f) { drawOutline(line, well); specks?.let { drawOutline(line, it) }; roll.forEach { (s, b) -> drawOutline(line, b, style = s) } }
    }
    else this
        .background(Brush.verticalGradient(listOf(Color(0xFF020306), Color(0xFF0A0B12))), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.9f), Color.White.copy(alpha = 0.07f))), shape)
        .clip(shape)
        .drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), endY = 14f))
        }

/** The main action: an amber "tube" (Glow) or a glowing indigo button (Soft). */
fun Modifier.amberOrb(shape: Shape = CircleShape): Modifier =
    if (Look.soft && SoftSkin.now.classic) this.softRaised(shape, 18.dp, 6.dp)
        .shadow(16.dp, shape, ambientColor = C.Amber, spotColor = C.Amber)
        .background(Brush.radialGradient(listOf(lerpColor(C.Amber, Color.White, 0.14f), lerpColor(C.Amber, C.AmberDeep, 0.7f), lerpColor(C.AmberDeep, Color.Black, 0.25f))), shape)
    else if (Look.soft) this.squish().shadow(14.dp, shape, ambientColor = C.Amber, spotColor = C.Amber).rubber(shape, 16.dp, 5.dp, lerpColor(C.Amber, Color.Black, 0.12f), lerpColor(C.AmberDeep, Color.Black, 0.28f))
    else this
        .shadow(18.dp, shape, ambientColor = C.Amber, spotColor = C.AmberDeep)
        .background(Brush.radialGradient(listOf(C.Highlight, C.Amber, C.AmberDeep), center = Offset.Unspecified), shape)

/** A selected chip or segment: lit and outlined in the accent. */
fun Modifier.amberSelected(shape: Shape = RoundedCornerShape(12.dp)): Modifier =
    if (Look.soft) this.recessed(shape).border(1.dp, C.Amber.copy(alpha = 0.55f), shape)
    else this
        .shadow(10.dp, shape, ambientColor = C.Amber, spotColor = C.Amber)
        .background(Brush.verticalGradient(listOf(Accent.now.selTop, Accent.now.selBottom)), shape)
        .border(1.dp, C.Amber.copy(alpha = 0.6f), shape)

/** A plain ground that reaches past the page's edges: a page that stands a little smaller for a moment shows no frame. */
internal fun Modifier.groundAround(c: Color, below: Boolean = true): Modifier = drawWithContent { val o = size.width * 0.15f; drawRect(c, Offset(-o, -o), Size(size.width + 2 * o, size.height + (if (below) 2 else 1) * o)); drawContent() }

/** Full-screen background: coloured light behind the content (Glow) or a calm matte surface (Soft). */
@Composable
fun Backdrop(tint: Color, accent: Color = C.Amber, content: @Composable BoxScope.() -> Unit) {
    val soft = Look.soft
    Box(
        Modifier
            .fillMaxSize()
            .groundAround(C.Ground, below = false)
            .drawWithContent {
                if (Look.flow) {
                    val c = Look.tint; val o = size.width * 0.15f
                    drawRect(Brush.verticalGradient(listOf(lerpColor(c, Color.Black, 0.35f), lerpColor(c, Color.Black, 0.62f), lerpColor(c, Color.Black, 0.82f)), startY = 0f, endY = size.height), Offset(-o, -o), Size(size.width + 2 * o, size.height + o))
                } else if (!soft) {
                    drawRect(Brush.radialGradient(listOf(tint.copy(alpha = 0.55f), tint.copy(alpha = 0.12f), Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.2f), radius = size.width * 1.0f))
                    drawRect(Brush.radialGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent), center = Offset(size.width * 0.95f, size.height * 0.55f), radius = size.width * 0.6f))
                } else {
                    val o = size.width * 0.15f
                    drawRect(Brush.verticalGradient(listOf(SoftSkin.now.backTop, SoftSkin.now.backBottom), startY = 0f, endY = size.height), Offset(-o, -o), Size(size.width + 2 * o, size.height + o))
                    grain?.let { drawRect(it, Offset(-o, -o), Size(size.width + 2 * o, size.height + o)) }
                }
                drawContent()
            },
        content = content,
    )
}

/** A screen's frame: its own backdrop when full screen; nothing extra inside a sheet. */
@Composable
fun ScreenShell(sheet: Boolean, tint: Color, accent: Color = C.Amber, content: @Composable BoxScope.() -> Unit) {
    if (sheet) Box(Modifier.fillMaxSize(), content = content) else Backdrop(tint, accent, content)
}

// ---- icons (24×24 line icons drawn from path data) ----

object I {
    const val Back = "M15 18l-6-6 6-6"
    const val Down = "M6 9l6 6 6-6"
    const val More = "M5 12h.01M12 12h.01M19 12h.01"
    const val Play = "M8 5v14l11-7z"
    const val Pause = "M7 5h4v14H7zM13 5h4v14h-4z"
    const val Prev = "M7 6h2v12H7zM20 6v12l-9-6z"
    const val Next = "M15 6h2v12h-2zM4 6v12l9-6z"
    const val Shuffle = "M16 3h5v5M4 20L21 3M21 16v5h-5M15 15l6 6M4 4l5 5"
    const val Repeat = "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3"
    const val Eq = "M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"
    const val Volume = "M11 5L6 9H2v6h4l5 4V5zM15.5 8.5a5 5 0 0 1 0 7M19 5a10 10 0 0 1 0 14"
    const val Headphones = "M3 18v-6a9 9 0 0 1 18 0v6M21 19a2 2 0 0 1-2 2h-1v-6h3zM3 19a2 2 0 0 0 2 2h1v-6H3z"
    const val Queue = "M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"
    const val Lyrics = "M4 6h16M4 10h10M4 14h16M4 18h8"
    const val Share = "M18 3a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM6 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM18 15a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4"
    const val Star = "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z"
    const val Search = "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM21 21l-4.3-4.3"
    const val Vibrate = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM3 9v6M21 9v6"
    const val Phone = "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2zM11 18h2"
    const val SdCard = "M8 2h9a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5zM9 6v3M12 6v3M15 6v3"
    const val Pencil = "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4"
    const val Grip = "M9 5h.01M15 5h.01M9 12h.01M15 12h.01M9 19h.01M15 19h.01"
    const val Folder = "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
    const val Album = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"
    const val Artist = "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0"
    const val Genre = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val HiRes = "M3 12h3l3-8 4 16 3-8h5"
    /** Stereo: a pair of speakers. Surround: a listener with sound from every side. */
    const val Stereo = "M3 4h7v16H3zM14 4h7v16h-7zM6.5 15a1.8 1.8 0 1 0 0-3.6 1.8 1.8 0 0 0 0 3.6zM17.5 15a1.8 1.8 0 1 0 0-3.6 1.8 1.8 0 0 0 0 3.6zM6.5 7.5h.01M17.5 7.5h.01"
    const val Surround = "M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM8 8a5.7 5.7 0 0 0 0 8M16 8a5.7 5.7 0 0 1 0 8M5 5a9.9 9.9 0 0 0 0 14M19 5a9.9 9.9 0 0 1 0 14"
    const val Playlist = "M3 6h12M3 12h12M3 18h8M17 18V8l4-2"
    const val Chart = "M4 20V10M10 20V4M16 20v-7M22 20H2"
    const val Clock = "M12 7v5l3 2M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z"
    /** Takeover: sound from outside coming into the app (an arrow into a box). */
    const val Takeover = "M21 3l-9 9M12 6v6h6M9 5H5v14h14v-4"
    const val Plug = "M9 2v6M15 2v6M6 8h12v4a6 6 0 0 1-12 0zM12 18v4"
    const val Library = "M4 4h4v16H4zM10 4h4v16h-4zM16 5l4 1-3 14-4-1z"
    /** DJ mode: two records and the fader between them. */
    const val Cue = "M8 4H4v16h4M16 4h4v16h-4M9.5 8.5l6 3.5-6 3.5z"
    const val Decks = "M7 4a5 5 0 1 0 0 10A5 5 0 0 0 7 4zM17 4a5 5 0 1 0 0 10 5 5 0 0 0 0-10zM7 9h.01M17 9h.01M4 19h16M13 17v4"
    const val Disc = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM10 8l6 4-6 4z"
    const val Settings = "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"
    const val Image = "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15 9h.01"
    const val Check = "M5 12l5 5 9-10"
    const val Close = "M6 6l12 12M18 6L6 18"
    const val Plus = "M12 5v14M5 12h14"
    const val Minus = "M5 12h14"
    const val Reset = "M3 12a9 9 0 1 0 3-6.7M3 4v5h5"
    const val Trash = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"
    const val Up = "M6 15l6-6 6 6"
    const val Note = "M9 18V5l12-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM21 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"
    const val Layers = "M12 3l9 5-9 5-9-5zM3 13l9 5 9-5M3 17l9 5 9-5"
    const val Eye = "M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"
    const val EyeOff = "M3 3l18 18M10.6 6.1A10 10 0 0 1 12 6c6 0 10 6 10 6a17 17 0 0 1-3.2 3.7M6.6 6.6C3.8 8.4 2 12 2 12s4 6 10 6a9.7 9.7 0 0 0 4-.9"
    const val Undo = "M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-4"
    const val Redo = "M15 14l5-5-5-5M20 9H9a5 5 0 0 0 0 10h4"
    const val Lasso = "M12 4c5 0 9 2.5 9 5.5S17 15 12 15 3 12.5 3 9.5 7 4 12 4zM7 14c-1 2 0 4 2 4s2 2 1 3"
    const val Brush = "M14 4l6 6-8 8-6-6zM6 12l-3 6 6-3"
    const val Wand = "M4 20L14 10M15 3v3M15 12v3M10.5 7.5h3M16.5 7.5h3M18.5 4l-1.5 1.5M18.5 11l-1.5-1.5"
    const val Eraser = "M16 4l5 5-10 10H6l-3-3zM9 9l6 6M6 19h14"
}

private val pathCache = HashMap<String, Path>()

private fun parsed(d: String): Path = pathCache.getOrPut(d) { PathParser().parsePathString(d).toPath() }

@Composable
fun Ico(d: String, color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier, filled: Boolean = false, stroke: Float = 2f) {
    val p = remember(d) { parsed(d) }
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 24f
        scale(s, s, pivot = Offset.Zero) {
            if (filled) drawPath(p, color, style = Fill)
            else drawPath(p, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}


fun lerpColor(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)
