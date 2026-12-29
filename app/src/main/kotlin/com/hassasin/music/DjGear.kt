package com.hassasin.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.ui.graphics.lerp as lerpColor

// The gear of the desk: turntables and a mixer, drawn the way they are built. One lamp hangs over it, up and to the left.

/** One turn of a record at 33⅓. */
private const val TURN = 1.8
private val DARK = Color(0xFF07080D)
private val STEEL = listOf(Color(0xFF6E727C), Color(0xFFE6E8EE), Color(0xFFA9ADB8), Color(0xFF4A4D56))

// ---- surfaces ----

private fun texture(w: Int, h: Int, at: (java.util.Random, Int, Int) -> Double): ShaderBrush {
    val r = java.util.Random(7); val px = IntArray(w * h) { k -> val v = at(r, k % w, k / w); (abs(v).coerceAtMost(60.0).toInt() shl 24) or (if (v > 0) 0xFFFFFF else 0) }
    return ShaderBrush(ImageShader(android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}
/** Metal brushed from left to right. */
private val brushed by lazy { var row = 0.0; var s = 0.0; texture(512, 256) { r, x, _ -> if (x == 0) { row = r.nextGaussian() * 7; s = 0.0 }; s = s * 0.95 + r.nextGaussian() * 1.7; row + s } }
/** Matt black paint with a fine grain. */
private val painted by lazy { texture(256, 256) { r, _, _ -> r.nextGaussian() * 6 } }

private fun DrawScope.screw(c: Offset, turn: Float) {
    val r = 3.6.dp.toPx()
    drawCircle(Color.Black.copy(alpha = 0.55f), r * 1.25f, c + Offset(0f, r * .15f))
    drawCircle(Brush.linearGradient(listOf(Color(0xFFB9BDC7), Color(0xFF585B64)), c - Offset(r, r), c + Offset(r, r)), r, c)
    rotate(turn, c) { drawLine(Color(0xFF17181C), c - Offset(r * .62f, 0f), c + Offset(r * .62f, 0f), r * .34f); drawLine(Color(0xFF17181C), c - Offset(0f, r * .62f), c + Offset(0f, r * .62f), r * .34f) }
}

/** A metal or painted front plate with a bevelled edge. */
internal fun Modifier.plate(shape: Shape, metal: Boolean, screws: Boolean = true): Modifier = this.shadow(9.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
    .background(Brush.verticalGradient(if (metal) listOf(Color(0xFF343844), Color(0xFF23262F), Color(0xFF171920)) else listOf(Color(0xFF1B1D25), Color(0xFF0F1015))))
    .drawWithCache {
        val sheen = Brush.linearGradient(0f to Color.White.copy(alpha = if (metal) 0.13f else 0.05f), 0.35f to Color.Transparent, 0.7f to Color.White.copy(alpha = if (metal) 0.05f else 0f), 1f to Color.Transparent, start = Offset.Zero, end = Offset(size.width, size.height))
        val e = 1.dp.toPx()
        onDrawWithContent {
            drawRect(if (metal) brushed else painted); drawRect(sheen)
            drawLine(Color.White.copy(alpha = if (metal) 0.34f else 0.16f), Offset(0f, e / 2), Offset(size.width, e / 2), e); drawLine(Color.Black.copy(alpha = 0.7f), Offset(0f, size.height - e), Offset(size.width, size.height - e), e * 2)
            if (screws) { val m = 8.dp.toPx(); screw(Offset(m, m), 20f); screw(Offset(size.width - m, m), 64f); screw(Offset(m, size.height - m), 41f); screw(Offset(size.width - m, size.height - m), 8f) }
            drawContent()
        }
    }

/** Black glass over a screen. */
internal fun Modifier.screen(shape: Shape): Modifier = this.clip(shape).background(Color(0xFF020307))
    .drawWithCache {
        val glare = Brush.linearGradient(0f to Color.White.copy(alpha = 0.07f), 0.42f to Color.White.copy(alpha = 0.02f), 0.421f to Color.Transparent, 1f to Color.Transparent, start = Offset.Zero, end = Offset(size.width * .55f, size.height * 2.2f)); val e = 1.dp.toPx()
        onDrawWithContent { drawContent(); drawRect(glare); drawLine(Color.Black, Offset(0f, 0f), Offset(size.width, 0f), e * 3); drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, size.height - e / 2), Offset(size.width, size.height - e / 2), e) }
    }

/** Words printed on the plate. */
@Composable
internal fun Print(text: String, modifier: Modifier = Modifier, color: Color = Color(0xFFC9CCD6)) = Text(text, style = mono(9.sp, FontWeight.Bold, color), maxLines = 1, modifier = modifier)

// ---- buttons ----

/** A round key in a steel ring; its light runs around the cap. */
@Composable
internal fun RoundKey(size: Dp, lit: Boolean, c: Color, desc: String, onClick: () -> Unit, face: @Composable (Color) -> Unit) {
    val touch = remember { MutableInteractionSource() }; val down by touch.collectIsPressedAsState(); val glow by animateFloatAsState(if (lit) 1f else 0f, tween(120), label = "key")
    Box(Modifier.size(size).clip(CircleShape).clickable(touch, null, onClick = onClick).semantics { contentDescription = desc }.drawBehind {
        val r = this.size.minDimension / 2; val m = center
        drawCircle(Color.Black.copy(alpha = 0.6f), r, m)
        drawCircle(Brush.sweepGradient(listOf(STEEL[2], STEEL[3], STEEL[0], STEEL[1], STEEL[2]), m), r * .96f, m)
        drawCircle(Color(0xFF08090C), r * .84f, m)
        // The ring of light, off a dull trace of its colour.
        drawCircle(lerpColor(lerpColor(c, Color.Black, 0.72f), c, glow), r * .77f, m, style = Stroke(r * .09f))
        if (glow > 0f) for (k in 1..3) drawCircle(c.copy(alpha = 0.16f * glow), r * .77f, m, style = Stroke(r * (.09f + k * .09f)))
        val y = if (down) 0f else -r * .035f
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3B3D45), Color(0xFF1D1E23), Color(0xFF111216)), m + Offset(-r * .22f, -r * .34f), r * .95f), r * .68f, m + Offset(0f, y))
        drawArc(Color.White.copy(alpha = if (down) 0.08f else 0.26f), 200f, 110f, false, m + Offset(-r * .655f, -r * .655f + y), Size(r * 1.31f, r * 1.31f), style = Stroke(1.dp.toPx()))
    }, contentAlignment = Alignment.Center) { face(if (lit) lerpColor(c, Color.White, 0.25f) else Color(0xFFE2E4EA)) }
}

/** Rubber that can be lit from inside. */
internal fun Modifier.rubber(on: Boolean, c: Color, shape: Shape, corner: Dp = 9.dp, /** The rubber itself is coloured, also while it rests. */ tint: Boolean = false): Modifier = this
    .then(if (on) Modifier.shadow(12.dp, shape, ambientColor = c, spotColor = c) else Modifier.shadow(3.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)).clip(shape)
    .drawWithCache {
        val r = CornerRadius(corner.toPx()); val e = 1.dp.toPx()
        val face = if (on) Brush.radialGradient(listOf(lerpColor(c, Color.White, 0.42f), c, lerpColor(c, Color.Black, 0.42f)), Offset(size.width / 2, size.height / 2), max(size.width, size.height) * .72f) else if (tint) Brush.verticalGradient(listOf(lerpColor(Color(0xFF2A2D36), c, .62f), lerpColor(Color(0xFF1E2028), c, .42f), lerpColor(Color(0xFF14151B), c, .26f))) else Brush.verticalGradient(listOf(Color(0xFF3B3F4B), Color(0xFF272A33), Color(0xFF191B22)))
        onDrawBehind {
            drawRoundRect(face, cornerRadius = r)
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (on) 0.5f else 0.2f), Color.Transparent, Color.Black.copy(alpha = 0.55f))), Offset(e / 2, e / 2), Size(size.width - e, size.height - e), r, style = Stroke(e * 1.4f))
        }
    }

/** A rubber pad for the finger. */
@Composable
internal fun Rub(text: String, on: Boolean, d: Int, modifier: Modifier = Modifier, desc: String = text, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp); val long by rememberUpdatedState(onLong); val tap by rememberUpdatedState(onClick)
    Box(modifier.rubber(on, deckColor(d), shape).pointerInput(onLong != null) { detectTapGestures(onLongPress = if (long != null) { _ -> long?.invoke() } else null) { tap() } }.semantics { contentDescription = "Deck ${"AB"[d]} $desc${if (on) ", on" else ""}" }, contentAlignment = Alignment.Center) {
        Text(text, style = body(12.sp, FontWeight.Bold, if (on) DARK else Color(0xFFE2E4EA)), maxLines = 1 + text.count { it == '\n' }, textAlign = TextAlign.Center)
    }
}

/** A small key with a lamp above its name. */
@Composable
internal fun Slab(text: String, lit: Boolean, c: Color, desc: String, modifier: Modifier, lamp: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    Box(modifier.rubber(false, c, shape, 7.dp).clickable(onClick = onClick).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (lamp) { Lamp(lit, c, if (small) 14.dp else 18.dp); Spacer(Modifier.height(if (small) 4.dp else 3.dp)) }
            Text(text, style = body(if (small) 11.sp else 12.sp, FontWeight.Bold, if (lit) lerpColor(c, Color.White, 0.45f) else Color(0xFFE2E4EA)), maxLines = 1)
        }
    }
}
@Composable
internal fun Lamp(lit: Boolean, c: Color, w: Dp = 18.dp) = Canvas(Modifier.size(w, 3.5.dp)) { val r = CornerRadius(size.height); if (lit) drawRoundRect(c.copy(alpha = 0.3f), Offset(-3.dp.toPx(), -2.5.dp.toPx()), Size(size.width + 6.dp.toPx(), size.height + 5.dp.toPx()), CornerRadius(size.height * 2)); drawRoundRect(if (lit) lerpColor(c, Color.White, 0.3f) else Color(0xFF0B0C10), cornerRadius = r) }

// ---- faders and knobs ----

/** The cap of a fader, hollow in the middle for a fingertip; [flat]: it moves up and down. */
private fun DrawScope.cap(c: Offset, along: Float, across: Float, flat: Boolean, line: Color) {
    val w = if (flat) across else along; val h = if (flat) along else across; val r = CornerRadius(3.dp.toPx())
    for (k in 1..3) drawRoundRect(Color.Black.copy(alpha = 0.22f), Offset(c.x - w / 2 - k, c.y - h / 2 + k * 2.2f), Size(w + k * 2, h + k * 1.6f), r)
    val tones = listOf(0f to Color(0xFF5B5E68), 0.12f to Color(0xFF33353C), 0.44f to Color(0xFF131418), 0.56f to Color(0xFF1B1C21), 0.88f to Color(0xFF45474F), 1f to Color(0xFF1C1D22)).toTypedArray()
    drawRoundRect(if (flat) Brush.verticalGradient(*tones, startY = c.y - h / 2, endY = c.y + h / 2) else Brush.horizontalGradient(*tones, startX = c.x - w / 2, endX = c.x + w / 2), Offset(c.x - w / 2, c.y - h / 2), Size(w, h), r)
    for (k in listOf(-.36f, -.26f, .26f, .36f)) if (flat) drawLine(Color.Black.copy(alpha = 0.6f), Offset(c.x - w * .42f, c.y + h * k), Offset(c.x + w * .42f, c.y + h * k), 1.4f) else drawLine(Color.Black.copy(alpha = 0.6f), Offset(c.x + w * k, c.y - h * .42f), Offset(c.x + w * k, c.y + h * .42f), 1.4f)
    drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(c.x - w / 2, c.y - h / 2), Size(w, h), r, style = Stroke(1f))
    val t = 2.dp.toPx(); if (flat) drawLine(line, Offset(c.x - w / 2 + 1, c.y), Offset(c.x + w / 2 - 1, c.y), t) else drawLine(line, Offset(c.x, c.y - h / 2 + 1), Offset(c.x, c.y + h / 2 - 1), t)
}
/** The slit a fader runs in. */
private fun DrawScope.slit(a: Offset, b: Offset) { val w = 5.dp.toPx(); drawLine(Color.White.copy(alpha = 0.13f), a + Offset(1f, 1.5f), b + Offset(1f, 1.5f), w, StrokeCap.Round); drawLine(Color(0xFF020204), a, b, w, StrokeCap.Round) }

/** A light in the slit from where it rests to where it stands. */
private fun DrawScope.glow(a: Offset, b: Offset, c: Color) { if ((a - b).getDistance() < 1f) return; for (k in 3 downTo 1) drawLine(c.copy(alpha = 0.13f), a, b, (5 + k * 4).dp.toPx(), StrokeCap.Round); drawLine(lerpColor(c, Color.White, 0.25f), a, b, 5.dp.toPx(), StrokeCap.Round) }

/** A tall slider of the equaliser: it rests in the middle, a double tap puts it back, and the key under it takes that part out. */
@Composable
internal fun Tall(label: String, d: Int, value: Float, text: String, off: Boolean, modifier: Modifier, key: String?, onKey: () -> Unit, onChange: (Float) -> Unit) {
    val v by rememberUpdatedState(value); val change by rememberUpdatedState(onChange); val c = deckColor(d)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, style = mono(11.sp, FontWeight.Bold, if (off) C.Limit else deckText(d)), maxLines = 1)
        Canvas(Modifier.fillMaxWidth().weight(1f).pointerInput(Unit) {
            val pad = 14.dp.toPx(); var tap = 0L
            awaitEachGesture { val p = awaitFirstDown(); p.consume(); val from = v; var far = false
                while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; e.consume(); if (!e.pressed) { if (!far) { if (e.uptimeMillis - tap < 320) change(0.5f); tap = e.uptimeMillis }; break }
                    val m = p.position.y - e.position.y; if (abs(m) > 4.dp.toPx()) far = true; if (far) { var n = from + m / (size.height - 2 * pad); if (abs(n - 0.5f) < 0.03f) n = 0.5f; change(n.coerceIn(0f, 1f)) } } }
        }.semantics { contentDescription = "Deck ${"AB"[d]} $label $text" }) {
            val pad = 14.dp.toPx(); val h = size.height - 2 * pad; val x = size.width / 2; val y = pad + h * (1 - v)
            for (n in 0..8) { val q = pad + h * n / 8; val l = (if (n == 4) 17 else 11).dp.toPx(); drawLine(Color.White.copy(alpha = if (n == 4) 0.6f else 0.22f), Offset(x - l, q), Offset(x + l, q), 1.dp.toPx()) }
            slit(Offset(x, pad - 5.dp.toPx()), Offset(x, pad + h + 5.dp.toPx())); glow(Offset(x, pad + h / 2), Offset(x, y), if (off) C.Limit else c); cap(Offset(x, y), 22.dp.toPx(), 34.dp.toPx(), true, if (off) C.Limit else c)
        }
        if (key != null) Slab(label, off, C.Limit, "Deck ${"AB"[d]} $key", Modifier.fillMaxWidth().height(36.dp), small = true, onClick = onKey) else Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) { Text(label, style = body(11.sp, FontWeight.Bold, Color(0xFFE2E4EA))) }
    }
}

/** A slider that lies flat, 0 to 1. */
@Composable
internal fun Slide(value: Float, c: Color, desc: String, modifier: Modifier, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    Canvas(modifier.pointerInput(Unit) { val pad = 14.dp.toPx(); 
        fun at(x: Float) = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
        awaitEachGesture { val p = awaitFirstDown(); p.consume(); change(at(p.position.x)); while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; if (!e.pressed) break; change(at(e.position.x)); e.consume() } } }.semantics { contentDescription = "$desc ${(value * 100).toInt()}%" }) {
        val pad = 14.dp.toPx(); val m = size.height / 2; val x = pad + (size.width - 2 * pad) * value; slit(Offset(pad, m), Offset(size.width - pad, m)); glow(Offset(pad, m), Offset(x, m), c); cap(Offset(x, m), 22.dp.toPx(), 28.dp.toPx(), false, c)
    }
}

/** A plate for one finger: across = how much of the effect, up = how fast. It works while it is touched; [locked] it stays on. */
@Composable
internal fun Touch(d: Int, across: Float, up: Float, on: Boolean, marks: List<String>, modifier: Modifier, down: (Float, Float) -> Unit, move: (Float, Float) -> Unit, let: () -> Unit) {
    val dn by rememberUpdatedState(down); val mv by rememberUpdatedState(move); val lt by rememberUpdatedState(let); val c = deckColor(d)
    Box(modifier.screen(RoundedCornerShape(10.dp)).pointerInput(Unit) { 
        fun x(o: Offset) = (o.x / size.width).coerceIn(0f, 1f)
        fun y(o: Offset) = 1 - (o.y / size.height).coerceIn(0f, 1f)
        awaitEachGesture { val p = awaitFirstDown(); p.consume(); dn(x(p.position), y(p.position)); try { while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; e.consume(); if (!e.pressed) break; mv(x(e.position), y(e.position)) } } finally { lt() } } }.semantics { contentDescription = "Deck ${"AB"[d]} effect plate: hold and move" }) {
        Canvas(Modifier.fillMaxSize()) {
            for (k in 1..7) drawLine(c.copy(alpha = 0.10f), Offset(size.width * k / 8, 0f), Offset(size.width * k / 8, size.height), 1f); for (k in 1 until marks.size) drawLine(c.copy(alpha = 0.22f), Offset(0f, size.height * k / marks.size), Offset(size.width, size.height * k / marks.size), 1.5f)
            val o = Offset(size.width * across, size.height * (1 - up)); if (on) for (k in 4 downTo 1) drawCircle(c.copy(alpha = 0.12f), (12 + k * 10).dp.toPx(), o)
            drawLine(c.copy(alpha = if (on) 0.6f else 0.25f), Offset(o.x, 0f), Offset(o.x, size.height), 1.5f); drawLine(c.copy(alpha = if (on) 0.6f else 0.25f), Offset(0f, o.y), Offset(size.width, o.y), 1.5f); drawCircle(if (on) lerpColor(c, Color.White, 0.5f) else c.copy(alpha = 0.6f), 9.dp.toPx(), o)
        }
        Column(Modifier.fillMaxHeight().padding(start = 7.dp)) { marks.reversed().forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { Text(it, style = mono(11.sp, FontWeight.Bold, C.TextMid)) } } }
        Text("More", style = body(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 5.dp))
    }
}

/** The volume of a deck, with its lamps beside it. */
@Composable
internal fun Channel(d: Int, frame: State<Long>, modifier: Modifier) {
    val k = Dj.engine.decks[d]; val c = deckColor(d)
    Canvas(modifier.pointerInput(d) {
        val pad = 14.dp.toPx()
        awaitEachGesture { val p = awaitFirstDown(); p.consume(); val from = k.level; while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; if (!e.pressed) break; k.level = (from - (e.position.y - p.position.y) / (size.height - 2 * pad)).coerceIn(0f, 1f); e.consume() } }
    }.semantics { contentDescription = "Deck ${"AB"[d]} volume" }) {
        frame.value
        val pad = 14.dp.toPx(); val h = size.height - 2 * pad; val lamps = 6.dp.toPx(); val x = if (d == 0) size.width * .44f else size.width * .56f; val y = pad + h * (1 - k.level)
        for (n in 0..10) { val q = pad + h * n / 10; val l = (if (n % 5 == 0) 12 else 8).dp.toPx(); drawLine(Color.White.copy(alpha = if (n % 5 == 0) 0.5f else 0.24f), Offset(x - l, q), Offset(x + l, q), 1.dp.toPx()) }
        slit(Offset(x, pad - 5.dp.toPx()), Offset(x, pad + h + 5.dp.toPx())); glow(Offset(x, pad + h), Offset(x, y), c)
        // Fourteen lamps from quiet to too loud.
        val lx = if (d == 0) size.width - lamps else 0f; val now = if (k.playing) ((20 * log10(k.peak.coerceAtLeast(1e-4f)) + 34) / 34).coerceIn(0f, 1f) * 14 else 0f; val s = h / 14
        for (n in 0 until 14) { val on = n < now; val col = if (n < 10) C.Ok else if (n < 13) C.Warn else C.Limit; val o = Offset(lx, pad + h - (n + 1) * s + s * .14f); if (on) drawRoundRect(col.copy(alpha = 0.22f), o - Offset(2f, 2f), Size(lamps + 4, s * .72f + 4), CornerRadius(4f)); drawRoundRect(if (on) col else lerpColor(col, Color.Black, 0.84f), o, Size(lamps, s * .72f), CornerRadius(2f)) }
        cap(Offset(x, y), 28.dp.toPx(), 36.dp.toPx(), true, c)
    }
}

/** From one record to the other. A tap on an end lets it glide over by itself. */
@Composable
internal fun Cross(frame: State<Long>, modifier: Modifier) {
    Canvas(modifier.pointerInput(Unit) {
        val pad = 17.dp.toPx(); fun at(x: Float) = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
        awaitEachGesture { val p = awaitFirstDown(); p.consume(); val from = Dj.engine.cross; var far = false
            while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; e.consume(); if (!e.pressed) { if (!far) { val x = at(p.position.x); if (x < 0.25f) Dj.glide(0) else if (x > 0.75f) Dj.glide(1) else Dj.cross(x) }; break }
                if (abs(e.position.x - p.position.x) > 4.dp.toPx()) far = true; if (far) Dj.cross((from + (e.position.x - p.position.x) / (size.width - 2 * pad)).coerceIn(0f, 1f)) } }
    }.semantics { contentDescription = "Crossfader; tap an end to glide there" }) {
        frame.value
        val e = Dj.engine; val p = e.progress; val x = if (p >= 0) (if (e.from == 0) p else 1 - p) else e.cross; val pad = 17.dp.toPx(); val w = size.width - 2 * pad; val m = size.height / 2
        for (k in 0..10) { val q = pad + w * k / 10; val l = (if (k % 5 == 0) 14 else 9).dp.toPx(); drawLine(if (k == 0) C.Amber else if (k == 10) C.Teal else Color.White.copy(alpha = if (k == 5) 0.5f else 0.24f), Offset(q, m - l), Offset(q, m + l), (if (k % 10 == 0) 2.5f else 1f).dp.toPx()) }
        slit(Offset(pad - 5.dp.toPx(), m), Offset(size.width - pad + 5.dp.toPx(), m)); val o = Offset(pad + w * x, m)
        // Lit from the middle towards the song that is heard.
        glow(Offset(pad + w / 2, m), o, lerpColor(C.Amber, C.Teal, x)); cap(o, 28.dp.toPx(), 38.dp.toPx(), false, lerpColor(C.Amber, C.Teal, x))
    }
}

/** Slower at the top, faster at the bottom, like on every turntable. */
@Composable
private fun Pitch(d: Int, frame: State<Long>, modifier: Modifier) {
    val k = Dj.engine.decks[d]; val s = AppState.settings.value; val range = s.djRange / 100f; val pct by remember(d) { derivedStateOf { frame.value; Math.round((k.tempo - 1) * 1000) / 10f } }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().weight(1f).pointerInput(range) {
            val pad = 13.dp.toPx()
            awaitEachGesture { val p = awaitFirstDown(); p.consume(); val from = k.tempo; while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; if (!e.pressed) break; val m = e.position.y - p.position.y
                if (abs(m) > 4) { k.sync = false; var x = from - 1 + m / (size.height - 2 * pad) * 2 * range; if (abs(x) < range * 0.02) x = 0.0; k.tempo = 1 + x.coerceIn(-range.toDouble(), range.toDouble()) }; e.consume() } }
        }.semantics { contentDescription = "Deck ${"AB"[d]} tempo" }) {
            frame.value
            val pad = 13.dp.toPx(); val h = size.height - 2 * pad; val m = size.width / 2; val y = pad + h * ((((k.tempo - 1) / range).toFloat().coerceIn(-1f, 1f) + 1) / 2)
            // A dark bed let into the metal.
            drawRoundRect(Color(0xFF101115), Offset(m - 15.dp.toPx(), 0f), Size(30.dp.toPx(), size.height), CornerRadius(5.dp.toPx())); drawRoundRect(Color.Black.copy(alpha = 0.8f), Offset(m - 15.dp.toPx(), 0f), Size(30.dp.toPx(), size.height), CornerRadius(5.dp.toPx()), style = Stroke(2f))
            for (n in 0..16) { val q = pad + h * n / 16; val l = (if (n == 8) 13 else if (n % 4 == 0) 11 else 7).dp.toPx(); drawLine(Color.White.copy(alpha = if (n % 8 == 0) 0.65f else 0.28f), Offset(m - l, q), Offset(m + l, q), 1.dp.toPx()) }
            slit(Offset(m, pad), Offset(m, pad + h)); if (abs(k.tempo - 1) < 0.0005) drawCircle(C.Ok, 2.5.dp.toPx(), Offset(size.width - 4.dp.toPx(), pad + h / 2))
            cap(Offset(m, y), 20.dp.toPx(), 28.dp.toPx(), true, Color.White)
        }
        Print("%+.1f%%".format(pct), Modifier.padding(top = 2.dp), if (abs(pct) < 0.05) Color(0xFFC9CCD6) else deckText(d))
    }
}

// ---- the turntable ----

/**
 * Put a finger on the record to hold the song, turn it to scratch or to find a place, let go to play on. The needle stands where the song is: lift it and
 * put it down somewhere else to go there. The ring around it is the whole song, from the top once around: tap or drag there to go to any place. The grooves are the song itself, bright where it is loud and violet where the chorus is.
 */
@Composable
internal fun Turntable(d: Int, frame: State<Long>, modifier: Modifier, pick: (Int) -> Unit) {
    val deck = Dj.engine.decks[d]; val t = Dj.tracks[d]; val col = deckColor(d); val info by remember(d) { derivedStateOf { frame.value; deck.info } }
    // Where the needle is held, as a part of the song; under 0 = it rests in the groove.
    var lift by remember(t?.id) { mutableFloatStateOf(-1f) }
    // Where the finger is on the ring, the same way.
    var ring by remember(t?.id) { mutableFloatStateOf(-1f) }
    BoxWithConstraints(modifier) {
        val side = 46.dp; /** The ring around the platter: how far out it goes, and how wide it is. */ val out = minOf((maxWidth - side) / 2, maxHeight / 2) - 1.dp; val band = 15.dp; val r = out - band - 4.dp; val cx = (maxWidth - side) / 2; val cy = maxHeight / 2; val pivotX = maxWidth - side / 2 + 2.dp; val pivotY = cy - r + 26.dp
        val spot by remember(d) { derivedStateOf { frame.value; val i = deck.info; if (i == null) -1f else ((deck.sec / i.durSec).coerceIn(0.0, 1.0) * 400).toInt() / 400f } }
        // Out to the edge of the record when there is none.
        val rest by animateFloatAsState(if (lift >= 0) lift else if (spot < 0) -0.32f else spot, tween(if (lift >= 0) 1 else 420), label = "arm")
        fun groove(f: Float, rp: Float) = rp * (.885f - f * .455f)
        run {
            Canvas(Modifier.fillMaxSize()) {
                // The platter sits in the plinth and throws its shadow down to the right.
                val c = Offset(cx.toPx(), cy.toPx()); val rp = r.toPx(); frame.value
                // Its light under the platter while it turns, stronger with the beat.
                if (deck.playing && !Dj.paused) { val b = deck.beat; val f = (1 - (b - kotlin.math.floor(b))).toFloat(); drawCircle(Brush.radialGradient(0.72f to col.copy(alpha = 0.34f + 0.22f * f * f), 1f to Color.Transparent, center = c, radius = rp * 1.3f), rp * 1.3f, c) }
                for (k in 1..5) drawCircle(Color.Black.copy(alpha = 0.13f), rp + k * 1.6f, c + Offset(k * 1.2f, k * 2f))
                drawCircle(Color(0xFF0A0B0D), rp + 1.dp.toPx(), c)
            }
            SeekRing(d, frame, ring, band, Modifier.offset(cx - out, cy - out).size(out * 2))
            Box(Modifier.offset(cx - out, cy - out).size(out * 2).pointerInput(d, t?.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(); val i = deck.info
                    if (!deck.loaded || i == null) { if (waitForUpOrCancellation() != null && !deck.loaded) pick(d); return@awaitEachGesture }
                    val mx = size.width / 2f; val rp = r.toPx(); val o = Offset((cx - out).toPx(), (cy - out).toPx()); val pv = Offset(pivotX.toPx(), pivotY.toPx()) - o; val tip = tip(Offset(mx, mx), pv, groove((deck.sec / i.durSec).toFloat().coerceIn(0f, 1f), rp), rp).first
                    val far = (down.position - Offset(mx, mx)).getDistance(); val onTip = (down.position - tip).getDistance() < 30.dp.toPx()
                    if (far > rp + 1.dp.toPx() && !onTip) {
                        // The ring: once around is the whole song.
                        if (far > mx + 16.dp.toPx()) return@awaitEachGesture
                        down.consume(); Dj.touched(); fun part(p: Offset): Float { val a = atan2((p.x - mx).toDouble(), (mx - p.y).toDouble()) / (2 * PI); return (if (a < 0) a + 1 else a).toFloat() }
                        ring = part(down.position).coerceAtMost(0.995f)
                        try { var ok = true; while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id }; if (e == null) { ok = false; break }; if (!e.pressed) break
                            // It does not go over the top from the end to the beginning.
                            val x = part(e.position); ring = if (abs(x - ring) < 0.5f) x.coerceAtMost(0.995f) else if (ring > 0.5f) 0.995f else 0f; e.consume() }
                            if (ok) Dj.seek(d, ring * i.durSec.toDouble()) } finally { ring = -1f }
                        return@awaitEachGesture
                    }
                    down.consume()
                    if ((down.position - tip).getDistance() < 30.dp.toPx()) {
                        // The needle.
                        val by = (tip - Offset(mx, mx)).getDistance() - (down.position - Offset(mx, mx)).getDistance(); var moved = false
                        lift = (deck.sec / i.durSec).toFloat().coerceIn(0f, 1f); Dj.touched()
                        try { while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break; if (!e.pressed) break; if ((e.position - down.position).getDistance() > 5.dp.toPx()) moved = true
                            if (moved) lift = ((.885f - ((e.position - Offset(mx, mx)).getDistance() + by) / rp) / .455f).coerceIn(0f, 0.995f); e.consume() }
                            if (moved) Dj.seek(d, lift * i.durSec.toDouble()) } finally { lift = -1f }
                        return@awaitEachGesture
                    }
                    fun angle(p: Offset) = atan2((p.y - mx).toDouble(), (p.x - mx).toDouble())
                    var a = angle(down.position); val end = i.durSec.toDouble()
                    deck.holdAt = deck.sec; deck.held = true; Dj.touched()
                    try {
                        while (true) {
                            val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break; if (!e.pressed) break; val b = angle(e.position)
                            // Right at the middle a hair's movement would be half a turn.
                            if (hypot(e.position.x - mx, e.position.y - mx) > rp * 0.12f) { var x = b - a; if (x > PI) x -= 2 * PI; if (x < -PI) x += 2 * PI; deck.holdAt = (deck.holdAt + x / (2 * PI) * TURN).coerceIn(0.0, end) }
                            a = b; e.consume()
                        }
                    } finally { deck.held = false; Dj.moved() }
                }
            }.semantics { contentDescription = "Deck ${"AB"[d]} record${if (t == null) ", tap to choose a song" else ", turn it to scratch, or drag the ring around it to go to any place"}" }, contentAlignment = Alignment.Center) { Box(Modifier.size(r * 2), contentAlignment = Alignment.Center) {
                fun Modifier.spin() = this.graphicsLayer { frame.value; val now = deck.sec - (if (deck.playing && !deck.held && !Dj.paused) Dj.lag * deck.speed else 0.0); rotationZ = (now / TURN * 360 % 360).toFloat() }
                // The rim: turned aluminium with the dots that show how even it runs.
                Box(Modifier.fillMaxSize().drawWithCache { val rp = size.minDimension / 2; val center = Offset(size.width / 2, size.height / 2); val b = Brush.sweepGradient(listOf(Color(0xFF8B8F9A), Color(0xFF3B3E46), Color(0xFF6E727C), Color(0xFFF1F3F7), Color(0xFF7F838E), Color(0xFF33353C), Color(0xFF9CA0AB), Color(0xFFE3E5EB), Color(0xFF8B8F9A)), center); onDrawBehind { drawCircle(b, rp, center); drawCircle(Color.Black.copy(alpha = 0.45f), rp * .9995f, center, style = Stroke(1.5f)) } })
                Box(Modifier.fillMaxSize().spin().drawWithCache { val rp = size.minDimension / 2; val center = Offset(size.width / 2, size.height / 2); val n = 96; val p = (0 until n * 2).map { k -> val a = 2 * PI * (k / 2 + (k % 2) * .5) / n; val q = rp * (if (k % 2 == 0) .981f else .954f); Offset(center.x + cos(a).toFloat() * q, center.y + sin(a).toFloat() * q) }; val dot = rp * .0085f
                    onDrawBehind { for (o in p) { drawCircle(Color.Black.copy(alpha = 0.6f), dot * 1.25f, o + Offset(dot * .4f, dot * .5f)); drawCircle(Color(0xFFF4F5F8), dot, o) } } })
                val i = info
                if (t == null) Box(Modifier.fillMaxSize().padding(r * .075f).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF24262C), Color(0xFF15161A)))).drawBehind { drawRect(painted); drawCircle(col.copy(alpha = 0.55f), size.minDimension * .43f, style = Stroke(2.dp.toPx())) }, contentAlignment = Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Ico(I.Plus, col, 28.dp); Text("Choose a song", style = body(13.sp, FontWeight.Bold), modifier = Modifier.padding(top = 4.dp)) } }
                else {
                    val rings = remember(i) { i?.let { x -> val n = 92; val w = x.wave.size / 3; val top = FloatArray(n) { k -> var m = 0f; val a = k * w / n; val z = ((k + 1) * w / n).coerceAtLeast(a + 1); for (q in a until z) if (q < w) m += (x.wave[q * 3].toInt() and 255) + (x.wave[q * 3 + 1].toInt() and 255); m / (z - a) / 510f }; val lo = top.min(); val hi = top.max(); FloatArray(n) { k -> val y = (top[k] - lo) / (hi - lo).coerceAtLeast(.01f); val b = x.beatAt((k + .5) / n * x.durSec).toInt(); if (x.choruses.any { b in it }) -y - .001f else y } } }
                    Box(Modifier.fillMaxSize().drawWithCache {
                        val rp = size.minDimension / 2; val m = Offset(size.width / 2, size.height / 2); val vinyl = Brush.radialGradient(listOf(Color(0xFF17181C), Color(0xFF0B0B0E), Color(0xFF101115)), m, rp * .93f)
                        onDrawBehind {
                            drawCircle(Color.Black.copy(alpha = 0.5f), rp * .94f, m + Offset(1.5f, 3f)); drawCircle(vinyl, rp * .93f, m)
                        }
                    })
                    Box(Modifier.fillMaxSize().spin(), contentAlignment = Alignment.Center) { ArtBox(albumOf(t), r * 1.85f, r * .925f) }
                    Box(Modifier.fillMaxSize().drawWithCache {
                        val rp = size.minDimension / 2; val m = Offset(size.width / 2, size.height / 2); val shade = Brush.radialGradient(0f to Color.Black.copy(alpha = .30f), .8f to Color.Black.copy(alpha = .22f), 1f to Color.Black.copy(alpha = .55f), center = m, radius = rp * .93f)
                        // Light on grooves is a narrow bow-tie that stays where the lamp is while the record turns under it.
                        val w = Color.White; val bow = Brush.sweepGradient(0f to w.copy(alpha = .02f), .07f to w.copy(alpha = .09f), .12f to Color.Transparent, .29f to Color.Transparent, .345f to w.copy(alpha = .10f), .375f to w.copy(alpha = .30f), .405f to w.copy(alpha = .09f), .47f to Color.Transparent, .57f to w.copy(alpha = .06f), .62f to Color.Transparent, .79f to Color.Transparent, .845f to w.copy(alpha = .13f), .875f to w.copy(alpha = .42f), .905f to w.copy(alpha = .12f), .97f to Color.Transparent, 1f to w.copy(alpha = .02f), center = m)
                        onDrawBehind {
                            drawCircle(shade, rp * .93f, m)
                            rings?.let { x -> val step = rp * .455f / x.size; for (k in x.indices) { val y = abs(x[k]); drawCircle(Color.Black.copy(alpha = .34f - .26f * y), rp * .885f - step * (k + .5f), m, style = Stroke(step * .5f)); if (x[k] < 0) drawCircle(C.Violet.copy(alpha = .30f), rp * .885f - step * k, m, style = Stroke(step * .3f)) } }
                            val a = rp * .40f; val z = rp * .92f; drawCircle(bow, (a + z) / 2, m, style = Stroke(z - a))
                            drawCircle(Color.White.copy(alpha = 0.16f), rp * .925f, m, style = Stroke(1.2f)); drawCircle(Color.Black.copy(alpha = .55f), rp * .385f, m, style = Stroke(rp * .05f))
                        }
                    })
                    Box(Modifier.fillMaxSize().spin().drawBehind {
                        val rp = size.minDimension / 2; val m = Offset(size.width / 2, size.height / 2)
                        // The label: glossy black with a ring in the colour of the deck, and a notch, so the hand knows how far it has turned.
                        drawCircle(Color(0xFF0C0D11), rp * .35f, m); drawCircle(col, rp * .335f, m, style = Stroke(rp * .026f)); drawLine(Color(0xFFF2F0E6), Offset(m.x, m.y - rp * .30f), Offset(m.x, m.y - rp * .19f), 3.dp.toPx(), StrokeCap.Round)
                    })
                    Canvas(Modifier.fillMaxSize()) {
                        val rp = size.minDimension / 2; val m = center; val q = rp * .35f; frame.value
                        // The four beats of the bar.
                        val i2 = deck.info; if (i2 != null && i2.sure) { val n = Math.floorMod(kotlin.math.floor(deck.beat).toInt() - i2.bar, 4); for (k in 0..3) { val a = Math.toRadians(-135.0 + k * 90); val o = m + Offset(cos(a).toFloat(), sin(a).toFloat()) * (rp * .155f); val lit = k == n && deck.playing; if (lit) drawCircle(col.copy(alpha = .35f), 6.dp.toPx(), o); drawCircle(if (lit) lerpColor(col, Color.White, .4f) else Color(0xFF2B2D36), 3.dp.toPx(), o) } }
                        drawCircle(Brush.linearGradient(listOf(Color.White.copy(alpha = .22f), Color.Transparent, Color.Black.copy(alpha = .25f)), m - Offset(q, q), m + Offset(q, q)), q, m); drawCircle(Color.Black.copy(alpha = .4f), q, m, style = Stroke(1.5f))
                        // The spindle.
                        val s = 3.6.dp.toPx(); drawCircle(Color.Black.copy(alpha = .5f), s * 1.25f, m + Offset(s * .5f, s * .8f)); drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFB2B6C0), Color(0xFF53565F)), m - Offset(s * .35f, s * .4f), s * 1.5f), s, m)
                    }
                    val f = Dj.loading[d]; if (f >= 0f && !deck.loaded) Text("Reading… ${(f * 100).toInt()}%", style = body(13.sp, FontWeight.Bold), modifier = Modifier.background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
                }
            } }
        }
        Pitch(d, frame, Modifier.offset(maxWidth - side + 4.dp, cy - r + 70.dp).size(side - 2.dp, cy + r - (cy - r + 70.dp)))
        run {
            Canvas(Modifier.fillMaxSize()) { val rp = r.toPx(); val c = Offset(cx.toPx(), cy.toPx()); val p = Offset(pivotX.toPx(), pivotY.toPx()); val (at, a) = tip(c, p, groove(rest, rp), rp); arm(p, at, a, col, lift >= 0) }
            val held = if (ring >= 0) ring else lift; if (held >= 0) info?.let { Text(mmss(held * it.durSec.toDouble()), style = mono(15.sp, FontWeight.Bold), modifier = Modifier.align(Alignment.TopStart).offset(cx - 28.dp, cy - 14.dp).background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) }
        }
    }
}

/** The whole song once around the platter, beginning at the top: how loud it is, where the chorus and the cues are, and a slider that stands where the song is. [at]: where a finger holds it, under 0 = nobody does. */
@Composable
private fun SeekRing(d: Int, frame: State<Long>, at: Float, band: Dp, modifier: Modifier) {
    val deck = Dj.engine.decks[d]; val col = deckColor(d); val i by remember(d) { derivedStateOf { frame.value; deck.info } }
    val n = 120; val bars = remember(i) { i?.let { x -> val w = x.wave.size / 3; val l = FloatArray(n) { k -> val a = k * w / n; val z = ((k + 1) * w / n).coerceAtLeast(a + 1); var m = 0f; for (q in a until minOf(z, w)) m += (x.wave[q * 3].toInt() and 255) + (x.wave[q * 3 + 1].toInt() and 255); m / (z - a) }; val top = l.max().coerceAtLeast(1f); FloatArray(n) { k -> (l[k] / top).coerceIn(0.08f, 1f) } } }
    val chorus = remember(i) { i?.let { x -> BooleanArray(n) { k -> val b = x.beatAt((k + .5) / n * x.durSec).toInt(); x.choruses.any { b in it } } } }
    Canvas(modifier) { frame.value; val m = center; val w = band.toPx(); val mid = size.minDimension / 2 - w / 2
        // A groove milled into the plinth.
        drawCircle(Color(0xFF050608), mid, m, style = Stroke(w)); drawCircle(Color.Black.copy(alpha = 0.8f), mid + w / 2 - 1, m, style = Stroke(2f)); drawCircle(Color.White.copy(alpha = 0.14f), mid + w / 2, m, style = Stroke(1f)); drawCircle(Color.White.copy(alpha = 0.07f), mid - w / 2, m, style = Stroke(1f))
        val x = i ?: return@Canvas; val b = bars ?: return@Canvas; val f = if (at >= 0) at else (deck.sec / x.durSec).toFloat().coerceIn(0f, 1f); val reach = (w - 6.dp.toPx())
        fun spot(p: Float, rho: Float): Offset { val a = p * 2 * PI - PI / 2; return m + Offset(cos(a).toFloat(), sin(a).toFloat()) * rho }
        for (k in 0 until n) { val p = (k + .5f) / n; val h = reach * (0.25f + 0.75f * b[k]) / 2; val on = p <= f; val c = if (on) col else if (chorus!![k]) lerpColor(C.Violet, Color.Black, 0.25f) else Color(0xFF4A4E5C)
            drawLine(c, spot(p, mid - h), spot(p, mid + h), (2 * PI * mid / n * 0.55).toFloat(), StrokeCap.Round) }
        if (deck.loopOn) { val a = (deck.loopIn / x.durSec).toFloat(); val z = (deck.loopOut / x.durSec).toFloat(); drawArc(Color.White, a * 360 - 90, max(1.5f, (z - a) * 360), false, m - Offset(mid + w / 2, mid + w / 2), Size(mid * 2 + w, mid * 2 + w), style = Stroke(2.dp.toPx())) }
        for (q in Dj.cues[d]) if (q != null) { val o = spot((q / x.durSec).toFloat(), mid + w / 2 - 2.5.dp.toPx()); drawCircle(Color.Black, 3.6.dp.toPx(), o); drawCircle(Color.White, 2.4.dp.toPx(), o) }
        // The beginning of the song.
        drawLine(Color.White.copy(alpha = 0.7f), spot(0f, mid - w / 2), spot(0f, mid + w / 2), 1.5.dp.toPx())
        // The slider: a bar of metal across the groove.
        val held = at >= 0; val a = spot(f, mid - w / 2 - 1.dp.toPx()); val z = spot(f, mid + w / 2 + 1.dp.toPx()); val t = if (held) 9.dp.toPx() else 7.dp.toPx()
        if (held || deck.playing) drawLine(col.copy(alpha = if (held) 0.6f else 0.35f), a, z, t * 2.1f, StrokeCap.Round)
        drawLine(Color.Black.copy(alpha = 0.55f), a + Offset(1.5f, 4f), z + Offset(1.5f, 4f), t, StrokeCap.Round); drawLine(Color(0xFF868B98), a, z, t, StrokeCap.Round); drawLine(Color(0xFFF1F3F7), a, z, t * 0.6f, StrokeCap.Round); drawLine(lerpColor(col, Color.Black, 0.25f), a, z, t * 0.22f)
    }
}

/** Where the needle is when it stands [rho] from the middle [c] of the record; the arm turns around [p]. And the angle of the arm. */
private fun tip(c: Offset, p: Offset, rho: Float, r: Float): Pair<Offset, Double> {
    val dx = (c.x - p.x).toDouble(); val dy = (c.y - p.y).toDouble(); val dist = hypot(dx, dy); val len = sqrt(dist * dist + (r * .20) * (r * .20)) * .985
    val a = atan2(dy, dx) - acos(((dist * dist + len * len - rho.toDouble() * rho) / (2 * dist * len)).coerceIn(-1.0, 1.0))
    return Offset((p.x + cos(a) * len).toFloat(), (p.y + sin(a) * len).toFloat()) to a
}

private fun DrawScope.arm(p: Offset, t: Offset, a: Double, col: Color, up: Boolean) {
    val u = 1.dp.toPx(); val f = Offset(cos(a).toFloat(), sin(a).toFloat()); val n = Offset(-f.y, f.x); val turn = Math.toDegrees(a).toFloat() - 90f + 21f
    // The head is set at an angle; the tube bends towards it.
    val h = Math.toRadians(turn + 90.0); val hd = Offset(cos(h).toFloat(), sin(h).toFloat()); val neck = t - hd * (25 * u); val len = (t - p).getDistance()
    val tube = Path().apply { moveTo(p.x, p.y); val b = p + f * (len * .30f); lineTo(b.x, b.y); val c1 = p + f * (len * .50f) - n * (1 * u); val c2 = neck - hd * (len * .22f); cubicTo(c1.x, c1.y, c2.x, c2.y, neck.x, neck.y) }
    fun head(o: Offset, shade: Boolean) = rotate(turn, t + o) {
        val x = t + o; val w = 12 * u; val l = 25 * u
        if (shade) { drawRoundRect(Color.Black.copy(alpha = .38f), Offset(x.x - w / 2, x.y - l + 2 * u), Size(w, l), CornerRadius(2 * u)); return@rotate }
        drawLine(Color(0xFFC9CCD5), Offset(x.x + w / 2, x.y - l * .45f), Offset(x.x + w / 2 + 8 * u, x.y - l * .52f), 2 * u, StrokeCap.Round)
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF858994), Color(0xFFDFE1E7), Color(0xFF9A9EA9), Color(0xFF4D5059)), x.x - w / 2, x.x + w / 2), Offset(x.x - w / 2, x.y - l), Size(w, l * .62f), CornerRadius(1.5f * u))
        drawRoundRect(Brush.horizontalGradient(listOf(lerpColor(col, Color.Black, .5f), col, lerpColor(col, Color.Black, .35f)), x.x - w / 2, x.x + w / 2), Offset(x.x - w * .42f, x.y - l * .46f), Size(w * .84f, l * .5f), CornerRadius(1.5f * u))
        for (k in listOf(-1, 1)) drawCircle(Color(0xFF2A2C32), 1.1f * u, Offset(x.x + k * w * .25f, x.y - l * .78f))
        drawLine(Color.White.copy(alpha = .8f), Offset(x.x, x.y - l * .05f), Offset(x.x, x.y + 1.5f * u), 1.4f * u)
    }
    val drop = if (up) Offset(9 * u, 15 * u) else Offset(4 * u, 7 * u)
    // The base.
    drawCircle(Color.Black.copy(alpha = .4f), 21 * u, p + Offset(2 * u, 4 * u)); drawCircle(Brush.linearGradient(listOf(Color(0xFF7C808B), Color(0xFF2A2C32)), p - Offset(20 * u, 20 * u), p + Offset(20 * u, 20 * u)), 20 * u, p); drawCircle(Color(0xFF17181C), 16.5f * u, p)
    for (k in 0 until 24) { val b = 2 * PI * k / 24; val x = Offset(cos(b).toFloat(), sin(b).toFloat()); drawLine(Color.White.copy(alpha = if (k % 6 == 0) .6f else .25f), p + x * (17.2f * u), p + x * (19 * u), 1f) }
    translateBy(drop) { drawPath(tube, Color.Black.copy(alpha = .33f), style = Stroke(6 * u, cap = StrokeCap.Round)) }; head(drop, true)
    // The weight behind the pivot.
    val b0 = p - f * (9 * u); val b1 = p - f * (24 * u); val mid = p - f * (16 * u)
    drawLine(Brush.linearGradient(listOf(Color(0xFF3A3C43), Color(0xFFD5D8DF), Color(0xFF7D818C), Color(0xFF26282D)), mid - n * (8 * u), mid + n * (8 * u)), b0, b1, 16 * u)
    for (k in 0..3) { val x = b0 - f * (k * 4 * u + 2 * u); drawLine(Color.Black.copy(alpha = .35f), x - n * (8 * u), x + n * (8 * u), 1.2f) }
    drawPath(tube, Color(0xFF3F424A), style = Stroke(6.4f * u, cap = StrokeCap.Round)); drawPath(tube, Color(0xFFA6AAB5), style = Stroke(4.6f * u, cap = StrokeCap.Round)); translateBy(Offset(-1.1f * u, -.6f * u)) { drawPath(tube, Color.White.copy(alpha = .85f), style = Stroke(1.3f * u, cap = StrokeCap.Round)) }
    drawCircle(Brush.radialGradient(listOf(Color(0xFFE9EBF0), Color(0xFF8E929D), Color(0xFF3E4149)), p - Offset(3 * u, 4 * u), 13 * u), 9 * u, p); drawCircle(Color(0xFF25272C), 3 * u, p)
    head(Offset.Zero, false)
}
private inline fun DrawScope.translateBy(o: Offset, block: DrawScope.() -> Unit) { drawContext.transform.translate(o.x, o.y); try { block() } finally { drawContext.transform.translate(-o.x, -o.y) } }
