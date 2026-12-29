package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Whole objects: a cup, a plate, a sign, a chair. The picture is cut into small patches of one colour, and like
 * neighbours are joined step by step. Somewhere on the way most objects are one shape, even with several colours
 * in them. Each shape is then measured: does it differ from what's around it, does its box cut through other things?
 */
internal object Things {
    private const val COLOURS = 10

    /** A shape met on the way, and what was measured about it. */
    class Shape(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val seen: FloatArray) {
        val score: Float by lazy { var v = WEIGHTS[0]; for (i in seen.indices) v += WEIGHTS[i + 1] * seen[i]; val off = seen[6]; (if (off < 2f) 1f else 0.4f) / (1f + exp(-v)) } // a shape off two edges is mostly ground or wall
        fun like(b: Shape): Boolean {
            val both = max(0, min(x1, b.x1) - max(x0, b.x0)).toFloat() * max(0, min(y1, b.y1) - max(y0, b.y0))
            return both > 0.5f * ((x1 - x0) * (y1 - y0) + (b.x1 - b.x0) * (b.y1 - b.y0) - both)
        }
    }

    private val WEIGHTS = floatArrayOf(-6.24f, -3.54f, -3.75f, 5.84f, -0.80f, 7.76f, -6.58f, -0.81f, -0.68f, -1.20f, 0.73f, 0.58f, 1.00f)

    /** The likeliest objects, each with its chance (0..1) of being one, best first. */
    fun find(s: Finder.Scene): List<Shape> {
        val out = ArrayList<Shape>()
        for (c in shapes(s).sortedByDescending { it.score }) {
            if (out.size == 14 || c.score < 0.02f) break
            if (out.none { c.like(it) }) out += c
        }
        return out
    }

    fun shapes(s: Finder.Scene): List<Shape> {
        val w = s.w; val h = s.h
        val planes = arrayOf(s.img.y to 1f, s.img.cb to 2f, s.img.cr to 2f).map { (p, k) ->
            val soft = Finder.Sums(w, h, p)
            FloatArray(w * h) { k * soft.mean(it % w - 1, it / w - 1, it % w + 2, it / w + 2) }
        }
        val seen = HashSet<Int>()
        val boxes = ArrayList<IntArray>()
        val fine = patches(planes, w, h, 60f)
        for (of in listOf(fine, patches(planes, w, h, 200f))) for (way in 0..1) join(planes, of, w, h, way) { x0, y0, x1, y1 ->
            val part = (x1 - x0).toFloat() * (y1 - y0) / (w * h)
            // Two boxes a pixel or two apart are the same one.
            val key = (((x0 / 3) * 64 + y0 / 3) * 64 + x1 / 3) * 64 + y1 / 3
            if (part in 0.006f..0.5f && x1 - x0 < 5 * (y1 - y0) && y1 - y0 < 5 * (x1 - x0) && seen.add(key)) boxes += intArrayOf(x0, y0, x1, y1)
        }
        return measure(s, planes, fine, boxes)
    }

    /** Patches of nearly one colour: neighbours join while the step between them is small next to the steps inside them. */
    private fun patches(planes: List<FloatArray>, w: Int, h: Int, loose: Float): IntArray {
        val n = w * h
        val a = IntArray(2 * n); val b = IntArray(2 * n); val d = FloatArray(2 * n)
        var m = 0
        fun link(i: Int, j: Int) {
            var v = 0f
            for (p in planes) { val q = p[i] - p[j]; v += q * q }
            a[m] = i; b[m] = j; d[m++] = sqrt(v)
        }
        for (y in 0 until h) for (x in 0 until w) {
            if (x < w - 1) link(y * w + x, y * w + x + 1)
            if (y < h - 1) link(y * w + x, y * w + x + w)
        }
        // Sorted in buckets of a quarter: quicker than a real sort, and exact enough.
        val slot = IntArray(4 * 512 + 2)
        fun at(i: Int) = (d[i] * 4).toInt().coerceAtMost(4 * 512)
        for (i in 0 until m) slot[at(i) + 1]++
        for (i in 1 until slot.size) slot[i] += slot[i - 1]
        val order = IntArray(m)
        for (i in 0 until m) order[slot[at(i)]++] = i
        val up = IntArray(n) { it }; val size = IntArray(n) { 1 }; val limit = FloatArray(n) { loose }
        fun top(i: Int): Int { var x = i; while (up[x] != x) { up[x] = up[up[x]]; x = up[x] }; return x }
        fun unite(x: Int, y: Int): Int { val (p, q) = if (size[x] < size[y]) y to x else x to y; up[q] = p; size[p] += size[q]; return p }
        for (i in order) {
            val x = top(a[i]); val y = top(b[i])
            if (x != y && d[i] <= limit[x] && d[i] <= limit[y]) { val p = unite(x, y); limit[p] = d[i] + loose / size[p] }
        }
        val least = max(8, n / 900)
        for (i in order) { val x = top(a[i]); val y = top(b[i]); if (x != y && (size[x] < least || size[y] < least)) unite(x, y) }
        val names = HashMap<Int, Int>()
        return IntArray(n) { val t = top(it); names.getOrPut(t) { names.size } }
    }

    /** Joins the two most alike neighbours again and again, and reports the box of every shape on the way. */
    private fun join(planes: List<FloatArray>, of: IntArray, w: Int, h: Int, way: Int, report: (Int, Int, Int, Int) -> Unit) {
        val n = of.max() + 1
        val size = FloatArray(n)
        val sum = Array(planes.size) { FloatArray(n) }
        val x0 = IntArray(n) { w }; val y0 = IntArray(n) { h }; val x1 = IntArray(n); val y1 = IntArray(n)
        val near = Array(n) { BooleanArray(n) }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; val c = of[i]
            size[c]++
            for (p in planes.indices) sum[p][c] += planes[p][i]
            x0[c] = min(x0[c], x); x1[c] = max(x1[c], x + 1); y0[c] = min(y0[c], y); y1[c] = max(y1[c], y + 1)
            if (x < w - 1 && of[i + 1] != c) { near[c][of[i + 1]] = true; near[of[i + 1]][c] = true }
            if (y < h - 1 && of[i + w] != c) { near[c][of[i + w]] = true; near[of[i + w]][c] = true }
        }
        for (c in 0 until n) report(x0[c], y0[c], x1[c], y1[c])
        val all = (w * h).toFloat()
        fun apart(a: Int, b: Int): Float {
            var v = 0f
            for (p in planes.indices) { val q = sum[p][a] / size[a] - sum[p][b] / size[b]; v += q * q }
            val both = (max(x1[a], x1[b]) - min(x0[a], x0[b])).toFloat() * (max(y1[a], y1[b]) - min(y0[a], y0[b]))
            val gap = (both - size[a] - size[b]) / all
            // One way goes by colour first, the other by what fits together into a neat box.
            return (if (way == 0) 1f else 0.3f) * sqrt(v) / 100f + (size[a] + size[b]) / all + (if (way == 0) 0.5f else 1.5f) * gap
        }
        val cost = Array(n) { a -> FloatArray(n) { b -> if (b > a && near[a][b]) apart(a, b) else Float.MAX_VALUE } }
        val best = IntArray(n) { a -> var k = a; for (b in a + 1 until n) if (k == a || cost[a][b] < cost[a][k]) k = b; k }
        val gone = BooleanArray(n)
        fun again(a: Int) { var k = a; for (b in a + 1 until n) if (!gone[b] && (k == a || cost[a][b] < cost[a][k])) k = b; best[a] = k }
        repeat(n - 1) {
            var a = -1
            for (c in 0 until n) if (!gone[c] && best[c] != c && cost[c][best[c]] < Float.MAX_VALUE && (a < 0 || cost[c][best[c]] < cost[a][best[a]])) a = c
            if (a < 0) return
            val b = best[a]
            gone[b] = true
            size[a] += size[b]
            for (p in planes.indices) sum[p][a] += sum[p][b]
            x0[a] = min(x0[a], x0[b]); y0[a] = min(y0[a], y0[b]); x1[a] = max(x1[a], x1[b]); y1[a] = max(y1[a], y1[b])
            for (c in 0 until n) {
                if (c == a || gone[c]) continue
                if (near[b][c]) { near[a][c] = true; near[c][a] = true }
                if (near[a][c]) cost[min(a, c)][max(a, c)] = apart(a, c)
            }
            again(a)
            for (c in 0 until n) if (!gone[c] && c != a && (best[c] == a || best[c] == b || c < a && near[a][c] && cost[c][a] < cost[c][best[c]])) again(c)
            report(x0[a], y0[a], x1[a], y1[a])
        }
    }

    private fun measure(s: Finder.Scene, planes: List<FloatArray>, patch: IntArray, boxes: List<IntArray>): List<Shape> {
        val w = s.w; val h = s.h
        val colour = split(planes, w * h)
        val parts = Array(COLOURS) { c -> Finder.Sums(w, h, FloatArray(w * h) { if (colour[it] == c) 1f else 0f }) }
        val total = IntArray(patch.max() + 1); for (p in patch) total[p]++
        val here = IntArray(total.size)
        val vivid = Finder.Sums(w, h, FloatArray(w * h) { hypot(s.img.cb[it], s.img.cr[it]) })
        val usualFine = max(1f, s.fineSum.mean(0, 0, w, h)); val usualVivid = vivid.mean(0, 0, w, h) + 8f
        return boxes.map { (x0, y0, x1, y1) ->
            val bw = x1 - x0; val bh = y1 - y0
            val area = (bw * bh).toFloat()
            // What's inside against a band around it, colour by colour.
            val m = max(3, (0.18f * (bw + bh) / 2).toInt())
            val rx0 = max(0, x0 - m); val ry0 = max(0, y0 - m); val rx1 = min(w, x1 + m); val ry1 = min(h, y1 + m)
            val ring = max(1f, (rx1 - rx0) * (ry1 - ry0) - area)
            val t = max(1, min(bw, bh) / 6)
            val core = max(1f, (bw - 2f * t) * (bh - 2f * t))
            var differs = 0f; var deep = 0f
            for (c in parts) {
                val ins = c.sum(x0, y0, x1, y1)
                val r = (c.sum(rx0, ry0, rx1, ry1) - ins) / ring
                differs += abs(ins / area - r) / 2
                deep += abs(c.sum(x0 + t, y0 + t, x1 - t, y1 - t) / core - r) / 2
            }
            // Patches lying half in and half out: the box cuts through something.
            for (y in y0 until y1) for (x in x0 until x1) here[patch[y * w + x]]++
            var cut = 0f
            for (y in y0 until y1) for (x in x0 until x1) {
                val p = patch[y * w + x]
                if (here[p] > 0) { cut += min(here[p], total[p] - here[p]); here[p] = 0 }
            }
            val part = area / (w * h)
            val sides = (if (x0 == 0) 1 else 0) + (if (y0 == 0) 1 else 0) + (if (x1 == w) 1 else 0) + (if (y1 == h) 1 else 0)
            val cx = (x0 + x1) / 2f / w; val cy = (y0 + y1) / 2f / h
            Shape(x0, y0, x1, y1, floatArrayOf(
                differs, min(1f, cut / area), deep, s.popSum.mean(x0, y0, x1, y1), sqrt(part), part, sides.toFloat(), abs(ln(bw.toFloat() / bh)),
                hypot(cx - 0.5f, cy - 0.5f), cy, min(2f, s.fineSum.mean(x0, y0, x1, y1) / usualFine), min(2f, vivid.mean(x0, y0, x1, y1) / usualVivid)))
        }
    }

    /** Which of a few typical colours each pixel is nearest to (k-means, always from the same start). */
    private fun split(planes: List<FloatArray>, n: Int): IntArray {
        val of = IntArray(n)
        // Start from colours that lie far apart.
        val mid = Array(COLOURS) { FloatArray(3) }
        val far = FloatArray(n) { Float.MAX_VALUE }
        var next = n / 2
        for (c in 0 until COLOURS) {
            for (p in 0 until 3) mid[c][p] = planes[p][next]
            var best = -1f
            for (i in 0 until n) {
                far[i] = min(far[i], apart(planes, i, mid[c]))
                if (far[i] > best) { best = far[i]; next = i }
            }
        }
        repeat(6) {
            val sum = Array(COLOURS) { FloatArray(4) }
            for (i in 0 until n) {
                var best = 0
                var least = Float.MAX_VALUE
                for (c in 0 until COLOURS) { val d = apart(planes, i, mid[c]); if (d < least) { least = d; best = c } }
                of[i] = best
                for (p in 0 until 3) sum[best][p] += planes[p][i]
                sum[best][3] += 1f
            }
            for (c in 0 until COLOURS) if (sum[c][3] > 0) for (p in 0 until 3) mid[c][p] = sum[c][p] / sum[c][3]
        }
        return of
    }

    private fun apart(planes: List<FloatArray>, i: Int, c: FloatArray): Float {
        var d = 0f
        for (p in 0 until 3) { val v = planes[p][i] - c[p]; d += v * v }
        return d
    }
}
