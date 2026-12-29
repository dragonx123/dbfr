package dev.hiddenshot.core

import java.util.Random
import kotlin.math.hypot
import kotlin.math.sin

/** Made-up pictures for the tests. */
object Pictures {
    fun of(w: Int, h: Int, rgb: (Int, Int) -> Int) =
        Img.fromArgb(IntArray(w * h) { rgb(it % w, it / w) or (0xff shl 24) }, w, h)

    fun grey(v: Int) = v.coerceIn(0, 255) * 0x010101

    fun plain(w: Int = 240, h: Int = 320, seed: Long = 1): Img {
        val r = Random(seed)
        return of(w, h) { _, _ -> grey(130 + r.nextInt(7) - 3) }
    }

    /** A red ball on a grey wall. Centre and size are fractions of the width and height. */
    fun ball(cx: Float, cy: Float, radius: Float, w: Int = 240, h: Int = 320): Img {
        val r = Random(3)
        return of(w, h) { x, y ->
            if (hypot(x - cx * w, y - cy * h) < radius * w) 0xc82828 else grey(140 + r.nextInt(7) - 3)
        }
    }

    /** Brightness that changes in small clumps, like leaves. The same place always gives the same value. */
    private fun leaf(x: Int, y: Int, clump: Int = 5) = Random((x / clump) * 7919L + (y / clump) * 104729L).let { it.nextInt(); it.nextInt(90) }

    fun loneTree(): Img = of(320, 240) { x, y ->
        val crown = hypot((x - 208f) / 42, (y - 90f) / 38) < 1
        when {
            crown -> { val v = leaf(x, y) / 2; (30 + v / 2 shl 16) or (60 + v shl 8) or 30 }
            x in 204..212 && y in 90..190 -> 0x3a2a20
            y > 185 -> 0x5c8a3a + leaf(x, y, 2) / 6 * 0x010101
            else -> 0xc4d4e0
        }
    }

    fun bigFlower(): Img = of(240, 400) { x, y ->
        val v = leaf(x, y)
        if (hypot((x - 120f) / 88, (y - 184f) / 92) < 1) 0xd83c8c + v / 6 * 0x010101 else (30 + v / 3 shl 16) or (45 + v / 2 shl 8) or 30
    }

    fun wood(trunks: Boolean, lawnFrom: Float = 1f): Img = of(240, 400) { x, y ->
        val v = leaf(x, y)
        val trunk = trunks && floatArrayOf(0.2f, 0.36f, 0.55f, 0.72f, 0.88f).any { kotlin.math.abs(x - it * 240) < 6 }
        when {
            y > lawnFrom * 400 -> grey(120 + leaf(x, y, 1) / 2)
            trunk -> grey(150 + v / 8)
            else -> (20 + v / 2 shl 16) or (30 + v / 2 + 10 shl 8) or 20
        }
    }

    /** Something brown on a white wall, between a dark ceiling and dark panels. */
    fun headOnWall(): Img = of(300, 400) { x, y ->
        when {
            hypot((x - 165f) / 38, (y - 166f) / 56) < 1 -> 0x4a3018 + leaf(x, y) / 5 * 0x010101
            y < 90 -> 0x4a3a28 + leaf(x, y, 3) / 12 * 0x010101
            y < 240 -> 0xd8d4c4
            else -> 0x5a3020 + leaf(x, y, 3) / 12 * 0x010101
        }
    }

    /** Sky, a hill and a lake along the top, and below them rough grass with one dark bush in it. */
    fun lake(): Img = of(400, 300) { x, y ->
        when {
            y < 36 + 18 * sin(x / 60f) -> 0x9cc4ee
            y < 58 -> 0x4a5a48 + leaf(x, y) / 10 * 0x010101
            y < 90 -> 0x3a6a9a
            hypot((x - 290f) / 60, (y - 235f) / 45) < 1 -> 0x385020 + leaf(x, y, 3) / 3 * 0x010101
            else -> 0x6a7030 + leaf(x, y, 2) / 3 * 0x010101
        }
    }

    /** A white plate with brown, green and orange food, on a wooden table. */
    fun plate(): Img = of(400, 300) { x, y ->
        val r = hypot((x - 250f) / 70, (y - 175f) / 70)
        when {
            r < 0.6f && x < 240 -> 0x7a4420 + leaf(x, y) / 6 * 0x010101
            r < 0.6f && y < 170 -> 0x3f8a30 + leaf(x, y) / 6 * 0x010101
            r < 0.6f -> 0xe08a28
            r < 1 -> 0xf0efea
            else -> 0x6a5040 + leaf(x / 6, y, 3) / 12 * 0x010101
        }
    }

    /** A bowl of colourful food that nearly fills the view. */
    fun bowl(): Img = of(400, 300) { x, y ->
        val r = hypot((x - 200f) / 165, (y - 150f) / 125)
        val piece = Random((x / 26) * 31L + (y / 22) * 977L).let { it.nextInt(); it.nextInt(4) }
        when {
            r < 0.85f -> intArrayOf(0xb04020, 0x4a8a30, 0xd89830, 0x7a4420)[piece] + leaf(x, y, 2) / 3 * 0x010101
            r < 1 -> 0xf0efea
            else -> 0x5a4438 + leaf(x / 6, y, 3) / 12 * 0x010101
        }
    }

    /** The white far side of a plate along the top, and brown and orange food below it. */
    fun plateOnTop(): Img = of(400, 300) { x, y ->
        if (y < 75 + 18 * sin(x / 60f)) 0xf0ebe0 else (if (leaf(x, y, 24) > 45) 0xb86a30 else 0x8a4a28) + leaf(x, y, 2) / 4 * 0x010101
    }

    /** The same colourful bits on both sides, sharp on the left and far out of focus on the right. */
    fun halfBlurred(): Img {
        fun bit(x: Int, y: Int) = intArrayOf(40, 210, 90, 160)[Random((x / 9) * 31L + (y / 9) * 977L).let { it.nextInt(); it.nextInt(4) }]
        return of(400, 300) { x, y ->
            if (x < 200) grey(bit(x, y)) else {
                var sum = 0; var n = 0
                for (j in -12..12 step 3) for (i in -12..12 step 3) { sum += bit(x + i + 20, y + j + 20); n++ }
                grey(sum / n)
            }
        }
    }

    /** Almost black at the top with one small lamp, and a lit table with two pale chairs below. */
    fun dimRoom(): Img = of(300, 400) { x, y ->
        when {
            hypot(x - 220f, y - 60f) < 5 -> 0x908060
            y < 230 -> 0x0c0c0e
            x in 60..110 && y in 270..350 || x in 180..230 && y in 270..350 -> 0xb8b0a8
            y in 255..275 -> 0x806858
            else -> 0x30282a + leaf(x, y, 3) / 14 * 0x010101
        }
    }

    fun treeline(): Img = of(320, 240) { x, y ->
        val top = 120 - 22 * kotlin.math.sin(x / 17f) - 12 * kotlin.math.sin(x / 7f)
        if (y < top) 0x9cc4ee else { val v = leaf(x, y) / 2; (20 + v shl 16) or (35 + v shl 8) or 20 }
    }

    /** A big blurred-noise scene, viewed through a camera that can move, zoom and turn. */
    class World(seed: Long) {
        private val n = 900
        private val v = FloatArray(n * n)
        init {
            val r = Random(seed)
            for (cell in intArrayOf(90, 34, 13, 6)) {
                val g = Array(n / cell + 2) { FloatArray(n / cell + 2) { r.nextFloat() * 2 - 1 } }
                for (y in 0 until n) for (x in 0 until n) {
                    val gx = x / cell; val gy = y / cell
                    val fx = (x % cell).toFloat() / cell; val fy = (y % cell).toFloat() / cell
                    v[y * n + x] += 26 * ((g[gy][gx] * (1 - fx) + g[gy][gx + 1] * fx) * (1 - fy) +
                        (g[gy + 1][gx] * (1 - fx) + g[gy + 1][gx + 1] * fx) * fy)
                }
            }
        }

        /** World position of view pixel (x, y): centre + turn(zoomed offset). */
        fun view(cx: Float, cy: Float, zoom: Float = 1f, turn: Float = 0f, gain: Float = 1f, bias: Float = 0f,
                 noise: Float = 1.5f, w: Int = 240, h: Int = 320): Img {
            val r = Random(cx.toBits().toLong() * 31 + cy.toBits())
            val c = kotlin.math.cos(turn) / zoom; val s = kotlin.math.sin(turn) / zoom
            val y = FloatArray(w * h) {
                val dx = it % w + 0.5f - w / 2f; val dy = it / w + 0.5f - h / 2f
                val px = (cx + c * dx - s * dy - 0.5f).coerceIn(0f, n - 2f)
                val py = (cy + s * dx + c * dy - 0.5f).coerceIn(0f, n - 2f)
                val ix = px.toInt(); val iy = py.toInt(); val fx = px - ix; val fy = py - iy
                val i = iy * n + ix
                val q = (v[i] * (1 - fx) + v[i + 1] * fx) * (1 - fy) + (v[i + n] * (1 - fx) + v[i + n + 1] * fx) * fy
                ((q + 120) * gain + bias + r.nextGaussian().toFloat() * noise).coerceIn(0f, 255f)
            }
            return Img(w, h, y, FloatArray(w * h), FloatArray(w * h))
        }

        /** Where a box seen from (cx0, cy0) at zoom 1 appears from another view (no turn). */
        fun seen(b: Box, cx0: Float, cy0: Float, cx: Float, cy: Float, zoom: Float, w: Int = 240, h: Int = 320): Box {
            fun x(v: Float) = ((cx0 + (v - 0.5f) * w - cx) * zoom) / w + 0.5f
            fun y(v: Float) = ((cy0 + (v - 0.5f) * h - cy) * zoom) / h + 0.5f
            return Box(x(b.l), y(b.t), x(b.r), y(b.b))
        }
    }
}
