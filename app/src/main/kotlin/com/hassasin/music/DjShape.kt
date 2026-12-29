package com.hassasin.music

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How loud the singer, the tune, the drums and the bass of a song are from moment to moment, for the drawing: measured, not guessed. */
class DjShape(val id: Long, /** In [UNIT]s. */ val n: Int) {
    /** In the order of [PARTS]; -1 = not heard yet. */
    val v = Array(4) { FloatArray(n) { -1f } }
    /** Where a part has nothing to say for a third of a second and more. */
    @Volatile var rest: Array<BooleanArray> = Array(4) { BooleanArray(n) }; private set
    @Volatile var top = FloatArray(4) { 1f }; private set
    /** The bass has a shape of its own, else it is in the drums. */
    val four get() = v[3].any { it >= 0 }
    val whole get() = v[0].none { it < 0 }
    /** The loudest of part [p] from second [a] to [z], 0 to 1; -1 = not heard yet. */
    fun at(p: Int, a: Double, z: Double): Float { val l = v[p]; val i = (a * DjEngine.RATE / UNIT).toInt(); val j = max(i + 1, (z * DjEngine.RATE / UNIT).toInt()); var m = -1f; for (k in i until j) if (k in 0 until n) m = max(m, l[k]); return if (m < 0) -1f else min(1f, m / top[p]) }
    fun still(p: Int, a: Double, z: Double): Boolean { val r = rest[p]; val i = (a * DjEngine.RATE / UNIT).toInt(); val j = max(i + 1, (z * DjEngine.RATE / UNIT).toInt()); return (i until j).all { r.getOrElse(it) { true } } }

    /** The loudness of stereo sound that begins at frame [at]. */
    fun put(part: Int, at: Long, x: FloatArray) { val a = v[part]; val from = (at / UNIT).toInt(); for (k in 0 until x.size / 2 / UNIT) { if (from + k !in 0 until n) continue; var s = 0f; for (j in k * UNIT * 2 until (k + 1) * UNIT * 2) s += x[j] * x[j]; a[from + k] = sqrt(s / UNIT / 2) } }
    /** To be called when something was put in. */
    fun settle() {
        val t = FloatArray(4); val r = Array(4) { BooleanArray(n) }
        for (p in 0..3) { val a = v[p]; val l = a.filter { it >= 0 }.sorted(); t[p] = if (l.isEmpty()) 1f else max(0.012f, l[l.size * 95 / 100]); val line = t[p] * 0.07f; var k = 0
            while (k < n) { if (a[k] < 0 || a[k] > line) { k++; continue }; var e = k; while (e < n && a[e] in 0f..line) e++; if (e - k >= 8) for (q in k until e) r[p][q] = true; k = e } }
        top = t; rest = r
    }
    fun save(f: File) { f.parentFile?.mkdirs(); DataOutputStream(f.outputStream().buffered()).use { o -> o.writeInt(MARK); o.writeInt(n); for (a in v) { val b = ByteBuffer.allocate(n * 4); for (x in a) b.putFloat(x); o.write(b.array()) } } }

    companion object {
        const val UNIT = 2048; private const val MARK = 0x5348_0001
        val PARTS = intArrayOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.RECORD, DjTrack.LOW)
        fun size(frames: Long) = ((frames + UNIT - 1) / UNIT).toInt()
        fun read(f: File, id: Long, n: Int): DjShape? = runCatching { DataInputStream(f.inputStream().buffered()).use { i -> if (i.readInt() != MARK || i.readInt() != n) return@use null; DjShape(id, n).also { s -> for (a in s.v) { val b = ByteArray(n * 4); i.readFully(b); ByteBuffer.wrap(b).asFloatBuffer().get(a) }; s.settle() } } }.getOrNull()
        /** From a stretch of the song, [mix], and the [voice] in it: the tune is what holds its notes, the rest is the beat. */
        fun hear(s: DjShape, at: Long, mix: FloatArray, voice: ShortArray) { val v = FloatArray(mix.size) { voice[it] / 32767f }; val r = FloatArray(mix.size) { mix[it] - v[it] }; val t = DjLayer.tune(r); s.put(0, at, v); s.put(1, at, t); for (k in r.indices) r[k] -= t[k]; s.put(2, at, r); s.settle() }
        /** From the four parts, all at once. */
        fun hear(s: DjShape, p: DjParts) { val from = intArrayOf(DjSplitter.VOICE, DjSplitter.REST, DjSplitter.DRUMS, DjSplitter.BASS); val step = UNIT * 16
            var a = 0L; while (a < p.frames) { val m = min(step.toLong(), ((p.frames - a) / UNIT + 1) * UNIT).toInt(); for (q in 0..3) { val x = p.read(from[q], a, m); s.put(q, a, FloatArray(x.size) { x[it] / 32767f }) }; a += step }; for (l in s.v) for (k in l.indices) if (l[k] < 0) l[k] = 0f; s.settle() }
    }
}
