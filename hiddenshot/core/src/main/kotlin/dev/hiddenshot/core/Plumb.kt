package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Whether the phone is held straight, from where down is. One thread. */
class Plumb {
    /** How far it's turned from straight, clockwise, in degrees. 0 when there's nothing to say about it. */
    var lean = 0f
        private set
    /** 1 when it's held sideways, so that level runs along its long side. */
    var quarter = 0
        private set
    /** It could be straighter. Not when it's far off, because then it's on purpose. */
    var crooked = false
        private set

    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var last = 0L
    private var steep = false

    /** What the phone feels along its short side, its long side, and out of its screen, at [time] in nanoseconds. */
    fun feel(x: Float, y: Float, z: Float, time: Long) {
        // Evens out a hand that shakes. The first one counts in full.
        val k = if (last == 0L) 1f else 1 - exp(-(time - last).coerceIn(0, 1_000_000_000) / 200e6f)
        last = time
        this.x += (x - this.x) * k
        this.y += (y - this.y) * k
        this.z += (z - this.z) * k
        val across = hypot(this.x, this.y)
        // Pointing well down or up, the horizon is out of the picture. Then it's the things on the table that should look
        // straight, and where down is says nothing about those.
        val all = sqrt(across * across + this.z * this.z)
        steep = across < (if (steep) LEVEL else STEEP) * all
        if (steep) return none()
        val turned = Math.toDegrees(atan2(-this.x, this.y).toDouble()).toFloat()
        val side = (turned / 90).roundToInt()
        lean = turned - 90 * side
        quarter = Math.floorMod(side, 2)
        if (abs(lean) > MEANT) return none()
        crooked = abs(lean) > if (crooked) 1f else 2f
    }

    private fun none() {
        lean = 0f
        crooked = false
    }

    private companion object {
        const val MEANT = 20f
        /** More than 35 degrees down or up, and less than 30 again. */
        const val STEEP = 0.819f
        const val LEVEL = 0.866f
    }
}
