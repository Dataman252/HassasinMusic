package com.hassasin.music

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class ScratchTest {
    @Test fun `the needle arrives where the hand stopped and stands still`() {
        val n = Needle(10.0); val dt = 128 / 48000.0
        repeat(400) { n.at += n.step(10.4, dt) * dt }
        assertEquals(10.4, n.at, 0.001); assertTrue(abs(n.speed) < 0.01)
    }
    @Test fun `it goes backwards too and never overshoots much`() {
        val n = Needle(5.0); val dt = 128 / 48000.0; var low = 5.0
        repeat(400) { n.at += n.step(4.8, dt) * dt; low = minOf(low, n.at) }
        assertEquals(4.8, n.at, 0.001); assertTrue("$low", low > 4.79)
    }
    @Test fun `a turn over the top is a short one`() { assertEquals(0.2, turnBetween(PI - 0.1, -PI + 0.1), 1e-9); assertEquals(-0.2, turnBetween(-PI + 0.1, PI - 0.1), 1e-9) }
    @Test fun `round and across are told apart`() {
        assertTrue(goesRound(Offset(100f, 0f), Offset(3f, 20f))); assertFalse(goesRound(Offset(100f, 0f), Offset(-20f, 3f)))
        assertTrue(goesRound(Offset(0f, -100f), Offset(20f, 2f))); assertFalse(goesRound(Offset(0f, -100f), Offset(2f, 20f)))
    }
}
