package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeTest {
    @Test fun loudnessStaysEven() {
        for (i in 0..100) { val p = i / 100f; val o = Crossfade.outGain(p); val n = Crossfade.inGain(p); assertEquals(1f, o * o + n * n, 1e-5f) }
        assertEquals(1f, Crossfade.outGain(0f), 0f); assertEquals(0f, Crossfade.inGain(0f), 0f); assertEquals(1f, Crossfade.inGain(1.4f), 1e-6f); assertEquals(0f, Crossfade.outGain(1.4f), 1e-6f)
    }

    @Test fun startsBeforeTheEnd() {
        assertEquals(192_000, Crossfade.startsAt(200_000, 8000)); assertEquals(5_000, Crossfade.startsAt(10_000, 12_000)); assertEquals(-1, Crossfade.startsAt(-1, 8000))
    }

    @Test fun albumOrder() {
        assertTrue(Crossfade.nextOnRecord(1 to 3, 1 to 4)); assertTrue(Crossfade.nextOnRecord(1 to 9, 2 to 1))
        assertFalse(Crossfade.nextOnRecord(1 to 3, 1 to 6)); assertFalse(Crossfade.nextOnRecord(1 to 0, 1 to 1)); assertFalse(Crossfade.nextOnRecord(1 to 4, 1 to 3)); assertFalse(Crossfade.nextOnRecord(1 to 9, 2 to 2))
    }

    @Test fun cuePointsStayInTheSong() {
        assertEquals(Cue(2000, 7000), Cues.tidy(Cue(2000, 3000), 200_000)); assertEquals(Cue(-1, 199_700), Cues.tidy(Cue(-1, 250_000), 200_000))
        assertEquals(Cue(194_700, -1), Cues.tidy(Cue(199_000, -1), 200_000)); assertEquals(Cue(10_000, 90_000, 4), Cues.tidy(Cue(10_000, 90_000, 4), 200_000))
        assertTrue(Cue().none); assertFalse(Cue(0).none)
    }
}

class BeatJoinTest {
    private fun song(bpm: Float, first: Float, sure: Float = 1f) = DjInfo(40f, bpm, sure, true, FloatArray((38 * bpm / 60).toInt()) { first + it * 60 / bpm }, 0, 0, 0, -12f, 0f, 40f, 0f, 40f, 0f, 0.5f, ByteArray(0))

    /** Whatever the two places are, the next song's beat comes where the old song's next beat would have been. */
    @Test fun theBeatGoesOn() {
        val a = song(100f, 0.13f); val b = song(92f, 0.31f)
        for (i in 0..40) { val x = 10 + i * 0.07; val y = 8 + i * 0.113; val m = BeatJoin.shift(a, x, b, y)
            assertTrue("moved $m", kotlin.math.abs(m) <= 60.0 / 92 / 2 + 1e-3)
            val p = a.beatAt(x) % 1; val q = b.beatAt(y + m) % 1; val d = kotlin.math.abs(p - q).let { minOf(it, 1 - it) }; assertTrue("$p $q", d < 1e-3) }
    }
    @Test fun nothingMovesWithoutAClearBeat() { assertEquals(0.0, BeatJoin.shift(song(100f, 0.1f, 0.1f), 10.0, song(92f, 0.3f), 8.2), 0.0) }

    /** The point is a little after a soft beat; the next one hits: come in there. Leaving, the nearest beat counts. */
    @Test fun comesInOnTheBeatThatHits() {
        val b = song(80f, 0.25f); val loudFrom = b.beats[8].toDouble(); val level = FloatArray(2000) { if (it * 0.02 >= loudFrom - 0.01) -12f else -26f }
        val n = BeatJoin.Near(b, 0.0, level); val at = b.beats[7] + 0.2
        assertEquals(b.beats[8].toDouble(), BeatJoin.beat(n, at, true), 1e-3); assertEquals(b.beats[7].toDouble(), BeatJoin.beat(BeatJoin.Near(song(80f, 0.25f), 0.0, FloatArray(2000) { -12f }), at, false), 1e-3)
        assertEquals(at, BeatJoin.beat(BeatJoin.Near(song(80f, 0.25f, 0.1f), 0.0, level), at, true), 0.0)
    }
}
