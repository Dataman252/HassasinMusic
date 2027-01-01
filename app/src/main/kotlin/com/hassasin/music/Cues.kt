package com.hassasin.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

/** Where a song starts and ends for you, in ms (-1 = not set), and how it goes over into the next one (seconds together; 0 = gapless). [beat]: the next song may begin a fraction of a beat earlier or later, so that the rhythm goes on. */
@Serializable
data class Cue(val start: Long = -1, val end: Long = -1, val blend: Int = 0, val beat: Boolean = true) { val none get() = start < 0 && end < 0 }

/** Start and end points set by hand, per song. They come before Auto crossfade and the crossfade setting. */
object Cues {
    private const val FILE = "cues.json"
    /** At least this much of a song stays. */
    const val LEAST = 5000L
    val all = MutableStateFlow<Map<String, Cue>>(emptyMap())
    @Volatile private var read = false
    private fun map(): Map<String, Cue> { if (!read) synchronized(this) { if (!read) { all.value = Store.load(FILE, emptyMap()); read = true } }; return all.value }

    fun of(t: Track?): Cue? = t?.let { map()[it.path] }
    fun startOf(t: Track?): Long = of(t)?.start?.coerceAtLeast(0) ?: 0L

    fun set(t: Track, c: Cue) {
        val m = map(); all.value = if (c.none) m - t.path else m + (t.path to c)
        val now = all.value; Thread { synchronized(this) { runCatching { Store.save(FILE, now) } } }.start()
        Crossfade.replan()
    }

    /** Keeps the two points in the song and apart from each other. */
    fun tidy(c: Cue, durMs: Long): Cue {
        val last = (durMs - 300).coerceAtLeast(0)
        val s = if (c.start < 0) -1 else c.start.coerceIn(0, (last - LEAST).coerceAtLeast(0))
        return c.copy(start = s, end = if (c.end < 0) -1 else c.end.coerceIn((s.coerceAtLeast(0) + LEAST).coerceAtMost(last), last))
    }
}
