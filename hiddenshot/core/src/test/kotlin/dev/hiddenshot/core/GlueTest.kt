package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class GlueTest {
    private val frame = 33_333_333L
    private fun box(x: Float) = Box(0.3f + x, 0.3f, 0.7f + x, 0.6f)

    @Test fun `every picture gets the frame that was found in it`() {
        val glue = Glue()
        assertNull(glue.at(0))
        for (i in 0..9) glue.add(box(i * 0.01f), i * frame)
        // The screen can be a picture or two behind the tracker.
        for (i in 4..9) glue.at(i * frame)!!.let { assertTrue(it.exact); assertEquals(box(i * 0.01f), it.box) }
        // The two clocks can be a hair apart.
        assertEquals(box(0.07f), glue.at(7 * frame + 900_000)!!.box)
    }

    @Test fun `a picture the tracker skipped lies between its neighbours`() {
        val glue = Glue()
        for (i in 0..8 step 2) glue.add(box(i * 0.01f), i * frame)
        val got = glue.at(5 * frame)!!
        assertTrue(got.exact)
        assertEquals(0.35f, got.box.l, 1e-4f)
    }

    @Test fun `ahead of the tracker, the frame keeps moving the way it was`() {
        val glue = Glue()
        for (i in 0..20) glue.add(box(i * 0.004f), i * frame)
        val got = glue.at(21 * frame)!!
        assertFalse(got.exact)
        assertEquals(0.3f + 21 * 0.004f, got.box.l, 0.0005f)
        assertEquals(0.4f, got.box.w, 0.0005f)
    }

    @Test fun `a jump doesn't send the frame flying`() {
        val glue = Glue()
        for (i in 0..10) glue.add(box(0f), i * frame)
        // The scene is found again, somewhere else.
        glue.add(box(0.4f), 11 * frame)
        assertEquals(box(0.4f), glue.at(11 * frame)!!.box)
        assertTrue(abs(glue.at(12 * frame)!!.box.l - 0.7f) < 0.04f)
        // A long silence, or clocks that don't agree: it stays where it was.
        assertEquals(box(0.4f), glue.at(40 * frame)!!.box)
        assertEquals(box(0.4f), glue.at(-5_000_000_000L)!!.box)
    }

    @Test fun `a new frame forgets the old one`() {
        val glue = Glue()
        for (i in 0..10) glue.add(box(i * 0.01f), i * frame)
        glue.reset()
        assertNull(glue.at(10 * frame))
        glue.add(box(0.2f), 11 * frame)
        assertEquals(box(0.2f), glue.at(10 * frame)!!.box)
        assertEquals(box(0.2f), glue.at(12 * frame)!!.box)
    }

    /**
     * Plays 60 camera pictures, each answered by a tracker that takes [work] of a picture's time and skips to the newest.
     * Gives back the pictures shown, one for each time the screen is drawn.
     */
    private fun play(work: Double, glue: Glue, clock: Long = 0): List<Long> {
        val out = ArrayList<Long>()
        var shown = -1L
        var free = 0.0
        var doing = -1
        // In steps of a twentieth of a picture.
        for (step in 0..60 * 20) {
            val now = step / 20.0
            val newest = step / 20
            var draw = step % 20 == 0
            if (doing >= 0 && now >= free) { glue.add(box(doing * 0.004f), doing * frame + clock); doing = -1; draw = true }
            if (doing < 0 && now >= free && newest * 1.0 > free - work - 1e-9 && newest != last) { last = newest; doing = newest; free = now + work }
            if (draw) {
                shown = glue.next((maxOf(0, newest - 5)..newest).map { it * frame }, shown)
                out += shown
            }
        }
        last = -1
        return out
    }
    private var last = -1

    @Test fun `each picture waits for its own frame, on a fast phone and on a slow one`() {
        for (work in listOf(0.4, 0.8, 1.7)) {
            val glue = Glue()
            val seen = play(work, glue).drop(10)
            for ((a, b) in seen.zipWithNext()) {
                // Never back, and never a picture left out.
                assertTrue("$work: from ${a / frame} to ${b / frame}", b - a in 0..frame)
            }
            assertTrue("$work: ${seen.last() / frame}", seen.last() >= 56 * frame)
        }
    }

    @Test fun `in the dark, with few pictures a second, they wait too`() {
        val glue = Glue()
        val slow = 230_000_000L
        for (i in 0..3) glue.add(box(i * 0.01f), i * slow)
        // The tracker is a picture behind.
        assertEquals(3 * slow, glue.next((0..4).map { it * slow }, 2 * slow))
        assertEquals(3 * slow, glue.next((0..4).map { it * slow }, 3 * slow))
        glue.add(box(0.04f), 4 * slow)
        assertEquals(4 * slow, glue.next((0..4).map { it * slow }, 3 * slow))
        assertEquals(box(0.04f), glue.at(4 * slow)!!.box)
    }

    @Test fun `the picture never stands still for the tracker`() {
        // The tracker's clock is nothing like the camera's.
        val seen = play(0.4, Glue(), clock = 5_000_000_000_000L).drop(2)
        assertEquals(60 * frame, seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> b - a in 0..frame })
        // It stopped answering.
        val glue = Glue()
        glue.add(box(0f), 0)
        assertEquals(0L, glue.next(listOf(0, frame, 2 * frame), 0))
        assertEquals(9 * frame, glue.next((4..9).map { it * frame }, 0))
        assertEquals(10 * frame, glue.next((5..10).map { it * frame }, 9 * frame))
        assertEquals(3 * frame, Glue().next(listOf(2 * frame, 3 * frame), 2 * frame))
    }

    /** How far the frame is from where it belongs, in pixels of a 1080 wide screen: glued, and one picture late. */
    private fun off(move: (Int) -> Pair<Float, Float>): Pair<Double, Double> {
        val world = Pictures.World(4)
        val start = Box(0.3f, 0.3f, 0.7f, 0.6f)
        val r = Random(11)
        fun picture(i: Int): Img {
            val (x, y) = move(i)
            return world.view(450f + x, 450f + y, noise = 0f).also { for (k in it.y.indices) it.y[k] += 3 * r.nextGaussian().toFloat() }
        }
        val tracker = Tracker(picture(0), start)
        val glue = Glue()
        var glued = 0.0; var late = 0.0
        var before = start
        for (i in 1..60) {
            val (x, y) = move(i)
            val want = world.seen(start, 450f, 450f, 450f + x, 450f + y, 1f)
            tracker.track(picture(i))
            glue.add(tracker.box, i * frame)
            val now = glue.at(i * frame)!!.box
            glued += (now.cx - want.cx).let { it * it }.toDouble()
            late += (before.cx - want.cx).let { it * it }.toDouble()
            before = tracker.box
        }
        return sqrt(glued / 60) * 1080 to sqrt(late / 60) * 1080
    }

    @Test fun `the frame stays on the scene while the phone moves`() {
        val moves = mapOf<String, (Int) -> Pair<Float, Float>>(
            "a slow turn" to { i -> i * 1.2f to 0.4f * sin(i * 0.2f) },
            "a shaky hand" to { i -> 1.3f * sin(i * 0.37f) + 0.6f * sin(i * 1.1f) to 1.1f * sin(i * 0.29f + 1.5f) },
            "walking" to { i -> i * 0.8f + 2f * sin(i * 0.5f) to 2.5f * sin(i * 0.33f) },
        )
        for ((name, move) in moves) {
            val (glued, late) = off(move)
            assertTrue("$name: $glued pixels off", glued < 0.5)
            // What it was like before: the last answer drawn on the next picture.
            assertTrue("$name: only $late pixels off when late", late > 2.0)
        }
    }
}
