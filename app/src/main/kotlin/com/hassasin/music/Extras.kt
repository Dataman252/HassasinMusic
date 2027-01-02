package com.hassasin.music

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.PlaybackParameters
import kotlin.math.pow

/**
 * ReplayGain: songs (or whole albums) play at the same loudness, from the gain written in their tags.
 * Only turns songs down (the player's volume cannot go above full), and never past the song's peak.
 */
object ReplayGain {
    private val cache = HashMap<Long, Tags.Gain?>()
    @Volatile private var current = 1f

    fun gain(): Float = current

    /** Works out the gain for the song that just started (tags read off the main thread). */
    fun onTrack(t: Track?) {
        val s = AppState.settings.value
        if (t == null || s.replayGain == "off") { current = 1f; return }
        Thread {
            val g = synchronized(cache) { cache.getOrPut(t.id) { Tags.replayGain(t.path) } }
            val db = when (s.replayGain) { "album" -> g?.album ?: g?.track; else -> g?.track ?: g?.album }
            val peak = when (s.replayGain) { "album" -> g?.albumPeak ?: g?.trackPeak; else -> g?.trackPeak ?: g?.albumPeak }
            current = if (db == null) 10.0.pow(s.replayGainMissingDb / 20.0).toFloat().coerceAtMost(1f)
            else {
                var lin = 10.0.pow((db + s.replayGainPreampDb) / 20.0)
                if (peak != null && peak > 0) lin = minOf(lin, 1.0 / peak)
                lin.toFloat().coerceIn(0f, 1f)
            }
            Log.i("ReplayGain", "${t.title}: ${db ?: "none"} dB → ×${"%.2f".format(current)}")
            Dvc.applyNow()
        }.start()
    }

    fun describe(t: Track?): String = if (AppState.settings.value.replayGain == "off" || t == null) "" else "%.1f dB".format(20 * kotlin.math.log10(current.coerceAtLeast(1e-4f)))
}

/** Speed and pitch (Android output only: the direct outputs always play at 1×). */
object Speed {
    val CHOICES = listOf(0.5f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 2f)

    fun apply() {
        if (!Playback.isReady()) return
        val s = AppState.settings.value
        val sp = s.speed.coerceIn(0.25f, 3f)
        Playback.main { Playback.player.playbackParameters = PlaybackParameters(sp, if (s.keepPitch) 1f else sp) }
    }
}

/** Sleep timer: stops the music after a set time or at the end of the current song, fading out over the last 10 s. */
object SleepTimer {
    @Volatile var endsAt = 0L
        private set
    @Volatile var endOfSong = false
        private set
    private const val FADE_MS = 10_000L

    fun set(minutes: Int) { endOfSong = false; endsAt = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L }
    fun setEndOfSong() { endsAt = 0L; endOfSong = true }
    fun cancel() { endsAt = 0L; endOfSong = false; Dvc.applyNow() }
    fun active() = endsAt > 0 || endOfSong

    fun label(): String = when {
        endOfSong -> "End of song"
        endsAt > 0 -> "${((endsAt - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(1)} min left"
        else -> "Off"
    }

    /** Volume factor for the fade-out, 1 when not ending. */
    fun fade(): Float {
        if (endsAt <= 0) return 1f
        val left = endsAt - System.currentTimeMillis()
        return if (left >= FADE_MS) 1f else (left.coerceAtLeast(0).toFloat() / FADE_MS).let { it * it }
    }

    /** Called by the player loop. */
    fun tick() {
        if (endsAt > 0 && System.currentTimeMillis() >= endsAt) { endsAt = 0L; Playback.pauseForTimer() }
    }

    /** The song changed: with "end of song", stop now. */
    fun onSongEnded(): Boolean {
        if (!endOfSong) return false
        endOfSong = false
        Playback.pauseForTimer()
        return true
    }
}

/**
 * Resume when headphones come back: if music stopped because wired, USB or Bluetooth headphones were
 * unplugged or disconnected, it starts again when headphones are connected within 30 minutes.
 */
object AutoResume {
    private val outputs = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
    )
    private var pausedByUnplugAt = 0L

    fun register(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.isSink && it.type in outputs } && Playback.isReady() && Playback.player.isPlaying) pausedByUnplugAt = System.currentTimeMillis()
            }

            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (!AppState.settings.value.autoResume) return
                if (added.none { it.isSink && it.type in outputs }) return
                if (pausedByUnplugAt > 0 && System.currentTimeMillis() - pausedByUnplugAt < 30 * 60_000L && Playback.isReady() && !Playback.player.isPlaying) {
                    pausedByUnplugAt = 0
                    // Give Bluetooth a moment to take the audio route.
                    Handler(Looper.getMainLooper()).postDelayed({ Playback.player.play() }, 1500)
                }
            }
        }, Handler(Looper.getMainLooper()))
    }
}

/** What changed in each version, shown once after an update and in Credits. */
object Changelog {
    /** True while the What's new card is on screen. */
    @Volatile var showing = false
    val NOTES: List<Pair<String, List<String>>> = listOf(
        "0.32.0" to listOf(
            "Soft look: dark rubber. Fine grain, rolled edges and deep shadows, and buttons that give way under your finger",
            "Soft look: scratch the record. Turn its outer part with a finger to scratch or to find a place, let go and the music goes on. Swipes from the middle still change the song",
            "Make Soft your own (Settings › Look › Soft): Rubber or the Classic finish from before, eight colours or your own, grain, depth, record edge, and your accent in place of indigo",
            "The record no longer jumps when a song changes or when it flies to the library, and covers leave at the edge of the screen",
        ),
        "0.31.0" to listOf(
            "New movement: pages follow your finger. Drag Now playing up for the library, or the small player up to open it. Hold it half way, change your mind, and it goes back",
            "The cover and the title fly between Now playing and the song's own row in the list",
            "Changing songs: cover, title and artist turn as one page, with the next song beside it. New style 3D turn in Settings (the older styles are still there)",
            "The library opens and closes in depth, folders too. Swipe right inside an album, artist or playlist to go back",
            "The waveform sinks and grows again for each new song",
            "Lists scroll to the song that is playing, and are no longer redrawn every second while music plays",
            "Settings put in order: Volume has the two-finger twist, every phone volume and each app's level. Lyrics & covers has everything that finds or fixes covers. The lock screen is with Look & feel",
            "Library tabs start with Albums, Artists, Playlists and Folders (your own order stays as it is)",
        ),
        "0.30.1" to listOf(
            "Small player: Previous and Next buttons, and a seek bar you can tap or drag. While you drag it shows the time you are pointing at",
            "A seek while the song is paused is now remembered when the app is opened again",
        ),
        "0.30.0" to listOf(
            "Fixed: after some hours the app could come back with its default settings. Settings are now saved safely, with a second copy to fall back on",
            "New movement: the cover flies from the small player into Now playing and from an album to its page, pages slide all the way, and buttons give under the finger",
            "Fixed: the cover on Now playing could be soft after a visit to the library (it used the list's small copy)",
            "Small player: swipe up to open it, sideways for the next or previous song",
            "Smoother: the app uses your screen's full refresh rate, and Android prepares its code ahead of time",
            "New: Auto crossfade (Settings › Playback › Crossfade). The app listens ahead, leaves a song before it gets quiet and starts the next one where its music is there, so there is no silence and no low part in between",
            "Auto chooses the place and the length for each pair of songs, and shows what it will do next",
            "With Auto on, Next starts the new song at its music too",
            "New button on Now playing: Start and end. Set where a song begins and where it goes on to the next, gapless or with a fade. Your points come before Auto and work with crossfade off too",
            "Crossfade: the change between two songs is lined up more exactly, and the old song waits until the next one really sounds. Gapless has no hole any more",
            "On the beat: with points of your own the change moves by up to one beat, so the next song comes in on its beat and the rhythm goes on",
            "Volume knob: turn slowly for Precise, half a percent at a time, also between the phone's own 15 steps",
            "Volume: the number and the words around it tremble and glow more the louder it gets, and burst when you go past 100 %",
        ),
        "0.29.0" to listOf(
            "Crossfade is now a real one: the end of a song and the start of the next play together. Before, the first only faded to silence and then the next came in",
            "Next and Previous crossfade too, in up to 3 seconds. Pressing again skips at once",
            "Songs of one album crossfade as well; switch on Keep albums gapless if you prefer the old way (Settings › Playback)",
            "Wheel look: Crossfade is in the Wheel's own Settings",
            "Fixed: the sound setup for a DAC or wired headphones switched your crossfade off for good",
        ),
        "0.28.2" to listOf(
            "Wheel look: a new Flat surface, one plain colour without brushing or reflections. It takes the place of Polished",
        ),
        "0.28.1" to listOf(
            "Wheel look: next and previous turn the cover away and swing the other one in, like flipping through Covers",
            "Fixed: surround songs (5.1, 7.1) went silent when the volume went above 100%, or with the equalizer or an effect on",
            "Now playing shows whether a song is mono, stereo, 5.1 or 7.1; its details say who mixes surround down to your speakers",
            "New library tabs: Stereo and Surround. Surround can show one layout at a time",
        ),
        "0.28.0" to listOf(
            "Wheel look: real depth. The screen, the wheel, the middle button, the cover and the chosen row stand out of the metal or sink into it, lit from the top left",
            "Prefer it plain? Choose the Flat style to keep the wheel as it was",
            "Make your own metals: pick a colour for the body, the wheel and the middle (Settings › Look, tap +). Keep up to eight",
            "Five new metals: Rose gold, Copper, Emerald, Violet and Onyx",
            "Choose the surface (brushed, satin or polished) and how strong the depth is",
        ),
        "0.27.1" to listOf(
            "Wheel look: the album art on Now playing is much bigger, and so are the pictures in Covers",
        ),
        "0.27.0" to listOf(
            "New look: Wheel (Settings › Look). The player becomes a metal pocket player, worked with one thumb",
            "Turn the wheel to move through playlists, artists, albums, songs, genres and folders. In long lists a quick turn jumps letter by letter",
            "On Now playing the wheel is the volume. Press the middle to move in the song, shuffle, give stars or read the lyrics",
            "Hold the middle for more choices, hold MENU for the first menu, hold the arrows to run through the song, hold play to play the whole album or list",
            "Covers: flip through your albums with the wheel",
            "Five metals, a dark or light screen, wheel speed and click sound are in Settings › Look",
            "Fixed: with the app's resampler on, the next MP3 or AAC song could stay silent and playback stuck after a song ended",
            "The clock and battery at the top stay readable when the phone uses its light theme",
        ),
        "0.26.0" to listOf(
            "New DJ mode: tap DJ under the three dots on the player, or Settings › DJ mode",
            "Automix picks songs that fit by tempo, key and energy and mixes them on the beat. Good moments to mix shows every place the next song can come in, and Word play changes songs on a word both sing",
            "Decks: two turntables on their side, with a seek ring around the record, cues, loops, EQ, effects, sync and pads",
            "Remix: one song in 20 genres, or a Journey through several. It starts only when you tap it",
            "Studio in four steps: 1 Vocals (clean them, add plugins such as Autotune), 2 Pieces (keep the lines you want), 3 Beat (tap your own, use the grid or take inspiration), 4 Arrange (place the pieces on the bars, trim, copy, loop)",
            "Fill plays another song's voice or music in the gaps. Pads hold your own clips, beats in the song's tempo and key, and sounds",
            "The first use of some DJ features downloads a model once: voice finder 40 MB, vocal cleaner 174 MB, word listener. Songs are worked on inside the phone and never uploaded",
            "Auto tab: naux.party inside the app",
            "App updates: go back to any version from 0.20.0 on",
        ),
        "0.25.10" to listOf(
            "Takeover channel volume on the player: open the channel chooser and the volume of the channel playing now is at the top (Media, Alarm or Ringtone). Alarm and Ringtone stay at the level you set instead of jumping back to full",
            "The channel playing now is lit in the chooser with PLAYING NOW; the tick shows your choice",
            "The chooser scrolls, so the Takeover bar stays in view",
        ),
        "0.25.9" to listOf(
            "Takeover silences the other app with the phone's own per-app volume (vivo App-specific volume): its slider goes to 0 and Hassasin plays as normal music, full loudness, with the phone's tuning. Needs App-specific volume and the new Volume helper turned on once; the slider is put back when you stop",
            "Takeover channel on the player: the bar shows which channel plays (Per-app volume, Alarm, Ringtone, Assistant or Media volume, with a status dot). Tap it to pick another, even mid-song. Stop is its own button now",
            "Takeover falls back by itself: per-app volume, then alarm, ringtone, assistant (headphones), media volume. If one stops working mid-song, the next takes over",
            "New Settings › Takeover: setup checklist, method, the order Auto tries, Test the methods (each way tried for real) and Put other apps' volume back",
            "Scan all channels: every sound channel on the phone, even silent ones, with its volume, loudness in dB now and at full, where it plays, the mixer rate and whether a direct output is offered",
            "New Settings › Volume mixer: every phone volume on one page (media, alarm, ringtone, notification, call, system, dial tones, accessibility, assistant), ring mode, and a slider for each app that is playing (per-app volume phones)",
            "If an app was paused when Takeover stopped, its slider goes back the next time you press a volume key while it plays",
        ),
        "0.25.8" to listOf(
            "Takeover fix: the volume keys could lower Hassasin's own Takeover channel (alarm / assistant) to 0, leaving it silent. They now only ever lower the media volume",
            "Takeover on the phone speaker plays on the alarm channel at full (set by the app, and put back to your level when Takeover stops). With headphones it uses the Assistant volume, and says so if that is turned down",
            "Takeover does the volumes by itself: lowers the media volume until the other app is silent, and when you stop it, puts the media and Assistant volumes back where they were (a step every few seconds on phones that slow this down; finishes even after the app restarts)",
        ),
        "0.25.7" to listOf(
            "Each output remembers its own app volume: switch to Hi-Res Direct and back to Phone and each returns to the level you left it at (the outputs differ in loudness, so one level never fits both)",
            "Takeover's quality strip shows what really plays: LOSSY for apps that never stream lossless (YouTube...), the app's usual format, and what Hassasin receives (Android's mix, 48 kHz, 32-bit float). It no longer says \"Lossless WAV\". Tap it for the details",
        ),
        "0.25.6" to listOf(
            "Takeover lowers the media volume by itself, step by step, until the other app is silent (on phones that slow down an app's volume changes it takes a little while)",
            "Takeover: while the other app can still be heard, the volume keys lower the media volume (instant silence); after that they move Hassasin's volume again",
            "Takeover on the Phone output: as loud as the other app was. It plays through the phone's music output (with the phone's speaker processing) on the louder of the Alarm or Assistant volume, and says so if that volume is turned down. Works with headphones too (Assistant channel)",
        ),
        "0.25.5" to listOf(
            "Volume Boost on the Phone output too: turn the volume knob past 100% (up to +12 dB). The app's sound engine adds the gain and its limiter keeps it from clipping; the knob glows red while boosting",
            "With Android's volume: Boost starts above the maximum media volume (knob only; lowering the media volume turns Boost off). With the app volume: same 36 steps as Hi-Res Direct",
        ),
        "0.25.4" to listOf(
            "Takeover: the other app's cover now shows on the Flow player too, with the Takeover bar above the song name",
            "Takeover: the seek bar waveform draws itself from the sound as the song plays",
            "Takeover: video titles cleaned up (\"Artist - Song (Official Video)\" shows as the song) and the app's real name instead of its package id",
            "Takeover on the Phone output through the speaker: Hassasin plays on the alarm channel so the media volume can silence the other app (no more double sound). The alarm volume is never changed by the app; the media volume goes back when Takeover stops",
            "Takeover: the Silence button opens Sound settings, where Media can be slid to 0 (the volume panel has no Media slider on some phones)",
        ),
        "0.25.3" to listOf(
            "Takeover: the seek bar shows the other app's song (time, length, playing or paused), and seeking moves that song",
            "Takeover: covers from YouTube and apps that only give a link or put the picture in their notification",
            "Takeover keeps lowering the media volume step by step while the other app can still be heard by itself (some phones take only a few steps at a time)",
        ),
        "0.25.2" to listOf(
            "The app always opens on Now playing. With nothing to play (or no songs found) it shows Library and Settings buttons, so Settings is always reachable",
        ),
        "0.25.1" to listOf(
            "Takeover: when the other app can still be heard by itself (some phones refuse to lower media volume for an app), the player says so and its Silence button opens Android's volume panel to slide Media to 0",
            "Takeover: the player offers notification access when it is missing; once allowed, the song, cover and buttons appear without starting Takeover again",
            "Takeover lowers the media volume step by step, which more phones accept",
        ),
        "0.25.0" to listOf(
            "New: Takeover (Output › Takeover). YouTube, YouTube Music and other apps play through Hassasin: its output (Hi-Res Direct, USB DAC), sound settings and volume knob. Your own queue comes back when you stop. Allow notification access to see the song and cover and to control the other app from Hassasin",
            "Takeover has its own button on the player, next to Lyrics, Sound and Queue: one tap turns it on or off",
            "New: Volume Boost on Hi-Res Direct. The volume goes past 100%, up to 120% (+12 dB), and a limiter turns down only the loudest peaks so it never clips. The knob glows red while boosting. At 100% and below the sound is untouched",
            "The volume knob on Hi-Res Direct answers within about 0.15 s (it waited for half a second of queued sound before)",
            "Fixed: in 0.24.1 Hi-Res Direct could stay silent and pause again and again on some phones",
        ),
        "0.24.1" to listOf(
            "Pinch is smooth now: the list follows your fingers exactly, frame by frame, and after you let go it glides slowly and evenly to the new size (or back)",
            "Your place in the list stays put when the size changes",
            "Fixed: on Hi-Res Direct the volume knob and volume keys did little or nothing on some phones (music still playing at 0). The app now sets the volume itself on the phone's direct outputs: 0 is silent and every step counts. At full volume the sound is still untouched",
        ),
        "0.24.0" to listOf(
            "Pinch to resize now works like Poweramp: one size per pinch, through 11 sizes for songs. Two columns of titles, titles only, roomy titles, title + artist, small, medium and large covers, then grids of 4, 3, 2 and 1 across. Albums and Artists get the same sizes without the two columns",
            "The list changes shape under your fingers while you pinch: every cover and title travels to its new place. Let go past a third of the way and it glides on to the new size; let go earlier and it glides back. You feel a click where letting go keeps the new size",
            "Medium cover is the new default size for songs. Song rows show time, format and plays",
            "The − / + steps in Settings › Library and Smaller / Bigger in the Sort menu walk the same sizes, with the same animation",
            "Fixed: lifting your fingers after a pinch could play the song under them",
        ),
        "0.23.0" to listOf(
            "Your own accent colour: Settings › Look › Accent › Custom. A colour wheel, brightness, quick swatches with your recent colours, a hex code, or From cover to take the playing song's colour. Text shades are worked out so they stay readable",
            "Pinch the library to resize it: two fingers apart for bigger, together for smaller. Songs snap between Compact, Normal and Large; Albums and Artists show 1 to 4 covers across. Each list keeps its own size",
            "The same sizes without pinching: Size in the Sort menu, and Library sizes in Settings › Library",
            "Fixed: changing the look or accent could bring up the coffee card again",
        ),
        "0.22.0" to listOf(
            "New look: the Hassasin dragon. A new app icon (silver dragon around a purple sound wave), with a one-colour version for Android 13+ themed icons",
            "Launch screen: the dragon and the HASSASIN MUSIC name on black while the app opens",
            "New in Settings › Look: Accent. Amber stays the default; switch to Purple to match the dragon logo (Glow and Flow; Soft keeps its indigo)",
        ),
        "0.21.1" to listOf(
            "USB DAC fix: on DACs that also offer native DSD (iBasso DC04 Ultra and others), USB Direct could pick the DAC's DSD mode and send PCM into it, which played as loud noise or no music. The app now reads each mode's format and only ever uses PCM modes",
        ),
        "0.21.0" to listOf(
            "Haptics has its own place in Settings: touch strength and Beat vibration, no longer hidden inside Look",
            "Bass you can feel (Settings › Haptics): a steady rumble that follows the bass line, in time with what you hear, with its own intensity and the Bluetooth sync. Use it or Beat vibration, one at a time",
            "Settings regrouped: Sound · Feel & look · Library · App. Album cover is new (3D tilt, layers, song-change animation, sharpness, fixing pictures); Look keeps theme, visualizer and seek bar",
            "Shortest song moved to Library, Lyrics & covers is now Lyrics & online, and What's new and Credits are one row",
            "Hidden folders can be changed: tap a folder to show its songs again",
        ),
        "0.20.1" to listOf(
            "Test my setup now shows the phone sound effects check (Dolby Atmos, DTS and others) too, right under your device",
        ),
        "0.20.0" to listOf(
            "HRTF: speakers in your headphones. The music is placed in front of you, like two speakers, instead of inside your head (MIT KEMAR head measurements). Choose the speaker angle (30°, 45°, 60°), a small studio room or none, and the strength. Sound › Effects › HRTF",
            "Phone sound effects check: the Output screen and Test my setup show Dolby Atmos, DTS, Dirac, Android's spatial audio and other phone-wide effects this phone has, and whether they are on where the phone says so. They change the sound on Android's normal output (the mixer); Hi-Res Direct and USB Direct skip them. Open sound settings takes you to switch them off",
        ),
        "0.19.11" to listOf(
            "Swiping up on the player (or tapping Library) always lands in the library: opening the player from Settings no longer sends you back to Settings",
        ),
        "0.19.10" to listOf(
            "3D layers editor: Reach for Text only and Magic. Slide it wider to take in more shades of the letter colours (or more around what you tapped with Magic: softer edges of a person, more of a colour patch) and the parts that were left out fill in; slide it tighter to keep less. The cut updates as you slide",
        ),
        "0.19.9" to listOf(
            "3D layers editor: Text only handles lettering in several colours. It finds the main colours inside your loop and picks every one that sits on the words (two-tone titles, outlines and shadows included). Letter colours shows them as swatches, most used first: tap one to count it as letters or leave it out, and the cut updates",
        ),
        "0.19.8" to listOf(
            "3D layers editor: text-aware Brush and Erase. On a Text only cut (and on text layers kept from one), strokes only touch pixels coloured like the letters, so a stroke along a letter fills or clears just the letter with its own smooth edge, never a round blob. Switch it with Only letter colours",
        ),
        "0.19.7" to listOf(
            "3D layers editor: Text only for the lasso. Draw a loop around a title and just the letters are picked, whatever the font: fill, outline, shadow and 3D sides included, background left behind, specks removed. When words are read inside the loop it starts on Text only; switch between Text only, Object and Exactly my loop before keeping the cut",
        ),
        "0.19.6" to listOf(
            "3D layers: no two layers share a pixel any more. A new cut, or anything you add or brush into a layer, is taken out of the other layers, so a cut never shows twice when the cover tilts. Undo puts it all back in one step, and layers saved before this are cleaned up (the front layer keeps the overlap)",
        ),
        "0.19.5" to listOf(
            "3D layers editor: pinch with two fingers to zoom in up to 5× and move around the cover, while one finger keeps cutting and brushing. The loupe zooms further with it, and Reset in the corner goes back to the whole cover",
        ),
        "0.19.4" to listOf(
            "3D layers editor: after you cut something, Brush and Erase stay right there so you can fine-tune the cut (with the loupe, all brush settings and Undo) before keeping it as a layer",
        ),
        "0.19.3" to listOf(
            "3D layers editor: a zoomed loupe in the corner while you draw (3× around the brush or the loop), moving to the other corner when your finger comes near",
            "Brush and Erase have the full cutout set: Size, Hardness, Opacity, Offset (the brush sits above your finger so you can see under it) and Snap to edges",
            "New Magic tool: tap a person or thing to select it whole, or tap elsewhere to pick the patch of similar colour (Tolerance sets how far it spreads); check the cut, then keep it as a layer, add it or remove it",
        ),
        "0.19.2" to listOf(
            "Sort directions now read A → Z and Z → A (instead of Normal and Reversed), and the Sort button always shows which way the list runs",
        ),
        "0.19.1" to listOf(
            "Song lists show the song's name again, and sorting by name follows exactly what you see. File name sorting is gone (it now sorts by Title)",
        ),
        "0.19.0" to listOf(
            "3D album art: tilt the phone and the cover comes alive. In Layers, the cover is split on the phone into its background, its main subject and its printed text, and each floats at its own depth with a soft shadow under the subject. Only the album art moves; the rest of the player stays still. Choose Off, Whole cover or Layers, and which layers move (Background, Subject, Text), in Settings › Look",
            "Artist pages: the artist's photo across the top (looked up online once and kept; follows Wi-Fi only), with their albums and every song. Hold the photo to try the next match. The photo glides at half speed as you scroll, and so does the cover on album pages",
            "A to Z is now true A to Z everywhere: accents, curly quotes and file-name track numbers no longer push songs out of place, and other scripts come after English",
            "Play and Shuffle in a folder follow the order you picked with Sort, so the queue matches the list",
            "3D layers editor: hold the album art and drag onto 3D layers. A layers panel like a photo editor: each layer shows its own cut-out, the top one is in front, and you drag the handle to move a layer forward or back. Tap the picture to pick the layer under your finger; the picked layer is outlined and everything else dims. Draw a loop around anything to cut it, check the outline (snapped to edges or exactly your loop), then keep it as a new layer, add it to the picked layer or remove it from it. Add and Erase brushes for fine-tuning, depth for every layer, a live 3D preview, undo, reset, and 3D off for a single cover",
            "Artists tab: square photo tiles with rounded corners, the artists you have the most songs by first",
            "Scroll bar on long lists: drag it to jump, with the letter you are on",
        ),
        "0.18.1" to listOf(
            "Haptics when you move around: a click going to a new screen, a softer tick going back (back button, back gesture, swiping the player away), and none extra when a tap already clicked",
            "Swiping songs is felt: a detent the moment the swipe passes halfway, and a click when the new song lands; nothing if it springs back",
        ),
        "0.18.0" to listOf(
            "Two-finger volume twist: on the player, put two fingers anywhere and twist. Clockwise is louder, anticlockwise quieter. A big steel knob follows your fingers smoothly, with a glow that grows with the volume and the exact number on top; it closes the moment you lift. It moves the same volume as the phone's keys (USB DAC, Direct Volume Control or Android's). Switch it off in Settings › Playback",
            "Haptics everywhere: every tap is felt, every list has a detent per row (firm when you scroll slowly, a fine texture when fast, a soft bump at the end), the seek bar ticks as you scrub, and the volume knob clicks on every step with a double click at the top and bottom. Choose how strong it feels (Off, Light, Medium, Strong, Max) in Settings › Look › Haptic strength",
            "Beat vibration: the phone thumps with the kick drum and the bass, in time with what you hear, harder on a hard hit. Set the intensity, the length (Short, Medium or Long), choose Kick only or Every beat (snares and claps too), and nudge the sync for Bluetooth. Settings › Look › Beat vibration (off until you switch it on)",
        ),
        "0.17.1" to listOf(
            "Hold the cover on the player: the song becomes a bubble under your finger, with your recent playlists, New playlist, Play next and Change cover around it. Drag the song onto a playlist and let go, or let go and tap a bubble",
            "Settings: tap anywhere on a card to open it or switch it, not only the small button on the right",
        ),
        "0.17.0" to listOf(
            "Arrange the library tabs your way: hold any tab (or tap Arrange) and drag tabs into your order. No dragging needed either: tap a tab and use Earlier / Later. × hides tabs you never use; a new Genres tab waits there to be added. The tab you had open is kept after a restart",
            "Settings are simpler: 8 places in 3 groups (Sound, Library & look, App), each setting in one place only. Audiophile and Sound & output are now one Sound quality page: what you hear now, where it goes and how to check it, with the expert controls folded under Advanced",
            "The song menu (⋯) is split into This song and Go to",
            "The library remembers where you were: the player's Library button goes back to the folder, album or list you played from, and after the app is closed it opens on the same tab and folder again",
        ),
        "0.16.1" to listOf(
            "Folders now open by storage, like USB Audio Player Pro: Internal storage, SD card and USB drive each have their own card, then you browse the real folder tree with a path bar. Play or Shuffle takes the whole folder with its subfolders; back goes up one folder. The List chip brings back the old flat list",
            "Settings → Music folders is grouped by storage too",
        ),
        "0.16.0" to listOf(
            "New output: Chip FLAC. FLAC is played by Android's own player, the way Sony's player does it, so phones that can hand FLAC to their audio chip (Xiaomi and POCO, most Qualcomm phones) decode it there at the song's own rate, past the 48 kHz mixer. Queue, notification, lyrics and seeking work as usual; app effects, the visualizer and app volume pause for FLAC songs",
        ),
        "0.15.10" to listOf(
            "Hi-Res Direct on MIUI: a second, safer way to find its way through MIUI's audio object, and the output report now shows exactly what the phone's audio object looks like where it still can't",
        ),
        "0.15.9" to listOf(
            "Hi-Res Direct on Xiaomi/POCO (MIUI 13): MIUI changes the inside of Android's audio object, so the driver stopped before asking for the direct output. It now finds its way through MIUI's version. Every phone runs the quick test once more",
            "When Hi-Res Direct can't run, the reason shown is now the real one",
        ),
        "0.15.8" to listOf(
            "Hi-Res Direct on Xiaomi/POCO with MIUI 13 (Android 12): the driver also asks for the direct output the way MIUI expects (with the app's own user id), like Poweramp does there. Every phone runs the quick test once more",
            "Hi-Res Direct is no longer hidden where it can't go direct: it is shown greyed out with the reason",
        ),
        "0.15.7" to listOf(
            "Hi-Res Direct: the driver now asks Android for the direct output four ways (32-bit or 24-bit-in-32, with or without deep buffer) before giving up, for Xiaomi/POCO and other Qualcomm phones. Every phone runs the quick test once more",
            "Hi-Res Direct's test no longer says \"Works\" when Android quietly puts the stream on its mixer; it says so",
            "Diagnostics: output names as shown in the app, the Direct HD test result, which rates go direct, and the driver's own log",
        ),
        "0.15.6" to listOf(
            "Sort direction: A → Z or Z → A (Newest or Oldest first for Date added, Longest or Shortest first for Length)",
            "Hi-Res Direct on Xiaomi/POCO (MIUI): where a direct stream lands on Android's mixer, the driver asks again the way MIUI wants (direct + deep buffer). Every phone runs the quick Direct HD test once more",
            "Diagnostics: shows the Direct HD driver's state, MIUI version and, on Android 12, how the phone's AudioTrack looks (so unknown phones can be added)",
        ),
        "0.15.5" to listOf(
            "Sort songs: a Sort chip on song lists (Title, Artist, Album, Date added, Length, File name; Default keeps each list's own order)",
            "Fixed: a folder with songs from many albums was ordered by track number, which looked random; it is now A to Z by title (a folder holding one album still plays in track order)",
            "Exclusive (MMAP): the quality panel now says what is really sent (rate and bit depth) and that Android's mixer is skipped, instead of a blank line and the mixer",
            "Diagnostics: the direct PCM check now also works on Android 10, 11 and 12",
        ),
        "0.15.4" to listOf(
            "Delete from phone now works: from the ⋯ menu of any song in the Library, search, albums and playlists, and from the player's ⋯ sheet. The app asks first, then Android asks once more, and the song leaves the library right away",
            "Select many songs: long-press a song, tap others (or Select all), then Play next, Add to playlist or Delete",
        ),
        "0.15.3" to listOf(
            "Fixed: some FLAC songs stopped by themselves at the same spot every time (for example at 1:35). The FLAC reader mistook a few bytes inside the music for the start of a new frame and cut the frame short; it now checks each frame's checksum before splitting",
        ),
        "0.15.2" to listOf(
            "USB DAC and USB DAC via Android are greyed out until a USB DAC is plugged in",
            "Hi-Res Direct: a song that started while the direct output was still busy no longer stays on Android's mixer (amber in the chain and quieter); the app waits a moment and gets the direct output",
        ),
        "0.15.1" to listOf("Battery panel shows more: battery type, average current, charging mode (normal, adaptive, battery protection), the phone's heat level, battery saver, charger warnings, reverse wireless charging and the phone's own estimate where it shares one"),
        "0.15" to listOf(
            "Hi-Res Direct's Direct HD driver now also works on Android 12 and 12L (Poco X3 and other phones on Android 12)",
            "Uses less battery: the visualizer stops redrawing the screen while music is paused",
            "Tap the CPU / battery figures on the Output tab for live charging and battery details: watts going in, the charger's rating, whether it charges at full speed (and why not), capacity, cycles and temperature",
        ),
        "0.14.7" to listOf(
            "Flow is now the default look (Settings > Look to change it)",
            "Switching to USB DAC via Android keeps playing, whatever you do with Android's 'which app should use this DAC' question",
            "USB DAC chosen with no DAC plugged in: 24-bit songs stay 24-bit on the phone (was 16-bit)",
            "Choosing USB DAC while earphones are in the 3.5 mm jack no longer becomes the jack's own setting",
            "Test my setup says when a jack is fixed at 48 kHz for every app, and why the Direct HD driver cannot run on a phone",
        ),
        "0.14.6" to listOf(
            "USB DAC via Android, Phone output and calls now really play through the DAC after USB DAC was used (the DAC is handed back like a re-plug; before, Android's sound went nowhere until you re-plugged it)",
            "Afterwards Android asks again before USB DAC can be used; tick 'Always' for Hassasin Music to make it automatic",
        ),
        "0.14.5" to listOf("USB DAC via Android (and Phone, and calls) after USB DAC: the DAC is handed back at full volume, unmuted, so Android's sound is heard"),
        "0.14.4" to listOf("Smooth switching between USB DAC and USB DAC via Android"),
        "0.14.3" to listOf(
            "Simpler names: 'USB DAC' (the app's own driver, bit-perfect) and 'USB DAC via Android'",
            "Choosing USB DAC asks Android for access right away; no need to unplug and plug the DAC in again",
        ),
        "0.14.2" to listOf("The USB DAC choice names the DAC that is plugged in; Hi-Res Direct is hidden while a DAC or Bluetooth is in use"),
        "0.14.1" to listOf(
            "Share the app now sends a link that always downloads the newest version",
            "USB DAC: the phone's volume keys now set the DAC's volume from anywhere (other apps, home and lock screen), not only inside the app",
        ),
        "0.14" to listOf(
            "Direct HD driver: Hi-Res Direct now asks Android for its direct output the way Poweramp's Hi-Res output does, so 32-bit at the song's rate skips the mixer on phones like vivo",
            "It is tested once per phone in a separate process (silently) before the player uses it; Test my setup shows the result",
            "Stuck playback now restarts itself after 2 seconds",
            "Help improve is on by default (anonymous reports: phone model, Android version, formats, errors; never song names, file paths, accounts or device names). Turn it off in Settings → About",
        ),
        "0.13" to listOf(
            "Hi-Res Direct output (3.5 mm jack and speaker): 32-bit at the song's rate to Android's direct output, no mixer. Shown only on phones where the app's test proves Android really sends it direct; songs at a rate it would mix are upsampled (×2 or ×4) to reach it",
            "Playback that gets stuck (seen with Bluetooth) restarts itself after 3 seconds",
            "Headphones never start loud: each device keeps its own volume, and headphones new to the app start low",
            "Auto-tuning no longer turns on Direct Volume Control by itself",
            "Earphone correction: shows what is connected, and applies on the output you chose it for (USB DAC, 3.5 mm, Bluetooth or every output)",
            "'Direct (phone)' is now called 'Exclusive (MMAP)', which is what it is",
        ),
        "0.12" to listOf(
            "Test my setup: the app tests the connected DAC, earphones, Bluetooth or speaker and finds its limits (rates, bit depth, native DSD, stability)",
            "It then sets itself up for that device, and remembers your own changes per device",
            "Your library on that device: every kind of file, and whether it arrives untouched or converted",
            "USB DACs: songs at a rate the DAC lacks are converted by the app to its nearest rate, instead of going through Android (optional: upsample everything)",
        ),
        "0.11" to listOf(
            "DSD: .dff and .dsf files now appear in the library and play",
            "DSD is converted to 24-bit PCM by the app (88.2 kHz for DSD64, 176.4 kHz for DSD128/256), or sent natively to a USB DAC as DoP",
            "Audiophile → DSD files: native (DoP) or always PCM",
            "DSD tags and embedded covers are read by the app (Android cannot)",
            "USB DACs: the app only asks for rates the DAC lists (fixes silence on DACs that accept a rate they cannot play)",
        ),
        "0.10.1" to listOf("A tidy ⋯ menu: the song, rating, eight shortcuts, speed and sleep timer in one sheet", "Audiophile is first in Settings, and stands out"),
        "0.10" to listOf(
            "A tour of the player for first-time users (Settings → About → Take the tour)",
            "Best sound setup: tell it what you listen with, and the app sets itself up for the cleanest sound on your phone",
            "New Audiophile section: signal purity check, Pure mode, resampler filters (Sharp, Steep, Soft, Minimum phase), bit depth, dither, headroom, limiter",
            "Test tones: left/right, polarity, frequency sweep and noise floor",
            "Plugging in a USB DAC offers to set the app up for it",
        ),
        "0.9.4" to listOf("The player's colour moves with the swipe; Circle and Straight reveal sweep the whole player"),
        "0.9.3" to listOf(
            "Page turn: the cover turns like a notebook page, in the direction you swipe",
            "Circle reveal and Straight reveal: the next cover opens through a growing circle or a sweeping edge",
            "Help improve now sends reports by itself when you allow it",
        ),
        "0.9.2" to listOf("Fade, Zoom and Flip now play while you swipe the cover, following your finger"),
        "0.9.1" to listOf(
            "Plays count only after 30 seconds of listening; every song shows its play count, playlists their total",
            "Listening time per song; generator: 'Played 5+' rules, 'Most listened' order and preset",
            "Add to playlist: pick a playlist or name a new one; '+ Add songs' inside a playlist",
            "Cover changes: real crossfade (Fade), settle-in (Zoom) and two-sided Flip",
            "Notification 'Artist only' shows the artist",
        ),
        "0.9" to listOf(
            "Settings in sections (Look, Playback, Sound & output, Lyrics & covers, Library, Lock screen & notification, About), with search",
            "Help improve: optional anonymous reports so problems on your phone can be fixed without asking you",
            "Generate playlists: quick picks (Discover, Favourites, Hi-Res mix, Fresh, Throwback, More like this artist) or your own rules",
        ),
        "0.8" to listOf(
            "What's new screen after every update",
            "ReplayGain: songs or albums at the same loudness (Settings)",
            "Playback speed and pitch, and a sleep timer with fade-out (⋯ menu)",
            "Playlists: create, add songs, import and export M3U",
            "Resume when headphones reconnect",
            "Home-screen widget",
            "App resampler: high-quality conversion to the phone's rate before Android",
            "Edit song tags (title, artist, album, year, track) for FLAC and MP3",
        ),
        "0.7" to listOf(
            "Output chain: every step from file to speaker, live CPU and battery draw",
            "Copy or share a diagnostics report",
            "Direct Volume Control (DVC): the app sets the volume in 64-bit",
            "Battery saver sends FLAC to the phone's audio chip where supported",
            "Less battery use with the screen off",
        ),
        "0.6" to listOf("Crossfade between songs", "Cover animation on song change: Slide, Fade, Zoom, Flip"),
        "0.5.2" to listOf("Easier lyric syncing: tap any line, real waveform, play/pause and time on the sync screen"),
        "0.5.1" to listOf("No jump at the end of screen changes"),
        "0.5" to listOf("Smoother screens", "Notification player upgrades", "Lyric sync pins and 'First line now'", "Library refresh and Recently added"),
        "0.4" to listOf("Clipping warning", "Hinglish for all Indian scripts and Urdu", "Tap to sync lyrics", "Share the app"),
    )

    /** The notes to show now, once, after an update (null when already seen or on a fresh install). */
    fun pending(context: Context): Pair<String, List<String>>? {
        val prefs = context.getSharedPreferences("changelog", Context.MODE_PRIVATE)
        val now = BuildConfig.VERSION_NAME
        val seen = prefs.getString("seen", null)
        if (seen == now) return null
        prefs.edit().putString("seen", now).apply()
        // A fresh install gets the tour instead of a list of changes.
        if (seen == null && !AppState.settings.value.tourDone) return null
        if (seen == null && prefs.getBoolean("fresh_done", false).not()) {
            prefs.edit().putBoolean("fresh_done", true).apply()
            // First run of a version with this screen: show it too (it was an update for existing users).
        }
        return NOTES.firstOrNull { it.first == now }
    }
}
