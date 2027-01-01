package com.hassasin.music

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Two-finger twist: two fingers anywhere on the player, turned clockwise, raise the volume; anticlockwise
 * lowers it. It moves the same volume the phone's keys move: the USB DAC's own volume, the app's volume
 * (Direct Volume Control), or Android's media volume. The touches are taken away from the screen underneath
 * as soon as the second finger lands, so nothing else (swipes, cover hold) reacts to them. The volume is read
 * once when the twist starts and kept here, so drawing never waits on Android's audio service.
 */
object VolumeTwist {
    const val FINGERS = 2

    var shown by mutableStateOf(false); private set
    var active by mutableStateOf(false); private set
    /** The step and the number of steps, kept while twisting. */
    var cur by mutableIntStateOf(0); private set
    /** The exact place: between two steps while turning precisely. [cur] is the step at or above it. */
    var at by mutableFloatStateOf(0f); private set
    /** Turned slowly: half a percent at a time. */
    var precise by mutableStateOf(false); private set
    private var speed = 0f; private var turnedAt = 0L
    var max by mutableIntStateOf(15); private set
    /** How far the fingers are towards the next step (−1..1), so the knob follows them smoothly. Read only while drawing. */
    var frac by mutableFloatStateOf(0f); private set

    private val last = HashMap<Int, Float>()
    private var acc = 0f
    private var atLimit = false
    /** After the twist ends with a finger still down, the rest of that touch is swallowed. */
    private var swallow = false
    /** Like a launcher's rotate gesture: two fingers down shows nothing until they have really twisted this far. */
    private const val RECOGNISE_DEG = 7f
    private var recognised = false
    private val audioWorker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "twist-volume").apply { isDaemon = true } }

    enum class Result { PASS, START, EAT }

    fun enabled() = AppState.settings.value.fiveFingerVolume

    private fun am(): AudioManager = AppState.appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun readSteps(): Int = when {
        DacVolume.on() -> DacVolume.steps()
        Dvc.on() -> Dvc.top()
        else -> runCatching { am().getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1) +
            (if (Dvc.phoneBoostOk()) Dvc.PHONE_BOOST_STEPS else 0)
    }

    /** The step that is 100% (past it: Volume Boost), or none. */
    fun hundred(): Int = when {
        DacVolume.on() -> Int.MAX_VALUE
        Dvc.on() -> if (Dvc.boostOk()) Dvc.STEPS else Int.MAX_VALUE
        Dvc.phoneBoostOk() -> runCatching { am().getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15)
        else -> Int.MAX_VALUE
    }

    private fun readStep(): Int = when {
        DacVolume.on() -> DacVolume.step()
        Dvc.on() -> Dvc.step()
        else -> runCatching {
            val v = am().getStreamVolume(AudioManager.STREAM_MUSIC)
            if (Dvc.phoneBoostOk() && v >= am().getStreamMaxVolume(AudioManager.STREAM_MUSIC)) v + AppState.settings.value.phoneBoost.coerceIn(0, Dvc.PHONE_BOOST_STEPS) else v
        }.getOrDefault(0)
    }

    /** How far below the step above it a place between two steps is, in dB. */
    private fun fineDb(x: Float, s: Int): Double {
        val under = s - x; if (under < 0.002f || s <= 0) return 0.0
        val step = when {
            Dvc.on() -> Dvc.DB_PER_STEP
            s > hundred() -> Dvc.PHONE_BOOST_DB
            Build.VERSION.SDK_INT >= 28 -> runCatching { (am().getStreamVolumeDb(AudioManager.STREAM_MUSIC, s, out) - am().getStreamVolumeDb(AudioManager.STREAM_MUSIC, s - 1, out)).toDouble() }.getOrDefault(3.0).let { if (it.isNaN() || it <= 0) 3.0 else it.coerceAtMost(20.0) }
            else -> 3.0
        }
        return -under * step
    }
    /** What plays, as Android's volume curves know it. Looked up when a turn starts. */
    private var out = android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    private fun lookOut() { audioWorker.execute { runCatching { val l = am().getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        out = listOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET).firstOrNull { it in l } ?: android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } } }

    private fun apply(x: Float) {
        val s = up(x)
        when {
            DacVolume.on() -> DacVolume.setExact(x)
            Dvc.on() -> Dvc.setStep(s, fineDb(x, s))
            else -> audioWorker.execute {
                runCatching {
                    // Never louder on the way: the step goes up after the app has turned down, and down before it turns up.
                    val db = fineDb(x, s); val was = am().getStreamVolume(AudioManager.STREAM_MUSIC); val media = s.coerceAtMost(am().getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                    if (media >= was && (db != 0.0 || Dvc.fine != 0.0)) { Dvc.setFine(db, media); if (media > was) Thread.sleep(25) }
                    val top = am().getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    Dvc.setPhoneBoost(if (Dvc.phoneBoostOk()) s - top else 0)
                    if (media != was) am().setStreamVolume(AudioManager.STREAM_MUSIC, media, 0)
                    if (media < was) Dvc.setFine(db, media)
                    Dvc.mediaAtMax = s >= top
                }
            }
        }
    }

    /** The small line under the big number: which volume moves, and where it is. */
    fun detail(): String = when {
        DacVolume.on() -> "USB DAC · %.0f dB".format(AppState.settings.value.dacVolumeDb)
        cur <= 0 -> "Muted"
        Dvc.on() && Dvc.boostDb(cur) > 0 -> "Boost +%.1f dB · limiter keeps it from clipping".format((at - Dvc.STEPS) * Dvc.DB_PER_STEP)
        Dvc.on() -> "step ${stepText()} / ${Dvc.STEPS} · %.1f dB".format(-(Dvc.STEPS - at) * Dvc.DB_PER_STEP)
        cur > hundred() -> "Boost +%.1f dB · limiter keeps it from clipping".format((at - hundred()) * Dvc.PHONE_BOOST_DB)
        else -> "step ${stepText()} / ${minOf(max, hundred())} · Android volume"
    }

    /** Above 100 with Volume Boost. */
    fun percent(): Int = when {
        !DacVolume.on() && Dvc.on() -> Dvc.percent(cur)
        hundred() < Int.MAX_VALUE -> (cur * 100f / hundred()).roundToInt().coerceAtLeast(0)
        else -> (cur * 100f / max).roundToInt().coerceIn(0, 100)
    }

    private fun stepText() = if (abs(at - at.roundToInt()) < 0.01f) "${at.roundToInt()}" else "%.1f".format(at)
    /** The percentage in halves: [percent], but for places between two steps too. */
    fun exact(): Float = at * 100f / full()
    private fun full() = hundred().let { if (it == Int.MAX_VALUE) max else it }.coerceAtLeast(1)
    private fun up(x: Float) = kotlin.math.ceil(x - 0.002f).toInt().coerceIn(0, max)
    private fun move(x: Float) { at = x.coerceIn(0f, max.toFloat()); cur = up(at) }

    /** The knob's position for drawing: the place plus how far the fingers are towards the next one. */
    fun level(): Float = ((at + frac) / max).coerceIn(0f, 1f)

    /** The whole range in about a third of a turn: 8° a step at most (Android's 15 steps), 2.5° at least (DAC dB). */
    private fun degPerStep() = (150f / max).coerceIn(2.5f, 8f)

    /**
     * Fed every touch of the activity. [allowed] is true while the player is on screen.
     * START: cancel the touches already given to the screen. EAT: swallow this event. PASS: hand it on.
     */
    fun feed(ev: MotionEvent, allowed: Boolean): Result {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) { swallow = false; if (active) end() }
        if (swallow) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false
            return Result.EAT
        }
        if (!active) {
            if (!allowed || !enabled() || ev.actionMasked != MotionEvent.ACTION_POINTER_DOWN || ev.pointerCount < FINGERS) return Result.PASS
            lookOut(); max = readSteps(); val s = readStep().coerceIn(0, max); move(if (DacVolume.on()) DacVolume.exact() else s + under(s))
            acc = 0f; frac = 0f; atLimit = false; precise = false; speed = 0f; turnedAt = 0L
            remember(ev, -1)
            active = true; recognised = false
            return Result.START
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> turn(ev)
            MotionEvent.ACTION_POINTER_DOWN -> remember(ev, -1)
            MotionEvent.ACTION_POINTER_UP ->
                if (ev.pointerCount - 1 < FINGERS) { end(); swallow = true } else remember(ev, ev.actionIndex)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> end()
        }
        return Result.EAT
    }

    /** Lifting the fingers closes the knob at once. */
    private fun end() {
        active = false; shown = false; recognised = false
        last.clear(); acc = 0f; frac = 0f; precise = false
        if (!DacVolume.on()) audioWorker.execute { Dvc.keepFine() }
    }

    /** Where a volume left between two steps was: this much under step [s]. */
    private fun under(s: Int): Float { val f = Dvc.fine; if (f >= 0 || s <= 0) return 0f; val whole = -fineDb(s - 1f, s); return (f / whole).toFloat().coerceIn(-1f, 0f) }

    /** The Wheel look turns the same volume; [fresh] = a new turn, so the volume is read again first. */
    fun nudge(by: Int, fresh: Boolean) {
        if (fresh || max <= 0) { max = readSteps(); cur = readStep().coerceIn(0, max) }
        val to = (cur + by).coerceIn(0, max)
        if (to == cur) { if (!atLimit) Haptics.limit(); atLimit = true; return }
        atLimit = false; move(to.toFloat()); frac = 0f; apply(at)
    }

    private fun centre(ev: MotionEvent, skip: Int): Offset {
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until ev.pointerCount) if (i != skip) { x += ev.getX(i); y += ev.getY(i); n++ }
        return if (n == 0) Offset.Zero else Offset(x / n, y / n)
    }

    private fun remember(ev: MotionEvent, skip: Int) {
        last.clear()
        val c = centre(ev, skip)
        for (i in 0 until ev.pointerCount) if (i != skip) last[ev.getPointerId(i)] = atan2(ev.getY(i) - c.y, ev.getX(i) - c.x)
    }

    private fun turn(ev: MotionEvent) {
        val c = centre(ev, -1)
        // Each finger's turn around the middle of the fingers, weighted by its distance from it.
        var sum = 0f; var weight = 0f
        for (i in 0 until ev.pointerCount) {
            val id = ev.getPointerId(i)
            val dx = ev.getX(i) - c.x; val dy = ev.getY(i) - c.y
            val a = atan2(dy, dx)
            val r = kotlin.math.sqrt(dx * dx + dy * dy)
            last[id]?.let { p ->
                var d = a - p
                if (d > Math.PI) d -= (2 * Math.PI).toFloat()
                if (d < -Math.PI) d += (2 * Math.PI).toFloat()
                sum += d * r; weight += r
            }
            last[id] = a
        }
        if (weight < 1f) return
        val by = Math.toDegrees((sum / weight).toDouble()).toFloat(); acc += by // screen y points down, so positive = clockwise
        // Degrees a second, evened out over about a tenth of a second.
        val dt = (ev.eventTime - turnedAt).coerceIn(1, 200); if (turnedAt > 0) speed += (abs(by) * 1000f / dt - speed) * (dt / 110f).coerceAtMost(1f); turnedAt = ev.eventTime
        if (!recognised) {
            if (kotlin.math.abs(acc) < RECOGNISE_DEG) return
            // Twist recognised: the knob appears and the turn so far already counts, so it answers at once.
            recognised = true; shown = true; precise = speed < SLOW
            Haptics.click(0.8f)
        }
        val was = precise; precise = if (precise) speed < FAST else speed < SLOW
        if (was != precise) { acc = 0f; frac = 0f; if (precise) Haptics.tick(0.35f) }
        if (precise) return finely()
        val per = degPerStep()
        var moved = 0
        while (acc >= per) { acc -= per; moved++ }
        while (acc <= -per) { acc += per; moved-- }
        if (moved != 0) {
            // From between two steps, the first turn goes to the next whole one.
            val target = ((if (moved > 0) kotlin.math.floor(at + 0.002f).toInt() else cur) + moved).coerceIn(0, max)
            if (abs(target - at) > 0.002f) {
                move(target.toFloat()); apply(at); atLimit = false
                if (target == 0 || target == max) { Haptics.limit(); atLimit = true }
                else Haptics.tick(0.55f + 0.45f * target / max)
            } else if (!atLimit) { Haptics.limit(); atLimit = true }
        }
        if ((cur == max && acc > 0) || (cur == 0 && acc < 0)) acc = 0f // no turning past the ends
        frac = acc / per
    }

    /** Slow turning: half a percent (half a dB on a DAC) for every 3 degrees. */
    private fun finely() {
        val one = if (DacVolume.on()) 0.5f else full() * 0.005f; val n = (acc / FINE_DEG).toInt()
        if (n != 0) {
            acc -= n * FINE_DEG; val to = (((at / one).roundToInt() + n) * one).coerceIn(0f, max.toFloat())
            if (abs(to - at) > 0.0005f) {
                val whole = up(to) != cur; move(to); apply(at); atLimit = false
                if (at <= 0f || at >= max) { Haptics.limit(); atLimit = true } else Haptics.tick(if (whole) 0.6f else 0.28f, minGapMs = 14)
            } else if (!atLimit) { Haptics.limit(); atLimit = true }
        }
        if ((at >= max && acc > 0) || (at <= 0f && acc < 0)) acc = 0f
        frac = acc / FINE_DEG * one
    }
    private const val FINE_DEG = 3f
    /** Degrees a second: slower than the first is precise, faster than the second is not any more. */
    private const val SLOW = 38f; private const val FAST = 85f
}

private val Steel = listOf(
    Color(0xFFD9DDE3), Color(0xFF8A9099), Color(0xFFF4F6F8), Color(0xFF6F757D), Color(0xFFCFD4DA),
    Color(0xFF7D838B), Color(0xFFEEF1F4), Color(0xFF8A9099), Color(0xFFD9DDE3),
)
private val Knurl = List(121) { if (it % 2 == 0) Color(0xFF9BA1AA) else Color(0xFF4A4F57) }

/** The steel knob that appears while two fingers twist; drawn above every screen, in every look. */
@Composable
fun VolumeKnobLayer() {
    // Past 100% (Volume Boost) the knob glows red: louder than the music itself, held by the limiter.
    val hundred = VolumeTwist.hundred()
    val boosting = VolumeTwist.cur > hundred
    val accent by androidx.compose.animation.animateColorAsState(if (boosting) C.Limit else C.Amber, tween(220), label = "knob")
    val lit by androidx.compose.animation.animateColorAsState(if (boosting) Color(0xFFFFB4A8) else C.AmberLight, tween(220), label = "knobLit")
    // Where 100% sits on the ring (marks past it are the Boost range).
    val boostFrom = if (hundred < VolumeTwist.max) hundred.toFloat() / VolumeTwist.max else 2f
    AnimatedVisibility(VolumeTwist.shown, enter = fadeIn(tween(90)) + scaleIn(tween(160), initialScale = 0.92f), exit = fadeOut(tween(90))) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x8C05060C), Color(0xF205060C)), radius = 1400f))) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                VolumeNumber(VolumeTwist.exact(), VolumeTwist.detail(), accent, Modifier.fillMaxWidth().height(192.dp).zIndex(2f))
                Box(Modifier.padding(top = 8.dp).height(26.dp).then(if (VolumeTwist.precise) Modifier.amberSelected(RoundedCornerShape(13.dp)) else Modifier.recessed(RoundedCornerShape(13.dp))).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(if (VolumeTwist.precise) "PRECISE · 0.5 AT A TIME" else "TURN SLOWLY FOR PRECISE", style = mono(10.sp, FontWeight.Bold, if (VolumeTwist.precise) C.AmberText else C.TextLow).copy(letterSpacing = 1.sp))
                }
                Spacer(Modifier.height(14.dp))
                Knob({ VolumeTwist.level() }, accent, lit, boostFrom, Modifier.size(320.dp))
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 36.dp)) {
                    Text("↺ QUIETER", style = mono(11.sp, FontWeight.Bold, C.TextLow), modifier = Modifier.weight(1f))
                    Text("LOUDER ↻", style = mono(11.sp, FontWeight.Bold, C.TextLow))
                }
                Spacer(Modifier.height(18.dp))
                Text("Twist with two fingers · lift to close", style = body(13.sp, color = C.TextMid))
            }
        }
    }
}

@Composable
private fun Knob(level: () -> Float, accent: Color, lit: Color, boostFrom: Float, modifier: Modifier) {
    Canvas(modifier) {
        val v = level()
        val c = center
        val R = size.minDimension / 2f
        val wellR = R * 0.69f
        val capR = R * 0.62f
        // Outer glow: grows and brightens with the volume.
        val glowR = wellR + (0.06f + 0.32f * v) * R
        drawCircle(
            Brush.radialGradient(
                0f to accent.copy(alpha = 0.10f + 0.65f * v), (wellR / glowR) to accent.copy(alpha = 0.10f + 0.65f * v),
                1f to Color.Transparent, center = c, radius = glowR,
            ),
            radius = glowR, center = c,
        )
        // LED ring: 31 marks over 270°, lit up to the level.
        val marks = 30
        for (i in 0..marks) {
            val deg = -135f + i * 270f / marks - 90f
            val a = Math.toRadians(deg.toDouble())
            val major = i % 5 == 0
            val r1 = R * 0.97f; val r0 = r1 - (if (major) R * 0.12f else R * 0.08f)
            val p0 = Offset(c.x + r0 * cos(a).toFloat(), c.y + r0 * sin(a).toFloat())
            val p1 = Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat())
            val isLit = v > 0f && i <= (v * marks + 0.001f)
            val boostMark = i.toFloat() / marks > boostFrom + 0.001f
            if (isLit) {
                drawLine((if (boostMark) C.Limit else accent).copy(alpha = 0.25f + 0.35f * v), p0, p1, strokeWidth = 9.dp.toPx(), cap = StrokeCap.Round)
                drawLine(if (boostMark) Color(0xFFFFB4A8) else lit, p0, p1, strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round)
            } else {
                // The Boost range shows a faint red even when off, so you can see where 100% ends.
                drawLine(if (boostMark) Color(0xFF3A1714) else Color(0xFF1A1614), p0, p1, strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round)
            }
        }
        // Recessed well.
        drawCircle(Brush.radialGradient(listOf(Color(0xFF0B0C12), Color(0xFF020205)), center = c.copy(y = c.y - wellR * 0.2f), radius = wellR * 1.2f), wellR, c)
        drawCircle(Color.White.copy(alpha = 0.07f), wellR, c, style = Stroke(1.dp.toPx()))
        // Drop shadow of the cap inside the well.
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent), center = c.copy(y = c.y + capR * 0.12f), radius = capR * 1.12f), capR * 1.12f, c.copy(y = c.y + capR * 0.12f))
        // Steel cap, turned to the level.
        rotate(-135f + 270f * v, c) {
            drawCircle(Brush.sweepGradient(Knurl, c), capR, c)
            val faceR = capR * 0.89f
            drawCircle(Brush.sweepGradient(Steel, c), faceR, c)
            drawCircle(Color.Black.copy(alpha = 0.25f), faceR, c, style = Stroke(2.dp.toPx()))
            // Pointer notch.
            val w = 6.dp.toPx(); val h = faceR * 0.3f
            drawRoundRect(accent.copy(alpha = 0.3f + 0.4f * v), Offset(c.x - w, c.y - faceR + 6.dp.toPx() - w / 2), Size(w * 2, h + w), CornerRadius(w))
            drawRoundRect(lit, Offset(c.x - w / 2, c.y - faceR + 6.dp.toPx()), Size(w, h), CornerRadius(w / 2))
        }
        // Light from the top-left stays still while the cap turns.
        drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), center = Offset(c.x - capR * 0.3f, c.y - capR * 0.45f), radius = capR * 0.75f),
            capR * 0.89f, c,
        )
        // Centre dimple.
        val d = capR * 0.24f
        drawCircle(Brush.radialGradient(listOf(Color(0xFF8D939B), Color(0xFFF1F3F6)), center = c.copy(y = c.y - d * 0.3f), radius = d * 1.3f), d, c)
        drawCircle(Color.Black.copy(alpha = 0.3f), d, c, style = Stroke(1.5.dp.toPx()))
    }
}
