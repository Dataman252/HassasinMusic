package com.hassasin.music

import kotlinx.coroutines.flow.distinctUntilChanged

import kotlinx.coroutines.flow.map

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class PlayState(
    val current: Track? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val usb: Boolean = false,
    /** Playing through the phone's own direct (exclusive) output. */
    val phoneDirect: Boolean = false,
    val usbPath: String = "",
    val untouched: Boolean = true,
    val dacPresent: Boolean = false,
    val dacAllowed: Boolean = false,
    val dacName: String = "",
    val dacRate: Int = 0,
    val dacBits: Int = 0,
    /** What the direct output writes: "phone" (exclusive MMAP), "android", "usb", or "". */
    val outKind: String = "",
    val outBits: Int = 0,
    val gaps: Long = 0,
)

@OptIn(UnstableApi::class)
private class MusicRenderersFactory(context: Context, /** For [Crossfade]'s second player: Android's mixer only. */ private val mixerOnly: Boolean = false) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        // Phone decoders first; bundled FFmpeg decoders for formats the phone cannot play (ALAC, APE, DSD...).
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        // Formats the phone's own decoder gets wrong go to the bundled FFmpeg decoder instead.
        setMediaCodecSelector { mime, secure, tunneling ->
            if (mime in Playback.softwareOnly) emptyList() else MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
        }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        // Phone / Battery saver: 16-bit with the app's effects. Hi-Res: 32-bit float for hi-res files.
        // Surround is mixed to stereo first, only while the effects engine needs it; then the app's resampler
        // (when switched on), then the engine.
        val engineTuned = SoundEngine(forUsb = false)
        val engineHires = SoundEngine(forUsb = false)
        // Takeover on the Phone output: ask for the "deep buffer" music output, where the phone's own speaker
        // processing runs (the Assistant channel would otherwise get the plain low-latency output, quieter).
        val trackProvider = object : androidx.media3.exoplayer.audio.DefaultAudioTrackProvider() {
            override fun customizeAudioTrackBuilder(b: android.media.AudioTrack.Builder): android.media.AudioTrack.Builder =
                if (Takeover.sideStream && android.os.Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(android.media.AudioTrack.PERFORMANCE_MODE_POWER_SAVING) else b
        }
        val tuned = DefaultAudioSink.Builder(context)
            .setAudioTrackProvider(trackProvider)
            .setAudioProcessors(arrayOf(StereoDownmix(engineTuned), AppResampler(context, floatSink = false, engine = engineTuned), engineTuned))
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
        val hires = DefaultAudioSink.Builder(context)
            .setAudioTrackProvider(trackProvider)
            .setAudioProcessors(arrayOf(StereoDownmix(engineHires), AppResampler(context, floatSink = true, engine = engineHires), engineHires))
            .setEnableFloatOutput(true)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
        val android = DualSink.create(tuned, hires)
        if (mixerOnly) return SlipSink(android)
        // Outermost: FLAC straight to the phone's audio chip in Battery saver (see FlacOffloadSink).
        // Chip FLAC (outermost): FLAC handed to Android's own player, which offloads it to the chip where it can.
        lateinit var usbSink: UsbAudioSink
        return ChipFlacSink(context, FlacOffloadSink(UsbAudioSink(context, android, SoundEngine(forUsb = true)) {
            val s = AppState.settings.value
            // During a call the DAC belongs to Android, so the call uses your earphones and the DAC's microphone.
            UsbOutputSettings(enabled = s.output == "usb" && !Playback.callActive && !Playback.labHold, phoneDirect = s.output == "direct" && !Playback.callActive, androidDirect = s.output == "hidirect" && !Playback.callActive, volumeDb = s.dacVolumeDb, maxDb = s.dacMaxDb)
        }.also { usbSink = it })) { usbSink.releaseDirect() }
    }
}

/** The one player for the whole app; the media service and the screens share it. */
@OptIn(UnstableApi::class)
object Playback {
    private const val TAG = "Playback"
    lateinit var player: ExoPlayer
        private set
    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())

    /**
     * Formats decoded by FFmpeg instead of the phone. ALAC from the start: the vivo's own ALAC decoder
     * fails on 24-bit files ("Baapu", Error 0x80000000). Others are added when a decoder fails.
     */
    val softwareOnly: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf("audio/alac"))

    /** True while the phone rings or a call (or voice/video call app) is active. */
    @Volatile var callActive = false
        private set
    /** The device test (Test my setup) has the DAC: the player leaves it alone meanwhile. */
    @Volatile var labHold = false
    private var normalSince = 0L

    private val _state = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = _state

    private var queue: List<Track> = emptyList()
    private val musicAttrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    /** Your queue, kept while Takeover plays (songs, index, position). */
    private var beforeTakeover: Triple<List<Track>, Int, Long>? = null
    private var effectsConfigured: Boolean? = null
    private var rebuildsForTrack = 0
    private var lastTrackId = -1L
    private var lastSave = 0L

    // .dff and .dsf are read by the app's own DSD reader; everything else by Media3's.
    val extractors = androidx.media3.extractor.ExtractorsFactory {
            // FLAC: the app's CheckedFlacExtractor (Media3's, plus a CRC-16 check of each frame) instead of Media3's,
            // which can cut a frame at audio bytes that look like a frame header and stall the song there.
            arrayOf<androidx.media3.extractor.Extractor>(DsdExtractor(), androidx.media3.extractor.flac.CheckedFlacExtractor()) +
                androidx.media3.extractor.DefaultExtractorsFactory().createExtractors().filter { it !is androidx.media3.extractor.flac.FlacExtractor }
        }

    fun init(context: Context) {
        if (::player.isInitialized) return
        appContext = context.applicationContext
        player = ExoPlayer.Builder(appContext, MusicRenderersFactory(appContext))
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(TakeoverAwareDataSourceFactory(appContext), extractors))
            // Takeover's live stream starts after 0.15 s instead of a second, so it lags the other app as little as possible.
            .setLoadControl(object : androidx.media3.exoplayer.DefaultLoadControl() {
                override fun shouldStartPlayback(parameters: androidx.media3.exoplayer.LoadControl.Parameters): Boolean =
                    (Takeover.active && parameters.bufferedDurationUs >= 150_000) || super.shouldStartPlayback(parameters)
            })
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && SleepTimer.onSongEnded()) return
                ReplayGain.onTrack(current())
                Crossfade.onNewSong(player, reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                rebuildsForTrack = 0
                // A play counts only after 30 s of listening (PlayCounter); a repeat starts afresh.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) PlayCounter.restart()
                if (!Takeover.active) {
                    current()?.let { AppState.findArtNow(it) }
                    AppState.fetchLyricsNow(listOfNotNull(current(), queue.getOrNull(player.nextMediaItemIndex)))
                }
                publish()
                saveResume()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { Viz.setPlaying(isPlaying); publish(); if (!isPlaying) saveResume() }
            override fun onPlaybackStateChanged(playbackState: Int) {
                // Takeover's stream has a length (about 3 hours): at its end it simply goes on.
                if (playbackState == Player.STATE_ENDED && Takeover.active) { player.seekTo(0, 0); player.play() }
                publish()
            }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { publish() }
            override fun onRepeatModeChanged(repeatMode: Int) { publish() }
            override fun onPlayerError(error: PlaybackException) {
                Reports.onPlayerError(appContext, error)
                Log.w(TAG, "player error", error)
                // The phone's decoder failed: decode this format with FFmpeg and try the same song again.
                val mime = (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat?.sampleMimeType
                val decoderError = error.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
                if (decoderError && mime != null && softwareOnly.add(mime)) {
                    Log.i(TAG, "decoder failed for $mime: switching it to FFmpeg and retrying")
                    val pos = player.currentPosition
                    val idx = player.currentMediaItemIndex
                    player.seekTo(idx, pos)
                    player.prepare()
                    player.play()
                    return
                }
                // Still failing: skip the file rather than stopping.
                if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.prepare(); player.play() }
            }
        })
        // Which decoder runs and what Android is sent, for the quality details.
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioInputFormatChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                AudioPathInfo.path.value = AudioPathInfo.path.value.copy(inputMime = format.sampleMimeType ?: "", decoder = if (format.sampleMimeType == androidx.media3.common.MimeTypes.AUDIO_RAW) "" else AudioPathInfo.path.value.decoder, updatedAt = System.currentTimeMillis())
            }
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                AudioPathInfo.path.value = AudioPathInfo.path.value.copy(decoder = decoderName, offload = false, updatedAt = System.currentTimeMillis())
            }
            override fun onAudioTrackInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
                AudioPathInfo.path.value = AudioPathInfo.path.value.copy(
                    trackEncoding = audioTrackConfig.encoding, trackRate = audioTrackConfig.sampleRate,
                    trackChannels = Integer.bitCount(audioTrackConfig.channelConfig), offload = audioTrackConfig.offload, updatedAt = System.currentTimeMillis(),
                )
            }
        })
        val s = AppState.settings.value
        applyOffload(s.output)
        player.shuffleModeEnabled = s.shuffle
        player.repeatMode = when (s.repeat) { 1 -> Player.REPEAT_MODE_ALL; 2 -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
        // Four times a second with the screen on; once a second with it off (battery).
        scope.launch { while (true) { tick(); SleepTimer.tick(); PlayCounter.tick(current()?.takeIf { !Takeover.isTakeover(it) }, player.isPlaying); stallCheck(); if (DacVolume.on() != dacVolumeShown || Dvc.on() != dvcShown) { dacVolumeShown = DacVolume.on(); dvcShown = Dvc.on(); Crossfade.apply(player); onDvcChanged() }; delay(if (Power.screenOn) 250 else 1000) } }
        scope.launch { while (true) { delay(1000); if (player.isPlaying) Reports.onPlaybackSecond(appContext) } }
        // Speed/pitch and ReplayGain follow their settings.
        scope.launch {
            AppState.settings.map { Triple(it.speed, it.keepPitch, it.replayGain to it.replayGainPreampDb) }.distinctUntilChanged().collect {
                Speed.apply(); ReplayGain.onTrack(current())
            }
        }
    }

    fun current(): Track? = queue.getOrNull(player.currentMediaItemIndex)

    private fun item(t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.id.toString())
        .setUri(t.uri)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
                .setAlbumArtist(t.albumArtist).setTrackNumber(t.trackNo).setIsPlayable(true).setIsBrowsable(false)
                .apply {
                    if (Takeover.isTakeover(t)) Takeover.artBytes?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                    else setArtworkUri(ArtProvider.uriFor(t.id))
                }.build(),
        )
        .build()

    /** Takeover started: your queue is kept, the live stream plays (without taking audio focus from the other app). */
    fun takeoverStart(t: Track) {
        if (beforeTakeover == null) beforeTakeover = Triple(queue, player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0))
        saveResume()
        queue = listOf(t)
        player.setAudioAttributes(takeoverAttrsNow(), false)
        player.setMediaItem(item(t))
        player.prepare()
        player.play()
        publish()
    }

    private fun takeoverAttrsNow() = if (Takeover.sideStream) AudioAttributes.Builder().setUsage(Takeover.sideUsage).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build() else musicAttrs

    /** Takeover's channel changed (alarm on the phone speaker, media elsewhere). */
    fun takeoverAttrs() {
        main.post { if (Takeover.active && isReady()) player.setAudioAttributes(takeoverAttrsNow(), false) }
    }

    /** The other app moved to another song: new title and cover, same stream. */
    fun takeoverUpdate(t: Track) {
        main.post {
            if (!Takeover.active || queue.size != 1 || !Takeover.isTakeover(queue[0])) return@post
            queue = listOf(t)
            runCatching { player.replaceMediaItem(0, item(t)) }
            publish()
        }
    }

    /** Takeover ended: back to your own queue, paused where it was (or nothing, when a new song list follows). */
    fun takeoverStop(restore: Boolean) {
        player.setAudioAttributes(musicAttrs, true)
        val b = beforeTakeover
        beforeTakeover = null
        // Paused: stop() alone keeps "play when ready", and the old song would start by itself.
        player.pause()
        player.stop()
        if (restore && b != null && b.first.isNotEmpty()) {
            queue = b.first
            player.setMediaItems(b.first.map(::item), b.second.coerceIn(0, b.first.lastIndex), b.third)
            player.prepare()
        } else {
            queue = emptyList()
            player.clearMediaItems()
        }
        publish()
    }

    fun playList(tracks: List<Track>, start: Int, shuffle: Boolean? = null) {
        if (tracks.isEmpty()) return
        if (Takeover.active) Takeover.stop(restore = false)
        queue = tracks
        shuffle?.let { setShuffle(it) }
        player.setMediaItems(tracks.map(::item), start.coerceIn(0, tracks.lastIndex), Cues.startOf(tracks[start.coerceIn(0, tracks.lastIndex)]))
        player.prepare()
        player.play()
        publish()
    }

    fun playNext(t: Track) {
        if (queue.isEmpty()) return playList(listOf(t), 0)
        val at = (player.currentMediaItemIndex + 1).coerceAtMost(queue.size)
        queue = queue.toMutableList().apply { add(at, t) }
        player.addMediaItem(at, item(t))
        publish()
    }

    fun addToQueue(t: Track) {
        if (queue.isEmpty()) return playList(listOf(t), 0)
        queue = queue + t
        player.addMediaItem(item(t))
        publish()
    }

    fun removeAt(i: Int) {
        if (i !in queue.indices || i == player.currentMediaItemIndex) return
        queue = queue.toMutableList().apply { removeAt(i) }
        player.removeMediaItem(i)
        publish()
    }

    /** A song was deleted from the phone: every copy of it leaves the queue (the current one moves on). */
    fun forget(id: Long) {
        val hits = queue.indices.filter { queue[it].id == id }
        if (hits.isEmpty()) return
        queue = queue.filterNot { it.id == id }
        hits.asReversed().forEach { player.removeMediaItem(it) }
        publish()
    }

    fun move(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices) return
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
        player.moveMediaItem(from, to)
        publish()
    }

    fun jumpTo(i: Int) { if (i in queue.indices) { player.seekTo(i, Cues.startOf(queue[i])); player.play() } }

    /** The sleep timer ran out: pause, and put the volume back for next time. */
    fun pauseForTimer() { main.post { player.pause(); Dvc.applyNow() } }

    fun toggle() {
        if (Takeover.active && Takeover.control("toggle")) return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.isPlaying) player.pause() else player.play()
    }

    /** A second player for the overlap in a crossfade: same decoders and effects, no audio focus of its own. */
    fun tailPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context, MusicRenderersFactory(context, mixerOnly = true))
        .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(TakeoverAwareDataSourceFactory(context), extractors))
        .setAudioAttributes(musicAttrs, false).setWakeMode(C.WAKE_MODE_LOCAL).build()

    fun next() { if (Takeover.active) { Takeover.control("next"); return }; if (player.hasNextMediaItem()) Crossfade.go(player, appContext, true) }

    /** The songs before and after this one, in the order they will play. */
    fun beside(): List<Track> = if (Takeover.active) emptyList() else listOf(player.nextMediaItemIndex, player.previousMediaItemIndex).mapNotNull { state.value.queue.getOrNull(it) }

    /** Back to the start of the track, or to the previous track in the first 3 seconds. */
    fun previous() { if (Takeover.active) { Takeover.control("previous"); return }; val from = Cues.startOf(current()); if (player.currentPosition > from + 3000 || !player.hasPreviousMediaItem()) player.seekTo(from) else Crossfade.go(player, appContext, false) }

    /** [byHand]: somebody wants to hear this place; not while the words are being timed. */
    fun seekTo(ms: Long, byHand: Boolean = true) { if (byHand && !Takeover.active) Replays.moved(current(), player.currentPosition / 1000.0, ms / 1000.0); if (Takeover.active) { Takeover.seek(ms); main.postDelayed({ publish() }, 150); return }; player.seekTo(ms); if (!player.isPlaying) saveResume() }

    /** The other app changed state during Takeover (played, paused, seeked): show it now. */
    fun takeoverTick() { main.post { if (Takeover.active) publish() } }

    fun isReady() = ::player.isInitialized
    fun main(block: () -> Unit) { main.post(block) }

    @Volatile private var playingBeforeHandBack = false

    /**
     * The app is about to hand the DAC back to Android with a USB reset, which looks like an unplug: the player
     * must not pause for it ("audio becoming noisy"). Called from the audio thread, just before the reset.
     */
    fun dacHandBackStarting() {
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post {
            playingBeforeHandBack = player.playWhenReady
            player.setHandleAudioBecomingNoisy(false)
            latch.countDown()
        }
        latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /**
     * Android has the DAC again: keep playing if the song was playing (whatever was done with Android's "which app
     * should use this USB device" question), and pause for real unplugs again a little later.
     */
    fun dacHandBackDone() {
        val resume = Runnable { if (playingBeforeHandBack && !player.playWhenReady) { Log.i(TAG, "playing on after the DAC hand-back"); player.play() } }
        main.post(resume)
        main.postDelayed(resume, 2500)
        main.postDelayed({ playingBeforeHandBack = false; player.setHandleAudioBecomingNoisy(true) }, 5000)
    }

    private var stallPos = -1L
    private var stallSince = 0L
    private var stallFixes = 0

    /**
     * Playback that says it is playing but whose position stopped moving (seen with Bluetooth): after 2 s the
     * player seeks to where it is, which restarts the output, exactly what fixes it by hand. Also when it sits in
     * buffering for 8 s. Each time is logged with the output in use, and reported if reports are on.
     */
    private fun stallCheck() {
        if (!::player.isInitialized || !player.playWhenReady || player.mediaItemCount == 0) { stallSince = 0; stallPos = -1; return }
        val state = player.playbackState
        if (state != Player.STATE_READY && state != Player.STATE_BUFFERING) { stallSince = 0; stallPos = -1; return }
        val pos = player.currentPosition
        val now = android.os.SystemClock.elapsedRealtime()
        if (pos != stallPos) { stallPos = pos; stallSince = now; return }
        // Right after an output switch (direct ↔ mixer can leave the speaker on the old one) a stall is caught sooner.
        val justSwitched = now - outputSwitchedAt < 8000
        val limit = if (state == Player.STATE_BUFFERING) 8000 else if (justSwitched) 1000 else 2000
        if (stallSince == 0L || now - stallSince < limit) return
        stallSince = now
        stallFixes++
        val where = "${if (state == Player.STATE_BUFFERING) "buffering" else "playing"} at ${pos / 1000} s of a ${current()?.formatLabel} song, output ${AppState.settings.value.output}${if (UsbLive.active) " / ${UsbLive.kind}" else ""}, device ${AudioPathInfo.deviceShort(appContext)}"
        Log.w(TAG, "stuck $where: restarting the output (fix $stallFixes)")
        Reports.onPlayerError(appContext, IllegalStateException("Playback stuck, $where"))
        // Pause and play again: the output re-routes (what fixes it by hand). Every third time, rebuild the output.
        if (stallFixes % 3 == 0) rebuildAudio("stuck again") else { player.pause(); main.postDelayed({ if (player.playWhenReady.not()) player.play() }, 150) }
    }
    /** Told when the app volume (DVC) changes, so the media session can show it. */
    @Volatile var dvcListener: (() -> Unit)? = null
    fun onDvcChanged() { main.post { dvcListener?.invoke() } }

    /** The exact playing position right now (the state's position is updated a few times a second). */
    fun positionNow(): Long = (if (Takeover.active) Takeover.remotePosition() else null) ?: player.currentPosition

    fun setShuffle(on: Boolean) {
        player.shuffleModeEnabled = on
        AppState.update { it.copy(shuffle = on) }
    }

    fun cycleRepeat() {
        val next = (AppState.settings.value.repeat + 1) % 3
        player.repeatMode = when (next) { 1 -> Player.REPEAT_MODE_ALL; 2 -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
        AppState.update { it.copy(repeat = next) }
    }

    /** DAC volume in dB (USB Direct). Capped by the maximum set for the earphones. */
    fun setDacVolume(db: Double) {
        val s = AppState.settings.value
        val v = db.coerceIn(-74.0, s.dacMaxDb).let { Math.round(it * 2) / 2.0 }
        AppState.update { it.copy(dacVolumeDb = v) }
        UsbLive.session?.setVolumeDb(v)
        onDvcChanged() // the session's volume (keys, slider, lock screen) follows
    }

    /** Whether the session last told Android the DAC's volume is the player's (to tell it again when that changes). */
    private var dacVolumeShown = false
    /** The same for the app's volume (it turns on by itself on the phone's direct outputs). */
    private var dvcShown = false

    /**
     * Sets the audio up again at the same spot: after the DAC is plugged in or out, the output
     * setting changes, or an effect is switched on/off (which adds or removes the sound engine).
     */
    /** Turns the phone's offload (hardware decoding) on or off for the chosen output. */
    private fun applyOffload(mode: String) {
        val prefs = androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (mode == "offload") androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                else androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
            )
            .setIsGaplessSupportRequired(false)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setAudioOffloadPreferences(prefs).build()
    }

    /** The user picked another output: set it up and restart the sound at the same spot. */
    /** When the output was last changed (for the stall check). */
    @Volatile var outputSwitchedAt = 0L

    fun setOutput(mode: String) {
        outputSwitchedAt = android.os.SystemClock.elapsedRealtime()
        // Each output keeps its own app volume: the phone's outputs differ in loudness (its speaker processing runs
        // on the mixer path only), so the level set on one is wrong on the other. Back on an output = its old level.
        val prev = AppState.settings.value.output
        AppState.update {
            if (prev == mode) it.copy(output = mode)
            else {
                val map = it.volByOutput + (prev to it.dvcStep)
                it.copy(output = mode, volByOutput = map, dvcStep = map[mode] ?: it.dvcStep)
            }
        }
        if (prev != mode) Dvc.applyNow()
        // The USB DAC chosen but the app may not use it yet: Android asks now (no re-plugging needed).
        if (mode == "usb" && ::appContext.isInitialized) UsbAccess.ask(appContext)
        if (!::player.isInitialized) return
        applyOffload(mode)
        if (mode == "usb") onDacMaybeChanged() else rebuildAudio("output: $mode")
    }

    /** Same as [rebuildAudio], from the audio thread (posted to the main thread). */
    fun rebuildAudioLater(why: String) { main.post { rebuildAudio(why) } }

    fun rebuildAudio(why: String) {
        if (!::player.isInitialized || player.mediaItemCount == 0) return
        Log.i(TAG, "rebuilding audio: $why")
        val pos = player.currentPosition
        val idx = player.currentMediaItemIndex
        val play = player.playWhenReady
        player.stop()
        player.seekTo(idx, pos)
        player.prepare()
        player.playWhenReady = play
    }

    /** Called when a USB device may have appeared or gained access. */
    fun onDacMaybeChanged() { main.postDelayed({ checkDac(force = true) }, 600) }

    private fun checkDac(force: Boolean = false) {
        if (!::player.isInitialized || player.mediaItemCount == 0) return
        val s = AppState.settings.value
        val usbm = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val dac = UsbDacProbe.findDac(usbm)
        val allowed = dac != null && usbm.hasPermission(dac)
        val wantUsb = s.output == "usb" && allowed && !callActive && !labHold
        val ready = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING
        if (!ready) return
        when {
            UsbLive.lost && UsbLive.active -> { UsbLive.lost = false; rebuildAudio("direct output stopped (unplugged or rerouted)") }
            wantUsb && !(UsbLive.active && UsbLive.kind == "usb") && (force || rebuildsForTrack < 2) -> { rebuildsForTrack++; rebuildAudio("DAC available") }
            !wantUsb && UsbLive.active && UsbLive.kind == "usb" -> rebuildAudio("direct output off")
            UsbLive.active && UsbLive.kind == "phone" && (s.output != "direct" || callActive || wantUsb) -> rebuildAudio("phone direct off")
            !wantUsb && s.output == "direct" && !callActive && !UsbLive.active && (force || rebuildsForTrack < 2) -> { rebuildsForTrack++; rebuildAudio("phone direct") }
            UsbLive.active && UsbLive.kind == "android" && (s.output != "hidirect" || callActive || wantUsb) -> rebuildAudio("hi-res direct off")
            !wantUsb && s.output == "hidirect" && !callActive && !UsbLive.active && (force || rebuildsForTrack < 2) -> { rebuildsForTrack++; rebuildAudio("hi-res direct") }
        }
    }

    private var tickCount = 0

    /**
     * A ringing phone or a call: hand the DAC back to Android at once (the app's hold on the DAC would
     * keep the call off your earphones and its microphone). Take it back a little after the call ends.
     */
    private fun watchCalls() {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val inCall = am.mode == android.media.AudioManager.MODE_RINGTONE || am.mode == android.media.AudioManager.MODE_IN_CALL ||
            am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION || (android.os.Build.VERSION.SDK_INT >= 30 && am.mode == android.media.AudioManager.MODE_CALL_SCREENING)
        val now = System.currentTimeMillis()
        if (inCall && !callActive) {
            callActive = true
            Log.i(TAG, "call: handing the DAC back to Android")
            if (UsbLive.session != null || UsbLive.active) {
                if (player.mediaItemCount > 0) rebuildAudio("call started")
            }
        } else if (!inCall && callActive) {
            if (normalSince == 0L) normalSince = now
            if (now - normalSince > 1500) {
                callActive = false; normalSince = 0L
                Log.i(TAG, "call ended: taking the DAC back")
                onDacMaybeChanged()
            }
        } else if (inCall) normalSince = 0L
    }

    private var lastBoostRebuild = 0L

    private fun tick() {
        if (!::player.isInitialized) return
        tickCount++
        Crossfade.tick(player, appContext)
        watchCalls()
        if (tickCount % 4 == 0) checkDac()
        // An effect switched on or off: the engine has to be added to or taken out of the chain.
        val effects = Eq.anyEffect(SoundState.settings, UsbLive.active)
        if (effectsConfigured != null && effectsConfigured != effects && player.mediaItemCount > 0) {
            effectsConfigured = effects
            rebuildAudio("effects ${if (effects) "on" else "off"}")
        } else effectsConfigured = effects
        VolumeRestore.tick(appContext)
        // Volume Boost on Android's mixer needs the sound engine in the chain: add it when Boost starts.
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        Dvc.mediaMax = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val mediaNow = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC); Dvc.checkFine(mediaNow)
        Dvc.mediaAtMax = mediaNow >= Dvc.mediaMax
        // Media volume lowered (keys, slider): Boost off, so it does not come back by surprise at the top.
        if (!Dvc.mediaAtMax && AppState.settings.value.phoneBoost > 0) Dvc.setPhoneBoost(0)
        if (Dvc.mixerBoostDb() > 0 && !SoundEngine.mixerActive && player.mediaItemCount > 0 && player.playbackState == Player.STATE_READY &&
            System.currentTimeMillis() - lastBoostRebuild > 3000) {
            lastBoostRebuild = System.currentTimeMillis()
            rebuildAudio("volume boost")
        }
        publish()
        if (player.isPlaying && System.currentTimeMillis() - lastSave > 10_000) saveResume()
    }

    private fun publish() {
        val t = current()
        val usbm = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val dac = UsbDacProbe.findDac(usbm)
        val sess = UsbLive.session
        _state.value = PlayState(
            current = t,
            // Takeover: the other app's song (its time, length and play state), not the live stream's.
            playing = (if (Takeover.active) Takeover.remotePlaying() else null) ?: player.isPlaying,
            positionMs = (if (Takeover.active) Takeover.remotePosition() else null) ?: player.currentPosition.coerceAtLeast(0),
            durationMs = (if (Takeover.active) Takeover.remoteDuration() else null) ?: player.duration.takeIf { it > 0 } ?: (t?.durationMs ?: 0),
            queue = queue,
            index = player.currentMediaItemIndex,
            shuffle = player.shuffleModeEnabled,
            repeat = AppState.settings.value.repeat,
            usb = UsbLive.active && UsbLive.kind == "usb",
            phoneDirect = UsbLive.active && (UsbLive.kind == "phone" || UsbLive.kind == "android"),
            usbPath = UsbLive.path,
            untouched = UsbLive.untouched,
            dacPresent = dac != null,
            dacAllowed = dac != null && usbm.hasPermission(dac),
            dacName = dac?.productName ?: "",
            dacRate = (sess as? PhoneDirectSession)?.hwRate ?: sess?.outRate ?: 0,
            dacBits = UsbLive.fileBits,
            outKind = if (UsbLive.active) UsbLive.kind else "",
            outBits = sess?.outBits ?: 0,
            gaps = sess?.underruns() ?: 0,
        )
        if (t != null && t.id != lastTrackId) { lastTrackId = t.id }
    }

    private fun saveResume() {
        lastSave = System.currentTimeMillis()
        if (queue.isEmpty() || Takeover.active) return
        val r = Resume(queue.map { it.id }, player.currentMediaItemIndex, player.currentPosition)
        scope.launch(Dispatchers.IO) { runCatching { Store.save("resume.json", r) } }
    }

    /** Puts the last queue back (paused) after the app restarts. */
    fun restore(tracks: List<Track>) {
        if (queue.isNotEmpty()) return
        val r = Store.load("resume.json", Resume())
        if (r.queue.isEmpty()) return
        val byId = tracks.associateBy { it.id }
        val list = r.queue.mapNotNull { byId[it] }
        if (list.isEmpty()) return
        queue = list
        player.setMediaItems(list.map(::item), r.index.coerceIn(0, list.lastIndex), r.positionMs)
        player.prepare()
        publish()
    }
}
