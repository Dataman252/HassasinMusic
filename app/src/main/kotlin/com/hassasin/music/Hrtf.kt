package com.hassasin.music

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.random.Random

/**
 * HRTF: plays headphones like two speakers in front of you. Each channel reaches both ears the way a speaker at
 * ±[angle]° would (MIT KEMAR head measurements, diffuse-field equalised: Gardner and Martin, MIT Media Lab, 1994),
 * so the music sits ahead of you instead of inside your head. "studio" adds a short, quiet room after the
 * direct sound. Built as a true-stereo impulse for [Convolver] (left→left, left→right, right→left, right→right).
 */
object Hrtf {
    val ANGLES = listOf(30, 45, 60)
    private val cache = HashMap<String, Impulse?>()

    fun impulse(angle: Int, room: String): Impulse? = synchronized(cache) {
        cache.getOrPut("$angle/$room") { build(angle, room) }
    }

    private fun build(angle: Int, room: String): Impulse? = runCatching {
        val a = ANGLES.minBy { kotlin.math.abs(it - angle) }
        val bytes = AppState.appContext.assets.open("hrtf/kemar_e0_a%02d.pcm".format(a)).use { it.readBytes() }
        val sh = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = sh.remaining() / 2
        // The measurement is for a speaker on the right: the right ear is the near one, the left ear the far one.
        val far = FloatArray(frames); val nearEar = FloatArray(frames)
        for (i in 0 until frames) { far[i] = sh.get(2 * i) / 32768f; nearEar[i] = sh.get(2 * i + 1) / 32768f }
        val ll = nearEar.copyOf(); val lr = far.copyOf(); val rl = far.copyOf(); val rr = nearEar.copyOf()
        val ch = if (room == "studio") listOf(ll, lr, rl, rr).mapIndexed { k, h -> withRoom(h, 44100, k) } else listOf(ll, lr, rl, rr)
        Impulse(ch.toTypedArray(), 44100, "HRTF ${a}°")
    }.getOrNull()

    /** A small, well-damped room: quiet decaying reflections after the direct sound, different at each ear. */
    private fun withRoom(h: FloatArray, rate: Int, seed: Int): FloatArray {
        val len = (rate * 0.14).toInt()
        val out = FloatArray(len)
        h.copyInto(out)
        val peak = h.maxOf { kotlin.math.abs(it) }
        val rnd = Random(91 + seed * 7)
        val start = (rate * 0.004).toInt()
        var lp = 0f
        for (i in start until len) {
            val t = (i - start).toFloat() / rate
            lp += (rnd.nextFloat() * 2f - 1f - lp) * 0.35f   // darker than white noise, like a real room
            out[i] += lp * peak * 0.11f * exp(-t / 0.045f)
        }
        return out
    }
}
