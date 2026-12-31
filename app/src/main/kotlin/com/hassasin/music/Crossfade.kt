package com.hassasin.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Crossfade: the end of a song keeps playing and gets quieter while the next one already plays and gets louder.
 *
 * The player itself plays one song at a time, so a second one (the tail) helps out. Shortly before the fade it
 * starts the same song at the same place, silent, and is lined up with the player to within a few milliseconds.
 * At the start of the fade the tail takes the song over and the player moves on to the next one: queue, screen,
 * lock screen and play counts all follow the player as always. The same happens in short form when a song is
 * skipped by hand.
 *
 * On outputs only one stream can use (USB DAC, Hi-Res Direct, the phone's direct output, the audio chip) two songs
 * cannot overlap: there the end fades out and the next song fades in. Bit-perfect USB ignores the player's volume.
 */
@OptIn(UnstableApi::class)
object Crossfade {
    private const val TAG = "Crossfade"

    // ---- the plan: plain numbers, so it can be tested ----

    /** The tail starts this long before the fade, silent, to be lined up. */
    const val LEAD_MS = 5000L
    /** Skipping by hand does not wait for a long fade. */
    const val SKIP_FADE_MS = 3000L
    /** A gap up to this many ms between the two copies of a song is not heard at the takeover. */
    const val CLOSE_MS = 8L
    /** The takeover itself: the two copies of the song swap places in this time, so nothing clicks. */
    const val SWAP_MS = 40L
    /** A change of speed goes on this much longer than asked: sound already on its way through the player. Measured on a Galaxy S21 FE. */
    const val NUDGE_EXTRA = 150L

    /** The tail is [gap] ms ahead (+) or behind (-): the speed that closes it, and for how long. */
    fun nudge(gap: Double): Pair<Float, Long> { val by = (-gap / 500).coerceIn(-0.3, 0.3); return (1 + by).toFloat() to (gap / -by).toLong() - NUDGE_EXTRA }

    /** Where the fade starts in a song of [durMs]; -1 when the song is too short for one (each song keeps at least half for itself). */
    fun startsAt(durMs: Long, fadeMs: Long): Long = if (durMs <= 0) -1 else durMs - fadeMs.coerceAtMost(durMs / 2)

    /** Equal loudness all the way through: the two gains' squares always add up to one. */
    fun outGain(p: Float): Float = cos(p.coerceIn(0f, 1f) * PI / 2).toFloat()
    fun inGain(p: Float): Float = sin(p.coerceIn(0f, 1f) * PI / 2).toFloat()

    /** Track [b] follows track [a] on the same record: the next number, or the first of the next disc. Each is (disc, number). */
    fun nextOnRecord(a: Pair<Int, Int>, b: Pair<Int, Int>): Boolean = a.second > 0 && (b.first == a.first && b.second == a.second + 1 || b.first == a.first + 1 && b.second == 1)

    // ---- the state ----

    private enum class Phase { IDLE, LOAD, ALIGN, READY, MIX, DIP }
    private var phase = Phase.IDLE
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private lateinit var app: Context
    private var tail: ExoPlayer? = null
    private var tailError = false

    private var songId = ""
    /** Where the tail begins, and where it takes over, in the song. */
    private var from = 0L
    private var at = 0L
    private var fadeMs = 0L
    private var byHand = false
    private var go: (() -> Unit)? = null
    private var since = 0L
    private var tries = 0
    private var gapSum = 0.0
    private var gapN = 0
    /** How long the tail takes from "play" to sound: 20 to 90 ms, learned from the starts that were in time. */
    private var delay = 50.0
    private var inTime = false
    private fun learn(gap: Double) { if (inTime) delay = (delay - gap * 0.6).coerceIn(0.0, 250.0); inTime = false }
    /** How far ahead a skip by hand plans the takeover: just enough for the tail to load the song, learned too. */
    private var handLead = 260.0
    private var moving = false
    /** While the silent tail runs faster or slower: until then. */
    private var nudgeEnd = 0L
    private var swapAt = 0L

    /** How far the fade is, and the gain (ReplayGain) of the song going out. */
    private var mixed = 0f
    private var mixAt = 0L
    private var tailBase = 1f
    /** The fade's own factor for the player, 0..1; the player's volume is this times the app volume. */
    private var fade = 1f

    private fun sec() = AppState.settings.value.crossfadeSec
    /** Two songs at once need Android's mixer. */
    private fun canOverlap() = Dvc.mixerPath() && !Takeover.active && !Playback.callActive && !Playback.labHold
    private fun allowed(p: ExoPlayer): Boolean {
        val s = sec(); if (s <= 0 || Takeover.active || SleepTimer.endOfSong) return false
        return p.playWhenReady && p.playbackState == Player.STATE_READY && p.hasNextMediaItem() && p.repeatMode != Player.REPEAT_MODE_ONE && p.nextMediaItemIndex != p.currentMediaItemIndex
    }
    private fun keepsAlbum(p: ExoPlayer): Boolean {
        if (!AppState.settings.value.crossfadeKeepAlbums) return false
        val q = Playback.state.value.queue; val a = q.getOrNull(p.currentMediaItemIndex) ?: return false; val b = q.getOrNull(p.nextMediaItemIndex) ?: return false
        return !p.shuffleModeEnabled && a.album.isNotBlank() && a.albumKey == b.albumKey && nextOnRecord(a.discNo to a.trackNo, b.discNo to b.trackNo)
    }

    /** Called a few times a second by the player loop: sees a fade coming. The fade itself runs on [step]. */
    fun tick(player: ExoPlayer, context: Context) {
        app = context
        if (sec() <= 0) { if (phase != Phase.IDLE) stop(); tail?.let { it.release(); tail = null } }
        else if (phase == Phase.IDLE) {
            if (allowed(player) && !keepsAlbum(player)) {
                val pos = player.currentPosition; val dur = player.duration; val sp = player.playbackParameters.speed
                val start = startsAt(dur, (sec() * 1000L * sp).toLong())
                // The loop comes round once a second with the screen off, so look a little further.
                if (start >= 0 && canOverlap() && !tailError) { if (pos in (start - LEAD_MS - 2500)..(start - 700)) load(player, start, dur - start, hand = false) { player.seekToNextMediaItem() } }
                else if (start in 0..pos + 1200) { phase = Phase.DIP; fadeMs = dur - start; run() }
            }
        }
        apply(player)
    }

    /** Next or previous by hand: with a short crossfade where one is possible. False: the caller just moves on. */
    fun skip(player: ExoPlayer, context: Context, move: () -> Unit): Boolean {
        app = context
        // Pressed again during a fade: no waiting, straight on.
        if (phase == Phase.LOAD && byHand) { val first = go; stop(); first?.invoke(); return false }
        if (phase == Phase.MIX || phase == Phase.DIP) { stop(); return false }
        val s = sec(); val left = player.duration - player.currentPosition
        if (s <= 0 || !canOverlap() || tailError || !player.playWhenReady || player.playbackState != Player.STATE_READY || left < 2000) return false
        stop()
        load(player, player.currentPosition + handLead.toLong(), minOf(s * 1000L, SKIP_FADE_MS, left - 400), hand = true, move)
        return true
    }

    private fun load(p: ExoPlayer, takeAt: Long, length: Long, hand: Boolean, move: () -> Unit) {
        val item = p.currentMediaItem ?: return
        val t = tail ?: Playback.tailPlayer(app).also { x -> tail = x; x.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { Log.w(TAG, "tail failed", error); fail() }
        }) }
        songId = item.mediaId; at = takeAt; fadeMs = length.coerceAtLeast(300); byHand = hand; go = move; tries = 0; nudgeEnd = 0; swapAt = 0; since = SystemClock.elapsedRealtime()
        from = if (hand) takeAt else maxOf(p.currentPosition + 500, takeAt - LEAD_MS)
        t.volume = 0f; t.playWhenReady = false; t.playbackParameters = p.playbackParameters
        t.setMediaItem(item, from); t.prepare()
        phase = Phase.LOAD; run()
    }

    /** The tail could not play this song: the end fades out by itself, or the skip just happens. */
    private fun fail() { val move = go.takeIf { byHand && phase != Phase.MIX }; val was = phase; stop(); if (was != Phase.MIX) tailError = true; move?.invoke() }

    private val loop = object : Runnable { override fun run() { if (phase == Phase.IDLE || !Playback.isReady()) return; step(Playback.player); if (phase != Phase.IDLE) main.postDelayed(this, if (phase == Phase.MIX || phase == Phase.DIP) 20 else 8) } }
    private fun run() { main.removeCallbacks(loop); main.post(loop) }

    private fun step(p: ExoPlayer) {
        val now = SystemClock.elapsedRealtime()
        when (phase) {
            Phase.LOAD, Phase.ALIGN, Phase.READY -> {
                val t = tail ?: return stop()
                val pos = p.currentPosition
                // Paused, another song, moved by hand, or the output was rebuilt: not now.
                if (p.currentMediaItem?.mediaId != songId || !byHand && (!allowed(p) || pos < from - LEAD_MS - 3000 || pos > at + 400) || byHand && !p.playWhenReady) { val move = go.takeIf { byHand && p.currentMediaItem?.mediaId == songId }; stop(); move?.invoke(); return }
                if (phase == Phase.LOAD) {
                    if (t.playbackState == Player.STATE_READY && !t.playWhenReady && pos >= from - delay) {
                        val late = pos - (from - delay); inTime = late < 20
                        if (byHand) handLead = (handLead + late * 0.8 - 4).coerceIn(160.0, 450.0)
                        t.play(); since = now; gapSum = 0.0; gapN = 0; if (!byHand) phase = Phase.ALIGN
                    }
                    // By hand: as soon as the tail sounds. It never holds the button up for long.
                    if (byHand && t.playWhenReady && (swapAt > 0 || t.currentPosition > from + 25)) return swap(p, t, now)
                    if (byHand && now - since > 900) { val move = go; Log.i(TAG, "skip without a fade: the tail was late"); stop(); move?.invoke(); return }
                }
                if (phase == Phase.ALIGN) {
                    // Android needs about a second to tell the position exactly. A gap is closed by letting the silent tail run a
                    // little faster or slower: starting it again would not help, a start takes up to 100 ms more or less each time.
                    if (nudgeEnd > 0) { if (now >= nudgeEnd) { t.playbackParameters = p.playbackParameters; nudgeEnd = 0; since = now - 250; gapSum = 0.0; gapN = 0 } }
                    else if (now - since > 1000) {
                        gapSum += t.currentPosition - pos; gapN++
                        if (gapN >= 20) {
                            val gap = gapSum / gapN; val (speed, ms) = nudge(gap); learn(gap)
                            if (abs(gap) > CLOSE_MS && tries < 3 && at - pos > ms + 1100) {
                                tries++; nudgeEnd = now + ms; t.playbackParameters = PlaybackParameters(p.playbackParameters.speed * speed, p.playbackParameters.pitch)
                                Log.i(TAG, "lining up: ${gap.toInt()} ms off")
                            } else { Log.i(TAG, "lined up: ${gap.toInt()} ms off after $tries"); phase = Phase.READY }
                        }
                    }
                }
                if (!byHand && pos >= at - 10) { if (t.isPlaying) swap(p, t, now) else { stop(); phase = Phase.DIP; fadeMs = (p.duration - pos).coerceAtLeast(300) } }
            }
            Phase.MIX -> {
                val t = tail ?: return stop()
                val on = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                if (t.playWhenReady != on) t.playWhenReady = on
                if (on) mixed += (now - mixAt).toFloat() * p.playbackParameters.speed / fadeMs
                mixAt = now
                fade = inGain(mixed); apply(p)
                if (mixed >= 1f || t.playbackState == Player.STATE_ENDED && mixed > 0.9f) { Log.i(TAG, "done"); stop() }
            }
            Phase.DIP -> {
                // One stream only: out, then (see onNewSong) in.
                if (dipIn) { if (p.isPlaying) mixed += (now - mixAt).toFloat() / fadeMs; mixAt = now; fade = inGain(mixed); if (mixed >= 1f) stop() }
                else { val left = p.duration - p.currentPosition; if (!allowed(p) && p.playWhenReady || left > fadeMs + 1500) return stop(); fade = outGain(1f - left.toFloat() / fadeMs) }
                apply(p)
            }
            Phase.IDLE -> {}
        }
    }
    private var dipIn = false

    /** The two copies of the song change places, then the player is free for the next one. */
    private fun swap(p: ExoPlayer, t: ExoPlayer, now: Long) {
        if (swapAt == 0L) { swapAt = now; tailBase = ReplayGain.gain() }
        val x = ((now - swapAt).toFloat() / SWAP_MS).coerceAtMost(1f); val base = Dvc.gain() * SleepTimer.fade()
        fade = 1f - x; apply(p); t.volume = (x * base * tailBase).coerceIn(0f, 1f)
        if (x >= 1f) take(p, t)
    }

    /** The tail takes the song over; the player goes on to the next one, silent at first. */
    private fun take(p: ExoPlayer, t: ExoPlayer) {
        val gap = t.currentPosition - p.currentPosition; if (byHand) learn(gap.toDouble())
        phase = Phase.MIX; mixed = 0f; mixAt = SystemClock.elapsedRealtime(); tailBase = ReplayGain.gain(); fade = 0f
        apply(p)
        Log.i(TAG, "${if (byHand) "skip" else "end"}: crossfade of $fadeMs ms, takeover $gap ms off")
        val move = go; go = null
        moving = true; try { move?.invoke() } finally { moving = false }
    }

    private fun stop() {
        main.removeCallbacks(loop); phase = Phase.IDLE; go = null; dipIn = false; nudgeEnd = 0; swapAt = 0; mixed = 0f; fade = 1f
        tail?.let { it.volume = 0f; it.playWhenReady = false; it.stop(); it.clearMediaItems() }
        if (Playback.isReady()) apply(Playback.player)
    }

    /** Sets both players' volume from the fade and the app volume. */
    fun apply(player: ExoPlayer) {
        val base = Dvc.gain() * SleepTimer.fade()
        val v = (fade * base * ReplayGain.gain()).coerceIn(0f, 1f)
        if (abs(player.volume - v) > 1e-4f) player.volume = v
        if (phase == Phase.MIX) tail?.volume = (outGain(mixed) * base * tailBase).coerceIn(0f, 1f)
    }

    /** A new song started in the player. */
    fun onNewSong(player: ExoPlayer, automatic: Boolean) {
        tailError = false
        if (moving || phase == Phase.MIX && player.currentMediaItem?.mediaId != songId && mixed < 0.05f) return
        if (phase == Phase.DIP && automatic && !dipIn && fade < 0.99f) { dipIn = true; mixed = 0f; mixAt = SystemClock.elapsedRealtime(); fade = 0f; apply(player) }
        else stop()
    }
}
