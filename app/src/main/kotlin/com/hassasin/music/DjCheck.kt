package com.hassasin.music

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Listens to a track, measures it, and says which plugins it needs and why. No Android in here. */
object DjCheck {
    private const val R = DjEngine.RATE; private const val N = 4096
    class Found(/** What to put on it. */ val l: List<DjFx>, /** What was measured, one line each. */ val why: List<String>)
    private fun db(v: Double) = 10 * log10(v + 1e-12)
    private fun f(id: String, vararg p: Float) = DjFx(id, p.toList())
    private fun map(v: Double, a: Double, z: Double, lo: Float, hi: Float) = (lo + (hi - lo) * ((v - a) / (z - a)).coerceIn(0.0, 1.0)).toFloat()

    /** How strong the sound is in each stretch of pitches (Hz), in dB, over the moments that count. */
    private fun bands(x: FloatArray, on: (Int) -> Boolean, vararg edge: Int): DoubleArray {
        val fft = DjFft(N); val s = DoubleArray(edge.size - 1); val w = FloatArray(N) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / N)).toFloat() }; var many = 0; var a = 0
        while (a + N <= x.size / 2) { if (on(a / 1024 + 2)) { val p = FloatArray(N) { (x[(a + it) * 2] + x[(a + it) * 2 + 1]) * 0.5f * w[it] }; val q = FloatArray(N); fft.run(p, q); many++
            for (b in s.indices) for (k in edge[b] * N / R until edge[b + 1] * N / R) s[b] += (p[k] * p[k] + q[k] * q[k]).toDouble() }; a += N }
        return DoubleArray(s.size) { db(s[it] / max(1, many) / N / N) }
    }
    private fun levels(x: FloatArray) = FloatArray(x.size / 2048) { k -> var s = 0f; for (j in k * 2048 until k * 2048 + 2048) s += x[j] * x[j]; sqrt(s / 2048) }

    /** [x]: half a minute or so of the track. */
    fun look(x: FloatArray, kind: Int, key: Int): Found = when { levels(x).let { l -> l.isEmpty() || l.max() < 0.003f } -> Found(emptyList(), listOf("There is nothing to hear on this track here.")); kind == DjPlugs.VOICE -> voice(x, key); kind == DjPlugs.BEAT -> beat(x); else -> music(x) }

    private fun voice(x: FloatArray, key: Int): Found {
        val l = ArrayList<DjFx>(); val why = ArrayList<String>(); val v = levels(x); val top = v.sorted()[v.size * 9 / 10].coerceAtLeast(0.004f); 
        // A band left in loudly lies under everything: then only what stands well above it is a word.
        val under = v.sorted()[v.size / 12] / top; val line = max(0.16f, min(0.5f, under * 1.8f)); val word = BooleanArray(v.size) { v[it] > top * line }; val near = BooleanArray(v.size) { k -> (max(0, k - 12)..min(v.size - 1, k + 4)).any { word[it] } }
        // Between the words.
        val rest = v.indices.filter { !near[it] }.map { v[it] }.sorted(); val floor = if (rest.size < 12) -99.0 else 2 * db(rest[rest.size * 3 / 4].toDouble() / top)
        var tail = 0; var ends = 0; for (k in 1 until v.size - 1) if (word[k - 1] && !word[k]) { var j = k; while (j < v.size && j < k + 40 && !word[j] && v[j] > top * 0.03f) j++; if (j < k + 40) { tail += j - k; ends++ } }; val long = if (ends == 0) 0.0 else tail * 1024.0 / R / ends
        if (floor > -58 || long > 0.18) { l += f("clean", map(floor, -58.0, -30.0, 0.45f, 1f), map(long, 0.12, 0.45, 0f, 0.6f), 0.35f); why += if (floor > -58) "Between the words the band is still heard, ${-floor.roundToInt()} dB under the voice. Clean-up silences it." else "Words ring on for ${"%.1f".format(long)} s. Clean-up shortens that." } else why += if (rest.size < 12) "The voice hardly ever pauses here, so nothing is left between the words to clean." else "Between the words it is quiet already."
        // The notes.
        val m = DjTuner.notes(x); val tuned = DjTuner.tuning(m); val held = (1 until m.size).filter { m[it] > 0 && abs(m[it] - m[it - 1]) < 0.15f }.map { m[it] - tuned }
        if (held.size > 60) { val off = held.map { s -> (-3..3).map { Math.round(s) + it }.filter { DjTuner.allowed(it, key, 0) }.minOf { abs(it - s) }.toDouble() }.average() * 100
            if (off > 17) { l += f("tune", map(off, 17.0, 45.0, 0.55f, 0.75f), 1f, 0f, 0.5f, 0.5f, 0f); why += "The singing is ${off.roundToInt()} cents beside the notes on average. Autotune pulls it there." } else { l += f("tune", 0.35f, 0.6f, 0f, 0.5f, 0.5f, 0f); why += "The singing is only ${off.roundToInt()} cents beside the notes. A light, natural Autotune is enough." } }
        else why += "There are too few held notes here for Autotune: it is spoken, rapped or very short."
        // The colours: against what lies in the middle of the voice.
        val b = bands(x, { word.getOrElse(it) { false } }, 180, 350, 1200, 2000, 5000, 9000, 14000); val mud = b[0] - b[1]; val bright = b[3] - b[1]; val air = b[5] - b[3]
        var low = 0.5f; var mid = 0.5f; var high = 0.5f
        if (mud > 1) { low -= map(mud, 1.0, 8.0, 0.06f, 0.2f); why += "It is a little boomy. EQ takes ${"%.0f".format((0.5f - low) * 24)} dB out of the lows." }
        if (bright < -13) { mid += map(-bright, 13.0, 24.0, 0.05f, 0.18f); why += "It sits behind the music. EQ brings the middle up by ${"%.0f".format((mid - 0.5f) * 24)} dB." }
        if (air < -19) { high += map(-air, 19.0, 36.0, 0.06f, 0.2f); why += "It sounds dull. EQ adds ${"%.0f".format((high - 0.5f) * 24)} dB of highs." }
        l += f("eq", 0.3f, low, mid, high)
        // Loud and soft.
        val w = v.indices.filter { word[it] }.map { v[it] }.sorted(); val even = if (w.size < 10) 0.0 else 2 * db(w[w.size * 9 / 10].toDouble() / w[w.size * 3 / 10])
        l += f("comp", map(even, 5.0, 16.0, 0.25f, 0.65f), 0.25f, 1f); why += "Loud and soft words are ${even.roundToInt()} dB apart. ${if (even > 9) "The compressor evens them out." else "That is even: only a light compressor."}"
        // S and T.
        val hp = DjPlugs.Bi().high(5200.0); var sharp = 0; for (k in v.indices) { var h = 0f; for (j in k * 1024 until k * 1024 + 1024) { val q = hp.run((x[j * 2] + x[j * 2 + 1]) * 0.5f, 0); h += q * q }; h = sqrt(h / 1024); if (h > v[k] * 0.45f && h > top * 0.14f) sharp++ }
        val per = sharp * 100.0 / max(1, w.size); if (per > 2) { l += f("ess", map(per, 2.0, 12.0, 0.4f, 0.8f)); why += "S and T are sharp. “Softer S” takes them back." }
        if (long < 0.3) { l += f("echo", 0.6f, 0.25f, 0.12f); l += f("space", 0.4f, 0.15f, 0.4f); why += "A short echo and a small room put it into the song again." } else why += "It brings its own room, so no reverb."
        return Found(l, why)
    }

    private fun beat(x: FloatArray): Found {
        val l = ArrayList<DjFx>(); val why = ArrayList<String>(); val v = levels(x); val top = v.max(); val b = bands(x, { v.getOrElse(it) { 0f } > top * 0.05f }, 40, 110, 250, 1000, 4000, 12000)
        var peak = 0f; var s = 0.0; for (q in x) { peak = max(peak, abs(q)); s += q * q }; val crest = 20 * log10(peak / sqrt(s / x.size)); val low = b[0] - b[2]; val high = b[4] - b[2]
        var e = 0.5f; var h = 0.5f; var m = 0.5f
        if (low < 4) { e += map(4 - low, 0.0, 12.0, 0.05f, 0.2f); why += "The kick is thin. EQ adds ${"%.0f".format((e - 0.5f) * 24)} dB of lows." } else why += "The lows are strong enough."
        if (b[1] - b[0] > 0) { m -= 0.08f; why += "It is a bit boxy: 2 dB less in the middle." }
        if (high < -8) { h += map(-high, 8.0, 20.0, 0.05f, 0.18f); why += "Snare and hats are dull. EQ adds ${"%.0f".format((h - 0.5f) * 24)} dB of highs." }
        l += f("eq", 0f, e, m, h)
        if (crest < 13) { l += f("punch", map(13 - crest, 0.0, 6.0, 0.62f, 0.8f), 0.45f); why += "The strokes are flat (${crest.roundToInt()} dB above the rest). Punch gives them their front back." } else { l += f("comp", 0.4f, 0.55f, 0.6f); why += "The strokes stand ${crest.roundToInt()} dB above the rest. A compressor behind them makes it fuller." }
        l += f("drive", 0.22f, 0.8f, 0.5f); why += "A touch of drive glues it together."; return Found(l, why)
    }

    private fun music(x: FloatArray): Found {
        val why = ArrayList<String>(); val v = levels(x); val top = v.max(); val b = bands(x, { v.getOrElse(it) { 0f } > top * 0.05f }, 60, 200, 1000, 4000, 12000); var low = 0f; var mid = 0.5f; var high = 0.5f
        if (b[0] - b[1] > -4) { low = 0.4f; why += "It has a lot of low end, where kick and bass live. EQ cuts it below 100 Hz." }
        if (b[2] - b[1] > -12) { mid = 0.42f; why += "It is strong where voices are clear. EQ takes 2 dB out there to make room." }
        if (b[3] - b[2] < -14) { high = 0.57f; why += "It is a little dull. EQ adds 2 dB of highs." }
        if (why.isEmpty()) why += "It is well balanced already."
        return Found(listOf(f("eq", low, 0.5f, mid, high), f("comp", 0.3f, 0.35f, 1f), f("pump", 0.35f, 0.5f)), why + "It breathes a little with the beat, so the kick comes through.")
    }
}
