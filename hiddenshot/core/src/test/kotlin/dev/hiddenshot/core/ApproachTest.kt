package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

class ApproachTest {
    private var time = 0L
    private var want = 1f
    private var biggest = 1f

    /** A frame as it is without any zoom. */
    private fun frame(cx: Float, cy: Float, w: Float, h: Float) = Box(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)

    /** So many pictures, 30 in a second. [at] is where the frame is without any zoom, or null when it's lost. */
    private fun Approach.go(pictures: Int, at: (Int) -> Box?) = repeat(pictures) {
        time += 33_000_000
        val b = at(it)
        val was = want
        want = step(b?.enlarged(want), want, want, 8f, time)
        biggest = maxOf(biggest, want / was, was / want)
    }

    private fun seen(b: Box) = b.enlarged(want)

    @Test fun `a frame in the middle fills the screen, evenly`() {
        val f = frame(0.5f, 0.5f, 0.4f, 0.3f)
        val a = Approach()
        a.go(10) { f }
        assertEquals("nobody touched it", 1f, want, 0f)
        a.start(want)
        a.go(75) { f }
        assertEquals(0.92f, seen(f).w, 0.02f)
        assertTrue("biggest step $biggest", biggest < 1.045f)
        assertTrue(a.near)
    }

    @Test fun `one at the side never leaves the screen, and it goes on when the phone turns to it`() {
        val f = { i: Int -> frame(0.75f - 0.25f * (i / 90f).coerceIn(0f, 1f), 0.5f, 0.3f, 0.3f) }
        val a = Approach().apply { start(1f) }
        a.go(45) { f(0) }
        assertTrue("$want", want in 1.1f..1.2f)
        for (i in 0 until 150) {
            a.go(1) { f(i) }
            assertTrue("at $i: ${seen(f(i))}", seen(f(i)).visible() > 0.999f)
        }
        assertEquals(0.92f, seen(f(150)).w, 0.03f)
        assertTrue("biggest step $biggest", biggest < 1.045f)
    }

    @Test fun `a hand that shakes doesn't make it go in and out`() {
        val a = Approach().apply { start(1f) }
        a.go(90) { frame(0.5f, 0.5f, 0.4f, 0.3f) }
        // At this zoom it's twice as much on the screen.
        a.go(30) { frame(0.5f + 0.006f * (it % 5 - 2), 0.5f, 0.4f, 0.3f) }
        val still = want
        a.go(90) { frame(0.5f + 0.006f * (it % 5 - 2), 0.5f + 0.004f * (it % 3 - 1), 0.4f, 0.3f); }
        assertEquals(still, want, 0f)
    }

    @Test fun `it goes back to where it was, also without a frame`() {
        val f = frame(0.5f, 0.5f, 0.3f, 0.3f)
        want = 1.5f
        val a = Approach().apply { start(want) }
        a.go(90) { f }
        assertTrue("$want", want > 2.8f)
        a.leave()
        assertFalse(a.near)
        a.go(90) { null }
        assertEquals(1.5f, want, 0f)
        assertTrue("biggest step $biggest", biggest < 1.045f)
        // And then it's done.
        want = 4f
        a.go(10) { f }
        assertEquals(4f, want, 0f)
    }

    @Test fun `fingers take over`() {
        val f = frame(0.5f, 0.5f, 0.3f, 0.3f)
        val a = Approach().apply { start(1f) }
        a.go(12) { f }
        a.pause()
        val there = want
        a.go(60) { f }
        assertEquals("it waits where it is", there, want, 0f)
        assertTrue(a.near)
        a.start(want)
        a.go(90) { f }
        assertTrue(want > 2.8f)
        a.leave(); a.go(120) { f }
        assertEquals("still back to the first zoom", 1f, want, 0f)
        a.start(1f); a.go(30) { f }; a.stop()
        val now = want
        a.go(60) { f }
        assertEquals(now, want, 0f)
        assertFalse(a.near)
    }

    @Test fun `a frame that's lost for a moment changes nothing, and after that it looks around`() {
        val f = frame(0.5f, 0.5f, 0.3f, 0.3f)
        val a = Approach().apply { start(1f) }
        a.go(90) { f }
        val close = want
        a.go(20) { null }
        assertEquals(close, want, 0f)
        a.go(120) { null }
        assertEquals("back out, where it's easier to find", 1f, want, 0.001f)
        a.go(90) { f }
        assertEquals("and in again", close, want, 0.1f)
    }

    @Test fun `it doesn't go in without end, and a camera can have less`() {
        val a = Approach().apply { start(1f) }
        a.go(200) { frame(0.5f, 0.5f, 0.05f, 0.05f) }
        assertEquals(Approach.MOST, want, 0.01f)
        val b = Approach().apply { start(1f) }
        want = 1f
        repeat(200) { time += 33_000_000; want = b.step(frame(0.5f, 0.5f, 0.1f, 0.1f).enlarged(want), want, want, 2f, time) }
        assertEquals(2f, want, 0.01f)
    }

    @Test fun `a frame that fills the screen already isn't zoomed out for that`() {
        val f = frame(0.5f, 0.5f, 1f, 0.8f)
        val a = Approach().apply { start(1f) }
        a.go(60) { f }
        assertEquals(1f, want, 0f)
        assertFalse(a.near)
    }
}
