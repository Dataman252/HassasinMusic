package com.hassasin.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/** Which library tabs show, in the person's order. */
object LibTabs {
    private val ALL get() = LIB_TABS.map { it.kind }

    /** Every tab in the saved order; tabs added in a later version go at the end. */
    fun order(s: AppSettings): List<String> {
        val saved = s.libraryTabs.filter { it in ALL }.distinct()
        return saved + ALL.filter { it !in saved }
    }

    fun visible(s: AppSettings): List<LibTab> {
        val shown = order(s).filter { it !in s.hiddenTabs }.ifEmpty { listOf("all") }
        return shown.mapNotNull { k -> LIB_TABS.firstOrNull { it.kind == k } }
    }

    fun label(kind: String) = LIB_TABS.firstOrNull { it.kind == kind }?.label ?: kind
}

/** The Arrange panel is open (hold a tab, the Arrange chip, or Settings → Library → Library tabs). */
object Arrange { var open by mutableStateOf(false) }

/**
 * Arrange the library tabs: every tab on wrapped rows. Drag one to move it, or tap it and use
 * Earlier / Later (no dragging needed). × hides a tab; hidden ones wait below to be added back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrangeTabs() {
    val saved = AppState.settings.value
    var order by remember { mutableStateOf(LibTabs.order(saved).filter { it !in saved.hiddenTabs }) }
    var hidden by remember { mutableStateOf(LibTabs.order(saved).filter { it in saved.hiddenTabs }) }
    var sel by remember { mutableStateOf<String?>(null) }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    var lastTarget by remember { mutableStateOf<String?>(null) }
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    val haptic = LocalHapticFeedback.current
    fun close() { Arrange.open = false }
    fun save() {
        AppState.update { it.copy(libraryTabs = order + hidden, hiddenTabs = hidden, libraryTab = if (it.libraryTab in order) it.libraryTab else order.first()) }
        close()
    }
    fun moveTo(id: String, to: Int) {
        val o = order.toMutableList(); o.remove(id); o.add(to.coerceIn(0, o.size), id); order = o
    }
    BackHandler { save() }

    // Dim the library and catch taps behind the panel.
    Box(Modifier.fillMaxSize().background(Color(0xCC05060C)).clickable(remember { MutableInteractionSource() }, null) { save() })
    Column(
        Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 96.dp).fillMaxWidth()
            .raised(RoundedCornerShape(26.dp), 14.dp).border(1.dp, C.Amber.copy(alpha = 0.22f), RoundedCornerShape(26.dp))
            .clickable(remember { MutableInteractionSource() }, null) {}
            .verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Arrange tabs", style = display(17.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text("Reset", style = body(13.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                order = LIB_TABS.map { it.kind }.filter { it != "genres" }; hidden = listOf("genres"); sel = null
            }.padding(horizontal = 12.dp, vertical = 10.dp))
            Box(Modifier.height(40.dp).amberOrb(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).clickable { save() }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                Text("Done", style = body(14.sp, FontWeight.ExtraBold, C.OnAccent))
            }
        }
        Text("Drag a tab to move it. Or tap it, then use Earlier / Later. Tap × to hide a tab.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))

        val wig = rememberInfiniteTransition(label = "wiggle")
        val tilt by wig.animateFloat(-1.2f, 1.2f, infiniteRepeatable(tween(260), RepeatMode.Reverse), label = "tilt")
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 120.dp).recessed(RoundedCornerShape(18.dp)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            order.forEachIndexed { i, id ->
                key(id) {
                    val dragging = dragId == id
                    val picked = sel == id
                    val shape = RoundedCornerShape(20.dp)
                    Row(
                        Modifier
                            .onGloballyPositioned { bounds[id] = it.boundsInRoot() }
                            .zIndex(if (dragging) 2f else 0f)
                            .graphicsLayer {
                                val b = bounds[id]
                                if (dragging && b != null) {
                                    translationX = dragPos.x - grab.x - b.left
                                    translationY = dragPos.y - grab.y - b.top
                                    scaleX = 1.08f; scaleY = 1.08f
                                } else if (dragId == null) rotationZ = if (i % 2 == 0) tilt else -tilt
                            }
                            .height(42.dp)
                            .then(if (picked || dragging) Modifier.amberSelected(shape) else Modifier.raised(shape, 5.dp))
                            .clip(shape)
                            .pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = { off ->
                                        val b = bounds[id] ?: return@detectDragGestures
                                        dragId = id; sel = id; grab = off; dragPos = b.topLeft + off; lastTarget = null
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { ch, amount ->
                                        ch.consume()
                                        dragPos += amount
                                        val target = bounds.entries.firstOrNull { it.key != id && it.key in order && it.value.contains(dragPos) }?.key
                                        if (target != null && target != lastTarget) {
                                            moveTo(id, order.indexOf(target))
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        lastTarget = target
                                    },
                                    onDragEnd = { dragId = null },
                                    onDragCancel = { dragId = null },
                                )
                            }
                            .semantics { contentDescription = "${LibTabs.label(id)}, position ${i + 1} of ${order.size}${if (picked) ", selected" else ""}" }
                            .clickable { sel = if (picked) null else id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(10.dp))
                        Ico(I.Grip, if (picked) C.AmberText else C.TextMid, 14.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(LibTabs.label(id), style = body(13.sp, FontWeight.Bold, if (picked) C.AmberText else C.TextHi))
                        Box(
                            Modifier.size(36.dp, 42.dp).clickable(enabled = order.size > 1) {
                                order = order - id; hidden = hidden + id; if (sel == id) sel = null
                            }.semantics { contentDescription = "Hide ${LibTabs.label(id)}" },
                            contentAlignment = Alignment.Center,
                        ) { Text("×", style = body(17.sp, FontWeight.Bold, C.TextMid)) }
                    }
                }
            }
        }

        val idx = sel?.let { order.indexOf(it) } ?: -1
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("‹  Earlier" to -1, "Later  ›" to 1).forEach { (label, d) ->
                val can = idx >= 0 && idx + d in order.indices
                Box(
                    Modifier.weight(1f).height(46.dp).raised(RoundedCornerShape(23.dp), 5.dp).clip(RoundedCornerShape(23.dp))
                        .clickable(enabled = can) { sel?.let { moveTo(it, idx + d) } },
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = body(14.sp, FontWeight.Bold, if (can) C.TextHi else C.TextLow)) }
            }
        }

        Text("HIDDEN — TAP TO ADD BACK", style = mono(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
        if (hidden.isEmpty()) Text("Nothing hidden", style = body(12.sp, color = C.TextMid))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hidden.forEach { id ->
                Box(
                    Modifier.height(40.dp).border(1.dp, C.TextMid.copy(alpha = 0.45f), RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                        .clickable { hidden = hidden - id; order = order + id }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("+ ${LibTabs.label(id)}", style = body(13.sp, FontWeight.Bold, C.TextHi)) }
            }
        }
    }
}
