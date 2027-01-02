package com.hassasin.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the Soft look is made of: every colour of its surfaces comes from one, and how they are finished. */
class SoftSkin(val classic: Boolean, base: Int, val grain: Int, depth: Int, val grooves: Boolean, val accent: Accent.P) {
    private val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(base, it) }
    /** Classic stands lighter than rubber of the same colour. */
    private val lit = (hsv[2] * if (classic) 1.72f else 1f).coerceIn(0.03f, BRIGHTEST * if (classic) 1.2f else 1f)
    private fun shade(k: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], (lit * k).coerceIn(0f, 1f))))
    val ground = shade(1f)
    val backTop = shade(if (classic) 1.12f else 1.26f); val backBottom = shade(if (classic) 0.89f else 0.77f)
    /** Keys, panels and the ring around the record: lighter at the top left, darker at the bottom right. */
    val top = shade(if (classic) 1.16f else 1.54f); val bottom = shade(if (classic) 0.92f else 0.81f)
    val panelTop = if (classic) ground else shade(1.35f); val panelBottom = if (classic) ground else shade(0.85f)
    val ringTop = if (classic) ground else shade(1.46f); val ringBottom = if (classic) ground else shade(0.73f)
    val recess = shade(0.87f); val well = shade(if (classic) 0.82f else 0.54f)
    val light = shade(if (classic) 1.57f else 1.3f); val dark = shade(if (classic) 0.37f else 0.10f)
    val track = shade(if (classic) 1.5f else 1.9f); val plate = shade(if (classic) 0.73f else 0.6f); val plateEdge = shade(if (classic) 0.69f else 0.48f)
    /** Shadows reach further and edges get darker. */
    val deep = listOf(0.6f, 1f, 1.5f)[depth.coerceIn(0, 2)]
    /** Words get lighter with a lighter ground, so they stay easy to read. */
    private val up = ((lit - 0.15f) / 0.15f).coerceIn(0f, 1f)
    val textMid = lerpColor(Color(0xFFA3A7B0), Color.White, up * 0.45f); val textLow = lerpColor(Color(0xFF7E828C), Color.White, 0.06f + up * 0.45f)

    companion object {
        const val BRIGHTEST = 0.26f
        val INDIGO = Accent.P(Color(0xFF7C80FF), Color(0xFFB4B7FF), Color(0xFF4B4FD6), Color(0xFFB4B7FF), Color(0xFFF4F4FF), Color(0xFFDCDDFF), Color(0xFFF1F1FF), Color(0xFF2A2C66), Color(0xFF14152E))
        val COLOURS = listOf("Graphite" to 0xFF17181A, "Black" to 0xFF0B0B0C, "Slate" to 0xFF1D242B, "Navy" to 0xFF10192E, "Forest" to 0xFF11231A, "Burgundy" to 0xFF2B1118, "Plum" to 0xFF211430, "Cocoa" to 0xFF291C13).map { (n, c) -> n to c.toInt() }
        private var made: List<Any>? = null
        /** The one in use. Every surface that reads it follows a change by itself. */
        var now by mutableStateOf(SoftSkin(false, COLOURS[0].second, 1, 1, true, INDIGO)); private set
        fun apply(s: AppSettings) {
            val k = listOf<Any>(s.softClassic, s.softColour, s.softGrain, s.softDepth, s.softGrooves, s.softOwnAccent, if (s.softOwnAccent) s.accent to s.accentCustom else 0)
            if (k != made) { made = k; now = of(s) }
        }
        fun of(s: AppSettings) = SoftSkin(s.softClassic, s.softColour, s.softGrain, s.softDepth, s.softGrooves, if (s.softOwnAccent) Accent.now else INDIGO)
        fun nameOf(c: Int, mine: List<Int>) = COLOURS.firstOrNull { it.second == c }?.first ?: "My colour ${mine.indexOf(c) + 1}"
    }
}

private const val MOST_COLOURS = 6

/** A round sample of a colour, as its surface. */
@Composable
private fun SoftSample(c: Int, name: String, on: Boolean, s: AppSettings, pick: () -> Unit) {
    val k = remember(c, s.softClassic) { SoftSkin(s.softClassic, c, 0, 1, false, SoftSkin.INDIGO) }
    Box(Modifier.size(52.dp).then(if (on) Modifier.border(2.5.dp, C.Amber, CircleShape) else Modifier).padding(5.dp).clip(CircleShape)
        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(lerpColor(k.top, Color.White, 0.10f), k.ground, k.bottom)), CircleShape).border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
        .clickable { Haptics.tick(); pick() }.semantics { role = Role.RadioButton; selected = on; contentDescription = name })
}

/** Settings › Look, the Soft part. The page itself shows every change at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoftLook(s: AppSettings) {
    val head = body(14.sp, FontWeight.Bold); val mm = Modifier.padding(top = 6.dp)
    fun set(f: (AppSettings) -> AppSettings) { AppState.update(f) }
    Text("Finish", style = head, modifier = mm); Segmented(listOf("Rubber", "Classic"), if (s.softClassic) 1 else 0) { i -> set { it.copy(softClassic = i == 1) } }
    Text("Colour: ${SoftSkin.nameOf(s.softColour, s.softMine)}", style = head, modifier = mm)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SoftSkin.COLOURS.forEach { (n, c) -> SoftSample(c, n, c == s.softColour, s) { set { it.copy(softColour = c) } } }
        s.softMine.forEachIndexed { i, c -> SoftSample(c, "My colour ${i + 1}", c == s.softColour, s) { set { it.copy(softColour = c) } } }
        if (s.softMine.size < MOST_COLOURS) Box(
            Modifier.size(52.dp).padding(5.dp).recessed(CircleShape).clickable { Haptics.tick(); set { a -> var n = a.softColour; while (n in a.softMine || SoftSkin.COLOURS.any { it.second == n }) n = (n and 0xFFFF00) or (((n and 0xFF) + 1) and 0xFF) or 0xFF000000.toInt(); a.copy(softMine = a.softMine + n, softColour = n) } }
                .semantics { contentDescription = "Make a colour" }, contentAlignment = Alignment.Center,
        ) { Ico(I.Plus, C.TextMid, 18.dp) }
    }
    if (s.softColour in s.softMine) OwnColour(s)
    else Text("Tap + for a colour of your own.", style = body(12.sp, color = C.TextMid))
    if (!s.softClassic) { Text("Grain", style = head, modifier = mm); Segmented(listOf("Smooth", "Fine", "Coarse"), s.softGrain.coerceIn(0, 2)) { i -> set { it.copy(softGrain = i) } } }
    Text("Depth", style = head, modifier = mm); Segmented(listOf("Low", "Normal", "High"), s.softDepth.coerceIn(0, 2)) { i -> set { it.copy(softDepth = i) } }
    if (!s.softClassic) { Text("Record edge", style = head, modifier = mm); Segmented(listOf("Grooves", "Smooth"), if (s.softGrooves) 0 else 1) { i -> set { it.copy(softGrooves = i == 0) } } }
    Text("Record turns with the music", style = head, modifier = mm); Segmented(listOf("Off", "On"), if (s.softSpin) 1 else 0) { i -> set { it.copy(softSpin = i == 1) } }
    Text("Buttons and sliders", style = head, modifier = mm); Segmented(listOf("Indigo", "My accent"), if (s.softOwnAccent) 1 else 0) { i -> set { it.copy(softOwnAccent = i == 1) } }
}

/** Mixes one of the person's own colours; it is kept when the finger lifts. */
@Composable
private fun OwnColour(s: AppSettings) {
    val now = s.softColour; val hsv = remember(now) { FloatArray(3).also { android.graphics.Color.colorToHSV(now, it) } }
    // The place of the sliders stays while a colour with no strength or light would lose its tone.
    var h by remember { mutableFloatStateOf(hsv[0]) }; var v by remember { mutableFloatStateOf(hsv[2].coerceIn(0.03f, SoftSkin.BRIGHTEST)) }; var q by remember { mutableFloatStateOf(hsv[1]) }
    var last by remember { mutableStateOf(now) }
    if (last != now) { h = hsv[0]; q = hsv[1]; v = hsv[2].coerceIn(0.03f, SoftSkin.BRIGHTEST); last = now }
    var sure by remember(now) { mutableStateOf(false) }
    fun col(hh: Float = h, ss: Float = q, vv: Float = v) = Color(android.graphics.Color.HSVToColor(floatArrayOf(hh, ss, vv)))
    fun keep() { val n = col().toArgb(); if (n == now || n in s.softMine || SoftSkin.COLOURS.any { it.second == n }) return; last = n; AppState.update { a -> a.copy(softColour = n, softMine = a.softMine.map { if (it == now) n else it }) } }
    Tone("Colour", h, List(13) { col(it * 30f % 360f, 0.75f, 0.7f) }, col(), 0f..359f, ::keep) { h = it }
    Tone("Strength", q, listOf(col(ss = 0f, vv = 0.5f), col(ss = 1f, vv = 0.5f)), col(), 0f..1f, ::keep) { q = it }
    Tone("Brightness", v, listOf(Color.Black, col(vv = 0.5f)), col(), 0.03f..SoftSkin.BRIGHTEST, ::keep) { v = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip(if (sure) "Tap again to remove" else "Remove this colour", sure) { if (sure) AppState.update { a -> a.copy(softMine = a.softMine - now, softColour = SoftSkin.COLOURS[0].second) } else sure = true } }
}
