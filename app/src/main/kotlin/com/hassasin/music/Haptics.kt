package com.hassasin.music

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * The app's feel: short, crisp pulses from the vibration motor (Android's haptic "primitives" where the
 * phone has them, its predefined ticks otherwise). Every pulse is sent from a background thread so the
 * screen never waits on the motor. Settings › Library & look › Haptic feel turns all of it off.
 */
object Haptics {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "haptics").apply { isDaemon = true } }
    private var lastAt = 0L

    fun on(): Boolean = AppState.settings.value.haptics

    /** How hard every pulse is, from Settings › Look › Haptic strength. */
    private fun gain(): Float = when (AppState.settings.value.hapticStrength) {
        "light" -> 0.45f; "strong" -> 1.35f; "max" -> 1.8f; else -> 0.8f
    }
    /** At Max, detents use the firmer click instead of the light tick. */
    private fun maxed() = AppState.settings.value.hapticStrength == "max"

    private val vibrator: Vibrator? by lazy {
        runCatching {
            val c = AppState.appContext
            if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }.getOrNull()?.takeIf { it.hasVibrator() }
    }

    private fun has(p: Int): Boolean = Build.VERSION.SDK_INT >= 30 && vibrator?.areAllPrimitivesSupported(p) == true
    private val tickOk by lazy { has(VibrationEffect.Composition.PRIMITIVE_TICK) }
    private val clickOk by lazy { has(VibrationEffect.Composition.PRIMITIVE_CLICK) }
    private val lowTickOk by lazy { Build.VERSION.SDK_INT >= 31 && has(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) }
    private val thudOk by lazy { Build.VERSION.SDK_INT >= 31 && has(VibrationEffect.Composition.PRIMITIVE_THUD) }

    private fun prim(p: Int, s: Float) = VibrationEffect.startComposition().addPrimitive(p, (s * gain()).coerceIn(0.05f, 1f)).compose()

    private fun send(minGapMs: Long, make: () -> VibrationEffect?) {
        if (!on()) return
        val v = vibrator ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < minGapMs) return
        lastAt = now
        worker.execute { runCatching { make()?.let(v::vibrate) } }
    }

    /** A crisp detent: one step of a knob, one row of a list, a slow scrub of the seek bar. */
    fun tick(strength: Float = 0.7f, minGapMs: Long = 0) = send(minGapMs) {
        when {
            maxed() && clickOk -> prim(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.8f)
            tickOk -> prim(VibrationEffect.Composition.PRIMITIVE_TICK, strength)
            maxed() -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        }
    }

    /** A soft, fine texture for fast movement (lighter than [tick]). */
    fun texture(strength: Float = 0.4f, minGapMs: Long = 28) = send(minGapMs) {
        when {
            lowTickOk -> prim(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, strength)
            tickOk -> prim(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.6f)
            else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        }
    }

    /** A button press that went through. */
    fun click(strength: Float = 0.6f) = send(20) {
        if (clickOk) prim(VibrationEffect.Composition.PRIMITIVE_CLICK, strength)
        else VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
    }

    /**
     * Moving between screens: a click going forward, a lighter, lower tick going back. Skipped when a tap
     * has just been felt (the tap that opened the screen is already the feedback), so it never doubles.
     */
    fun nav(forward: Boolean) = send(45) {
        when {
            forward && clickOk -> prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f)
            !forward && lowTickOk -> prim(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.9f)
            tickOk -> prim(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f)
            else -> VibrationEffect.createPredefined(if (forward) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK)
        }
    }

    /** A soft bump: a list reaching its end. */
    /** Something bursts: a hard hit, then the pieces falling. */
    fun boom() = send(200) {
        if (thudOk && clickOk) VibrationEffect.startComposition()
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, gain().coerceAtMost(1f)).addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, gain().coerceAtMost(1f), 20)
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.5f * gain()).coerceAtMost(1f), 90).addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.3f * gain()).coerceAtMost(1f), 70).compose()
        else VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
    }

    fun bump() = send(60) {
        when {
            thudOk -> prim(VibrationEffect.Composition.PRIMITIVE_THUD, 0.45f)
            clickOk -> prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.35f)
            else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        }
    }

    /** Two firm clicks: hitting the top or the bottom of a range. */
    fun limit() = send(60) {
        if (clickOk) VibrationEffect.startComposition()
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, gain().coerceAtMost(1f))
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.8f * gain()).coerceAtMost(1f), 50).compose()
        else VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
    }
}

/**
 * Felt scrolling for every list in the app (fitted once, at the root): a detent per row passed.
 * Slow scrolling gives distinct, firm ticks; fast scrolling and flings turn into a light, fine texture;
 * reaching the end of a list gives one soft bump.
 */
class HapticScroll(private val rowPx: Float) : NestedScrollConnection {
    private var travelled = 0f
    private var lastAt = 0L
    private var atEdge = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val dy = consumed.y
        if (dy != 0f) {
            atEdge = false
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastAt).coerceIn(4L, 120L).toFloat()
            lastAt = now
            val speed = abs(dy) / dt // pixels per millisecond
            travelled += abs(dy)
            if (travelled >= rowPx) {
                travelled %= rowPx
                if (speed < 1.2f) Haptics.tick((0.85f - speed * 0.25f).coerceIn(0.5f, 0.85f), minGapMs = 18)
                else Haptics.texture((0.55f - speed * 0.04f).coerceIn(0.2f, 0.5f), minGapMs = 30)
            }
        } else if (available.y != 0f && !atEdge) {
            atEdge = true
            Haptics.bump()
        }
        return Offset.Zero
    }
}

/** Wraps the app's press look so every tap (buttons, cards, pills, toggles) is also felt when it goes through. */
class HapticIndication(private val inner: IndicationNodeFactory?) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HapticNode(interactionSource, inner?.create(interactionSource))
    override fun equals(other: Any?) = other is HapticIndication && other.inner == inner
    override fun hashCode() = inner.hashCode() * 31 + 7
}

/** Every press gives a little: what is under the finger sinks in and springs back. */
private class HapticNode(private val source: InteractionSource, innerNode: DelegatableNode?) : DelegatingNode(), androidx.compose.ui.node.LayoutModifierNode {
    private val sink = androidx.compose.animation.core.Animatable(0f)
    /** Only while it moves does it cost a layer of its own. */
    private var busy by androidx.compose.runtime.mutableStateOf(false)
    init { if (innerNode != null) delegate(innerNode) }
    override fun androidx.compose.ui.layout.MeasureScope.measure(measurable: androidx.compose.ui.layout.Measurable, constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
        val p = measurable.measure(constraints)
        // The same few pixels on everything: a wide row must not shrink more than a button.
        return layout(p.width, p.height) { if (!busy) p.place(0, 0) else p.placeWithLayer(0, 0) { val s = 1f - sink.value * (5.dp.toPx() / maxOf(size.width, size.height, 1f)).coerceAtMost(0.06f); scaleX = s; scaleY = s } }
    }
    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect {
                if (it is PressInteraction.Press) launch { busy = true; sink.animateTo(1f, androidx.compose.animation.core.tween(90)) }
                else if (it is PressInteraction.Release || it is PressInteraction.Cancel) launch { if (it is PressInteraction.Release && sink.value < 0.6f) sink.animateTo(0.8f, androidx.compose.animation.core.tween(60)); sink.animateTo(0f, androidx.compose.animation.core.spring(0.5f, 700f)); busy = false }
            }
        }
        coroutineScope.launch {
            source.interactions.collect { if (it is PressInteraction.Release) Haptics.click() }
        }
    }
}
