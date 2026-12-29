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
}
