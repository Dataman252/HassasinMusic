package com.hassasin.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * The artist's photo, from Deezer's public artist search (no account needed), matched by name and kept on the
 * phone. Online look-ups follow the "Wi-Fi only" setting. A long press on the photo shows the next match.
 */
object ArtistPhoto {
    private const val TAG = "ArtistPhoto"
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val lock = Mutex()

    private fun dir(): File = File(AppState.appContext.filesDir, "artist-photos").apply { mkdirs() }
    private fun base(name: String): File {
        val id = MessageDigest.getInstance("MD5").digest(name.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir(), id)
    }

    fun cached(name: String): Bitmap? = memory.get(name)

    /** The photo: from memory, from the phone, or looked up now. Null when none is found (or offline). */
    suspend fun get(name: String): Bitmap? {
        memory.get(name)?.let { return it }
        val b = base(name)
        // Saved photos load straight away; only look-ups online wait their turn.
        withContext(Dispatchers.IO) { File(b.path + ".jpg").takeIf { it.isFile }?.let { decode(it) } }?.let { memory.put(name, it); return it }
        // A failed look-up is tried again after a week.
        val none = File(b.path + ".none")
        if (withContext(Dispatchers.IO) { none.isFile && System.currentTimeMillis() - none.lastModified() < 7L * 24 * 3600 * 1000 }) return null
        return lock.withLock {
            memory.get(name) ?: withContext(Dispatchers.IO) {
                val got = fetch(name, 0)
                // Deezer allows about ten look-ups a second; stay well under it.
                kotlinx.coroutines.delay(150)
                got?.also { memory.put(name, it) } ?: run { if (online()) runCatching { none.createNewFile() }; null }
            }
        }
    }

    /** The next match for this name (long press). Wraps around; null when there is only one or none. */
    suspend fun next(name: String): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            val idx = File(base(name).path + ".idx")
            val n = (runCatching { idx.readText().trim().toInt() }.getOrDefault(0)) + 1
            fetch(name, n)?.also { memory.put(name, it) }
        }
    }

    private fun online(): Boolean = Net.allowed(AppState.appContext, AppState.settings.value.onlineOnWifiOnly)

    private suspend fun fetch(name: String, want: Int): Bitmap? {
        if (!online()) return null
        val (code, body) = Net.get("https://api.deezer.com/search/artist?limit=10&q=" + URLEncoder.encode(name, "UTF-8"), retries = 1)
        if (code != 200 || body == null) return null
        val urls = runCatching {
            val arr = JSONObject(body).optJSONArray("data") ?: return null
            (0 until arr.length()).map { arr.getJSONObject(it) }
                .filter { ArtRepo.similarity(name, it.optString("name")) > 0.8 }
                .map { it.optString("picture_xl") }
                // Deezer's stand-in for "no photo" has an empty picture id ("/artist//").
                .filter { it.isNotBlank() && !it.contains("/artist//") }
                .distinct()
        }.getOrDefault(emptyList())
        if (urls.isEmpty()) return null
        val i = want % urls.size
        if (want > 0 && urls.size == 1) return null
        val bytes = Net.bytes(urls[i]) ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return null
        val b = base(name)
        runCatching {
            File(b.path + ".jpg").writeBytes(bytes)
            File(b.path + ".idx").writeText(i.toString())
            File(b.path + ".none").delete()
        }.onFailure { Log.w(TAG, "save: ${it.message}") }
        return bmp
    }

    private fun decode(f: File): Bitmap? = runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull()
}

/**
 * An artist: their photo across the top (it moves at half the scroll speed and darkens as the list comes up),
 * name and counts, Play / Shuffle, their albums, then every song.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArtistScreen(nav: Nav, r: Route.Tracks) {
    val lib by AppState.library.collectAsState()
    val stats by AppState.stats.collectAsState()
    val st by Playback.state.collectAsState()
    val sort = AppState.settings.collectAsState().value.let { it.songSort + it.songSortDesc }
    val tracks = remember(lib, stats, r, sort) { tracksFor("artist", r.arg, lib, stats) }
    LaunchedEffect(tracks) { Select.pool = tracks }
    val albums = remember(lib, tracks) {
        val keys = tracks.map { it.albumKey }.toSet()
        lib.albums.filter { it.key in keys }.sortedByDescending { it.year }
    }
    // The album played most stands in while the photo loads, or when there is none.
    val topAlbum = remember(albums, stats) { albums.maxByOrNull { a -> a.tracks.sumOf { stats[it.id]?.plays ?: 0 } } }
    var photo by remember(r.arg) { mutableStateOf(ArtistPhoto.cached(r.arg)) }
    var stand by remember(topAlbum?.key) { mutableStateOf(topAlbum?.let { ArtRepo.cachedBitmap(it) }) }
    LaunchedEffect(r.arg) { if (photo == null) photo = ArtistPhoto.get(r.arg) }
    LaunchedEffect(topAlbum?.key) { if (stand == null) stand = topAlbum?.let { ArtRepo.bitmap(it, 600) } }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val heroDp = 360.dp

    Backdrop(Color(0xFF1B1F4A)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "hero") {
                Box(
                    Modifier.fillMaxWidth().height(heroDp)
                        .combinedClickable(onClick = {}, onLongClick = {
                            Haptics.click()
                            scope.launch { ArtistPhoto.next(r.arg)?.let { photo = it } }
                        }),
                ) {
                    // Scroll parallax: the picture moves at half speed, zooms in a touch and darkens.
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val off = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else size.height
                        val p = (off / size.height).coerceIn(0f, 1f)
                        translationY = off * 0.5f
                        scaleX = 1f + 0.12f * p; scaleY = scaleX
                        alpha = 1f - 0.55f * p
                    }) {
                        val pic = photo
                        val alt = stand
                        when {
                            pic != null -> Image(pic.asImageBitmap(), r.arg, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            alt != null -> Image(alt.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(24.dp))
                            else -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2A2350), Color(0xFF101226)))))
                        }
                    }
                    // Fades the photo into the page so the name reads on any picture.
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.3f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color(0xF20B0D1C))))
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, end = 22.dp, bottom = 18.dp)) {
                        Text("ARTIST", style = mono(10.sp, FontWeight.Bold, C.AmberText))
                        Spacer(Modifier.height(4.dp))
                        Text(r.arg, style = display(34.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            listOfNotNull(
                                "${albums.size} album${if (albums.size == 1) "" else "s"}",
                                "${tracks.size} song${if (tracks.size == 1) "" else "s"}",
                                fmtTime(tracks.sumOf { it.durationMs }),
                            ).joinToString(" · "),
                            style = body(13.sp, color = C.TextMid),
                        )
                    }
                }
            }
            item(key = "play") {
                Spacer(Modifier.height(6.dp))
                if (tracks.isNotEmpty()) PlayShuffleRow(tracks)
                Spacer(Modifier.height(16.dp))
            }
            if (albums.isNotEmpty()) item(key = "albums") {
                Text("Albums", style = display(15.sp, FontWeight.Medium), modifier = Modifier.padding(start = 20.dp, bottom = 10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(albums, key = { it.key }) { a -> AlbumCard(a, 128.dp) { nav.go(Route.AlbumDetail(a.key)) } }
                }
                Spacer(Modifier.height(18.dp))
            }
            item(key = "songs") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Songs", style = display(15.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
                    if (tracks.size > 1) SortChip()
                }
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                TrackRow(t, st.current?.id == t.id, { Playback.playList(tracks, i, shuffle = false) }, songActions(nav, t))
            }
        }
        ListScrollBar(list) { i -> tracks.getOrNull(i - (if (albums.isNotEmpty()) 4 else 3))?.let(::songLetter) }
        // The top bar: back button always, the name fades in once the photo has scrolled away.
        Row(Modifier.fillMaxWidth().drawBehind {
                val a = if (list.firstVisibleItemIndex > 0) 1f else ((list.firstVisibleItemScrollOffset - 220.dp.toPx()) / 80.dp.toPx()).coerceIn(0f, 1f)
                drawRect(Color(0xF00B0D1C), alpha = a)
            }.statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(I.Back, "Back", { nav.back() })
            Spacer(Modifier.width(12.dp))
            Text(r.arg, style = display(18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).graphicsLayer {
                    alpha = if (list.firstVisibleItemIndex > 0) 1f else ((list.firstVisibleItemScrollOffset - 220.dp.toPx()) / 80.dp.toPx()).coerceIn(0f, 1f)
                })
        }
    }
}

/** Every artist as a photo tile with their name, most songs first, like the Albums grid. */
@Composable
fun ArtistGrid(nav: Nav, lib: LibraryData) {
    val groups = remember(lib.tracks) {
        val byArtist = lib.tracks.flatMap { t -> Library.splitArtists(t.artist).map { it to t } }.groupBy({ it.first }, { it.second })
        // The artists with the most songs first; equal counts A→Z.
        Abc.sort(byArtist.map { (name, ts) -> Triple(name, ts.size, ts.first().albumKey) }, { it.first }).sortedByDescending { it.second }
    }
    val albums = remember(lib.albums) { lib.albums.associateBy { it.key } }
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Fixed(AppState.settings.collectAsState().value.artistCols.coerceIn(1, 4)), state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 22.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            gridItems(groups, key = { it.first }) { (name, n, albumKey) ->
                ArtistCard(name, n, albums[albumKey]) { nav.go(Route.Tracks(name, "artist", name)) }
            }
        }
        GridScrollBar(state)
    }
}

@Composable
private fun ArtistCard(name: String, songs: Int, album: Album?, onClick: () -> Unit) {
    val photo by androidx.compose.runtime.produceState(ArtistPhoto.cached(name), name) { if (value == null) value = ArtistPhoto.get(name) }
    val cover by androidx.compose.runtime.produceState(album?.let { ArtRepo.cachedBitmap(it) }, album?.key, photo == null) {
        if (value == null && photo == null && album != null) value = ArtRepo.bitmap(album, 300)
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).shadow(10.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF2A2350), Color(0xFF101226)))),
            contentAlignment = Alignment.Center,
        ) {
            val p = photo; val c = cover
            when {
                p != null -> Image(p.asImageBitmap(), name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                // No photo yet: their album cover, softened so it reads as a stand-in.
                c != null -> {
                    Image(c.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f })
                    Text(initials(name), style = display(26.sp))
                }
                else -> Text(initials(name), style = display(26.sp, color = C.AmberText))
            }
            // A glassy sheen, like the album covers.
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent), end = androidx.compose.ui.geometry.Offset(200f, 200f))))
        }
        Spacer(Modifier.height(8.dp))
        Text(name, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
        Text("$songs song${if (songs == 1) "" else "s"}", style = body(11.sp, color = C.TextMid))
    }
}

private fun initials(name: String): String =
    name.split(' ', '-', '.').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "#" }
