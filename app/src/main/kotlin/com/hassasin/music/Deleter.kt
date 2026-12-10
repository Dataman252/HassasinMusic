package com.hassasin.music

import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Songs picked with a long press in a song list. */
object Select {
    var ids by mutableStateOf<Set<Long>>(emptySet())
    /** The list on screen, for "Select all". */
    var pool by mutableStateOf<List<Track>>(emptyList())
    val active get() = ids.isNotEmpty()
    fun toggle(t: Track) { ids = if (t.id in ids) ids - t.id else ids + t.id }
    fun clear() { ids = emptySet() }
    fun tracks(): List<Track> = AppState.library.value.tracks.filter { it.id in ids }
}

/** Deleting song files from the phone (not just from the library). */
object Deleter {
    private const val TAG = "Deleter"
    var pending by mutableStateOf<List<Track>>(emptyList())
    var note by mutableStateOf("")

    fun ask(tracks: List<Track>) { if (tracks.isNotEmpty()) { note = ""; pending = tracks } }

    /** True while MediaStore still lists the song (so the file is still there). */
    fun stillThere(context: Context, t: Track): Boolean = runCatching {
        context.contentResolver.query(TagWriter.uriOf(t), arrayOf(MediaStore.Audio.Media._ID), null, null, null)?.use { it.count > 0 } ?: false
    }.getOrDefault(true)

    /** After Android's answer: drop the songs that are really gone; say what happened. */
    fun finish(context: Context, tracks: List<Track>) {
        val left = tracks.filter { stillThere(context, it) }
        val gone = tracks - left.toSet()
        gone.forEach { Playback.forget(it.id); AppState.forgetTrack(it.id) }
        Select.ids = Select.ids - gone.map { it.id }.toSet()
        Log.i(TAG, "asked ${tracks.size}, deleted ${gone.size}, still there ${left.size}")
        note = when {
            left.isEmpty() -> if (gone.size == 1) "Deleted from the phone" else "${gone.size} songs deleted from the phone"
            gone.isEmpty() -> "Not deleted: Android kept the file${if (left.size == 1) "" else "s"}"
            else -> "${gone.size} deleted, ${left.size} not deleted"
        }
        pending = emptyList()
    }
}

/** The confirmation, then Android's own delete request; shown over every screen. */
@Composable
fun DeleteDialog() {
    val context = LocalContext.current
    val songs = Deleter.pending
    var waiting by remember(songs) { mutableStateOf(false) }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val list = Deleter.pending
        Log.i("Deleter", "Android answered ${r.resultCode}")
        if (r.resultCode == Activity.RESULT_OK && Build.VERSION.SDK_INT < 30)
            list.forEach { t -> runCatching { context.contentResolver.delete(TagWriter.uriOf(t), null, null) } }
        if (r.resultCode == Activity.RESULT_OK) Deleter.finish(context, list)
        else { Deleter.note = "Not deleted"; Deleter.pending = emptyList() }
    }
    fun start() {
        waiting = true
        val uris = songs.map { TagWriter.uriOf(it) }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val pi = MediaStore.createDeleteRequest(context.contentResolver, uris)
                allow.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                return
            }
            songs.forEach { t -> context.contentResolver.delete(TagWriter.uriOf(t), null, null) }
            Deleter.finish(context, songs)
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 29 && e is android.app.RecoverableSecurityException)
                allow.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            else { Log.w("Deleter", "refused", e); Deleter.finish(context, songs) }
        } catch (e: Exception) {
            Log.w("Deleter", "failed", e)
            Deleter.note = "Not deleted: ${e.javaClass.simpleName}"
            Deleter.pending = emptyList()
        }
    }

    // A short line after the result, tap to close.
    if (songs.isEmpty()) {
        if (Deleter.note.isNotBlank()) Box(Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.BottomCenter) {
            Text(Deleter.note, style = body(14.sp, FontWeight.SemiBold, if (Deleter.note.startsWith("Not") || Deleter.note.contains("not")) C.Limit else C.TextHi),
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1E2A)).clickable { Deleter.note = "" }.padding(horizontal = 18.dp, vertical = 12.dp))
            androidx.compose.runtime.LaunchedEffect(Deleter.note) { kotlinx.coroutines.delay(4000); Deleter.note = "" }
        }
        return
    }
    BackHandler { Deleter.pending = emptyList() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (!waiting) Deleter.pending = emptyList() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().raised(RoundedCornerShape(24.dp)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(C.Limit.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) { Ico(I.Trash, C.Limit, 18.dp) }
                Spacer(Modifier.width(12.dp))
                Text(if (songs.size == 1) "Delete from phone?" else "Delete ${songs.size} songs from phone?", style = display(20.sp))
            }
            Text(
                if (songs.size == 1) ArtRepo.cleanSongTitle(songs[0].title).ifBlank { songs[0].title }
                else songs.take(3).joinToString(", ") { it.title } + if (songs.size > 3) " and ${songs.size - 3} more" else "",
                style = body(14.sp, FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text("The file${if (songs.size == 1) " is" else "s are"} removed from the phone's storage, for every app, not just from this library. This can't be undone. Android asks you once more.",
                style = body(13.sp, color = C.TextMid))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (waiting) "Waiting for Android…" else "Delete permanently", style = body(14.sp, FontWeight.Bold, Color.White),
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(C.Limit.copy(alpha = if (waiting) 0.4f else 0.9f)).clickable(enabled = !waiting) { start() }.padding(horizontal = 16.dp, vertical = 11.dp))
                Text("Cancel", style = body(14.sp, FontWeight.Bold, C.TextHi),
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.08f)).clickable { Deleter.pending = emptyList() }.padding(horizontal = 16.dp, vertical = 11.dp))
            }
        }
    }
}

/** Shown while songs are picked: how many, Select all, Add to playlist, Delete, close. */
@Composable
fun SelectionBar() {
    if (!Select.active) return
    BackHandler { Select.clear() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Color(0xFF171925))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${Select.ids.size} selected", style = display(17.sp), modifier = Modifier.weight(1f))
                val all = Select.pool.isNotEmpty() && Select.pool.all { it.id in Select.ids }
                if (Select.pool.isNotEmpty()) Chip(if (all) "Select none" else "Select all", false) {
                    Select.ids = if (all) Select.ids - Select.pool.map { it.id }.toSet() else Select.ids + Select.pool.map { it.id }
                }
                Spacer(Modifier.width(8.dp))
                PlainIconButton(I.Close, "Stop selecting", { Select.clear() }, filled = false)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Play next", false) { Select.tracks().asReversed().forEach { Playback.playNext(it) }; Select.clear() }
                Chip("Add to playlist", false) { AddToPlaylist.songs = Select.tracks() }
                Text("Delete", style = body(13.sp, FontWeight.Bold, Color.White),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(C.Limit.copy(alpha = 0.9f)).clickable { Deleter.ask(Select.tracks()) }.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}
