package dev.hiddenshot.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plates, bowls, cups and round cakes: from any side their rim is an oval. Many ovals are laid over the picture,
 * and the ones that follow an edge most of the way round are kept. A rim may run off the picture.
 */
internal object Plates {
    /** An oval, in pixels of the small picture: its middle, half its width and height, and how well it fits (0..1). */
    class Oval(val x: Float, val y: Float, val rx: Float, val ry: Float, val fit: Float) {
        val area get() = PI.toFloat() * rx * ry
        fun box(s: Finder.Scene) = Box((x - rx) / s.w, (y - ry) / s.h, (x + rx) / s.w, (y + ry) / s.h)
        fun like(o: Oval) = abs(x - o.x) < 0.35f * min(rx, o.rx) && abs(y - o.y) < 0.35f * min(ry, o.ry)
    }

    private const val POINTS = 40
    private const val SURE = 0.55f
    private const val ROUGH = 0.12f
    private const val MESSY = 0.7f
    private val NEAR = floatArrayOf(0.94f, 1f, 1.06f)
    private const val STEEP = 14f
    private val COS = FloatArray(POINTS) { cos(2 * PI * (it + 0.5) / POINTS).toFloat() }
    private val SIN = FloatArray(POINTS) { sin(2 * PI * (it + 0.5) / POINTS).toFloat() }
    private val FLAT = floatArrayOf(1f, 0.8f, 0.62f, 0.46f)

    /** The clearest ovals, best first. */
    fun find(s: Finder.Scene): List<Oval> {
        val w = s.w; val h = s.h; val long = max(w, h)
        // The coarse pass looks at softened edges, so a rim a few pixels off still counts.
        val rough = Edges(s, 3); val sharp = Edges(s, 1)
        val found = ArrayList<Oval>()
        val step = max(3, long / 32)
        var r = 0.17f * long
        while (r < 0.62f * long) {
            for (f in FLAT) {
                val ry = r * f
                if (ry < 0.1f * long) continue
                var y = step / 2f
                while (y < h) {
                    var x = step / 2f
                    while (x < w) {
                        val v = rough.fit(x, y, r, ry)
                        if (v > ROUGH) found += Oval(x, y, r, ry, v)
                        x += step
                    }
                    y += step
                }
            }
            r *= 1.14f
        }
        found.sortByDescending { it.fit }
        val tried = ArrayList<Oval>()
        val out = ArrayList<Oval>()
        for (o in found) {
            if (tried.size == 24) break
            if (tried.any { it.like(o) && it.rx < 1.25f * o.rx && o.rx < 1.25f * it.rx }) continue
            tried += o
            val best = settle(sharp, o)
            if (best.fit > SURE - 0.45f * best.rx / long) out += best // a small oval is easily found by chance
        }
        // The inner ring of a plate and its rim are one plate, and so is anything round on it: the outer one counts.
        out.sortByDescending { it.area }
        val kept = ArrayList<Oval>()
        for (o in out) if (kept.none { val b = o.box(s); b.overlap(it.box(s)) > 0.7f * b.area }) kept += o
        return kept.sortedByDescending { it.fit }.take(5)
    }

    private fun settle(e: Edges, from: Oval): Oval {
        var now = Oval(from.x, from.y, from.rx, from.ry, e.fit(from.x, from.y, from.rx, from.ry))
        var step = max(1.5f, 0.06f * from.rx)
        while (step > 0.4f) {
            var next = now
            for (k in 0 until 8) {
                val d = if (k % 2 == 0) step else -step
                val x = now.x + if (k / 2 == 0) d else 0f; val y = now.y + if (k / 2 == 1) d else 0f
                val rx = now.rx + if (k / 2 == 2) d else 0f; val ry = now.ry + if (k / 2 == 3) d else 0f
                if (ry > 1.05f * rx || ry < 0.35f * rx) continue
                val v = e.fit(x, y, rx, ry)
                if (v > next.fit) next = Oval(x, y, rx, ry, v)
            }
            if (next === now) step /= 2 else now = next
        }
        return now
    }

    private class Edges(s: Finder.Scene, soft: Int) {
        val w = s.w; val h = s.h
        private val across: Array<FloatArray>
        private val down: Array<FloatArray>

        init {
            val planes = arrayOf(s.img.y, FloatArray(w * h) { 2 * (s.img.cr[it] - s.img.cb[it]) })
            val sums = planes.map { Finder.Sums(w, h, it) }
            across = Array(2) { p -> FloatArray(w * h) { val x = it % w; val y = it / w
                sums[p].mean(x + 1, y - 1, x + 1 + soft, y + 2) - sums[p].mean(x - soft, y - 1, x, y + 2) } }
            down = Array(2) { p -> FloatArray(w * h) { val x = it % w; val y = it / w
                sums[p].mean(x - 1, y + 1, x + 2, y + 1 + soft) - sums[p].mean(x - 1, y - soft, x + 2, y) } }
        }

        /**
         * How much the light changes along the rim, instead of across it. On a plate hardly at all, however thick the
         * rim is. Food is full of edges that point every way, and any oval finds some there.
         */
        private fun clutter(cx: Float, cy: Float, rx: Float, ry: Float): Float {
            var sum = 0f; var n = 0
            for (k in 0 until POINTS step 2) for (g in NEAR) {
                val x = (cx + rx * g * COS[k]).toInt(); val y = (cy + ry * g * SIN[k]).toInt()
                if (x < 2 || y < 2 || x >= w - 2 || y >= h - 2) continue
                val tx = -rx * SIN[k]; val ty = ry * COS[k]
                val len = sqrt(tx * tx + ty * ty)
                val i = y * w + x
                sum += min(1f, max(abs(across[0][i] * tx + down[0][i] * ty), abs(across[1][i] * tx + down[1][i] * ty)) / len / STEEP)
                n++
            }
            return if (n == 0) 1f else sum / n
        }

        /** How much of the rim follows an edge that is lighter (or darker) on the same side all the way. */
        fun fit(cx: Float, cy: Float, rx: Float, ry: Float): Float {
            var best = 0f
            for (p in 0 until 2) {
                var up = 0f; var under = 0f; var seen = 0
                val up8 = FloatArray(8); val under8 = FloatArray(8); val n8 = IntArray(8)
                for (k in 0 until POINTS) {
                    val x = (cx + rx * COS[k]).toInt(); val y = (cy + ry * SIN[k]).toInt()
                    if (x < 2 || y < 2 || x >= w - 2 || y >= h - 2) continue
                    var nx = COS[k] / rx; var ny = SIN[k] / ry
                    val len = sqrt(nx * nx + ny * ny); nx /= len; ny /= len
                    val g = (across[p][y * w + x] * nx + down[p][y * w + x] * ny) / STEEP
                    val a = min(1f, max(0f, g)); val b = min(1f, max(0f, -g))
                    up += a; under += b; seen++
                    val e = k * 8 / POINTS
                    up8[e] += a; under8[e] += b; n8[e]++
                }
                if (seen < 0.6f * POINTS) continue
                for ((all, part) in listOf(up to up8, under to under8)) {
                    var good = 0; var n = 0
                    for (e in 0 until 8) if (n8[e] > 0) { n++; if (part[e] / n8[e] > 0.3f) good++ }
                    // The more of the rim is off the picture, the less there is to go by.
                    best = max(best, all / seen * good / n * (0.55f + 0.45f * seen / POINTS))
                }
            }
            return if (best < 0.35f) 0f else best - MESSY * clutter(cx, cy, rx, ry)
        }
    }
}
