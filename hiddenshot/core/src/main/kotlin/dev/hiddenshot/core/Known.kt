package dev.hiddenshot.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Something the app recognised in the picture: what it is, where it is, and how sure that is (0..1). */
data class Seen(val name: String, val box: Box, val sure: Float)

/** What's worth a photo, among the things that were recognised, and which frames show them well. */
internal class Known(all: List<Seen>, faces: List<Box>) {
    /** One recognised thing. [worth]: how nice it is to have in a photo. [hurt]: how bad it looks cut in half. */
    class Thing(val name: String, val box: Box, val worth: Float, val hurt: Float, val sure: Float)

    val things: List<Thing> = all.filter { it.sure >= SURE && it.box.area > 0.0008f }.map {
        val t = TASTE[it.name] ?: PLAIN
        // Half sure of it, half as interesting.
        val trust = ((it.sure - SURE) / 0.3f).coerceIn(0f, 1f) * 0.6f + 0.4f
        Thing(it.name, it.box, t[0] * trust, t[1] * trust, it.sure)
    }

    /** Heads of people whose face wasn't found: turned away, or too far off. */
    val heads: List<Box> = things.filter { it.name == "person" && it.box.h > 0.8f * it.box.w }.map { p ->
        val b = p.box
        val h = min(b.h * 0.24f, b.w * 0.6f)
        Box(b.cx - 0.5f * h, b.t, b.cx + 0.5f * h, b.t + h).clipped()
    }.filter { h -> h.h > 0.05f && faces.none { it.overlap(h) > 0.2f * min(it.area, h.area) } }

    /** The best thing in the whole picture. */
    val best = things.maxOfOrNull { it.worth * big(it.box.area, 1f) } ?: 0f

    /** Things to build a frame around: each one by itself, and each little group that stands together. */
    fun subjects(): List<Pair<Box, Float>> {
        val good = things.filter { it.worth >= 0.3f && it.box.area < 0.6f }.sortedByDescending { it.worth * sqrt(it.box.area) }.take(9)
        val out = ArrayList<Pair<Box, Float>>()
        for (t in good) if (t.box.area > 0.004f) out += t.box to t.worth
        for (i in good.indices) for (j in 0 until i) {
            val a = good[i].box; val b = good[j].box
            if (gap(a, b) > 0.6f * min(max(a.w, a.h), max(b.w, b.h))) continue
            val two = join(a, b)
            if (two.area < 0.55f) out += two to min(1f, 0.1f + max(good[i].worth, good[j].worth))
            for (k in 0 until j) {
                val c = good[k].box
                if (gap(two, c) > 0.4f * max(c.w, c.h)) continue
                val three = join(two, c)
                if (three.area < 0.55f) out += three to min(1f, 0.15f + maxOf(good[i].worth, good[j].worth, good[k].worth))
            }
        }
        return out.sortedByDescending { it.second }.fold(ArrayList<Pair<Box, Float>>()) { l, c -> if (l.none { it.first.iou(c.first) > 0.85f }) l += c; l }.take(16)
    }

    /** How good a frame is, going by what's in it. Around 0 for an average one. */
    fun fit(b: Box): Float {
        if (things.isEmpty()) return 0f
        var has = 0f
        var cut = 0f
        for (t in things) {
            val both = b.overlap(t.box)
            if (both <= 0f) continue
            val shown = both / t.box.area
            val part = both / b.area
            if (shown > 0.95f) {
                has += t.worth * big(t.box.area, b.area)
                cut = max(cut, t.hurt * TIGHT * ((0.02f - room(t.box, b)) / 0.04f).coerceIn(0f, 1f))
            }
            else if (part > 0.92f) has += 0.5f * t.worth // a close look at part of it
            else {
                // The picture itself may already cut it: then the frame only makes it worse if it cuts more.
                val seen = ((shown - 0.05f) / 0.15f).coerceIn(0f, 1f) * ((0.97f - shown) / 0.12f).coerceIn(0f, 1f)
                cut = max(cut, t.hurt * seen * min(1f, part / 0.05f))
                has += t.worth * big(t.box.area, b.area) * ((shown - 0.6f) / 0.35f).coerceIn(0f, 1f) * 0.6f
            }
        }
        val rest = max(0.25f, best)
        return GIVES * ((1f - exp(-1.6f * has)) - 0.55f * (1f - exp(-1.6f * rest))) - HURTS * cut
    }

    /** What the frame is about, for the words on the screen. */
    fun subject(b: Box): String? = things.filter { b.overlap(it.box) > 0.9f * it.box.area }
        .maxByOrNull { it.worth * big(it.box.area, b.area) }?.takeIf { it.worth * big(it.box.area, b.area) > 0.2f }?.let { WORDS[it.name] ?: it.name }

    /** The space left between a thing and the nearest edge of the frame. Where the picture itself ends there, that's fine. */
    private fun room(t: Box, b: Box) = minOf(
        if (t.l < 0.01f) 1f else t.l - b.l, if (t.t < 0.01f) 1f else t.t - b.t,
        if (t.r > 0.99f) 1f else b.r - t.r, if (t.b > 0.99f) 1f else b.b - t.b,
    )

    private fun big(thing: Float, frame: Float) = min(1f, sqrt(thing / frame / 0.12f))
    private fun join(a: Box, b: Box) = Box(min(a.l, b.l), min(a.t, b.t), max(a.r, b.r), max(a.b, b.b))
    private fun gap(a: Box, b: Box) = max(max(a.l, b.l) - min(a.r, b.r), max(a.t, b.t) - min(a.b, b.b)).coerceAtLeast(0f)

    companion object {
        private const val SURE = 0.45f
        private const val GIVES = 0.8f
        private const val HURTS = 0.35f
        private const val TIGHT = 0.4f
        private val WORDS = mapOf("potted plant" to "plant", "dining table" to "table", "tv" to "screen", "cell phone" to "phone", "couch" to "sofa")
        private val PLAIN = floatArrayOf(0.4f, 0.7f)
        /** How nice it is in a photo, and how much it hurts to cut it. Big furniture may run out of the frame. */
        private val TASTE = mapOf(
            "person" to floatArrayOf(1f, 0.6f), "cat" to floatArrayOf(1f, 1f), "dog" to floatArrayOf(1f, 1f), "bird" to floatArrayOf(1f, 1f),
            "teddy bear" to floatArrayOf(0.8f, 0.9f), "potted plant" to floatArrayOf(0.8f, 0.8f), "vase" to floatArrayOf(0.8f, 0.9f),
            "cake" to floatArrayOf(0.85f, 0.8f), "pizza" to floatArrayOf(0.8f, 0.6f), "sandwich" to floatArrayOf(0.8f, 0.8f), "donut" to floatArrayOf(0.75f, 0.7f),
            "hot dog" to floatArrayOf(0.7f, 0.8f), "apple" to floatArrayOf(0.7f, 0.8f), "orange" to floatArrayOf(0.7f, 0.8f), "banana" to floatArrayOf(0.7f, 0.8f),
            "broccoli" to floatArrayOf(0.5f, 0.4f), "carrot" to floatArrayOf(0.5f, 0.4f),
            "cup" to floatArrayOf(0.65f, 0.9f), "wine glass" to floatArrayOf(0.7f, 0.9f), "bowl" to floatArrayOf(0.6f, 0.8f), "bottle" to floatArrayOf(0.4f, 0.8f),
            "couch" to floatArrayOf(0.65f, 0.55f), "chair" to floatArrayOf(0.55f, 0.7f), "bed" to floatArrayOf(0.55f, 0.45f), "dining table" to floatArrayOf(0.5f, 0.3f),
            "bench" to floatArrayOf(0.5f, 0.5f), "clock" to floatArrayOf(0.65f, 1f), "laptop" to floatArrayOf(0.5f, 0.8f), "umbrella" to floatArrayOf(0.6f, 0.7f),
            "book" to floatArrayOf(0.25f, 0.3f), "tv" to floatArrayOf(0.2f, 0.8f), "keyboard" to floatArrayOf(0.2f, 0.5f), "mouse" to floatArrayOf(0.1f, 0.4f),
            "remote" to floatArrayOf(0.05f, 0.4f), "cell phone" to floatArrayOf(0.15f, 0.5f), "backpack" to floatArrayOf(0.15f, 0.5f), "handbag" to floatArrayOf(0.2f, 0.5f),
            "suitcase" to floatArrayOf(0.2f, 0.5f), "microwave" to floatArrayOf(0.1f, 0.6f), "oven" to floatArrayOf(0.25f, 0.4f), "refrigerator" to floatArrayOf(0.1f, 0.4f),
            "sink" to floatArrayOf(0.2f, 0.5f), "toilet" to floatArrayOf(0f, 0.6f), "toaster" to floatArrayOf(0.3f, 0.7f), "hair drier" to floatArrayOf(0.05f, 0.5f),
            "toothbrush" to floatArrayOf(0.05f, 0.4f), "scissors" to floatArrayOf(0.15f, 0.5f), "knife" to floatArrayOf(0.15f, 0.3f), "fork" to floatArrayOf(0.15f, 0.3f),
            "spoon" to floatArrayOf(0.15f, 0.3f), "tie" to floatArrayOf(0f, 0f),
        )
    }
}
