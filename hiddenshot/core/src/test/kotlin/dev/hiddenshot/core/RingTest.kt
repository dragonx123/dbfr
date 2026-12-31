package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RingTest {
    private val ring = Ring()
    private var now = 1000L

    /** The dot is here for so long, at 60 pictures a second. Says how often the ring closed. */
    private fun dot(x: Float, y: Float, ms: Int = 600, seen: Float = 1f, free: Boolean = true): Int {
        var times = 0
        for (i in 0 until ms / 16) { now += 16; if (ring.see(x, y, seen, free, now)) times++ }
        return times
    }

    @Test fun `it closes once, when the dot comes inside`() {
        assertEquals(0, dot(18f, 0f))
        assertFalse(ring.met)
        assertEquals(1, dot(10f, 10f))
        assertTrue(ring.met)
    }

    @Test fun `it stays closed in a hand that shakes a little`() {
        dot(0f, 0f)
        assertEquals(0, dot(-20f, 20f))
        assertTrue(ring.met)
        dot(-23f, 23f)
        assertFalse(ring.met)
    }

    @Test fun `open it's in the middle, closed it's around the dot`() {
        dot(100f, 50f)
        assertEquals(0f, ring.x, 0f)
        assertEquals(0f, ring.y, 0f)
        dot(12f, -9f)
        assertEquals(12f, ring.x, 0f)
        assertEquals(-9f, ring.y, 0f)
        assertEquals(1f, ring.shut, 0f)
        dot(100f, 50f)
        assertEquals(0f, ring.x, 0f)
        assertEquals(0f, ring.shut, 0f)
    }

    @Test fun `it opens and closes without a jump`() {
        dot(17f, 0f, 16)
        var was = ring.x
        for (i in 0..40) { dot(17f, 0f, 16); assertTrue(ring.x - was < 5f); was = ring.x }
        assertEquals(17f, ring.x, 0f)
    }

    @Test fun `a frame that glides past, is dragged or is lost doesn't close it`() {
        assertEquals(0, dot(0f, 0f, free = false))
        assertFalse(ring.met)
        assertEquals(1, dot(0f, 0f))
        dot(0f, 0f, 16, free = false)
        assertFalse(ring.met)
    }

    @Test fun `it only closes around a frame that can be taken`() {
        assertEquals(0, dot(0f, 0f, seen = 0.95f))
        dot(0f, 0f)
        dot(0f, 0f, seen = 0.95f)
        assertTrue(ring.met)
        dot(0f, 0f, seen = 0.85f)
        assertFalse(ring.met)
    }

    @Test fun `the pulse goes once, and then it rests`() {
        assertEquals(1f, ring.pulse, 0f)
        dot(0f, 0f, 16)
        assertTrue(ring.pulse < 0.1f)
        assertTrue(ring.moving)
        dot(0f, 0f, 200)
        assertTrue(ring.pulse in 0.2f..0.9f)
        dot(0f, 0f, 800)
        assertEquals(1f, ring.pulse, 0f)
        assertFalse(ring.moving)
    }

    @Test fun `the tick points the way until the dot is nearly there`() {
        dot(100f, 0f)
        assertEquals(1f, ring.tick, 0f)
        // It would touch the dot.
        dot(34f, 0f)
        assertEquals(0f, ring.tick, 0f)
        // Which way is anyone's guess when the dot is in the middle, but the ring is still open.
        dot(1f, 0f, free = false)
        assertEquals(0f, ring.tick, 0f)
        dot(12f, 0f)
        assertEquals(0f, ring.tick, 0f)
    }

    @Test fun `without a frame it starts again`() {
        dot(5f, 5f)
        ring.reset()
        assertFalse(ring.met)
        assertEquals(0f, ring.shut, 0f)
        assertEquals(0f, ring.x, 0f)
        assertEquals(1, dot(5f, 5f))
    }
}
