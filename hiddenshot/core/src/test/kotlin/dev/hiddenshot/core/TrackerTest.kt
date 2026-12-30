package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    private val start = Box(0.55f, 0.2f, 0.9f, 0.5f)

    private fun near(want: Box, got: Box, by: Float, what: String) {
        val off = maxOf(Math.abs(want.l - got.l), Math.abs(want.t - got.t), maxOf(Math.abs(want.r - got.r), Math.abs(want.b - got.b)))
        assertTrue("$what: want $want, got $got", off < by)
    }

    @Test fun `the frame stays on the scene while the camera follows it closer`() {
        for (seed in 1L..4L) {
            val world = Pictures.World(seed)
            val t = Tracker(world.view(450f, 450f), start)
            for (i in 1..60) {
                val cx = 450 + i * 0.9f; val cy = 450 - i * 0.8f; val z = 1 + i * 0.02f
                assertTrue("seed $seed lost at $i", t.track(world.view(cx, cy, z)))
                near(world.seen(start, 450f, 450f, cx, cy, z), t.box, 0.02f, "seed $seed step $i")
            }
        }
    }

    @Test fun `a shaky hand, a slight turn and changing light don't matter`() {
        val world = Pictures.World(9)
        val t = Tracker(world.view(450f, 450f), start)
        for (i in 1..40) {
            val cx = 450 + 12 * Math.sin(i * 1.3).toFloat(); val cy = 450 + 10 * Math.cos(i * 0.9).toFloat() - 10
            assertTrue(t.track(world.view(cx, cy, 1f, 0.05f * Math.sin(i * 0.4).toFloat(), 0.8f + 0.01f * i, i / 2f, 3f)))
        }
        assertTrue(t.track(world.view(450f, 450f)))
        near(start, t.box, 0.012f, "back where it started")
    }

    @Test fun `it keeps up with a quick swing`() {
        val world = Pictures.World(5)
        val t = Tracker(world.view(450f, 450f), start)
        for (i in 1..3) assertTrue("jump $i", t.track(world.view(450f + i * 38, 450f - i * 20)))
        near(world.seen(start, 450f, 450f, 564f, 390f, 1f), t.box, 0.015f, "after the swing")
    }

    @Test fun `it says so when the scene is gone, and finds it again`() {
        val world = Pictures.World(6)
        val t = Tracker(world.view(450f, 450f), start)
        assertTrue(t.track(world.view(452f, 450f)))
        repeat(5) { assertFalse(t.track(Pictures.World(77).view(300f + it * 9, 500f))) }
        assertFalse(t.holding)
        assertTrue("found again", t.track(world.view(470f, 440f)) || t.track(world.view(470f, 440f)))
        near(world.seen(start, 450f, 450f, 470f, 440f, 1f), t.box, 0.015f, "found again")
    }

    @Test fun `a sudden zoom is followed`() {
        val world = Pictures.World(8)
        val t = Tracker(world.view(450f, 450f), Box(0.35f, 0.35f, 0.65f, 0.65f))
        assertTrue(t.track(world.view(450f, 450f, 1.35f)))
        near(world.seen(Box(0.35f, 0.35f, 0.65f, 0.65f), 450f, 450f, 450f, 450f, 1.35f), t.box, 0.015f, "zoomed")
    }

    @Test fun `a big zoom is followed when it's told about it`() {
        for (seed in 1L..4L) for (k in listOf(1.9f, 0.5f)) {
            val world = Pictures.World(seed)
            val b = Box(0.4f, 0.4f, 0.6f, 0.6f)
            val t = Tracker(world.view(450f, 450f), b)
            assertTrue("seed $seed, $k", t.track(world.view(454f, 447f, k), k))
            near(world.seen(b, 450f, 450f, 454f, 447f, k), t.box, 0.02f, "seed $seed, $k")
        }
    }

    @Test fun `being told of a zoom that isn't there yet does no harm`() {
        for (seed in 1L..4L) {
            val world = Pictures.World(seed)
            val t = Tracker(world.view(450f, 450f), start)
            assertTrue(t.track(world.view(452f, 449f), 1.12f))
            near(world.seen(start, 450f, 450f, 452f, 449f, 1f), t.box, 0.015f, "too early")
            assertTrue(t.track(world.view(454f, 448f, 1.12f)))
            near(world.seen(start, 450f, 450f, 454f, 448f, 1.12f), t.box, 0.015f, "too late")
        }
    }

    @Test fun `a frame that lost the scene still grows with it`() {
        val t = Tracker(Pictures.World(6).view(450f, 450f), Box(0.4f, 0.4f, 0.6f, 0.6f))
        assertFalse(t.track(Pictures.World(77).view(300f, 500f), 1.5f))
        assertEquals(0.3f, t.box.w, 0.01f)
    }

    @Test fun `a blank wall gives nothing to hold on to`() = assertFalse(Tracker(Pictures.plain(), start).holding)

    @Test fun `aiming at another box keeps the scene`() {
        val world = Pictures.World(4)
        val t = Tracker(world.view(450f, 450f), start)
        for (i in 1..20) t.track(world.view(450f + i * 2, 450f))
        val other = Box(0.4f, 0.5f, 0.8f, 0.9f)
        t.aim(other)
        t.track(world.view(492f, 450f))
        near(world.seen(other, 450f, 450f, 492f, 450f, 1f), t.box, 0.015f, "other box")
        assertEquals(true, t.holding)
    }

    /** A plain room with a checkerboard television, and squares jumping about on it. */
    private fun television(world: Pictures.World, i: Int, dx: Float = 0f, blank: Boolean = false, scroll: Float = 0f): Img {
        val room = world.view(450f + dx, 450f, 1f, 0f, 0.12f, 120f, 0.8f)
        val r = java.util.Random(i.toLong())
        val jumps = List(5) { 132 + r.nextInt(70) to 95 + r.nextInt(55) }
        for (y in 90 until 175) for (x in 0 until 240) {
            // Nine samples per spot, for the soft edges a camera gives.
            var sum = 0f
            for (k in 0 until 9) {
                val sx = x + dx + (k % 3) / 3f; val sy = y + (k / 3) / 3f
                val top = 113 - (sx - 130) * 0.24f; val tall = 50 + (sx - 130) * 0.4f
                val u = (sx - 130) / 82f; val v = (sy - top) / tall
                sum += if (u < 0 || u >= 1 || v < 0 || v >= 1) room.y[y * 240 + x]
                else if (jumps.any { (jx, jy) -> sx.toInt() in jx..jx + 12 && y in jy..jy + 18 }) 70f
                else if (((u * u * 0.25f + u * 0.75f) * 16 + scroll).toInt() + (v * 11).toInt() and 1 == 0) 135f else 12f
            }
            room.y[y * 240 + x] = sum / 9 + r.nextGaussian().toFloat()
        }
        if (blank) for (k in room.y.indices) room.y[k] = 8f + r.nextInt(3)
        return room
    }

    @Test fun `a picture moving on a television doesn't drag the frame along`() {
        val tv = Box(0.6f, 0.34f, 0.8f, 0.5f)
        for (seed in 1L..3L) {
            val world = Pictures.World(seed)
            val t = Tracker(television(world, 0), tv)
            for (i in 1..50) {
                t.track(television(world, i, scroll = i * 0.2f))
                near(tv, t.box, 0.002f, "seed $seed picture $i")
            }
        }
    }

    @Test fun `a repeating pattern doesn't make the frame slip`() {
        val tv = Box(0.6f, 0.34f, 0.8f, 0.5f)
        for (seed in 1L..8L) {
            val world = Pictures.World(seed)
            val t = Tracker(television(world, 0), tv)
            for (i in 1..80) {
                // Every now and then the camera skips: a dark picture.
                t.track(television(world, i, blank = i % 20 in 0..(i / 20)))
                if (i % 20 > 6) near(tv, t.box, 0.02f, "seed $seed picture $i")
            }
            for (i in 1..20) t.track(television(world, 100 + i, i * 2f))
            near(Box(tv.l - 40f / 240, tv.t, tv.r - 40f / 240, tv.b), t.box, 0.02f, "seed $seed after turning")
        }
    }
}
