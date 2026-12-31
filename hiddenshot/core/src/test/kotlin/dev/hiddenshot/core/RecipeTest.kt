package dev.hiddenshot.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTest {
    private val ramp = IntArray(256) { (0xff shl 24) or it * 0x010101 }
    private val colours = IntArray(512) { i ->
        (0xff shl 24) or ((i shr 6 and 7) * 36 shl 16) or ((i shr 3 and 7) * 36 shl 8) or (i and 7) * 36
    }

    private fun apply(r: Recipe, px: IntArray, w: Int = px.size) = px.copyOf().also { Lut(r).develop(it, w, px.size / w, 0, px.size / w) }

    @Test fun `natural changes nothing`() {
        val out = apply(Recipe.ALL[0], colours, 32)
        for (i in out.indices) for (s in listOf(0, 8, 16)) assertEquals((colours[i] shr s and 255).toFloat(), (out[i] shr s and 255).toFloat(), 3f)
    }

    @Test fun `every recipe has its own name and its own look`() {
        assertEquals(Recipe.ALL.size, Recipe.ALL.map { it.id }.toSet().size)
        assertEquals(Recipe.ALL.size, Recipe.ALL.map { it.name }.toSet().size)
        assertEquals(Recipe.ALL.size, Recipe.ALL.map { Lut(it).strip.toList() }.toSet().size)
    }

    @Test fun `brighter stays brighter in every recipe`() {
        val o = FloatArray(3)
        for (r in Recipe.ALL) {
            var last = -1f
            for (i in 0..255) {
                r.develop(i / 255f, i / 255f, i / 255f, o)
                val l = 0.299f * o[0] + 0.587f * o[1] + 0.114f * o[2]
                assertTrue("${r.name} at $i: $last then $l", l >= last - 0.001f)
                last = l
            }
            assertTrue("${r.name} keeps its range", last > 0.8f)
        }
    }

    @Test fun `eight films come after the thirteen recipes`() {
        assertEquals(13, Recipe.ALL.indexOfFirst { it.film })
        assertEquals(
            listOf("Dark", "Drama", "Editorial", "Fresh", "Low Light", "Sepia", "Sky", "Warm"),
            Recipe.ALL.filter { it.film }.map { it.name },
        )
    }

    /** What the recipe makes of an even grey: red, green, blue. */
    private fun grey(name: String, v: Float = 0.5f) =
        FloatArray(3).also { o -> Recipe.ALL.first { it.name == name }.develop(v, v, v, o) }

    @Test fun `films lean the way their names say`() {
        val warm = grey("Warm"); assertTrue(warm[0] > warm[2] + 0.2f)
        val cool = grey("Low Light"); assertTrue(cool[2] > cool[0] && cool[1] < 0.5f)
        val brown = grey("Sepia"); assertTrue(brown[0] > brown[1] && brown[1] > brown[2])
        assertTrue(grey("Dark")[1] < 0.42f)
        val drama = grey("Drama", 0.08f); assertTrue("green shadows", drama[1] > drama[0] && drama[1] > drama[2])
    }

    @Test fun `black and white has no colour`() {
        for (p in apply(Recipe.ALL.first { it.id == "mono" }, colours, 32)) {
            assertEquals(p and 255, p shr 8 and 255)
            assertEquals(p and 255, p shr 16 and 255)
        }
    }

    @Test fun `developing in pieces gives the same photo`() {
        val r = Lut(Recipe.ALL.first { it.id == "sepia" })
        val whole = colours.copyOf().also { r.develop(it, 32, 16, 0, 16) }
        val top = colours.copyOfRange(0, 160).also { r.develop(it, 32, 16, 0, 5) }
        val rest = colours.copyOfRange(160, 512).also { r.develop(it, 32, 16, 5, 11) }
        assertArrayEquals(whole, top + rest)
    }

    @Test fun `grain averages out`() {
        var s = 0f
        for (y in 0 until 100) for (x in 0 until 100) s += Lut.noise(x, y)
        assertEquals(0f, s / 10000, 0.03f)
    }

    @Test fun `at no strength every look is the plain picture`() {
        for (r in Recipe.ALL) {
            val out = colours.copyOf().also { Lut(r).at(0f).develop(it, 32, 16, 0, 16) }
            for (i in out.indices) for (s in listOf(0, 8, 16)) assertEquals(r.name, (colours[i] shr s and 255).toFloat(), (out[i] shr s and 255).toFloat(), 1f)
        }
    }

    @Test fun `full strength is the look itself, and half of it lies halfway`() {
        val r = Recipe.ALL.first { it.id == "warm" }
        val full = Lut(r)
        assertArrayEquals(full.strip, full.at(1f).strip)
        val half = colours.copyOf().also { full.at(0.5f).develop(it, 32, 16, 0, 16) }
        val whole = apply(r, colours, 32)
        for (i in half.indices) for (s in listOf(0, 8, 16)) {
            val want = ((colours[i] shr s and 255) + (whole[i] shr s and 255)) / 2f
            assertEquals(want, (half[i] shr s and 255).toFloat(), 1.5f)
        }
    }

    @Test fun `dark corners get weaker too`() {
        val r = Recipe.ALL.first { it.id == "dark" }
        assertEquals(r.vignette, Lut(r).vignette, 0f)
        assertEquals(r.vignette * 0.4f, Lut(r).at(0.4f).vignette, 0.0001f)
    }

    @Test fun `dark corners follow the frame, so a cut photo looks like it did in the frame`() {
        val lut = Lut(Recipe.ALL.first { it.id == "dark" })
        val px = IntArray(80 * 60) { (0xff shl 24) or 0xb0a090 }
        val whole = px.copyOf().also { lut.develop(it, 80, 60, 0, 60, Box(0.25f, 0.5f, 0.75f, 1f)) }
        val cut = IntArray(40 * 30) { (0xff shl 24) or 0xb0a090 }.also { lut.develop(it, 40, 30, 0, 30) }
        for (y in 0 until 30) for (x in 0 until 40) assertEquals("$x,$y", cut[y * 40 + x], whole[(y + 30) * 80 + x + 20])
    }
}
