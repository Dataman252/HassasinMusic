package com.hassasin.music

import android.os.storage.StorageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale

/** Where a song lives: the phone's own storage, an SD card, or a USB drive. */
object Storages {
    data class Vol(val root: String, val name: String, val kind: String)

    private val cache = HashMap<String, Vol>()
    private val ROOT = Regex("^(/storage/emulated/\\d+|/storage/[^/]+|/mnt/media_rw/[^/]+)")

    fun rootOf(path: String): String = ROOT.find(path)?.value ?: "/"

    /** The storage a folder sits on, named the way the phone names it ("SanDisk SD card"). */
    fun vol(root: String): Vol = synchronized(cache) {
        cache.getOrPut(root) {
            val ctx = runCatching { AppState.appContext }.getOrNull()
            val v = runCatching { ctx?.getSystemService(StorageManager::class.java)?.getStorageVolume(File(root)) }.getOrNull()
            val desc = runCatching { if (ctx != null) v?.getDescription(ctx) else null }.getOrNull().orEmpty().trim()
            val internal = root.startsWith("/storage/emulated") || (v != null && v.isPrimary && !v.isRemovable)
            val usb = !internal && desc.contains("usb", ignoreCase = true)
            when {
                internal -> Vol(root, "Internal storage", "internal")
                usb -> Vol(root, desc.ifBlank { "USB drive" }, "usb")
                else -> Vol(root, desc.ifBlank { "SD card" }, "sd")
            }
        }
    }

    /** "SD card › Music/Arijit" for a folder; the phone's own storage needs no prefix. */
    fun pretty(folder: String): String {
        val root = rootOf(folder)
        val rel = folder.removePrefix(root).trimStart('/')
        val v = vol(root)
        return if (v.kind == "internal") rel.ifBlank { v.name } else if (rel.isBlank()) v.name else "${v.name} › $rel"
    }

    fun icon(kind: String) = when (kind) { "internal" -> I.Phone; "usb" -> I.Plug; else -> I.SdCard }
}

/** One folder in the tree, with everything under it counted. */
private data class Node(val path: String, val name: String, val songs: Int, val folders: Int)

/** The folders directly inside [parent], each with its song count (subfolders included). */
private fun childrenOf(tracks: List<Track>, parent: String): List<Node> {
    val pre = "$parent/"
    val songs = HashMap<String, Int>()
    val subs = HashMap<String, HashSet<String>>()
    for (t in tracks) {
        val f = t.folder
        if (!f.startsWith(pre)) continue
        val rest = f.substring(pre.length)
        val seg = rest.substringBefore('/')
        songs[seg] = (songs[seg] ?: 0) + 1
        if (rest.contains('/')) subs.getOrPut(seg) { HashSet() }.add(rest.substringAfter('/').substringBefore('/'))
    }
    return songs.map { (seg, n) -> Node("$pre$seg", seg, n, subs[seg]?.size ?: 0) }.let { n -> Abc.sort(n, { it.name }) }
}

private fun under(tracks: List<Track>, p: String) = tracks.filter { it.folder == p || it.folder.startsWith("$p/") }

/** The open folder in the Folders tree (null = the list of storages); saved, so it survives a restart. */
private var folderPath: String?
    get() = AppState.settings.value.folderPath.ifBlank { null }
    set(v) { AppState.update { it.copy(folderPath = v.orEmpty()) } }

/**
 * Folders, the USB Audio Player Pro way: first the storages (Internal storage, SD card, USB drive),
 * then a real folder tree with a path bar. Back goes up one folder. "List" keeps the old flat list.
 */
@Composable
fun FolderTab(nav: Nav, lib: LibraryData) {
    val set = AppState.settings.collectAsState().value
    val tree = set.folderTree
    val p = set.folderPath.ifBlank { null }
    BackHandler(enabled = tree && p != null && LocalPageLive.current) { folderPath = up(p!!) }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Tree", tree) { AppState.update { it.copy(folderTree = true) } }
            Chip("List", !tree) { AppState.update { it.copy(folderTree = false) } }
        }
        if (!tree) GroupList(nav, "folders", lib)
        // In and out of folders in depth, like the pages: a folder grows out of the one it lies in.
        else androidx.compose.animation.AnimatedContent(p, transitionSpec = {
            val deeper = (targetState?.length ?: 0) > (initialState?.length ?: 0); val move = androidx.compose.animation.core.spring<Float>(1f, 300f)
            androidx.compose.animation.ContentTransform(
                androidx.compose.animation.scaleIn(move, if (deeper) 0.82f else 1.2f) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240)),
                androidx.compose.animation.scaleOut(move, if (deeper) 1.2f else 0.82f) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180)),
                targetContentZIndex = (targetState?.length ?: 0).toFloat(), sizeTransform = null,
            )
        }, label = "folder") { at ->
            if (at == null || lib.tracks.none { it.folder == at || it.folder.startsWith("$at/") }) StorageList(lib)
            else FolderView(nav, lib, at)
        }
    }
}

private fun up(p: String): String? {
    val root = Storages.rootOf(p)
    if (p == root || p.length <= root.length) return null
    return p.substringBeforeLast('/').takeIf { it.length >= root.length }
}

@Composable
private fun StorageList(lib: LibraryData) {
    val vols = remember(lib.tracks) {
        lib.tracks.groupBy { Storages.rootOf(it.folder) }.map { (root, ts) -> Triple(Storages.vol(root), ts.size, ts.map { it.folder }.distinct().size) }
            .sortedWith(compareBy({ when (it.first.kind) { "internal" -> 0; "sd" -> 1; else -> 2 } }, { it.first.name }))
    }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (vols.isEmpty()) item { Text(if (lib.scanned) "No music found yet." else "Reading your library…", style = body(14.sp, color = C.TextMid)) }
        items(vols, key = { it.first.root }) { (v, n, f) ->
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier.fillMaxWidth().raised(shape, 6.dp).clickable { folderPath = v.root }.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(52.dp).recessed(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) { Ico(Storages.icon(v.kind), C.AmberText, 24.dp) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.name, style = body(16.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$n song${if (n == 1) "" else "s"} · $f folder${if (f == 1) "" else "s"}", style = body(12.sp, color = C.TextMid))
                }
                Ico("M9 6l6 6-6 6", C.TextMid, 18.dp)
            }
        }
    }
}

@Composable
private fun FolderView(nav: Nav, lib: LibraryData, p: String) {
    val stats by AppState.stats.collectAsState()
    val nowId = nowPlayingId()
    val sort = AppState.settings.collectAsState().value.let { it.songSort + it.songSortDesc }
    val subs = remember(lib.tracks, p) { childrenOf(lib.tracks, p) }
    val songs = remember(lib, stats, p, sort) { tracksFor("folder", p, lib, stats) }
    val all = remember(lib, stats, p, sort) { folderQueue(under(lib.tracks, p)) }
    LaunchedEffect(songs) { Select.pool = songs }
    val root = Storages.rootOf(p)
    val crumbs = remember(p) {
        val rel = p.removePrefix(root).trim('/')
        listOf(Storages.vol(root).name to root) + (if (rel.isEmpty()) emptyList() else rel.split('/').runningReduce { a, b -> "$a/$b" }.map { it.substringAfterLast('/') to "$root/$it" })
    }
    val sb = androidx.compose.foundation.lazy.rememberLazyListState()
    FollowSong({ id -> songs.indexOfFirst { it.id == id }.let { if (it < 0) -1 else it + 1 + subs.size } }) { i -> sb.bringIn(i) }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = sb, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                item {
                    Text("Storages", style = body(13.sp, FontWeight.SemiBold, C.TextMid),
                        modifier = Modifier.clip10().clickable { folderPath = null }.padding(horizontal = 6.dp, vertical = 6.dp))
                }
                itemsIndexed(crumbs) { i, (name, path) ->
                    Text("›", style = body(13.sp, color = C.TextMid))
                    val last = i == crumbs.lastIndex
                    Text(name, style = body(13.sp, if (last) FontWeight.Bold else FontWeight.SemiBold, if (last) C.AmberText else C.TextHi), maxLines = 1,
                        modifier = Modifier.clip10().clickable(enabled = !last) { folderPath = path }.padding(horizontal = 6.dp, vertical = 6.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${all.size} song${if (all.size == 1) "" else "s"} · ${fmtTime(all.sumOf { it.durationMs })}${if (subs.isNotEmpty()) " · with subfolders" else ""}",
                    style = body(12.sp, color = C.TextMid), modifier = Modifier.weight(1f))
                if (songs.size > 1) SortChip()
            }
            if (all.isNotEmpty()) { PlayShuffleRow(all); Spacer(Modifier.height(8.dp)) }
        }
        items(subs, key = { "d:" + it.path }) { n ->
            Row(
                Modifier.fillMaxWidth().clickable { folderPath = n.path }.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).raised(RoundedCornerShape(14.dp), 5.dp), contentAlignment = Alignment.Center) { Ico(I.Folder, C.AmberText, 20.dp) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(n.name, style = body(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${n.songs} song${if (n.songs == 1) "" else "s"}${if (n.folders > 0) " · ${n.folders} folder${if (n.folders == 1) "" else "s"}" else ""}", style = body(12.sp, color = C.TextMid))
                }
                Ico("M9 6l6 6-6 6", C.TextMid, 16.dp)
            }
        }
        itemsIndexed(songs, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, nowId == t.id, { CoverFlight.tapped = t; Playback.playList(songs, i, shuffle = false); nav.go(Route.Player) }, songActions(nav, t))
        }
    }
    ListScrollBar(sb) { i -> val k = i - 1 - subs.size; if (k < 0) subs.getOrNull(i - 1)?.name?.let(::letterOf) else songs.getOrNull(k)?.let(::songLetter) }
    }
}

private fun Modifier.clip10() = this.clip(RoundedCornerShape(10.dp))
