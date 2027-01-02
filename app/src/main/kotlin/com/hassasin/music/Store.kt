package com.hassasin.music

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false; coerceInputValues = true; allowSpecialFloatingPointValues = true }

@Serializable
data class AppSettings(
    /**
     * Output: "tuned" (the phone's decoder and sound tuning, default), "hires" (32-bit float to
     * Android), "offload" (the phone's audio chip decodes), "usb" (USB Direct, bit-perfect to a DAC).
     */
    val output: String = "tuned",
    val dacVolumeDb: Double = -40.0,
    /** Highest DAC volume allowed, to protect sensitive earphones. */
    val dacMaxDb: Double = -10.0,
    val sound: SoundSettings = SoundSettings(),
    val userPresets: Map<String, List<Double>> = emptyMap(),
    val autoArt: Boolean = true,
    /** Covers from Apple's iTunes catalogue (best for Indian releases); MusicBrainz is always used too. */
    val artFromApple: Boolean = true,
    val autoLyrics: Boolean = true,
    /** Show Hindi lyrics in Roman letters (Hinglish). */
    val lyricsHinglish: Boolean = false,
    /** "flow" (the cover fills the screen, default), "glow" (cover-coloured light), "soft" (matte, indigo accent) or "wheel" (a metal player worked with a wheel). */
    val theme: String = "flow",
    /** The Wheel look: the metal, a light or dark screen, how far a turn goes (0-2), the key click, and whether its short guide was shown. */
    val wheelFinish: String = "silver",
    /** Soft: the finish from before 0.32, or rubber; its colour (and the person's own ones), grain, depth and record. */
    val softClassic: Boolean = false,
    val softColour: Int = 0xFF17181A.toInt(),
    val softMine: List<Int> = emptyList(),
    val softGrain: Int = 1,
    val softDepth: Int = 1,
    val softGrooves: Boolean = true,
    val softSpin: Boolean = true,
    val softOwnAccent: Boolean = false,
    val wheelLight: Boolean = false,
    /** Metals the user made, as "c:body:wheel:middle"; the surface (brushed, satin, flat) and how far things stand out (0-2). */
    val wheelMine: List<String> = emptyList(),
    val wheelSurface: Int = 0,
    val wheelDepth: Int = 1,
    /** The flat style of 0.27 instead of the raised one. */
    val wheelFlat: Boolean = false,
    val wheelSpeed: Int = 1,
    val wheelSound: Boolean = true,
    val wheelGuide: Boolean = false,
    /** Accent colour for Glow and Flow: "amber" (default), "purple" (the dragon logo's colour) or "custom". Soft keeps indigo. */
    val accent: String = "amber",
    /** The custom accent (ARGB), picked on the colour wheel. */
    val accentCustom: Int = 0xFF2FD4A0.toInt(),
    /** Colours picked before, newest first (shown as swatches). */
    val accentRecent: List<Int> = emptyList(),
    /** Library sizes, pinch to change (LibSize, Poweramp's ladder). Songs 0-10, default 5 = medium cover. */
    val songZoom: Int = 5,
    /** Albums and Artists 0-9: lists, then grids 4/3/2/1 across. Defaults 8 = 2 across, 7 = 3 across. */
    val albumZoom: Int = 8,
    val artistZoom: Int = 7,
    /** Flow became the default look (0.14.7): set once for people updating from before. */
    val flowDefault: Boolean = true,
    /** Seek bar style behind the play controls: wave, mirror, line, capsule, ring, dots, squiggle. */
    val seekStyle: String = "wave",
    /** Visualizer on the player: off, wave, bars, mirror. */
    val vizStyle: String = "wave",
    val onlineOnWifiOnly: Boolean = false,
    /** Show the player (in the chosen look) on the lock screen while music plays. */
    val lockScreen: Boolean = true,
    /** Seconds the end of a song and the start of the next play together (0 = off, -1 = Auto: [AutoFade] finds the place). */
    val crossfadeSec: Int = 0,
    /** No crossfade between songs that follow each other on one album (live and concept albums). */
    val crossfadeKeepAlbums: Boolean = false,
    /** Direct Volume Control: the app applies the volume (64-bit); Android's media volume stays at maximum. */
    val dvc: Boolean = false,
    /** ReplayGain: "off", "track" or "album". */
    val replayGain: String = "off",
    val replayGainPreampDb: Double = 0.0,
    /** Gain for songs without ReplayGain tags (≤ 0 dB). */
    val replayGainMissingDb: Double = 0.0,
    /** Playback speed (Android output only) and whether the pitch stays the same. */
    val speed: Float = 1f,
    val keepPitch: Boolean = true,
    /** Start again when headphones reconnect after being unplugged. */
    val autoResume: Boolean = true,
    val fiveFingerVolume: Boolean = true,
    val haptics: Boolean = true,
    /** light, medium, strong or max. */
    val hapticStrength: String = "medium",
    /** Beat vibration: thumps with the kick and bass. */
    val beatVibe: Boolean = false,
    val beatIntensity: Int = 60,
    /** kick (kick drum and bass) or all (also snares and claps). */
    val beatMode: String = "kick",
    /** Moves the thumps later (+) or earlier (−), for Bluetooth. */
    val beatSyncMs: Int = 0,
    /** short (the original thump), medium or long: the same smooth fade, stretched. */
    val beatPulse: String = "short",
    /** Bass you can feel: a steady rumble that follows the bass line (instead of Beat vibration's thumps). */
    val bassFeel: Boolean = false,
    val bassFeelIntensity: Int = 60,
    /** 3D tilt on the player: off, whole (the cover tilts as one) or layers (the cover split into depths). */
    val tilt3d: String = "layers",
    /** Which cover layers move apart in "layers" tilt: back, subject, text (comma list). */
    val tiltLayers: String = "back,subject,text",
    /** Anonymous reports: 0 = not asked yet, 1 = allowed, 2 = declined. */
    val helpImprove: Int = 0,
    /** Convert songs to the phone's mixer rate in the app (high-quality sinc) instead of Android's resampler. */
    val appResampler: Boolean = false,
    /** App volume step 0..30 (2 dB each, 30 = 0 dB). */
    val dvcStep: Int = 20,
    /** Volume Boost steps above Android's maximum media volume, on the Phone output (0..3, 4 dB each). */
    val phoneBoost: Int = 0,
    /** The knob between two steps, in dB below the upper one, and which step that is. */
    val volumeFine: Double = 0.0,
    val volumeFineAt: Int = 0,
    /** The app volume last used on each output (Phone, Hi-Res Direct...), so switching back returns to its level. */
    val volByOutput: Map<String, Int> = emptyMap(),
    /** How the cover changes with the song: "turn", "slide", "fade", "zoom", "flip", "mask", "wipe". */
    val coverAnim: String = "turn",
    /** The 3D turn took the place of Slide as the usual one (once, 0.31.0). */
    val turnDefault: Boolean = true,
    /** Second line of the notification card: "quality" (artist · format · output), "lyrics" (the line sung now), "artist". */
    val notifLine: String = "quality",
    /** Buttons beside the play controls on the card: "shuffle_repeat", "seek", "love_lyrics". */
    val notifButtons: String = "shuffle_repeat",
    /** Cover sharpness on the player, −100 (softer) … 0 (as is) … 200 (sharper). */
    val artSharpness: Int = 0,
    /** Shorter files (ringtones, voice notes) are left out of the library. */
    val minDurationSec: Int = 45,
    /** How song lists are ordered: auto, title, artist, album, added, length, file. */
    val songSort: String = "auto",
    /** Reverse the chosen order (Z → A, oldest first, shortest first…). */
    val songSortDesc: Boolean = false,
    /** Library tab order (kinds); empty = the default order. New tabs are added at the end. */
    val libraryTabs: List<String> = emptyList(),
    /** Library tabs the person hid. */
    val hiddenTabs: List<String> = listOf("genres"),
    /** The library tab open last time. */
    val libraryTab: String = "all",
    /** The folder open in Library → Folders (tree view); empty = the storages. */
    val folderPath: String = "",
    /** Playlists the cover bubble menu used last (newest first). */
    val recentPlaylists: List<Long> = emptyList(),
    /** Folders tab: true = storages and a folder tree, false = one flat list. */
    val folderTree: Boolean = true,
    /** Play music only from these folders (empty = every folder). */
    val musicFolders: List<String> = emptyList(),
    val hiddenFolders: List<String> = listOf("WhatsApp", "Notifications", "Ringtones", "Alarms", "Recordings", "Call"),
    val shuffle: Boolean = false,
    val repeat: Int = 0, // 0 off, 1 all, 2 one
    /** The first-run tour has been seen (or skipped). */
    val tourDone: Boolean = false,
    /** The best-quality setup has been run, and for which listening device. */
    val setupDone: Boolean = false,
    val setupDevice: String = "",
    /** App resampler filter: "sharp" (48-tap linear phase), "steep" (128-tap), "soft" (24-tap, least ringing), "minphase" (no pre-ringing). */
    val resamplerFilter: String = "sharp",
    /** Dither when the app makes 16-bit: "tpdf" (flat), "shaped" (noise moved to where ears are least sensitive), "off". */
    val dither: String = "tpdf",
    /** What the app resampler hands to Android: "auto" (32-bit float where possible) or "16" (16-bit, dithered). */
    val outDepth: String = "auto",
    /** Pure mode: what was on before it, so turning it off brings it all back. Null = pure mode off. */
    val pureBackup: PureBackup? = null,
    /** DSD files: "dop" (native DSD to a USB DAC that takes it, PCM otherwise) or "pcm" (always converted). */
    val dsdMode: String = "dop",
    /** Test each output device once when it connects and set the app up for it (Test my setup). */
    val autoTune: Boolean = true,
    /** USB DAC, songs at a rate it lacks: "auto" (app converts to its nearest rate), "max" (everything to its highest), "off" (Android). */
    val usbResample: String = "auto",
    /** Hi-Res Direct: upsample songs whose own rate Android would mix, to the lowest multiple it sends direct. */
    val hiDirectUpsample: Boolean = true,
    /** Takeover: how the other app is silenced. "auto" (per-app volume, then alarm, ringtone, assistant, media), or one of "perapp", "alarm", "ring", "assistant". */
    val takeoverMethod: String = "auto",
    /** DJ mode: how long Automix's mixes are, in beats (0 = decided for each pair of songs). */
    val djBeats: Int = 0,
    /** Automix plays only the strongest part of each song (about [djPartSec]). */
    val djPart: Boolean = false,
    val djPartSec: Int = 75,
    /** Automix picks the next song by tempo, key and energy; off = the list's own order. */
    val djSmart: Boolean = true,
    /** Party arc: how long the party is, in minutes (0 = off). */
    val djArc: Int = 0,
    /** Showy transitions: 0 = never, 1 = now and then, 2 = often. */
    val djTricks: Int = 1,
    /** Two singers don't sing over each other. */
    val djVoices: Boolean = true,
    /** Now and then a song a step or two higher in key, for a lift. */
    val djLift: Boolean = true, val djEnergy: Boolean = true, val djWords: Boolean = true, /** The drums that carry one song over to another: auto, club, hiphop, dhol, off. */ val djBeat: String = "auto",
    /** Automix plays songs as remixes: 0 = never, 1 = every third, 2 = all; and as what: journey, auto or a genre. */
    /** Automix remixes songs without being asked: 0 = never, 1 = every third one, 2 = every one. */ val djSelf: Int = 0, val djRemixAs: String = "journey",
    /** Changing the tempo keeps the key. */
    val djKeyLock: Boolean = true,
    /** Songs are brought to the same loudness when they are loaded on a deck. */
    val djLevel: Boolean = true,
    /** Crossfader: "smooth" or "cut". */
    val djCurve: String = "smooth",
    /** How far the tempo slider goes, in percent. */
    val djRange: Int = 8,
)

/** Settings put aside while Pure mode is on. */
@Serializable
data class PureBackup(val sound: SoundSettings, val crossfadeSec: Int, val replayGain: String, val speed: Float)

@Serializable
data class TrackStat(val plays: Int = 0, val lastPlayed: Long = 0, val rating: Int = 0, /** Seconds really listened, all plays together. */ val listenedSec: Long = 0)

@Serializable
data class Resume(val queue: List<Long> = emptyList(), val index: Int = 0, val positionMs: Long = 0)

/**
 * Small JSON files in the app's private folder. One writer at a time, through a temp file that is on the disk before it
 * takes the old one's place, and the old one is kept as .bak: whatever happens, one of the two can be read.
 */
object Store {
    private lateinit var dir: File

    fun init(context: Context) { dir = context.filesDir }
    /** For tests. */
    internal fun at(folder: File) { dir = folder }

    fun file(name: String) = File(dir, name)

    fun backup(name: String) = File(dir, "$name.bak")

    /** The file, or the one before it when that one can't be read. */
    inline fun <reified T> load(name: String, default: T): T {
        for (f in listOf(file(name), backup(name))) if (f.exists()) runCatching { return json.decodeFromString<T>(f.readText()) }.onFailure { e -> runCatching { android.util.Log.w("Store", "${f.name} can't be read: ${e.message}") } }
        return default
    }

    inline fun <reified T> save(name: String, value: T) = write(name) { json.encodeToString(value) }

    /** For what changes often: [value] is asked when it is this one's turn, so the newest always stays, and many changes in a row are written once. */
    inline fun <reified T> saveLatest(name: String, crossinline value: () -> T) { if (waiting.add(name)) write(name) { waiting.remove(name); json.encodeToString(value()) } }

    @PublishedApi internal val waiting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    @PublishedApi internal fun write(name: String, text: () -> String) = synchronized(locks.getOrPut(name) { Any() }) {
        val s = text(); val f = file(name); val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { it.write(s.toByteArray()); it.flush(); runCatching { it.fd.sync() } }
        // Remixes and the small files in folders are deleted when they are not wanted any more: no second copy of those.
        if (f.exists() && '/' !in name && !name.startsWith("remix-")) f.renameTo(backup(name))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        Unit
    }
}
