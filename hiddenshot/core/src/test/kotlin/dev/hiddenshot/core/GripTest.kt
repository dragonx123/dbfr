package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GripTest {
    private val box = Box(0.2f, 0.3f, 0.8f, 0.7f)
    private fun on(x: Float, y: Float, b: Box = box) = Grip.on(b, x, y, 0.07f, 0.05f)
    private fun same(want: Box, got: Box) {
        assertEquals("left of $got", want.l, got.l, 0.001f); assertEquals("top of $got", want.t, got.t, 0.001f)
        assertEquals("right of $got", want.r, got.r, 0.001f); assertEquals("bottom of $got", want.b, got.b, 0.001f)
    }

    @Test fun `corners, sides and the middle`() {
        same(Box(0.1f, 0.35f, 0.8f, 0.7f), on(0.21f, 0.29f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.2f, 0.35f, 0.7f, 0.7f), on(0.81f, 0.31f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.1f, 0.3f, 0.8f, 0.75f), on(0.17f, 0.72f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.2f, 0.3f, 0.7f, 0.75f), on(0.79f, 0.68f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.1f, 0.3f, 0.8f, 0.7f), on(0.2f, 0.5f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.2f, 0.3f, 0.7f, 0.7f), on(0.82f, 0.5f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.2f, 0.35f, 0.8f, 0.7f), on(0.5f, 0.28f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.2f, 0.3f, 0.8f, 0.75f), on(0.5f, 0.72f)!!.drag(box, -0.1f, 0.05f))
        same(Box(0.1f, 0.35f, 0.7f, 0.75f), on(0.5f, 0.5f)!!.drag(box, -0.1f, 0.05f))
    }

    @Test fun `outside the frame there's nothing to hold`() {
        assertNull(on(0.05f, 0.5f)); assertNull(on(0.5f, 0.9f)); assertNull(on(0.9f, 0.2f))
    }

    @Test fun `a small frame can still be moved by its middle`() {
        val small = Box(0.4f, 0.4f, 0.52f, 0.5f)
        same(Box(0.5f, 0.5f, 0.62f, 0.6f), on(0.46f, 0.45f, small)!!.drag(small, 0.1f, 0.1f))
    }

    @Test fun `moved against the edge it stops there and keeps its size`() {
        same(Box(0.4f, 0.6f, 1f, 1f), on(0.5f, 0.5f)!!.drag(box, 0.9f, 0.9f))
        same(Box(0f, 0f, 0.6f, 0.4f), on(0.5f, 0.5f)!!.drag(box, -0.9f, -0.9f))
    }

    @Test fun `resized it stays inside, and big enough`() {
        same(Box(0f, 0f, 0.8f, 0.7f), on(0.2f, 0.3f)!!.drag(box, -0.9f, -0.9f))
        same(Box(0.6f, 0.5f, 0.8f, 0.7f), on(0.2f, 0.3f)!!.drag(box, 0.9f, 0.9f))
        same(Box(0.2f, 0.3f, 0.4f, 0.5f), on(0.8f, 0.7f)!!.drag(box, -0.9f, -0.9f))
    }

    @Test fun `an idea that's smaller than that may stay so, but not shrink`() {
        val small = Box(0.4f, 0.4f, 0.55f, 0.5f)
        same(small, on(0.55f, 0.5f, small)!!.drag(small, -0.1f, -0.1f))
    }

    @Test fun `a frame that reaches outside comes in`() {
        val off = Box(0.7f, -0.1f, 1.2f, 0.4f)
        for (g in listOf(on(0.7f, 0.2f, off), on(0.85f, 0.2f, off), on(0.85f, 0.4f, off))) {
            val b = g!!.drag(off, 0.02f, 0.02f)
            assertTrue("$b", b.l >= 0f && b.t >= 0f && b.r <= 1f && b.b <= 1f && b.w >= 0.199f && b.h >= 0.199f)
        }
        val gone = Box(0.95f, 0.2f, 1.5f, 0.8f)
        val b = on(0.97f, 0.5f, gone)!!.drag(gone, 0f, 0f)
        assertTrue("$b", b.r <= 1f && b.w >= 0.199f)
    }
}
