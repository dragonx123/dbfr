package dev.hiddenshot.core

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class ImgTest {
    private fun tiny(vararg v: Int, w: Int, h: Int) =
        Img(w, h, FloatArray(v.size) { v[it].toFloat() }, FloatArray(v.size), FloatArray(v.size))

    @Test fun `a quarter turn clockwise puts the left column on top`() {
        val t = tiny(1, 2, 3, 4, 5, 6, w = 3, h = 2).turned(1)
        assertEquals(2, t.w)
        assertEquals(listOf(4f, 1f, 5f, 2f, 6f, 3f), t.y.toList())
    }

    @Test fun `turning the picture and the box keeps the same spot inside`() {
        val img = Pictures.ball(0.2f, 0.7f, 0.05f)
        val box = Box(0.1f, 0.62f, 0.3f, 0.78f)
        for (q in 0..3) {
            val t = img.turned(q); val b = box.turned(q)
            val red = t.cr[(b.cy * t.h).toInt() * t.w + (b.cx * t.w).toInt()]
            assertEquals("turned $q", true, red > 50)
            val back = b.turned(-q)
            assertEquals(box.l, back.l, 1e-5f); assertEquals(box.b, back.b, 1e-5f)
        }
    }

    @Test fun `camera frames with padded rows and mixed colour planes are read correctly`() {
        // 4x2 picture, rows padded to 6 bytes, colour as VUVU.
        val y = ByteBuffer.wrap(byteArrayOf(10, 10, 100, 100, 0, 0, 10, 10, 100, 100, 0, 0))
        val vu = byteArrayOf(-28, 100, -128, -128, 0, 0)
        val v = ByteBuffer.wrap(vu)
        val u = ByteBuffer.wrap(vu, 1, 5).slice()
        val img = Img.fromYuv(y, 6, u, v, 6, 2, 4, 2, 0)
        assertEquals(listOf(10f, 100f), img.y.toList())
        assertEquals(listOf(100f, 0f), img.cr.toList())
        assertEquals(listOf(-28f, 0f), img.cb.toList())
        assertEquals(1, Img.fromYuv(y, 6, u, v, 6, 2, 4, 2, 1).w)
    }

    @Test fun `colours survive the trip there and back`() {
        val px = intArrayOf(0xff3366cc.toInt(), 0xffee8811.toInt())
        val back = Img.fromArgb(px, 2, 1).toArgb()
        for (i in px.indices) for (s in listOf(0, 8, 16))
            assertEquals((px[i] shr s and 255).toFloat(), (back[i] shr s and 255).toFloat(), 2f)
    }

    @Test fun `how near a frame comes to a corner of the picture`() {
        // On a picture of 300 x 400: right in the corner, a bit off it, along one side only, and in the middle.
        assertEquals(0f, Box(0f, 0f, 0.5f, 0.5f).toCorner(300f, 400f), 0.01f)
        assertEquals(3f + 8f, Box(0.4f, 0.4f, 0.99f, 0.98f).toCorner(300f, 400f), 0.01f)
        assertEquals(100f, Box(0f, 0.25f, 1f, 0.75f).toCorner(300f, 400f), 0.01f)
        assertEquals(75f + 100f, Box(0.25f, 0.25f, 0.75f, 0.75f).toCorner(300f, 400f), 0.01f)
        // Half outside the picture: its corner is as far from the picture's as it is.
        assertEquals(30f, Box(-0.1f, 0f, 0.5f, 0.5f).toCorner(300f, 400f), 0.01f)
    }

    @Test fun `a part of a picture`() {
        val img = Img(4, 2, FloatArray(8) { it.toFloat() }, FloatArray(8), FloatArray(8))
        val part = img.cut(Box(0.5f, 0f, 1.4f, 1f))
        assertEquals(2, part.w)
        assertEquals(2, part.h)
        assertEquals(listOf(2f, 3f, 6f, 7f), part.y.toList())
        assertEquals("never empty", 1, img.cut(Box(1.2f, 0f, 1.4f, 1f)).w)
    }

    @Test fun `as in a mirror`() {
        val img = Img(3, 2, FloatArray(6) { it.toFloat() }, FloatArray(6) { 1f + it }, FloatArray(6))
        val m = img.mirrored()
        assertEquals(listOf(2f, 1f, 0f, 5f, 4f, 3f), m.y.toList())
        assertEquals(listOf(3f, 2f, 1f, 6f, 5f, 4f), m.cb.toList())
        val b = Box(0.1f, 0.2f, 0.4f, 0.9f).mirrored()
        assertEquals(0.6f, b.l, 0.0001f)
        assertEquals(0.9f, b.r, 0.0001f)
        assertEquals(0.2f, b.t, 0f)
        assertEquals(0.9f, b.b, 0f)
    }
}
