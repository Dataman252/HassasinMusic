package com.hassasin.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A fast-scroll bar for long lists: a slim thumb on the right that shows while the list moves.
 * Grab it and drag to jump anywhere; a bubble shows the letter you are at (with a tick per letter).
 * It only takes touches while it is showing, so the buttons at the end of each row keep working.
 */
@Composable
fun BoxScope.ListScrollBar(state: LazyListState, label: ((Int) -> String?)? = null) {
    val total by remember { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val shown by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size } }
    ScrollBar(
        total = total, visible = shown, moving = state.isScrollInProgress,
        first = { state.firstVisibleItemIndex + run {
            val f = state.layoutInfo.visibleItemsInfo.firstOrNull()
            if (f == null || f.size == 0) 0f else (state.firstVisibleItemScrollOffset.toFloat() / f.size).coerceIn(0f, 1f)
        } },
        jump = { state.scrollToItem(it) }, label = label,
    )
}

@Composable
fun BoxScope.GridScrollBar(state: LazyGridState, label: ((Int) -> String?)? = null) {
    val total by remember { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val shown by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size } }
    ScrollBar(total = total, visible = shown, moving = state.isScrollInProgress, first = { state.firstVisibleItemIndex.toFloat() }, jump = { state.scrollToItem(it) }, label = label)
}

@Composable
private fun BoxScope.ScrollBar(total: Int, visible: Int, moving: Boolean, first: () -> Float, jump: suspend (Int) -> Unit, label: ((Int) -> String?)?) {
    // Short lists need no bar.
    if (total < 30 || visible <= 0 || total <= visible * 2) return
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(0f) }
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(moving, dragging) {
        if (moving || dragging) awake = true
        else { delay(1300); awake = false }
    }
    val alpha by animateFloatAsState(if (awake) 1f else 0f, tween(if (awake) 120 else 320), label = "bar")
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thumbH = 48.dp
    var lastLetter by remember { mutableStateOf<String?>(null) }

    BoxWithConstraints(Modifier.align(Alignment.TopEnd).fillMaxHeight().width(36.dp).padding(vertical = 8.dp)) {
        val trackPx = with(density) { (maxHeight - thumbH).toPx() }.coerceAtLeast(1f)
        val span = (total - visible).coerceAtLeast(1)
        fun frac(): Float = if (dragging) dragFrac else (first() / span).coerceIn(0f, 1f)
        fun indexAt(f: Float) = (f * span).roundToInt().coerceIn(0, total - 1)

        // The thumb: a slim amber pill that widens while held.
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, (frac() * trackPx).roundToInt()) }
                .size(36.dp, thumbH)
                .graphicsLayer { this.alpha = alpha }
                .then(if (alpha > 0.05f) Modifier.pointerInput(total, visible) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; dragFrac = frac(); Haptics.click(0.7f) },
                        onDragEnd = { dragging = false; lastLetter = null },
                        onDragCancel = { dragging = false; lastLetter = null },
                    ) { change, dy ->
                        change.consume()
                        dragFrac = (dragFrac + dy / trackPx).coerceIn(0f, 1f)
                        val i = indexAt(dragFrac)
                        val l = label?.invoke(i)
                        if (l != null && l != lastLetter) { lastLetter = l; Haptics.tick(0.6f) }
                        scope.launch { jump(i) }
                    }
                } else Modifier),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier.padding(end = 3.dp).size(if (dragging) 7.dp else 5.dp, thumbH - 6.dp)
                    .background(if (dragging) C.Amber else C.Amber.copy(alpha = 0.7f), RoundedCornerShape(4.dp)),
            )
        }
        // The letter bubble beside the thumb while dragging.
        val letter = if (dragging) label?.invoke(indexAt(dragFrac)) else null
        if (letter != null) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset { IntOffset(-with(density) { 52.dp.roundToPx() }, (dragFrac * trackPx).roundToInt() - with(density) { 4.dp.roundToPx() }) }
                    .size(56.dp).shadow(10.dp, CircleShape).background(C.Amber, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(letter, style = display(26.sp, FontWeight.Bold, C.OnAccent)) }
        }
    }
}

/** The letter a name files under in an A→Z list: A–Z, "#" for numbers and symbols, or its own first letter. */
fun letterOf(name: String): String {
    val c = Abc.title(name).firstOrNull() ?: return "#"
    if (!c.isLetter()) return "#"
    val base = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).first()
    return base.uppercaseChar().toString()
}

/** The letter a song files under for the current Sort (none for orders that aren't by name). */
fun songLetter(t: Track): String? = when (AppState.settings.value.songSort) {
    "title", "auto" -> letterOf(t.title)
    "artist" -> letterOf(t.artist)
    "album" -> letterOf(t.album)
    "file" -> letterOf(t.path.substringAfterLast('/'))
    else -> null
}
