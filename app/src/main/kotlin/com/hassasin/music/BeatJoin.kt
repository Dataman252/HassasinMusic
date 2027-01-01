package com.hassasin.music

import android.content.Context
import android.util.Log
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Keeps the rhythm going through a change of songs. Gapless: the old song goes on to one of its beats, and there the next
 * one comes in on a beat of its own, the one that hits. With a fade: the next song begins a fraction of a beat earlier or
 * later, so the beats of both fall together. Only the sound around the two places is read.
 */
object BeatJoin {
    private const val TAG = "Crossfade"
    /** Seconds read before and after the place. */
    private const val AROUND = 11.0
    private const val LEVEL_MS = 20

    /** The sound around a place: its beats, and its loudness (dB) 50 times a second. */
    class Near(val info: DjInfo, val from: Double, val level: FloatArray) {
        /** Loudness of the 0.4 s from a moment on. */
        fun hit(sec: Double): Float { val i = (sec * 1000 / LEVEL_MS).toInt().coerceAtLeast(0); val z = min(level.size, i + 400 / LEVEL_MS); if (z <= i) return -100f; var s = 0.0; for (k in i until z) s += Math.pow(10.0, level[k] / 10.0); return (10 * log10(s / (z - i) + 1e-10)).toFloat() }
    }
    /** Where the old song is left and where the next one begins, in ms. */
    class Join(val out: Long, val into: Long)

    /** With a fade: by how many seconds the next song's place has to move; 0 when the beats of one of them are not clear. */
    fun shift(a: DjInfo, atA: Double, b: DjInfo, atB: Double): Double {
        if (!a.sure || !b.sure) return 0.0
        val x = a.beatAt(atA); val y = b.beatAt(atB); val want = floor(y) + (x - floor(x))
        val best = listOf(want - 1, want, want + 1).minBy { abs(it - y) }
        return b.secAt(best) - atB
    }

    /** Gapless: the beat to cut on, at most one beat away from [at]. [entering]: the one that hits counts more than the nearest. */
    fun beat(n: Near, at: Double, entering: Boolean): Double {
        val i = n.info; if (!i.sure) return at
        val y = i.beatAt(at); val near = (floor(y).toInt() - 1..floor(y).toInt() + 2).filter { abs(it - y) <= 1.0 && i.secAt(it.toDouble()) >= 0 }; if (near.isEmpty()) return at
        val top = near.maxOf { n.hit(i.secAt(it.toDouble())) }
        return i.secAt(near.maxBy { k -> (if (i.isBar(k)) 2f else 0f) - 6f * abs(k - y).toFloat() + (if (entering) (n.hit(i.secAt(k.toDouble())) - top).coerceAtLeast(-20f) else 0f) }.toDouble())
    }

    private val work by lazy { Executors.newFixedThreadPool(3) { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "beat-join") } }
    @Volatile private var made: Pair<String, Join>? = null
    @Volatile private var asked = ""
    private val heard = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Near>(8, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Near>) = size > 6 })

    /** [out] in [a] and [into] in [b] are heard at the same moment: both put on the beat. Null while the songs are being read (ask early). */
    fun of(context: Context, a: Track, out: Long, b: Track, into: Long, gapless: Boolean): Join? {
        val k = "${a.id}@$out>${b.id}@$into $gapless"; made?.let { if (it.first == k) return it.second }
        if (asked == k) return null
        asked = k
        work.execute {
            val t0 = System.nanoTime()
            val j = try {
                val first = work.submit(Callable { near(context, a, out) }); val y = near(context, b, into); val x = first.get(); val oa = out / 1000.0 - x.from; val ob = into / 1000.0 - y.from
                val n = if (gapless) Join(((beat(x, oa, false) + x.from) * 1000).toLong(), ((beat(y, ob, true) + y.from) * 1000).toLong()) else Join(out, into + (shift(x.info, oa, y.info, ob) * 1000).toLong())
                Log.i(TAG, "beat: ${"%.1f".format(x.info.bpm)} (${"%.2f".format(x.info.confidence)}) into ${"%.1f".format(y.info.bpm)} (${"%.2f".format(y.info.confidence)}), leaves ${n.out - out} ms, begins ${n.into - into} ms from the points, read in ${(System.nanoTime() - t0) / 1_000_000} ms")
                if (n.into < 0) Join(n.out, into) else n
            } catch (e: Throwable) { Log.w(TAG, "beat: ${e.message}"); Join(out, into) }
            if (asked == k) made = k to j
        }
        return null
    }

    private fun near(context: Context, t: Track, at: Long): Near {
        val k = "${t.id}-${t.sizeBytes}@$at"; heard[k]?.let { return it }
        val from = max(0.0, at / 1000.0 - AROUND); val down = DjRate(DjEngine.RATE, DjAnalyzer.RATE, 1)
        val mono = FloatArray(((at / 1000.0 - from + AROUND) * DjAnalyzer.RATE).toInt()); var m = 0; var one = FloatArray(1 shl 14)
        try {
            DjDecoder.decode(context, t, from) { x, n ->
                if (one.size < n) one = FloatArray(n)
                for (i in 0 until n) one[i] = (x[i * 2] + x[i * 2 + 1]) * 0.5f
                val c = min(down.push(one, n), mono.size - m); down.out.copyInto(mono, m, 0, c); m += c
                m < mono.size
            }
        } catch (e: DjDecoder.Stopped) {}
        if (m < DjAnalyzer.RATE * 6) throw java.io.IOException("too little sound around the place")
        return Near(DjAnalyzer.analyze(mono, m), from, levels(mono, m)).also { heard[k] = it }
    }

    fun levels(x: FloatArray, size: Int): FloatArray { val b = DjAnalyzer.RATE * LEVEL_MS / 1000; return FloatArray(size / b) { k -> var s = 0.0; for (i in k * b until k * b + b) s += x[i] * x[i]; (10 * log10(s / b + 1e-10)).toFloat() } }
}
