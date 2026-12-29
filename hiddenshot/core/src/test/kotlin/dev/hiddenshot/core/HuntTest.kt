package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuntTest {
    private val world = Pictures.World(2)

    @Test fun `find, follow, then cut the same place out of the photo`() {
        val hunt = Hunt()
        val first = hunt.find(world.view(450f, 450f), 0)!!.box
        for (i in 1..15) hunt.follow(world.view(450f + i, 450f), i * 33L)
        // The photo comes a moment later, from a slightly different spot and brighter.
        val box = hunt.cutter()!!.cut(world.view(471f, 447f, 1f, 0f, 1.15f, 5f), 16 * 33L)
        val want = world.seen(first, 450f, 450f, 471f, 447f, 1f).clipped()
        assertTrue("want $want, got $box", want.iou(box) > 0.95f)
    }

    @Test fun `the photo keeps its frame when another idea is picked before it arrives`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        val first = hunt.find(img, 0)!!.box
        for (i in 1..3) hunt.follow(img, i * 33L)
        val cutter = hunt.cutter()!!
        hunt.another(img, 0)
        hunt.follow(img, 133L)
        assertTrue(first.iou(cutter.cut(img, 120L)) > 0.97f)
        hunt.stop()
        assertTrue(first.iou(cutter.cut(img, 120L)) > 0.97f)
    }

    @Test fun `another idea is a different frame, again and again`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        var last = hunt.find(img, 0)!!.box
        repeat(20) {
            val next = hunt.another(img, 0)
            assertNotNull("ran out after $it", next)
            assertTrue("same frame twice", next!!.box.iou(last) < 0.7f)
            last = next.box
        }
    }

    @Test fun `sideways, the frame lands on the same spot on the screen`() {
        val img = Pictures.ball(0.3f, 0.6f, 0.07f)
        for (turn in 0..3) {
            val b = Hunt().find(img, turn)!!.box
            assertTrue("turn $turn: $b", b.l < 0.24f && b.r > 0.36f && b.t < 0.55f && b.b > 0.65f)
        }
    }

    @Test fun `a blank wall finds nothing`() {
        val hunt = Hunt()
        assertNull(hunt.find(Pictures.plain(), 0))
        assertNull(hunt.aim)
        assertNull(hunt.follow(Pictures.plain(), 1))
        assertNull(hunt.cutter())
    }

    @Test fun `the guide points towards the frame`() {
        assertEquals("Turn right", Guide.say(Box(0.6f, 0.4f, 0.9f, 0.6f), true))
        assertEquals("Tilt up", Guide.say(Box(0.4f, 0f, 0.6f, 0.2f), true))
        assertEquals("Step closer, or shoot now", Guide.say(Box(0.35f, 0.35f, 0.65f, 0.65f), true))
        assertEquals("That's it. Shoot", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), true))
        assertEquals("Lost it. Point back at the shot", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), false))
    }
}
