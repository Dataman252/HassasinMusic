package com.hassasin.music

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

data class Track(
    val id: Long,
    val uri: Uri,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val durationMs: Long,
    val trackNo: Int,
    val discNo: Int,
    val year: Int,
    val mime: String,
    val sizeBytes: Long,
    val dateAdded: Long,
    val bitrate: Int,
    /** From the file's own header where we can read it (FLAC, WAV); 0 = unknown. */
    val sampleRate: Int,
    val bits: Int,
    /** Sound channels in the file: 1 mono, 2 stereo, 6 = 5.1, 8 = 7.1; 0 = could not be read. */
    val channels: Int = 0,
) {
    val folder: String get() = File(path).parent ?: ""
    val folderName: String get() = File(folder).name
    val albumKey: String get() = albumKeyOf(albumArtist.ifBlank { artist }, album, folder)
    val ext: String get() = path.substringAfterLast('.', "").uppercase(Locale.ROOT)
    val hiRes: Boolean get() = sampleRate > 48000 || bits > 16
    val surround: Boolean get() = channels > 2
    val formatLabel: String
        get() = buildString {
            append(ext.ifBlank { mime.substringAfter('/').uppercase(Locale.ROOT) })
            if (bits == 1 && sampleRate > 0) append(" DSD${sampleRate / 44100}")
            else if (bits > 0 && sampleRate > 0) append(" ${bits}/${khz(sampleRate)}")
            else if (bitrate > 0) append(" ${bitrate / 1000} kbps")
        }
}

data class Album(val key: String, val title: String, val artist: String, val year: Int, val tracks: List<Track>) {
    val first get() = tracks.first()
    val hiRes get() = tracks.any { it.hiRes }
}

fun khz(hz: Int): String = if (hz % 1000 == 0) "${hz / 1000}" else "%.1f".format(Locale.ROOT, hz / 1000.0)

fun albumKeyOf(artist: String, album: String, folder: String): String {
    val a = album.trim().lowercase(Locale.ROOT)
    // Untagged files: each folder is its own "album".
    return if (a.isBlank() || a == "<unknown>") "folder:$folder" else "${artist.trim().lowercase(Locale.ROOT)}|$a"
}

/** Names for a file's channel layout. */
object Channels {
    /** "Stereo", "5.1", "7.1"… */
    fun name(n: Int): String = when (n) {
        0 -> "Unknown"; 1 -> "Mono"; 2 -> "Stereo"; 3 -> "3.0"; 4 -> "4.0"; 5 -> "5.0"; 6 -> "5.1"; 7 -> "6.1"; 8 -> "7.1"
        else -> "$n channels"
    }

    /** "7.1 surround (8 channels)" for the details. */
    fun long(n: Int): String = when {
        n <= 0 -> "Unknown"; n == 1 -> "Mono (1 channel)"; n == 2 -> "Stereo (2 channels)"; n > 8 -> "Surround ($n channels)"
        else -> "${name(n)} surround ($n channels)"
    }

    /** The name only where a song is not ordinary stereo: the tag on song rows. */
    fun tag(n: Int): String? = if (n == 1 || n > 2) name(n) else null
}

object Library {
    private const val TAG = "Library"

    fun scan(context: Context, settings: AppSettings): List<Track> {
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATA,
        )
        if (Build.VERSION.SDK_INT >= 30) cols += listOf(
            MediaStore.Audio.Media.ALBUM_ARTIST, MediaStore.Audio.Media.GENRE, MediaStore.Audio.Media.BITRATE,
            MediaStore.Audio.Media.DISC_NUMBER,
        )
        val out = mutableListOf<Track>()
        val hidden = settings.hiddenFolders.map { it.lowercase(Locale.ROOT) }
        val minMs = settings.minDurationSec * 1000L
        val info = Store.load<Map<String, List<Int>>>("formats.json", emptyMap()).toMutableMap()
        var infoChanged = false
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols.toTypedArray(),
            // DSD files: Android cannot read them, so their duration is 0 there; the app reads the header itself.
            "(${MediaStore.Audio.Media.DURATION} >= ? OR ${MediaStore.Audio.Media.DATA} LIKE '%.dff' OR ${MediaStore.Audio.Media.DATA} LIKE '%.dsf')", arrayOf(minMs.toString()), null,
        )?.use { c ->
            fun str(name: String) = c.getColumnIndex(name).let { if (it >= 0) c.getString(it) ?: "" else "" }
            fun int(name: String) = c.getColumnIndex(name).let { if (it >= 0) c.getInt(it) else 0 }
            fun long(name: String) = c.getColumnIndex(name).let { if (it >= 0) c.getLong(it) else 0L }
            while (c.moveToNext()) {
                val path = str(MediaStore.Audio.Media.DATA)
                val lower = path.lowercase(Locale.ROOT)
                if (hidden.any { h -> lower.split('/').any { seg -> seg.contains(h) } }) continue
                val id = long(MediaStore.Audio.Media._ID)
                val size = long(MediaStore.Audio.Media.SIZE)
                val infoKey = "$path|$size"
                // Entries saved before 0.28.1 have no channel count (the fourth number): read those files once more.
                val fmt = info[infoKey]?.takeIf { it.size >= 4 } ?: readFormat(path).also { info[infoKey] = it; infoChanged = true }
                val isDsd = fmt.getOrElse(1) { 0 } == 1
                val duration = long(MediaStore.Audio.Media.DURATION).takeIf { it > 0 } ?: fmt.getOrElse(2) { 0 }.toLong()
                if (duration < minMs) continue
                val rawTrack = int(MediaStore.Audio.Media.TRACK)
                val artist = str(MediaStore.Audio.Media.ARTIST).let { if (it == "<unknown>") "" else it }
                val dsdTags = if (isDsd) DsdTagReader.read(path) else null
                out += if (dsdTags != null) Track(
                    id = id,
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                    path = path,
                    title = dsdTags.title.ifBlank { File(path).nameWithoutExtension },
                    artist = dsdTags.artist.ifBlank { dsdTags.albumArtist },
                    album = dsdTags.album,
                    albumArtist = dsdTags.albumArtist,
                    genre = dsdTags.genre,
                    durationMs = duration,
                    trackNo = dsdTags.track,
                    discNo = dsdTags.disc.coerceAtLeast(1),
                    year = dsdTags.year,
                    mime = "audio/dsd",
                    sizeBytes = size,
                    dateAdded = long(MediaStore.Audio.Media.DATE_ADDED),
                    bitrate = 0,
                    sampleRate = fmt.getOrElse(0) { 0 },
                    bits = 1,
                    channels = fmt.getOrElse(3) { 0 },
                ) else Track(
                    id = id,
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                    path = path,
                    title = str(MediaStore.Audio.Media.TITLE).ifBlank { File(path).nameWithoutExtension },
                    artist = artist,
                    // Android fills in the folder name ("Telegram", "Download") when a file has no album tag.
                    album = str(MediaStore.Audio.Media.ALBUM).let { a -> if (a.equals(File(path).parentFile?.name ?: "", ignoreCase = true)) "" else a },
                    albumArtist = str(MediaStore.Audio.Media.ALBUM_ARTIST),
                    genre = str(MediaStore.Audio.Media.GENRE),
                    durationMs = duration,
                    // Older Android packs the disc into the thousands of the track number.
                    trackNo = rawTrack % 1000,
                    discNo = int(MediaStore.Audio.Media.DISC_NUMBER).takeIf { it > 0 } ?: (rawTrack / 1000).coerceAtLeast(1),
                    year = int(MediaStore.Audio.Media.YEAR),
                    mime = if (isDsd) "audio/dsd" else str(MediaStore.Audio.Media.MIME_TYPE),
                    sizeBytes = size,
                    dateAdded = long(MediaStore.Audio.Media.DATE_ADDED),
                    bitrate = int(MediaStore.Audio.Media.BITRATE),
                    sampleRate = fmt.getOrElse(0) { 0 },
                    bits = fmt.getOrElse(1) { 0 },
                    channels = fmt.getOrElse(3) { 0 },
                )
            }
        }
        if (infoChanged) runCatching { Store.save("formats.json", info.filterKeys { k -> out.any { "${it.path}|${it.sizeBytes}" == k } }) }
        Log.i(TAG, "scanned ${out.size} tracks")
        return out
    }

    /** [sample rate, bit depth, duration in ms (DSD only), channels] from the file header: FLAC STREAMINFO or WAV fmt chunk. */
    fun readFormat(path: String): List<Int> = runCatching {
        RandomAccessFile(path, "r").use { f ->
            val head = ByteArray(4); f.readFully(head)
            val tag = String(head, Charsets.ISO_8859_1)
            when {
                tag == "fLaC" -> {
                    // Metadata block header (4 bytes), then STREAMINFO.
                    val b = ByteArray(4 + 18); f.readFully(b)
                    val s = 4 + 10
                    val rate = ((b[s].toInt() and 0xFF) shl 12) or ((b[s + 1].toInt() and 0xFF) shl 4) or ((b[s + 2].toInt() and 0xF0) shr 4)
                    val bps = (((b[s + 2].toInt() and 0x01) shl 4) or ((b[s + 3].toInt() and 0xF0) shr 4)) + 1
                    listOf(rate, bps, 0, ((b[s + 2].toInt() and 0x0E) shr 1) + 1)
                }
                tag == "RIFF" -> {
                    val b = ByteArray(32); f.seek(12); f.readFully(b)
                    if (String(b, 0, 4, Charsets.ISO_8859_1) != "fmt ") listOf(0, 0, 0, androidChannels(path)) else {
                        fun u16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
                        val rate = u16(12) or (u16(14) shl 16)
                        listOf(rate, u16(22), 0, u16(10))
                    }
                }
                // DSD: [DSD rate, 1 bit, duration in ms].
                tag == "FRM8" || tag == "DSD " -> DsdFile.read(path)?.let { listOf(it.rate, 1, (it.durationUs / 1000).toInt(), it.channels) } ?: listOf(0, 0, 0, 0)
                tag.startsWith("ID3") || (head[0].toInt() and 0xFF) == 0xFF -> listOf(0, 0, 0, mp3Channels(f).takeIf { it > 0 } ?: androidChannels(path))
                else -> listOf(0, 0, 0, androidChannels(path))
            }
        }
    }.getOrDefault(listOf(0, 0, 0, 0))

    /** Mono or stereo from the first MP3 frame after the ID3 tag; 0 when there is no frame there. */
    fun mp3Channels(f: RandomAccessFile): Int {
        val h = ByteArray(10); f.seek(0); f.readFully(h)
        var at = 0L
        if (h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte()) {
            at = 10L + ((h[6].toInt() and 0x7F) shl 21 or ((h[7].toInt() and 0x7F) shl 14) or ((h[8].toInt() and 0x7F) shl 7) or (h[9].toInt() and 0x7F))
        }
        f.seek(at)
        val b = ByteArray(4096); val n = f.read(b)
        for (i in 0 until n - 3) {
            // 11 sync bits, then a version and a layer that exist (layer III).
            if ((b[i].toInt() and 0xFF) == 0xFF && (b[i + 1].toInt() and 0xE0) == 0xE0 && (b[i + 1].toInt() and 0x06) == 0x02 && (b[i + 1].toInt() and 0x18) != 0x08) {
                return if ((b[i + 3].toInt() and 0xC0) == 0xC0) 1 else 2
            }
        }
        return 0
    }

    /** What Android reads from the file (M4A, Ogg, Opus, AC-3…); 0 = it cannot tell. */
    private fun androidChannels(path: String): Int = runCatching {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(path)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }.firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.let { if (it.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) it.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) else 0 } ?: 0
        } finally { ex.release() }
    }.getOrDefault(0)

    fun albums(tracks: List<Track>): List<Album> = tracks.groupBy { it.albumKey }.map { (key, list) ->
        val sorted = list.sortedWith(compareBy({ it.discNo }, { it.trackNo }, { it.title.lowercase(Locale.ROOT) }))
        val f = sorted.first()
        val title = if (key.startsWith("folder:")) f.folderName else f.album
        val artist = f.albumArtist.ifBlank {
            val artists = list.map { it.artist }.distinct()
            if (artists.size == 1) artists[0] else "Various artists"
        }
        Album(key, title, artist, list.maxOf { it.year }, sorted)
    }.let { a -> Abc.sort(a, { it.title }) }

    /** Each artist named in a track's artist tag ("A, B & C" counts for all three). */
    fun splitArtists(s: String): List<String> =
        s.split(Regex("\\s*(,|&|;| feat\\.? | ft\\.? | x )\\s*", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotBlank() }
}
