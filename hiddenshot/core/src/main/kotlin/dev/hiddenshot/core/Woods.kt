package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shots among trees. In a wood everything is busy, so "what stands out" says little. This looks for what
 * photographers look for there instead: rows of trunks, a gap framed by leaves, and shapes against the sky.
 */
internal object Woods {
    private val LEANS = floatArrayOf(-0.3f, -0.2f, -0.1f, 0f, 0.1f, 0.2f, 0.3f)

    /** Long upright edges, at every pixel. Leaves average out along the line, trunks don't. */
    private fun lines(img: FloatArray, w: Int, h: Int): FloatArray {
        val half = max(4, max(w, h) / 11)
        val soft = Finder.Sums(w, h, img)
        val g = FloatArray(w * h) {
            val x = it % w; val y = it / w
            if (x < 2 || x >= w - 2) 0f else soft.mean(x + 1, y - 1, x + 3, y + 2) - soft.mean(x - 2, y - 1, x, y + 2)
        }
        val all = Finder.Sums(w, h, FloatArray(w * h) { abs(g[it]) })
        val best = FloatArray(w * h)
        for (lean in LEANS) {
            val dx = IntArray(2 * half + 1) { (lean * (it - half)).roundToInt() }
            for (y in 0 until h) for (x in 0 until w) {
                var sum = 0f
                var n = 0
                for (k in -half..half) {
                    val xx = x + dx[k + half]; val yy = y + k
                    if (xx !in 0 until w || yy !in 0 until h) continue
                    sum += g[yy * w + xx]; n++
                }
                if (n > half) best[y * w + x] = max(best[y * w + x], abs(sum) / n)
            }
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            best[i] = ((best[i] - 0.8f * all.mean(x - 6, y - half, x + 7, y + half + 1) - 5f) / 9f).coerceIn(0f, 1f)
        }
        return best
    }

    /** A few trunks (or anything as straight) running from the top of the frame to the bottom. */
    fun uprights(s: Finder.Scene, out: MutableList<Idea>) {
        val w = s.w; val h = s.h
        val up = Finder.Sums(w, h, lines(s.img.y, w, h))
        val side = lines(FloatArray(w * h) { s.img.y[(it % h) * w + it / h] }, h, w)
        val level = Finder.Sums(w, h, FloatArray(w * h) { side[(it % w) * h + it / w] })
        val gap = max(3, w / 28)
        val parts = 4
        val usual = max(0.01f, s.popSum.mean(0, 0, w, h))
        Finder.windows(s, floatArrayOf(4f / 5, 3f / 4, 1f, 3f / 2), floatArrayOf(0.4f, 0.55f, 0.72f, 0.9f)) { x, y, cw, ch ->
            val x0 = x.toInt(); val x1 = (x + cw).toInt(); val y0 = y.toInt(); val y1 = (y + ch).toInt()
            val steep = up.mean(x0, y0, x1, y1) / (up.mean(x0, y0, x1, y1) + level.mean(x0, y0, x1, y1) + 0.01f)
            if (steep < 0.65f) return@windows
            // Each trunk counts by its weakest stretch but one: it may pass behind a branch, no more.
            val run = FloatArray(x1 - x0) { i ->
                val v = FloatArray(parts) { p ->
                    up.mean(x0 + i - 1, y0 + p * (y1 - y0) / parts, x0 + i + 2, y0 + (p + 1) * (y1 - y0) / parts)
                }
                v.sort()
                (v[0] + 2 * v[1]) / 3
            }
            var count = 0
            var strong = 0f
            var first = x1; var last = x0
            while (count < 6) {
                val i = run.indices.maxByOrNull { run[it] } ?: break
                if (run[i] < 0.2f) break
                count++
                strong += min(1f, run[i] / 0.45f)
                first = min(first, x0 + i); last = max(last, x0 + i)
                for (j in max(0, i - gap)..min(run.size - 1, i + gap)) run[j] = 0f
            }
            if (count >= 3 && last - first > 0.4f * cw) {
                val score = 0.34f + 0.22f * strong / count + 0.03f * count + 0.3f * (steep - 0.65f) -
                    0.35f * s.litter(x0, y0, x1, y1) -
                    0.1f * Finder.edgeCut(s, x, y, cw, ch) - 0.4f * Finder.soft(s, x, y, cw, ch) -
                    0.25f * (1f - s.popSum.mean(x0, y0, x1, y1) / usual).coerceIn(0f, 1f)
                out += Idea(Kind.UPRIGHTS, Finder.box(s, x, y, cw, ch), score)
            }
        }
    }

    /** A dark gap with something lighter on every side, or a piece of sky with trees left, right and below. */
    fun frames(s: Finder.Scene, line: IntArray?, whole: List<Finder.Subject>, out: MutableList<Idea>) {
        val light = Finder.Sums(s.w, s.h, s.img.y)
        // A dark gap only means something among leaves. Elsewhere it's a cup or a hat.
        val leafy = s.busySum.mean(0, 0, s.w, s.h) > 0.45f
        val open = line?.let { l -> Finder.Sums(s.w, s.h, FloatArray(s.w * s.h) { if (it / s.w < l[it % s.w]) 1f else 0f }) }
        Finder.windows(s, floatArrayOf(4f / 5, 3f / 4, 1f, 4f / 3), floatArrayOf(0.45f, 0.6f, 0.75f, 0.9f)) { x, y, cw, ch ->
            fun part(of: Finder.Sums, l: Float, t: Float, r: Float, b: Float) =
                of.mean((x + l * cw).toInt(), (y + t * ch).toInt(), (x + r * cw).toInt(), (y + b * ch).toInt())
            val litter = 0.35f * s.litter(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt())
            val mid = part(light, 0.3f, 0.3f, 0.7f, 0.7f)
            val least = minOf(part(light, 0f, 0.2f, 0.2f, 0.8f), part(light, 0.8f, 0.2f, 1f, 0.8f),
                part(light, 0.1f, 0f, 0.9f, 0.18f), part(light, 0.1f, 0.82f, 0.9f, 1f)) - mid
            val thing = whole.any { it.cx > x + 0.2f * cw && it.cx < x + 0.8f * cw && it.cy > y + 0.2f * ch && it.cy < y + 0.8f * ch }
            if (leafy && !thing && least > 14f && mid < 90f) out += Idea(Kind.FRAME, Finder.box(s, x, y, cw, ch),
                0.42f + 0.28f * min(1f, least / 45f) - litter)
            if (open != null) {
                val sky = part(open, 0.35f, 0.1f, 0.65f, 0.6f)
                val sides = min(1f - part(open, 0f, 0.25f, 0.15f, 1f), 1f - part(open, 0.85f, 0.25f, 1f, 1f))
                val foot = 1f - part(open, 0f, 0.85f, 1f, 1f)
                if (sky > 0.75f && sides > 0.75f && foot > 0.9f) out += Idea(Kind.FRAME, Finder.box(s, x, y, cw, ch),
                    0.5f + 0.12f * sky + 0.12f * sides - litter)
            }
        }
    }

    /** Where the sky ends in each column, or null when there's no sky to speak of. */
    fun skyline(s: Finder.Scene): IntArray? {
        val w = s.w; val h = s.h
        // Clouds are bright and blue sky is blue, so both stand clear of leaves and of yellow grass. Sky isn't busy either.
        val open = Finder.Sums(w, h, FloatArray(w * h) {
            s.img.y[it] + 2f * max(0f, s.img.cb[it]) + 0.7f * min(0f, s.img.cb[it]) + 0.7f * max(0f, s.img.cr[it]) - 40f * s.busy[it]
        })
        // First the row that splits the whole picture best, then each column on its own.
        val splits = (h * 12 / 100)..(h * 92 / 100)
        val row = splits.maxByOrNull { (open.mean(0, 0, w, it) - open.mean(0, it, w, h)) * sqrt(it.toFloat() * (h - it)) } ?: return null
        val sky = open.mean(0, 0, w, row)
        val ground = open.mean(0, row, w, h)
        if (sky < ground + 35f) return null
        val cut = (sky + ground) / 2
        val deep = max(3, h / 25)
        val end = IntArray(w) { x ->
            (0 until h - deep).firstOrNull { y -> open.mean(x - 1, y, x + 2, y + deep) < cut && open.mean(x - 1, y, x + 2, y + 1) < cut } ?: h
        }
        // Thin branches and wires would leave spikes: take the middle of each few columns.
        val r = max(1, w / 80)
        val line = IntArray(w) { x -> end.copyOfRange(max(0, x - r), min(w, x + r + 1)).also { it.sort() }.let { it[it.size / 2] } }
        // Sky reaches the top nearly everywhere. A white cup or wall in the middle doesn't.
        if (line.count { it > 0.04f * h } < 0.75f * w) return null
        val area = line.sum()
        var busy = 0f
        for (x in 0 until w) for (y in 0 until line[x]) busy += s.busy[y * w + x]
        return if (area > 0.12f * w * h && area < 0.92f * w * h && busy / area < 0.5f) line else null
    }

    /** Whole trees (or hills, or towers) standing up into the sky. */
    fun standing(s: Finder.Scene, line: IntArray): List<Finder.Subject> {
        val low = line.sortedArray()[(line.size * 0.8f).toInt()]
        val out = ArrayList<Finder.Subject>()
        var x = 0
        while (x < line.size) {
            val cut = low - 0.12f * s.h
            if (line[x] >= cut) { x++; continue }
            val from = x
            var top = line[x]
            while (x < line.size && line[x] < cut) { top = min(top, line[x]); x++ }
            val wide = x - from
            val tall = low - top
            if (wide < 0.05f * s.w || wide > 0.6f * s.w || from == 0 || x == line.size) continue
            out += Finder.Subject(from, top, x, min(s.h, low + 2), (from + x) / 2f, (top + low) / 2f,
                (0.7f + 0.5f * sqrt(wide.toFloat() * tall / (s.w * s.h))).coerceAtMost(1f), false, true)
        }
        return out.sortedByDescending { it.strength }.take(3)
    }

    private val OUTSIDE = floatArrayOf(-0.55f, 11.91f, 0.03f, 1.94f, 0.08f, -0.37f, -0.62f, -2.04f, -0.2f, 0.04f, -1.94f)

    /** Is it a real sky? A white plate's rim or a plain wall behind a table looks much like one, but the colours below it don't fit. */
    fun outside(s: Finder.Scene, line: IntArray): Boolean {
        val above = FloatArray(4); val below = FloatArray(6)
        for (i in 0 until s.w * s.h) {
            val y = s.img.y[i] / 100; val cb = s.img.cb[i] / 20; val cr = s.img.cr[i] / 20
            if (i / s.w < line[i % s.w]) { above[0] += 1f; above[1] += y; above[2] += cb; above[3] += cr }
            else { below[0] += 1f; below[1] += y; below[2] += cb; below[3] += cr; below[4] += hypot(cb, cr); if (cr > 0.6f) below[5] += 1f }
        }
        var rough = 0f
        for (x in 1 until line.size) rough += abs(line[x] - line[x - 1]).toFloat() / s.w
        val a = max(1f, above[0]); val b = max(1f, below[0])
        val seen = floatArrayOf(above[0] / (s.w * s.h), above[1] / a, above[2] / a, above[3] / a, below[1] / b, below[2] / b, below[3] / b, below[4] / b, below[5] / b, rough)
        var v = OUTSIDE[0]
        for (i in seen.indices) v += OUTSIDE[i + 1] * seen[i]
        if (above[3] / a < -0.55f) return true // clearly blue
        // A sunset has all the wrong colours, but nothing indoors is that much brighter than what's below it.
        return v > 0f || above[1] / a > 3.5f * below[1] / b
    }

    /** An uneven edge against the sky, with the sky filling a third or two thirds of the frame. */
    fun skylines(s: Finder.Scene, line: IntArray, out: MutableList<Idea>) {
        Finder.windows(s, floatArrayOf(4f / 5, 1f, 3f / 2, 16f / 9), floatArrayOf(0.5f, 0.65f, 0.8f, 0.95f)) { x, y, cw, ch ->
            val part = line.copyOfRange(x.toInt(), (x + cw).toInt()).also { it.sort() }
            val at = (part[part.size / 2] - y) / ch
            val top = (part[part.size / 20] - y) / ch
            val rough = (part[part.size * 9 / 10] - part[part.size / 10]) / ch
            val third = max(Finder.near(at, 1f / 3, 0.08f), Finder.near(at, 2f / 3, 0.08f))
            // The highest treetop needs some sky above it.
            if (top > 0.07f && rough in 0.03f..0.45f && third > 0.3f) {
                val wide = min(1f, cw / s.w / 0.8f)
                out += Idea(Kind.SKYLINE, Finder.box(s, x, y, cw, ch),
                    0.4f + 0.16f * third + 0.1f * wide + 0.08f * min(1f, rough / 0.15f) -
                        0.35f * s.litter(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt()))
            }
        }
    }
}
