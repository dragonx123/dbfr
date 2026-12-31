package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotTest {
    private val world = Pictures.World(2)
    private fun ms(t: Int) = t * 1_000_000L

    private fun near(want: Box, got: Box) {
        for ((a, b) in listOf(want.l to got.l, want.t to got.t, want.r to got.r, want.b to got.b)) assertEquals("want $want, got $got", a, b, 0.001f)
    }

    @Test fun `it stays while the phone does, also in a hand that shakes or in other light`() {
        val spot = Spot(world.view(450f, 450f), 0.5f, 0.5f)
        for (i in 1..60) assertTrue(spot.stays(world.view(450f + i % 3, 450f), ms(i * 33), false))
        for (i in 61..120) assertTrue(spot.stays(world.view(450f, 450f, 1f, 0f, 1.3f, 12f), ms(i * 33), false))
    }

    @Test fun `it ends when the phone points somewhere else, but not for something that passes by`() {
        val spot = Spot(world.view(450f, 450f), 0.5f, 0.5f)
        for (i in 1..10) assertTrue(spot.stays(world.view(700f, 250f), ms(i * 33), false))
        for (i in 11..20) assertTrue(spot.stays(world.view(450f, 450f), ms(i * 33), false))
        val left = (21..60).map { spot.stays(world.view(700f, 250f), ms(i(it)), false) }
        assertTrue(left.first())
        assertFalse(left.last())
    }

    private fun i(n: Int) = n * 33

    @Test fun `with a frame that holds, the phone may move`() {
        val spot = Spot(world.view(450f, 450f), 0.5f, 0.5f)
        for (i in 1..60) assertTrue(spot.stays(world.view(450f + 4 * i, 450f), ms(i * 33), true))
        // And from there it goes on without one.
        for (i in 61..90) assertTrue(spot.stays(world.view(690f, 450f), ms(i * 33), false))
    }

    @Test fun `it goes along with the scene, not for every bit, and never off the picture`() {
        val spot = Spot(world.view(450f, 450f), 0.5f, 0.5f)
        assertFalse(spot.follow(Box(0.42f, 0.4f, 0.62f, 0.6f)))
        assertEquals(0.5f, spot.x, 0f)
        assertTrue(spot.follow(Box(0.6f, 0.4f, 0.8f, 0.6f)))
        assertEquals(0.7f, spot.x, 0.001f)
        assertTrue(spot.follow(Box(1.2f, 0.4f, 1.4f, 0.6f)))
        assertEquals(1f, spot.x, 0f)
    }

    @Test fun `zooming keeps it, further from the middle`() {
        val spot = Spot(world.view(450f, 450f), 0.6f, 0.3f)
        for (i in 1..60) assertTrue(spot.stays(world.view(450f, 450f, 1f + i / 60f), ms(i * 33), false, 1.02f))
        val by = Math.pow(1.02, 60.0).toFloat()
        assertEquals(0.5f + 0.1f * by, spot.x, 0.01f)
        assertEquals("no further than the edge", 0f, spot.y, 0f)
        for (i in 61..90) assertTrue(spot.stays(world.view(450f, 450f, 2f), ms(i * 33), false))
    }

    @Test fun `a place on the screen is somewhere else on the sensor`() {
        // The sensor lies on its side: the top of the screen is its left.
        near(Box(0f, 0.42f, 0.08f, 0.58f), Spot.onSensor(0.5f, 0f, 90, false, 1f))
        // The screen's left is the sensor's bottom.
        near(Box(0.42f, 0.92f, 0.58f, 1f), Spot.onSensor(0f, 0.5f, 90, false, 1f))
        // A front camera, the other way around, and shown as in a mirror.
        near(Box(0.92f, 0.42f, 1f, 0.58f), Spot.onSensor(0.5f, 0f, 270, true, 1f))
        near(Box(0.42f, 0.92f, 0.58f, 1f), Spot.onSensor(0f, 0.5f, 270, true, 1f))
        // Zoomed in, the screen shows only the middle.
        near(Box(0.25f, 0.46f, 0.29f, 0.54f), Spot.onSensor(0.5f, 0f, 90, false, 2f))
    }
}
