package dev.hiddenshot.core

import kotlin.math.exp
import kotlin.math.hypot

/** Takes the photo by itself, once for each frame, when the phone points at the shot and holds still. One thread. */
class Auto {
    /** How far along it is, from 0 to 1. */
    var filled = 0f
        private set
    /** It's about to: someone only has to hold still. */
    var waiting = false
        private set

    /** There's a frame that has had no photo yet. */
    private var fresh = false
    private var from = 0L
    private var last = 0L
    private var x = 0f
    private var y = 0f
    /** Of the dot, in dp a second, evened out. */
    private var speed = 0f

    /** A new frame. There's a moment to look at it first. */
    fun renew(now: Long) {
        fresh = true
        from = now + LOOK
        filled = 0f
    }

    /** Someone took the photo. */
    fun used() {
        fresh = false
        filled = 0f
        waiting = false
    }

    /** The dot is at [x], [y], in dp. [ready] when it's in the ring and nothing else is in the way. True: shoot now. */
    fun see(ready: Boolean, x: Float, y: Float, now: Long): Boolean {
        val dt = (now - last).coerceIn(1, 100)
        if (last != 0L) speed += (hypot(x - this.x, y - this.y) * 1000 / dt - speed) * (1 - exp(-dt / 150f))
        last = now
        this.x = x
        this.y = y
        waiting = ready && fresh
        if (!waiting) { filled = 0f; return false }
        if (now < from || speed > STILL) return false
        filled += dt / FILL
        if (filled < 1f) return false
        used()
        return true
    }

    private companion object {
        /** In milliseconds. */
        const val LOOK = 1000L
        const val FILL = 900f
        const val STILL = 45f
    }
}
