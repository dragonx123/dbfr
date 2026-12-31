package dev.hiddenshot.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class EditTest {
    private fun of(e: Edit, r: Float, g: Float = r, b: Float = r) = FloatArray(3).also { e.develop(r, g, b, it) }

    @Test fun `no edits change nothing`() {
        val table = Lut(Recipe.ALL.first { it.id == "drama" })
        assertArrayEquals(table.strip, table.with(Edit.NONE).strip)
        for (v in listOf(0f, 0.3f, 0.95f, 1f)) assertEquals(v, of(Edit.NONE, v)[0], 0f)
    }

    @Test fun `every tool does what its name says, both ways`() {
        assertTrue(of(Edit(light = 60), 0.4f)[1] > 0.5f); assertTrue(of(Edit(light = -60), 0.4f)[1] < 0.33f)
        fun spread(e: Edit) = of(e, 0.75f)[1] - of(e, 0.25f)[1]
        assertTrue(spread(Edit(contrast = 80)) > 0.55f); assertTrue(spread(Edit(contrast = -80)) < 0.42f)
        val warm = of(Edit(warmth = 80), 0.5f); assertTrue(warm[0] > warm[2] + 0.1f)
        val cool = of(Edit(warmth = -80), 0.5f); assertTrue(cool[2] > cool[0] + 0.1f)
        val dull = of(Edit(colour = -100), 0.7f, 0.4f, 0.2f); assertTrue(abs(dull[0] - dull[2]) < 0.01f)
        val rich = of(Edit(colour = 80), 0.6f, 0.45f, 0.4f); assertTrue(rich[0] - rich[2] > 0.27f)
        assertTrue(of(Edit(shadows = 80), 0.15f)[1] > 0.2f); assertTrue(of(Edit(shadows = -80), 0.15f)[1] < 0.11f)
        assertEquals("shadows leave the light parts alone", 0.9f, of(Edit(shadows = 100), 0.9f)[1], 0.01f)
        assertEquals("black stays black", 0f, of(Edit(shadows = 100), 0f)[1], 0.001f)
    }

    @Test fun `brighter stays brighter with every tool at its end`() {
        for (l in listOf(-100, 0, 100)) for (c in listOf(-100, 0, 100)) for (w in listOf(-100, 0, 100)) for (s in listOf(-100, 0, 100)) {
            var last = -1f
            for (i in 0..100) {
                val o = of(Edit(l, c, w, 0, s), i / 100f)
                val y = 0.299f * o[0] + 0.587f * o[1] + 0.114f * o[2]
                assertTrue("light $l contrast $c warmth $w shadows $s at $i: $last then $y", y >= last - 0.001f)
                last = y
            }
        }
    }

    @Test fun `edits go on top of the film`() {
        val film = Lut(Recipe.ALL.first { it.id == "vintage" })
        val px = IntArray(64) { (0xff shl 24) or (it * 4 * 0x010101) }
        val a = px.copyOf().also { film.with(Edit(colour = -100)).develop(it, 8, 8, 0, 8) }
        for (p in a) assertTrue(abs((p shr 16 and 255) - (p and 255)) <= 3)
        assertEquals(film.vignette + 0.5f, film.with(Edit(corners = 100)).vignette, 0.001f)
    }

    @Test fun `a tilted picture fills its shape and no more`() {
        assertEquals(1f, Level.zoom(300f, 400f, 0f), 0f)
        for ((w, h) in listOf(300f to 400f, 400f to 300f, 1000f to 200f, 500f to 500f)) for (d in listOf(-15f, -4f, 7f, 15f)) {
            val z = Level.zoom(w, h, d)
            val c = cos(Math.toRadians(d.toDouble())).toFloat(); val s = sin(Math.toRadians(d.toDouble())).toFloat()
            // The corners of the shape, turned back into the picture, in parts of half its size.
            var far = 0f
            for (x in listOf(-w, w)) for (y in listOf(-h, h)) far = max(far, max(abs(x * c + y * s) / w, abs(-x * s + y * c) / h) / z)
            assertEquals("$w x $h at $d", 1f, far, 0.001f)
        }
    }
}
