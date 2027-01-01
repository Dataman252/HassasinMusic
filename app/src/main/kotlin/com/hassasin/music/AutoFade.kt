package com.hassasin.music

import android.content.Context
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * How loud a song is, 20 times a second, at its beginning and its end: all that is needed to leave a song before it
 * gets quiet and to enter the next one where its music is there. Levels are in dB; [ref] is the song's usual level.
 */
class SongEdges(val head: FloatArray, val tailFrom: Long, val tail: FloatArray, val ref: Float) {
    /** First and last sound. */
    val start: Long; val end: Long
    /** The music is at its usual level from [loudAt] on, and until [loudEnd]. */
    val loudAt: Long; val loudEnd: Long
    private val h = smooth(head); private val t = smooth(tail)

    init {
        val hush = max(ref - 35f, -62f)
        start = max(0, head.indexOfFirst { it > hush }) * STEP
        end = tailFrom + (tail.indexOfLast { it > hush } + 1).let { if (it == 0) tail.size else it } * STEP
        loudAt = max(start, (near(h) ?: 0L))
        loudEnd = near(FloatArray(t.size) { t[t.size - 1 - it] })?.let { min(end, tailFrom + t.size * STEP - it) } ?: end
    }

    /**
     * Where (from the outside in) the music begins: loud enough, and staying so for 3 seconds. A softer place counts too
     * when the loud part comes much later, so a gentle verse is not skipped for the sake of the chorus.
     */
    private fun near(x: FloatArray): Long? {
        val n = (3000 / STEP).toInt(); val far = min(x.size - n, (MAX_SKIP / STEP).toInt()); var best: Long? = null; var cost = Long.MAX_VALUE
        for ((below, extra) in listOf(7f to 0L, 11f to 5000L, 16f to 12_000L)) {
            var sum = 0f; for (i in 0 until min(n, x.size)) sum += x[i]
            for (i in 0 until far) {
                if (x[i] >= ref - below && sum / n >= ref - below - 2) { if (i * STEP + extra < cost) { cost = i * STEP + extra; best = i * STEP }; break }
                sum += x[i + n] - x[i]
            }
        }
        return best
    }

    /** Loudness compared with the song's usual one (1 = the same), at [ms] in the song. */
    fun startPower(ms: Long) = if (ms < 0) 0f else hp.getOrElse((ms / STEP).toInt()) { 1f }
    fun endPower(ms: Long) = if (ms < tailFrom) 1f else tp.getOrElse(((ms - tailFrom) / STEP).toInt()) { 0f }
    private val hp by lazy { FloatArray(h.size) { 10f.pow((h[it] - ref) / 10) } }
    private val tp by lazy { FloatArray(t.size) { 10f.pow((t[it] - ref) / 10) } }

    fun save(f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o -> o.writeInt(VERSION); o.writeFloat(ref); o.writeLong(tailFrom); for (x in listOf(head, tail)) { o.writeInt(x.size); for (v in x) o.writeByte((-v * 2).toInt().coerceIn(0, 200)) } }
        tmp.renameTo(f)
    }

    companion object {
        const val STEP = 50L
        const val VERSION = 1
        /** Never more than this is left out at the start or the end of a song. */
        const val MAX_SKIP = 40_000L
        const val HEAD_MS = 50_000L; const val TAIL_MS = 60_000L

        fun load(f: File): SongEdges? = runCatching {
            DataInputStream(f.inputStream().buffered()).use { i -> if (i.readInt() != VERSION) return null; val ref = i.readFloat(); val from = i.readLong(); val x = List(2) { FloatArray(i.readInt()) { -(i.readByte().toInt() and 255) / 2f } }; SongEdges(x[0], from, x[1], ref) }
        }.getOrNull()

        /** The average over 0.8 s: the space between two beats is not a quiet place. */
        fun smooth(x: FloatArray): FloatArray {
            val p = DoubleArray(x.size + 1); for (i in x.indices) p[i + 1] = p[i] + 10.0.pow(x[i] / 10.0)
            return FloatArray(x.size) { val a = max(0, it - 8); val z = min(x.size, it + 8); max(-100.0, 10 * log10((p[z] - p[a]) / (z - a) + 1e-10)).toFloat() }
        }

        /** The usual level of a song: that of its louder parts. */
        fun usual(pieces: List<FloatArray>): Float { val l = pieces.flatMap { smooth(it).toList() }.filter { it > -60f }.sorted(); return if (l.isEmpty()) -20f else l[(l.size * 0.7).toInt()] }
    }
}

/** Finds the best place to change from one song to the next. */
object AutoFade {
    private const val TAG = "Crossfade"
    /** [out]: the fade begins here in the old song; [into]: the new song begins here; [dip]: the lowest moment, in dB below the songs' usual level. */
    class Mix(val out: Long, val len: Long, val into: Long, val dip: Float)

    /**
     * Tries every sensible place and length and takes the one where the two songs together stay loud all the way
     * through: the old one leaves before it fades away, and a quiet beginning plays while the old one still carries.
     */
    fun plan(a: SongEdges, b: SongEdges): Mix {
        var best = Mix(max(0, a.loudEnd - 5000), 5000, max(b.start, b.loudAt - 5000), -99f); var cost = Float.MAX_VALUE
        // Up to 30 s earlier when the song ends on a softer part.
        for (len in 3000L..8000L step 1000L) for (e in max(len, a.loudEnd - 30_000)..max(len, min(a.end, a.loudEnd + 2000)) step 250L) {
            val (m, c) = enter(a, b, e, len); val all = c + max(0L, a.loudEnd - e) * 0.0004f + abs(len - 5000) * 0.0002f
            if (all < cost) { cost = all; best = m }
        }
        return best
    }

    /** The old song is left at [e] after a fade of [len], also a very short one: the best place to begin the new one, and what that costs. */
    fun enter(a: SongEdges, b: SongEdges, e: Long, len: Long, byHand: Boolean = false): Pair<Mix, Float> {
        val n = max(1, (len / 200).toInt()); val o2 = FloatArray(n + 1) { cos(it.toDouble() / n * PI / 2).pow(2).toFloat() }; val old = FloatArray(n + 6) { a.endPower(e - len + (it - 5) * 200L) }
        // Set by hand, what is heard of the old song before is as it is: only what comes after counts.
        var best = Mix(e - len, len, b.loudAt, -99f); var cost = Float.MAX_VALUE
        for (s in max(b.start, b.loudAt - len - 1000)..max(b.start, b.loudAt) + 12_000 step 250L) {
            var low = Float.MAX_VALUE; var sum = 0f
            for (i in (if (byHand) 1 else -5)..n + 15) {
                val p = if (i < 0) old[i + 5] else if (i > n) b.startPower(s + i * 200L) else old[i + 5] * o2[i] + b.startPower(s + i * 200L) * (1 - o2[i])
                if (p < low) low = p; sum += min(p, 1f)
            }
            val dip = 10 * log10(low + 1e-9f); val even = 10 * log10(sum / (n + 21) + 1e-9f)
            // A dip of 3 dB is not noticed. Beyond that: as little of either song as possible is left out.
            val c = max(0f, -dip - 3) - 0.7f * even + (s - b.start) * 0.00005f + max(0L, s - b.loudAt) * 0.0006f
            if (c < cost) { cost = c; best = Mix(e - len, len, s, dip) }
        }
        return best to cost
    }

    /** Skipping by hand: the next song starts a moment before its music is all there. */
    fun entry(t: Track?): Long = t?.let { mem[key(it)] }?.let { max(it.start, it.loudAt - 1500) } ?: 0L

    // ---- reading the songs ----

    private val mem = object : LinkedHashMap<String, SongEdges>(32, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, SongEdges>) = size > 24 }.let { java.util.Collections.synchronizedMap(it) }
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val work by lazy { Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "song-edges") } }
    @Volatile private var busy = false
    @Volatile private var made: Pair<String, Mix>? = null
    /** What will happen at the end of this song, for the settings page. */
    val line = MutableStateFlow("")

    private fun key(t: Track) = "${t.id}-${t.sizeBytes}-${t.durationMs}"
    fun edges(t: Track?): SongEdges? = t?.let { mem[key(it)] }

    /** Reads one song now (or takes what is known). */
    suspend fun listen(context: Context, t: Track): SongEdges? = kotlinx.coroutines.suspendCancellableCoroutine { c -> work.execute { val e = runCatching { read(context, t) }.getOrNull(); c.resumeWith(Result.success(e)) } }

    /** The change from [a] to [b]; null while the songs are still being read (or can't be). */
    fun mix(context: Context, a: Track, b: Track): Mix? {
        val k = key(a) + ">" + key(b); made?.let { if (it.first == k) return it.second }
        if (busy || key(a) in failed || key(b) in failed) return null
        busy = true
        work.execute {
            try {
                val y = read(context, b); val x = read(context, a)
                if (x != null && y != null) {
                    val m = plan(x, y); made = k to m
                    val z = m.out + m.len; val gone = max(0, a.durationMs - z) / 1000; val late = m.into / 1000
                    line.value = "Next change: at ${fmtTime(m.out)}, over ${m.len / 1000} s" + listOfNotNull("the last $gone s".takeIf { gone > 0 }, "the first $late s of the next song".takeIf { late > 0 }).let { if (it.isEmpty()) "" else ". Left out: ${it.joinToString(" and ")}" }
                    Log.i(TAG, "auto: old song music to ${x.loudEnd} sound to ${x.end} of ${a.durationMs}; new song sound from ${y.start} music from ${y.loudAt}; change at ${m.out} over ${m.len} into ${m.into}, lowest ${"%.1f".format(m.dip)} dB")
                }
            } catch (e: Throwable) { Log.w(TAG, "auto: ${e.message}") } finally { busy = false }
        }
        return null
    }

    private fun read(context: Context, t: Track): SongEdges? {
        val k = key(t); mem[k]?.let { return it }
        val dir = File(context.cacheDir, "edges").apply { mkdirs() }; val f = File(dir, k)
        SongEdges.load(f)?.let { mem[k] = it; return it }
        val t0 = System.nanoTime()
        val e = try {
            val dur = t.durationMs
            if (dur < SongEdges.HEAD_MS + SongEdges.TAIL_MS + 20_000) { val x = levels(context, t, 0, Long.MAX_VALUE); SongEdges(x, 0, x, SongEdges.usual(listOf(x))) }
            else { val h = levels(context, t, 0, SongEdges.HEAD_MS); val m = levels(context, t, dur * 45 / 100, 15_000); val from = dur - SongEdges.TAIL_MS; val z = levels(context, t, from, Long.MAX_VALUE); SongEdges(h, from, z, SongEdges.usual(listOf(h, m, z))) }
        } catch (e: Exception) { Log.w(TAG, "auto: can't read ${t.formatLabel}: ${e.message}"); null }
        if (e == null || e.tail.size < 40 || e.head.size < 40) { failed += k; return null }
        Log.i(TAG, "auto: read ${t.formatLabel} in ${(System.nanoTime() - t0) / 1_000_000} ms")
        mem[k] = e; runCatching { e.save(f) }
        dir.listFiles()?.let { l -> if (l.size > 3000) l.sortedBy { it.lastModified() }.take(1000).forEach { it.delete() } }
        return e
    }

    /** The loudness of [ms] milliseconds from [from] on, without the deepest bass (a rumble is not music that carries). */
    private fun levels(context: Context, t: Track, from: Long, ms: Long): FloatArray {
        val out = ArrayList<Float>(); val block = (DjEngine.RATE * SongEdges.STEP / 1000).toInt(); val most = if (ms == Long.MAX_VALUE) Int.MAX_VALUE else (ms / SongEdges.STEP).toInt()
        var sum = 0.0; var n = 0; var lo = 0f; var ro = 0f; val g = (1 - kotlin.math.exp(-2 * PI * 100 / DjEngine.RATE)).toFloat()
        try {
            DjDecoder.decode(context, t, from / 1000.0) { x, frames ->
                var i = 0
                while (i < frames && out.size < most) {
                    val a = x[i * 2]; val b = x[i * 2 + 1]; lo += (a - lo) * g; ro += (b - ro) * g; val p = a - lo; val q = b - ro
                    sum += (p * p + q * q) * 0.5; n++; i++
                    if (n == block) { out += max(-100.0, 10 * log10(sum / n + 1e-10)).toFloat(); sum = 0.0; n = 0 }
                }
                out.size < most
            }
        } catch (e: DjDecoder.Stopped) {}
        return out.toFloatArray()
    }
}
