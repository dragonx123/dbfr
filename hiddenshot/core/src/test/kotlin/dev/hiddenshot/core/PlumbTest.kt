package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PlumbTest {
    private val plumb = Plumb()
    private var now = 0L

    /** The phone is turned clockwise by this many degrees, and [back] says how far it leans back. */
    private fun hold(turn: Float, back: Float = 5f, ms: Int = 2000, shake: Float = 0f) {
        val t = Math.toRadians(turn.toDouble()); val b = Math.toRadians(back.toDouble())
        for (i in 0 until ms / 60) {
            now += 60_000_000
            val s = if (i % 2 == 0) shake else -shake
            plumb.feel((-9.81 * sin(t) * cos(b)).toFloat() + s, (9.81 * cos(t) * cos(b)).toFloat(), (9.81 * sin(b)).toFloat(), now)
        }
    }

    @Test fun `it says how far the phone is from straight`() {
        hold(5f)
        assertEquals(5f, plumb.lean, 0.1f)
        assertEquals(0, plumb.quarter)
        assertTrue(plumb.crooked)
        hold(-4f)
        assertEquals(-4f, plumb.lean, 0.1f)
    }

    @Test fun `a phone held sideways can be straight too`() {
        hold(90f)
        assertFalse(plumb.crooked)
        hold(-87f)
        assertEquals(3f, plumb.lean, 0.1f)
        assertEquals(1, plumb.quarter)
        assertTrue(plumb.crooked)
    }

    @Test fun `it isn't fussy, and doesn't go back and forth`() {
        hold(1.5f)
        assertFalse(plumb.crooked)
        hold(2.5f)
        assertTrue(plumb.crooked)
        hold(1.5f)
        assertTrue(plumb.crooked)
        hold(0.7f)
        assertFalse(plumb.crooked)
    }

    @Test fun `crooked on purpose is fine, and so is pointing at a table`() {
        hold(30f)
        assertFalse(plumb.crooked)
        hold(8f, back = 80f)
        assertFalse(plumb.crooked)
        hold(8f, back = -80f)
        assertFalse(plumb.crooked)
    }

    @Test fun `looking down on a desk it's the things on it that should be straight, not the phone`() {
        for (down in listOf(-38f, -50f, -65f, 38f)) {
            hold(8f, back = down)
            assertFalse("$down", plumb.crooked)
            assertEquals(0f, plumb.lean, 0f)
        }
        // A bit down, and there's still a horizon.
        hold(8f, back = -25f)
        assertTrue(plumb.crooked)
    }

    @Test fun `the lines don't come and go at the edge of that`() {
        hold(8f, back = -25f)
        hold(8f, back = -32f)
        assertTrue(plumb.crooked)
        hold(8f, back = -40f)
        hold(8f, back = -32f)
        assertFalse(plumb.crooked)
    }

    @Test fun `a hand that shakes doesn't make it crooked`() {
        hold(0f, shake = 1.2f)
        assertFalse(plumb.crooked)
    }
}
