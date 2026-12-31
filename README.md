<p align="center"><img src="docs/logo.png" width="260" alt="Hassasin Music logo: a silver dragon around a purple sound wave"></p>

<h1 align="center">Hassasin Music</h1>

<p align="center">An Android music player for people who care about sound: bit-perfect USB DAC output, Hi-Res direct playback, a full effects suite with HRTF, automatic covers and lyrics, 3D album art and haptics you can feel.</p>

<p align="center"><a href="../../releases/latest"><b>Download the latest APK</b></a> · Android 9 or newer · free, no ads, no account</p>

## Screenshots

<p align="center">
  <img src="docs/screenshots/player.png" width="24%" alt="Now playing">
  <img src="docs/screenshots/library.png" width="24%" alt="Library">
  <img src="docs/screenshots/sound-quality.png" width="24%" alt="Sound quality">
  <img src="docs/screenshots/equalizer.png" width="24%" alt="Equalizer">
</p>
<p align="center">
  <img src="docs/screenshots/player-flow.png" width="24%" alt="Flow look">
  <img src="docs/screenshots/player-purple.png" width="24%" alt="Purple accent">
  <img src="docs/screenshots/settings.png" width="24%" alt="Settings">
  <img src="docs/screenshots/haptics.png" width="24%" alt="Haptics">
</p>
<p align="center">
  <img src="docs/screenshots/player-wheel.png" width="24%" alt="Wheel look: now playing">
  <img src="docs/screenshots/covers-wheel.png" width="24%" alt="Wheel look: flipping through the covers">
</p>
<p align="center"><sub>Glow, Flow, the purple accent and the Wheel look. Screenshots use made-up demo songs and covers.</sub></p>

## Features

### Bit-perfect output
- **USB DAC:** the app's own USB audio driver sends the song to your DAC untouched, at its own rate and bit depth, skipping Android's mixer. The phone's volume keys control the DAC's own volume.
- **Hi-Res Direct:** 24-bit songs reach the phone's audio chip at full depth through Android's direct output, with fallbacks for Xiaomi/POCO (MIUI), Qualcomm and Android 12.
- **Chip FLAC** and **Battery saver:** let the phone's audio chip decode FLAC, MP3 or AAC itself.
- **USB DAC via Android** and **Phone** output for everything else. Calls work with a DAC plugged in: the app hands the DAC back during a call and takes it back after.
- **Quality you can check:** the signal chain shows each step from file to output (green = untouched, yellow = changed). Test my setup checks your phone, jack, DAC and phone-wide effects such as Dolby Atmos.

### Sound
- 10-band EQ with presets and parametric filters, bass styles (sub rumble, 808, punchy, warm and more) and tone controls.
- **HRTF:** speakers in your headphones. The music sits in front of you, like two speakers, instead of inside your head. Choose the speaker angle and the room.
- Earphone corrections from the AutoEq database.
- Effects: convolver (load your own impulse responses), bass, clarity, spectrum extension, tube, AnalogX, dynamic system, surround, reverb, crossfeed, compressor, master gain and limiter.
- Tuning sliders: temperature, bass extension, bass texture, vocal, sibilance, presence, air and soundstage.
- Gapless playback, crossfade and ReplayGain.

### Feel
- **Haptics everywhere:** taps, a detent per row as you scroll, ticks on the seek bar, clicks between screens.
- **Beat vibration:** the phone thumps with the kick drum, in time with what you hear.
- **Bass you can feel:** a steady rumble that follows the bass line.
- **Two-finger volume twist:** put two fingers on the player and twist a steel knob.

### Album art
- **3D album art:** tilt the phone and the cover comes alive. The cover is split on the phone into background, subject and text, each floating at its own depth.
- A layers editor like a photo editor: lasso, Text only, Magic select, brush and erase with a loupe, pinch to zoom.
- Missing or wrong covers are found automatically (MusicBrainz / Cover Art Archive, Apple's catalogue), with sure matches only.

### Library
- **Takeover:** YouTube, YouTube Music and other apps play through Hassasin's output, sound settings and volume knob. One tap on the player turns it on (Android asks each time); your own queue comes back when you stop.
- **Volume Boost:** on Hi-Res Direct the volume goes past 100%, up to +12 dB. A limiter turns down only the loudest peaks so it never clips, and the knob glows red while boosting.
- **Surround files (5.1, 7.1):** play as they are, or mixed to stereo by the app when Boost, the equalizer or a direct output needs it. Each song shows its layout, and the library has Stereo and Surround tabs.
- **Pinch to resize, like Poweramp:** one size per pinch, from two columns of titles through small, medium and large covers to grids of 4, 3, 2 and 1 across. The list morphs under your fingers as you pinch. Albums and Artists keep their own sizes.
- Tabs you can arrange: All songs, Recently played, Most played, Hi-Res, Albums, Artists, Genres, Folders, Recently added and Top rated.
- Artist pages with the artist's photo, albums and every song.
- Folders by storage (internal, SD card, USB drive) with the real folder tree.
- True A to Z sorting, a fast scroll bar with letters, multi-select, playlists, and Delete from phone.
- Hold the cover on the player to drop the song onto a playlist.
- Plays FLAC, ALAC, WAV, MP3, AAC and Opus, plus APE, DSD and more through a bundled FFmpeg decoder.

### Lyrics and look
- Synced lyrics from LRCLIB, fetched ahead of time. A Hinglish option shows Hindi lyrics in Roman letters.
- Four looks: **Glow** (light from each cover), **Soft** (matte, raised controls), **Flow** (full-screen cover that melts into its colour) and **Wheel** (a metal pocket player worked with one thumb: turn to scroll, press to choose, raised or flat, in ten metals or ones you make yourself), with an **amber** (default), **purple** or **any colour you pick** on a colour wheel.
- A live visualizer that also works over USB Direct, 7 seek-bar styles, and swipe the cover to change song.
- Lock-screen player in your look, a home-screen widget, and notification controls with shuffle and repeat.

## Updates and support

The app checks this repository's releases and offers each new version in the app; Android asks before installing it. If you enjoy the app, there's an optional UPI coffee link in Settings. Found a problem? [Open an issue](../../issues) and include the diagnostics from Settings › Sound quality.

## Build

Needs Android Studio (for its JDK) and the Android SDK with NDK.

```
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

## Credits

- Lyrics: [LRCLIB](https://lrclib.net).
- Covers: [MusicBrainz](https://musicbrainz.org), the [Cover Art Archive](https://coverartarchive.org) and Apple's iTunes Search API.
- Earphone corrections: [AutoEq](https://github.com/jaakkopasanen/AutoEq).
- HRTF: MIT Media Lab KEMAR measurements, Bill Gardner and Keith Martin (1994).
- Reverb: Freeverb by Jezar at Dreampoint.
- Filters: Robert Bristow-Johnson's Audio EQ Cookbook.
- Built with AndroidX Media3, the Jellyfin FFmpeg decoder, Jetpack Compose, Kotlin and OkHttp.
- Fonts: Unbounded, Manrope and JetBrains Mono (SIL OFL).

Poweramp, ViPER4Android, HiBy MSEB, Flowie and NYX inspired some of the features. All code and design here are original, and product names belong to their owners.

## Licence

GPL-3.0: see [LICENSE](LICENSE). The app bundles the Jellyfin FFmpeg decoder, which is GPL-3.0.
