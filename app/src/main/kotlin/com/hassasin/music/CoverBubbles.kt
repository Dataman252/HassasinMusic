package com.hassasin.music

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hold the player's cover: it becomes a song bubble under your finger, with a ring of bubbles
 * around it (recent playlists, New playlist, Play next, Change cover). Drag onto one and let go,
 * or let go anywhere and tap one.
 */
object CoverBubbles {
    data class Bubble(val id: String, val label: String, val kind: String, val playlistId: Long = 0)

    var track by mutableStateOf<Track?>(null)
    var art by mutableStateOf<Bitmap?>(null)
    var onCover: () -> Unit = {}
    /** Finger (or resting) position of the song bubble, in root pixels. */
    var pos by mutableStateOf(Offset.Zero)
    var dragging by mutableStateOf(false)
    var over by mutableStateOf<String?>(null)
    var toast by mutableStateOf<String?>(null)
    /** Bubble centres in root pixels, set by the layer as it lays them out. */
    val centres = HashMap<String, Offset>()
    var radiusPx = 0f

    val open get() = track != null

    fun start(t: Track, bmp: Bitmap?, at: Offset, cover: () -> Unit) {
        track = t; art = bmp; onCover = cover; pos = at; dragging = true; over = null; centres.clear()
    }

    fun hit(p: Offset): String? = centres.entries.firstOrNull { hypot(it.value.x - p.x, it.value.y - p.y) < radiusPx }?.key

    fun close() { track = null; dragging = false; over = null }

    /** Up to four playlists: the ones used here last, then the newest. */
    fun bubbles(): List<Bubble> {
        val all = Playlists.list()
        val recent = AppState.settings.value.recentPlaylists.mapNotNull { id -> all.firstOrNull { it.id == id } }
        val picks = (recent + all.sortedByDescending { it.id }).distinctBy { it.id }.take(4)
        return picks.map { Bubble("pl:${it.id}", it.name, "pl", it.id) } +
            listOf(Bubble("new", "New playlist", "new"), Bubble("next", "Play next", "act"), Bubble("cover", "Change cover", "act"), Bubble("layers", "3D layers", "act"))
    }

    fun act(id: String) {
        val t = track ?: return
        val b = bubbles().firstOrNull { it.id == id } ?: return
        val cover = onCover
        close()
        when (b.kind) {
            "pl" -> {
                val p = Playlists.get(b.playlistId)
                if (p != null && t.path in p.paths) toast = "Already in ${p.name}"
                else { Playlists.add(b.playlistId, listOf(t)); toast = "Added to ${b.label}" }
                AppState.update { s -> s.copy(recentPlaylists = (listOf(b.playlistId) + s.recentPlaylists.filter { it != b.playlistId }).take(8)) }
            }
            "new" -> AddToPlaylist.songs = listOf(t)
            else -> when (id) {
                "next" -> { Playback.playNext(t); toast = "Plays next" }
                "layers" -> LayerEditorNav.request = albumOf(t)
                else -> cover()
            }
        }
    }
}

/**
 * The cover's hold gesture: hold to open the bubble menu and keep dragging without lifting.
 * With no song (lock screen preview), a long-press just runs [onCover].
 */
fun Modifier.coverBubbles(track: Track?, art: Bitmap?, onCover: () -> Unit): Modifier = composed {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val haptic = LocalHapticFeedback.current
    val t = track
    this
        .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
        .pointerInput(t?.id) {
            if (t == null) detectTapGestures(onLongPress = { onCover() })
            else detectDragGesturesAfterLongPress(
                onDragStart = { off ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    CoverBubbles.start(t, art, origin + off, onCover)
                },
                onDrag = { ch, amount ->
                    ch.consume()
                    CoverBubbles.pos += amount
                    val now = CoverBubbles.hit(CoverBubbles.pos)
                    if (now != null && now != CoverBubbles.over) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    CoverBubbles.over = now
                },
                onDragEnd = {
                    val target = CoverBubbles.over
                    if (target != null) CoverBubbles.act(target) else { CoverBubbles.dragging = false; CoverBubbles.over = null }
                },
                onDragCancel = { CoverBubbles.dragging = false; CoverBubbles.over = null },
            )
        }
}

/** Drawn over everything: the dimmed player, the bubble ring, the song bubble and the "Added" note. */
@Composable
fun CoverBubbleLayer() {
    val toast = CoverBubbles.toast
    LaunchedEffect(toast) { if (toast != null) { delay(1800); CoverBubbles.toast = null } }
    if (toast != null) Box(Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.BottomCenter) {
        Text("✓  $toast", style = body(14.sp, FontWeight.Bold), modifier = Modifier.raised(RoundedCornerShape(22.dp), 10.dp).border(1.dp, C.Amber.copy(alpha = 0.35f), RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 12.dp))
    }
    val t = CoverBubbles.track ?: return
    BackHandler { CoverBubbles.close() }
    val density = LocalDensity.current
    val pop = remember(t.id) { Animatable(0.3f) }
    LaunchedEffect(t.id) { pop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        var rootTop by remember { mutableStateOf(Offset.Zero) }
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val centre = Offset(w / 2f, h * 0.48f)
        val ring = minOf(w, h) * 0.37f
        val bubbleDp = 88.dp
        val bubblePx = with(density) { bubbleDp.toPx() }
        CoverBubbles.radiusPx = bubblePx * 0.62f
        // Dim and blur-like veil; tapping it closes (only once the finger is up).
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { rootTop = it.boundsInRoot().topLeft }
                .background(Brush.radialGradient(listOf(Color(0xCC0B0D1A), Color(0xEE05060C)), center = centre, radius = maxOf(w, h)))
                .clickable(remember { MutableInteractionSource() }, null) { if (!CoverBubbles.dragging) CoverBubbles.close() },
        )
        Text(
            when { CoverBubbles.over != null -> "Let go to drop it here"; CoverBubbles.dragging -> "Drag onto a playlist"; else -> "Drag the song onto a bubble, or tap one" },
            style = body(14.sp, FontWeight.Bold, C.TextHi), modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 28.dp),
        )
        val list = remember(t.id) { CoverBubbles.bubbles() }
        list.forEachIndexed { i, b ->
            val a = -Math.PI / 2 + i * 2 * Math.PI / list.size
            val c = Offset(centre.x + ring * cos(a).toFloat(), centre.y + ring * sin(a).toFloat())
            CoverBubbles.centres[b.id] = c + rootTop
            val hot = CoverBubbles.over == b.id
            val grow by animateFloatAsState(if (hot) 1.18f else 1f, label = "grow")
            Column(
                Modifier.offset { IntOffset((c.x - bubblePx / 2).roundToInt(), (c.y - bubblePx / 2).roundToInt()) }
                    .graphicsLayer { val s = pop.value * grow; scaleX = s; scaleY = s }
                    .size(bubbleDp)
                    .then(
                        when (b.kind) {
                            "pl" -> Modifier.amberSelected(CircleShape)
                            "new" -> Modifier.border(1.5.dp, C.Amber.copy(alpha = 0.7f), CircleShape).background(C.Amber.copy(alpha = 0.08f), CircleShape)
                            else -> Modifier.raised(CircleShape, 8.dp)
                        },
                    )
                    .clip(CircleShape)
                    .clickable { CoverBubbles.act(b.id) }
                    .semantics { contentDescription = if (b.kind == "pl") "Add to ${b.label}" else b.label }
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Ico(
                    when (b.id) { "new" -> I.Plus; "next" -> I.Queue; "cover" -> I.Image; "layers" -> I.Layers; else -> I.Playlist },
                    if (b.kind == "act") C.TextHi else C.AmberText, 20.dp,
                )
                Text(b.label, style = body(11.sp, FontWeight.ExtraBold, if (b.kind == "act") C.TextHi else C.AmberText), textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.widthIn(max = 76.dp).padding(top = 3.dp))
            }
        }
        // The song bubble: under the finger while dragging, else resting in the middle of the ring.
        val songDp = if (CoverBubbles.dragging) 96.dp else 112.dp
        val songPx = with(density) { songDp.toPx() }
        val p = if (CoverBubbles.dragging) CoverBubbles.pos - rootTop else centre
        Box(
            Modifier.offset { IntOffset((p.x - songPx / 2).roundToInt(), (p.y - songPx / 2).roundToInt()) }
                .graphicsLayer { scaleX = pop.value; scaleY = pop.value; shadowElevation = 30f; shape = CircleShape; clip = true }
                .size(songDp).border(2.dp, C.Amber.copy(alpha = 0.6f), CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A2350), Color(0xFF101226)))),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = CoverBubbles.art
            if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Ico(I.Note, C.TextMid, 30.dp)
        }
    }
}
