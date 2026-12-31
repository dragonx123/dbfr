package dev.hiddenshot.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Zooming in on a frame in a scene of a few plain blocks, where only some corners tell where it is. */
class HouseTest {
    /** Left, top, right and bottom in the picture of the whole scene, 0 to 1, and how light. Later ones are in front. */
    private val blocks = listOf(
        floatArrayOf(0f, 0f, 1f, 1f, 245f), floatArrayOf(0.35f, 0.35f, 1f, 0.385f, 232f), floatArrayOf(0.2f, 0.46f, 1f, 0.66f, 215f),
        floatArrayOf(0.3f, 0.385f, 1f, 0.6f, 215f), floatArrayOf(0f, 0.695f, 0.15f, 1f, 238f), floatArrayOf(0.15f, 0.66f, 0.3f, 0.81f, 140f),
        floatArrayOf(0.8f, 0.385f, 0.9f, 0.46f, 112f), floatArrayOf(0.3f, 0.46f, 1f, 0.615f, 126f), floatArrayOf(0.3f, 0.615f, 1f, 1f, 165f),
        floatArrayOf(0.4f, 0.73f, 0.55f, 0.81f, 20f), floatArrayOf(0.6f, 0.77f, 0.7f, 0.92f, 98f), floatArrayOf(0.7f, 0.73f, 0.75f, 0.92f, 120f),
        floatArrayOf(0.8f, 0.73f, 0.9f, 0.81f, 20f))

    private fun view(zoom: Float, dx: Float, dy: Float, seed: Long): Img {
        val w = 240; val h = 320
        val r = Random(seed)
        val y = FloatArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            var sum = 0f
            for (k in 0..3) {
                val u = ((i + 0.25f + (k and 1) * 0.5f) / w - 0.5f) / zoom + 0.5f + dx
                val v = ((j + 0.25f + (k shr 1) * 0.5f) / h - 0.5f) / zoom + 0.5f + dy
                sum += blocks.last { u >= it[0] && u < it[2] && v >= it[1] && v < it[3] || it === blocks[0] }[4]
            }
            y[j * w + i] = (sum / 4 + r.nextGaussian().toFloat() * 1.5f).coerceIn(0f, 255f)
        }
        return Img(w, h, y, FloatArray(w * h), FloatArray(w * h))
    }

    private fun seen(b: Box, zoom: Float, dx: Float, dy: Float): Box {
        fun u(x: Float) = (x - 0.5f - dx) * zoom + 0.5f
        fun v(y: Float) = (y - 0.5f - dy) * zoom + 0.5f
        return Box(u(b.l), v(b.t), u(b.r), v(b.b))
    }

    private val b = Box(0.4f, 0.37f, 0.63f, 0.59f)

    /**
     * Zooms from 1.4 to 3, each picture [step] times as far as the one before, with a hand that shakes. What the camera says
     * about its zoom comes [late] pictures too early. Gives how often it was lost, and how far off a side of the frame was.
     */
    private fun zoom(step: Float, late: Int, shake: Float): Pair<Int, Float> {
        val zooms = ArrayList<Float>()
        repeat(6) { zooms.add(1.4f) }
        while (zooms.last() < 3f) zooms.add(minOf(3f, zooms.last() * step))
        repeat(15) { zooms.add(3f) }
        fun dx(i: Int) = shake * sin(i * 0.9f)
        fun dy(i: Int) = shake * sin(i * 0.63f + 1)
        fun told(k: Int) = zooms[(k + late).coerceAtMost(zooms.size - 1)]
        val t = Tracker(view(1.4f, dx(0), dy(0), 0), seen(b, 1.4f, dx(0), dy(0)))
        var lost = 0; var worst = 0f
        for (i in 1 until zooms.size) {
            if (!t.track(view(zooms[i], dx(i), dy(i), i.toLong()), told(i) / told(i - 1))) lost++
            worst = maxOf(worst, off(seen(b, zooms[i], dx(i), dy(i)), t.box))
        }
        return lost to worst
    }

    private fun off(s: Box, t: Box) = maxOf(maxOf(abs(s.l - t.l), abs(s.r - t.r)), maxOf(abs(s.t - t.t), abs(s.b - t.b)))

    @Test fun `zooming in on something plain keeps the frame on it`() {
        for ((step, late) in listOf(1.02f to 1, 1.08f to 0, 1.16f to 1, 1.16f to 3)) {
            val (lost, off) = zoom(step, late, 0.002f)
            assertTrue("steps of $step, $late late: lost $lost times, $off off", lost == 0 && off < 0.03f)
        }
    }

    @Test fun `a hand that shakes doesn't lose it either`() {
        for ((step, late) in listOf(1.04f to 1, 1.16f to 3)) {
            val (lost, off) = zoom(step, late, 0.012f)
            assertTrue("steps of $step, $late late: lost $lost times, $off off", lost == 0 && off < 0.07f)
        }
    }

    /** Each block of the picture has the colour of the scene at one spot, so some edges hop when the hand shakes, and others stay. */
    private fun blocky(i: Img, size: Int, seed: Long): Img {
        val r = Random(seed)
        fun middle(k: Int, most: Int) = (k / size * size + size / 2).coerceAtMost(most - 1)
        return Img(i.w, i.h, FloatArray(i.y.size) { i.y[middle(it / i.w, i.h) * i.w + middle(it % i.w, i.w)] + r.nextGaussian().toFloat() * 1.5f }, i.cb, i.cr)
    }

    @Test fun `edges that hop about don't make the frame slip`() {
        for ((shake, size) in listOf(0.015f to 12, 0.015f to 17, 0.03f to 17)) for (seed in 1L..2L) {
            val b = Box(0.39f, 0.4f, 0.98f, 0.72f)
            val r = Random(seed)
            var dx = 0f; var dy = 0f
            val t = Tracker(blocky(view(1.4f, 0f, 0f, 0), size, 0), seen(b, 1.4f, 0f, 0f))
            for (i in 1..120) {
                dx = dx * 0.8f + (r.nextFloat() - 0.5f) * shake; dy = dy * 0.8f + (r.nextFloat() - 0.5f) * shake
                assertTrue("shake $shake, blocks of $size, seed $seed: lost at $i", t.track(blocky(view(1.4f, dx, dy, 0), size, i.toLong())))
                val off = off(seen(b, 1.4f, dx, dy), t.box)
                assertTrue("shake $shake, blocks of $size, seed $seed: $off off at $i", off < 0.075f)
            }
        }
    }

    @Test fun `zooming in and back out ends where it began`() {
        val bad = ArrayList<String>()
        for (size in listOf(1, 12, 17)) for (seed in 1L..3L) {
            val r = Random(seed)
            val zooms = List(4) { 1.4f } + List(16) { 1.4f * 1.05f.pow(it + 1) } + List(30) { 3f } + List(16) { 3f / 1.05f.pow(it + 1) } + List(8) { 1.4f }
            var dx = 0f; var dy = 0f
            val t = Tracker(blocky(view(1.4f, 0f, 0f, 0), size, 0), seen(b, 1.4f, 0f, 0f))
            var lost = 0
            for (i in 1 until zooms.size) {
                dx = dx * 0.8f + (r.nextFloat() - 0.5f) * 0.01f; dy = dy * 0.8f + (r.nextFloat() - 0.5f) * 0.01f
                if (!t.track(blocky(view(zooms[i], dx, dy, 0), size, i.toLong()), zooms[i] / zooms[i - 1])) lost++
            }
            val off = off(seen(b, 1.4f, dx, dy), t.box)
            // One of the largest blocks is 0.07 wide.
            if (off > 0.05f || lost > 6) bad += "blocks of $size, seed $seed: $off off, lost $lost times, ${t.box.w} wide instead of ${b.w * 1.4f}"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `another plain scene isn't taken for this one`() {
        val t = Tracker(view(3f, 0f, 0f, 1), seen(b, 3f, 0f, 0f))
        // The windows and the door, and then nothing but sky.
        repeat(3) { assertFalse("the door", t.track(view(3f, 0.15f, 0.33f, 2L + it))) }
        repeat(3) { assertFalse("the sky", t.track(view(3f, -0.3f, -0.33f, 5L + it))) }
    }
}
