package com.hassasin.music

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.cos
import kotlin.math.sin

/**
 * 3D tilt: how the phone is tilted away from the way it is being held, as x (left/right) and y (towards/away)
 * from −1 to 1. It follows changes of tilt, not the absolute angle: the resting point drifts slowly to the
 * current hold, so lying down or holding the phone flat never pins the picture to one side.
 * The motion sensor runs only while a screen that uses it is visible and the app is in front.
 */
object Tilt {
    var x by mutableFloatStateOf(0f); private set
    var y by mutableFloatStateOf(0f); private set

    /** How much of the tilt the covers show: none while one flies in, then it comes back softly. */
    var live by mutableFloatStateOf(1f)

    /** off, whole (the cover tilts as one piece) or layers (the cover split into depths). */
    fun mode(): String = AppState.settings.value.tilt3d
    fun on(): Boolean = mode() != "off" && !reducedMotion

    private var users = 0
    private var sm: SensorManager? = null
    private var reducedMotion = false
    private val rot = FloatArray(9)
    private val ori = FloatArray(3)
    private var restPitch = Float.NaN
    private var restRoll = 0f
    private var sx = 0f; private var sy = 0f

    /** Degrees of tilt that reach the full depth. */
    private const val RANGE = 14f

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            // Still while the pages move: then they can be drawn as finished pictures.
            if (Pages.moving) return
            SensorManager.getRotationMatrixFromVector(rot, e.values)
            SensorManager.getOrientation(rot, ori)
            val pitch = Math.toDegrees(ori[1].toDouble()).toFloat()
            val roll = Math.toDegrees(ori[2].toDouble()).toFloat()
            if (restPitch.isNaN()) { restPitch = pitch; restRoll = roll }
            // The resting point follows the hold over about two seconds.
            restPitch += (pitch - restPitch) * 0.008f
            restRoll += wrap(roll - restRoll) * 0.008f
            val tx = (wrap(roll - restRoll) / RANGE).coerceIn(-1f, 1f)
            val ty = ((pitch - restPitch) / RANGE).coerceIn(-1f, 1f)
            // Smooth out hand shake without feeling late.
            sx += (tx - sx) * 0.22f; sy += (ty - sy) * 0.22f
            x = sx; y = -sy
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun wrap(d: Float): Float { var v = d; while (v > 180f) v -= 360f; while (v < -180f) v += 360f; return v }

    private fun start(context: Context) {
        reducedMotion = runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
        if (!on()) return
        val m = sm ?: (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.also { sm = it } ?: return
        val s = m.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: m.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        restPitch = Float.NaN
        m.registerListener(listener, s, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stop() {
        sm?.unregisterListener(listener)
        x = 0f; y = 0f; sx = 0f; sy = 0f
    }

    /** Put this in a screen that tilts: the sensor runs while it is shown and the app is in front. */
    @Composable
    fun Sensor() {
        val ctx = LocalContext.current
        val owner = LocalLifecycleOwner.current
        val mode = AppState.settings.collectAsState().value.tilt3d
        DisposableEffect(owner, mode) {
            val obs = LifecycleEventObserver { _, ev ->
                when (ev) {
                    Lifecycle.Event.ON_RESUME -> { if (users > 0) start(ctx.applicationContext) }
                    Lifecycle.Event.ON_PAUSE -> stop()
                    else -> {}
                }
            }
            users++
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start(ctx.applicationContext)
            owner.lifecycle.addObserver(obs)
            onDispose {
                owner.lifecycle.removeObserver(obs)
                users--
                if (users <= 0) { users = 0; stop() }
            }
        }
    }
}

/**
 * Moves with the tilt by [depthDp] at full tilt: negative is behind the screen (moves against the tilt),
 * positive is in front (moves with it). [overscan] enlarges a layer so its edges never show.
 * [counterRotate] is for a layer inside something that turns (the Soft disc): the shift stays true to the screen.
 * Read only while drawing, so tilting never rebuilds the screen.
 */
fun Modifier.depth(depthDp: Float, overscan: Float = 1f, counterRotate: (() -> Float)? = null): Modifier = composed {
    val mode = AppState.settings.collectAsState().value.tilt3d
    if (mode == "off") this
    else graphicsLayer {
        var dx = Tilt.x * Tilt.live * depthDp.dp.toPx(); var dy = Tilt.y * Tilt.live * depthDp.dp.toPx()
        counterRotate?.let { r ->
            val a = Math.toRadians(-r().toDouble())
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            val nx = dx * c - dy * s; val ny = dx * s + dy * c
            dx = nx; dy = ny
        }
        translationX = dx; translationY = dy
        if (overscan != 1f) { scaleX = overscan; scaleY = overscan }
    }
}

/** The cover itself turning a little in 3D with the tilt (up to [maxDeg]). */
fun Modifier.tilt3d(maxDeg: Float = 5f): Modifier = composed {
    val mode = AppState.settings.collectAsState().value.tilt3d
    if (mode == "off") this
    else graphicsLayer {
        rotationY = Tilt.x * Tilt.live * maxDeg; rotationX = -Tilt.y * Tilt.live * maxDeg
        cameraDistance = 14f * density
    }
}
