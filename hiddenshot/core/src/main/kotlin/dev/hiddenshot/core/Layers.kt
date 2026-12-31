package dev.hiddenshot.core

import kotlin.math.ln
import kotlin.math.max

/**
 * What a view is made of: sky, a hill, water, grass. A landscape lives from several of these in one frame, and a patch
 * of only one of them is rarely the shot. The picture is sorted into up to [MOST] kinds of spot, by light, colour and
 * how busy it is there.
 */
internal class Layers(s: Finder.Scene) {
    private val w = s.w
    private val h = s.h
    private val parts: List<Finder.Sums>
    /** How mixed the whole picture is: 0 for one layer, 1.1 for three equal ones. */
    val all: Float

    init {
        val r = max(2, max(w, h) / 45)
        fun soft(p: FloatArray, k: Float) = Finder.Sums(w, h, p).let { m ->
            FloatArray(w * h) { val x = it % w; val y = it / w; k * m.mean(x - r, y - r, x + r + 1, y + r + 1) }
        }
        val spots = arrayOf(soft(s.img.y, 0.7f), soft(s.img.cb, 2f), soft(s.img.cr, 2f), soft(s.busy, 90f))
        fun gap(i: Int, c: FloatArray): Float { var sum = 0f; for (p in spots.indices) { val d = spots[p][i] - c[p]; sum += d * d }; return sum }
        // The first kinds lie as far from each other as possible. Nothing much different left means enough kinds.
        val some = (0 until w * h step 7).toList()
        val kinds = arrayListOf(FloatArray(spots.size) { p -> some.sumOf { spots[p][it].toDouble() }.toFloat() / some.size })
        val near = FloatArray(some.size) { gap(some[it], kinds[0]) }
        while (kinds.size <= MOST) {
            val far = near.indices.maxByOrNull { near[it] }!!
            if (near[far] < APART * APART) break
            val c = FloatArray(spots.size) { p -> spots[p][some[far]] }
            kinds += c
            for (i in some.indices) near[i] = minOf(near[i], gap(some[i], c))
        }
        fun nearest(i: Int): Int { var best = 0; var d = Float.MAX_VALUE; for (k in kinds.indices) { val g = gap(i, kinds[k]); if (g < d) { d = g; best = k } }; return best }
        repeat(6) {
            val sum = Array(kinds.size) { FloatArray(spots.size + 1) }
            for (i in some) { val k = sum[nearest(i)]; for (p in spots.indices) k[p] += spots[p][i]; k[spots.size]++ }
            for (k in kinds.indices) if (sum[k][spots.size] > 0) for (p in spots.indices) kinds[k][p] = sum[k][p] / sum[k][spots.size]
        }
        val of = IntArray(w * h) { nearest(it) }
        parts = kinds.indices.map { k -> Finder.Sums(w, h, FloatArray(w * h) { if (of[it] == k) 1f else 0f }) }
        all = mix(Box.FULL)
    }

    /** How mixed a frame is, on the same scale as [all]. */
    fun mix(b: Box): Float {
        val x0 = (b.l * w).toInt(); val y0 = (b.t * h).toInt(); val x1 = (b.r * w).toInt(); val y1 = (b.b * h).toInt()
        var sum = 0f
        for (p in parts) { val f = p.mean(x0, y0, x1, y1); if (f > 0.001f) sum -= f * ln(f) }
        return sum
    }

    private companion object {
        const val MOST = 6
        const val APART = 38f
    }
}
