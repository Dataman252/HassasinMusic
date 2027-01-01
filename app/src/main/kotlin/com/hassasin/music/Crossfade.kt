package com.hassasin.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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
    /** The setting that leaves the place and the length to [AutoFade]. */
    const val AUTO = -1
    val STEPS = listOf(0, AUTO, 2, 4, 6, 8, 12)
    fun label(sec: Int) = when (sec) { 0 -> "Off"; AUTO -> "Auto"; else -> "$sec s" }
    /** A gap up to this many ms between the two copies of a song is not heard at the takeover. */
    const val CLOSE_MS = 8L
    /** The takeover itself: the two copies of the song swap places in this time, so nothing clicks. */
    const val SWAP_MS = 40L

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
    /** Where the change is meant to be: [at] and the time the next song needs to sound. */
    private var takeover = 0L
    private var fadeMs = 0L
    private var byHand = false
    private var go: (() -> Unit)? = null
    private var since = 0L
    private var gapSum = 0.0
    private var gapN = 0
    /** How long the tail takes from "play" to sound: 20 to 90 ms, learned from the starts that were in time. */
    private var delay = 50.0
    private var inTime = false
    private fun learn(gap: Double) { if (inTime) delay = (delay - gap * 0.6).coerceIn(0.0, 250.0); inTime = false }
    /** How far ahead a skip by hand plans the takeover: just enough for the tail to load the song, learned too. */
    private var handLead = 260.0
    private var moving = false
    /** What the tail leaves out (+) or adds as silence (-) to line up, in ms: see [SlipSink]. Its position doesn't know about it. */
    val slip = java.util.concurrent.atomic.AtomicInteger()
    private var slipped = 0.0
    private var swapAt = 0L

    /** How far the fade is, and the gain (ReplayGain) of the song going out. */
    private var mixed = 0f
    private var mixAt = 0L
    private var tailBase = 1f
    /** The next song is silent for a moment after "go": the fade waits until it sounds, and the old song plays on in full. */
    private var heard = false
    /** It begins this much before its place, unheard: starting never takes the same time twice, and no beat may be missed or come twice. */
    private var pre = 0L
    private var movedAt = 0L
    private var newFrom = 0L
    /** How long that takes, learned: the takeover is that much earlier, so that the change is where it should be. */
    private var lag = 300.0
    private fun lagOf(kind: String) = (lags[kind] ?: lags[""])?.sorted()?.let { it[it.size / 2] } ?: 300.0
    private fun took(ms: Double) { for (k in setOf(kind, "")) lags[k] = (lags[k].orEmpty() + ms.coerceIn(20.0, 900.0)).takeLast(5); val now = HashMap(lags); Thread { runCatching { Store.save("lag.json", now) } }.start() }
    /** Per kind of file (a surround decoder needs longer), kept for the next time. */
    private val lags: HashMap<String, List<Double>> by lazy { HashMap(Store.load("lag.json", emptyMap<String, List<Double>>())) }
    private var kind = ""
    /** The fade's own factor for the player, 0..1; the player's volume is this times the app volume. */
    private var fade = 1f

    private fun sec() = AppState.settings.value.crossfadeSec
    private fun auto() = sec() == AUTO
    /** Bit-perfect USB plays the samples untouched: nothing can be faded there. */
    private fun fixedVolume() = UsbLive.active && !Dvc.on()
    private fun track(i: Int): Track? = Playback.state.value.queue.getOrNull(i)
    /** Two songs at once need Android's mixer. */
    private fun canOverlap() = Dvc.mixerPath() && !Takeover.active && !Playback.callActive && !Playback.labHold
    private fun allowed(p: ExoPlayer): Boolean {
        if (Takeover.active || SleepTimer.endOfSong || sec() == 0 && !byCue(p)) return false
        return p.playWhenReady && p.playbackState == Player.STATE_READY && p.hasNextMediaItem() && p.repeatMode != Player.REPEAT_MODE_ONE && p.nextMediaItemIndex != p.currentMediaItemIndex
    }
    /** This change has points set by hand: they come before everything else. */
    private fun byCue(p: ExoPlayer) = (Cues.of(track(p.currentMediaItemIndex))?.end ?: -1) >= 0 || (Cues.of(track(p.nextMediaItemIndex))?.start ?: -1) >= 0
    private fun keepsAlbum(p: ExoPlayer): Boolean {
        if (byCue(p)) return false
        if (!AppState.settings.value.crossfadeKeepAlbums) return false
        val q = Playback.state.value.queue; val a = q.getOrNull(p.currentMediaItemIndex) ?: return false; val b = q.getOrNull(p.nextMediaItemIndex) ?: return false
        return !p.shuffleModeEnabled && a.album.isNotBlank() && a.albumKey == b.albumKey && nextOnRecord(a.discNo to a.trackNo, b.discNo to b.trackNo)
    }

    /** Called a few times a second by the player loop: sees a fade coming. The fade itself runs on [step]. */
    fun tick(player: ExoPlayer, context: Context) {
        app = context
        val cue = byCue(player)
        if (sec() == 0 && !cue) { if (phase != Phase.IDLE) stop(); tail?.let { it.release(); tail = null } }
        else if (phase == Phase.IDLE) {
            if (allowed(player) && !keepsAlbum(player)) {
                val pos = player.currentPosition; val dur = player.duration; val sp = player.playbackParameters.speed
                if (auto() || cue) return planned(player, pos, dur)
                val start = startsAt(dur, (sec() * 1000L * sp).toLong())
                // The loop comes round once a second with the screen off, so look a little further.
                if (start >= 0 && canOverlap() && !tailError) { if (pos in (start - LEAD_MS - 2500)..(start - 700)) load(player, start, dur - start, hand = false) { player.seekToNextMediaItem() } }
                else if (start in 0..pos + 1200) { phase = Phase.DIP; fadeMs = dur - start; dipEnd = dur; go = null; run() }
            }
        }
        apply(player)
    }

    /** Points set by hand, else (Auto) the songs' own loudness, say where the change is (see [Cues] and [AutoFade]). */
    private fun planned(p: ExoPlayer, pos: Long, dur: Long) {
        apply(p)
        val a = track(p.currentMediaItemIndex) ?: return; val b = track(p.nextMediaItemIndex) ?: return
        if (dur <= 0 || a.id.toString() != p.currentMediaItem?.mediaId) return
        val m = if (auto()) AutoFade.mix(app, a, b) else null; val ea = AutoFade.edges(a); val eb = AutoFade.edges(b)
        val ca = Cues.of(a); val end0 = ca?.end ?: -1; val start0 = Cues.of(b)?.start ?: -1
        val into = { at: Long -> { val i = p.nextMediaItemIndex; p.seekTo(i, if (track(i)?.id == b.id) max(0, at) else 0) } }
        if (canOverlap() && !tailError) {
            val len = when { end0 >= 0 -> gap(ca!!.blend * 1000L); auto() -> m?.len ?: 4000L; else -> gap(sec() * 1000L) }.coerceAtMost(dur / 2)
            var start = if (end0 >= 0) max(0, min(end0, dur) - len) else if (m != null) m.out else -1L
            // Not read yet, or somebody wanted to hear past that place: then the last seconds of sound.
            if (start < 0 || pos >= start - 700) start = startsAt(min(dur, (if (auto()) ea?.end else null) ?: dur), len)
            // Gapless: the few moments the two songs share are just before the two points, so the first beat comes in clean.
            if (start >= 0 && pos in (start - LEAD_MS - 6000)..(start - 700)) {
                // The place to leave was set by hand and the next song has no point of its own: Auto finds the place that fits this one.
                val at = if (start0 >= 0) max(0, start0 - if (len <= GAPLESS_MS) len else 0) else if (!auto()) 0 else if (end0 >= 0 && ea != null && eb != null) AutoFade.enter(ea, eb, start + len, len, byHand = true).first.into else m?.into ?: 0
                // On the beat: both songs are read around the change, a few seconds before it. Too late to wait any more: as it is.
                val short = len <= GAPLESS_MS; val part = if (short) len else len / 2
                val wanted = (ca ?: Cues.of(b))?.beat != false && !(short && start0 < 0 && !auto())
                val j = if (wanted) BeatJoin.of(app, a, start + part, b, at + part, short) else null
                val z = if (j != null && j.out <= dur) max(0, j.out - part) else start
                if (pos in (z - LEAD_MS - 2500)..(z - 700) && (!wanted || j != null || pos > start - 2800)) { val enter = if (j != null) j.into - part else at; val early = PRE_MS.coerceAtMost(enter).coerceAtLeast(0); load(p, z, len, hand = false, early, into(enter - early)) }
            }
        } else {
            // One song at a time: straight from the one place to the other, with a short fade where one is possible.
            val hard = fixedVolume() || end0 >= 0 && ca!!.blend == 0
            val found = if (!auto()) null else if (hard) ea?.end else ea?.loudEnd?.takeIf { pos < it - 1500 } ?: ea?.end
            dipEnd = min(dur - 60, if (end0 >= 0 && pos < end0) end0 else found ?: (dur - 60)); fadeMs = if (hard) 1 else DIP_MS
            val at = if (start0 >= 0) start0 else if (!auto() || eb == null) 0 else if (hard) eb.start else max(eb.start, eb.loudAt - DIP_MS / 2)
            if (pos in (dipEnd - fadeMs - 1300)..(dipEnd - 1)) { go = into(at); phase = Phase.DIP; run() }
        }
    }
    private fun gap(ms: Long) = if (ms <= 0) GAPLESS_MS else ms

    /** The points of a song changed: whatever was being prepared is no longer right. */
    fun replan() { main.post { if (phase == Phase.LOAD && !byHand || phase == Phase.ALIGN || phase == Phase.READY && !byHand) stop() } }

    /** Next ([fwd]) or previous by hand. In Auto the new song starts where its music does. */
    fun go(player: ExoPlayer, context: Context, fwd: Boolean) {
        val move = {
            val i = if (fwd) player.nextMediaItemIndex else player.previousMediaItemIndex; val t = track(i)
            val cue = Cues.of(t)?.start ?: -1
            val at = if (cue >= 0) cue else if (!auto() || !player.playWhenReady || t == null) 0L else if (fixedVolume() || !fwd) AutoFade.edges(t)?.start ?: 0L else AutoFade.entry(t)
            if (i >= 0 && at > 0) player.seekTo(i, at) else if (fwd) player.seekToNextMediaItem() else player.seekToPreviousMediaItem()
        }
        if (!skip(player, context, move)) move()
    }

    /** Next or previous by hand: with a short crossfade where one is possible. False: the caller just moves on. */
    private fun skip(player: ExoPlayer, context: Context, move: () -> Unit): Boolean {
        app = context
        // Pressed again during a fade: no waiting, straight on.
        if (phase == Phase.LOAD && byHand) { val first = go; stop(); first?.invoke(); return false }
        if (phase == Phase.MIX || phase == Phase.DIP) { stop(); return false }
        val s = sec(); val left = player.duration - player.currentPosition
        if (s == 0 || !canOverlap() || tailError || !player.playWhenReady || player.playbackState != Player.STATE_READY || left < 2000) return false
        stop()
        load(player, player.currentPosition + handLead.toLong(), minOf(if (s == AUTO) SKIP_FADE_MS else s * 1000L, SKIP_FADE_MS, left - 400), hand = true, move = move)
        return true
    }

    private fun load(p: ExoPlayer, place: Long, length: Long, hand: Boolean, early: Long = 0, move: () -> Unit) {
        val takeAt = max(0, place - early)
        val item = p.currentMediaItem ?: return
        val t = tail ?: Playback.tailPlayer(app).also { x -> tail = x; x.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { Log.w(TAG, "tail failed", error); fail() }
        }) }
        songId = item.mediaId; takeover = takeAt; pre = early; kind = track(p.nextMediaItemIndex)?.let { "${it.mime}-${it.sampleRate}" } ?: ""; lag = lagOf(kind); at = if (hand) takeAt else max(0, takeAt - lag.toLong() - SWAP_MS + 10); fadeMs = length.coerceAtLeast(GAPLESS_MS); byHand = hand; go = move; slip.set(0); slipped = 0.0; swapAt = 0; since = SystemClock.elapsedRealtime()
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
                    // Android needs about a second to tell the position exactly. Then the tail leaves out (or adds) just the
                    // missing milliseconds: silent as it is, nobody hears it.
                    if (now - since > 1000) {
                        gapSum += t.currentPosition - pos; gapN++
                        if (gapN >= 25) {
                            val gap = gapSum / gapN; learn(gap)
                            slipped = -gap.coerceIn(-180.0, 180.0); slip.set(slipped.roundToInt()); phase = Phase.READY
                            Log.i(TAG, "lined up: was ${gap.toInt()} ms off")
                        }
                    }
                }
                if (!byHand && pos >= at - 10) { if (t.isPlaying) swap(p, t, now) else { stop(); phase = Phase.DIP; fadeMs = (p.duration - pos).coerceAtLeast(300); dipEnd = p.duration } }
            }
            Phase.MIX -> {
                val t = tail ?: return stop()
                val on = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                if (t.playWhenReady != on) t.playWhenReady = on
                if (!heard) {
                    mixAt = now
                    if (!on) { movedAt = now; return apply(p) }
                    val new = p.currentPosition - newFrom; val sounds = p.isPlaying && new > 12; val old = t.currentPosition + slipped - takeover
                    if (now - movedAt < 2500 + pre && t.playbackState != Player.STATE_ENDED) { if (!sounds) return apply(p); if (new < pre && old < pre) return apply(p) }
                    heard = true
                    // How much the new song is behind (+) where it should be, seen from the old one.
                    val behind = old - new
                    Log.i(TAG, "next song at ${new - pre} ms, old at ${(old - pre).roundToInt()} ms from the change, ${now - movedAt} ms after go")
                    if (!byHand && sounds && behind in -700.0..700.0) took(lag + behind)
                }
                if (on) mixed += (now - mixAt).toFloat() * p.playbackParameters.speed / fadeMs
                mixAt = now
                fade = inGain(mixed); apply(p)
                if (mixed >= 1f || t.playbackState == Player.STATE_ENDED && mixed > 0.9f) { Log.i(TAG, "done"); stop() }
            }
            Phase.DIP -> {
                // One stream only: out, then (see onNewSong) in.
                if (dipIn) { if (p.isPlaying) mixed += (now - mixAt).toFloat() / fadeMs; mixAt = now; fade = inGain(mixed); if (mixed >= 1f) stop() }
                else {
                    val left = dipEnd - p.currentPosition; if (!allowed(p) && p.playWhenReady || left > fadeMs + 1500) return stop()
                    fade = if (fadeMs < 20) 1f else outGain(1f - left.toFloat() / fadeMs)
                    val move = go
                    if (move != null && left <= 15 && p.playWhenReady) {
                        go = null; Log.i(TAG, "auto: straight on, ${p.duration - p.currentPosition} ms before the end")
                        dipIn = true; mixed = if (fadeMs < 20) 1f else 0f; mixAt = now; fade = inGain(mixed); apply(p)
                        moving = true; try { move() } finally { moving = false }
                    }
                }
                apply(p)
            }
            Phase.IDLE -> {}
        }
    }
    private var dipIn = false
    /** One song at a time: where the old one ends, and how long the fades around that take in Auto. */
    private var dipEnd = 0L
    private const val DIP_MS = 1000L
    /** Gapless between points set by hand: so short that it is heard as a clean change, long enough not to click. */
    private const val GAPLESS_MS = 120L
    private const val PRE_MS = 400L

    /** The two copies of the song change places, then the player is free for the next one. */
    private fun swap(p: ExoPlayer, t: ExoPlayer, now: Long) {
        if (swapAt == 0L) { swapAt = now; tailBase = ReplayGain.gain() }
        val x = ((now - swapAt).toFloat() / SWAP_MS).coerceAtMost(1f); val base = Dvc.gain() * SleepTimer.fade()
        fade = 1f - x; apply(p); t.volume = (x * base * tailBase).coerceIn(0f, 1f)
        if (x >= 1f) take(p, t)
    }

    /** The tail takes the song over; the player goes on to the next one, silent at first. */
    private fun take(p: ExoPlayer, t: ExoPlayer) {
        val gap = (t.currentPosition - p.currentPosition + slipped).toInt(); if (byHand) learn(gap.toDouble())
        phase = Phase.MIX; mixed = 0f; mixAt = SystemClock.elapsedRealtime(); tailBase = ReplayGain.gain(); fade = 0f
        apply(p)
        Log.i(TAG, "${if (byHand) "skip" else "end"}: crossfade of $fadeMs ms, takeover $gap ms off")
        val move = go; go = null
        heard = false; movedAt = mixAt
        moving = true; try { move?.invoke() } finally { moving = false }
        newFrom = p.currentPosition
    }

    private fun stop() {
        main.removeCallbacks(loop); phase = Phase.IDLE; go = null; dipIn = false; swapAt = 0; mixed = 0f; fade = 1f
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
