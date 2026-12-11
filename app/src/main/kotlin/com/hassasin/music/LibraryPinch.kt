package com.hassasin.music

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pinch the library to resize it, like Poweramp: two fingers apart = bigger, together = smaller.
 * Song lists snap between Compact, Normal and Large; Albums and Artists change how many covers fit across.
 * Each kind of list keeps its own size. The same sizes are under Sort and Settings › Library.
 */
object LibSize {
    val SONG_SIZES = listOf("0" to "Compact", "1" to "Normal", "2" to "Large")

    fun art(size: Int): Dp = when (size) { 0 -> 40.dp; 2 -> 88.dp; else -> 58.dp }
    fun corner(size: Int): Dp = when (size) { 0 -> 8.dp; 2 -> 16.dp; else -> 12.dp }
    fun pad(size: Int): Dp = when (size) { 0 -> 3.dp; 2 -> 9.dp; else -> 6.dp }
    fun title(size: Int): TextUnit = when (size) { 0 -> 14.sp; 2 -> 17.sp; else -> 15.sp }
    fun sub(size: Int): TextUnit = if (size == 2) 13.sp else 12.sp

    /** One pinch step on the list of [kind]: +1 = bigger, -1 = smaller. A click is felt when the size changes. */
    fun step(kind: String, d: Int) {
        val s0 = AppState.settings.value
        val s1 = when (kind) {
            "albums" -> s0.copy(albumCols = (s0.albumCols - d).coerceIn(1, 4))
            "artists" -> s0.copy(artistCols = (s0.artistCols - d).coerceIn(1, 4))
            else -> s0.copy(songSize = (s0.songSize + d).coerceIn(0, 2))
        }
        if (s1 != s0) { AppState.update { s1 }; Haptics.tick() }
    }
}

/**
 * Two-finger pinch on a library list. It watches before the list does, and only takes over while two
 * fingers are down, so one-finger scrolling, taps and long presses work as before.
 */
fun Modifier.libraryPinch(kind: String): Modifier = pointerInput(kind) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        while (true) {
            val ev = awaitPointerEvent(PointerEventPass.Initial)
            if (ev.changes.none { it.pressed }) break
            if (ev.changes.count { it.pressed } >= 2) {
                zoom *= ev.calculateZoom()
                ev.changes.forEach { it.consume() }
                if (zoom > 1.25f) { LibSize.step(kind, +1); zoom = 1f }
                else if (zoom < 0.8f) { LibSize.step(kind, -1); zoom = 1f }
            }
        }
    }
}
