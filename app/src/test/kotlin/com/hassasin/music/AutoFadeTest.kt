package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AutoFadeTest {
    /** A song as pieces of (seconds, dB from, dB to), with some movement in it. */
    private fun song(vararg p: Triple<Double, Float, Float>): SongEdges {
        val r = Random(4); val x = p.flatMap { (s, a, b) -> val n = (s * 20).toInt(); List(n) { i -> (a + (b - a) * i / n + r.nextFloat() * 4 - 2).coerceAtLeast(-100f) } }.toFloatArray()
        val head = x.copyOfRange(0, minOf(x.size, 1000)); val from = maxOf(0, x.size - 1200)
        return SongEdges(head, from * 50L, x.copyOfRange(from, x.size), SongEdges.usual(listOf(x)))
    }
    private fun p(s: Double, a: Float, b: Float = a) = Triple(s, a, b)
    private val plain = song(p(200.0, -14f))

    @Test fun silenceAtBothEnds() {
        val a = song(p(180.0, -14f), p(8.0, -90f)); val b = song(p(6.0, -90f), p(170.0, -12f)); val m = AutoFade.plan(a, b)
        assertEquals(180_000.0, a.loudEnd.toDouble(), 700.0); assertEquals(6000.0, b.loudAt.toDouble(), 700.0)
        assertTrue("ends at ${m.out + m.len}", m.out + m.len <= 181_500); assertTrue("into ${m.into}", m.into in 5500..6600); assertTrue("dip ${m.dip}", m.dip > -4f)
    }

    @Test fun longFadeOutAndQuietIntro() {
        val a = song(p(170.0, -14f), p(20.0, -14f, -70f)); val b = song(p(15.0, -38f), p(170.0, -13f)); val m = AutoFade.plan(a, b)
        assertTrue("dip ${m.dip}", m.dip > -4.5f); assertTrue("out ${m.out}+${m.len}", m.out + m.len < 178_000); assertTrue("into ${m.into}", m.into in 7000..15_500)
    }

    /** The last 15 s are music, but soft: leave while it is still loud. */
    @Test fun softEndingIsLeftEarly() {
        val a = song(p(180.0, -14f), p(15.0, -28f), p(5.0, -90f)); val m = AutoFade.plan(a, plain)
        assertTrue("dip ${m.dip}", m.dip > -5f); assertTrue("ends at ${m.out + m.len}", m.out + m.len in 176_000..188_000)
    }

    @Test fun nothingIsCutFromLoudSongs() {
        val m = AutoFade.plan(plain, plain); assertTrue("into ${m.into}", m.into <= 200); assertTrue("end ${m.out + m.len}", m.out + m.len >= 199_000); assertTrue("dip ${m.dip}", m.dip > -3.5f)
    }

    /** A verse a bit softer than the chorus is music, not a quiet start. */
    @Test fun aSoftVerseIsKept() { val b = song(p(2.0, -80f), p(34.0, -24f), p(150.0, -14f)); assertTrue("music at ${b.loudAt}", b.loudAt in 1500..3000) }

    @Test fun aSongThatNeverGetsLoudAtTheStart() { val b = song(p(60.0, -45f), p(150.0, -14f)); assertEquals(b.start, b.loudAt) }

    /** Left at a point set by hand, without a fade: the next song begins where it is loud, not in its soft opening. */
    @Test fun gaplessIntoASoftOpening() {
        val b = song(p(1.0, -90f), p(6.0, -25f), p(170.0, -14f)); val m = AutoFade.enter(song(p(150.0, -30f), p(50.0, -14f)), b, 150_000, 300, byHand = true).first
        assertTrue("into ${m.into}", m.into in 6000..8500); assertTrue("dip ${m.dip}", m.dip > -4f); assertEquals(0L, AutoFade.enter(plain, plain, 150_000, 300, byHand = true).first.into)
    }

    /** Loud, then 22 s of soft music at the end; the next one has a gap soon after it begins. */
    @Test fun longSoftEndingAndAGapInTheNextSong() {
        val a = song(p(180.0, -14f), p(22.0, -27f)); val b = song(p(4.0, -14f), p(3.0, -40f), p(170.0, -14f)); val m = AutoFade.plan(a, b)
        assertTrue("dip ${m.dip} out ${m.out}+${m.len} into ${m.into}", m.dip > -5f)
    }
}
