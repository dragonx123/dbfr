package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer

class SpotterTest {
    private val img = Pictures.of(400, 300) { x, _ -> if (x < 200) 0xff0000 else 0x0000ff }
    private fun nothing() = FloatBuffer.allocate(Spotter.count * Spotter.KINDS) to FloatBuffer.allocate(Spotter.count * 4)

    @Test fun `the picture goes in at the top left, in red, green and blue`() {
        val a = Spotter.input(img)
        fun at(x: Int, y: Int) = (0..2).map { a[(y * Spotter.SIDE + x) * 3 + it].toInt() and 255 }
        assertEquals(Spotter.SIDE * Spotter.SIDE * 3, a.size)
        for ((got, want) in at(20, 20).zip(listOf(255, 0, 0)) + at(440, 330).zip(listOf(0, 0, 255))) assertEquals(want.toFloat(), got.toFloat(), 3f)
        assertEquals(listOf(127, 127, 127), at(20, 340))
    }

    @Test fun `it reads a thing's name and place, once`() {
        val (sure, off) = nothing()
        // The first level has 56 by 56 spots with 9 shapes each, 8 pixels apart. The first shape is a square of 32.
        for ((i, v) in listOf(9 * (56 * 20 + 28) to 0.9f, 9 * (56 * 20 + 29) to 0.7f)) sure.put(i * Spotter.KINDS + 46, v)
        val got = Spotter.read(img, sure, off)
        assertEquals("$got", 1, got.size)
        assertEquals("cup", got[0].name)
        assertEquals(0.9f, got[0].sure, 0f)
        assertTrue("$got", got[0].box.iou(Box(212f / 448, 148f / 336, 244f / 448, 180f / 336)) > 0.99f)
    }

    @Test fun `it leaves out what it isn't sure of, and kinds without a name`() {
        val (sure, off) = nothing()
        sure.put(9000 * Spotter.KINDS + 46, 0.2f)
        sure.put(9900 * Spotter.KINDS + 11, 0.9f)
        assertEquals(emptyList<Seen>(), Spotter.read(img, sure, off))
    }
}
