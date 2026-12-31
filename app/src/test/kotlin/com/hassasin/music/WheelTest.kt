package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    private fun turn(deg: Float, ms: Long, rows: Int, letters: Boolean = false, from: Float = 0f): Pair<Int, WheelTurn> {
        val w = WheelTurn(); w.down((from + 360) % 360, 0); val n = (ms / 16).toInt().coerceAtLeast(1); var sum = 0
        for (i in 1..n) sum += w.move(((from + deg * i / n) % 360 + 360) % 360, i * 16L, rows, 1f, letters)
        return sum to w
    }

    @Test fun oneSlowTurnIsTwentyRows() {
        assertEquals(20.0, turn(360f, 3000, 200).first.toDouble(), 1.0)
        assertEquals(-20.0, turn(-360f, 3000, 200).first.toDouble(), 1.0)
        // Over the top (359 to 0 degrees) nothing jumps.
        assertEquals(5.0, turn(90f, 1000, 200, from = 330f).first.toDouble(), 1.0)
        assertEquals(-5.0, turn(-90f, 1000, 200, from = 30f).first.toDouble(), 1.0)
    }

    @Test fun aPressIsNotATurn() {
        val (n, w) = turn(6f, 120, 200); assertEquals(0, n); assertTrue(!w.turning)
        assertTrue(turn(20f, 200, 200).second.turning)
    }

    @Test fun fastTurnsGoFurtherOnlyInLongLists() {
        val short = turn(360f, 500, 8).first; val long = turn(360f, 500, 900).first
        assertEquals(20.0, short.toDouble(), 1.0); assertTrue("$long", long in 60..180)
        assertEquals(1f, WheelTurn.stride(2000f, 10)); assertEquals(1f, WheelTurn.stride(100f, 5000)); assertEquals(9f, WheelTurn.stride(9000f, 5000))
    }

    @Test fun lettersOnlyWhenLongAndFast() {
        assertTrue(turn(720f, 1000, 400, letters = true).second.letters)
        assertTrue(!turn(720f, 1000, 40, letters = true).second.letters)
        assertTrue(!turn(360f, 3000, 400, letters = true).second.letters)
        assertTrue(!turn(720f, 1000, 400).second.letters)
    }

    @Test fun buttonsLieWhereTheyArePrinted() {
        val r = 400f; val c = 150f
        assertEquals(WheelTurn.Zone.MENU, WheelTurn.zone(0f, -300f, r, c)); assertEquals(WheelTurn.Zone.NEXT, WheelTurn.zone(300f, 10f, r, c))
        assertEquals(WheelTurn.Zone.PLAY, WheelTurn.zone(-10f, 300f, r, c)); assertEquals(WheelTurn.Zone.PREV, WheelTurn.zone(-300f, -20f, r, c))
        assertEquals(WheelTurn.Zone.CENTRE, WheelTurn.zone(100f, 60f, r, c)); assertEquals(WheelTurn.Zone.NONE, WheelTurn.zone(330f, 330f, r, c))
        assertEquals(90f, WheelTurn.angle(10f, 0f), 0.01f); assertEquals(0f, WheelTurn.angle(0f, -10f), 0.01f); assertEquals(270f, WheelTurn.angle(-10f, 0f), 0.01f)
    }

    @Test fun lettersStepToTheFirstOfEach() {
        val l = listOf("#", "A", "A", "B", "C", "C", "C", "D")
        assertEquals(3, WheelTurn.letter(l, 1, 1)); assertEquals(4, WheelTurn.letter(l, 2, 2)); assertEquals(7, WheelTurn.letter(l, 0, 9))
        assertEquals(3, WheelTurn.letter(l, 6, -1)); assertEquals(1, WheelTurn.letter(l, 6, -2)); assertEquals(0, WheelTurn.letter(l, 3, -9)); assertEquals(0, WheelTurn.letter(emptyList(), 0, 1))
    }

    @Test fun coverTurnsTheWayTheQueueWent() {
        assertEquals(1, WheelTurn.wayOf(3, 4, 10, false)); assertEquals(-1, WheelTurn.wayOf(4, 3, 10, false)); assertEquals(1, WheelTurn.wayOf(9, 0, 10, false)); assertEquals(1, WheelTurn.wayOf(8, 2, 10, true))
    }
}
