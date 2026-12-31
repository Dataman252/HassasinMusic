package com.hassasin.music

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The sums behind the wheel, without any screen: where a finger is on it, how far it turned, and how many
 * rows that is. One full turn is 20 rows when turned slowly. Turned fast it takes bigger strides, the more
 * so the longer the list, and in a long list a fast turn goes letter by letter until the finger lifts.
 */
class WheelTurn {
    enum class Zone { MENU, NEXT, PLAY, PREV, CENTRE, NONE }

    private var last = 0f
    private var lastAt = 0L
    private var speed = 0f
    private var rest = 0f
    private var fastSince = 0L
    private var travelled = 0f
    /** The finger has turned far enough that lifting it is not a press. */
    var turning = false; private set
    /** Going letter by letter through a long list. */
    var letters = false; private set

    fun down(angle: Float, at: Long) { last = angle; lastAt = at; speed = 0f; rest = 0f; fastSince = 0L; travelled = 0f; turning = false; letters = false }

    /** The finger moved to [angle] (degrees, clockwise): the rows to move, or letters when [letters] is on. [rows] = how long the list is. */
    fun move(angle: Float, at: Long, rows: Int, pace: Float = 1f, byLetter: Boolean = false): Int {
        var d = angle - last
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        last = angle
        val dt = (at - lastAt).coerceIn(1L, 200L); lastAt = at
        travelled += d
        if (!turning) {
            if (abs(travelled) < SLOP) return 0
            turning = true; d = travelled
        }
        val now = abs(d) / dt * 1000f
        speed += (now - speed) * (dt / 90f).coerceIn(0.05f, 1f)
        if (byLetter && rows >= LETTERS_FROM && speed > LETTERS_AT) {
            if (fastSince == 0L) fastSince = at
            if (!letters && at - fastSince > 260) { letters = true; rest = 0f }
        } else if (!letters) fastSince = 0L
        // A change of direction starts from nothing: no leftover from the way before.
        if (rest != 0f && (rest > 0) != (d > 0) && d != 0f) rest = 0f
        rest += if (letters) d / PER_LETTER else d / PER_ROW * pace * stride(speed, rows)
        val n = rest.toInt(); rest -= n
        return n
    }

    companion object {
        /** Which way the queue went from one song to another; past the end it starts again, which is still forward. */
        fun wayOf(from: Int, to: Int, size: Int, shuffle: Boolean): Int = if (!shuffle && to < from && !(to == 0 && from == size - 1)) -1 else 1
        const val PER_ROW = 18f
        const val PER_LETTER = 26f
        const val SLOP = 9f
        const val LETTERS_FROM = 60
        const val LETTERS_AT = 480f

        /** How much further a fast turn goes than a slow one: up to 1 for short lists, up to 9 for very long ones. */
        fun stride(speed: Float, rows: Int): Float {
            if (speed <= 240f || rows <= 12) return 1f
            val top = (1f + rows / 45f).coerceAtMost(9f)
            return (1f + (speed - 240f) / 160f).coerceAtMost(top)
        }

        /** Degrees around the middle, clockwise, 0 at the top. */
        fun angle(dx: Float, dy: Float): Float = ((Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 90f) % 360f + 360f) % 360f

        /** What lies under a finger [dx], [dy] from the middle of a wheel with radius [r] and centre button radius [centre]. */
        fun zone(dx: Float, dy: Float, r: Float, centre: Float): Zone {
            val far = hypot(dx, dy)
            if (far <= centre) return Zone.CENTRE
            if (far > r) return Zone.NONE
            val a = angle(dx, dy)
            return when { a < 45f || a >= 315f -> Zone.MENU; a < 135f -> Zone.NEXT; a < 225f -> Zone.PLAY; else -> Zone.PREV }
        }

        /** From row [from], [by] letters on (or back): the first row of that letter. */
        fun letter(names: List<String>, from: Int, by: Int): Int {
            if (names.isEmpty()) return 0
            var i = from.coerceIn(names.indices); var left = by
            while (left > 0) { val c = names[i]; val n = (i + 1..names.lastIndex).firstOrNull { names[it] != c } ?: return i.let { k -> var s = k; while (s > 0 && names[s - 1] == c) s--; s }; i = n; left-- }
            while (left < 0) {
                var s = i; while (s > 0 && names[s - 1] == names[i]) s--
                if (s == 0) return 0
                i = s - 1; while (i > 0 && names[i - 1] == names[i]) i--
                left++
            }
            return i
        }
    }
}
