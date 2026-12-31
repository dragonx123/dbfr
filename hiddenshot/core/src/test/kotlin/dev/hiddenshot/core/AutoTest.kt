package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTest {
    private val auto = Auto()
    private var now = 5000L
    private var x = 0f

    /** Says how often it shot. The dot moves by [speed] dp a second. */
    private fun wait(ms: Int, ready: Boolean = true, speed: Float = 0f): Int {
        var shots = 0
        for (i in 0 until ms / 16) { now += 16; x += speed * 0.016f; if (auto.see(ready, x, 0f, now)) shots++ }
        return shots
    }

    @Test fun `it shoots once, after a moment to look at the frame and a second of holding still`() {
        auto.renew(now)
        assertEquals(0, wait(950))
        assertEquals(0f, auto.filled, 0f)
        assertEquals(0, wait(500))
        assertTrue(auto.filled in 0.3f..0.7f)
        assertEquals(1, wait(700))
        assertEquals(0f, auto.filled, 0f)
        assertEquals("only one photo of each frame", 0, wait(5000))
    }

    @Test fun `a new frame gets a photo of its own`() {
        auto.renew(now)
        assertEquals(1, wait(3000))
        auto.renew(now)
        assertEquals(1, wait(3000))
    }

    @Test fun `it starts again after the dot has left the ring`() {
        auto.renew(now)
        assertEquals(0, wait(1700))
        wait(100, ready = false)
        assertEquals(0f, auto.filled, 0f)
        assertEquals(0, wait(700))
        assertEquals(1, wait(400))
    }

    @Test fun `it waits while the phone moves, and goes on in a hand that shakes a little`() {
        auto.renew(now)
        assertEquals(0, wait(4000, speed = 90f))
        assertEquals(1, wait(1800, speed = 12f))
    }

    @Test fun `no second photo after someone took one`() {
        auto.renew(now)
        auto.used()
        assertEquals(0, wait(4000))
    }

    @Test fun `nothing happens before there's a frame`() {
        assertEquals(0, wait(4000))
    }

    @Test fun `it says that it's about to`() {
        auto.renew(now)
        wait(100, ready = false)
        assertEquals(false, auto.waiting)
        wait(100)
        assertEquals(true, auto.waiting)
        wait(4000)
        assertEquals(false, auto.waiting)
    }
}
