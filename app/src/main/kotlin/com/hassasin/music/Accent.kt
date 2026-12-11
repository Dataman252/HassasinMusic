package com.hassasin.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The accent palette of Glow and Flow: amber (default), purple, or any colour the user picks.
 * Every shade (lighter, deeper, readable text, text on the accent) is worked out from the one colour.
 * Status colours (C.Ok, C.Warn, C.Limit) never come from here.
 */
object Accent {
    data class P(
        val base: Color, val light: Color, val deep: Color, val text: Color, val on: Color,
        val highlight: Color, val white: Color, val selTop: Color, val selBottom: Color,
    )

    val AMBER = P(Color(0xFFFFB547), Color(0xFFFFD69A), Color(0xFFE07B12), Color(0xFFFFCF85), Color(0xFF2A1600), Color(0xFFFFE0A8), Color(0xFFFFF3E0), Color(0xFF4A2F0E), Color(0xFF24160A))
    val PURPLE = P(Color(0xFF9747FF), Color(0xFFC9A0FF), Color(0xFF6420D0), Color(0xFFD4B4FF), Color(0xFFFFFFFF), Color(0xFFE6D2FF), Color(0xFFF6EEFF), Color(0xFF3B1C6E), Color(0xFF1B0C38))

    /** Quick picks under the wheel. */
    val SWATCHES = listOf(0xFFFFB547, 0xFF9747FF, 0xFFFF5C8A, 0xFF3D8BFF, 0xFF2FD4A0, 0xFFFF7A2F, 0xFFE6E8F0, 0xFFC6F135).map { it.toInt() }

    @Volatile var now: P = AMBER

    fun apply(s: AppSettings) {
        now = when (s.accent) { "purple" -> PURPLE; "custom" -> of(s.accentCustom); else -> AMBER }
    }

    private fun hsl(h: Float, s: Float, l: Float) = Color(ColorUtils.HSLToColor(floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))))

    /** A whole palette from one colour; text shades stay readable on the dark ground whatever is picked. */
    fun of(argb: Int): P {
        val c = argb or 0xFF000000.toInt()
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(c, it) }
        val (h, s, l) = Triple(hsl[0], hsl[1], hsl[2])
        val lum = ColorUtils.calculateLuminance(c)
        return P(
            base = Color(c),
            light = hsl(h, s, l + (1 - l) * 0.45f),
            deep = hsl(h, s, l * 0.62f),
            text = hsl(h, min(s, 0.85f), max(l, 0.78f)),
            on = if (lum > 0.4) hsl(h, min(s, 0.7f), 0.1f) else Color.White,
            highlight = hsl(h, s * 0.85f, max(l, 0.88f)),
            white = hsl(h, min(s, 0.6f), 0.96f),
            selTop = hsl(h, s * 0.6f, 0.18f),
            selBottom = hsl(h, s * 0.6f, 0.08f),
        )
    }

    /** A cover colour made bright enough to be an accent. */
    fun fromCover(c: Color): Int {
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }
        hsv[1] = max(hsv[1], 0.45f); hsv[2] = max(hsv[2], 0.8f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    fun hex(argb: Int) = "%06X".format(argb and 0xFFFFFF)
}

private val HUES = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

/**
 * Look › Accent › Custom: a colour wheel (direction = colour, distance from the middle = strength),
 * brightness, quick swatches with recent picks, a hex code and "From cover". The wheel and slider
 * preview live and save when the finger lifts, so the app is not rebuilt on every move.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccentPicker(current: Int, recent: List<Int>, onPick: (Int) -> Unit) {
    val hsv0 = remember(current) { FloatArray(3).also { android.graphics.Color.colorToHSV(current, it) } }
    var hue by remember(current) { mutableFloatStateOf(hsv0[0]) }
    var sat by remember(current) { mutableFloatStateOf(hsv0[1]) }
    var value by remember(current) { mutableFloatStateOf(hsv0[2].coerceAtLeast(0.2f)) }
    val liveArgb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    val live = Color(liveArgb)
    val p = Accent.of(liveArgb)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // The wheel.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.size(230.dp)
                    .semantics { contentDescription = "Colour wheel. Current colour #${Accent.hex(liveArgb)}" }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            fun at(o: Offset) {
                                val cx = size.width / 2f; val cy = size.height / 2f
                                val dx = o.x - cx; val dy = o.y - cy
                                hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0) % 360.0).toFloat()
                                sat = (hypot(dx, dy) / min(cx, cy)).coerceIn(0f, 1f)
                            }
                            val down = awaitFirstDown()
                            down.consume(); at(down.position); Haptics.tick(0.4f, 40)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                ch.consume(); at(ch.position)
                            }
                            onPick(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
                        }
                    },
            ) {
                val r = size.minDimension / 2f
                drawCircle(Brush.sweepGradient(HUES, center), r)
                drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, r), r)
                drawCircle(Color.Black.copy(alpha = 1f - value), r)
                drawCircle(Color.White.copy(alpha = 0.10f), r, style = Stroke(2.dp.toPx()))
                val a = Math.toRadians(hue.toDouble())
                val dot = Offset(center.x + cos(a).toFloat() * sat * r, center.y + sin(a).toFloat() * sat * r)
                drawCircle(Color.Black.copy(alpha = 0.45f), 17.dp.toPx(), dot + Offset(0f, 3.dp.toPx()))
                drawCircle(live, 14.dp.toPx(), dot)
                drawCircle(Color.White, 14.dp.toPx(), dot, style = Stroke(4.dp.toPx()))
            }
        }
        // Brightness.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Brightness", style = body(13.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text("${(value * 100).toInt()} %", style = mono(12.sp, FontWeight.Bold, p.text))
        }
        Slider(
            value, { value = it }, valueRange = 0.2f..1f,
            onValueChangeFinished = { onPick(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))) },
            colors = SliderDefaults.colors(thumbColor = Color(0xFFE6E8F0), activeTrackColor = live, inactiveTrackColor = C.Track),
            modifier = Modifier.semantics { contentDescription = "Brightness" },
        )
        // Quick picks, then the colours picked before.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (Accent.SWATCHES + recent).distinct().take(14).forEach { c ->
                val on = (c and 0xFFFFFF) == (current and 0xFFFFFF)
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color(c or 0xFF000000.toInt()))
                        .then(if (on) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                        .clickable { Haptics.tick(); onPick(c) }
                        .semantics { contentDescription = "Colour #${Accent.hex(c)}" },
                )
            }
        }
        // Hex code and the playing cover's colour.
        Row(verticalAlignment = Alignment.CenterVertically) {
            var text by remember(current) { mutableStateOf(Accent.hex(current)) }
            Row(
                Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(12.dp)).background(C.Well).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("#", style = mono(15.sp, FontWeight.Bold, C.TextMid))
                Spacer(Modifier.width(6.dp))
                BasicTextField(
                    text,
                    { t ->
                        text = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                        if (text.length == 6) onPick(0xFF000000.toInt() or text.toInt(16))
                    },
                    singleLine = true, textStyle = mono(15.sp, FontWeight.Bold, C.TextHi), cursorBrush = SolidColor(live),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Hex colour code" },
                )
            }
            Spacer(Modifier.width(10.dp))
            Chip("From cover", false) { Haptics.tick(); onPick(Accent.fromCover(Look.tint)) }
        }
        // Live preview: a play button, a slider and a badge in the picked colour.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Well).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(Brush.radialGradient(listOf(p.highlight, p.base, p.deep))), contentAlignment = Alignment.Center) {
                Ico(I.Play, p.on, 18.dp, filled = true)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Track)) {
                    Box(Modifier.fillMaxWidth(0.62f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.base))
                }
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("HI-RES", style = mono(9.sp, FontWeight.Bold, p.text), modifier = Modifier.background(p.base.copy(alpha = 0.14f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Now playing", style = body(12.sp, FontWeight.Bold, p.text))
                }
            }
        }
        Text("Drag round the wheel for the colour, toward the middle for paler. Text colours are worked out so they stay readable.", style = body(12.sp, color = C.TextMid))
    }
}
