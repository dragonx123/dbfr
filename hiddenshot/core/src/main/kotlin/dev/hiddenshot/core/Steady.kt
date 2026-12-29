package dev.hiddenshot.core

import kotlin.math.abs

/**
 * Waits for a good moment: the phone has just been tapped, so it shakes, and one picture taken right then is often
 * blurred. This watches for a second or so and points out the sharpest picture of the view it ends on.
 */
class Steady {
    enum class Step { WAIT, BEST, DONE }

    private var start = -1L
    private var before: FloatArray? = null
    private var top = 0f
    private var still = 0

    /** [time] is in nanoseconds. BEST: keep this picture. DONE: use the last one kept. */
    fun add(img: Img, time: Long): Step {
        if (start < 0) start = time
        val now = img.shrunk(img.w / 8, img.h / 8).y
        val was = before
        before = now
        var moved = 0f
        if (was != null && was.size == now.size) {
            for (i in now.indices) moved += abs(now[i] - was[i])
            moved /= now.size
        }
        still = if (was != null && moved < CALM) still + 1 else 0
        if (moved > AWAY) top = 0f // another view: what was kept is no longer what the camera sees
        val spent = time - start
        if (top > 0f && (spent > LEAST && still >= 5 || spent > MOST)) return Step.DONE
        val value = sharp(img) / (1f + moved / CALM)
        if (value <= top) return Step.WAIT
        top = value
        return Step.BEST
    }

    private fun sharp(img: Img): Float {
        var sum = 1e-3f
        for (y in 2 until img.h - 2 step 2) for (x in 2 until img.w - 2 step 2) {
            val i = y * img.w + x
            sum += abs(4 * img.y[i] - img.y[i - 1] - img.y[i + 1] - img.y[i - img.w] - img.y[i + img.w])
        }
        return sum / (img.w * img.h / 4)
    }

    private companion object {
        const val LEAST = 1_000_000_000L
        const val MOST = 2_500_000_000L
        const val CALM = 3f
        const val AWAY = 14f
    }
}
