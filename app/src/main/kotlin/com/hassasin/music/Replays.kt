package com.hassasin.music

import android.os.Handler
import android.os.Looper
import kotlin.math.min

/** Which parts of a song you go back to. Counted when you jump around in it by hand; kept only on this phone. */
object Replays {
    /** Seconds in one step. */
    private const val STEP = 5
    private const val FILE = "replays.json"
    private var all: HashMap<String, HashMap<Int, Float>>? = null
    /** Apart, so the counting itself needs no phone. */
    private object Clock { val main = Handler(Looper.getMainLooper()) }
    private class Jump(val key: String, val from: Double, val to: Double)
    private var last: Jump? = null
    private fun map() = all ?: Store.load(FILE, HashMap<String, HashMap<Int, Float>>()).also { all = it }
    private fun key(t: Track) = "${t.id}-${t.sizeBytes}"

    /** Somebody went from one place of the song to another, in seconds. Looking for a place takes a few jumps: only where it ends counts. */
    fun moved(t: Track?, from: Double, to: Double) {
        t ?: return; val k = key(t); val was = last
        val j = Jump(k, if (was != null && was.key == k) was.from else from, to); Clock.main.removeCallbacksAndMessages(null)
        if (was != null && was.key != k) settle(was)
        last = j; Clock.main.postDelayed({ if (last === j) { last = null; settle(j) } }, 3000)
    }
    private fun settle(j: Jump) { val p = parts(j.from, j.to); if (p.isEmpty()) return; synchronized(this) { val m = map().getOrPut(j.key) { HashMap() }; for ((s, w) in p) m[s] = (m[s] ?: 0f) + w; runCatching { Store.save(FILE, map()) } } }

    /** The steps a jump speaks for: back = that part once more, up to half a minute of it; ahead = this is what they wanted to hear, a little less sure. To the very start says nothing. */
    internal fun parts(from: Double, to: Double): Map<Int, Float> {
        if (to < 4) return emptyMap()
        val end = if (from > to + 1.5) min(from, to + 30) else if (to > from + 1.5) to + 15 else return emptyMap(); val w = if (from > to) 1f else 0.4f
        return ((to / STEP).toInt()..(end / STEP - 1e-6).toInt()).associateWith { w }
    }

    /** How often this second of the song was gone back to. */
    fun at(t: Track, sec: Double): Float = synchronized(this) { map()[key(t)]?.get((sec / STEP).toInt()) ?: 0f }
    fun any(t: Track) = synchronized(this) { map().containsKey(key(t)) }
    /** The mean over a stretch, in seconds. */
    fun over(t: Track, a: Double, z: Double): Float { if (!any(t)) return 0f; var s = 0f; var n = 0; var p = a; while (p < z) { s += at(t, p); n++; p += STEP / 2.0 }; return if (n == 0) 0f else s / n }
}
