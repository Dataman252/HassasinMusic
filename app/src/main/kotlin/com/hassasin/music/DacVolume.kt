package com.hassasin.music

/**
 * The USB DAC's own (hardware) volume as the player's volume, in 1 dB steps from the DAC's lowest volume up to
 * the limit set in the app, while the app's USB driver has the DAC. Android's media volume cannot reach a DAC
 * the app drives, so without this the volume keys would only work inside the app.
 */
object DacVolume {
    fun on(): Boolean = UsbLive.active && UsbLive.kind == "usb"

    private fun minDb(): Double = ((UsbLive.session as? UsbDacSession)?.volumeRange?.first ?: -74.0).coerceIn(-74.0, -20.0)
    private fun maxDb(): Double = AppState.settings.value.dacMaxDb

    fun steps(): Int = (maxDb() - minDb()).toInt().coerceAtLeast(1)
    fun step(): Int = (AppState.settings.value.dacVolumeDb - minDb()).let { Math.round(it).toInt() }.coerceIn(0, steps())
    /** Half dB steps, for turning precisely. */
    fun exact(): Float = (AppState.settings.value.dacVolumeDb - minDb()).toFloat().coerceIn(0f, steps().toFloat())
    fun setExact(x: Float) { val v = x.coerceIn(0f, steps().toFloat()); if (kotlin.math.abs(v - exact()) > 0.2f) Playback.setDacVolume(minDb() + v) }
    fun setStep(step: Int) {
        val s = step.coerceIn(0, steps())
        if (s == step()) return
        Playback.setDacVolume(minDb() + s)
    }
}
