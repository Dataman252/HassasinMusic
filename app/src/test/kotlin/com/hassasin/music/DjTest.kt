package com.hassasin.music

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DjTest {
    /** A four-on-the-floor loop: kick on every beat (stronger on 1), hats between, a chord per bar. */
    private fun loop(bpm: Double, sec: Int, offset: Double = 0.4): FloatArray {
        val r = DjAnalyzer.RATE; val x = FloatArray(sec * r)
        val spb = 60 / bpm; var b = 0
        val roots = doubleArrayOf(220.0, 174.61, 261.63, 196.0)
        while (offset + b * spb < sec - 1) {
            val s = ((offset + b * spb) * r).toInt()
            val amp = if (b % 4 == 0) 0.6 else 0.45
            for (i in 0 until r / 6) if (s + i < x.size) x[s + i] += (amp * exp(-i / (r * 0.05)) * sin(2 * PI * 55 * i / r)).toFloat()
            val h = s + (spb / 2 * r).toInt()
            for (i in 0 until r / 40) if (h + i < x.size) x[h + i] += (0.08 * exp(-i / (r * 0.006)) * Math.random()).toFloat()
            val f = roots[(b / 4) % 4]
            for (i in 0 until (spb * r).toInt()) if (s + i < x.size) x[s + i] += (0.06 * (sin(2 * PI * f * i / r) + sin(2 * PI * f * 1.5 * i / r))).toFloat()
            b++
        }
        return x
    }

    @Test fun tempoOfClickedMusic() {
        for (bpm in listOf(84.0, 98.0, 110.5, 124.0, 128.0, 140.0)) {
            val d = DjAnalyzer.analyze(loop(bpm, 60))
            println("made at $bpm: found ${d.bpm} conf ${d.confidence} steady ${d.steady} first beat ${d.beats.first()} bar ${d.bar}")
            assertEquals(bpm, d.bpm.toDouble(), 0.05, "tempo")
            assertTrue(d.steady); assertTrue(d.sure)
            // Every beat within 15 ms of the made ones, and the bar on the strong beat.
            val spb = 60 / bpm
            val err = d.beats.filter { it > 1 && it < 58 }.map { val k = (it - 0.4) / spb; abs(k - Math.round(k)) * spb }
            assertTrue(err.max() < 0.015, "beat error ${err.max()}")
            val one = Math.round((d.beats[d.bar] - 0.4) / spb).toInt()
            assertEquals(0, Math.floorMod(one, 4), "bar")
        }
    }

    @Test fun keysOnTheWheel() {
        assertEquals("8B", "${DjInfo.camelotNo(0)}B"); assertEquals(8, DjInfo.camelotNo(12 + 9)) // C major, A minor
        assertEquals(9, DjInfo.camelotNo(7)); assertEquals(5, DjInfo.camelotNo(12)) // G major 9B, C minor 5A
        assertTrue(DjInfo.keyDistance(0, 21) < 0.2f); assertTrue(DjInfo.keyDistance(0, 6) > 0.8f)
        assertEquals(1.0, DjInfo.tempoRatio(66.0, 132.0), 1e-9)
    }

    /** Real songs when they are on this computer (mono 22 050 Hz float files in DJ_DIR). */
    @Test fun realSongs() {
        val dir = File(System.getenv("DJ_DIR") ?: return)
        val out = dir.listFiles { f -> f.name.endsWith(".f32") }!!.sorted().toList().map { f ->
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x)
            val t0 = System.nanoTime(); val d = DjAnalyzer.analyze(x); val ms = (System.nanoTime() - t0) / 1000000
            File(dir, f.name.replace(".f32", ".beats.txt")).writeText(d.beats.joinToString("\n"))
            "%s bpm %.2f conf %.2f steady %-5s bar %d phr %d key %s %s lufs %.1f start %.1f intro %.1f peak %.1f outro %.1f end %.1f dur %.1f energy %.2f (%d ms)".format(f.name, d.bpm, d.confidence, d.steady, d.bar, d.phrase, d.keyName, d.camelot, d.lufs, d.start, d.introEnd, d.peak, d.outroStart, d.end, d.durSec, d.energy, ms)
        }
        File(dir, "analysis.txt").writeText(out.joinToString("\n"))
    }

    /** Band levels of the songs in DJ_DIR, for teaching [DjVoice] what a singer looks like. */
    @Test fun dumpSpec() {
        val dir = File(System.getenv("DJ_DIR") ?: return)
        dir.listFiles { f -> f.name.endsWith(".f32") }!!.sorted().forEach { f ->
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x)
            DjAnalyzer.onSpec = { s -> val o = ByteBuffer.allocate(8 + s.size * s[0].size * 4).order(ByteOrder.LITTLE_ENDIAN); o.putInt(s.size).putInt(s[0].size); for (r in s) for (v in r) o.putFloat(v); File(dir, f.name.replace(".f32", ".spec")).writeBytes(o.array()) }
            val d = DjAnalyzer.analyze(x); DjAnalyzer.onSpec = null
            println("${f.name} ${"%.1f".format(d.bpm)} intro ${d.introEnd} peak ${d.peak} outro ${d.outroStart} breaks ${d.breaks.map { "%.0f-%.0f".format(d.secAt(it.first + 0.0), d.secAt(it.last + 1.0)) }} drops ${d.drops.map { "%.0f".format(d.secAt(it + 0.0)) }}")
        }
    }

    @Test fun tempoTable1() = table(System.getenv("DJ_DIR"))
    /** Tempo and trust for a folder of songs (DJ_DIR2). */
    @Test fun tempoTable() = table(System.getenv("DJ_DIR2"))
    private fun table(path: String?) {
        val dir = File(path ?: return)
        dir.listFiles { f -> f.name.endsWith(".f32") }!!.sorted().parallelStream().map { f ->
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x)
            val d = DjAnalyzer.analyze(x); File(dir, f.name.replace(".f32", ".beats.txt")).writeText(d.beats.joinToString("\n"))
            File(dir, f.name.replace(".f32", ".snd.txt")).writeText(d.sound.joinToString("\n"))
            File(dir, f.name.replace(".f32", ".voice.txt")).writeText(d.beats.indices.joinToString("\n") { "${d.beats[it]} ${d.voice[it].toInt() and 255}" })
            "${f.name.take(3)} %.2f conf %.2f steady %s bar %d sure %s".format(d.bpm, d.confidence, d.steady, d.bar, d.sure)
        }.toList().forEach { println(it) }
    }

    // ---- the engine ----

    private class Mem(val x: FloatArray) : DjPcm {
        override val ready get() = total; override val total = (x.size / 2).toLong()
        override fun read(pos: Long, dst: FloatArray, n: Int) { for (i in 0 until n * 2) { val k = pos * 2 + i; dst[i] = if (k in 0 until x.size.toLong()) x[k.toInt()] else 0f } }
    }
    /** The 22 050 Hz loop, made at 48 000 Hz instead, in stereo. */
    private fun song(bpm: Double, sec: Int): Pair<DjInfo, Mem> {
        val lo = loop(bpm, sec); val x = FloatArray(sec * 48000 * 2)
        for (i in 0 until sec * 48000) { val p = i * 22050.0 / 48000; val k = p.toInt(); val f = (p - k).toFloat(); val v = lo.getOrElse(k) { 0f } * (1 - f) + lo.getOrElse(k + 1) { 0f } * f; x[i * 2] = v; x[i * 2 + 1] = v }
        return DjAnalyzer.analyze(lo) to Mem(x)
    }
    private fun wav(f: File, x: FloatArray) {
        val b = ByteBuffer.allocate(44 + x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + x.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(48000).putInt(192000).putShort(4).putShort(16).put("data".toByteArray()).putInt(x.size * 2)
        for (v in x) b.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort()); f.writeBytes(b.array())
    }
    private fun wrap(x: Double) = x - Math.rint(x)

    @Test fun keyLockKeepsPitchAndTime() {
        val sec = 20; val x = FloatArray(sec * 96000) { sin(2 * PI * 440 * (it / 2) / 48000).toFloat() * 0.4f }
        for (v in listOf(1.0, 1.05, 0.93)) {
            val d = DjDeck(0); d.put(null, Mem(x), 1.0); d.tempo = v; d.playing = true
            var cross = 0; var last = 0f; var jump = 0f; val blocks = 48000 * 10 / 256; var prev = 0f
            for (b in 0 until blocks) { d.fill(256); for (i in 0 until 256) { val s = d.outL[i]; if (last <= 0 && s > 0) cross++; if (b > 5) jump = maxOf(jump, abs(s - prev)); prev = s; last = s } }
            val t = blocks * 256 / 48000.0
            println("speed $v: pitch ${cross / t} Hz, moved ${"%.4f".format(d.sec - 1)} s in $t, biggest step $jump")
            assertEquals(440.0, cross / t, 0.6); assertEquals(1 + t * v, d.sec, 0.03)
            assertTrue(jump < 0.4f * 2 * PI * 440 / 48000 * 1.25, "clicks: $jump")
        }
    }

    @Test fun automixStaysOnTheBeat() {
        for ((x, y) in listOf(120.0 to 126.0, 128.0 to 122.0, 90.0 to 90.0, 140.0 to 72.0)) {
            val (ia, pa) = song(x, 70); val (ib, pb) = song(y, 70)
            val e = DjEngine(); e.load(0, ia, pa, 20.0, 0f); e.load(1, ib, pb, 0.0, 0f)
            val m = DjPlan.plan(ia, ib, 20.0)
            println("$x -> $y: $m")
            assertTrue(m.style == DjStyle.BLEND || m.style == DjStyle.FILTER)
            e.post { e.decks[0].playing = true }; e.schedule(m, 0)
            var done = -1; e.onMixed = { done = it }
            val out = FloatArray(512); var worst = 0.0; var bars = 0.0; var peak = 0f; var t = 0; val all = ArrayList<FloatArray>()
            while (t < 48000 * 60 && (done < 0 || t < 48000 * 48)) {
                e.render(out, 256); t += 256; all += out.copyOf()
                for (s in out) peak = maxOf(peak, abs(s))
                if (e.progress in 0.02f..0.98f) {
                    val k = if (ib.bpm / ia.bpm < 0.71) 0.5 else if (ib.bpm / ia.bpm > 1.41) 2.0 else 1.0
                    worst = maxOf(worst, abs(wrap(e.decks[0].beat * k - e.decks[1].beat)))
                    if (k == 1.0) bars = maxOf(bars, abs(wrap((e.decks[0].beat - ia.bar - (e.decks[1].beat - ib.bar)) / 4)) * 4)
                }
            }
            repeat(4500) { e.render(out, 256) } // 24 s: it goes back to its own speed over 32 beats
            println("  worst beat error ${"%.1f".format(worst * 60000 / ib.bpm)} ms, bars off by ${"%.3f".format(bars)} beats, after: deck $done speed ${e.decks[1].speed}, peak $peak")
            assertEquals(1, done); assertTrue(worst * 60 / ib.bpm < 0.016, "beats $worst"); assertTrue(bars < 0.05)
            assertEquals(1.0, e.decks[1].speed, 1e-4); assertTrue(!e.decks[0].playing); assertTrue(peak <= 0.98f)
        }
    }

    @Test fun plannerPicksTheRightMix() {
        val (a, _) = song(120.0, 60); val (far, _) = song(100.0, 60)
        assertEquals(DjStyle.BRIDGE, DjPlan.plan(a, far, 5.0).style); assertEquals(DjStyle.ECHO, DjPlan.plan(a, far, 5.0, DjTaste(bridge = false)).style)
        val noise = DjAnalyzer.analyze(FloatArray(22050 * 40) { ((Math.random() - 0.5) * 0.2).toFloat() })
        println("noise conf ${noise.confidence}")
        assertTrue(!noise.sure); assertEquals(DjStyle.FADE, DjPlan.plan(a, noise, 5.0).style)
        val soon = DjPlan.plan(a, a, 10.0, soon = true); assertTrue(soon.startA in 10.3..13.0, "$soon"); assertTrue(a.isBar(Math.round(a.beatAt(soon.startA)).toInt()))
        assertTrue(DjPlan.cost(a, a) < DjPlan.cost(a, far))
    }

    /** Every kind of mix, played: the next song lands on this song's beat grid, at full level, at its own speed in the end. */
    @Test fun everyStyleLandsOnTheBeat() {
        val (ia, pa) = song(120.0, 70); val (ib, pb) = song(129.0, 70); val (ic, pc) = song(122.0, 70)
        for (st in listOf(DjStyle.CLIMB, DjStyle.DROP, DjStyle.ECHO, DjStyle.GAP, DjStyle.ROLL, DjStyle.BRAKE, DjStyle.BREAK)) {
            val (i2, p2) = if (st == DjStyle.DROP) ic to pc else ib to pb
            val o = ia.nearestBar(40.0); val into = i2.nearestBar(12.0); val len = when (st) { DjStyle.CLIMB, DjStyle.DROP -> 16; DjStyle.ROLL, DjStyle.BREAK -> 8; else -> 4 }
            val r = DjInfo.tempoRatio(i2.bpm.toDouble(), ia.bpm.toDouble()); val meet = if (st == DjStyle.CLIMB) 1 / Math.sqrt(r) else 1.0
            val m = DjMix(st, ia.secAt(o + 0.0), i2.secAt(into + 0.0), len, len * ia.spb, "", if (st == DjStyle.DROP) 1f else 0.5f, together = st == DjStyle.CLIMB || st == DjStyle.DROP, ramp = if (st == DjStyle.CLIMB) 32 else 0, meet = meet, ease = if (st == DjStyle.CLIMB) 32 else if (st == DjStyle.DROP) 16 else 0)
            val e = DjEngine(); e.load(0, ia, pa, 20.0, 0f); e.load(1, i2, p2, 0.0, 0f); e.post { e.decks[0].playing = true }; e.schedule(m, 0)
            var done = -1; e.onMixed = { done = it }
            val out = FloatArray(512); var land = Double.NaN; var vmax = 0.0; var vmin = 9.0; var t = 0; var jump = 0f; var prev = 0f; var peak = 0f; var late = 0.0; var gap = 0
            while (t < 48000 * 48) {
                val p0 = e.progress; e.render(out, 256); t += 256
                val a = e.decks[0]; val b = e.decks[1]
                if (e.progress in 0.02f..0.98f) { if (m.together) { vmax = maxOf(vmax, abs(a.tempo - 1), abs(b.tempo - 1)); late = maxOf(late, abs(wrap(a.beat - b.beat))) } }
                // The beat of the old song at the moment the new one starts.
                if (land.isNaN() && b.playing) land = (ia.beatAt(a.at / 48000) - o) - (b.sec - m.startB) * ia.bpm / 60 * (if (m.together) 1 / b.tempo else 1.0)
                for (s in out) peak = maxOf(peak, abs(s)); for (q in 0 until 256) { jump = maxOf(jump, abs(out[q * 2] - prev)); prev = out[q * 2] }
            }
            println("$st: starts at beat ${"%.3f".format(land)} of $len, tempo moves at most ${"%.1f".format(vmax * 100)}%, beats apart ${"%.1f".format(late * 60000 / i2.bpm)} ms, done $done, speed after ${"%.4f".format(e.decks[1].speed)}, peak ${"%.2f".format(peak)}, biggest step ${"%.3f".format(jump)}")
            assertEquals(1, done); assertEquals(if (st.cut) len.toDouble() else 0.0, land, 0.03); assertEquals(1.0, e.decks[1].speed, 1e-4); assertTrue(!e.decks[0].playing && !e.decks[0].slipping)
            if (m.together) { assertTrue(vmax < 0.053, "tempo $vmax"); assertTrue(late * 60 / i2.bpm < 0.02) }
            assertTrue(peak <= 0.98f)
        }
    }

    /** A held roll gives the song back where it would have been. */
    /** Two synced decks: whatever is done to either, the beats and the first beats of the bars fall together again at once. */
    @Test fun syncStaysOnTheOne() {
        for ((x, y) in listOf(120.0 to 126.0, 120.0 to 62.0, 90.0 to 176.0, 128.0 to 100.0)) {
            val (i, p) = song(x, 90); val (j, q) = song(y, 90); val e = DjEngine(); val out = FloatArray(512); val a = e.decks[0]; val b = e.decks[1]
            e.load(0, i, p, 5.0, 0f); e.load(1, j, q, 7.3, 0f)
            fun run(sec: Double) = repeat((sec * 48000 / 256).toInt()) { e.render(out, 256) }
            fun off(bars: Boolean): Double { val k = b.rate / a.rate; val kk = if (k < .71) .5 else if (k > 1.41) 2.0 else 1.0; val u = if (!bars) 1.0 else if (kk == 0.5) 2.0 else 4.0; val z = (a.beat - i.bar) * kk - (b.beat - j.bar); return abs(z - Math.rint(z / u) * u) / b.rate * 1000 }
            fun check(what: String, bars: Boolean = true) { run(0.12); val at = off(bars); var worst = 0.0; repeat(20) { run(0.1); worst = maxOf(worst, off(bars)) }; println("$x with $y, $what: ${"%.1f".format(at)} ms, later at most ${"%.1f".format(worst)} ms"); assertTrue(at < 16 && worst < 16, what) }
            e.post { a.playing = true }; run(1.37)
            e.sync(1); run(0.3); e.post { b.playing = true }; check("started in time")
            e.seek(1, 33.33); check("jumped"); e.seek(0, 41.9); check("the other one jumped")
            for (d in listOf(b, a)) { d.holdAt = d.sec; d.held = true; run(0.2); d.holdAt += 0.87; run(0.5); d.held = false; check("deck ${d.id} scratched", false) }
            e.post { b.playing = false }; run(0.5); e.post { b.jump(20.21 * 48000); b.playing = true }; check("stopped, moved and started")
            e.post { a.tempo = 1.04 }; run(1.0); check("the other one sped up")
            e.sync(1); e.sync(0); run(0.1); check("sync the other way round")
        }
    }

    private fun mm(s: Double) = "%d:%02d".format(s.toInt() / 60, s.toInt() % 60)
    @Test fun sameWordInEveryScript() {
        fun k(s: String) = DjWords.lines(listOf(LyricLine(0, s)))[0].keys.last()
        for (g in listOf(listOf("दिल", "dil", "Dill", "دل"), listOf("प्यार", "pyaar", "pyar"), listOf("ishq", "ishk", "इश्क़"), listOf("जहाँ", "jahan", "jahaan"), listOf("ज़िंदगी", "zindagi", "jindagi"), listOf("वफ़ा", "wafa", "vafaa")))
            println(g.joinToString { "$it=${k(it)}" }.also { _ -> assertEquals(1, g.map(::k).toSet().size, "$g ${g.map(::k)}") })
    }

    @Test fun soundsAreNotWords() {
        for (w in listOf("hooo", "ooh", "lalala", "nanana", "heyyy", "aaa", "oh", "yeah")) assertTrue(!DjWords.tells(DjWords.key(w)), w)
        for (w in listOf("sajna", "duniya", "khushi", "dil", "ishq", "hawa", "door", "pyaar", "love")) assertTrue(DjWords.tells(DjWords.key(w)), w)
    }

    /** Do lyric times agree with the singing that is heard? Every song with its own words, and with those of others. */
    @Test fun lyricTimes() {
        val dir = File(System.getenv("DJ_DIR2") ?: return)
        val all = File(dir, "lrcdl").listFiles()!!.sorted().toList().parallelStream().map { f ->
            val k = f.nameWithoutExtension; val b = ByteBuffer.wrap(File(dir, "$k.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x)
            Triple(k, DjAnalyzer.analyze(x), DjWords.lines(LyricsRepo.parse(f.readText(), null, false, "").synced!!)) }.toList()
        for (a in all) {
            val (at, s, s0) = DjWords.timing(a.third, a.second); val o = all.filter { it !== a }.map { DjWords.timing(it.third, a.second).second }.sorted()
            println("${a.first} own: shift %.2f s score %.2f (unshifted %.2f) | others' words: middle %.2f, best %.2f, over 0.35: %d of %d".format(at, s, s0, o[o.size / 2], o.last(), o.count { it > 0.35 }, o.size))
        }
    }

    /** Words shared by the songs that have timed lyrics here, and three such mixes written out to listen to. */
    @Test fun wordPlay() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val names = File(dir, "names.txt").readLines().associate { it.substringBefore("|") to it.substringAfterLast("/").substringBeforeLast(".").take(26) }
        val all = File(dir, "lrcdl").listFiles()!!.sorted().toList().parallelStream().map { f ->
            val k = f.nameWithoutExtension; val b = ByteBuffer.wrap(File(dir, "$k.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x)
            Triple(k, DjAnalyzer.analyze(x), DjWords.lines(LyricsRepo.parse(f.readText(), null, false, "").synced!!)) }.toList()
        var n = 0; var pairs = 0; val out = ArrayList<String>()
        for (a in all) for (b in all) if (a !== b) { pairs++; val l = DjWords.links(a.third, b.third, a.second, b.second); if (l.isNotEmpty()) { n++; val x = l[0]; out += "%.2f %s|%s|%s|%.2f|%.2f|%s".format(x.weight, a.first, b.first, x.word, a.second.secAt(x.out + 0.0), b.second.secAt(x.into + 0.0), "${names[a.first]} -> ${names[b.first]} (${a.second.bpm.toInt()}/${b.second.bpm.toInt()}) cost ${"%.2f".format(DjPlan.cost(a.second, b.second))}, ${l.size} places") } }
        println("$n of $pairs pairs share a word at the right place"); out.sortedDescending().forEach(::println); File(dir, "links.txt").writeText(out.sortedDescending().joinToString("\n"))
    }

    /** Word changes on songs whose words are known to the instant: the word is said once, and nothing is cut off. */
    @Test fun wordIsSaidOnce() {
        val (i, _) = song(120.0, 60); val rnd = java.util.Random(3); var here = 0; var there = 0; var none = 0
        repeat(400) {
            // "a b WORD c d" at any place against the beat in both songs, words 0.2-0.5 s long.
            fun line(t0: Double, lead: Int): DjHeard { var t = t0; val s = ArrayList<Double>(); val e = ArrayList<Double>(); repeat(lead + 3) { s += t; t += 0.2 + rnd.nextDouble() * 0.3; e += t }; return DjHeard(s, e) }
            val la = rnd.nextInt(3); val p = line(30 + rnd.nextDouble(), la); val q = line(20 + rnd.nextDouble(), 0); fun l(t: DjHeard) = DjLine(t.starts[0], t.ends.last(), t.starts.map { "x" }, t.starts.map { "x" })
            val k = DjWords.exact(DjLink("x", 0, 0, 1f, l(p), la, l(q), 0), p, q, i, i); if (k == null) { none++; return@repeat }
            val m = DjPlan.word(i, i, k); assertTrue(m.together); val out = m.startA + m.seconds * m.swap + k.late * i.spb; val into = m.into + k.late * i.spb
            if (k.mine) { there++; assertTrue(out >= p.ends[la] - 0.19, "own word cut: ${out - p.ends[la]}"); assertTrue(into <= q.starts[1] - 0.02 && into > q.ends[0] - 0.3, "next word ${q.starts[1] - into}") }
            else { here++; assertTrue(out <= p.starts[la] - 0.02, "word begun: ${out - p.starts[la]}"); assertTrue(into <= q.starts[0] - 0.02 && into > q.starts[0] - 0.5, "word cut: ${q.starts[0] - into}") }
        }
        println("said by the next singer $here, by this one $there, no good fit $none of 400"); assertTrue(none < 100)
    }

    /** The real word plays written out: DJ_DIR2/word-*.wav, 8 s before and after. The word times are in said.txt: from|to|word|begins|ends|begins there|the word after it there. */
    @Test fun wordSound() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val e = DjEngine()
        for ((n, r) in File(dir, "said.txt").readLines().filter { it.isNotBlank() }.map { it.split("|") }.withIndex()) {
            fun info(k: String): DjInfo { val b = ByteBuffer.wrap(File(dir, "$k.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x); return DjAnalyzer.analyze(x) }
            fun pcm(k: String) = ByteBuffer.wrap(File(dir, "$k.st").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> Mem(FloatArray(b.remaining()).also { b.get(it) }) }
            val a = info(r[0]); val b = info(r[1]); val t = r.drop(3).map { it.toDouble() }; val lead = r[2].startsWith("+")
            val p = if (lead) DjHeard(listOf(t[0] - 1, t[0]), listOf(t[0], t[1])) else DjHeard(listOf(t[0]), listOf(t[1])); val q = DjHeard(listOf(t[2], t[3], t[3] + 0.4), listOf(t[3], t[3] + 0.4, t[3] + 0.8)); fun l(h: DjHeard) = DjLine(h.starts[0], h.ends.last(), h.starts.map { "x" }, h.starts.map { "x" })
            val k = DjWords.exact(DjLink(r[2], 0, 0, 1f, l(p), p.ends.size - 1, l(q), 0), p, q, a, b); if (k == null) { println("$n ${r[2]}: no good fit"); continue }
            val m = DjPlan.word(a, b, k); e.load(0, a, pcm(r[0]), m.startA - 6, -11f - a.lufs); e.load(1, b, pcm(r[1]), 0.0, -11f - b.lufs); val out = FloatArray(512); e.post { e.cross = 0f; e.decks[0].playing = true; e.decks[1].playing = false }; e.render(out, 256); e.schedule(m, 0)
            val at = 6 + if (m.together) m.seconds * m.swap + k.late * a.spb else m.seconds; val all = FloatArray(((at + 7) * 93.75).toInt() * 1024); for (x in 0 until all.size / 512) { e.render(out, 256); out.copyInto(all, x * 512) }
            wav(File(dir, "word-${"%02d".format(n)}.wav"), all); println("$n ${r[2]} said ${if (k.mine) "here" else "there"}, weight ${"%.2f".format(k.weight)}: change at ${"%.2f".format(m.startA + at - 6)} s (word ${r[3]}-${r[4]}), ${"%.1f".format(at)} s into the file, ${m.style} ${m.together}, peak ${all.maxOf { abs(it) }}")
            e.cancelMix(); e.render(out, 256)
        }
    }

    /** How far a stretched song is from the ideal, in dB of its spectrum: the way it was done while playing, and in advance. */
    @Test fun stretchIsClean() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val f = DjFft(2048); val win = FloatArray(2048) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / 2048)).toFloat() }
        fun spec(x: FloatArray, at: Int): FloatArray { val a = FloatArray(2048) { val q = (at + it) * 2; if (q in 0 until x.size - 1) (x[q] + x[q + 1]) * win[it] else 0f }; val b = FloatArray(2048); f.run(a, b); return FloatArray(700) { 10 * kotlin.math.log10(a[it] * a[it] + b[it] * b[it] + 1e-4f) } }
        fun far(x: FloatArray, y: FloatArray, k: Double): Double { var s = 0.0; var c = 0; var t = 48000; while (t < x.size / 2 - 60000) { val a = spec(x, t); val y0 = (0..6).minOf { o -> val b = spec(y, (t * k).toInt() + (o - 3) * 160); var d = 0.0; var e = 0.0; val top = a.max(); for (i in 2 until 700) if (a[i] > top - 45) { val g = (a[i] - top + 45) / 45.0; d += abs(a[i] - b[i]) * g; e += g }; d / e }; if (a.max() > 20) { s += y0; c++ }; t += 4800 }; return s / c }
        for (u in listOf("u01.v", "u02.v", "t11.m", "t02.m", "u01.m")) {
            val name = u.take(3); val at = 75L * 48000 * 8; fun part(n: String): FloatArray { val b = ByteArray(12 * 48000 * 8); java.io.RandomAccessFile(File(dir, n), "r").use { it.seek(at); it.readFully(b) }; val z = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(z.remaining()).also { z.get(it) } }
            val v = part("$name.v"); val x = if (u.endsWith("v")) v else part("$name.st").let { s -> FloatArray(s.size) { s[it] - v[it] } }
            for (k in listOf(0.975, 1.025, 1.06)) {
                val d = DjDeck(0); val i = DjInfo(12f, 120f, 1f, true, FloatArray(20) { it * 0.5f }, 0, 0, 0, -11f, 0f, 12f, 0f, 12f, 0f, 0.5f, ByteArray(0)); d.put(i, Mem(x), 0.0); d.tempo = 1 / k; d.speed = 1 / k; d.tight = true; d.playing = true
                val old = FloatArray((x.size * k).toInt() / 512 * 512); for (q in 0 until old.size / 512) { d.fill(256); for (z in 0 until 256) { old[q * 512 + z * 2] = d.outL[z]; old[q * 512 + z * 2 + 1] = d.outR[z] } }
                val t0 = System.nanoTime(); val y = DjStretch.run(x, k); val ms = (System.nanoTime() - t0) / 1_000_000; val o = far(x, old, k); val w = far(x, y, k)
                println("$u x$k: while playing ${"%.2f".format(o)} dB off, in advance ${"%.2f".format(w)} dB off, ${DjStretch.joins} joins in 12 s, alike ${"%.3f".format(DjStretch.alike)}, $ms ms"); assertEquals(x.size * k, y.size.toDouble(), 8.0)
            }
        }
    }

    /** Does the reading of a song know where it is sung? Against the voice taken out of it. */
    @Test fun knowsWhereItIsSung() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        for (h in listOf("u01", "u02", "t02", "t05", "t08", "t11", "t15", "t29")) {
            val a = DjAnalyzer.analyze(floats("$h.f32")); val v = floats("$h.v"); val lv = FloatArray(v.size / 2048) { var s = 0.0; for (j in it * 2048 until it * 2048 + 2048) s += v[j] * v[j]; kotlin.math.sqrt(s / 2048).toFloat() }; val full = lv.sorted()[lv.size * 9 / 10]
            fun real(q: Int): Boolean { val x = (a.secAt(q - 0.1) * 46.875).toInt(); val y = (a.secAt(q + 0.85) * 46.875).toInt(); var n = 0; for (k in x..y) if (k in lv.indices && lv[k] > full * 0.2f) n++; return n * 4 >= y - x + 1 }
            val r = a.beatAt(a.start.toDouble()).toInt() + 1 until a.beatAt(a.end.toDouble()).toInt() - 1
            for (cut in listOf(102, 128, 153, 180)) { var ok = 0; var miss = 0; var more = 0; for (q in r) { val x = real(q); val y = q in a.voice.indices && (a.voice[q].toInt() and 255) >= cut; if (x == y) ok++ else if (x) miss++ else more++ }; if (cut == 153 || h == "u01") println("$h cut $cut: right ${100 * ok / r.count()}%, missed ${100 * miss / r.count()}%, too many ${100 * more / r.count()}%") }
            if (h == "u01") println(r.take(200).joinToString("") { if (real(it)) "s" else "." } + "\n" + r.take(200).joinToString("") { if (a.sings(it)) "s" else "." })
        }
    }

    @Test fun replaysCount() {
        assertEquals(mapOf(12 to 1f, 13 to 1f, 14 to 1f), Replays.parts(75.0, 60.0)); assertEquals(7, Replays.parts(200.0, 62.0).size); assertEquals(setOf(20, 21, 22), Replays.parts(10.0, 100.0).keys)
        assertTrue(Replays.parts(90.0, 0.0).isEmpty()); assertTrue(Replays.parts(50.0, 50.8).isEmpty())
    }
    /** Is the chorus found? Lines that are sung again and again in the timed lyrics say where it really is. */
    @Test fun findsTheChorus() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val rx = Regex("\\[(\\d+):(\\d+(?:\\.\\d+)?)]")
        val rows = File(dir, "lrcdl").listFiles()!!.sorted().toList().parallelStream().map { f ->
            val name = f.name.substringBefore("."); val s = File(dir, "$name.f32"); if (!s.exists()) return@map null
            val b = ByteBuffer.wrap(s.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x); val t0 = System.nanoTime(); val i = DjAnalyzer.analyze(x)
            val lines = f.readLines().flatMap { l -> val t = l.replace(rx, "").replace(Regex("<[^>]*>"), "").lowercase().filter { it.isLetter() || it == ' ' }.trim(); rx.findAll(l).map { m -> m.groupValues[1].toInt() * 60 + m.groupValues[2].toDouble() to t }.toList() }.sortedBy { it.first }
            val real = lines.filter { it.second.length > 6 }; val n = real.groupBy { it.second }.mapValues { (_, v) -> var c = 0; var last = -99.0; for (q in v) { if (q.first - last > 15) { c++; last = q.first } }; c }; val most = n.values.maxOrNull() ?: 0
            if (real.size < 12 || most < 2) return@map null
            fun cover(a: Double, z: Double, least: Int): Double { var s = 0.0; for ((k, l) in lines.withIndex()) { if ((n[l.second] ?: 0) < least) continue; val e = minOf(l.first + 7, lines.getOrNull(k + 1)?.first ?: i.end.toDouble()); s += maxOf(0.0, minOf(z, e) - maxOf(a, l.first)) }; return s / (z - a) }
            val all = (i.bar..i.beats.size - 34 step 4).toList(); val top = all.maxByOrNull { i.chorus(it, 8) } ?: return@map null; fun at(q: Int) = cover(i.secAt(q.toDouble()), i.secAt(q + 32.0), 2)
            val p = i.nearestBar(i.peak.toDouble()); val r = doubleArrayOf(all.map(::at).average(), at(p), at(top)); println("$name most $most: usual %.2f, loudest part %.2f, found %.2f at %.0f s; choruses %s; best possible %.2f (%d ms)".format(r[0], r[1], r[2], i.secAt(top.toDouble()), i.choruses.joinToString { "%.0f-%.0f".format(i.secAt(it.first.toDouble()), i.secAt(it.last.toDouble())) }, all.maxOf(::at), (System.nanoTime() - t0) / 1_000_000)); r
        }.toList().filterNotNull()
        println("${rows.size} songs: usual %.2f, loudest part %.2f, found %.2f".format(rows.map { it[0] }.average(), rows.map { it[1] }.average(), rows.map { it[2] }.average()))
        assertTrue(rows.map { it[2] }.average() > rows.map { it[0] }.average() + 0.12, "the chorus is not found better than by chance")
    }

    /** Holds Peak through two real songs with their voices taken out (.v files): who sings when, on the beat, without clicks. */
    @Test fun peakFillsTheGaps() {
        val dir = File(System.getenv("DJ_DIR2") ?: return)
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        for ((h, g, from) in listOf(Triple("u01", "u02", 62.0), Triple("u02", "u01", 150.0), Triple("t29", "t11", 60.0), Triple("t05", "t02", 90.0)).let { l -> System.getenv("PEAK")?.let { l.slice(listOf(it.toInt())) } ?: l }) {
            val a = DjAnalyzer.analyze(floats("$h.f32")); val b = DjAnalyzer.analyze(floats("$g.f32")); val mix = floats("$h.st"); val voice = floats("$h.v"); val his = floats("$g.st"); val hisV = floats("$g.v"); val (s, _) = DjPeaks.shift(a.key, b.key)
            val st = DjStems.STEP * 2; val whole = Mem(mix); val tempo = { q: Int -> DjInfo.tempoRatio(b.rateAt(b.secAt(q.toDouble())), a.rateAt(from)) }; DjPeaks.tell = { println("    $it") }
            val piece: suspend (Long) -> DjPiece? = { at -> DjPiece(at, FloatArray(st) { val q = at.toInt() * 2 + it; if (q in his.indices) his[q] else 0f }, FloatArray(st) { val q = at.toInt() * 2 + it; if (q in hisV.indices) hisV[q] else 0f }) }
val line = kotlinx.coroutines.runBlocking { DjPeaks.vocal(b, emptyList(), piece = piece) }; if (line == null) { println("$g: no line comes out clean enough, another song is taken"); continue }; val loops = kotlinx.coroutines.runBlocking { DjPeaks.loop(b, piece = piece) }!!
            val (x, y) = DjPeaks.fit(b, line, loops, DjPeaks.drums(a, a.beatAt(from).toInt()) { at, z, n -> whole.read(at, z, n) }, a.rateAt(from), s); val stem = DjStem()
            println("    line from ${"%.2f".format(x.from)}, stops ${x.ends.joinToString { "%.2f".format(it) }}, round after ${x.beats}; loud ${"%.3f".format(x.loud)}, loop ${"%.3f".format(y.loud)}")
            fun save(n: String, c: DjClip) { val z = FloatArray((c.pcm.total * 2).toInt()); c.pcm.read(0, z, z.size / 2); wav(File(dir, n), z) }; save("clip-$g-line.wav", x); save("clip-$g-loop.wav", y)
            // Round and round by themselves: the joins must not stand out.
            for (cl in listOf(x, y)) { val dk = DjDeck(2); dk.put(cl.info, cl.pcm, cl.info.secAt(cl.line + cl.from)); dk.free = true; dk.loopIn = dk.sec; dk.loopOut = cl.info.secAt(cl.line + cl.from + cl.beats); dk.loopOn = true; dk.playing = true
                val len = (dk.loopOut - dk.loopIn) * 48000; val z = FloatArray((len * 4 / 256).toInt() * 512); for (k in 0 until z.size / 512) { dk.fill(256); for (j in 0 until 256) { z[k * 512 + j * 2] = dk.outL[j]; z[k * 512 + j * 2 + 1] = dk.outR[j] } }
                fun steps(a: Int, n: Int): Float { var q = 0f; for (j in a until a + n) q = maxOf(q, abs(z[j * 2] - 2 * z[j * 2 - 2] + z[j * 2 - 4])); return q }
                val all = (4 until z.size / 1920 - 1).map { steps(it * 960, 960) }.sorted(); val seams = (1..3).map { steps((it * len).toInt() - 480, 960) }
                println("    joins of the ${if (cl === x) "line" else "loop"}: ${seams.joinToString { "%.3f".format(it) }}; elsewhere half under ${"%.3f".format(all[all.size / 2])}, all but 2% under ${"%.3f".format(all[all.size * 98 / 100])}"); assertTrue(seams.all { it <= all[all.size * 98 / 100] * 1.3f + 0.002f }, "a click at the join") }
            for (k in 0 until voice.size / st) stem.put(k, ShortArray(st) { (voice[k * st + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() })
            println("$h with $g: ${"%.1f".format(a.bpm)}/${"%.1f".format(b.bpm)} BPM, $s semitones; sings " + (0 until 66).joinToString("") { q -> val z = a.beatAt(from).toInt() + q; val d = DjDeck(0); d.put(a, whole, 0.0); d.stem = stem; if (d.singing(z)) "s" else "." })
            // Only the loop is heard, then only the song: their drums must fall together.
            fun alone(loop: Boolean): FloatArray { val e = DjEngine(); e.load(0, a, whole, from, -11f - a.lufs); val o = FloatArray(512); e.post { e.cross = 0f; e.decks[0].playing = true; if (loop) e.decks[0].level = 0f }; e.render(o, 256); val z = FloatArray(12 * 48000 * 2); for (k in 0 until z.size / 512) { if (k == 20 && loop) e.peakOn(x, y, 0, 2); e.render(o, 256); o.copyInto(z, k * 512) }; return DjHits.fold(DjHits.of(z)) { t -> a.beatAt(from + 256 / 48000.0 + t) - a.bar } }
            val (late, like) = DjHits.late(alone(false), alone(true)); println("    drums heard: loop ${"%+.1f".format(late * a.spb * 1000)} ms after the song's, ${"%.2f".format(like)} alike"); if (like > 0.25f) assertTrue(abs(late * a.spb) < 0.010, "drums apart")
            for ((way, name) in listOf("auto", "vocals", "music", "tap").withIndex()) {
                val e = DjEngine(); e.load(0, a, whole, from, -11f - a.lufs); val d = e.decks[0]; val out = FloatArray(512); e.post { d.stem = stem; e.cross = 0f; d.playing = true }; e.render(out, 256)
                val all = FloatArray((30 * 93.75 * 2).toInt() * 512); var off = 0.0; var on = 0; var first = 0; var step = 0f; var calm = 0f; val up = if (way == 3) 390 else 4500
                for (k in 0 until all.size / 512) {
                    if (k == 375) e.peakOn(x, y, 0, if (way == 3) 1 else way); if (k == up) e.peakOff(way == 3); e.render(out, 256); out.copyInto(all, k * 512)
                    if (e.peak != 0) { on++; if (first == 0) first = k; if (k > first + 100) off = maxOf(off, e.peakOff) }
                    for (j in 2 until 512) { val z = abs(out[j] - out[j - 2]); if (k < 375) calm = maxOf(calm, z) else step = maxOf(step, z) }
                }
                fun db(k0: Int, k1: Int): String { var q = 0.0; for (j in k0 * 512 until k1 * 512) q += all[j] * all[j]; return "%.1f".format(10 * kotlin.math.log10(q / ((k1 - k0) * 512) + 1e-9)) }
                println("  $name: in after ${"%.2f".format((first - 375) / 187.5)} s, on for ${"%.2f".format(on / 187.5)} s, off by ${"%.1f".format(off * 1000)} ms, before ${db(100, 375)} dB, during ${db(first + 20, minOf(first + on - 5, all.size / 512))} dB, loudest ${"%.2f".format(all.maxOf { abs(it) })}, biggest step ${"%.2f".format(step)} (without ${"%.2f".format(calm)}) | ${e.peakTold}")
                wav(File(dir, "peak-$h-$name.wav"), all); assertEquals(0, e.peak); assertTrue(off < 0.03, "off the beat by $off"); assertTrue(e.peakTold.isNotEmpty())
                if (way == 1) assertTrue(!e.peakTold.contains("loop")); if (way == 2) assertTrue(!e.peakTold.contains("line")); if (way == 3) assertEquals(x.ends.last(), on / 187.5 * a.bpm / 60, 0.7, "a tap is one line")
            }
        }
    }

    /** Pieces of one song on the pads over another one: in time, no clicks where a loop comes round, every effect keeps its length and stays clean. */
    @Test fun padsKeepTime() {
        val dir = File(System.getenv("DJ_DIR2") ?: return)
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val (h, g, from) = listOf(Triple("u01", "u02", 62.0), Triple("u02", "u01", 150.0), Triple("t29", "t11", 60.0), Triple("t05", "t02", 90.0))[System.getenv("PEAK")?.toInt() ?: 0]
        val a = DjAnalyzer.analyze(floats("$h.f32")); val b = DjAnalyzer.analyze(floats("$g.f32")); val whole = Mem(floats("$h.st")); val his = floats("$g.st"); val hisV = floats("$g.v"); val q = b.nearestBar(b.hook.toDouble()); val at = DjPadMaker.start(b, q); val st = DjStems.STEP * 2
        val pc = DjPiece(at, FloatArray(st) { his.getOrElse(at.toInt() * 2 + it) { 0f } }, FloatArray(st) { hisV.getOrElse(at.toInt() * 2 + it) { 0f } }); val host = a.rateAt(from)
        val drums = DjPeaks.drums(a, a.beatAt(from).toInt()) { x, y, n -> whole.read(x, y, n) }
        for (kind in 0..2) for ((fx, _) in DjPadMaker.FX) for (play in listOf(DjPad.ONCE, DjPad.ROUND)) {
            if (kind == 2 && fx != "") continue
            val p = DjPad(1, "x", kind = kind, sec = b.secAt(q + 0.0), beats = 8, play = play, fx = fx); val f = File.createTempFile("pad", ".pcm"); f.delete(); DjPadMaker.cut(b, q, 8, kind, pc).save(f); val raw = DjPadRaw.load(f)!!; f.delete(); val s = DjPadMaker.sound(p, raw, a, host, -9f, drums)
            val e = DjEngine(); e.load(0, a, whole, from, -11f - a.lufs); val o = FloatArray(512); e.post { e.cross = 0f; e.decks[0].playing = true; e.decks[0].level = 0f }; e.pads.ready.set(3, s); e.render(o, 256)
            val z = FloatArray((14 * 187.5).toInt() * 512); var off = 0.0; var began = -1; for (k in 0 until z.size / 512) { if (k == 90) e.post { e.pads.down(3, e.decks[0]) }; if (k == 2300 && play == DjPad.ROUND) e.post { e.pads.down(3, e.decks[0]) }; e.render(o, 256); o.copyInto(z, k * 512); if (e.pads.on[3] == 2) { if (began < 0) began = k; if (k > began + 60) off = maxOf(off, abs(e.pads.off)) } }
            fun steps(m: Int, n: Int): Float { var v = 0f; for (j in maxOf(2, m) until minOf(m + n, z.size / 2)) v = maxOf(v, abs(z[j * 2] - 2 * z[j * 2 - 2] + z[j * 2 - 4])); return v }
            var top = 0f; for (v in z) top = maxOf(top, abs(v)); val on = (0 until z.size / 1920).map { steps(it * 960, 960) }.filter { it > 1e-5 }.sorted(); val len = s.frames / 48000.0
            // Where the loop comes round: found from the beat the pad says it stands on.
            var seam = 0f; if (play == DjPad.ROUND) { val b1 = a.bar; val e2 = DjEngine(); e2.load(0, a, whole, from, -11f - a.lufs); e2.post { e2.cross = 0f; e2.decks[0].playing = true; e2.decks[0].level = 0f }; e2.pads.ready.set(3, s); var last = 0f; for (k in 0 until 2200) { if (k == 90) e2.post { e2.pads.down(3, e2.decks[0]) }; e2.render(o, 256); val y = e2.pads.part[3]; if (y < last - 0.5f) { var v = 0f; for (j in (k - 1) * 256 until (k + 1) * 256) v = maxOf(v, abs(z[j * 2] - 2 * z[j * 2 - 2] + z[j * 2 - 4])); seam = maxOf(seam, v) }; last = y } }
            println("$h with $g ${listOf("voice", "music", "all")[kind]} ${fx.ifEmpty { "clean" }} ${if (play == 0) "once" else "loop"}: ${"%.2f".format(len)} s (${"%.2f".format(s.frames * s.rate / 48000)} beats), off ${"%.1f".format(off / host * 1000)} ms, top ${"%.2f".format(top)}, in after ${"%.2f".format((began - 90) / 187.5)} s, seam ${"%.3f".format(seam)} of ${"%.3f".format(on[on.size * 98 / 100])}")
            assertTrue(off / host < 0.004, "off the beat"); assertTrue(top in 0.05f..1f, "loudness $top"); if (play == DjPad.ROUND) { assertEquals(8.0, s.frames * s.rate / 48000, 0.01); assertTrue(seam <= on[on.size * 98 / 100] * 1.3f + 0.002f, "a click where it comes round"); assertTrue(z.takeLast(9600).all { abs(it) < 1e-4 }, "it did not stop") }
            if (kind == 1 && fx == "" && play == DjPad.ROUND) { val w = DjEngine(); w.load(0, a, whole, from, -11f - a.lufs); w.post { w.cross = 0f; w.decks[0].playing = true }; w.render(o, 256); val y = FloatArray(z.size); for (k in 0 until y.size / 512) { w.render(o, 256); o.copyInto(y, k * 512) }
                val c0 = from + 150 / 187.5
                fun fold(x: FloatArray) = DjHits.fold(DjHits.of(x.copyOfRange(150 * 512, 2200 * 512))) { t -> a.beatAt(c0 + t) - a.bar }
                val (late, like) = DjHits.late(fold(y), fold(z)); println("    drums ${"%+.1f".format(late * a.spb * 1000)} ms after the song's, ${"%.2f".format(like)} alike") }
        }
    }

    /** The pads the way hands use them on the desk: started before the song, over a stop, tapped twice, over a song of another tempo. */
    @Test fun padsOnTheDesk() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit()
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val a = DjAnalyzer.analyze(floats("u01.f32")); val whole = Mem(floats("u01.st")); val o = FloatArray(512); val bad = ArrayList<String>()
        fun desk(from: Double) = DjEngine().also { e -> e.load(0, a, whole, from, -11f - a.lufs); e.post { e.cross = 0f }; e.render(o, 256) }
        fun DjEngine.go(sec: Double, each: () -> Unit = {}) { for (k in 0 until (sec * 187.5).toInt()) { render(o, 256); each() } }
        val beat = DjPadMaker.beat(DjPad(1, "x", kind = DjPad.BEAT, loop = DjLoops.first[1].id, play = DjPad.ROUND), a, a.rateAt(60.0), -9f)
        // 1. The beat first, the song after it.
        run { val e = desk(60.0); e.pads.ready.set(8, beat); e.post { e.pads.down(8, e.decks[0]) }; e.go(3.3); e.post { e.decks[0].playing = true }; e.go(4.0); var off = 0.0; var on = 0; e.go(6.0) { val d = e.decks[0]; val b = (d.clock - a.bar) * (beat.rate / d.rate); val q = beat.b0 + e.pads.part[8] * beat.beats; val x = b - q; off = maxOf(off, abs(x - Math.rint(x))); if (e.pads.on[8] == 2) on++ }
            println("beat before the song: ${"%.3f".format(off)} beats off, sounding $on"); if (off > 0.02 || on < 1000) bad += "a beat started before the song is not in time with it" }
        // 2. A long piece: a second tap ends it.
        val x = FloatArray(48000 * 8 * 2) { (0.3 * sin(it / 2 * 0.05)).toFloat() }
        fun piece(bpm: Double, beats: Int): DjPadSound { val g = FloatArray(beats + 5) { (it * 60 / bpm).toFloat() }; return DjPadMaker.sound(DjPad(1, "x", kind = DjPad.VOICE, beats = beats), DjPadRaw(ShortArray(x.size) { (x[it] * 32767).toInt().toShort() }, g, 0, beats, 0.0, beats.toDouble(), a.key, bpm.toFloat()), a, a.rateAt(60.0), -9f) }
        val long = piece(a.bpm.toDouble(), 12)
        run { val e = desk(60.0); e.post { e.decks[0].playing = true }; e.pads.ready.set(0, long); e.go(1.0); e.post { e.pads.down(0, e.decks[0]) }; e.go(2.0); val on = e.pads.on[0]; e.post { e.pads.down(0, e.decks[0]) }; e.go(0.8); println("long piece: on $on, after the second tap ${e.pads.on[0]}"); if (on != 2 || e.pads.on[0] != 0) bad += "a long piece can't be stopped on its pad" }
        // 3. A long piece of a song with another tempo goes with the beat of this one.
        for (k in listOf(1.25, 0.8)) { val s = piece(a.bpm * k, 12); val go = s.rate / a.rateAt(60.0); println("12 beats at ${"%.0f".format(a.bpm * k)} over ${"%.0f".format(a.bpm)} BPM: ${"%.3f".format(go)}"); if (abs(go - 1) > 0.01) bad += "a long piece runs out of time at x$k" }
        // 4. No song at all: the first beat gives the time, the others fall in with it, also after they were made for another tempo.
        run { val e = desk(60.0); val l = DjLoops.all.filter { it.file == null }.let { listOf(it[0], it[7], it[20], it[33]) }; fun made(rate: Double) = l.map { DjPadMaker.beat(DjPad(1, "x", kind = DjPad.BEAT, loop = it.id, play = DjPad.ROUND), a, rate, -9f) }
            var s = made(a.rateAt(60.0)); s.forEachIndexed { k, x1 -> e.pads.ready.set(8 + k, x1) }; e.go(0.3)
            for (k in l.indices) { e.post { e.pads.down(8 + k, e.decks[0]) }; e.go(0.37 + k * 0.51) }
            fun apart(): Double { var off = 0.0; val p0 = s[0].b0 + e.pads.part[8] * s[0].beats; for (k in 1..3) { val per = (s[k].rate / s[0].rate).let { if (it < 0.71) 0.5 else if (it > 1.41) 2.0 else 1.0 }; val d = (s[k].b0 + e.pads.part[8 + k] * s[k].beats) / per - p0; off = maxOf(off, abs(d - Math.rint(d / 4) * 4)) }; return off }
            var off = 0.0; e.go(5.0) { off = maxOf(off, apart()) }; val on = (0..3).count { e.pads.on[8 + it] == 2 }
            s = made(a.rateAt(60.0) * 0.9); s.forEachIndexed { k, x1 -> e.pads.ready.set(8 + k, x1); e.go(0.4) }; var later = 0.0; e.go(5.0) { later = maxOf(later, apart()) }
            println("beats without a song: $on on, ${"%.3f".format(off)} beats apart, at a new tempo ${"%.3f".format(later)}"); if (on != 4 || off > 0.02 || later > 0.02) bad += "beats without a song run apart" }
        assertEquals(emptyList<String>(), bad)
    }

    /** The recorded sounds, from the project's own folder. */
    private fun kit() { val f = File("app/src/main/assets/beats").let { if (it.exists()) it else File("src/main/assets/beats") }; DjKit.open = { n -> File(f, n).inputStream() }
        DjKit.loop = { n -> val p = ProcessBuilder("ffmpeg", "-v", "error", "-i", File(f, "$n.ogg").path, "-f", "f32le", "-ar", "48000", "-ac", "2", "-").start(); val b = p.inputStream.readBytes(); FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) } } }

    /** One song as a remix: on the beat, as loud as itself, no clicks, back to its own tempo at the end. */
    @Test fun remixes() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit()
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val h = System.getenv("SONG") ?: "u01"; val a = DjAnalyzer.analyze(floats("$h.f32")); val st = floats("$h.st"); val whole = Mem(st); val v = floats("$h.v"); val y = DjLayer(a); val n = DjStems.STEP * 2; var ms = 0L
        val sec = DjScore.sections(a); run { val x = st.copyOfRange(n * 4, n * 5); for (q in x.indices) x[q] -= v[n * 4 + q]; val t0 = System.nanoTime(); DjLayer.tune(x); val t1 = System.nanoTime(); val u = DjLayer.tune(x); val t2 = System.nanoTime(); DjLayer.root(x, 0, 96000, a.key); val t3 = System.nanoTime(); val hit = { z: FloatArray -> DjHits.of(z).sorted().let { it[it.size * 97 / 100] } }; val rms = { z: FloatArray -> 10 * kotlin.math.log10(z.sumOf { (it * it).toDouble() } / z.size + 1e-9) }; println("tune: ${(t1 - t0) / 1000000} then ${(t2 - t1) / 1000000} ms, a root ${(t3 - t2) / 1000000} ms; music ${"%.1f".format(rms(x))} dB, tune ${"%.1f".format(rms(u))} dB, strokes ${"%.2f".format(hit(x))} -> ${"%.2f".format(hit(u))}") }; println("$h ${"%.1f".format(a.bpm)} BPM ${a.camelot} bar ${a.bar}, ${y.bars} bars: " + sec.joinToString { "${it.from}-${it.to} ${DjSection.names[it.part]}" })
        println("suits: " + DjGenre.fitting(a).joinToString { g -> val f = g.fit(a.bpm); "${g.name} ${"%.0f".format(a.bpm * f.per * f.tempo)} (${"%+.0f".format((f.tempo - 1) * 100)}%)" }); println("journey: " + DjScore.journey(a).joinToString { "${it.first.from} ${DjSection.names[it.first.part]} ${it.second.id}" })
        for (k in 0..min(st.size, v.size) / n - 1) { val x = st.copyOfRange(k * n, (k + 1) * n); val t0 = System.nanoTime(); y.take(k, x, ShortArray(n) { (v[k * n + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }, if (k == 0) null else st.copyOfRange(k * n - DjLayer.LEAD * 4, k * n)); ms = max(ms, (System.nanoTime() - t0) / 1000000) }
        y.settle(-9, 0..999); val names = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"); println("apart in $ms ms at most; stands on " + y.roots.joinToString(" ") { if (it < 0) "-" else names[it] })
        var wrong = ""; val from = sec.firstOrNull { it.part == DjSection.DROP && it.from > 6 }?.let { max(2, it.from - 8) } ?: 8
        for (id in (System.getenv("GENRES") ?: "house,trap,bhangra,journey").split(",")) {
            val g = DjGenre.of(id); val e = DjEngine(); val at = a.secAt(a.bar + (from - 2) * 4.0); e.load(0, a, whole, at, -11f - a.lufs); val o = FloatArray(512); e.render(o, 256); val d = e.decks[0]
            val t0 = System.nanoTime(); val z = DjScore.write(a, from, g); val wrote = (System.nanoTime() - t0) / 1000000; y.score = null; d.wear(y); d.rewrite(z); val bars = if (g == null) 72 else 30; z.until = min(y.bars - 2, from + bars)
            e.post { e.cross = 0f; d.playing = true }; val all = ArrayList<FloatArray>(); var top = 0f; var step = 0f; var calm = 0f; var tempo = 0.0; val t1 = System.nanoTime(); val end = a.bar + min((min(y.bars - 2, from + bars) + 4) * 4, y.bars * 4 - 1); val ons = ArrayList<Boolean>()
            while (d.clock < end) { e.render(o, 256); all += o.copyOf(); ons += y.now != null; if (y.now != null) tempo = max(tempo, d.tempo); for (q in o) top = max(top, abs(q)) }
            val took = (System.nanoTime() - t1) / 1e9; val f = FloatArray(all.size * 512); all.forEachIndexed { k, x -> x.copyInto(f, k * 512) }; wav(File(dir, "remix-$h-$id.wav"), f)
            fun db(want: Boolean): Double { var s = 0.0; var c = 0; for (k in all.indices) if (ons[k] == want) { for (q in all[k]) s += q * q; c += 512 }; return 10 * kotlin.math.log10(s / max(1, c) + 1e-9) }
            val b0 = z.from; val b1 = z.until; val own = st.copyOfRange((a.secAt(a.bar + b0 * 4.0) * 96000).toInt() / 2 * 2, (a.secAt(a.bar + b1 * 4.0) * 96000).toInt() / 2 * 2); val g0 = 10.0.pow((-11.0 - a.lufs) / 20).toFloat(); for (q in own.indices) own[q] *= g0
            fun half(x: FloatArray): FloatArray { val r = DjRate(48000, DjAnalyzer.RATE, 1); val m = FloatArray(x.size / 2) { (x[it * 2] + x[it * 2 + 1]) / 2 }; val o = ArrayList<FloatArray>(); for (k in m.indices step 4096) { val c = min(4096, m.size - k); val g = r.push(m.copyOfRange(k, k + c), c); o += r.out.copyOf(g) }; val y = FloatArray(o.sumOf { it.size }); var w = 0; for (z in o) { z.copyInto(y, w); w += z.size }; return y }
            val on = f.copyOfRange(ons.indexOf(true) * 512, ons.lastIndexOf(true) * 512); val la = half(own).let { DjAnalyzer.loudness(it, it.size) }; val lb = half(on).let { DjAnalyzer.loudness(it, it.size) }; println("$id loudness: original ${"%.1f".format(la)}, remix ${"%.1f".format(lb)}")
            println("$id: ${z.size} strokes in $wrote ms, ${"%.0f".format(all.size * 256 / 48000.0)} s at ${"%.1f".format(all.size * 256 / 48000.0 / took)}x real time, tempo ${"%.3f".format(tempo)}, then ${"%.3f".format(d.tempo)}; original ${"%.1f".format(db(false))} dB, remix ${"%.1f".format(db(true))} dB, top ${"%.2f".format(top)}; " + z.places.joinToString { "${it.s.from} ${DjSection.names[it.s.part]} ${it.genre.id} ${"%.0f".format(a.bpm * it.fit.tempo * it.fit.per)}" })
            assertTrue(ons.any { it }); assertEquals(1.0, d.tempo, 0.002); assertTrue(top <= 1.0f); if (abs(la - lb) > 2.5) wrong += "$id "
        }
        assertEquals("", wrong, "loudness")
    }

    /** The remix studio: volumes without clicks, parts switched off, a beat changed by hand, an added beat in time, a part left as it was. */
    @Test fun studio() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit(); val bad = ArrayList<String>(); val only = System.getenv("PART")?.split(",")?.map { it.toInt() }; fun part(k: Int, f: () -> Unit) { if (only == null || k in only) f() }
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val h = "u01"; val a = DjAnalyzer.analyze(floats("$h.f32")); val st = floats("$h.st"); val whole = Mem(st); val v = floats("$h.v"); val y = DjLayer(a); val n = DjStems.STEP * 2
        for (k in 0..min(7, min(st.size, v.size) / n - 1)) y.take(k, st.copyOfRange(k * n, (k + 1) * n), ShortArray(n) { (v[k * n + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }, if (k == 0) null else st.copyOfRange(k * n - DjLayer.LEAD * 4, k * n))
        y.settle(-9, 0..999); val ps = DjScore.pieces(a); val part = ps.first { it.part == DjSection.DROP && it.to - it.from >= 8 && y.ready(it.from) && y.ready(it.to) }; val f0 = part.from; val house = DjGenre.of("house")!!; val base = DjStudio(base = "house"); println("part ${part.from}-${part.to}")
        /** Plays [bars] bars of the part; [each] is told the bar as each begins. */
        fun go(s: DjStudio, own: Boolean = false, bars: Int = 8, lanes: List<DjMixer.Lane> = emptyList(), each: (DjEngine, Int) -> Unit = { _, _ -> }): Pair<FloatArray, List<Int>> {
            val e = DjEngine(); val g = -11f - a.lufs; val z = DjScore.write(a, 0, if (own) null else house, null, s, own); y.score = null; y.mixer = DjMixer(s, y.bars, lanes); val t = z.places.first { it.s.from == f0 }.fit.tempo
            e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0 - 1), g); e.render(FloatArray(512), 256); val d = e.decks[0]; d.wear(y); d.rewrite(z); d.tempo = t; e.post { e.cross = 0f; d.playing = true }
            val out = ArrayList<FloatArray>(); val at = ArrayList<Int>(); var bar = -1
            while (d.clock < a.bar + (f0 + bars) * 4) { val b = Math.floor((d.clock - a.bar) / 4).toInt() - f0; if (b > bar) { bar = b; at += out.size * 512; each(e, b) }; val o = FloatArray(512); e.render(o, 256); out += o }
            // What still rings must not be heard in the next run.
            run { val q = FloatArray(256); repeat(800) { y.play(q, q, 256, 0.0, 0.0, 1.0, false) } }; at += out.size * 512; return FloatArray(out.size * 512).also { x -> out.forEachIndexed { k, q -> q.copyInto(x, k * 512) } } to at }
        fun db(x: FloatArray, i: Int, j: Int): Double { var s = 0.0; for (k in i until j) s += x[k] * x[k]; return 10 * kotlin.math.log10(s / max(1, j - i) + 1e-12) }
        fun edge(x: FloatArray, i: Int, j: Int): Float { var m = 0f; for (k in max(4, i) until j) m = max(m, abs(x[k] - 2 * x[k - 2] + x[k - 4])); return m }
        // 1. The two big sliders: nothing of the song, nothing of the remix, nothing at all.
        part(1) { val (x, t) = go(base, bars = 7) { e, b -> val s = when (b) { 2 -> base.copy(song = 0f); 4 -> base.copy(song = 0f, remix = 0f); 5 -> base; else -> null }; if (s != null) e.post { e.decks[0].blend(DjMixer(s, y.bars)) } }
            val l = (0..6).map { db(x, t[it] + 9600, t[it + 1]) }; println("both, both, remix, remix, none, both: " + l.joinToString { "%.1f".format(it) }); if (l[4] > -70) bad += "sliders at zero are not silent"; if (abs(l[5] - l[1]) > 3) bad += "the sound does not come back"; if (l[2] < -40) bad += "no remix alone" }
        // 2. The singer alone, pulled up and down all the time: no clicks.
        part(2) { val solo = base.copy(solo = setOf(DjTrack.VOICE)); val (x, _) = go(solo, bars = 4); val still = edge(x, 0, x.size); var k = 0; val e2 = go(solo, bars = 4) { e, _ -> repeat(1) { k++; e.post { e.decks[0].blend(DjMixer(solo.copy(vol = DjStudio.START.toMutableList().also { it[0] = if (k % 2 == 0) 0.75f else 0.1f }), y.bars)) } } }; val moved = edge(e2.first, 0, e2.first.size); println("voice alone ${"%.1f".format(db(x, 0, x.size))} dB, edges ${"%.4f".format(still)} still, ${"%.4f".format(moved)} moved"); if (db(x, 0, x.size) < -45) bad += "no voice"; if (moved > still * 1.15f + 0.002f) bad += "a slider clicks" }
        // 3. The kick alone, switched off in the third and fourth bar.
        part(3) { val s = base.copy(solo = setOf(DjTrack.KICK), off = mapOf(DjTrack.KICK to setOf(f0 + 2, f0 + 3))); val (x, t) = go(s, bars = 6); val l = (0..5).map { db(x, t[it] + 24000, t[it + 1] - 2000) }; println("kick by bar: " + l.joinToString { "%.0f".format(it) }); if (l[2] > l[1] - 28 || l[3] > -60 || l[1] < -40 || l[4] < -40) bad += "a part is not switched off" }
        // 4. A kick moved to the ninth step only.
        part(4) { val key = DjStudio.key("house", DjSection.DROP); val r = DjScore.plainRack(house, DjSection.DROP, a.key).map { if (it.track == DjTrack.KICK) it.copy(p = "........x.......") else it }; val s = base.copy(solo = setOf(DjTrack.KICK), racks = mapOf(key to r)); val (x, t) = go(s, bars = 4)
            val per = (1..3).map { b -> val len = t[b + 1] - t[b]; val q = (0..3).map { db(x, t[b] + len * it / 4, t[b] + len * (it + 1) / 4 - 600) }; q }; println("moved kick by beat: " + per.joinToString(" | ") { b -> b.joinToString { "%.0f".format(it) } }); if (per.any { it[2] < -35 || it[0] > it[2] - 15 || it[1] > -60 }) bad += "the changed beat does not play" }
        // 5. An added beat is on the beat, at the pace of the remix.
        part(5) { val f = house.fit(a.bpm).tempo; val rate = a.rateAt(a.durSec / 2.0) * f; val snd = DjPadMaker.beat(DjPad(-1, "k", kind = DjPad.BEAT, loop = "kick", play = DjPad.ROUND, beats = 8), a, rate, -10f).also { it.per = DjPeaks.per(it.rate, rate) }; val s = base.copy(lanes = listOf(DjLane("kick", solo = true)))
            val lane = DjMixer.Lane(1f, BooleanArray(y.bars) { it != f0 + 2 }, listOf(snd)); val (x, t) = go(s, bars = 6, lanes = listOf(lane)); val (x2, t2) = go(base.copy(solo = setOf(DjTrack.KICK)), bars = 6)
            fun on(z: FloatArray, from: Int): Int { var top = 0f; for (k in from until min(z.size, from + 9600)) top = max(top, abs(z[k])); for (k in from until min(z.size, from + 9600)) if (abs(z[k]) > top * 0.3f) return (k - from) / 2; return -1 }
            val e = listOf(0, 1, 3, 4).map { b -> on(x, t[b] - 960) - on(x2, t2[b] - 960) }; println("added beat against the remix's own kick, frames: $e; off bar ${"%.0f".format(db(x, t[2] + 24000, t[3] - 2000))} dB"); if (e.any { abs(it) > 480 }) bad += "the added beat is not in time"; if (db(x, t[2] + 24000, t[3] - 2000) > -60) bad += "the added beat does not rest" }
        // 6. Put together by hand: this part stays the record, to the sample.
        part(6) { val s = DjStudio(base = "own", genre = mapOf(ps[ps.indexOf(part) + 1].from to "trap")); val (x, _) = go(s, own = true, bars = 4); val e = DjEngine(); e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0 - 1), -11f - a.lufs); e.render(FloatArray(512), 256); e.post { e.cross = 0f; e.decks[0].playing = true }; var m = 0f; for (k in 0 until x.size / 512) { val o = FloatArray(512); e.render(o, 256); for (j in o.indices) m = max(m, abs(o[j] - x[k * 512 + j])) }; println("left as it was: differs by ${"%.5f".format(m)}"); if (m > 0.001f) bad += "an original part is changed" }
        assertEquals(emptyList<String>(), bad)
    }

    /** The beats on the pads: in time with the song, drum on drum, no clicks where they come round, and they go on over the next song. */
    /** The song in four parts: the same as the makers' own program gives, and together exactly the song. */
    @Test fun fourParts() {
        val dir = File(System.getenv("DJ_HT") ?: return)
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val x = floats("in48.raw"); val ref = floats("ref.raw"); val read = { at: Long, y: FloatArray, n: Int -> for (i in 0 until n) for (c in 0..1) { val q = ((at + i) * 2 + c).toInt(); y[i * 2 + c] = if (q in x.indices) x[q] else 0f } }
        DjSplitter(File(dir, "gh.onnx").path, 4).use { s ->
            val w = FloatArray((DjSplitter.FRAMES + 2 * DjSplitter.PRE) * 2); read(-DjSplitter.PRE.toLong(), w, w.size / 2); val t0 = System.nanoTime(); val y = s.run(w); println("one window ${(System.nanoTime() - t0) / 1_000_000} ms")
            // Theirs at the app's rate.
            val L = 343980; val r = DjRate(44100, 48000, 6); val z = FloatArray((L + 128) * 6); for ((k, q) in intArrayOf(3, 0, 1).withIndex()) for (c in 0..1) for (i in 0 until L) z[i * 6 + k * 2 + c] = ref[(q * 2 + c) * L + i]; r.push(z, L + 128)
            for (k in 0..2) { var a = 0.0; var b = 0.0; for (i in 4800 until DjSplitter.FRAMES - 4800) for (c in 0..1) { val u = r.out[i * 6 + k * 2 + c].toDouble(); val v = y[i * 6 + k * 2 + c] - u; a += u * u; b += v * v }; val db = 10 * kotlin.math.log10(b / a); println("${listOf("voice", "drums", "bass")[k]}: ${"%.1f".format(db)} dB apart from the original program"); assertTrue(db < -35) }
            // A longer piece, kept in a file.
            val n = 480_000; val f = File(dir, "t.djp"); DjParts.Pen(f, n).use { p -> s.all(0, n.toLong(), read) { at, m, u -> val q = FloatArray(m * 2); read(at, q, m); p.put(at, m, u, q); true }; p.done() }
            val p = DjParts.open(f)!!; assertEquals(n, p.frames); val m = FloatArray(n * 2); p.mix(0, m, n); var worst = 0f; for (i in m.indices) worst = maxOf(worst, abs(m[i] - x.getOrElse(i) { 0f })); println("the parts together against the song: ${"%.5f".format(worst)} at most"); assertTrue(worst < 0.0002f)
            // No jump where two windows meet.
            val v = p.read(DjSplitter.VOICE, 0, n); fun bend(i: Int): Int { return abs(v[i * 2] - 2 * v[i * 2 - 2] + v[i * 2 - 4]) }; val at = (DjSplitter.STEP - 50..DjSplitter.STEP + 50).maxOf { bend(it) }; val near = (DjSplitter.STEP - 9600..DjSplitter.STEP + 9600).maxOf { bend(it) }; println("bend at the seam $at, around it $near"); assertTrue(at <= near)
            for (h in 1..2) { val g = p.tidy(h)!!; println("tidy $h: open ${g.count { it > 0.9f } * 100 / g.size} %, shut ${g.count { it < 0.1f } * 100 / g.size} %") }
        }
    }

    /** The plugins: nothing breaks, nothing clicks, and Autotune really puts a voice on the notes. */
    @Test fun plugs() {
        val R = 48000; val beat = { i: Int -> i / (R * 0.5) }
        fun rms(x: FloatArray, a: Int = 0, z: Int = x.size): Double { var s = 0.0; for (i in a until z) s += x[i].toDouble() * x[i]; return kotlin.math.sqrt(s / (z - a)) }
        fun db(v: Double) = "%.1f".format(20 * kotlin.math.log10(v + 1e-12))
        // A voice as a throat makes it: one pulse for every wave through three formants. [note] in half-tones as on a piano.
        fun voice(sec: Double, note: (Double) -> Double, on: (Double) -> Boolean = { true }): FloatArray { val n = (sec * R).toInt(); val y = FloatArray(n * 2); var ph = 0.0; val f = listOf(Triple(620.0, 80.0, 1.0), Triple(1250.0, 100.0, 0.5), Triple(2700.0, 160.0, 0.25)); val z = DoubleArray(6); val r = java.util.Random(4)
            for (i in 0 until n) { val hz = 440 * Math.pow(2.0, (note(i / R.toDouble()) - 69) / 12); ph += hz / R; var e = 0.0; if (ph >= 1) { ph -= 1; e = 1.0 }; if (!on(i / R.toDouble())) e = 0.0; e += r.nextGaussian() * 0.0005; var o = 0.0
                for ((k, q) in f.withIndex()) { val rr = Math.exp(-Math.PI * q.second / R); val v = e + 2 * rr * Math.cos(2 * Math.PI * q.first / R) * z[k * 2] - rr * rr * z[k * 2 + 1]; z[k * 2 + 1] = z[k * 2]; z[k * 2] = v; o += v * q.third }
                y[i * 2] = (o * 0.09).toFloat(); y[i * 2 + 1] = y[i * 2] }
            return y }
        fun near(m: FloatArray, a: Double, z: Double, want: Double) = m.slice((a * 200).toInt()..(z * 200).toInt()).filter { it > 0 }.map { abs(it - want) }.let { if (it.isEmpty()) 99.0 else it.average() }
        val c = DjPlace(key = 0, top = 0.1f)
        // Off by a third of a half-tone, with vibrato: C, E, G of C major.
        val scale = listOf(60.33, 64.0 - 0.3, 67.35); val sung = voice(3.0, { t -> scale[(t.toInt()).coerceIn(0, 2)] + 0.25 * kotlin.math.sin(2 * Math.PI * 5.5 * t) })
        val raw = DjTuner.notes(sung); println("heard: ${(0..2).map { "%.2f".format(near(raw, it + 0.2, it + 0.8, scale[it])) }} half-tones apart from what was sung")
        for (k in 0..2) assertTrue(near(raw, k + 0.2, k + 0.8, scale[k]) < 0.25)
        for ((name, p) in listOf("hard" to listOf(1f, 1f, 0f, 0.5f, 0.5f, 0f), "pop" to listOf(0.75f, 1f, 0f, 0.5f, 0.5f, 0f), "octave down" to listOf(1f, 1f, 0f, 0f, 0.5f, 0f), "fifth up, own mouth" to listOf(1f, 1f, 0f, 0.7917f, 0.5f, 0f))) {
            val y = sung.copyOf(); val up = ((p[3] - 0.5f) * 24).toDouble(); DjPlugs.make(listOf(DjFx("tune", p)), c).single().all(y, beat); val m = DjTuner.notes(y); val e = (0..2).map { near(m, it + 0.25, it + 0.8, listOf(60.0, 64.0, 67.0)[it] + up) }
            println("$name: ${e.map { "%.0f".format(it * 100) }} cents from the notes, ${db(rms(y) / rms(sung))} dB, peak ${y.maxOf { abs(it) }}"); if (name != "pop") for (v in e) assertTrue(v < 0.08) else for (v in e) assertTrue(v < 0.2); assertTrue(abs(20 * kotlin.math.log10(rms(y) / rms(sung))) < 4) }
        // The mouth stays the same when the pitch moves, and moves alone when asked to: where most of the sound lies below 1 kHz.
        fun mouth(x: FloatArray): Double { val f = DjFft(4096); val s = DoubleArray(300); var a = 24000; while (a + 4096 < x.size / 2) { val p = FloatArray(4096) { x[(a + it) * 2] * (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / 4096)).toFloat() }; val q = FloatArray(4096); f.run(p, q); for (k in 17 until 85) s[k] += kotlin.math.sqrt((p[k] * p[k] + q[k] * q[k]).toDouble()); a += 4096 }; return s.withIndex().sumOf { it.index * it.value } / s.sum() * R / 4096 }
        val steady = voice(2.0, { 57.0 }); fun tuned(vararg p: Float): FloatArray { return steady.copyOf().also { DjPlugs.make(listOf(DjFx("tune", p.toList())), c).single().all(it, beat) } }
        val m0 = mouth(steady); val m1 = mouth(tuned(1f, 1f, 0f, 0.7083f, 0.5f, 0f)); val m2 = mouth(tuned(1f, 1f, 0f, 0.5f, 0.8f, 0f)); println("mouth: ${m0.toInt()} Hz, five half-tones up ${m1.toInt()}, mouth alone five smaller ${m2.toInt()}"); assertTrue(abs(m1 / m0 - 1) < 0.1); assertTrue(m2 / m0 > 1.1)
        // It stays in time: silence stays silence, the words begin where they did.
        val words = voice(3.0, { 62.3 }, { (it % 0.5) < 0.3 }); val w2 = words.copyOf().also { DjPlugs.make(listOf(DjFx("tune", listOf(1f, 1f, 0f, 0.5f, 0.5f, 0f))), c).single().all(it, beat) }
        fun start(x: FloatArray, from: Int): Int { var i = from; while (i < x.size / 2 && abs(x[i * 2]) < 0.01f) i++; return i }; for (k in 1..5) { val a = start(words, k * 24000 - 1500); val b = start(w2, k * 24000 - 1500); assertTrue(abs(a - b) < 400, "word $k ${b - a}") }
        // Everything on real drums and a voice, one plugin after the other.
        val dir = File(System.getenv("DJ_HT") ?: return); val parts = DjParts.open(File(dir, "t.djp"))!!; fun f(k: Int): FloatArray { val s = parts.read(k, 0, parts.frames); return FloatArray(s.size) { s[it] / 32767f } }
        val real = mapOf(DjPlugs.VOICE to f(0), DjPlugs.BEAT to f(1), DjPlugs.MUSIC to f(3)); val w = DjPlace(0, parts.loud.sortedArray().let { it[it.size * 9 / 10] }); var bad = 0
        for (k in DjPlugs.all) for ((fit, x) in real) if (k.fits and fit != 0) for ((v, vals) in listOf("start" to k.knobs.map { it.start }, "low" to k.knobs.map { 0f }, "high" to k.knobs.map { 1f }) + k.styles) {
            val y = x.copyOf(); val t0 = System.nanoTime(); DjPlugs.make(listOf(DjFx(k.id, vals)), w).single().all(y, beat); val ms = (System.nanoTime() - t0) / 1e6; val g = 20 * kotlin.math.log10((rms(y) + 1e-9) / rms(x)); val top = y.maxOf { abs(it) }; val broken = y.any { !it.isFinite() }
            // The hardest bend against the hardest one there was.
            fun bend(z: FloatArray): Float { var b = 0f; for (i in 4 until z.size) b = maxOf(b, abs(z[i] - 2 * z[i - 2] + z[i - 4])); return b }; val bx = bend(x); val by = bend(y); val off = broken || top > 3.2f || g > 9 || v == "start" && g < -9; if (off) bad++
            println("${if (off) "BAD " else ""}${k.name} $v on $fit: ${"%+.1f".format(g)} dB, peak ${"%.2f".format(top)}, bend ${"%.2f".format(by / bx)}, ${"%.0f".format(ms)} ms for ${x.size / 2 / R} s") }
        // Piece by piece it is the same as in one go.
        for (ch in DjPlugs.chains) { val x = real[if (ch.fits and 1 != 0) 1 else 2]!!; val n = 96000; val read = { at: Long, m: Int -> FloatArray(m * 2) { x.getOrElse((at * 2 + it).toInt()) { 0f } } }; val b = { p: Long -> p / 24000.0 }
            val one = DjPlugs.render(ch.l, w, 192000, n * 2, read, b); val t0 = System.nanoTime(); val two = DjPlugs.render(ch.l, w, 192000L + n, n, read, b); var d = 0.0; var s = 0.0; for (i in 0 until 9600) { d += (one[n * 2 + i] - two[i]).toDouble().let { it * it }; s += one[n * 2 + i].toDouble().let { it * it } }
            println("${ch.name}: at the seam ${db(kotlin.math.sqrt(d / (s + 1e-12)))} dB apart, level ${db(rms(one) / rms(x, 384000, 384000 + n * 4))} dB, ${(System.nanoTime() - t0) / 1_000_000} ms") }
        assertEquals(0, bad)
        // A sharp S gets softer, the voice under it does not.
        run { val r = java.util.Random(2); val s = Biquad2(6500.0); val y = voice(2.0, { 60.0 }); val ref = y.copyOf(); for (i in 0 until y.size / 2) { if (i / 9600 % 4 == 2) { val v = s.run((r.nextGaussian() * 0.35).toFloat()); y[i * 2] = v; y[i * 2 + 1] = v } }; val z = y.copyOf(); DjPlugs.make(listOf(DjFx("ess", listOf(0.7f))), c).single().all(z, beat); val sharp = 20 * kotlin.math.log10(rms(z, 2 * 20000, 2 * 28000) / rms(y, 2 * 20000, 2 * 28000)); val rest = 20 * kotlin.math.log10(rms(z, 0, 2 * 19000) / rms(y, 0, 2 * 19000)); println("softer S: ${"%.1f".format(sharp)} dB on the S, ${"%.1f".format(rest)} on the voice"); assertTrue(sharp < -3 && abs(rest) < 0.5) }
    }
    private class Biquad2(hz: Double) { private val f = DjPlugs.Bi().high(hz); fun run(v: Float) = f.run(v, 0) }

    /** Takes the beginning of a song apart into four and keeps it for the next test. */
    @Test fun fourApart() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val ht = File(System.getenv("DJ_HT") ?: return); val h = System.getenv("SONG") ?: "u01"; val n = 48000 * 85
        val b = ByteArray(n * 8); java.io.RandomAccessFile(File(dir, "$h.st"), "r").use { it.readFully(b) }; val z = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(n * 2).also { z.get(it) }; val read = { at: Long, y: FloatArray, m: Int -> for (i in 0 until m) for (c in 0..1) { val q = ((at + i) * 2 + c).toInt(); y[i * 2 + c] = if (q in x.indices) x[q] else 0f } }
        DjSplitter(File(ht, "gh.onnx").path, 6).use { s -> DjParts.Pen(File(ht, "$h.djp"), n).use { p -> s.all(0, n.toLong(), read) { at, m, u -> val q = FloatArray(m * 2); read(at, q, m); p.put(at, m, u, q); true }; p.done() } }
    }

    /** The studio with a song in four parts: nothing lost, plugins that can be changed while it plays, a recording that runs along, strokes that can be moved. */
    @Test fun fourStudio() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val ht = File(System.getenv("DJ_HT") ?: return); kit(); val bad = ArrayList<String>(); val only = System.getenv("PART")?.split(",")?.map { it.toInt() }; fun part(k: Int, f: () -> Unit) { if (only == null || k in only) f() }
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val h = "u01"; val a = DjAnalyzer.analyze(floats("$h.f32")); val st = floats("$h.st"); val whole = Mem(st); val parts = DjParts.open(File(ht, "$h.djp"))!!; val place = DjPlace(a.key, parts.loud.sortedArray().let { it[it.size * 9 / 10] }); val mine = DjGenre.mine; val house = DjGenre.of("house")!!
        // A recording for the tests: a tone from 40 s of the song on.
        val tone = { t: DjTake, at: Long, n: Int -> FloatArray(n * 2) { i -> val p = at + i / 2 - (t.sec * 48000).toLong(); if (p in 0 until (t.long * 48000).toLong()) (0.2 * kotlin.math.sin(2 * Math.PI * 220 * p / 48000)).toFloat() else 0f } }; val take = DjTake(7, "me", 40.0, 6.0)
        fun kitOf(s: DjStudio, takes: List<Pair<DjTake, List<DjFx>>> = emptyList()) = DjLayer.Kit(parts, s.fx, place, takes, tone)
        fun layer(k: DjLayer.Kit): DjLayer { val y = DjLayer(a); for (q in 0..7) y.take(q, k); y.settle(-9, 0..999); return y }
        fun go(y: DjLayer, g: DjGenre, s: DjStudio, f0: Int, bars: Int, m: DjMixer = DjMixer(s, y.bars), each: (DjEngine, Int) -> Unit = { _, _ -> }): Pair<FloatArray, List<Int>> {
            val e = DjEngine(); val z = DjScore.write(a, 0, g, null, s, false); y.score = null; y.mixer = m; val t = z.at(f0)!!.fit.tempo
            e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0 - 1), -11f - a.lufs); e.render(FloatArray(512), 256); val d = e.decks[0]; d.wear(y); d.rewrite(z); d.tempo = t; e.post { e.cross = 0f; d.playing = true }
            val out = ArrayList<FloatArray>(); val at = ArrayList<Int>(); var bar = -1
            while (d.clock < a.bar + (f0 + bars) * 4) { val b = Math.floor((d.clock - a.bar) / 4).toInt() - f0; if (b > bar) { bar = b; at += out.size * 512; each(e, b) }; val o = FloatArray(512); e.render(o, 256); out += o }
            run { val q = FloatArray(256); repeat(1600) { y.play(q, q, 256, 0.0, 0.0, 1.0, false) } }; at += out.size * 512; return FloatArray(out.size * 512).also { x -> out.forEachIndexed { k, q -> q.copyInto(x, k * 512) } } to at }
        fun db(x: FloatArray, i: Int = 0, j: Int = x.size): Double { var s = 0.0; for (k in i until j) s += x[k] * x[k]; return 10 * kotlin.math.log10(s / max(1, j - i) + 1e-12) }
        fun edge(x: FloatArray, i: Int = 0, j: Int = x.size): Float { var m = 0f; for (k in max(4, i) until j) m = max(m, abs(x[k] - 2 * x[k - 2] + x[k - 4])); return m }
        val all = DjStudio(base = "mine", vol = List(DjTrack.N) { DjStudio.EVEN }); val f0 = DjScore.pieces(a).first { it.from >= 8 }.from; println("from bar $f0, ${"%.0f".format(a.secAt(a.bar + f0 * 4.0))} s; stands on " + layer(kitOf(all)).roots.take(24).joinToString(" "))
        // 1. All four parts as they are: the record.
        part(1) { val y = layer(kitOf(all)); val (x, _) = go(y, mine, all, f0, 8); val e = DjEngine(); e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0 - 1), -11f - a.lufs); e.render(FloatArray(512), 256); e.post { e.cross = 0f; e.decks[0].playing = true }; val o = FloatArray(512); val r = FloatArray(x.size); for (k in 0 until x.size / 512) { e.render(o, 256); o.copyInto(r, k * 512) }; val d = db(FloatArray(x.size) { x[it] - r[it] }) - db(r); println("the four parts together against the record: ${"%.0f".format(d)} dB"); if (d > -50) bad += "the parts are not the song" }
        // 2. Each part alone is there and the four add up; none has clicks where stretches meet.
        part(2) { val y = layer(kitOf(all)); val r = go(y, mine, all, f0, 8).first; for (t in listOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.RECORD, DjTrack.LOW)) { val (x, _) = go(y, mine, all.copy(solo = setOf(t)), f0, 8); println("${DjTrack.name(t, true)}: ${"%.1f".format(db(x))} dB, edges ${"%.3f".format(edge(x))} (song ${"%.3f".format(edge(r))})"); if (db(x) < -55 || edge(x) > edge(r) * 1.3f) bad += "part $t" } }
        // 3. A chain is put on the voice while it plays, changed and taken off: no click, no hole.
        part(3) { val solo = all.copy(solo = setOf(DjTrack.VOICE)); val y = layer(kitOf(solo)); val plain = go(y, mine, solo, f0, 8).first; val c = DjPlugs.chains.first { it.name == "Hard Autotune" }.l; var ms = 0L
            val (x, t) = go(y, mine, solo, f0, 8) { e, b -> val l = when (b) { 2 -> c; 4 -> DjPlugs.with(c, DjFx("chop", listOf(0.2f, 0.5f, 1f))); 6 -> emptyList(); else -> null }; if (l != null) { val s = solo.copy(fx = mapOf(DjTrack.VOICE to l)); val t0 = System.nanoTime(); for (q in 0..7) y.take(q, kitOf(s)); ms = max(ms, (System.nanoTime() - t0) / 8_000_000); e.decks[0].fresh() } }
            println("voice by bar: " + (0..7).joinToString { "%.0f".format(db(x, t[it], t[it + 1])) } + "; edges ${"%.3f".format(edge(x))}, plain ${"%.3f".format(edge(plain))}; a stretch takes $ms ms"); val back = (0 until min(x.size, plain.size)).filter { it > t[6] + 24000 }.maxOf { abs(x[it] - plain[it]) }; println("taken off again: differs by ${"%.5f".format(back)}"); if (back > 0.002f) bad += "not as before"; if (edge(x) > edge(plain) * 2.2f + 0.02f) bad += "a chain clicks" }
        // 4. The recording is heard at its place, and only in its bars.
        part(4) { val quiet = all.copy(song = 0f); val y = layer(kitOf(quiet, listOf(take to emptyList()))); val b0 = Math.floor((a.beatAt(40.0) - a.bar) / 4).toInt() - 1; val m = DjMixer(quiet, y.bars, takes = listOf(DjMixer.Take(7, 1f, BooleanArray(y.bars) { it != b0 + 2 }))); val (x, t) = go(y, mine, quiet, b0, 4, m); var k = 0; while (k < x.size && abs(x[k]) < 0.004f) k++
            val want = ((40.0 - a.secAt(a.bar + b0 * 4.0 - 1)) * 48000).toInt(); println("recording starts at ${k / 2}, wanted $want; by bar " + (0..3).joinToString { "%.0f".format(db(x, t[it] + 9600, t[it + 1])) }); if (abs(k / 2 - want) > 300) bad += "the recording is not in its place"; if (db(x, t[2] + 9600, t[3] - 2000) > -60) bad += "the recording does not rest" }
        // 5. New strokes moved by hand, and with plugins on: kick 20 ms later, an echo on it rings on.
        part(5) { val s = DjStudio(base = "house", solo = setOf(DjTrack.KICK)); val y = layer(kitOf(s)); val f = f0; val (x, t) = go(y, house, s, f, 4); val (x2, t2) = go(y, house, s.copy(late = 20f), f, 4); fun on(z: FloatArray, from: Int): Int { var top = 0f; for (k in from until min(z.size, from + 9600)) top = max(top, abs(z[k])); for (k in from until min(z.size, from + 9600)) if (abs(z[k]) > top * 0.3f) return (k - from) / 2; return -1 }
            val e = (1..3).map { on(x2, t2[it] - 960) - on(x, t[it] - 960) }; println("moved by $e frames"); if (e.any { abs(it - 960 / house.fit(a.bpm).tempo) > 60 }) bad += "the strokes are not moved"
            val l = listOf(DjFx("echo", listOf(0.4f, 0.6f, 0.8f)), DjFx("drive", listOf(0.5f, 0.6f, 1f))); val (x3, t3) = go(y, house, s, f, 4, DjMixer(s, y.bars, live = mapOf(DjTrack.KICK to DjMixer.Live(l, place)))); val a0 = t[1] + 26000; val a3 = t3[1] + 26000; println("between the kicks: ${"%.0f".format(db(x, a0, a0 + 12000))} dB plain, ${"%.0f".format(db(x3, a3, a3 + 12000))} dB with echo"); if (db(x3) < db(x) - 10 || abs(db(x3, a3, a3 + 12000) - db(x, a0, a0 + 12000)) < 3) bad += "no live plugin" }
        // 6. The timeline: copies, silence, volume, plugins on a stretch, on parts that stay the record too.
        part(6) { val song = listOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.RECORD, DjTrack.LOW); val b0 = f0 * 4; fun kitE(s: DjStudio, takes: List<Pair<DjTake, List<DjFx>>> = emptyList()) = DjLayer.Kit(parts, s.fx, place, takes, tone, s.edits)
            fun spot(b: Int): Long { return (a.secAt(a.bar + b.toDouble()) * 48000).toLong() }; val gain = 10f.pow((-11f - a.lufs) / 20)
            /** How far [x] is from the record at [src], over the bar that began at output sample [at]. */
            fun like(x: FloatArray, at: Int, src: Int, beats: Int): Double { val n = ((spot(src + beats) - spot(src)) * 2 - 6000).toInt(); var best = 99.0; for (lag in -700..700) { var e = 0.0; var r = 1e-9; var i = 2000; while (i < n) { val p = spot(src) * 2 + i + lag * 2L; val q = st[p.toInt()] * gain; val d = x[at + i] - q; e += d * d; r += q * q; i += 38 }; best = min(best, 10 * kotlin.math.log10(e / r)) }; return best }
            val plain = go(layer(kitOf(all)), mine, all, f0, 8); val copy = DjEdits.paste(all, DjEdits.copy(all, song, b0, b0 + 8, 1, ""), b0 + 16, 9999); val (x, t) = go(layer(kitE(copy)), mine, copy, f0, 8)
            val l = listOf(like(x, t[0], b0, 4), like(x, t[4], b0, 4), like(x, t[5], b0 + 4, 4), like(x, t[6], b0 + 24, 4)); val wrong = like(plain.first, plain.second[4], b0, 4); println("copy of two bars against its source: " + l.joinToString { "%.1f".format(it) } + " (without the copy ${"%.1f".format(wrong)}), edges ${"%.3f".format(edge(x))}, song ${"%.3f".format(edge(plain.first))}"); if (l.any { it > -14 } || wrong < -6) bad += "copies"; if (edge(x) > edge(plain.first) * 1.35f) bad += "clicks at a copy"
            // Two beats in the middle of a bar.
            val s2 = DjEdits.paste(all, DjEdits.copy(all, song, b0 + 2, b0 + 4, 1, ""), b0 + 9, 9999); val r2 = go(layer(kitE(s2)), mine, s2, f0, 4); if (edge(r2.first) > edge(plain.first) * 1.35f) bad += "clicks at a copy of beats"
            val solo = all.copy(solo = setOf(DjTrack.TUNE)); val q = DjEdits.silence(solo, listOf(DjTrack.TUNE), b0 + 4, b0 + 8, true); val y0 = layer(kitE(q)); val (m, u) = go(y0, mine, q, f0, 4); val v = go(y0, mine, solo, f0, 4); println("one bar silent: " + (0..3).joinToString { "%.1f".format(db(m, u[it] + 6000, u[it + 1] - 2000)) }); if (db(m, u[1] + 6000, u[2] - 2000) > -75 || abs(db(m, u[2] + 6000, u[3]) - db(v.first, v.second[2] + 6000, v.second[3])) > 0.5) bad += "silence"
            val w = DjEdits.each(solo, listOf(DjTrack.TUNE), b0 + 4, b0 + 8) { it.copy(v = 0.375f) }; val (n, o) = go(y0, mine, w, f0, 4); val drop = db(n, o[1] + 6000, o[2] - 2000) - db(v.first, v.second[1] + 6000, v.second[2] - 2000); println("half the slider: ${"%.1f".format(drop)} dB"); if (abs(drop + 12) > 0.7) bad += "volume of a stretch"
            // Parts that are left as they are: only what was cut is different.
            val own = DjStudio(base = "own", edits = DjEdits.silence(DjStudio(), song, b0 + 8, b0 + 12, true).edits); run { val y = layer(kitE(own)); val e = DjEngine(); val z = DjScore.write(a, 0, null, null, own, true); y.score = null; y.mixer = DjMixer(own, y.bars); e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0 - 1), -11f - a.lufs); e.render(FloatArray(512), 256); val d = e.decks[0]; d.wear(y); d.rewrite(z); e.post { e.cross = 0f; d.playing = true }
                val out = ArrayList<FloatArray>(); val at = ArrayList<Int>(); var bar = -1; while (d.clock < a.bar + (f0 + 4) * 4) { val b = Math.floor((d.clock - a.bar) / 4).toInt() - f0; if (b > bar) { bar = b; at += out.size * 512 }; val c = FloatArray(512); e.render(c, 256); out += c }; at += out.size * 512; val c = FloatArray(out.size * 512).also { r -> out.forEachIndexed { k, b -> b.copyInto(r, k * 512) } }; val g = (0..3).map { db(c, at[it] + 6000, at[it + 1] - 2000) }; println("the original with a bar cut out: " + g.joinToString { "%.1f".format(it) } + ", edges ${"%.3f".format(edge(c))}"); if (g[2] > -70 || g[1] < -40 || g[3] < -40 || like(c, at[0], b0, 4) > -25) bad += "cut in the original" }
            // Plugins on one bar only.
            val fx = listOf(DjPlugs.new("space")); val f = DjEdits.each(solo, listOf(DjTrack.TUNE), b0 + 8, b0 + 12) { it.copy(fx = fx) }; val r = go(layer(kitE(f)), mine, f, f0, 5); fun diff(k: Int): Double { val i0 = v.second[k] + 1500; val i1 = v.second[k + 1] - 1500; return db(FloatArray(i1 - i0) { r.first[i0 + it] - v.first[i0 + it] }) - db(v.first, i0, i1) }; val df = listOf(0, 1, 2, 3).map(::diff); println("plugin on the third bar changes: " + df.joinToString { "%.0f".format(it) } + ", edges ${"%.3f".format(edge(r.first))} (${"%.3f".format(edge(v.first))})"); if (df[0] > -40 || df[1] > -40 || df[3] > -40 || df[2] < -30) bad += "plugins of a stretch"
            // A recording is copied too.
            val tb = Math.round(a.beatAt(41.0) - a.bar).toInt() / 4 * 4; val lane = DjStudio(base = "mine", solo = emptySet(), lanes = listOf(DjLane("", (0..200).toSet(), take = take, solo = true))); val rows = listOf(DjEdits.LANE); val c2 = DjEdits.paste(lane, DjEdits.copy(lane, rows, tb, tb + 4, 1, ""), tb + 16, 9999); val y = layer(kitE(c2, listOf(take to emptyList()))); val mx = DjMixer(c2, y.bars, emptyList(), listOf(DjMixer.Take(7, 1f, BooleanArray(y.bars) { it in c2.lanes[0].on }, DjMixer.cuts(c2.edits, DjEdit.TAKE, 7, y.bars)))); if ((tb + 24) / 4 < y.bars && a.secAt(a.bar + tb + 24.0) < 70) { val z = go(y, mine, c2, tb / 4, 6, mx); println("recording and its copy: " + (0..5).joinToString { "%.1f".format(db(z.first, z.second[it] + 3000, z.second[it + 1] - 3000)) }); if (db(z.first, z.second[4] + 3000, z.second[5] - 3000) < -40) bad += "copy of a recording" } }
        assertEquals(emptyList<String>(), bad)
    }

    /** Check: a track is measured, a worse one gets more help, and its plugins play without harm. */
    @Test fun check() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val bad = ArrayList<String>()
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        for (h in listOf("u01", "u02", "t05", "t29")) { val a = DjAnalyzer.analyze(floats("$h.f32")); val v = floats("$h.v"); val st = floats("$h.st"); val c = min(v.size, st.size) / 2; val i = max(0, min(c - 30 * 48000, a.secAt(a.bar + 32.0).toInt() * 48000)) * 2; val x = v.copyOfRange(i, i + 30 * 96000); val m = FloatArray(x.size) { st[i + it] - x[it] }
            val rough = FloatArray(x.size) { x[it] + m[it] * 0.12f }; val dull = DjPlugs.Bi().low(1500.0).let { b -> FloatArray(x.size) { b.run(x[it], it % 2) } }
            fun one(n: String, z: FloatArray, kind: Int): DjCheck.Found { val t0 = System.nanoTime(); val f = DjCheck.look(z, kind, a.key); val ms = (System.nanoTime() - t0) / 1000000; val y = DjPlugs.once(f.l, DjPlace(a.key, DjPlugs.level(z)), z.copyOf(), z.size / 96000.0 * a.bpm / 60); fun db(q: FloatArray) = 10 * kotlin.math.log10(q.sumOf { (it * it).toDouble() } / q.size + 1e-9)
                println("$h $n ($ms ms, ${"%.1f".format(db(z))} -> ${"%.1f".format(db(y))} dB): " + f.l.joinToString { q -> q.id + q.p.joinToString("/", "(", ")") { "%.2f".format(it) } }); f.why.forEach { println("     $it") }
                if (y.any { !it.isFinite() }) bad += "$h $n broken"; if (f.why.isEmpty()) bad += "$h $n says nothing"; if (f.l.any { it.p.any { q -> q < 0 || q > 1 } }) bad += "$h $n out of range"; if (f.l.any { it.id !in DjPlugs.all.map { q -> q.id } }) bad += "$h $n unknown"; return f }
            val f = one("voice", x, DjPlugs.VOICE); val r = one("voice with band left in", rough, DjPlugs.VOICE); val d = one("dull voice", dull, DjPlugs.VOICE); one("music", m, DjPlugs.MUSIC); one("beat", m, DjPlugs.BEAT)
            if (f.l.isNotEmpty()) { if (r.l.none { it.id == "clean" }) bad += "$h the band is not noticed"; val hi = { q: DjCheck.Found -> q.l.firstOrNull { it.id == "eq" }?.p?.get(3) ?: 0f }; if (hi(d) <= hi(f) && hi(f) < 0.69f) bad += "$h dullness is not noticed" } }
        if (DjCheck.look(FloatArray(960000), DjPlugs.VOICE, 0).l.isNotEmpty()) bad += "silence gets plugins"; if (DjCheck.look(FloatArray(100), DjPlugs.BEAT, 0).l.isNotEmpty()) bad += "nothing gets plugins"; assertEquals(emptyList<String>(), bad)
    }

    /** How loud the singer, the tune and what is played new are against each other, for every genre: over everything, and over what a small speaker gives. */
    @Test fun balance() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit(); val bad = ArrayList<String>(); val h = System.getenv("SONG") ?: "u01"
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val a = DjAnalyzer.analyze(floats("$h.f32")); val st = floats("$h.st"); val whole = Mem(st); val v = floats("$h.v"); val y = DjLayer(a); val n = DjStems.STEP * 2; val ps = DjScore.pieces(a); val part = ps.filter { it.part == DjSection.DROP && it.to - it.from >= 8 }.maxBy { a.sung(a.bar + it.from * 4, 32) }; val f0 = part.from
        val k0 = (a.secAt(a.bar + f0 * 4.0) * 48000 / DjStems.STEP).toInt().coerceAtLeast(1) - 1
        for (k in k0..min(k0 + 5, min(st.size, v.size) / n - 1)) y.take(k, st.copyOfRange(k * n, (k + 1) * n), ShortArray(n) { (v[k * n + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() }, if (k == 0) null else st.copyOfRange(k * n - DjLayer.LEAD * 4, k * n)); y.settle(-9, 0..999)
        for (g in DjGenre.all) { val l = ArrayList<Pair<Double, Double>>()
            for (solo in listOf(setOf(DjTrack.VOICE), setOf(DjTrack.TUNE), setOf(DjTrack.KICK, DjTrack.SNARE, DjTrack.HATS, DjTrack.PERC, DjTrack.FX), setOf(DjTrack.BASS, DjTrack.KEYS), emptySet())) {
                val e = DjEngine(); val s = DjStudio(base = g.id, solo = solo); val z = DjScore.write(a, 0, g, null, s, false); y.score = null; y.mixer = DjMixer(s, y.bars); val t = z.places.first { it.s.from == f0 }.fit.tempo; e.load(0, a, whole, a.secAt(a.bar + f0 * 4.0), -11f - a.lufs); e.render(FloatArray(512), 256); val d = e.decks[0]; d.wear(y); d.rewrite(z); d.tempo = t; e.post { e.cross = 0f; d.playing = true }
                val out = ArrayList<Float>(); val hp = DjPlugs.Bi().high(200.0); val hp2 = DjPlugs.Bi().high(200.0); val small = ArrayList<Float>(); while (d.clock < a.bar + (f0 + 8) * 4) { val o = FloatArray(512); e.render(o, 256); for (i in 0 until 256) { val m = (o[i * 2] + o[i * 2 + 1]) / 2; out += m; small += hp2.run(hp.run(m, 0), 0) } }; run { val q = FloatArray(256); repeat(800) { y.play(q, q, 256, 0.0, 0.0, 1.0, false) } }
                fun half(x: List<Float>): Double { val r = DjRate(48000, DjAnalyzer.RATE, 1); val m = x.toFloatArray(); val o = ArrayList<FloatArray>(); for (k in m.indices step 4096) { val c = min(4096, m.size - k); val q = r.push(m.copyOfRange(k, k + c), c); o += r.out.copyOf(q) }; val w = FloatArray(o.sumOf { it.size }); var p = 0; for (q in o) { q.copyInto(w, p); p += q.size }; return DjAnalyzer.loudness(w, w.size).toDouble() }
                l += half(out) to half(small) }
            fun sum(vararg x: Double): Double { return 10 * kotlin.math.log10(x.sumOf { 10.0.pow(it / 10) }) }; val band = sum(l[1].first, l[2].first, l[3].first) - l[0].first; val drums = l[2].second - l[0].second
            println("$h ${g.id.padEnd(9)} voice ${"%.1f".format(l[0].first)} tune ${"%.1f".format(l[1].first)} drums ${"%.1f".format(l[2].first)} bass ${"%.1f".format(l[3].first)} all ${"%.1f".format(l[4].first)} | band over voice ${"%+.1f".format(band)}, small speaker: drums ${"%+.1f".format(drums)}, band ${"%+.1f".format(sum(l[1].second, l[2].second, l[3].second) - l[0].second)}")
            if (System.getenv("WANT") != null && band < 1) bad += "${g.id} ${"%.1f".format(band)}" }
        assertEquals(emptyList<String>(), bad)
    }

    /** The drawing of the tracks: a pause of the singer is seen where it is, and it comes back from its file. */
    @Test fun shapesRest() {
        val n = DjShape.size(48000L * 30); val s = DjShape(5, n); val x = FloatArray(48000 * 60) { i -> val t = i / 2 / 48000.0; if (t in 10.0..14.0) 0.0002f else (0.2 * sin(2 * Math.PI * 300 * t)).toFloat() }
        s.put(0, 0, x); s.settle(); assertTrue(s.still(0, 11.0, 13.0)); assertTrue(!s.still(0, 5.0, 6.0)); assertTrue(!s.still(0, 9.0, 11.0)); assertTrue(s.at(0, 5.0, 6.0) > 0.9f); assertTrue(s.at(0, 11.0, 12.0) < 0.05f); assertEquals(-1f, s.at(1, 5.0, 6.0))
        val f = File.createTempFile("shape", null); s.save(f); val r = DjShape.read(f, 5, n)!!; assertTrue(r.still(0, 11.0, 13.0)); assertTrue(DjShape.read(f, 5, n + 1) == null); f.delete()
        val dir = File(System.getenv("DJ_DIR2") ?: return); fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val st = floats("u01.st"); val v = floats("u01.v"); val m = DjStems.STEP * 2; val q = DjShape(1, DjShape.size(st.size / 2L)); for (k in 0 until min(4, min(st.size, v.size) / m)) DjShape.hear(q, k.toLong() * DjStems.STEP, st.copyOfRange(k * m, (k + 1) * m), ShortArray(m) { (v[k * m + it] * 32767).coerceIn(-32767f, 32767f).toInt().toShort() })
        for (p in 0..2) println(DjTrack.names[DjShape.PARTS[p]].padEnd(14) + (0 until 38).joinToString("") { t -> if (q.still(p, t.toDouble(), t + 1.0)) "_" else "%d".format((q.at(p, t.toDouble(), t + 1.0) * 9).toInt()) }); assertTrue(!q.four)
    }

    /** A fill where it was asked for, and as much silence before the drop as was asked for. */
    @Test fun fillsAndGaps() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit(); val b = ByteBuffer.wrap(File(dir, "u01.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val a = DjAnalyzer.analyze(FloatArray(b.remaining()).also { b.get(it) }); val g = DjGenre.of("house")!!
        fun toms(f: Int, gap: Int): Pair<Int, Double> { val z = DjScore.write(a, 0, g, null, DjStudio(base = "house", fill = f, gap = gap), false); val l = (0 until z.size).map { z.get(it)!! }; val i = z.places.indexOfFirst { it.s.part == DjSection.BUILD }; val end = a.bar + z.places[i].s.to * 4.0; return l.count { it.hit?.name == "tomlow" } to end - l.filter { it.beat < end - 0.01 }.maxOf { it.beat } }
        val r = listOf(0 to 0, 4 to 1, 8 to 2, 16 to 4).map { toms(it.first, it.second) }; println("fills and silence: $r"); assertEquals(0, r[0].first); assertTrue(r[1].first > r[2].first && r[2].first > r[3].first && r[3].first > 0); for ((k, want) in listOf(0.0, 1.0, 2.0, 4.0).withIndex()) assertTrue(r[k].second >= want - 0.01 && r[k].second <= want + 0.6, "silence ${r[k].second} not $want")
    }

    /** A beat of the catalogue sounds the same once it is your own, strokes land where the finger was, and it goes through a file. */
    @Test fun ownBeats() {
        kit(); val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }; var worst = 0.0
        for (l in DjLoops.all.filter { it.file == null && it.id != "click" }) { val lane = DjLane(l.id, setOf(4, 5, 6, 7)); val rows = DjBeats.rows(lane, 14) ?: run { assertTrue(l.id == "riser" || l.id == "build", l.id); return@run null } ?: continue; if (rows.isEmpty()) { println("${l.id}: nothing written"); continue }
            assertEquals(lane, DjBeats.with(lane, 14) { it }); val own = DjBeats.with(lane, 14) { r -> r.map { it.copy(v = 0.76f) } }; assertTrue(DjBeats.own(own.pad) && own.loop == "" && own.on == lane.on); assertTrue(DjBeats.with(own, 14) { it.dropLast(1) }.pad!!.id == own.pad!!.id)
            val p = json.decodeFromString(DjPad.serializer(), json.encodeToString(DjPad.serializer(), own.pad!!.copy(rows = rows))); assertEquals(rows, p.rows)
            val x = DjPadMaker.beat(DjPad(1, l.name, kind = DjPad.BEAT, loop = l.id, play = DjPad.ROUND, beats = 8), null, 2.0, -10f); val y = DjPadMaker.beat(p, null, 2.0, -10f)
            fun at(s: DjPadSound, k: Int): Double { return s.x[k].toDouble() * s.gain }; val n = min(x.x.size, y.x.size); if (l.beats < 8) continue; assertEquals(x.x.size, y.x.size, l.id); var a = 1e-9; var d = 0.0; for (k in 0 until n) { val u = at(x, k); a += u * u; d += (u - at(y, k)).pow(2) }; val db = 10 * kotlin.math.log10(d / a + 1e-12); worst = max(worst, 10.0.pow(db / 10)); if (db > -25) println("${l.id}: differs by ${"%.0f".format(db)} dB") }
        println("largest difference ${"%.1f".format(10 * kotlin.math.log10(worst + 1e-12))} dB"); assertTrue(worst < 0.01)
        val k = DjRow("k1", 1f, "................"); assertEquals(setOf(5), DjBeats.strike(k, 1.3).p.indices.filter { DjBeats.strike(k, 1.3).p[it] != '.' }.toSet()); assertEquals('x', DjBeats.strike(k, 7.95).p[0]); assertEquals(32, DjBeats.strike(k, 4.0).p.length)
        val b = DjBeats.strike(DjBeats.strike(DjRow("808", 1f, kind = DjRow.BASS), 0.0), 0.5); assertEquals(listOf(listOf(0, 0, 2), listOf(2, 0, 3)), b.notes); assertEquals(4, DjBeats.again(listOf(b))[0].notes.size); assertEquals(DjBeats.again(listOf(DjBeats.strike(k, 1.0)))[0].p, "....x...........".repeat(2)); assertTrue(!DjBeats.heard(DjBeats.wipe(listOf(b, DjBeats.strike(k, 1.0)))))
        val on = setOf(3, 4, 5, 9); assertEquals(5.0, DjBeats.at(on, 17.0, 1.0)); assertEquals(1.0, DjBeats.at(on, 21.0, 1.0)); assertEquals(2.0, DjBeats.at(on, 13.0, 2.0)); assertEquals(3..5, DjBeats.block(on, 4)); assertEquals(9..9, DjBeats.block(on, 7)); assertEquals(3..5, DjBeats.block(on, 12)); assertEquals(null, DjBeats.block(emptySet(), 1))
        assertEquals("Drop beat 2", DjBeats.next("Drop beat")); assertEquals("Drop beat 3", DjBeats.next("Drop beat 2")); assertEquals("808 2", DjBeats.next("808")); assertEquals("Beat 2", DjBeats.free(listOf("Beat 1", "Beat 3")))
        assertEquals(8.0, DjBeats.strokes(DjBeats.empty("x").rows.map { it.copy(p = "x".repeat(16)) }).maxOf { it.first } + 0.25, 1e-6)
    }

    /** Pieces of the singing: found between the pauses, cut to the instant, and put down on the beat. */
    @Test fun cutPieces() {
        val end = 256; val c = DjCut(7, "line", 14.6, 21.25); assertEquals(16, DjPieces.hook(c)); val e = DjPieces.edit(c, 0); assertEquals(listOf(14, 22, 14), listOf(e.a, e.z, e.src)); assertEquals(0.6f, e.i, 1e-4f); assertEquals(0.75f, e.o, 1e-4f)
        var s = DjPieces.place(DjStudio(base = "mine", cuts = listOf(c)), c, 64, end); fun voice(s: DjStudio): List<DjEdit> { return DjEdits.pieces(s.edits, DjTrack.VOICE, 0, 0, end) }
        // The rest of the singer is silent, the word before the bar stays before the bar.
        assertEquals(listOf(true, false, true), voice(s).map { it.mute }); val p = voice(s)[1]; assertEquals(listOf(62, 70, 14), listOf(p.a, p.z, p.src)); assertTrue(DjPieces.alone(s, end)); assertEquals("line", DjPieces.of(s.cuts, p)?.name)
        s = DjPieces.place(s, c, 128, end); assertEquals(2, voice(s).count { !it.mute }); assertEquals(listOf(true, false), DjPieces.all(s).let { x -> listOf(voice(x).any { it.plain }, voice(x).any { it.mute }) }); assertTrue(!DjPieces.alone(DjPieces.all(s), end)); assertEquals(voice(s).filter { !it.mute }, voice(DjPieces.only(DjPieces.all(s), end)).filter { !it.mute })
        // One block, also over the edge of a part of the song.
        assertEquals(62 until 70, DjEdits.block(s, DjTrack.VOICE, listOf(0, 64, 128), end, 66))
        // Copied and moved it keeps its ends.
        val m = DjEdits.paste(s, DjEdits.copy(s, listOf(DjTrack.VOICE), 62, 70, 1, ""), 100, end); assertEquals("line", DjPieces.of(m.cuts, voice(m).first { it.a == 100 })?.name); assertEquals("line", DjPieces.of(m.cuts, voice(DjEdits.silence(DjEdits.silence(m, listOf(DjTrack.VOICE), 101, 103, true), listOf(DjTrack.VOICE), 101, 103, false)).first { it.a == 100 }.let { it.copy(z = 108, o = 0.75f) })?.name)
        // Trimmed again, it changes wherever it was put.
        val t = DjPieces.trim(s, 7, 16.0, 18.5); assertEquals(listOf(64 to 67, 128 to 131), voice(t).filter { !it.mute }.map { it.a to it.z }); assertEquals(listOf(0f to 0.5f), voice(t).filter { !it.mute }.map { it.i to it.o }.distinct()); val g = DjPieces.trim(t, 7, 14.6, 21.25); assertEquals(voice(s).filter { !it.mute }, voice(g).filter { !it.mute })
        assertEquals(0, DjPieces.edit(c, DjPieces.shift(c, 0, end)).a); assertTrue(DjPieces.edit(c, DjPieces.shift(c, 252, end)).z <= end)
        // Pulled out by hand it plays what is around it.
        voice(DjEdits.trim(s, DjTrack.VOICE, 62, 70, 60, 72)).first { !it.mute }.let { assertEquals(listOf(60, 12), listOf(it.a, it.src)); assertEquals(0f, it.i) }
        // The sound: silent before the piece and after it, untouched inside, no click.
        val line = { b: Int -> b * 24000L }; val read = { a: Long, n: Int -> FloatArray(n * 2) { val k = a + it / 2; (0.5 * sin(2 * Math.PI * 200 * k / 48000.0)).toFloat() } }
        for (edit in listOf(p, DjPieces.edit(c, 0))) { val x = DjEdits.arranged(listOf(edit), line(edit.a) - 48000, 48000 * 6, line, read); val z0 = (48000 + edit.i * 24000).toInt(); val z1 = (48000 + (edit.z - edit.a - edit.o) * 24000).toInt()
            assertTrue((48000 until z0 - 300).all { x[it * 2] == 0f }); assertTrue((z1 + 2 until 48000 + (edit.z - edit.a) * 24000 - 300).all { x[it * 2] == 0f }); val src = read(line(edit.src) - 48000, 48000 * 6); assertTrue((z0 + 2 until z1 - 300).all { abs(x[it * 2] - src[it * 2]) < 1e-5f }); var jump = 0f; for (k in 1 until x.size / 2) jump = max(jump, abs(x[k * 2] - x[k * 2 - 2])); assertTrue(jump < 0.03f, "click $jump")
            // The same in pieces, as the stretches of the song are made.
            var q = 0; while (q < 48000 * 6) { val n = min(31000, 48000 * 6 - q); val y = DjEdits.arranged(listOf(edit), line(edit.a) - 48000 + q, n, line, read); for (k in 0 until n) assertEquals(x[(q + k) * 2], y[k * 2], 1e-5f); q += n } }
        // Lines from one pause to the next, and long ones parted where it is quietest.
        val sh = DjShape(1, DjShape.size(48000L * 40)); val w = FloatArray(48000 * 80) { i -> val at = i / 2 / 48000.0; val v = when { at < 2 -> 0.0; at < 5 -> 0.2; at < 6 -> 0.0; at < 18 -> if (at in 11.0..11.3) 0.06 else 0.2; else -> 0.0 }; (v * sin(2 * Math.PI * 300 * at)).toFloat() }; for (q in 0..3) sh.put(q, 0, w); sh.settle()
        val l = DjPieces.phrases(sh, 0, listOf(DjLine(6.1, 9.0, listOf("mere", "saathi"), listOf("mere", "saathi")))); println(l.joinToString { "${it.name} ${"%.2f".format(it.a)}-${"%.2f".format(it.z)}" }); assertEquals(3, l.size); assertEquals("mere saathi", l[1].name); assertEquals(2.0, l[0].a, 0.12); assertEquals(5.0, l[0].z, 0.12); assertTrue(l[1].z in 10.9..11.5)
    }

    /** Cutting, copying and pasting against a plain list of beats, over and over by chance. */
    @Test fun edits() {
        class Beat(val src: Int, val v: Float, val mute: Boolean); val end = 96; val rnd = java.util.Random(5); val rows = listOf(DjTrack.VOICE, DjTrack.TUNE, DjTrack.KICK); val parts = listOf(0, 32, 64)
        repeat(400) { run -> var s = DjStudio(base = "mine"); val m = rows.associateWith { Array(end) { Beat(it, DjStudio.EVEN, false) } }
            fun span(): IntRange { val a = rnd.nextInt(end - 1); return a until a + 1 + rnd.nextInt(min(24, end - a)) }; val log = StringBuilder()
            repeat(14) { val q = span(); val a = q.first; val z = q.last + 1; val r = rows.filter { rnd.nextBoolean() }.ifEmpty { listOf(rows[0]) }; val op = rnd.nextInt(7); when (op) {
                0 -> { val off = rnd.nextBoolean(); s = DjEdits.silence(s, r, a, z, off); for (t in r) for (b in q) m[t]!![b] = m[t]!![b].let { Beat(it.src, it.v, off) } }
                1, 2 -> { val c = DjEdits.copy(s, r, a, z, 1, ""); val to = rnd.nextInt(end); val old = r.associateWith { m[it]!!.copyOf() }; s = DjEdits.paste(s, c, to, end); for (t in r) for (k in 0 until z - a) if (to + k < end) m[t]!![to + k] = old[t]!![a + k] }
                3 -> { val v = rnd.nextFloat(); s = DjEdits.each(s, r, a, z) { it.copy(v = v) }; for (t in r) for (b in q) m[t]!![b] = m[t]!![b].let { Beat(it.src, v, it.mute) } }
                4 -> { s = DjEdits.reset(s, r, a, z); for (t in r) for (b in q) m[t]!![b] = Beat(b, DjStudio.EVEN, false) }
                5 -> s = DjEdits.split(s, r[0], a, z)
                6 -> { val t = r[0]; val e = DjEdits.block(s, t, parts, end, a); val x = e.first + rnd.nextInt(e.last - e.first + 1); val y = x + 1 + rnd.nextInt(end - x); val first = m[t]!![e.first]; val last = m[t]!![e.last]; s = DjEdits.trim(s, t, e.first, e.last + 1, x, y)
                    for (b in e) if (b < x || b >= y) m[t]!![b] = Beat(b, DjStudio.EVEN, true); for (b in e.last + 1 until y) m[t]!![b] = Beat(last.src + b - e.last, last.v, false) } }
                log.append(op)
                for (t in rows) { val l = DjEdits.on(s.edits, t); for (k in 1 until l.size) assertTrue(l[k].a >= l[k - 1].z, "$run $log overlap"); val p = DjEdits.pieces(s.edits, t, 0, 0, end); assertEquals(0, p.first().a); assertEquals(end, p.last().z); for (x in p) for (b in x.a until x.z) { val w = m[t]!![b]; assertEquals(w.mute, x.mute, "$run $log track $t beat $b"); if (!w.mute) { assertEquals(w.src, x.src + b - x.a, "$run $log source, track $t beat $b"); assertEquals(w.v, x.v, 1e-6f) } } }
            } }
        // The start of a block pulled out plays what was before it.
        DjEdits.trim(DjEdits.silence(DjStudio(), listOf(0), 0, 8, true), 0, 8, 32, 4, 32).let { val p = DjEdits.pieces(it.edits, 0, 0, 0, 32); assertTrue(p.first { x -> x.a <= 4 && x.z > 4 }.let { x -> !x.mute && x.src + 4 - x.a == 4 }) }
        // Added beats go by bars.
        var s = DjStudio(lanes = listOf(DjLane("x", setOf(0, 1, 2, 3)))); val r = listOf(DjEdits.LANE); s = DjEdits.paste(s, DjEdits.copy(s, r, 0, 8, 1, ""), 16, end); assertEquals(setOf(0, 1, 2, 3, 4, 5), s.lanes[0].on); s = DjEdits.silence(s, r, 4, 8, true); assertEquals(setOf(0, 2, 3, 4, 5), s.lanes[0].on); s = DjEdits.trim(s, DjEdits.LANE, 8, 24, 12, 28); assertEquals(setOf(0, 3, 4, 5, 6), s.lanes[0].on)
        val old = DjEdits.modern(DjStudio(off = mapOf(DjTrack.KICK to setOf(4, 5, 9)))); assertTrue(old.off.isEmpty()); assertEquals(listOf(16 to 24, 36 to 40), old.edits.map { it.a to it.z })
    }

    /** The strokes of a new track land where they were copied to. */
    @Test fun editedStrokes() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); kit(); val b = ByteBuffer.wrap(File(dir, "u01.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val a = DjAnalyzer.analyze(FloatArray(b.remaining()).also { b.get(it) }); val g = DjGenre.of("house")!!; val base = DjStudio(base = "house"); val p = DjScore.pieces(a).first { it.part == DjSection.DROP && it.to - it.from >= 8 }.from * 4
        fun of(s: DjStudio, t: Int, x: Int, y: Int, from: Int = 0, prior: DjScore? = null): List<DjScore.Ev> { val z = DjScore.write(a, from, g, prior, s, false); return (0 until z.size).map { z.get(it)!! }.filter { it.track == t && it.beat - a.bar >= x - 1e-4 && it.beat - a.bar < y - 1e-4 } }
        for (t in listOf(DjTrack.KICK, DjTrack.HATS, DjTrack.BASS)) { val was = of(base, t, p, p + 8); assertTrue(was.isNotEmpty(), "no strokes on $t"); val c = DjEdits.copy(base, listOf(t), p, p + 8, 1, ""); val s = DjEdits.paste(base, c, p + 18, 9999); val now = of(s, t, p + 18, p + 26); assertEquals(was.size, now.size); for (k in was.indices) { assertEquals(was[k].beat + 18, now[k].beat, 1e-6); assertEquals(was[k].l, now[k].l, 1e-6f) }
            for ((x, y) in listOf(0 to p + 18, p + 26 to 9999)) { val o = of(base, t, x, y).map { it.beat - a.bar }; val n = of(s, t, x, y).map { it.beat - a.bar }; if (o.size != n.size) println("track $t from $p, $x-$y: gone ${o - n.toSet()} new ${n - o.toSet()}, twice ${n.groupBy { it }.filter { g -> g.value.size > 1 }.keys.take(4)} before ${o.groupBy { it }.filter { g -> g.value.size > 1 }.keys.take(4)}") }
            assertEquals(of(base, t, 0, p + 18).size, of(s, t, 0, p + 18).size); assertEquals(of(base, t, p + 26, 9999).size, of(s, t, p + 26, 9999).size); assertEquals(0, of(DjEdits.silence(base, listOf(t), p, p + 6, true), t, p, p + 6).size)
            val fx = listOf(DjPlugs.new("echo")); val l = of(DjEdits.each(base, listOf(t), p, p + 4) { it.copy(fx = fx, v = 0.4f) }, t, p, p + 8); assertTrue(l.all { (it.bus >= DjTrack.N) == (it.beat - a.bar < p + 4 - 1e-4) }); assertTrue(l.first().l < was.first().l || was.first().l == 0f)
            // Written from the middle on it is the same.
            val half = of(s, t, p + 16, 9999, p / 4 + 4, DjScore.write(a, 0, g, null, s, false)); val bare = of(base, t, p + 16, 9999, p / 4 + 4, DjScore.write(a, 0, g, null, base, false)); val w = of(s, t, p + 16, 9999); println("track $t: whole ${w.size}, from the middle ${half.size}; without edits ${of(base, t, p + 16, 9999).size}, ${bare.size}; more ${half.map { it.beat - a.bar } - w.map { it.beat - a.bar }.toSet()} less ${w.map { it.beat - a.bar } - half.map { it.beat - a.bar }.toSet()}"); assertEquals(bare.size - of(base, t, p + 16, 9999).size, half.size - w.size) }
    }

    /** Sounds that do the same are as loud as each other, and none has to be pulled far. */
    @Test fun hitsAreEven() { kit()
        for (r in DjKits.ROLES) { val l = DjKit.names.filter { DjKits.role(it) == r }.map { DjKit.get(it)!! }.sortedBy { it.loud() }; println("$r middle ${"%.1f".format(l[l.size / 2].loud())}: " + l.joinToString { "${it.name} ${"%.1f".format(it.loud())} x${"%.2f".format(it.trim)}" }); assertTrue(l.isNotEmpty()) }
        for (g in DjGenre.all) for (p in 0..3) for (x in DjScore.plainRack(g, p, 0)) if (x.kind == DjRow.HIT) assertTrue(DjKit.get(x.s) != null, "${g.id}: no sound ${x.s}")
        for (x in DjStyles.all) { assertTrue(DjGenre.of(x.genre) != null, x.name); val s = DjStyles.take(DjStudio(), x); assertEquals(x.genre, s.base); assertTrue(s.fx[DjTrack.VOICE].orEmpty().all { it.kind != null }) }
    }

    /** Beats put right by hand: moved, counted from another beat, twice and half as fast. */
    @Test fun grid() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val a = DjAnalyzer.analyze(floats("u01.f32")); val one = a.secAt(a.bar.toDouble() + 40)
        a.with(DjGrid(ms = 20f)).let { assertEquals(one + 0.02, it.secAt(it.bar + 40.0), 0.0005); assertEquals(a.bar, it.bar) }
        for (k in 1..3) a.with(DjGrid(beats = k)).let { val d = (it.beatAt(one) - it.bar); assertEquals(((4 - k) % 4).toDouble(), ((d % 4) + 4 + 1e-3) % 4, 0.01) }
        a.with(DjGrid(times = 1)).let { assertEquals(a.bpm * 2, it.bpm, 0.01f); assertEquals(0.0, ((it.beatAt(one) - it.bar) % 4 + 4 + 1e-3) % 4, 0.01); assertEquals(one, it.secAt(it.beatAt(one)), 0.001) }
        a.with(DjGrid(times = -1)).let { assertEquals(a.bpm / 2, it.bpm, 0.01f); val d = ((it.beatAt(one) - it.bar) % 2 + 2 + 1e-3) % 2; assertEquals(0.0, d, 0.01); assertEquals(one, it.secAt(it.beatAt(one)), 0.001); assertTrue(DjScore.sections(it).isNotEmpty()) }
        for (g in listOf(DjGrid(1, -15f, 1), DjGrid(2, 15f, -1), DjGrid(3))) { val i = a.with(g); for (k in 1 until i.beats.size) assertTrue(i.beats[k] > i.beats[k - 1]); assertTrue(DjScore.sections(i).isNotEmpty()); DjLayer(i) }
    }

    @Test fun beatsGoAlong() {
        val dir = File(System.getenv("DJ_DIR2") ?: return)
        fun floats(k: String): FloatArray { val b = ByteBuffer.wrap(File(dir, k).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(b.remaining()).also { b.get(it) } }
        val (h, g, from) = listOf(Triple("u01", "u02", 62.0), Triple("t29", "t11", 60.0))[System.getenv("PEAK")?.toInt() ?: 0]
        val a = DjAnalyzer.analyze(floats("$h.f32")); val b = DjAnalyzer.analyze(floats("$g.f32")); val wa = Mem(floats("$h.st")); val wb = Mem(floats("$g.st")); val drums = DjPeaks.drums(a, a.beatAt(from).toInt()) { x, y, n -> wa.read(x, y, n) }
        println("$h ${"%.1f".format(a.bpm)} key ${a.camelot}, then $g ${"%.1f".format(b.bpm)} key ${b.camelot}"); val o = FloatArray(512)
        kit(); val shard = System.getenv("SHARD")?.toInt() ?: 0; val of = System.getenv("SHARDS")?.toInt() ?: 1
        for ((k, l) in DjLoops.all.withIndex().filter { System.getenv("NEW") == null || it.value.id.substringBefore('_') in listOf("robs", "star", "ps", "sfx") }) if (k % of == shard) for (beats in listOf(min(8, l.beats))) {
            val p = DjPad(-101L - k, l.name, kind = DjPad.BEAT, loop = l.id, play = DjPad.ROUND, beats = beats); val t0 = System.nanoTime(); val s = DjPadMaker.beat(p, a, a.rateAt(from), -9f, drums); val ms = (System.nanoTime() - t0) / 1e6
            val s2 = DjPadMaker.beat(p, b, b.rateAt(60.0), -9f)
            val e = DjEngine(); e.load(0, a, wa, from, -11f - a.lufs); e.load(1, b, wb, 60.0, -11f - b.lufs); e.post { e.cross = 0f; e.decks[0].playing = true; e.decks[0].level = 0f; e.decks[1].level = 0f }; e.pads.ready.set(9, s); e.render(o, 256)
            val z = FloatArray((16 * 187.5).toInt() * 512); var off = 0.0; var quiet = 0; var gap = 0; var step = 0f; var room = 1f; val on = ArrayList<Float>(); val mid = 1700
            for (i in 0 until z.size / 512) {
                if (i == 40) e.post { e.pads.down(9, e.decks[0]) }; if (i == mid) e.post { e.decks[0].playing = false; e.decks[1].playing = true }; if (i == mid + 100) e.pads.ready.set(9, s2); if (i == 2900) e.post { e.pads.down(9, e.decks[1]) }
                e.render(o, 256); o.copyInto(z, i * 512); if (i in 120..1600 || i in 2100..2890) off = maxOf(off, abs(e.pads.off)); if (i in 60..2890 && e.pads.on[9] != 2) gap++; if (i == 200) room = e.decks[0].room
                var v = 0f; for (j in maxOf(4, i * 512) until (i + 1) * 512) v = maxOf(v, abs(z[j] - 2 * z[j - 2] + z[j - 4])); on += v
            }
            fun rms(i: Int, j: Int): Double { var q = 0.0; for (x in i * 512 until j * 512) q += z[x] * z[x]; return 10 * kotlin.math.log10(q / ((j - i) * 512) + 1e-9) }
            val like = DjHits.late(drums, DjHits.fold(DjHits.of(z.copyOfRange(200 * 512, 1600 * 512))) { t -> a.beatAt(from + (200 + 0) / 187.5 + t) - a.bar })
            println("  ${l.name} $beats: ${"%.0f".format(ms)} ms to make, off ${"%.1f".format(off * 1000 / a.rateAt(from))} ms, ${"%.1f".format(rms(200, 1600))} dB then ${"%.1f".format(rms(2100, 2890))} dB, top ${"%.2f".format(z.maxOf { abs(it) })}, bass of the song ${"%.2f".format(room)}, drums ${"%+.1f".format(like.first * 1000 / a.rateAt(from))} ms ${"%.2f".format(like.second)}")
            wav(File(dir, "beat-$h-$k-$beats.wav"), z); assertEquals(0, gap, "it stopped"); assertTrue(off < 0.004, "off the beat"); assertTrue(z.all { it.isFinite() }); assertTrue(rms(200, 1600) > -40); assertTrue(z.takeLast(4000).all { abs(it) < 1e-4 }, "it did not stop"); assertEquals(beats.toDouble(), s.frames * s.rate / 48000, 0.01)
            // Where it comes round there is nothing that the loop itself does not have.
            if (l.file == null) { val c = DjLoops.make(l, beats, s.rate, a.key); val m = c.size / 2; val c2 = { q: Int -> c[Math.floorMod(q, m) * 2] }; val d2 = { i: Int -> abs(c2(i) - 2 * c2(i - 1) + c2(i - 2)) }; val seam = (-400..-1).maxOf { d2(it) }; val usual = (0 until m).maxOf { d2(it) }; assertTrue(seam <= usual * 1.01f, "click"); if (l.tuned) assertTrue(e.pads.busy.not()) }
        }
    }

    /** Which songs the chooser would put after which (names in names.txt of DJ_DIR2). */
    @Test fun matches() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); val names = File(dir, "names.txt").readLines().associate { it.substringBefore("|") to it.substringAfterLast("/").substringBeforeLast(".") }
        val all = dir.listFiles { f -> f.name.endsWith(".f32") }!!.sorted().map { f -> val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x); (names[f.nameWithoutExtension] ?: f.name).take(30) to DjAnalyzer.analyze(x) }
        for ((n, a) in all) { val l = all.filter { it.second !== a }.map { it to DjPlan.cost(a, it.second) }.sortedBy { it.second }; println("$n ${a.bpm.toInt()} ${a.camelot} -> " + l.take(3).joinToString { "${it.first.first} ${it.first.second.bpm.toInt()} ${it.first.second.camelot} ${DjPlan.percent(it.second)}%" } + " | last: ${l.last().first.first} ${DjPlan.percent(l.last().second)}% | middle ${DjPlan.percent(l[l.size / 2].second)}%") }
        for ((n, a) in all.take(12)) println("$n leave after: " + a.afters.joinToString { mm(a.secAt(it + 0.0)) } + " | drums out: " + a.breaks.joinToString { mm(a.secAt(it.first + 0.0)) } + " | drops: " + a.drops.joinToString { mm(a.secAt(it + 0.0)) })
        for ((n, a) in all) { val i = a.nearestBar(a.introEnd.toDouble()); val e = DjPlan.entry(a, 1f); println("$n comes in: was ${mm(a.secAt(i + 0.0))} at ${"%.2f".format(a.power(i, 4))}, now ${mm(a.secAt(e + 0.0))} at ${"%.2f".format(a.power(e, 4))}, end ${mm(a.end + 0.0)}") }
        println("dips " + all.take(6).map { (_, a) -> a.dips.joinToString { "%.0f s %.2f".format(it.first, it.second) } })
    }

    @Test fun rollKeepsThePlace() {
        val (i, p) = song(120.0, 60); val e = DjEngine(); e.load(0, i, p, 10.0, 0f); val d = e.decks[0]; val out = FloatArray(512)
        e.post { d.playing = true }; repeat(400) { e.render(out, 256) }
        for (b in listOf(1.0, 0.5, 0.125)) {
            val s0 = d.sec; e.post { d.roll(b) }; var hi = 0.0; repeat(750) { e.render(out, 256); hi = maxOf(hi, d.sec) }
            assertTrue(hi < s0 + b * i.spb + 0.05, "left the roll: $hi from $s0"); e.post { d.slipOff() }; e.render(out, 256)
            println("roll $b: song ${"%.4f".format(d.sec - s0)} s on after ${"%.4f".format(751 * 256 / 48000.0)} s"); assertEquals(s0 + 751 * 256 / 48000.0, d.sec, 0.012)
        }
    }

    /** What the planner does with the real songs, in a set of its own choosing. */
    @Test fun realSet() {
        val dir = File(System.getenv("DJ_DIR") ?: return)
        val all = dir.listFiles { f -> f.name.endsWith(".f32") }!!.sorted().toList().parallelStream().map { f -> val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val x = FloatArray(b.remaining()); b.get(x); f.name.take(3) to DjAnalyzer.analyze(x) }.toList()
        val lv = all.map { it.second.energy }.sorted(); fun rank(e: Float) = lv.count { it < e } / lv.size.toFloat()
        for (part in listOf(false, true)) {
            println(if (part) "--- best 75 s, tricks often" else "--- whole songs, tricks now and then")
            val left = all.toMutableList(); var (n, a) = left.minByOrNull { abs(rank(it.second.energy) - 0.2f) }!!; left.removeAll { it.first == n }; val did = ArrayList<DjStyle>(); var at = 0.0; var step = 0
            while (left.isNotEmpty()) {
                val q = ++step / all.size.toFloat(); val w = DjWish(DjArc.want(q), ::rank, DjArc.way(q), step % 3 == 0)
                val (m2, b) = left.minByOrNull { DjPlan.cost(a, it.second, w) }!!; left.removeAll { it.first == m2 }
                val m = DjPlan.plan(a, b, at + 2, DjTaste(part = part, tricks = if (part) 2 else 1, recent = did), at)
                println("%-9s %s %5.1f %3s -> %s %5.1f %3s want %.2f got %.2f  %-5s %2d beats, out %.0f/%.0f s in %.0f s%s  %s".format(DjArc.stages[DjArc.stage(q)].name, n, a.bpm, a.camelot, m2, b.bpm, b.camelot, DjArc.want(q), rank(b.energy), m.style, m.beats, m.startA, a.end, m.startB, if (m.duck >= 0) " duck %.2f".format(m.duck) else "", m.why))
                assertTrue(m.startA >= at && m.startA + m.seconds * (if (m.loopA >= 0 || m.style == DjStyle.BRIDGE) m.swap else 1f) <= a.end + 2.5 && m.startB >= b.start - 0.1, "$m")
                if (!part) println("          moments: " + DjPlan.spots(a, b, DjTaste(tricks = 1)).joinToString { "%.0f s %s/%s %.2f".format(it.sec, it.why, it.style, it.cost) })
                did += m.style; at = m.startB; n = m2; a = b
            }
        }
    }

    /** The new kinds of mix with real songs: loudness every half second around the change, clicks, overload; written as WAV to listen to. */
    @Test fun realTricks0() = realTricks(0)
    @Test fun realTricks1() = realTricks(1)
    @Test fun realTricks2() = realTricks(2)
    private fun realTricks(part: Int) {
        val dir = File(System.getenv("DJ_DIR") ?: return)
        fun read(n: String) = ByteBuffer.wrap(File(dir, n).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        val pairs = listOf(Triple("s08", "s15", DjStyle.CLIMB), Triple("s11", "s13", DjStyle.DROP), Triple("s01", "s08", DjStyle.BREAK), Triple("s12", "s11", DjStyle.ROLL), Triple("s11", "s12", DjStyle.BRAKE), Triple("s13", "s15", DjStyle.GAP))
        for ((x, y, st) in pairs.filterIndexed { i, _ -> i % 3 == part }) {
            val ia = DjAnalyzer.analyze(read("$x.f32")); val ib = DjAnalyzer.analyze(read("$y.f32")); val e = DjEngine()
            val m = DjPlan.plan(ia, ib, 45.0, DjTaste(part = true, tricks = 2, only = st)); assertEquals(st, m.style)
            fun trim(i: DjInfo) = (-11f - i.lufs).coerceIn(-12f, 5f)
            val lead = 12.0 + if (m.ramp > 0) m.ramp / ia.spb.let { 1 / it } else 0.0
            e.load(0, ia, Mem(read("$x.st")), m.startA - lead, trim(ia)); e.load(1, ib, Mem(read("$y.st")), 0.0, trim(ib)); e.post { e.decks[0].playing = true }; e.schedule(m, 0)
            val n = 48000 * (lead + m.seconds + 14).toInt(); val all = FloatArray(n / 256 * 512); val o = FloatArray(512); var s0 = -1; var s1 = -1; var worst = 0.0
            for (b in 0 until n / 256) { e.render(o, 256); o.copyInto(all, b * 512); if (e.progress >= 0 && s0 < 0) s0 = b; if (e.progress >= 1 && s1 < 0) s1 = b; if (m.together && e.progress in 0.02f..0.98f) worst = maxOf(worst, abs(wrap(e.decks[0].beat * Math.rint(e.decks[1].rate / e.decks[0].rate * 2) / 2 - e.decks[1].beat))) }
            wav(File(dir, "trick-$st-$x-$y.wav"), all)
            fun db(sec: Double): Int { val a = ((s0 * 256 / 48000.0 + sec) * 48000).toInt() * 2; var s = 0.0; for (i in a until a + 48000) s += (all.getOrElse(i) { 0f }).let { it * it }; return (10 * Math.log10(s / 48000 + 1e-9)).toInt() }
            val pk = all.maxOf { abs(it) }
            println("$st $x->$y ${m.beats} beats ${"%.1f".format(m.seconds)} s, out ${"%.1f".format(m.startA)} in ${"%.1f".format(m.startB)}, apart ${"%.1f".format(worst / ib.bpm * 60000)} ms, peak ${"%.2f".format(pk)}, riser ${m.riser}, ${m.why}\n   dB: " + (-4..((m.seconds + 6) * 2).toInt()).joinToString(" ") { (if (it == 0) "| " else if (it == (m.seconds * 2).toInt()) "|| " else "") + db(it / 2.0) })
        }
    }

    @Test fun loopsJumpsAndEchoAreClean() {
        val (i, p) = song(120.0, 60); val e = DjEngine(); e.load(0, i, p, 0.0, 0f)
        val d = e.decks[0]; val b0 = i.nearestBar(10.0)
        e.post { d.jump(i.secAt(b0.toDouble()) * 48000); d.playing = true; d.loopIn = i.secAt(b0.toDouble()); d.loopOut = i.secAt(b0 + 4.0); d.loopOn = true; d.tempo = 1.04 }
        val out = FloatArray(512); repeat(48000 * 12 / 256) { e.render(out, 256); assertTrue(d.sec < d.loopOut + 0.05) }
        assertTrue(d.sec >= d.loopIn - 0.05)
        // Sync by hand: the second deck lands on the beat and stays there.
        val (j, q) = song(125.0, 60); e.load(1, j, q, 5.13, 0f); e.post { d.loopOn = false; e.decks[1].playing = true }; e.render(out, 256); e.sync(1)
        repeat(48000 * 8 / 256) { e.render(out, 256) }
        val err = abs(wrap(d.beat - e.decks[1].beat)); println("hand sync error $err beats, rates ${d.rate} ${e.decks[1].rate}")
        assertTrue(err < 0.03)
    }

    /** Real mixes from songs on this computer, written as WAV files to listen to and measure. */
    @Test fun realMixes0() = realMixes(0)
    @Test fun realMixes1() = realMixes(1)
    /** Our own drums carry the beat from one tempo to the other: steady, no hole in the sound, and the next song on the beat. */
    @Test fun bridgeKeepsTheBeat() {
        for ((x, y) in listOf(120.0 to 90.0, 95.0 to 128.0, 150.0 to 100.0, 84.0 to 140.0)) {
            val (ia, pa) = song(x, 70); val (ib, pb) = song(y, 70); val e = DjEngine(); val m = DjPlan.plan(ia, ib, 5.0); assertEquals(DjStyle.BRIDGE, m.style)
            e.load(0, ia, pa, m.startA - 5, 0f); e.load(1, ib, pb, 0.0, 0f); e.post { e.decks[0].playing = true }; e.schedule(m, 0); var done = -1; e.onMixed = { done = it }
            val o = FloatArray(512); val db = ArrayList<String>(); var s = 0.0; var c = 0; var land = Double.NaN; var pk = 0f
            for (b in 0 until (48000 * (m.seconds + 35) / 256).toInt()) {
                val was = e.decks[1].playing; e.render(o, 256); for (v in o) { s += v * v; pk = maxOf(pk, abs(v)) }; if (++c == 94) { db += "%.0f".format(10 * Math.log10(s / c / 512 + 1e-9)); s = 0.0; c = 0 }
                if (!was && e.decks[1].playing) land = wrap(e.decks[1].beat - ib.beatAt(m.into) - (256 - 0) * 0 / 1.0)
            }
            println("$x -> $y: ${m.why}, ${"%.1f".format(m.seconds)} s, done $done, speed after ${e.decks[1].speed}, first block at beat ${"%.3f".format(land)}, peak ${"%.2f".format(pk)}\n   half-seconds dB ${db.joinToString(" ")}")
            assertEquals(1, done); assertEquals(1.0, e.decks[1].speed, 1e-3); assertTrue(!e.decks[0].playing)
        }
    }
    /** The same with real songs, to listen to: bridge-*.wav in DJ_DIR2. */
    @Test fun realBridges() {
        val dir = File(System.getenv("DJ_DIR2") ?: return); fun read(n: String) = ByteBuffer.wrap(File(dir, n).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        for ((x, y, kit) in listOf(Triple("t08", "t15", "auto"), Triple("t02", "t22", "dhol"), Triple("t29", "t08", "club"))) {
            val ia = DjAnalyzer.analyze(read("$x.f32")); val ib = DjAnalyzer.analyze(read("$y.f32")); val e = DjEngine(); e.kit = kit; val m = DjPlan.plan(ia, ib, 60.0, DjTaste(part = true, partSec = 75.0)); val pa = Mem(read("$x.st")); val pb = Mem(read("$y.st"))
            fun trim(i: DjInfo) = (-11f - i.lufs).coerceIn(-12f, 5f)
            e.load(0, ia, pa, m.startA - 8, trim(ia)); e.load(1, ib, pb, 0.0, trim(ib)); e.post { e.decks[0].playing = true }; e.schedule(m, 0); val ev = DjPlan.even(ia, pa, trim(ia), ib, pb, trim(ib), m); e.post { e.even = ev }
            val n = (48000 * (m.seconds + 22) / 256).toInt(); val all = FloatArray(n * 512); val o = FloatArray(512); for (b in 0 until n) { e.render(o, 256); o.copyInto(all, b * 512) }
            wav(File(dir, "bridge-$x-$y-$kit.wav"), all); val db = (0 until all.size / 96000).joinToString(" ") { q -> var s = 0.0; for (i in q * 96000 until (q + 1) * 96000) s += all[i] * all[i]; "%.0f".format(10 * Math.log10(s / 96000 + 1e-9)) }
            println("$x ${ia.bpm.toInt()} -> $y ${ib.bpm.toInt()} $kit ${m.style} ${m.why}, level ${ev}, peak ${all.maxOf { abs(it) }}\n   per second dB $db")
        }
    }

    /** Real songs, each with the one that fits it best: for how many beats both drum tracks are heard together, and how even the loudness stays. Writes over-*.wav to DJ_DIR. */
    @Test fun overlap0() = overlap(0)
    @Test fun overlap1() = overlap(1)
    @Test fun overlap2() = overlap(2)
    private fun overlap(part: Int) {
        val dirs = listOfNotNull(System.getenv("DJ_DIR"), System.getenv("DJ_DIR2")).map(::File); if (dirs.isEmpty()) return
        fun read(f: File) = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        val all = dirs.flatMap { it.listFiles { f -> f.name.endsWith(".st") }!!.toList() }.sorted().map { it to DjAnalyzer.analyze(read(File(it.parentFile, it.nameWithoutExtension + ".f32"))) }.filter { it.second.sure }
        val pairs = all.mapNotNull { a -> all.filter { it !== a }.minByOrNull { DjPlan.cost(a.second, it.second) }?.let { a to it } }.filter { DjPlan.fits(it.first.second, it.second.second) }
        for ((x, y) in pairs.filterIndexed { i, _ -> i % 3 == part }) {
            val ia = x.second; val ib = y.second; val m = DjPlan.plan(ia, ib, 30.0); val e = DjEngine(); val lead = 12.0 + m.ramp / (ia.bpm / 60.0)
            fun trim(i: DjInfo) = (-11f - i.lufs).coerceIn(-12f, 5f)
            var pa: Mem? = null; var pb: Mem? = null
            e.load(0, ia, Mem(read(x.first)).also { pa = it }, m.startA - lead, trim(ia)); e.load(1, ib, Mem(read(y.first)).also { pb = it }, 0.0, trim(ib)); e.post { e.decks[0].playing = true }; e.schedule(m, 0)
            val ev = DjPlan.even(ia, pa!!, trim(ia), ib, pb!!, trim(ib), m); e.post { e.even = ev }
            val o = FloatArray(512); val out = java.io.ByteArrayOutputStream(); val w = ArrayList<Float>(); var both = 0; var heard = 0; var ha = 0.0; var hb = 0.0; var c = 0; var zA = 0f; var zB = 0f; var worst = 0.0
            var tot = 0.0; var k = 0; val line = StringBuilder(); var bt = Double.NaN; val n = (48000 * (lead + m.seconds + 16) / 256).toInt(); val keep = FloatArray(n * 512); val mark = StringBuilder()
            for (b in 0 until n) {
                e.render(o, 256); o.copyInto(keep, b * 512)
                val a = e.decks[0]; val d = e.decks[1]
                for (i in 0 until 256) { val u = a.outL[i]; val v = d.outL[i]; ha += (u - zA) * (u - zA); hb += (v - zB) * (v - zB); zA = u; zB = v; tot += o[i * 2] * o[i * 2] + o[i * 2 + 1] * o[i * 2 + 1] }
                c++
                if (e.progress in 0.02f..0.98f) worst = maxOf(worst, abs(wrap(a.clock * Math.rint(d.rate / a.rate * 2) / 2 - d.clock)))
                if (c * 256 >= 48000 * 60 / ia.bpm * 2) { // every two beats
                    val db = 10 * Math.log10(tot / (c * 512) + 1e-9); val diff = 10 * Math.log10((hb + 1e-9) / (ha + 1e-9))
                    if (e.progress in 0f..1f) { if (abs(diff) < 12) both += 2; mark.append(if (abs(diff) < 12) "=" else if (diff < 0) "A" else "B") }
                    line.append("%.0f ".format(db)); if (e.progress in 0f..1f && k == 0) { line.insert(line.length, "[ "); k = 1 } else if (k == 1 && e.progress < 0) { line.append("] "); k = 2 }
                    ha = 0.0; hb = 0.0; tot = 0.0; c = 0
                }
            }
            wav(File(x.first.parentFile, "over-${x.first.nameWithoutExtension}-${y.first.nameWithoutExtension}.wav"), keep)
            println("${x.first.nameWithoutExtension} ${ia.bpm.toInt()} ${ia.camelot} -> ${y.first.nameWithoutExtension} ${ib.bpm.toInt()} ${ib.camelot} ${m.style} ${m.beats} beats ${"%.0f".format(m.seconds)} s (swap ${"%.2f".format(m.swap)}), at ${"%.0f".format(m.startA)}/${"%.0f".format(ia.end)} into ${"%.0f".format(m.into)}, loops ${m.loopB}/${m.loopA}, mids ${m.midB}/${m.midA}, lift ${"%.1f".format(ev)} (guess ${"%.1f".format(m.lift)}): both drums $both beats, apart ${"%.1f".format(worst / ib.bpm * 60000)} ms\n   $mark\n   $line")
        }
    }

    private fun realMixes(part: Int) {
        val dir = File(System.getenv("DJ_DIR") ?: return)
        fun mono(n: String) = ByteBuffer.wrap(File(dir, "$n.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        fun full(n: String) = ByteBuffer.wrap(File(dir, "$n.st").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        val pairs = listOf("s01" to "s08", "s13" to "s11", "s15" to "s08", "s15" to "s12", "s11" to "s13", "s12" to "s01")
        for ((x, y) in pairs.filterIndexed { i, _ -> i % 2 == part }) {
            val ia = DjAnalyzer.analyze(mono(x)); val ib = DjAnalyzer.analyze(mono(y)); val e = DjEngine()
            val m = DjPlan.plan(ia, ib, 30.0); val at = m.startA - 10
            fun trim(i: DjInfo) = (-11f - i.lufs).coerceIn(-12f, 5f)
            e.load(0, ia, Mem(full(x)), at, trim(ia)); e.load(1, ib, Mem(full(y)), 0.0, trim(ib)); e.post { e.decks[0].playing = true }; e.schedule(m, 0)
            val n = 48000 * (22 + m.seconds.toInt()); val all = FloatArray(n / 256 * 512); val o = FloatArray(512); var worst = 0.0; val t0 = System.nanoTime()
            for (b in 0 until n / 256) { e.render(o, 256); o.copyInto(all, b * 512); if (e.progress in 0.02f..0.98f && m.beats > 4) worst = maxOf(worst, abs(wrap(e.decks[0].beat * Math.rint(e.decks[1].rate / e.decks[0].rate * 2) / 2 - e.decks[1].beat))) }
            wav(File(dir, "mix-$x-$y.wav"), all)
            println("$x -> $y ${m.style} beats ${m.beats} A ${"%.1f".format(m.startA)}/${ia.durSec} B ${"%.1f".format(m.startB)} (${m.why}) worst ${"%.1f".format(worst / ib.bpm * 60000)} ms; ${"%.1f".format(n / 48000.0 / ((System.nanoTime() - t0) / 1e9))}x real time")
        }
    }

    @Test fun speed() {
        val (i, p) = song(120.0, 40); val (j, q) = song(124.0, 40); val e = DjEngine(); val o = FloatArray(512)
        fun time(name: String, set: () -> Unit) { e.load(0, i, p, 1.0, 0f); e.load(1, j, q, 1.0, 0f); e.render(o, 256); set(); e.decks.forEach { it.playing = true }; val t = System.nanoTime(); repeat(48000 * 20 / 256) { e.render(o, 256) }; println("$name: ${"%.0f".format(20 / ((System.nanoTime() - t) / 1e9))}x real time") }
        repeat(2) {
            time("plain") {}
            time("key lock 4%") { e.decks.forEach { it.tempo = 1.04 } }
            time("no key lock") { e.decks.forEach { it.tempo = 1.04; it.keyLock = false } }
            time("eq") { e.decks.forEach { it.eqLow = 0.5f; it.keyLock = true } }
            time("eq + filter + echo") { e.decks.forEach { it.filter = 0.4f; it.fxOn = true } }
            e.decks.forEach { it.eqLow = 1f; it.filter = 0f; it.fxOn = false }
        }
    }
}
