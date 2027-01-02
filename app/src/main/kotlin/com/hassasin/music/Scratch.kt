package com.hassasin.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** How the sound under the needle follows the hand: it chases [target] (seconds), smoothly, and never faster than a record could. */
internal class Needle(var at: Double) {
    var speed = 0.0; private set
    /** One step of [dt] seconds; gives the speed during it (1 = as recorded, under 0 = backwards). */
    fun step(target: Double, dt: Double): Double {
        speed += ((target - at) * 30.0 - speed) * 0.35; speed = speed.coerceIn(-12.0, 12.0)
        return speed
    }
}

/** Scratching the record on Now playing (Soft look): the music holds still, and a finger moves the song under the needle. */
object Scratch {
    /** One turn of the record is this much of the song, as on a 33 rpm record. */
    const val TURN = 1.8
    private const val RATE = DjEngine.RATE
    /** A piece of the song around the needle: [n] frames of it are there. */
    private class Piece(val base: Double, val x: FloatArray) { @Volatile var n = 0; @Volatile var dropped = false
        fun holds(s: Double, edge: Double) = s >= base + (if (base > 0) edge else 0.0) && s <= base + x.size / 2 / RATE.toDouble() - edge }

    var on by mutableStateOf(false); private set
    /** Where the needle is, for the clock and the seek bar. */
    var ms by mutableLongStateOf(0L); private set
    /** The music was playing and goes on when the hand lets go. */
    var goesOn by mutableStateOf(false); private set
    private var context: Context? = null; private var song: Track? = null
    @Volatile private var piece: Piece? = null
    @Volatile private var coming: Piece? = null
    @Volatile private var target = 0.0
    @Volatile private var voice = 0
    private var end = 0.0

    /** A finger came down on the record: the sound around the needle is read, so it is there when the record turns. */
    fun ready(c: Context, t: Track) { context = c.applicationContext; song = t; drop(); piece = read(Playback.player.currentPosition / 1000.0) }
    /** It was no scratch. */
    fun drop() { piece?.dropped = true; coming?.dropped = true; piece = null; coming = null }

    private fun read(at: Double): Piece? {
        val c = context ?: return null; val t = song ?: return null
        val p = Piece(max(0.0, at - 8.0), FloatArray(RATE * 18 * 2))
        thread(name = "scratch read", priority = Thread.MAX_PRIORITY) {
            runCatching { DjDecoder.decode(c, t, p.base) { x, k -> val m = min(k, p.x.size / 2 - p.n); x.copyInto(p.x, p.n * 2, 0, m * 2); p.n += m; !p.dropped && p.n < p.x.size / 2 } }
        }
        return p
    }

    fun grab() {
        val pl = Playback.player; goesOn = pl.isPlaying; target = pl.currentPosition / 1000.0; end = (pl.duration.takeIf { it > 0 } ?: Long.MAX_VALUE) / 1000.0 - 0.3
        ms = (target * 1000).toLong(); on = true; pl.pause()
        // A DAC driven by the app itself has one stream only: there the record turns without a sound.
        if (!UsbLive.active) { val me = ++voice; thread(name = "scratch", priority = Thread.MAX_PRIORITY) { sound(me) } }
    }

    /** The record was turned by [rad]. */
    fun turn(rad: Double) {
        target = (target + rad / (2 * PI) * TURN).coerceIn(0.0, max(0.0, end))
        val m = (target * 1000).toLong(); if (abs(m - ms) >= 30) ms = m
        val p = piece; if (p != null && coming == null && !p.holds(target, 3.0) && target < end - 3) coming = read(target)
        coming?.let { if (it.n > (target - it.base + 1.5) * RATE) { piece?.dropped = true; piece = it; coming = null } }
    }

    /** The hand lets go: the music goes on from here. */
    fun let() {
        if (!on) return
        voice++; Playback.seekTo((target * 1000).toLong(), false); if (goesOn) Playback.player.play()
        on = false; drop()
    }

    private fun sound(me: Int) {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = runCatching { AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(max(least, RATE / 5 * 8)).build() }.getOrNull() ?: return
        t.setBufferSizeInFrames(RATE * 40 / 1000)
        val block = 128; val o = FloatArray(block * 2); val needle = Needle(target); var loud = 0f; val vol = Dvc.gain()
        t.play()
        while (true) {
            val stop = voice != me; val was = needle.speed; val now = needle.step(target, block / RATE.toDouble())
            // A record that stands still is silent, and a slow one is quiet.
            val want = if (stop) 0f else min(1.0, abs(now) * 1.5).toFloat() * vol; val p = piece; val have = p?.n ?: 0
            for (i in 0 until block) {
                val k = (i + 1f) / block; needle.at += (was + (now - was) * k) / RATE
                val g = loud + (want - loud) * k; var l = 0f; var r = 0f
                if (p != null) {
                    val s = (needle.at - p.base) * RATE; val f = floor(s).toInt()
                    if (f >= 1 && f < have - 2) { val u = (s - f).toFloat(); l = cubic(p.x, f * 2, u); r = cubic(p.x, f * 2 + 1, u) }
                }
                o[i * 2] = l * g; o[i * 2 + 1] = r * g
            }
            loud = want
            if (t.write(o, 0, o.size, AudioTrack.WRITE_BLOCKING) < 0 || stop) break
        }
        runCatching { t.stop() }; t.release()
    }

    private fun cubic(x: FloatArray, i: Int, u: Float): Float {
        val a = x[i - 2]; val b = x[i]; val c = x[i + 2]; val d = x[i + 4]
        return b + 0.5f * u * (c - a + u * (2 * a - 5 * b + 4 * c - d + u * (3 * (b - c) + d - a)))
    }
}

/** The way from angle [a] to [b] by the shorter side, radians. */
internal fun turnBetween(a: Double, b: Double): Double { var x = b - a; if (x > PI) x -= 2 * PI; if (x < -PI) x += 2 * PI; return x }

/** True when a finger that came down at [from] the middle and moved by [d] goes round the record, not across it. */
internal fun goesRound(from: Offset, d: Offset): Boolean = abs(from.x * d.y - from.y * d.x) > 1.2f * abs(from.x * d.x + from.y * d.y)

/**
 * The outer part of the record can be turned by hand. A finger that moves across it, or starts in the middle, is left to
 * the swipes (next song, library, Settings), and two fingers to the volume twist.
 */
internal fun Modifier.scratchable(track: Track?, on: Boolean): Modifier = if (track == null || !on || Takeover.isTakeover(track)) this else composed {
    val c = LocalContext.current
    pointerInput(track.id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false); val m = Offset(size.width / 2f, size.height / 2f); val r = size.width / 2f; val v = down.position - m
            if (v.getDistance() !in r * 0.42f..r * 1.02f) return@awaitEachGesture
            Scratch.ready(c, track); var held = false
            try {
                while (true) {
                    val e = awaitPointerEvent(); val ch = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (e.changes.size > 1 || !ch.pressed || ch.isConsumed) return@awaitEachGesture
                    val d = ch.position - down.position
                    if (d.getDistance() > viewConfiguration.touchSlop * 0.8f) { if (!goesRound(v, d)) return@awaitEachGesture; ch.consume(); break }
                }
                fun angle(p: Offset) = atan2((p.y - m.y).toDouble(), (p.x - m.x).toDouble())
                var a = angle(down.position); val disc = Disc.of(track.id); var notch = 0.0
                Scratch.grab(); held = true; Haptics.click(0.6f)
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break; if (!ch.pressed) { ch.consume(); break }
                    // Right at the middle a hair's movement would be half a turn.
                    val b = angle(ch.position); if ((ch.position - m).getDistance() > r * 0.12f) { val x = turnBetween(a, b); Scratch.turn(x); disc.floatValue = ((disc.floatValue + Math.toDegrees(x).toFloat()) % 360f + 360f) % 360f
                        notch += abs(x); if (notch > PI / 10) { notch = 0.0; Haptics.tick(0.35f) } }
                    a = b; ch.consume()
                }
            } finally { if (held) Scratch.let() else Scratch.drop() }
        }
    }
}
