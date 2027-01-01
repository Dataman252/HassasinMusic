package com.hassasin.music

import android.content.Context
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** One page on the wheel's screen: a menu, a list, the covers or Now playing. It remembers its lit row. */
class WPage(val kind: String, val title: String, val arg: String = "") { var sel by mutableIntStateOf(0) }

/** One row. [tracks]: what the row holds, so it can be played as a whole. */
class WRow(
    val title: String, val sub: String = "", val album: Album? = null, val track: Track? = null, val next: Boolean = false, val value: String? = null,
    val letter: (() -> String?)? = null, val tracks: (() -> List<Track>)? = null, val go: () -> Unit,
)

/** What the centre button steps through on Now playing. */
enum class WMode { PLAY, SEEK, SHUFFLE, STARS, WORDS }

/** Where the wheel is: its pages, and what Now playing shows. Kept while other screens are open. */
object Wheel {
    private var way = 0; private var wayAt = 0L
    /** Next (1) or previous (-1), remembered so the cover turns the same way. */
    fun skip(d: Int) { way = d; wayAt = android.os.SystemClock.uptimeMillis(); if (d > 0) Playback.next() else Playback.previous() }
    /** Which way the cover turns for a new song: the way of the button; else the way the queue went (a song that ran out goes on, so forward). */
    fun wayTo(from: Int, to: Int, size: Int, shuffle: Boolean): Int = if (android.os.SystemClock.uptimeMillis() - wayAt < 2000 && way != 0) way else WheelTurn.wayOf(from, to, size, shuffle)

    const val NOW = "now"
    val stack = mutableStateListOf(WPage("main", "Hassasin Music"))
    val top: WPage get() = stack.last()
    var mode by mutableStateOf(WMode.PLAY)
    /** The letter shown large while a long list is turned fast. */
    var letter by mutableStateOf<String?>(null)
    /** A short answer in the title line ("Added to the queue"). */
    var note by mutableStateOf("")
    /** The row whose choices are open. */
    var held: WRow? = null
    /** The song when the wheel was last on screen: another one now means it was picked elsewhere. */
    var seen = 0L

    fun open(p: WPage) { stack.add(p) }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); mode = WMode.PLAY; true } else false
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex); mode = WMode.PLAY }
    fun now() { mode = WMode.PLAY; if (top.kind == NOW) return; stack.removeAll { it.kind == NOW || it.kind == "options" }; stack.add(WPage(NOW, "Now playing")) }

    // ---- the click ----
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "wheel-click").apply { isDaemon = true } }
    private val am by lazy { AppState.appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var clickAt = 0L
    fun ready() { worker.execute { runCatching { am.loadSoundEffects() } } }
    /** One notch: felt, and heard as a quiet key click (never while a direct output has the sound to itself). */
    fun notch(strong: Boolean = false) {
        if (strong) Haptics.click(0.7f) else Haptics.tick(0.6f, minGapMs = 14)
        val now = android.os.SystemClock.uptimeMillis(); if (!AppState.settings.value.wheelSound || UsbLive.active || Takeover.active || now - clickAt < 32) return
        clickAt = now; worker.execute { runCatching { am.playSoundEffect(AudioManager.FX_KEY_CLICK, if (strong) 0.32f else 0.16f) } }
    }

    fun play(l: List<Track>, at: Int = 0, shuffle: Boolean? = null) { if (l.isEmpty()) return; Playback.playList(l, at, shuffle); now() }
}

private fun songs(n: Int) = "$n song${if (n == 1) "" else "s"}"
private fun albumRow(a: Album, sub: String = a.artist) = WRow(a.title, sub, album = a, next = true, letter = { letterOf(a.title) }, tracks = { a.tracks }) { Wheel.open(WPage("album", a.title, a.key)) }
private fun trackRows(l: List<Track>, sub: (Track) -> String = { it.artist }, letters: Boolean = false) = l.mapIndexed { i, t -> WRow(ArtRepo.cleanSongTitle(t.title).ifBlank { t.title }, sub(t), track = t, letter = if (letters) ({ songLetter(t) }) else null, tracks = { listOf(t) }) { Wheel.play(l, i) } }

/** The rows of a page. */
@Composable
fun wheelRows(p: WPage, nav: Nav): List<WRow> {
    val lib by AppState.library.collectAsState(); val set by AppState.settings.collectAsState(); val lists by Playlists.all.collectAsState(); val playing = Playback.state.collectAsState().value.current != null
    return when (p.kind) {
        "main" -> remember(playing) { buildList {
            if (playing) add(WRow("Now playing", next = true) { Wheel.now() })
            add(WRow("Music", next = true) { Wheel.open(WPage("music", "Music")) })
            add(WRow("Covers", next = true) { Wheel.open(WPage("covers", "Covers")) })
            add(WRow("Shuffle songs") { val l = AppState.library.value.tracks; if (l.isNotEmpty()) Wheel.play(l, l.indices.random(), true) })
            add(WRow("DJ mode", next = true) { Dj.carry = Playback.state.value.current?.id; nav.go(Route.Dj) })
            add(WRow("Sound", next = true) { nav.go(Route.Sound(0)) })
            add(WRow("Search", next = true) { nav.go(Route.Search) })
            add(WRow("Settings", next = true) { Wheel.open(WPage("settings", "Settings")) })
        } }
        "music" -> remember(lib) { val both = lib.tracks.any { it.surround }; listOf("Playlists" to "playlists", "Artists" to "artists", "Albums" to "albums", "Songs" to "all", "Genres" to "genres", "Folders" to "folders", "Recently added" to "recent", "Recently played" to "played", "Most played" to "most", "Top rated" to "top", "Hi-Res" to "hires", "Stereo" to "stereo", "Surround" to "surround").filter { both || it.second != "stereo" && it.second != "surround" }
            .map { (n, k) -> WRow(n, next = true, tracks = if (k in setOf("all", "recent", "played", "most", "top", "hires", "stereo", "surround")) ({ tracksFor(k, "", AppState.library.value, AppState.stats.value) }) else null) { Wheel.open(WPage(k, n)) } } }
        "playlists" -> remember(lists, lib) { Playlists.list().map { l -> WRow(l.name, songs(l.paths.size), next = true, letter = { letterOf(l.name) }, tracks = { Playlists.tracks(l) }) { Wheel.open(WPage("playlist", l.name, "${l.id}")) } } }
        "playlist" -> remember(lists, lib) { Playlists.get(p.arg.toLong())?.let { trackRows(Playlists.tracks(it)) } ?: emptyList() }
        "artists" -> remember(lib) { Abc.sort(lib.tracks.flatMap { t -> Library.splitArtists(t.artist).map { it to t } }.groupBy({ it.first }, { it.second }).toList().filter { it.first.isNotBlank() }, { it.first })
            .map { (n, l) -> WRow(n, songs(l.size), next = true, letter = { letterOf(n) }, tracks = { tracksFor("artist", n, AppState.library.value, emptyMap()) }) { Wheel.open(WPage("artist", n, n)) } } }
        "artist" -> remember(lib) { val l = tracksFor("artist", p.arg, lib, emptyMap()); val ids = l.map { it.id }.toHashSet()
            listOf(WRow("All songs", songs(l.size), next = true, tracks = { l }) { Wheel.open(WPage("artistsongs", p.title, p.arg)) }) + lib.albums.filter { a -> a.tracks.any { it.id in ids } }.sortedBy { it.year }.map { albumRow(it, listOfNotNull(it.year.takeIf { y -> y > 0 }?.toString(), songs(it.tracks.size)).joinToString(" · ")) } }
        "artistsongs" -> remember(lib) { trackRows(tracksFor("artist", p.arg, lib, emptyMap()), { it.album }) }
        "albums" -> remember(lib) { Abc.sort(lib.albums, { it.title }).map { albumRow(it) } }
        "album" -> remember(lib) { trackRows(lib.albums.firstOrNull { it.key == p.arg }?.tracks ?: emptyList()) }
        "genres" -> remember(lib) { Abc.sort(lib.tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre }.toList(), { it.first }).map { (n, l) -> WRow(n, songs(l.size), next = true, letter = { letterOf(n) }, tracks = { l }) { Wheel.open(WPage("genre", n, n)) } } }
        "folders" -> remember(lib) { Abc.sort(lib.tracks.groupBy { it.folder }.toList(), { it.first.substringAfterLast('/') }).map { (n, l) -> WRow(n.substringAfterLast('/'), songs(l.size), next = true, letter = { letterOf(n.substringAfterLast('/')) }, tracks = { l }) { Wheel.open(WPage("folder", n.substringAfterLast('/'), n)) } } }
        "options" -> remember { options(nav) }
        "settings" -> listOfNotNull(
            WRow("Shuffle", value = if (set.shuffle) "On" else "Off") { Playback.setShuffle(!set.shuffle) },
            WRow("Repeat", value = listOf("Off", "All", "One")[set.repeat.coerceIn(0, 2)]) { Playback.cycleRepeat() },
            WRow("Crossfade", value = Crossfade.label(set.crossfadeSec)) { AppState.update { val l = Crossfade.STEPS; it.copy(crossfadeSec = l[(l.indexOf(it.crossfadeSec) + 1) % l.size]) } },
            WRow("Style", value = if (set.wheelFlat) "Flat" else "Raised") { AppState.update { it.copy(wheelFlat = !it.wheelFlat) } },
            WRow("Metal", value = WFinish.nameOf(set.wheelFinish, set.wheelMine)) { AppState.update { it.copy(wheelFinish = WFinish.after(it.wheelFinish, it.wheelMine)) } },
            if (set.wheelFlat) null else WRow("Surface", value = listOf("Brushed", "Satin", "Flat")[set.wheelSurface.coerceIn(0, 2)]) { AppState.update { it.copy(wheelSurface = (it.wheelSurface + 1) % 3) } },
            WRow("Make a metal", next = true) { nav.go(Route.SettingsPage("look")) },
            WRow("Screen", value = if (set.wheelLight) "Light" else "Dark") { AppState.update { it.copy(wheelLight = !it.wheelLight) } },
            WRow("Wheel speed", value = listOf("Slow", "Normal", "Fast")[set.wheelSpeed.coerceIn(0, 2)]) { AppState.update { it.copy(wheelSpeed = (it.wheelSpeed + 1) % 3) } },
            WRow("Click sound", value = if (set.wheelSound) "On" else "Off") { AppState.update { it.copy(wheelSound = !it.wheelSound) } },
            WRow("Output", next = true) { nav.go(Route.Output) },
            WRow("Look", value = "Wheel", next = true) { Wheel.open(WPage("look", "Look")) },
            WRow("How the wheel works") { Tour.start() },
            WRow("All settings", next = true) { nav.go(Route.Settings) },
        )
        "look" -> remember { listOf(WRow("Wheel", "This one", value = "On") { Wheel.back() }) + listOf(Triple("flow", "Flow", "The cover fills the screen"), Triple("glow", "Glow", "Light from each cover"), Triple("soft", "Soft", "Matte and calm")).map { (k, n, s) -> WRow(n, s) { Wheel.home(); Wheel.now(); AppState.update { it.copy(theme = k) } } } }
        "covers", Wheel.NOW -> emptyList()
        // Surround: the layouts first when there is more than one, then the songs of the one chosen.
        "surround" -> { val by = remember(lib) { lib.tracks.filter { it.surround }.groupBy { it.channels }.toSortedMap() }
            if (p.arg.isEmpty() && by.size > 1) remember(lib) { by.map { (ch, l) -> WRow("${Channels.name(ch)} surround", songs(l.size), next = true, tracks = { tracksFor("surround", "$ch", AppState.library.value, emptyMap()) }) { Wheel.open(WPage("surround", "${Channels.name(ch)} surround", "$ch")) } } }
            else remember(lib, set.songSort, set.songSortDesc, p.arg) { trackRows(tracksFor("surround", p.arg, lib, emptyMap()), letters = true) } }
        // Ranked lists keep the order they had when the page was opened; a song that starts does not reshuffle them under the finger.
        else -> remember(lib, set.songSort, set.songSortDesc) { trackRows(tracksFor(p.kind, p.arg, lib, AppState.stats.value), letters = sortable(p.kind)) }
    }
}

/** What can be done with the row the centre button was held on. */
private fun options(nav: Nav): List<WRow> {
    val h = Wheel.held ?: return emptyList(); val t = h.track
    fun done(note: String) { Wheel.back(); Wheel.note = note }
    if (t == null) { val l = h.tracks?.invoke() ?: emptyList(); return listOf(
        WRow("Play") { Wheel.back(); Wheel.play(l, 0, false) }, WRow("Shuffle") { Wheel.back(); if (l.isNotEmpty()) Wheel.play(l, l.indices.random(), true) },
        WRow("Add to the queue") { l.forEach { Playback.addToQueue(it) }; done("Added ${songs(l.size)}") }, WRow("Add to a playlist") { Wheel.back(); AddToPlaylist.songs = l }) }
    val now = Playback.state.value.current?.id == t.id
    return listOfNotNull(
        if (now) WRow("Start and end", next = true) { Wheel.back(); CueSheet.track = t } else null,
        WRow("Play next") { Playback.playNext(t); done("Plays next") }, WRow("Add to the queue") { Playback.addToQueue(t); done("Added to the queue") }, WRow("Add to a playlist") { Wheel.back(); AddToPlaylist.songs = listOf(t) },
        WRow("Go to the album", next = true) { Wheel.back(); albumOf(t)?.let { a -> AppState.library.value.albums.firstOrNull { it.key == t.albumKey }?.let { Wheel.open(WPage("album", it.title, it.key)) } ?: run { Wheel.note = "${a.title}: no album" } } },
        WRow("Go to the artist", next = true) { Wheel.back(); val n = LyricsRepo.mainArtist(t.artist); if (n.isBlank()) Wheel.note = "No artist" else Wheel.open(WPage("artist", n, n)) },
        WRow("Queue", next = true) { Wheel.back(); nav.go(Route.Queue) }, WRow("Sleep timer, speed and more", next = true) { Wheel.back(); SongSheet.track = t },
    )
}
