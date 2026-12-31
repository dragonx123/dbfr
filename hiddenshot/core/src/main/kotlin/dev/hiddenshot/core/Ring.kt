package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * The ring in the middle of the live picture. Someone moves the phone until the dot, the middle of the frame, is in it.
 * Then it closes around the dot and stays there. All sizes are in dp, from the middle of the picture. One thread.
 */
class Ring {
    /** The dot is in it. */
    var met = false
        private set
    /** Where the ring is. */
    var x = 0f
        private set
    var y = 0f
        private set
    /** From 0, open and in the middle, to 1, closed around the dot. */
    var shut = 0f
        private set
    /** How far the circle has spread that shows that it has just closed. 1 when there's none. */
    var pulse = 1f
        private set
    /** How clearly to show which way the dot is. Close by it would touch the dot, and isn't needed. */
    var tick = 0f
        private set
    /** It has to be drawn again, also without a new picture. */
    val moving get() = pulse < 1f || shut != (if (met) 1f else 0f)

    private var last = 0L
    private var since = 0L

    /**
     * The dot is at [dx], [dy], and [seen] is how much of the frame is in the picture. Only a frame that's [free] can be
     * met: not one that glides, that's dragged or that's lost. [now] is in milliseconds. True when it closes right now.
     */
    fun see(dx: Float, dy: Float, seen: Float, free: Boolean, now: Long): Boolean {
        val far = hypot(dx, dy)
        val was = met
        // Not back and forth in a hand that shakes.
        met = free && if (was) far <= LOOSE && seen >= 0.9f else far <= RADIUS && seen >= 0.98f
        val closes = met && !was
        if (closes) since = now
        pulse = if (met) min((now - since) / PULSE, 1f) else 1f
        val goal = if (met) 1f else 0f
        shut += (goal - shut) * (1 - exp(-(now - last).coerceIn(0, 50) / 60f))
        if (abs(goal - shut) < 0.01f) shut = goal
        last = now
        x = dx * shut
        y = dy * shut
        tick = min((far - 38) / 10, 1 - shut).coerceIn(0f, 1f)
        return closes
    }

    /** There's no frame. */
    fun reset() {
        met = false
        x = 0f
        y = 0f
        shut = 0f
        pulse = 1f
        tick = 0f
    }

    companion object {
        const val RADIUS = 17f
        private const val LOOSE = 30f
        private const val PULSE = 450f
    }
}
