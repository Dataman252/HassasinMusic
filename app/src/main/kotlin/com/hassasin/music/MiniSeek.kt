package com.hassasin.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * The small player's seek bar: a thin well filled with light. The touch area is much taller than the line.
 * Only sideways movement is taken here, so a swipe up that starts on it still opens the player.
 * [onScrub] says where the finger is (0..1) while it moves, and null once it is over.
 */
@Composable
fun MiniSeek(songId: Any?, positionMs: Long, durationMs: Long, onScrub: (Float?) -> Unit, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val real = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    var drag by remember(songId) { mutableStateOf<Float?>(null) }
    // After letting go the line stays there until the player reports its new place, so it does not jump back.
    var held by remember(songId) { mutableStateOf<Float?>(null) }
    LaunchedEffect(held) { if (held != null) { delay(450); held = null } }
    val total by rememberUpdatedState(durationMs); val scrub by rememberUpdatedState(onScrub); val seek by rememberUpdatedState(onSeek)
    fun go(f: Float) { if (total > 0) { held = f; seek((f * total).toLong()) } }
    val shown = drag ?: held ?: real
    Box(
        modifier.fillMaxWidth().height(26.dp)
            .semantics {
                contentDescription = "Seek bar, ${fmtTime(positionMs)} of ${fmtTime(durationMs)}"
                progressBarRangeInfo = ProgressBarRangeInfo(real, 0f..1f)
                setProgress { go(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(songId) { detectTapGestures { Haptics.click(0.5f); go((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(songId) {
                detectHorizontalDragGestures(
                    onDragStart = { if (total > 0) { drag = (it.x / size.width).coerceIn(0f, 1f); scrub(drag); Haptics.click(0.45f) } },
                    onDragEnd = { drag?.let(::go); drag = null; scrub(null) },
                    onDragCancel = { drag = null; scrub(null) },
                ) { c, _ ->
                    c.consume(); val before = drag ?: return@detectHorizontalDragGestures
                    val f = (c.position.x / size.width).coerceIn(0f, 1f)
                    if ((f * 50).toInt() != (before * 50).toInt()) { if (f <= 0f || f >= 1f) Haptics.limit() else Haptics.tick(0.4f, minGapMs = 14) }
                    drag = f; scrub(f)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val busy = drag != null
        Box(Modifier.fillMaxWidth().height(if (busy) 8.dp else 6.dp).recessed(CircleShape))
        Canvas(Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 1.dp)) {
            val y = size.height / 2; val h = (if (busy) 6.dp else 4.dp).toPx(); val x = (size.width * shown).coerceIn(h, size.width)
            // Light spilling out of the well, the lit line, then the small raised grip.
            drawRoundRect(C.Amber.copy(alpha = 0.22f), Offset(0f, y - h), Size(x, h * 2), CornerRadius(h))
            drawRoundRect(Brush.horizontalGradient(listOf(C.AmberDeep, C.Amber, C.AmberLight), endX = x), Offset(0f, y - h / 2), Size(x, h), CornerRadius(h / 2))
            val r = (if (busy) 8.dp else 5.dp).toPx(); val cx = x.coerceIn(r, size.width - r)
            drawCircle(Brush.radialGradient(listOf(C.Amber.copy(alpha = 0.5f), Color.Transparent), Offset(cx, y), r * 2f), r * 2f, Offset(cx, y))
            drawCircle(Color.Black.copy(alpha = 0.45f), r, Offset(cx, y + 1.dp.toPx()))
            drawCircle(Brush.verticalGradient(listOf(Color.White, C.AmberLight), y - r, y + r), r, Offset(cx, y))
        }
    }
}
