package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

class ZoomTest {
    private val ms = 1_000_000L
    /** Where the phone's clock is, in ms. It never goes back. */
    private var start = 1000L

    /**
     * A phone: the screen draws every 16 ms, the camera takes a picture every 33 ms and shows it five pictures later.
     * [finger] is how far the fingers want it, by the time in ms, and null once they're off. Gives what was on the screen.
     */
    private fun run(zoom: Zoom, length: Int, finger: (Int) -> Float?): List<Float> {
        val out = ArrayList<Float>()
        val coming = ArrayDeque<Pair<Long, Float>>()
        start += 5000
        var camera = zoom.want
        var last = finger(0) ?: 1f
        var picture = 0L
        repeat(6) { coming += (start - 200 + it * 33L) * ms to camera }
        coming.forEach { zoom.took(it.first, it.second) }
        for (t in 0 until length) {
            // Fingers report whenever they like, and shake a little.
            if (t % 11 == 0 || t % 17 == 0) {
                val f = finger(t)
                if (f == null) zoom.rest() else { val v = f * (1 + 0.004f * ((t / 11) % 3 - 1)); zoom.by(v / last); last = v }
            }
            if (t % 33 == 0) {
                camera = zoom.ask(camera)
                val time = (start + t) * ms
                zoom.took(time, camera)
                coming += time to camera
                picture = coming.removeFirst().first
            }
            if (t % 16 == 0) {
                val s = zoom.scale(picture, (start + t) * ms)
                assertTrue("at $t the picture would leave an empty edge: $s", s >= 1f)
                out += s * zoom.had(picture)
            }
        }
        return out
    }

    private fun biggestStep(a: List<Float>) = a.zipWithNext { x, y -> max(x / y, y / x) }.max()

    @Test fun `zooming in is even and stays right behind the fingers`() {
        val z = Zoom().apply { reset(8f) }
        // To 3x in half a second.
        val at = { t: Int -> 3f.pow((t / 500f).coerceAtMost(1f)) }
        val seen = run(z, 500, at)
        assertTrue("biggest step ${biggestStep(seen)}", biggestStep(seen) < 1.06f)
        for (i in 10 until seen.size) assertTrue("at ${i * 16}: fingers ${at(i * 16)}, screen ${seen[i]}", at(i * 16) / seen[i] < 1.16f)
    }

    @Test fun `zooming out is even too`() {
        val z = Zoom().apply { reset(8f); by(4f) }
        run(z, 1500) { if (it < 20) 1f else null }
        // Fingers take a moment between coming down and moving. That's when the camera goes wider.
        val seen = run(z, 1100) { t -> (1 / 2.5f).pow(((t - 200).coerceAtLeast(0) / 900f)) }
        assertTrue("biggest step ${biggestStep(seen)}", biggestStep(seen) < 1.035f)
        assertTrue(seen.last() < 4f / 2.1f)
    }

    @Test fun `fingers that move at once get no jump either`() {
        val z = Zoom().apply { reset(8f); by(4f) }
        run(z, 1500) { if (it < 20) 1f else null }
        val seen = run(z, 900) { t -> (1 / 2.5f).pow((t / 900f)) }
        assertTrue("biggest step ${biggestStep(seen)}", biggestStep(seen) < 1.075f)
    }

    @Test fun `when the fingers are off the camera has caught up, and the screen adds nothing`() {
        val z = Zoom().apply { reset(8f) }
        val seen = run(z, 2000) { t -> if (t < 400) 1 + t / 200f else null }
        assertEquals(z.want, seen.last(), 0.001f)
        assertEquals(1f, z.scale((start + 1980) * ms, (start + 2000) * ms), 0.001f)
        assertTrue(z.caughtUp((start + 1980) * ms))
        assertTrue(!z.moving)
        assertEquals("it doesn't slide on", 1f, biggestStep(seen.takeLast(40)), 0.002f)
    }

    @Test fun `the camera moves in small steps, so the frame isn't lost`() {
        val z = Zoom().apply { reset(8f) }
        z.by(6f)
        var c = 1f
        for (i in 1..40) { val n = z.ask(c); assertTrue("$c to $n", n / c < 1.13f && n >= c); c = n }
        assertTrue("a bit wider than the screen while the fingers are down", c < 5f)
        z.rest()
        for (i in 1..10) c = z.ask(c)
        assertEquals(6f, c, 0f)
    }

    @Test fun `a camera that rounds its zoom doesn't keep the screen busy`() {
        val z = Zoom().apply { reset(8f); by(2f); rest() }
        z.took(100 * ms, 2.1f)
        for (i in 0..60) z.scale(100 * ms, (1000L + i * 16) * ms)
        assertTrue(!z.moving)
        assertEquals(1f, z.over(100 * ms), 0f)
    }

    @Test fun `a photo doesn't wait for a camera that rounds its zoom`() {
        val z = Zoom().apply { reset(8f); by(2f); rest() }
        z.took(100 * ms, 1.99f)
        assertTrue(!z.caughtUp(100 * ms))
        assertTrue(z.close(100 * ms))
        z.took(133 * ms, 1.8f)
        assertTrue(!z.close(133 * ms))
    }

    @Test fun `a camera that reports late doesn't zoom twice`() {
        val z = Zoom().apply { reset(8f) }
        for (i in 0..9) z.took((1000L + i * 33) * ms, 1f)
        z.by(1.4f); z.rest()
        var c = 1f
        // The pictures go on, and nobody says what zoom they have.
        for (i in 0..60) { c = z.ask(c); z.scale((2000L + i * 33) * ms, (2100L + i * 33) * ms) }
        assertEquals(1.4f, c, 0f)
        assertEquals("the camera has done it all", 1f, z.over(3980 * ms), 0f)
        assertTrue(z.caughtUp(3980 * ms))
    }

    @Test fun `it can't go past its ends, and comes straight back from them`() {
        val z = Zoom().apply { reset(4f) }
        z.by(100f); assertEquals(4f, z.want, 0f)
        z.by(0.5f); assertEquals(2f, z.want, 0.001f)
        z.by(0.001f); assertEquals(1f, z.want, 0f)
        z.reset(1f); z.by(3f); assertEquals("a camera without zoom", 1f, z.want, 0f)
    }

    @Test fun `it can be sent somewhere, but not against two fingers`() {
        val z = Zoom().apply { reset(4f) }
        z.to(2f); assertEquals(2f, z.want, 0f)
        z.to(9f); assertEquals(4f, z.want, 0f)
        assertEquals(4f, z.most, 0f)
        z.by(0.5f); z.to(4f); assertEquals(2f, z.want, 0f)
        z.rest(); z.to(3f); assertEquals(3f, z.want, 0f)
    }

    @Test fun `a picture nobody told about counts as the last one before it`() {
        val z = Zoom().apply { reset(8f) }
        z.took(100 * ms, 1f); z.took(133 * ms, 1.1f); z.took(166 * ms, 1.2f)
        assertEquals(1.1f, z.had(134 * ms), 0f)
        assertEquals(1.1f, z.had(150 * ms), 0f)
        z.by(1.05f); z.rest(); z.ask(1f)
        assertEquals("another clock: what was asked for", 1.05f, z.had(9_000_000 * ms), 0f)
        assertEquals("another clock, behind this one", 1.05f, z.had(5 * ms), 0f)
        assertEquals("a better answer", 1.15f, z.apply { took(133 * ms, 1.15f) }.had(133 * ms), 0f)
        assertTrue(abs(Zoom().had(5) - 1f) < 0.001f)
    }

    @Test fun `a box on the picture is where it should be on the screen`() {
        val b = Box(0.4f, 0.5f, 0.6f, 0.7f).enlarged(2f)
        assertEquals(0.3f, b.l, 0.001f); assertEquals(0.5f, b.t, 0.001f)
        assertEquals(0.7f, b.r, 0.001f); assertEquals(0.9f, b.b, 0.001f)
        assertEquals(0.4f, b.enlarged(0.5f).l, 0.001f)
    }
}
