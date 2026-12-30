package dev.hiddenshot.core

import kotlin.math.max
import kotlin.math.min

/** What a finger has hold of: a corner, a side, or the whole frame. -1 is left or top, 1 is right or bottom. */
class Grip private constructor(private val across: Int, private val down: Int) {
    /** The frame after the finger moved by [dx], [dy]. [box] is the frame as it was when the finger came down. */
    fun drag(box: Box, dx: Float, dy: Float): Box {
        val (l, r) = pull(box.l, box.r, dx, across)
        val (t, b) = pull(box.t, box.b, dy, down)
        return Box(l, t, r, b)
    }

    private fun pull(from: Float, to: Float, by: Float, side: Int): Pair<Float, Float> {
        if (across == 0 && down == 0) {
            val size = min(1f, to - from)
            val at = (from + by).coerceIn(0f, 1f - size)
            return at to at + size
        }
        // The app's own idea can be smaller. It may stay so, but not shrink.
        val least = min(LEAST, to - from)
        val a = from.coerceIn(0f, 1f - least)
        val b = to.coerceIn(a + least, 1f)
        return when (side) {
            -1 -> (from + by).coerceIn(0f, b - least) to b
            1 -> a to (to + by).coerceIn(a + least, 1f)
            else -> a to b
        }
    }

    companion object {
        /** The smallest a side can be made, as a part of the picture. Any smaller, and the photo turns out blurry. */
        const val LEAST = 0.2f

        /** What's under a finger at [x], [y]. It may miss an edge by [nearX] or [nearY]. Null when it's off the frame. */
        fun on(box: Box, x: Float, y: Float, nearX: Float, nearY: Float): Grip? {
            val across = side(box.l, box.r, x, nearX) ?: return null
            val down = side(box.t, box.b, y, nearY) ?: return null
            return Grip(across, down)
        }

        private fun side(from: Float, to: Float, at: Float, near: Float): Int? {
            // The middle of a small frame has to stay free, or it couldn't be moved.
            val inside = min(near, max(0f, to - from) / 3)
            return when {
                at < from - near || at > to + near -> null
                at < from + inside -> -1
                at > to - inside -> 1
                else -> 0
            }
        }
    }
}
