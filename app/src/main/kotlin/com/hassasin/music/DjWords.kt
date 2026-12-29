package com.hassasin.music

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One sung line: its words as people write them and as they sound ([keys]), when it starts and when the next one does. */
class DjLine(val sec: Double, val next: Double, val words: List<String>, val keys: List<String>, /** When each word is over, for lyrics timed word by word. */ val ends: List<Double>? = null, val starts: List<Double>? = null, /** The words in the letters they came in. */ val said: List<String>? = null)

/** A word both songs share at the right place: this song has just sung it at [out], the next one begins to sing it at [into]. In beats. */
class DjLink(val word: String, val out: Int, val into: Int, val weight: Float, /** The line this song sings and its last word before the change; the next song's line and its first word after it. */ val a: DjLine? = null, val last: Int = 0, val b: DjLine? = null, val first: Int = 0,
    /** The moment of the change: this much of a beat after [out]. */ val late: Float = 0f, /** The same to the instant, in seconds of each song, for songs whose beats don't meet. */ val outSec: Double = Double.NaN, val inSec: Double = Double.NaN,
    /** How many words they share there. */ val count: Int = 1, /** True: this song says the word and the next one goes on after it. False: the next one says it. */ val mine: Boolean = false)

/**
 * Word play, the way DJs do it: one song leaves on a word and the next goes on from the same word, so two sentences become one. It needs timed lyrics.
 * Words are compared by sound, so "दिल", "دل", "dil" and "Dill" are the same.
 */
object DjWords {
    /** Too common to be noticed: nobody smiles at a song that ends and begins with "the". */
    private val small = ("the a an and to of in on is it its i im you your u me my we be been was are do dont that this for with at so but not no oh ooh uh ah yeah hey ya la na da just all can if or as they he she her him his what got get " +
        "mujh mujhse tujh tujhse khud har lage lagi laga maane tell hai hain ho hoon hun tha thi the main mein mai mujhe mujhko mera meri mere tu tum tumhe tujhe tujhko tera teri tere ki ka ke ko kya kyun kyu se ne nahi nahin naa aur ye yeh wo woh jo bhi hi to toh re o ve vi da di de du nu ni je aa ja jaa kar kare karun kiya " +
        "now then here there never ever always want need like come go let see say know one two aise jaise kaise aisa jaisa kaisa vaise kabhi kabi zara phir fir bas haan han tak bin bina wahi yahi yahan wahan jahan kahan itna kitna jitna sab aaj kal ik ek hum ham hamen hame jab tab ab kab par pe ho gaya gayi gaye raha rahi rahe hua hui koi kuch kisi iss is us uss unka inka apna apni apne").split(" ").map(::key).toSet()

    /** How a word sounds, roughly: spellings that differ only by habit come out the same. */
    fun key(w: String): String {
        val s = StringBuilder(); for (c in w.lowercase()) if (c in 'a'..'z') s.append(when (c) { 'w' -> 'v'; 'z' -> 'j'; 'q' -> 'k'; else -> c })
        var k = s.toString().replace("ph", "f").replace("chh", "ch").replace("ee", "i").replace("oo", "u").replace("ck", "k")
        k = k.replace(Regex("(.)\\1+"), "$1")
        // A nasal at the end is written or left out: jahan, jahaan, jaha.
        return if (k.length > 3 && k.endsWith("n") && k[k.length - 2] in "aeiou") k.dropLast(1) else k
    }

    /** When the first [n] letters have been sung. */
    private fun over(m: List<Pair<Int, Long>>, n: Int): Double {
        val b = m.firstOrNull { it.first >= n } ?: return m.last().second / 1000.0; val a = m.lastOrNull { it.first < n } ?: return b.second / 1000.0
        return (a.second + (b.second - a.second) * ((n - a.first) / (b.first - a.first).toDouble())) / 1000
    }

    fun lines(l: List<LyricLine>): List<DjLine> {
        val out = ArrayList<DjLine>()
        for ((n, x) in l.withIndex()) {
            // What a second voice throws in, in brackets, is not where the line ends.
            fun split(s: String) = Regex("[\\p{L}\\p{M}'’]+").findAll(s).toList()
            // Brackets are blanked out, not removed, so every letter keeps its place.
            val raw = x.text.replace(Regex("[(\\[].*?[)\\]]")) { " ".repeat(it.value.length) }
            val all = split(Hinglish.convert(raw)).map { it.value.replace("'", "").replace("’", "") }; val at = split(raw)
            val w = all.filter { key(it).isNotEmpty() }; if (w.isEmpty()) continue
            val ends = if (x.marks.size > 1 && at.size == all.size) at.indices.filter { key(all[it]).isNotEmpty() }.map { over(x.marks, at[it].range.last + 1) } else null
            val kept = if (at.size == all.size) at.indices.filter { key(all[it]).isNotEmpty() } else null
            val starts = if (ends != null) kept?.map { k -> x.marks.lastOrNull { it.first <= at[k].range.first }?.second?.div(1000.0) ?: (x.timeMs / 1000.0) } else null
            // A line that begins with a word in brackets begins later than its time says.
            val sec = if (x.marks.size > 1 && at.isNotEmpty()) x.marks.lastOrNull { it.first <= at[0].range.first }?.second?.div(1000.0) ?: (x.timeMs / 1000.0) else x.timeMs / 1000.0
            out += DjLine(sec, (l.getOrNull(n + 1)?.timeMs ?: (x.timeMs + 8000)) / 1000.0, w, w.map(::key), ends, starts, kept?.map { at[it].value })
        }
        return out
    }

    /** How well the lines fall where somebody sings: the shift in seconds that fits best, how well it fits (1 = perfectly), and how well they fit as they are. */
    internal fun timing(l: List<DjLine>, i: DjInfo): Triple<Double, Float, Float> {
        val n = ((i.end - i.start) * 4).toInt(); if (i.voice.isEmpty() || l.size < 6 || n < 80) return Triple(0.0, 0f, 0f)
        val v = FloatArray(n) { val b = i.beatAt(i.start + it / 4.0).toInt(); if (b in i.voice.indices) (i.voice[b].toInt() and 255) / 255f else 0f }
        // A line is sung for about as long as its words take, not until the next one starts.
        val m = FloatArray(n + 160); for (x in l) { val e = min(x.next, x.sec + x.keys.sumOf { it.length + 1.0 } * 0.13 + 0.4); for (t in ((x.sec - i.start) * 4).toInt() until ((e - i.start) * 4).toInt()) if (t + 80 in m.indices) m[t + 80] = 1f }
        fun fit(d: Int): Float { var a = 0f; var b = 0f; for (t in 0 until n) { a += v[t]; b += m[t + 80 - d] }; a /= n; b /= n
            var ab = 0f; var aa = 0f; var bb = 0f; for (t in 0 until n) { val p = v[t] - a; val q = m[t + 80 - d] - b; ab += p * q; aa += p * p; bb += q * q }
            return if (aa * bb <= 0f) 0f else ab / kotlin.math.sqrt(aa * bb) }
        val z = fit(0); var at = 0; var best = z; for (d in -48..48) { val f = fit(d); if (f > best) { best = f; at = d } }
        return Triple(at / 4.0, best, z)
    }

    /** Are these the times of this recording? Lyrics made for another version run ahead or behind, and the words would be in the wrong place. */
    fun fits(l: List<DjLine>, i: DjInfo): Boolean { if (i.voice.isEmpty()) return false; val (at, best, now) = timing(l, i); return now >= 0.25f || kotlin.math.abs(at) <= 0.75 && best >= 0.25f || now > 0 && best < 0.25f }

    /** "Hooo", "ooh", "la la la" are sounds, not words. */
    private fun sound(k: String) = k.filter { it !in "aeiouyh" }.isEmpty() || k.filter { it !in "aeiouy" }.length < 2 && Regex("(..?)\\1+").matches(k) || Regex("(..?)\\1+.?").matches(k)

    internal fun tells(k: String) = k.length >= 3 && k !in small && !sound(k)

    /** Where the first [n] words of [l] have been sung, in seconds: the line's time shared out by how long the words are. [end] = where the singing of the line ends. */
    internal fun said(l: DjLine, n: Int, end: Double): Double {
        if (n <= 0) return l.sec
        l.ends?.let { return it[n - 1] }
        fun size(k: List<String>) = k.sumOf { it.length + 1.0 }
        val all = size(l.keys); val each = min((end - l.sec) / all, 0.11)
        return l.sec + size(l.keys.take(n)) * each
    }

    /**
     * [l] with the words where they were really heard. The word is said once: either this song stops right before it and
     * the next singer says it and goes on, or this singer says it and the next one goes straight on with what comes after it.
     * With the beats together one of the two always falls into place better.
     */
    fun exact(l: DjLink, p: DjHeard, q: DjHeard, ia: DjInfo, ib: DjInfo): DjLink? {
        val fa = l.last - l.count + 1; val nb = l.first + l.count
        if (fa !in p.starts.indices || l.last !in p.ends.indices || l.first !in q.starts.indices) return null
        class Way(val o: Int, val i: Int, val late: Float, val cost: Double, val out: Double, val into: Double, val mine: Boolean)
        val ways = ArrayList<Way>()
        fun add(o: Int, i: Int, cut: Double, cost: Double, out: Double, into: Double, mine: Boolean) {
            // The change may come a little before the beat: counted from the one before, then.
            val k = floor(cut - o + 0.03).toInt(); if (i + k >= 0) ways += Way(o + k, i + k, max(0.0, cut - o - k).toFloat(), cost, out, into, mine)
        }
        val short = 0.04 // so the first sound of a word is never cut off, and nothing of it is heard before the change
        // The next singer says it. This one has to be in the middle of a line, or nobody would wait for the word.
        if (fa >= 1 || l.a == null) {
            val out = p.starts[fa] - short; val into = max(0.0, q.starts[l.first] - short); val s = ia.beatAt(out); val on = ib.beatAt(into); val i = floor(on + 0.03).toInt(); val f = max(0.0, on - i); val near = Math.rint(s - f).toInt()
            // Too late: the next song is heard a moment before its word. Too early: this singer's last word loses its end.
            for (o in near - 1..near + 1) { val d = o + f - s; add(o, i, min(s, o + f), if (d >= 0) d * 0.6 else -d * 1.5, out, into, false) }
        }
        // This singer says it, the next one finishes the sentence.
        if (nb in q.starts.indices && q.starts.size - nb >= 2) {
            val out = p.ends[l.last]; val into = q.starts[nb] - short; val s = ia.beatAt(out); val on = ib.beatAt(into); val i = floor(on + 0.03).toInt(); val f = max(0.0, on - i); val near = Math.rint(s - f).toInt(); val over = l.a != null && l.last == l.a.keys.size - 1
            for (o in near - 1..near + 1) { val d = o + f - s; add(o, i, o + f, (if (d >= 0) d * (if (over) 0.5 else 1.0) else -d * 1.5) + if (fa >= 1) 0.1 else 0.0, out, into, true) }
        }
        val w = ways.minByOrNull { it.cost } ?: return null
        return if (w.cost > 0.55 || ia.secAt(w.o.toDouble()) > ia.end - 1) null else DjLink(l.word, w.o, w.i, l.weight - w.cost.toFloat() * 0.8f, l.a, l.last, l.b, l.first, w.late, w.out, w.into, l.count, w.mine)
    }

    /**
     * The best places where [a] comes to a word that [b] sings too, best first. The word itself is heard once. [a] is in the middle of singing when it comes, never just back from the music: only then does
     * the ear take the second song for the rest of the sentence.
     */
    fun links(a: List<DjLine>, b: List<DjLine>, ia: DjInfo, ib: DjInfo): List<DjLink> {
        if (a.isEmpty() || b.isEmpty() || !ia.sure || !ib.sure) return emptyList()
        /** The first telling word of a line, with at most two small ones before it. */
        fun head(l: DjLine) = l.keys.indexOfFirst(::tells).takeIf { it in 0..2 }
        val starts = HashMap<String, ArrayList<Triple<DjLine, Int, Boolean>>>()
        for ((n, l) in b.withIndex()) if (l.sec > ib.start && l.sec < ib.end * 0.6 && l.sec < 150) head(l)?.let { h ->
            // The second singer has to go on after the word, with this line or the next.
            val on = l.keys.size - 1 - h; val flows = b.getOrNull(n + 1)?.let { it.sec - said(l, l.keys.size, l.next) < 1.5 } ?: false
            if (on >= 2 || flows) starts.getOrPut(l.keys[h]) { ArrayList() }.add(Triple(l, h, flows))
        }
        val out = ArrayList<DjLink>()
        for ((k, x) in a.withIndex()) {
            if (x.sec < ia.start + 20) continue
            val n = x.keys.size; val prev = a.getOrNull(k - 1)
            // Words of the line before count when the singer hardly stops for breath in between.
            val run = if (prev != null && x.sec - said(prev, prev.keys.size, x.sec) < 1.2 && x.sec - prev.sec < 9) prev.keys.size else 0
            for (t in 0 until n) {
                if (!tells(x.keys[t])) continue
                for ((l, h, _) in starts[x.keys[t]].orEmpty()) {
                    var both = 1; while (t - both >= 0 && h - both >= 0 && x.keys[t - both] == l.keys[h - both]) both++
                    var after = 0; while (t + after + 1 < n && h + after + 1 < l.keys.size && x.keys[t + after + 1] == l.keys[h + after + 1]) after++
                    val first = t - both + 1; val last = t + after
                    if (first + run < 3) continue
                    // Both sing the same line on: the same words, no play with them.
                    if (last == n - 1 && h + after == l.keys.size - 1 && first == 0) continue
                    val e = said(x, last + 1, x.next); val o = floor(ia.beatAt(e) + 0.5).toInt(); val q = (ia.beatAt(e) - 1).toInt()
                    if ((q - 5..q).count { ia.sings(it) } < 3) continue
                    val i = floor(ib.beatAt(said(l, h - both + 1, l.next).takeIf { h - both + 1 > 0 } ?: l.sec)).toInt(); if (i < 0 || ia.secAt(o.toDouble()) > ia.end - 1) continue
                    // The end of a line is the cleanest place to turn; in the middle of one it is a surprise; the start of one says least.
                    val w = 0.85f + (if (both + after > 1) 0.25f else 0f) + (if (last == n - 1) 0.2f else if (first >= 2) 0.08f else 0f) - 0.12f * (h - both + 1)
                    val v = w - max(0f, 0.85f - ib.power(i, 4)) + if (Math.floorMod(o - ia.bar, 4) == Math.floorMod(i - ib.bar, 4)) 0.1f else 0f
                    if (v >= 0.6f) out += DjLink(x.words.subList(first, last + 1).joinToString(" "), o, i, v, x, last, l, h - both + 1, count = last - first + 1)
                }
            }
        }
        return out.sortedByDescending { it.weight }.distinctBy { it.out }
    }
}
