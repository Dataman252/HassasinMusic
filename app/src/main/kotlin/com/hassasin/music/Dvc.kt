package com.hassasin.music

import android.content.Context
import android.media.AudioManager
import kotlin.math.pow

/**
 * Direct Volume Control: the volume is applied by the app, in 64-bit, and Android's own media volume
 * stays at its maximum. The phone's volume keys and slider move the app's volume (through the media
 * session, also with the screen off). Benefits: one clean digital volume stage, headroom for the EQ,
 * and a working volume on outputs that ignore Android's volume (the phone's direct output) — the cause
 * of "plays at max volume" in other players. Not used for the USB DAC, which has its own volume.
 */
object Dvc {
    const val STEPS = 30
    const val DB_PER_STEP = 2.0

    fun on(): Boolean = (AppState.settings.value.dvc || forced()) && !(UsbLive.active && UsbLive.kind == "usb")

    /**
     * The phone's own direct outputs (Hi-Res Direct, MMAP direct): many phones ignore Android's volume there,
     * so the app's volume is always the one the keys, the twist knob and the lock screen move.
     */
    fun forced(): Boolean = directOut() || (Takeover.active && Takeover.sideStream)

    /** The volume keys and the session's volume move the app volume (not while Takeover waits for the media volume to reach 0). */
    fun keysToApp(): Boolean = on() && !(Takeover.active && Takeover.loud.value)

    fun directOut() = UsbLive.active && (UsbLive.kind == "android" || UsbLive.kind == "phone")

    /** Steps above 100%: Volume Boost, up to +12 dB, with a limiter so it never clips. */
    const val BOOST_STEPS = 6

    /**
     * Boost needs the app's own samples, where a limiter runs: the phone's direct outputs (SoftGain), or Android's
     * mixer (Phone output) where the sound engine applies it. Not offload / chip FLAC (the chip decodes there).
     */
    fun boostOk(): Boolean = directOut() || (on() && mixerPath())

    fun mixerPath(): Boolean = !UsbLive.active && AppState.settings.value.output !in setOf("offload", "chipflac")

    /** With Android's own volume on the Phone output: Boost steps past its maximum (the knob only; keys stop at max). */
    const val PHONE_BOOST_STEPS = 3
    const val PHONE_BOOST_DB = 4.0
    @Volatile var mediaMax = 15
    @Volatile var mediaAtMax = false

    fun phoneBoostOk(): Boolean = !on() && mixerPath() && !DacVolume.on()
    fun phoneBoost(): Int = if (phoneBoostOk() && mediaAtMax) AppState.settings.value.phoneBoost.coerceIn(0, PHONE_BOOST_STEPS) else 0
    fun setPhoneBoost(n: Int) {
        val v = n.coerceIn(0, PHONE_BOOST_STEPS)
        if (v != AppState.settings.value.phoneBoost) AppState.update { it.copy(phoneBoost = v) }
    }

    /** The Boost the sound engine applies on Android's mixer (0 on direct outputs, where SoftGain applies it). */
    fun mixerBoostDb(): Double = when {
        !mixerPath() -> 0.0
        on() -> boostDb()
        else -> phoneBoost() * PHONE_BOOST_DB
    }

    /** The highest step: 30 (100%), or 36 (+12 dB) where Boost works. */
    fun top(): Int = if (boostOk()) STEPS + BOOST_STEPS else STEPS

    fun step(): Int = AppState.settings.value.dvcStep.coerceIn(0, top())

    /** The app volume in dB, up to 100%: 0 at step 30, −58 dB at step 1, silence at 0. Boost comes on top ([boostDb]). */
    fun db(step: Int = step()): Double = if (step <= 0) -120.0 else -(STEPS - minOf(step, STEPS)) * DB_PER_STEP

    /** Volume Boost in dB (steps above 100%). */
    fun boostDb(step: Int = step()): Double = if (boostOk()) maxOf(0, step - STEPS) * DB_PER_STEP else 0.0

    /** 0..120: the volume as a percentage (above 100 = Boost). */
    fun percent(step: Int = step()): Int = step * 100 / STEPS

    /**
     * The knob's precise turning goes in between two steps: the step above, and this many dB (0 or less) taken off it by
     * the app. [fineAt] is the step of Android's volume it belongs to; the volume moved any other way ends it.
     */
    @Volatile var fine = 0.0; private set
    @Volatile private var fineAt = -1
    @Volatile private var fineSet = 0L
    fun setFine(db: Double, at: Int) { fine = db.coerceIn(-60.0, 0.0); fineAt = at; fineSet = System.currentTimeMillis(); if (Playback.isReady()) Playback.main { Crossfade.apply(Playback.player) } }
    fun keepFine() { if (AppState.settings.value.let { it.volumeFine != fine || it.volumeFineAt != fineAt }) AppState.update { it.copy(volumeFine = fine, volumeFineAt = fineAt) } }
    /** Called with Android's step now and then: keys or the phone's slider moved it, or the app has just started. */
    fun checkFine(step: Int) {
        if (fineAt < 0) AppState.settings.value.let { s -> if (s.volumeFine < 0 && (on() || s.volumeFineAt == step)) setFine(s.volumeFine, s.volumeFineAt); fineAt = maxOf(0, s.volumeFineAt) }
        if (!on() && !DacVolume.on() && fine < 0 && step != fineAt && System.currentTimeMillis() - fineSet > 900) { setFine(0.0, step); keepFine() }
    }

    /** Linear gain the player applies (1 when DVC is off and the volume is on a step). */
    fun gain(): Float = if (DacVolume.on()) 1f else 10.0.pow(((if (on()) db() else 0.0) + fine) / 20.0).toFloat()

    fun setStep(s: Int, fineDb: Double = 0.0) {
        val v = s.coerceIn(0, top())
        if (fineDb != fine) setFine(fineDb, v)
        if (v == step()) return
        AppState.update { it.copy(dvcStep = v) }
        applyNow()
    }

    /** Pushes the volume to the player right away (crossfade keeps doing it on every tick). */
    fun applyNow() {
        if (Playback.isReady()) Playback.main { Crossfade.apply(Playback.player) }
        Playback.onDvcChanged()
    }

    /** Turning DVC on: Android's media volume goes to its maximum and the app volume starts at a safe level. */
    fun enable(context: Context, on: Boolean) {
        setFine(0.0, 0); keepFine()
        if (on) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0) }
            AppState.update { it.copy(dvc = true, dvcStep = minOf(it.dvcStep, 20)) }
        } else AppState.update { it.copy(dvc = false) }
        applyNow()
    }

    fun label(): String = when {
        step() <= 0 -> "Muted"
        boostDb() > 0 -> "Boost +%.0f dB".format(boostDb())
        else -> (if (fine < 0) "%.1f dB" else "%.0f dB").format(db() + fine)
    }
}
