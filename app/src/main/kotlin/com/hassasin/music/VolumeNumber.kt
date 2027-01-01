package com.hassasin.music

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** One piece of the burst: where it flies (angle), how fast, how it spins, how long it lives. All 0..1. */
private class Shard(val a: Float, val v: Float, val s: Float, val l: Float)
private val Shards = kotlin.random.Random(7).let { r -> List(110) { Shard(r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()) } }

/**
 * The big number over the volume knob, with the word VOLUME over it and the exact level under it. The louder, the more
 * all of it trembles and glows; past 100 % (Volume Boost) the 100 bursts into pieces and takes the words with it, and
 * the new number lands in its place, red hot, with sparks rising from it.
 */
@Composable
fun VolumeNumber(pct: Float, detail: String, accent: Color, modifier: Modifier) {
    val text = rememberTextMeasurer(24); val whole = kotlin.math.abs(pct - pct.roundToInt()) < 0.05f && !VolumeTwist.precise
    val main = if (whole) "${pct.roundToInt()}" else "${(pct + 0.01f).toInt()}"; val rest = if (whole) "" else ".${((pct + 0.01f) * 10).toInt() % 10}"
    val big = display(112.sp, FontWeight.Bold, C.AccentWhite); val small = display(46.sp, FontWeight.Bold, C.AccentWhite)
    val a = remember(main) { text.measure(main, big) }; val b = remember(rest) { if (rest.isEmpty()) null else text.measure(rest, small) }; val hundred = remember { text.measure("100", big) }
    val word = remember { "VOLUME".map { text.measure(it.toString(), mono(17.sp, FontWeight.Bold, C.AccentWhite)) } }; val line = remember(detail) { text.measure(detail, mono(13.sp, FontWeight.Medium, C.AccentWhite)) }
    // The phone's own "remove animations" keeps the number still.
    val alive = remember { ValueAnimator.areAnimatorsEnabled() }
    var t by remember { mutableLongStateOf(0L) }; LaunchedEffect(alive) { while (alive) withFrameNanos { t = it } }
    val over = pct > 100.05f; val step = if (over) ((pct - 100) / 6f).toInt() else -1
    var boomAt by remember { mutableLongStateOf(0L) }; var kickAt by remember { mutableLongStateOf(0L) }; var was by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(step) { val w = was; was = step; if (w == null || !alive || step <= w) return@LaunchedEffect; if (w < 0) { boomAt = withFrameNanos { it }; Haptics.boom() } else kickAt = withFrameNanos { it } }

    Canvas(modifier.semantics { contentDescription = "Volume ${pct.roundToInt()}"; liveRegion = LiveRegionMode.Polite }) {
        val now = t; val s = now / 1e9f % 1000f; val v = (pct / 100f).coerceIn(0f, 1f); val heat = v.pow(2.2f)
        val boom = if (boomAt == 0L) 9f else (now - boomAt) / 1e9f; val kick = if (kickAt == 0L) 9f else (now - kickAt) / 1e9f
        val c = Offset(size.width / 2, size.height * 0.52f)
        // Trembling: barely there at a third, hard at full.
        val amp = if (!alive || v < 0.2f) 0f else (if (over) 4.2f else 0.3f + 4.6f * heat).dp.toPx()
        val jx = amp * (sin(s * 71f) + sin(s * 113f + 1.3f)) / 2; val jy = amp * 0.7f * (sin(s * 83f + 2f) + sin(s * 127f)) / 2; val rot = (if (over) 1.5f else 1.7f * heat) * sin(s * 59f) * (if (alive) 1 else 0)
        val beat = if (alive) 0.85f + 0.15f * sin(s * (4f + 10f * v)) else 1f

        // Light behind it.
        val halo = (70f + 130f * heat).dp.toPx() * beat; drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = (0.05f + 0.42f * heat) * beat), Color.Transparent), c, halo), halo, c)

        fun number(alpha: Float, zoom: Float) {
            val w = a.size.width + (b?.size?.width ?: 0); val tl = Offset(c.x - w / 2f, c.y - a.size.height / 2f)
            withTransform({ translate(jx, jy); rotate(rot, c); scale(zoom, zoom, c) }) {
                val glow = Shadow(accent.copy(alpha = ((0.15f + 0.85f * v) * beat).coerceIn(0f, 1f) * alpha), blurRadius = (8f + 34f * heat).dp.toPx())
                // Two ghosts in the light's colour, pulled apart by the trembling.
                if (amp > 1.dp.toPx()) for (k in listOf(-1f, 1f)) drawText(a, accent, tl + Offset(k * amp * 1.3f * sin(s * 43f), k * amp * 0.5f), alpha = 0.32f * heat * alpha)
                drawText(a, if (over) Color(0xFFFFE9E2) else C.AccentWhite, tl, alpha = alpha, shadow = glow)
                b?.let { drawText(it, if (over) Color(0xFFFFD2C6) else accent, Offset(tl.x + a.size.width, tl.y + a.firstBaseline - it.firstBaseline), alpha = alpha, shadow = glow) }
            }
        }
        // The words: every letter trembles for itself, and the burst throws them off; they come back one after the other.
        val tone = lerp(C.TextMid, if (over) Color(0xFFFFC9BC) else C.AccentWhite, heat); val light = Shadow(accent.copy(alpha = ((0.1f + 0.9f * heat) * beat).coerceIn(0f, 1f)), blurRadius = (3f + 20f * heat).dp.toPx())
        val step2 = word[0].size.width + (4f + 5f * heat).dp.toPx(); val top = word[0].size.height / 2f; val drop = 18.dp.toPx()
        word.forEachIndexed { i, l ->
            val b = Shards[i * 3]; val x = c.x + (i - 2.5f) * step2; val k = ((boom - 0.35f - i * 0.05f) / 0.3f).coerceIn(0f, 1f); val fly = boom < 0.35f + i * 0.05f
            val hit = if (kick < 0.25f) -7.dp.toPx() * (1 - kick / 0.25f) else 0f
            val shake = Offset(amp * 0.75f * sin(s * (67f + i * 7) + i * 1.7f), amp * 0.9f * sin(s * (89f - i * 5) + i * 2.3f) + hit)
            if (fly) {
                val e = 1 - (1 - (boom / 0.6f).coerceAtMost(1f)).pow(3); val d = Offset((i - 2.5f) * 62.dp.toPx() * e, -(40 + 80 * b.v).dp.toPx() * e)
                withTransform({ translate(d.x, d.y); rotate((b.s - 0.5f) * 540f * e, Offset(x, top)); scale(1f + e, 1f + e, Offset(x, top)) }) { drawText(l, accent, Offset(x - l.size.width / 2f, 0f), alpha = (1 - e * 0.95f).coerceIn(0f, 1f), shadow = light) }
            } else withTransform({ translate(shake.x, shake.y - drop * (1 - k)); rotate((1.5f + 5f * heat) * sin(s * (47f + i * 3) + i) * heat, Offset(x, top)) }) {
                if (amp > 1.dp.toPx()) drawText(l, accent, Offset(x - l.size.width / 2f + amp * 0.8f * sin(s * 43f + i), 0f), alpha = 0.35f * heat * k)
                drawText(l, tone, Offset(x - l.size.width / 2f, 0f), alpha = k, shadow = light)
            }
        }
        val low = Offset(c.x - line.size.width / 2f + jx * 0.45f, size.height - line.size.height + jy * 0.45f + (if (boom < 0.5f) 26.dp.toPx() * sin(boom / 0.5f * PI.toFloat()) else 0f))
        drawText(line, tone, low, alpha = if (boom < 0.14f) 0.3f else 0.9f, shadow = light)
        when {
            boom < 0.14f -> {}
            boom < 0.55f -> { val k = (boom - 0.14f) / 0.41f; val e = 1 - (1 - k).pow(3); number(e, 1f + 1.1f * (1 - e) + 0.10f * sin(k * PI.toFloat()) * (1 - k)) }
            else -> number(1f, 1f + if (kick < 0.25f) 0.12f * (1 - kick / 0.25f) else 0f)
        }
        if (over && boom > 0.4f && alive) embers(c, s, accent)
        if (kick < 0.6f) { ring(c, kick / 0.6f, 150.dp.toPx(), accent, 0.7f); sparks(c, kick / 0.6f, 36, 120.dp.toPx(), accent) }
        if (boom < 1.15f) {
            // The flash, the wave, the pieces of the 100, the sparks.
            if (boom < 0.22f) { val k = 1 - boom / 0.22f; val r = 260.dp.toPx(); drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.95f * k), accent.copy(alpha = 0.5f * k), Color.Transparent), c, r), r, c) }
            ring(c, boom / 0.7f, 330.dp.toPx(), accent, 1f); ring(c, (boom - 0.08f) / 0.8f, 230.dp.toPx(), Color.White, 0.5f)
            shards(hundred, c, boom, accent); sparks(c, boom / 1.1f, Shards.size, 300.dp.toPx(), accent)
        }
    }
}

private fun DrawScope.ring(c: Offset, k: Float, far: Float, color: Color, strong: Float) { if (k <= 0f || k >= 1f) return; val e = 1 - (1 - k).pow(3); drawCircle(color.copy(alpha = (1 - k) * 0.8f * strong), far * e, c, style = Stroke((1 + 11 * (1 - k)).dp.toPx() * strong)) }

/** The number, cut into pieces that fly apart, spin and fall. */
private fun DrawScope.shards(t: TextLayoutResult, c: Offset, e: Float, accent: Color) {
    if (e > 1f) return
    val cols = 9; val rows = 4; val w = t.size.width.toFloat(); val h = t.size.height * 0.74f; val tl = Offset(c.x - w / 2, c.y - t.size.height / 2f); val top = tl.y + t.size.height * 0.13f
    val out = 1 - (1 - e.coerceAtMost(1f)).pow(2.4f); val alpha = (1 - e).pow(0.7f)
    for (y in 0 until rows) for (x in 0 until cols) {
        val b = Shards[(y * cols + x) * 2 % Shards.size]; val cell = Size(w / cols, h / rows); val p = Offset(tl.x + x * cell.width, top + y * cell.height); val m = Offset(p.x + cell.width / 2, p.y + cell.height / 2)
        val dir = m - c; val len = dir.getDistance().coerceAtLeast(1f); val far = (70 + 210 * b.v).dp.toPx() * out
        val dx = dir.x / len * far + (b.a - 0.5f) * 60.dp.toPx() * out; val dy = dir.y / len * far * 0.8f + (b.s - 0.6f) * 90.dp.toPx() * out + 190.dp.toPx() * e * e
        withTransform({ translate(dx, dy); rotate((b.s - 0.5f) * 720f * e, m); val z = 1f - 0.45f * e; scale(z, z, m) }) {
            clipRect(p.x - 1, p.y - 1, p.x + cell.width + 1, p.y + cell.height + 1) { drawText(t, if (b.l > 0.5f) Color.White else accent, tl, alpha = alpha) }
        }
    }
}

private fun DrawScope.sparks(c: Offset, k: Float, n: Int, far: Float, accent: Color) {
    if (k <= 0f || k >= 1f) return; val e = 1 - (1 - k).pow(3)
    for (i in 0 until n) { val b = Shards[i]; val life = 0.5f + 0.5f * b.l; if (k > life) continue; val an = b.a * 2 * PI.toFloat(); val d = far * (0.25f + 0.75f * b.v) * e; val fall = 120.dp.toPx() * k * k
        val p = Offset(c.x + cos(an) * d, c.y + sin(an) * d * 0.85f + fall); val tail = (26 * (1 - k)).dp.toPx(); val q = Offset(p.x - cos(an) * tail, p.y - sin(an) * tail * 0.85f)
        drawLine(Brush.linearGradient(listOf(Color.Transparent, if (i % 3 == 0) Color.White else accent), q, p), q, p, (1.2f + 2.2f * b.s).dp.toPx(), StrokeCap.Round, alpha = (1 - k / life).coerceIn(0f, 1f)) }
}

/** Glowing bits rising from the number for as long as it is over 100. */
private fun DrawScope.embers(c: Offset, s: Float, accent: Color) {
    for (i in 0 until 26) { val b = Shards[i + 40]; val k = (s * (0.45f + 0.5f * b.v) + b.l) % 1f; val x = c.x + (b.a - 0.5f) * 230.dp.toPx() + sin(s * 3 + b.s * 9) * 9.dp.toPx(); val y = c.y + 44.dp.toPx() - k * 125.dp.toPx(); val r = (1f + 2.4f * b.s).dp.toPx() * (1 - k * 0.6f)
        drawCircle(accent.copy(alpha = 0.30f * (1 - k)), r * 2.8f, Offset(x, y)); drawCircle(Color(0xFFFFD9B8).copy(alpha = 0.95f * (1 - k)), r, Offset(x, y)) }
}
