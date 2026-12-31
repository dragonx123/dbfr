package dev.hiddenshot.core

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle inside a picture. All values are fractions of the picture's width and height. */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    val area get() = max(0f, w) * max(0f, h)

    fun overlap(o: Box): Float = max(0f, min(r, o.r) - max(l, o.l)) * max(0f, min(b, o.b) - max(t, o.t))
    fun iou(o: Box): Float = overlap(o).let { if (it <= 0f) 0f else it / (area + o.area - it) }

    /** How much of this box is inside the picture, 0 to 1. */
    fun visible(): Float = if (area <= 0f) 0f else overlap(FULL) / area
    fun clipped() = Box(l.coerceIn(0f, 1f), t.coerceIn(0f, 1f), r.coerceIn(0f, 1f), b.coerceIn(0f, 1f))

    /** The same box when the whole picture is enlarged around its middle. */
    fun enlarged(k: Float) = Box(0.5f + (l - 0.5f) * k, 0.5f + (t - 0.5f) * k, 0.5f + (r - 0.5f) * k, 0.5f + (b - 0.5f) * k)

    /** How far its nearest corner is from that corner of a [w] x [h] picture, across and down together. */
    fun toCorner(w: Float, h: Float) = minOf(abs(l), abs(1 - r)) * w + minOf(abs(t), abs(1 - b)) * h

    /** The same box after the picture is turned clockwise by [quarters] x 90 degrees. */
    fun turned(quarters: Int): Box {
        var x = this
        repeat(Math.floorMod(quarters, 4)) { x = Box(1 - x.b, x.l, 1 - x.t, x.r) }
        return x
    }

    /** The same box in the same picture as in a mirror. */
    fun mirrored() = Box(1 - r, t, 1 - l, b)

    companion object { val FULL = Box(0f, 0f, 1f, 1f) }
}

/** A small picture for analysis: brightness [y] 0..255, and colour [cb], [cr] centred on 0. */
class Img(val w: Int, val h: Int, val y: FloatArray, val cb: FloatArray, val cr: FloatArray) {
    fun turned(quarters: Int): Img {
        val q = Math.floorMod(quarters, 4)
        if (q == 0) return this
        val nw = if (q % 2 == 1) h else w
        val nh = if (q % 2 == 1) w else h
        fun turn(src: FloatArray): FloatArray {
            val out = FloatArray(nw * nh)
            for (j in 0 until nh) for (i in 0 until nw) {
                out[j * nw + i] = when (q) {
                    1 -> src[(h - 1 - i) * w + j]
                    2 -> src[(h - 1 - j) * w + (w - 1 - i)]
                    else -> src[i * w + (w - 1 - j)]
                }
            }
            return out
        }
        return Img(nw, nh, turn(y), turn(cb), turn(cr))
    }

    /** As in a mirror. */
    fun mirrored(): Img {
        fun f(src: FloatArray) = FloatArray(w * h) { src[it / w * w + w - 1 - it % w] }
        return Img(w, h, f(y), f(cb), f(cr))
    }

    /** Only what's inside [box]. */
    fun cut(box: Box): Img {
        val x0 = (box.l * w).roundToInt().coerceIn(0, w - 1); val x1 = (box.r * w).roundToInt().coerceIn(x0 + 1, w)
        val y0 = (box.t * h).roundToInt().coerceIn(0, h - 1); val y1 = (box.b * h).roundToInt().coerceIn(y0 + 1, h)
        val nw = x1 - x0
        fun f(src: FloatArray) = FloatArray(nw * (y1 - y0)) { src[(y0 + it / nw) * w + x0 + it % nw] }
        return Img(nw, y1 - y0, f(y), f(cb), f(cr))
    }

    /** Shrinks by averaging, so fine detail doesn't turn into noise. */
    fun shrunk(nw: Int, nh: Int): Img {
        if (nw == w && nh == h) return this
        fun f(src: FloatArray): FloatArray {
            val out = FloatArray(nw * nh)
            for (j in 0 until nh) {
                val y0 = j * h / nh
                val y1 = max(y0 + 1, (j + 1) * h / nh)
                for (i in 0 until nw) {
                    val x0 = i * w / nw
                    val x1 = max(x0 + 1, (i + 1) * w / nw)
                    var s = 0f
                    for (yy in y0 until y1) for (xx in x0 until x1) s += src[yy * w + xx]
                    out[j * nw + i] = s / ((y1 - y0) * (x1 - x0))
                }
            }
            return out
        }
        return Img(nw, nh, f(y), f(cb), f(cr))
    }

    fun toArgb(): IntArray = IntArray(w * h) {
        val l = y[it]
        fun c(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)
        (0xff shl 24) or (c(l + 1.402f * cr[it]) shl 16) or
            (c(l - 0.344f * cb[it] - 0.714f * cr[it]) shl 8) or c(l + 1.772f * cb[it])
    }

    companion object {
        fun fromArgb(px: IntArray, w: Int, h: Int): Img {
            val y = FloatArray(w * h)
            val cb = FloatArray(w * h)
            val cr = FloatArray(w * h)
            for (i in 0 until w * h) {
                val p = px[i]
                val r = (p shr 16 and 255).toFloat()
                val g = (p shr 8 and 255).toFloat()
                val b = (p and 255).toFloat()
                y[i] = 0.299f * r + 0.587f * g + 0.114f * b
                cb[i] = (b - y[i]) * 0.564f
                cr[i] = (r - y[i]) * 0.713f
            }
            return Img(w, h, y, cb, cr)
        }

        /** A camera frame (YUV 4:2:0) at half size, turned upright. */
        fun fromYuv(
            yb: ByteBuffer, yRow: Int, ub: ByteBuffer, vb: ByteBuffer, uvRow: Int, uvPixel: Int,
            w: Int, h: Int, quarters: Int,
        ): Img {
            val hw = w / 2
            val hh = h / 2
            val y = FloatArray(hw * hh)
            val cb = FloatArray(hw * hh)
            val cr = FloatArray(hw * hh)
            for (j in 0 until hh) {
                val r0 = 2 * j * yRow
                val r1 = r0 + yRow
                for (i in 0 until hw) {
                    val x = 2 * i
                    val k = j * hw + i
                    y[k] = ((yb.get(r0 + x).toInt() and 255) + (yb.get(r0 + x + 1).toInt() and 255) +
                        (yb.get(r1 + x).toInt() and 255) + (yb.get(r1 + x + 1).toInt() and 255)) / 4f
                    val c = j * uvRow + i * uvPixel
                    cb[k] = (ub.get(c).toInt() and 255) - 128f
                    cr[k] = (vb.get(c).toInt() and 255) - 128f
                }
            }
            return Img(hw, hh, y, cb, cr).turned(quarters)
        }
    }
}
