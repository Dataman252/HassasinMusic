package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagesTest {
    @Test fun rampStaysBetweenItsEnds() {
        assertEquals(0f, ramp(-1f, 0.2f, 0.8f), 1e-6f)
        assertEquals(0f, ramp(0.2f, 0.2f, 0.8f), 1e-6f)
        assertEquals(0.5f, ramp(0.5f, 0.2f, 0.8f), 1e-5f)
        assertEquals(1f, ramp(0.8f, 0.2f, 0.8f), 1e-6f)
        assertEquals(1f, ramp(3f, 0.2f, 0.8f), 1e-6f)
    }

    @Test fun rampOnlyRises() {
        var last = -1f
        for (i in 0..100) { val v = ramp(i / 100f, 0.1f, 0.95f); assertTrue(v >= last); last = v }
    }
}

class GlideTest {
    @Test fun endsExactlyAndStandsStill() {
        for (push in listOf(0.9f, 1.7f, 3f)) {
            assertEquals(0f, glide(0f, push), 1e-6f); assertEquals(1f, glide(1f, push), 1e-6f)
            assertTrue("no speed left", 1f - glide(0.99f, push) < 0.001f)
            var last = 0f
            for (i in 1..200) { val v = glide(i / 200f, push); assertTrue(v >= last - 1e-5f); assertTrue(v <= 1.00001f); last = v }
        }
    }
}
