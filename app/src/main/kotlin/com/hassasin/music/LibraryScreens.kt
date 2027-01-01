package com.hassasin.music

import kotlinx.coroutines.launch

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.animation.core.animateFloat

import androidx.compose.animation.togetherWith
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Menu entries for a song. */
fun songActions(nav: Nav, t: Track): List<MenuAction> = listOf(
    MenuAction("Play next") { Playback.playNext(t) },
    MenuAction("Add to queue") { Playback.addToQueue(t) },
    MenuAction("Go to album") { nav.go(Route.AlbumDetail(t.albumKey)) },
    MenuAction("Go to artist") { nav.go(Route.Tracks(LyricsRepo.mainArtist(t.artist), "artist", LyricsRepo.mainArtist(t.artist))) },
    MenuAction("Fix album art") { nav.go(Route.FixArt(albumOf(t)?.key ?: t.albumKey)) },
    MenuAction("Edit tags") { nav.go(Route.EditTags(t.id)) },
    MenuAction("Add to playlist…") { AddToPlaylist.songs = listOf(t) },
    MenuAction("Select") { Select.toggle(t) },
    MenuAction("Delete from phone…") { Deleter.ask(listOf(t)) },
)

private data class Tile(val label: String, val count: String, val icon: String, val route: Route, val hot: Boolean = false)

@Composable
fun HomeScreen(nav: Nav) {
    val lib by AppState.library.collectAsState()
    val stats by AppState.stats.collectAsState()
    val artStatus by AppState.artStatus.collectAsState()
    Backdrop(Color(0xFF1B1F4A), Color(0xFF3D5BFF)) {
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(3) }) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Library", style = display(26.sp), modifier = Modifier.weight(1f))
                        RoundButton(I.Settings, "Settings", { nav.go(Route.Settings) })
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth().height(48.dp).recessed().clip(RoundedCornerShape(16.dp)).clickable { nav.go(Route.Search) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ico(I.Search, C.TextMid, 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Search songs, albums, artists", style = body(15.sp, color = C.TextMid))
                    }
                    Spacer(Modifier.height(16.dp))
                    if (!lib.scanned) Text("Reading your library…", style = body(14.sp, color = C.TextMid), modifier = Modifier.padding(bottom = 8.dp))
                }
            }
            val t = lib.tracks
            val tiles = listOf(
                Tile("Folders", t.map { it.folder }.distinct().size.toString(), I.Folder, Route.Category("folders")),
                Tile("Albums", lib.albums.size.toString(), I.Album, Route.Category("albums")),
                Tile("Artists", t.flatMap { Library.splitArtists(it.artist) }.distinct().size.toString(), I.Artist, Route.Category("artists")),
                Tile("Genres", t.map { it.genre }.filter { it.isNotBlank() }.distinct().size.toString(), I.Genre, Route.Category("genres")),
                Tile("Hi-Res", t.count { it.hiRes }.toString(), I.HiRes, Route.Tracks("Hi-Res", "hires", ""), hot = true),
                Tile("All songs", t.size.toString(), I.Note, Route.Tracks("All songs", "all", "")),
                Tile("Top rated", stats.count { it.value.rating >= 4 }.toString(), I.Star, Route.Tracks("Top rated", "top", "")),
                Tile("Most played", stats.count { it.value.plays > 0 }.toString(), I.Chart, Route.Tracks("Most played", "most", "")),
                Tile("Recent", "30 days", I.Clock, Route.Tracks("Recently added", "recent", "")),
            )
            items(tiles) { GlowTile(it) { nav.go(it.route) } }
            item(span = { GridItemSpan(3) }) {
                Column(Modifier.padding(top = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Recently added", style = display(15.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
                        Text("Fix art", style = body(13.sp, FontWeight.Bold, C.Amber), modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { nav.go(Route.FixArt()) }.padding(8.dp))
                    }
                    if (artStatus.isNotBlank()) Text(artStatus, style = body(12.sp, color = C.TextMid))
                    Spacer(Modifier.height(12.dp))
                    val recent = remember(lib.albums) { lib.albums.sortedByDescending { a -> a.tracks.maxOf { it.dateAdded } }.take(12) }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(recent, key = { it.key }) { a -> AlbumCard(a, 116.dp) { nav.go(Route.AlbumDetail(a.key)) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlowTile(tile: Tile, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val bg = if (tile.hot) Brush.radialGradient(listOf(Color(0xFF3550FF), Color(0xFF1A2380), Color(0xFF0C1029)))
    else Brush.linearGradient(listOf(Color(0xFF18204A), Color(0xFF0C1029)))
    Column(
        Modifier.height(92.dp)
            .shadow(if (tile.hot) 18.dp else 6.dp, shape, ambientColor = if (tile.hot) Color(0xFF4664FF) else Color.Black, spotColor = if (tile.hot) Color(0xFF4664FF) else Color.Black)
            .background(bg, shape)
            .border(1.dp, if (tile.hot) Color(0xB38CAAFF) else Color(0x2E788CFF), shape)
            .clip(shape).clickable(onClick = onClick).padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Ico(tile.icon, if (tile.hot) Color(0xFFDCE4FF) else Color(0xFF8FA2FF), 20.dp)
        Column {
            Text(tile.label, style = body(13.sp, FontWeight.Bold), maxLines = 1)
            Text(tile.count, style = mono(10.sp, color = Color(0xFFAEB6E0)))
        }
    }
}

@Composable
fun AlbumCard(a: Album, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Column(Modifier.width(size).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) {
        Box {
            ArtBox(a, size, 14.dp, Modifier.coverPlace("card:${a.key}", 14.dp))
            if (a.hiRes) Text(
                "HI-RES", style = mono(9.sp, FontWeight.Bold, C.AmberText),
                modifier = Modifier.padding(8.dp).background(Color(0xBF05060C), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp).align(Alignment.BottomStart),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(a.title, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(a.artist, style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Every album A→Z; pinch for lists or covers 4, 3, 2 or 1 across. */
@Composable
fun AlbumGrid(nav: Nav, lib: LibraryData, pad: PaddingValues) {
    val albums = lib.albums
    ZoomPane(
        "albums", albums.size, { albums[it].key },
        { i -> val a = albums[i]; ZItem("a${a.key}", a.title, a.artist, albumMeta(a), a.hiRes, onClick = { nav.go(Route.AlbumDetail(a.key)) }, pic = { m, s, c -> ArtBox(a, s, c, if (LibSize.pinching) m else m.coverPlace("card:${a.key}", c)) }) },
        letter = { i -> albums.getOrNull(i)?.title?.let(::letterOf) },
        pad = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()),
    )
}

/** Goes to row [i] when it is not in full view, a third down the screen. */
internal suspend fun androidx.compose.foundation.lazy.LazyListState.bringIn(i: Int) {
    val l = layoutInfo; val v = l.visibleItemsInfo.firstOrNull { it.index == i }
    if (v == null || v.offset < l.viewportStartOffset || v.offset + v.size > l.viewportEndOffset) scrollToItem(i, -(l.viewportEndOffset - l.viewportStartOffset) / 3)
}

/** A list that starts where the same tab was last scrolled to (changing size keeps your place). */
@Composable
internal fun rememberAnchoredList(kind: String): androidx.compose.foundation.lazy.LazyListState {
    val s = androidx.compose.foundation.lazy.rememberLazyListState(LibSize.anchor[kind] ?: 0, LibSize.anchorOff[kind] ?: 0)
    LaunchedEffect(s) { androidx.compose.runtime.snapshotFlow { s.firstVisibleItemIndex to s.firstVisibleItemScrollOffset }.collect { (i, o) -> LibSize.anchor[kind] = i; LibSize.anchorOff[kind] = o } }
    return s
}

@Composable
internal fun rememberAnchoredGrid(kind: String): androidx.compose.foundation.lazy.grid.LazyGridState {
    val s = androidx.compose.foundation.lazy.grid.rememberLazyGridState(LibSize.anchor[kind] ?: 0, LibSize.anchorOff[kind] ?: 0)
    LaunchedEffect(s) { androidx.compose.runtime.snapshotFlow { s.firstVisibleItemIndex to s.firstVisibleItemScrollOffset }.collect { (i, o) -> LibSize.anchor[kind] = i; LibSize.anchorOff[kind] = o } }
    return s
}

@Composable
fun CategoryScreen(nav: Nav, kind: String) {
    val lib by AppState.library.collectAsState()
    val title = when (kind) { "albums" -> "Albums"; "artists" -> "Artists"; "folders" -> "Folders"; else -> "Genres" }
    Backdrop(Color(0xFF1B1F4A)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Header(title, { nav.back() })
            when (kind) {
                "albums" -> AlbumGrid(nav, lib, PaddingValues(20.dp))
                "folders" -> FolderTab(nav, lib)
                "artists" -> ArtistGrid(nav, lib)
                else -> {
                    val groups: List<Pair<String, Int>> = remember(lib.tracks, kind) {
                        when (kind) {
                            "artists" -> lib.tracks.flatMap { t -> Library.splitArtists(t.artist).map { it to t } }.groupBy({ it.first }, { it.second }).map { it.key to it.value.size }
                            "folders" -> lib.tracks.groupBy { it.folder }.map { it.key to it.value.size }
                            else -> lib.tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre }.map { it.key to it.value.size }
                        }.let { g -> Abc.sort(g, { it.first }) }
                    }
                    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(groups, key = { it.first }) { (name, n) ->
                            val label = if (kind == "folders") name.substringAfterLast('/') else name
                            Row(
                                Modifier.fillMaxWidth().clickable { nav.go(Route.Tracks(label, kind.removeSuffix("s"), name)) }.padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(44.dp).raised(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                                    Ico(when (kind) { "artists" -> I.Artist; "folders" -> I.Folder; else -> I.Genre }, C.AmberText, 20.dp)
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = body(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (kind == "folders") Storages.pretty(name) else "$n song${if (n == 1) "" else "s"}", style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("$n", style = mono(12.sp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The song-list orders offered by the Sort chip. */
val SONG_SORTS = listOf("auto" to "Default", "title" to "Title", "artist" to "Artist", "album" to "Album", "added" to "Date added", "length" to "Length")

/** Ranked lists (top, most played, recent…) keep their own order whatever the Sort choice. */
fun sortable(kind: String) = kind !in setOf("top", "most", "played", "recent")

fun tracksFor(kind: String, arg: String, lib: LibraryData, stats: Map<Long, TrackStat>): List<Track> {
    val base = tracksDefault(kind, arg, lib, stats)
    if (!sortable(kind)) return base
    return sortSongs(base)
}

/**
 * Play / Shuffle in a folder: every song under it, in the order picked with "Sort".
 * On Default, folder by folder (A→Z) with each folder in its own order, as when you open them.
 */
fun folderQueue(under: List<Track>): List<Track> {
    if (AppState.settings.value.songSort != "auto") return sortSongs(under)
    val byFolder = under.groupBy { it.folder }
    val inOrder = Abc.sort(byFolder.keys.toList(), { it }).flatMap { folderOrder(byFolder.getValue(it)) }
    return if (AppState.settings.value.songSortDesc) inOrder.asReversed() else inOrder
}

/** The order picked with "Sort", applied to any list of songs. */
fun sortSongs(base: List<Track>): List<Track> {
    val by = AppState.settings.value.songSort
    val flip = AppState.settings.value.songSortDesc
    if (by == "auto") return if (flip) base.asReversed() else base
    val sorted = when (by) {
        "title" -> Abc.sort(base, { Abc.title(it.title) })
        "artist" -> Abc.sort(base, { Abc.text(it.artist) }, { Abc.title(it.title) })
        "album" -> Abc.sortWith(base, listOf { t: Track -> Abc.text(t.album) }, compareBy({ it.discNo }, { it.trackNo }, { it.title.lowercase(Locale.ROOT) }))
        "added" -> base.sortedByDescending { it.dateAdded }
        "length" -> base.sortedByDescending { it.durationMs }
        else -> base
    }
    return if (flip) sorted.asReversed() else sorted
}

/** The two directions for an order, in words that fit it. */
fun sortDirections(by: String): Pair<String, String> = when (by) {
    "added" -> "Newest first" to "Oldest first"
    "length" -> "Longest first" to "Shortest first"
    else -> "A → Z" to "Z → A"
}

/** One folder's own order: one album → disc and track numbers, several → titles A→Z. */
private fun folderOrder(f: List<Track>): List<Track> =
    if (f.map { it.albumKey }.distinct().size <= 1) f.sortedWith(compareBy({ it.discNo }, { it.trackNo }, { it.path.lowercase(Locale.ROOT) }))
    else Abc.sort(f, { Abc.title(it.title) })

private fun tracksDefault(kind: String, arg: String, lib: LibraryData, stats: Map<Long, TrackStat>): List<Track> {
    val t = lib.tracks
    return when (kind) {
        "artist" -> Abc.sortWith(t.filter { arg in Library.splitArtists(it.artist) || it.albumArtist == arg }, listOf { x: Track -> Abc.text(x.album) }, compareBy({ it.discNo }, { it.trackNo }))
        "folder" -> folderOrder(t.filter { it.folder == arg })
        "genre" -> Abc.sort(t.filter { it.genre == arg }, { Abc.title(it.title) })
        "hires" -> Abc.sort(t.filter { it.hiRes }, { Abc.title(it.title) })
        // Every song is in one of these two: Stereo also holds mono (marked on its row) and files that could not be read.
        "stereo" -> Abc.sort(t.filter { !it.surround }, { Abc.title(it.title) })
        // [arg]: one layout only (its number of channels).
        "surround" -> Abc.sort(t.filter { it.surround && (arg.isEmpty() || it.channels.toString() == arg) }, { Abc.title(it.title) })
        "top" -> t.filter { (stats[it.id]?.rating ?: 0) >= 4 }.sortedByDescending { stats[it.id]?.rating ?: 0 }
        "most" -> t.filter { (stats[it.id]?.plays ?: 0) > 0 }.sortedByDescending { stats[it.id]?.plays ?: 0 }.take(100)
        "played" -> t.filter { (stats[it.id]?.lastPlayed ?: 0) > 0 }.sortedByDescending { stats[it.id]?.lastPlayed ?: 0 }.take(100)
        "recent" -> t.filter { System.currentTimeMillis() / 1000 - it.dateAdded < 30L * 24 * 3600 }.sortedByDescending { it.dateAdded }
        else -> Abc.sort(t, { Abc.title(it.title) })
    }
}

/** "Sort: Title ▾": one order for every song list (ranked lists keep theirs). */
@Composable
internal fun SortChip() {
    val set = AppState.settings.collectAsState().value
    val now = set.songSort
    val (up, down) = sortDirections(now)
    var open by remember { mutableStateOf(false) }
    Box {
        Text("Sort: ${SONG_SORTS.firstOrNull { it.first == now }?.second ?: "Default"}${" · " + (if (set.songSortDesc) down else up)} ▾", style = body(13.sp, FontWeight.SemiBold, C.AmberText),
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(horizontal = 10.dp, vertical = 6.dp))
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Color(0xFF171925)) {
            SONG_SORTS.forEach { (key, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (key == now) "✓  $label" else "    $label", style = body(14.sp, if (key == now) FontWeight.Bold else FontWeight.Normal, if (key == now) C.AmberText else C.TextHi)) },
                    onClick = { open = false; AppState.update { it.copy(songSort = key) } },
                )
            }
            androidx.compose.material3.HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            listOf(false to up, true to down).forEach { (desc, label) ->
                val on = set.songSortDesc == desc
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (on) "✓  $label" else "    $label", style = body(14.sp, if (on) FontWeight.Bold else FontWeight.Normal, if (on) C.AmberText else C.TextHi)) },
                    onClick = { open = false; AppState.update { it.copy(songSortDesc = desc) } },
                )
            }
            // Size without pinching (one hand, screen readers). The menu stays open to step again.
            androidx.compose.material3.HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Text("Size: ${LibSize.SONG[LibSize.level("songs", set)].name}", style = body(12.sp, FontWeight.Bold, C.AmberText), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            androidx.compose.material3.DropdownMenuItem(text = { Text("−  Smaller", style = body(14.sp)) }, onClick = { LibSize.step("songs", -1) })
            androidx.compose.material3.DropdownMenuItem(text = { Text("+  Bigger", style = body(14.sp)) }, onClick = { LibSize.step("songs", +1) })
        }
    }
}

@Composable
internal fun PlayShuffleRow(tracks: List<Track>, inset: androidx.compose.ui.unit.Dp = 20.dp) {
    Row(Modifier.fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val shape = RoundedCornerShape(24.dp)
        Row(
            Modifier.weight(1f).height(48.dp).amberOrb(shape).clip(shape).clickable { Playback.playList(tracks, 0, shuffle = false) },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) { Ico(I.Play, C.OnAccent, 18.dp, filled = true); Spacer(Modifier.width(8.dp)); Text("Play", style = body(15.sp, FontWeight.Bold, C.OnAccent)) }
        Row(
            Modifier.weight(1f).height(48.dp).raised(shape).clip(shape).clickable { Playback.playList(tracks, (tracks.indices).random(), shuffle = true) },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) { Ico(I.Shuffle, C.TextHi, 18.dp); Spacer(Modifier.width(8.dp)); Text("Shuffle", style = body(15.sp, FontWeight.Bold)) }
    }
}

@Composable
fun TracksScreen(nav: Nav, r: Route.Tracks) {
    val lib by AppState.library.collectAsState()
    val stats by AppState.stats.collectAsState()
    val nowId = nowPlayingId()
    val sort = AppState.settings.collectAsState().value.let { it.songSort + it.songSortDesc }
    val tracks = remember(lib, stats, r, sort) { tracksFor(r.kind, r.arg, lib, stats) }
    androidx.compose.runtime.LaunchedEffect(tracks) { Select.pool = tracks }
    val sb = androidx.compose.foundation.lazy.rememberLazyListState()
    FollowSong({ id -> tracks.indexOfFirst { it.id == id }.let { if (it < 0) -1 else it + 2 } }) { i -> sb.bringIn(i) }
    Backdrop(Color(0xFF1B1F4A)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = sb, contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Header(r.title, { nav.back() }) }
            item {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${tracks.size} song${if (tracks.size == 1) "" else "s"} · ${fmtTime(tracks.sumOf { it.durationMs })}", style = body(13.sp, color = C.TextMid), modifier = Modifier.weight(1f))
                    if (sortable(r.kind) && tracks.size > 1) SortChip()
                }
                if (tracks.isNotEmpty()) PlayShuffleRow(tracks)
                Spacer(Modifier.height(8.dp))
                if (tracks.isEmpty()) Text(
                    when (r.kind) { "top" -> "Rate songs 4 or 5 stars on the player to see them here."; "most" -> "Songs you play show up here."; else -> "Nothing here yet." },
                    style = body(14.sp, color = C.TextMid), modifier = Modifier.padding(20.dp),
                )
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, nowId == t.id, { Playback.playList(tracks, i, shuffle = false) }, songActions(nav, t))
            }
        }
        Box(Modifier.fillMaxSize().statusBarsPadding()) { ListScrollBar(sb) { i -> if (sortable(r.kind)) tracks.getOrNull(i - 2)?.let(::songLetter) else null } }
    }
}

@Composable
fun AlbumScreen(nav: Nav, key: String) {
    val lib by AppState.library.collectAsState()
    val nowId = nowPlayingId()
    val a = lib.albums.firstOrNull { it.key == key } ?: run { Header("Album", { nav.back() }); return }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    FollowSong({ id -> a.tracks.indexOfFirst { it.id == id }.let { if (it < 0) -1 else it + 2 } }) { i -> list.bringIn(i) }
    Backdrop(Color(0xFF2A1F5C)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Header("", { nav.back() }) { RoundButton(I.Image, "Fix album art", { nav.go(Route.FixArt(a.key)) }) } }
            item {
                androidx.compose.runtime.LaunchedEffect(a.tracks) { Select.pool = a.tracks }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Scroll parallax: the cover moves at half speed, shrinks a little and fades as the songs come up.
                    ArtBox(a, 240.dp, 22.dp, Modifier.coverPlace("album:${a.key}", 22.dp).graphicsLayer {
                        val off = when (list.firstVisibleItemIndex) { 0 -> 0f; 1 -> list.firstVisibleItemScrollOffset.toFloat(); else -> size.height * 2 }
                        val p = (off / size.height).coerceIn(0f, 1f)
                        translationY = off * 0.5f
                        scaleX = 1f - 0.12f * p; scaleY = scaleX
                        alpha = 1f - 0.7f * p
                    })
                    Spacer(Modifier.height(18.dp))
                    Text(a.title, style = display(20.sp), modifier = Modifier.padding(horizontal = 24.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(listOf(a.artist, if (a.year > 0) a.year.toString() else "").filter { it.isNotBlank() }.joinToString(" · "), style = body(14.sp, color = C.TextMid))
                    Text("${a.tracks.size} songs · ${fmtTime(a.tracks.sumOf { it.durationMs })} · ${a.first.formatLabel}", style = mono(11.sp))
                    Spacer(Modifier.height(16.dp))
                    PlayShuffleRow(a.tracks)
                    Spacer(Modifier.height(10.dp))
                }
            }
            itemsIndexed(a.tracks, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, nowId == t.id, { Playback.playList(a.tracks, i, shuffle = false) }, songActions(nav, t), showArt = false, number = t.trackNo.takeIf { it > 0 } ?: (i + 1))
            }
        }
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    val lib by AppState.library.collectAsState()
    val nowId = nowPlayingId()
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val words = q.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
    val songs = remember(q, lib) { if (words.isEmpty()) emptyList() else lib.tracks.filter { t -> val s = "${t.title} ${t.artist} ${t.album}".lowercase(Locale.ROOT); words.all { it in s } }.take(80) }
    androidx.compose.runtime.LaunchedEffect(songs) { Select.pool = songs }
    val albums = remember(q, lib) { if (words.isEmpty()) emptyList() else lib.albums.filter { a -> val s = "${a.title} ${a.artist}".lowercase(Locale.ROOT); words.all { it in s } }.take(20) }
    Backdrop(Color(0xFF1B1F4A)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding()) {
            item {
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(I.Back, "Back", { nav.back() })
                    Spacer(Modifier.width(12.dp))
                    Row(Modifier.weight(1f).height(48.dp).recessed().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Ico(I.Search, C.TextMid, 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) {
                            if (q.isEmpty()) Text("Songs, albums, artists", style = body(15.sp, color = C.TextMid))
                            BasicTextField(q, { q = it }, singleLine = true, textStyle = body(15.sp), cursorBrush = SolidColor(C.Amber), modifier = Modifier.fillMaxWidth().focusRequester(focus))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (albums.isNotEmpty()) item {
                Text("Albums", style = display(14.sp, FontWeight.Medium), modifier = Modifier.padding(start = 20.dp, bottom = 10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(albums, key = { it.key }) { a -> AlbumCard(a, 116.dp) { nav.go(Route.AlbumDetail(a.key)) } }
                }
                Spacer(Modifier.height(14.dp))
            }
            if (songs.isNotEmpty()) item { Text("Songs", style = display(14.sp, FontWeight.Medium), modifier = Modifier.padding(start = 20.dp, bottom = 4.dp)) }
            itemsIndexed(songs, key = { _, t -> t.id }) { i, t -> TrackRow(t, nowId == t.id, { Playback.playList(songs, i, shuffle = false) }, songActions(nav, t)) }
        }
    }
}


data class LibTab(val label: String, val icon: String, val kind: String)

/** Every library tab, in the default order; people arrange and hide them (Arrange). */
val LIB_TABS = listOf(
    // Ways through the whole library, then what you played or added, then kinds of sound.
    LibTab("All songs", I.Note, "all"), LibTab("Albums", I.Album, "albums"), LibTab("Artists", I.Artist, "artists"), LibTab("Playlists", I.Playlist, "playlists"),
    LibTab("Folders", I.Folder, "folders"), LibTab("Genres", I.Genre, "genres"),
    LibTab("Recently added", I.Plus, "recent"), LibTab("Recently played", I.Clock, "played"), LibTab("Most played", I.Chart, "most"), LibTab("Top rated", I.Star, "top"),
    LibTab("Hi-Res", I.HiRes, "hires"), LibTab("Stereo", I.Stereo, "stereo"), LibTab("Surround", I.Surround, "surround"),
)

/**
 * The library on one screen: a title bar (search, settings), one row of tabs, and the list for
 * the chosen tab. Switching tabs cross-fades the list; albums and artists open their own pages.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun LibraryHub(nav: Nav) {
    val lib by AppState.library.collectAsState()
    val stats by AppState.stats.collectAsState()
    val nowId = nowPlayingId()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val set by AppState.settings.collectAsState()
    // Stereo and Surround only where there is surround: otherwise one is empty and the other is All songs again.
    val vis = remember(set.libraryTabs, set.hiddenTabs, lib) { LibTabs.visible(set).let { v -> if (lib.tracks.any { it.surround }) v else v.filter { it.kind != "stereo" && it.kind != "surround" }.ifEmpty { listOf(LIB_TABS.first()) } } }
    val curKind = vis.firstOrNull { it.kind == set.libraryTab }?.kind ?: vis.first().kind
    Backdrop(Color(0xFF1B1F4A), Color(0xFF3D5BFF)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Library", style = display(26.sp))
                    Text(
                        when {
                            refreshing -> "Reading your library again…"
                            lib.scanned -> "${lib.tracks.size} songs · ${lib.albums.size} albums"
                            else -> "Reading your library…"
                        },
                        style = body(12.sp, color = C.TextMid),
                    )
                }
                // Reads the library again (new or deleted songs); the icon turns while it works.
                val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "refresh")
                val angle by spin.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
                Box(Modifier.graphicsLayer { rotationZ = if (refreshing) angle else 0f }) {
                    RoundButton(I.Reset, "Refresh the library", {
                        if (!refreshing) { refreshing = true; scope.launch { runCatching { AppState.rescan(context) }; refreshing = false } }
                    })
                }
                Spacer(Modifier.width(10.dp))
                RoundButton(I.Search, "Search", { nav.go(Route.Search) })
                Spacer(Modifier.width(10.dp))
                RoundButton(I.Settings, "Settings", { nav.go(Route.Settings) })
            }
            UpdateBanner(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            // The chosen tab is in view, also after coming back from a page.
            val here = vis.indexOfFirst { it.kind == curKind }.coerceAtLeast(0); val tabs = androidx.compose.foundation.lazy.rememberLazyListState((here - 1).coerceAtLeast(0))
            androidx.compose.runtime.LaunchedEffect(here) { val i = tabs.layoutInfo.visibleItemsInfo.firstOrNull { it.index == here }; if (i == null || i.offset < 0 || i.offset + i.size > tabs.layoutInfo.viewportEndOffset) tabs.animateScrollToItem((here - 1).coerceAtLeast(0)) }
            LazyRow(state = tabs, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vis, key = { it.kind }) { t ->
                    val on = t.kind == curKind
                    val shape = RoundedCornerShape(20.dp)
                    Row(
                        Modifier.height(40.dp)
                            .then(if (on) Modifier.amberSelected(shape) else Modifier.raised(shape, 4.dp))
                            .clip(shape)
                            .combinedClickable(onClick = { AppState.update { it.copy(libraryTab = t.kind) } }, onLongClick = { Arrange.open = true })
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ico(t.icon, if (on) C.AmberText else C.TextMid, 15.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(t.label, style = body(13.sp, FontWeight.Bold, if (on) C.AmberText else C.TextHi))
                    }
                }
                item(key = "arrange") {
                    val shape = RoundedCornerShape(20.dp)
                    Row(
                        Modifier.height(40.dp).border(1.dp, C.Amber.copy(alpha = 0.45f), shape).clip(shape)
                            .clickable { Arrange.open = true }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ico(I.Pencil, C.AmberText, 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Arrange", style = body(13.sp, FontWeight.Bold, C.AmberText))
                    }
                }
            }
            androidx.compose.animation.AnimatedContent(
                targetState = curKind,
                transitionSpec = {
                    val dir = vis.indexOfFirst { it.kind == targetState } - vis.indexOfFirst { it.kind == initialState }
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(260)) { if (dir > 0) it / 3 else -it / 3 }) togetherWith
                        (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(260)) { if (dir > 0) -it / 3 else it / 3 })
                },
                modifier = Modifier.weight(1f),
                label = "library tab",
            ) { tab ->
                when (tab) {
                    "playlists" -> PlaylistsList(nav)
                    "albums" -> AlbumGrid(nav, lib, PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp))
                    "artists" -> ArtistGrid(nav, lib)
                    "folders" -> FolderTab(nav, lib)
                    "genres" -> GroupList(nav, "genres", lib)
                    else -> {
                        val kind = tab
                        val sort = AppState.settings.collectAsState().value.let { it.songSort + it.songSortDesc }
                        // Surround: all of it, or one layout (5.1, 7.1…).
                        val layouts = remember(lib, kind) { if (kind == "surround") lib.tracks.filter { it.surround }.groupingBy { it.channels }.eachCount().toSortedMap() else emptyMap() }
                        var picked by androidx.compose.runtime.saveable.rememberSaveable(kind) { mutableStateOf(0) }
                        val layout = if (picked in layouts) picked else 0
                        val tracks = remember(lib, stats, kind, sort, layout) { tracksFor(kind, if (layout > 0) "$layout" else "", lib, stats) }
                        androidx.compose.runtime.LaunchedEffect(tracks) { Select.pool = tracks }
                        // Pinch to resize (Poweramp's sizes); every song tab shares one size.
                        ZoomPane(
                            kind, tracks.size, { tracks[it].id },
                            { i ->
                                val t = tracks[i]
                                ZItem(
                                    "s${t.id}", t.title, t.artist, songMeta(t, stats[t.id]?.plays ?: 0), t.hiRes,
                                    playing = nowId == t.id, picked = t.id in Select.ids,
                                    onClick = { if (Select.active) Select.toggle(t) else { CoverFlight.tapped = t; Playback.playList(tracks, i, shuffle = false); nav.go(Route.Player) } },
                                    onLong = { Select.toggle(t) }, actions = songActions(nav, t),
                                    pic = { m, s, c -> ArtBox(albumOf(t), s, c, m) },
                                )
                            },
                            header = { inset -> Column { if (layouts.size > 1) LayoutChips(layouts, layout, inset) { picked = it }; SongsHeader(kind, tracks, inset) } },
                            letter = { i -> if (sortable(kind)) tracks.getOrNull(i)?.let(::songLetter) else null },
                        )
                    }
                }
            }
        }
        if (Arrange.open) ArrangeTabs()
    }
}

/** Artists or folders as a list; each opens its songs. */
@Composable
internal fun GroupList(nav: Nav, kind: String, lib: LibraryData) {
    val groups: List<Pair<String, Int>> = remember(lib.tracks, kind) {
        when (kind) {
            "artists" -> lib.tracks.flatMap { t -> Library.splitArtists(t.artist).map { it to t } }.groupBy({ it.first }, { it.second }).map { it.key to it.value.size }
            "genres" -> lib.tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre }.map { it.key to it.value.size }
            else -> lib.tracks.groupBy { it.folder }.map { it.key to it.value.size }
        }.let { g -> Abc.sort(g, { it.first }) }
    }
    val sb = androidx.compose.foundation.lazy.rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = sb, contentPadding = PaddingValues(bottom = 24.dp)) {
        items(groups, key = { it.first }) { (name, n) ->
            val label = if (kind == "folders") name.substringAfterLast('/') else name
            Row(
                Modifier.fillMaxWidth().clickable { nav.go(Route.Tracks(label, kind.removeSuffix("s"), name)) }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).raised(RoundedCornerShape(14.dp), 5.dp), contentAlignment = Alignment.Center) {
                    Ico(when (kind) { "artists" -> I.Artist; "genres" -> I.Genre; else -> I.Folder }, C.AmberText, 20.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = body(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (kind == "folders") Storages.pretty(name) else "$n song${if (n == 1) "" else "s"}", style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("$n", style = mono(12.sp))
            }
        }
    }
    ListScrollBar(sb) { i -> groups.getOrNull(i)?.first?.let { if (kind == "folders") letterOf(it.substringAfterLast('/')) else letterOf(it) } }
    }
}

/** Song count, sort and Play / Shuffle above the songs (list or grid). */
/** "All · 5.1 · 7.1": which surround layout the list shows, each with its number of songs. */
@Composable
private fun LayoutChips(layouts: Map<Int, Int>, now: Int, inset: androidx.compose.ui.unit.Dp, pick: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
        item { Chip("All ${layouts.values.sum()}", now == 0) { pick(0) } }
        items(layouts.toList(), key = { it.first }) { (ch, n) -> Chip("${Channels.name(ch)} · $n", now == ch) { pick(ch) } }
    }
}

@Composable
private fun SongsHeader(kind: String, tracks: List<Track>, inset: androidx.compose.ui.unit.Dp) {
    Column {
        if (tracks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = inset, end = (inset - 8.dp).coerceAtLeast(0.dp), bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${tracks.size} song${if (tracks.size == 1) "" else "s"} · ${fmtTime(tracks.sumOf { it.durationMs })}", style = body(12.sp, color = C.TextMid), modifier = Modifier.weight(1f))
                if (sortable(kind) && tracks.size > 1) SortChip()
            }
            PlayShuffleRow(tracks, inset)
            Spacer(Modifier.height(8.dp))
        } else Text(
            when (kind) { "top" -> "Rate songs 4 or 5 stars on the player to see them here."; "most", "played" -> "Songs you play show up here."; "surround" -> "No surround songs (5.1, 7.1…) in your library."; else -> "Nothing here yet." },
            style = body(14.sp, color = C.TextMid), modifier = Modifier.padding(20.dp),
        )
    }
}
