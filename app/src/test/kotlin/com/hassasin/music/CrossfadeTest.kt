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

    @Test fun nudgeClosesTheGap() {
        for (gap in listOf(-86.0, 79.0, 12.0, 240.0)) { val (speed, ms) = Crossfade.nudge(gap); assertEquals(0.0, gap + (speed - 1) * (ms + Crossfade.NUDGE_EXTRA), 1.5); assertTrue(ms > 0) }
    }
}
