package dev.hiddenshot.core

import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Where a phone is, in metres, and how it's turned, in radians: to the right, down, and like a steering wheel. */
class Hand(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val yaw: Float = 0f, val pitch: Float = 0f, val roll: Float = 0f)

/**
 * A room with things standing in it, near and far, seen by a phone in a hand. Turning a real phone doesn't slide the picture:
 * its edges move more than its middle, and what's near moves more than what's far.
 */
class Room(private val seed: Long, private val contrast: Float = 1f, private val desk: Boolean = false) {
    /** Something flat that faces the phone: a wall, a picture, the front of a cupboard. */
    private class Flat(val z: Float, val l: Float, val t: Float, val r: Float, val b: Float, val tone: Float, val seed: Int, val size: Float)
    private val things: List<Flat>
    private val grid = FloatArray(64 * 64)

    init {
        val r = Random(seed)
        for (i in grid.indices) grid[i] = r.nextFloat() * 2 - 1
        fun at(from: Float, to: Float) = from + r.nextFloat() * (to - from)
        things = List(16) {
            val z = at(1.3f, 3.3f); val w = at(0.25f, 0.8f); val h = at(0.25f, 0.9f)
            val x = at(-1.7f, 1.7f); val y = at(-1.3f, 1.2f)
            Flat(z, x - w / 2, y - h / 2, x + w / 2, y + h / 2, at(50f, 205f), r.nextInt(1000), at(0.05f, 0.16f))
        }.sortedBy { it.z }
    }

    private fun noise(x: Float, y: Float): Float {
        val ix = floor(x).toInt(); val iy = floor(y).toInt()
        val fx = x - ix; val fy = y - iy
        fun g(i: Int, j: Int) = grid[(j and 63) * 64 + (i and 63)]
        return (g(ix, iy) * (1 - fx) + g(ix + 1, iy) * fx) * (1 - fy) + (g(ix, iy + 1) * (1 - fx) + g(ix + 1, iy + 1) * fx) * fy
    }

    /** The direction that a place in the picture looks in. */
    private fun ray(h: Hand, u: Float, v: Float, out: FloatArray) {
        var x = u / F; var y = v / F
        val cr = cos(h.roll); val sr = sin(h.roll)
        val x1 = cr * x - sr * y; y = sr * x + cr * y; x = x1
        val cp = cos(h.pitch); val sp = sin(h.pitch)
        val y1 = cp * y + sp; val z1 = cp - sp * y
        val cw = cos(h.yaw); val sw = sin(h.yaw)
        out[0] = cw * x + sw * z1; out[1] = y1; out[2] = cw * z1 - sw * x
    }

    /** How far away the first thing in that direction is. [light] gets how light it is there. */
    private fun hit(h: Hand, d: FloatArray, light: FloatArray?): Float {
        if (desk) return desk(h, d, light)
        for (f in things) {
            val t = (f.z - h.z) / d[2]
            val x = h.x + d[0] * t; val y = h.y + d[1] * t
            if (t <= 0 || x < f.l || x > f.r || y < f.t || y > f.b) continue
            light?.set(0, f.tone + 26 * contrast * (noise(x / f.size + f.seed, y / f.size) + 0.5f * noise(x * 3 / f.size, y * 3 / f.size + f.seed)))
            return t
        }
        // The walls: straight ahead, at the sides, and the floor and the ceiling.
        val tz = (3.6f - h.z) / d[2]
        val tx = if (abs(d[0]) < 1e-5f) 1e9f else ((if (d[0] > 0) 2.4f else -2.4f) - h.x) / d[0]
        val ty = if (abs(d[1]) < 1e-5f) 1e9f else ((if (d[1] > 0) 1.4f else -1.4f) - h.y) / d[1]
        val t = minOf(if (tz > 0) tz else 1e9f, tx, ty)
        val x = h.x + d[0] * t; val y = h.y + d[1] * t; val z = h.z + d[2] * t
        light?.set(0, (if (t == tz) 150f else if (t == tx) 125f else 95f) + 9 * contrast * noise((x + z) * 6, (y + z) * 6))
        return t
    }

    /** A keyboard on a desk, half a metre away, that the phone looks down on. All keys are alike, and they stand up a bit. */
    private fun desk(h: Hand, d: FloatArray, light: FloatArray?): Float {
        fun at(y: Float) = if (d[1] < 1e-4f) 1e6f else (y - h.y) / d[1]
        val top = at(DOWN - 0.02f)
        val x = h.x + d[0] * top; val z = h.z + d[2] * top
        if (x in -0.24f..0.1f && z in 0.24f..0.38f) {
            val u = (x + 0.24f) / 0.019f; val v = (z - 0.24f) / 0.019f
            val key = floor(v).toInt() * 31 + floor(u).toInt()
            val on = u - floor(u) in 0.12f..0.88f && v - floor(v) in 0.12f..0.88f
            // A letter in a corner of each key.
            val a = (u - floor(u)) * 9; val b = (v - floor(v)) * 9
            val letter = on && a in 2f..4.5f && b in 4.5f..7f && noise(a * 1.3f + key * 7.3f + seed, b * 1.3f + key * 3.1f) > 0
            light?.set(0, if (!on) 30f else if (letter) 60f else if ((key * 7 + seed) % 5 == 0L) 105f else 185f)
            return top
        }
        // A bag behind it, which stands up, and then the desk.
        val back = (0.52f - h.z) / d[2]
        if (d[2] > 0 && h.x + d[0] * back in -0.3f..-0.08f && h.y + d[1] * back in DOWN - 0.25f..DOWN) {
            light?.set(0, 45f + 14 * contrast * noise((h.x + d[0] * back) * 40, (h.y + d[1] * back) * 40))
            return back
        }
        val low = at(DOWN)
        if (low > 5) { light?.set(0, 90f); return 5f }
        val p = h.x + d[0] * low; val q = h.z + d[2] * low
        light?.set(0, if (abs(p - 0.02f) < 0.0015f) 70f else 190f + 5 * contrast * noise(p * 25, q * 25))
        return low
    }

    /** What the camera sees while it goes [from] one place [to] another: that much it's blurred. */
    fun view(from: Hand, to: Hand = from, noise: Float = 2f): Img {
        val n = if (from === to) 1 else 4
        val y = FloatArray(W * H)
        val d = FloatArray(3); val light = FloatArray(1)
        for (k in 0 until n) {
            val h = mix(from, to, if (n == 1) 0f else k / (n - 1f))
            for (j in 0 until H) for (i in 0 until W) {
                // Two samples for each spot, for the soft edges a camera gives.
                for (s in 0..1) {
                    ray(h, i + 0.25f + s * 0.5f - W / 2f, j + 0.75f - s * 0.5f - H / 2f, d)
                    hit(h, d, light)
                    y[j * W + i] += light[0] / (2 * n)
                }
            }
        }
        val r = Random((from.yaw * 1e6f).toLong() * 31 + (from.x * 1e6f).toLong())
        for (i in y.indices) y[i] = (y[i] + r.nextGaussian().toFloat() * noise).coerceIn(0f, 255f)
        return Img(W, H, y, FloatArray(W * H), FloatArray(W * H))
    }

    /** Where what's at [u], [v] in the picture from [a] is in the one from [b]. Both go from 0 to 1. */
    fun seen(u: Float, v: Float, a: Hand, b: Hand): Pair<Float, Float> {
        val d = FloatArray(3)
        ray(a, (u - 0.5f) * W, (v - 0.5f) * H, d)
        val t = hit(a, d, null)
        val x = a.x + d[0] * t - b.x; val y = a.y + d[1] * t - b.y; val z = a.z + d[2] * t - b.z
        val cw = cos(b.yaw); val sw = sin(b.yaw)
        val x1 = cw * x - sw * z; val z1 = sw * x + cw * z
        val cp = cos(b.pitch); val sp = sin(b.pitch)
        val y2 = cp * y - sp * z1; val z2 = sp * y + cp * z1
        val cr = cos(b.roll); val sr = sin(b.roll)
        return (cr * x1 + sr * y2) / z2 * F / W + 0.5f to (cr * y2 - sr * x1) / z2 * F / H + 0.5f
    }

    companion object {
        const val W = 240
        const val H = 320
        /** Like the main camera of a phone: some 50 degrees wide when it's held upright. */
        private const val F = 257f
        /** How far under the phone the desk is. */
        private const val DOWN = 0.36f
        /** Looks down on the keyboard. */
        val ABOVE = Hand(pitch = 0.85f, x = -0.06f)

        fun mix(a: Hand, b: Hand, t: Float): Hand {
            fun m(p: Float, q: Float) = p + (q - p) * t
            return Hand(m(a.x, b.x), m(a.y, b.y), m(a.z, b.z), m(a.yaw, b.yaw), m(a.pitch, b.pitch), m(a.roll, b.roll))
        }
    }
}
