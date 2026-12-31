package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * Zooming with two fingers. The camera answers late and in steps, so the screen goes first: it enlarges the picture
 * itself, by what the camera hasn't done yet. For that it has to know the zoom each picture was taken with. Any thread.
 */
class Zoom {
    /** How far the fingers want it. */
    @get:Synchronized
    var want = 1f
        private set
    /** How far the camera can zoom. */
    @get:Synchronized
    var most = 1f
        private set
    private var pinching = false
    /** What the camera was last asked for. */
    private var asked = 1f
    /** What's on the screen: it follows [want] smoothly. */
    private var seen = 1f
    private var drawn = 0L

    private class Taken(val time: Long, val zoom: Float)
    private val taken = ArrayDeque<Taken>()

    /** The picture was still growing or shrinking when it was last drawn, and has to be drawn again. */
    @get:Synchronized
    var moving = false
        private set

    /** For a camera that has just opened, and can zoom up to [most]. */
    @Synchronized
    fun reset(most: Float) {
        this.most = max(1f, most)
        want = 1f
        seen = 1f
        moving = false
        asked = 1f
        pinching = false
        taken.clear()
    }

    /** The fingers moved apart by this [factor], or together when it's under 1. */
    @Synchronized
    fun by(factor: Float) {
        pinching = true
        want = (want * factor).coerceIn(1f, most)
    }

    /** Goes [there] by itself. Fingers come first. */
    @Synchronized
    fun to(there: Float) { if (!pinching) want = there.coerceIn(1f, most) }

    /** The fingers are off. */
    @Synchronized
    fun rest() { pinching = false }

    /** What to ask of the camera, which is at [now]. In small steps, or the frame would lose the scene. */
    @Synchronized
    fun ask(now: Float): Float {
        // A bit wider than the screen, so there's something to show when the fingers come together.
        val to = if (pinching) max(1f, want / SPARE) else want
        return to.coerceIn(now / STEP, now * STEP).also { asked = it }
    }

    /** The picture of this [time] was taken with this [zoom]. A later answer for the same picture is a better one. */
    @Synchronized
    fun took(time: Long, zoom: Float) {
        taken.removeAll { it.time == time }
        val i = taken.indexOfLast { it.time < time } + 1
        taken.add(i, Taken(time, zoom))
        while (taken.size > KEPT) taken.removeFirst()
    }

    /**
     * The zoom of the picture of this [time]. A busy phone reports late, and then the last report says nothing about
     * this picture. What the camera was asked for is closer.
     */
    @Synchronized
    fun had(time: Long): Float =
        taken.lastOrNull { it.time <= time + SAME && it.time > time - OLD }?.zoom ?: asked

    /** The picture of this [time] has all the zoom that the fingers asked for. */
    @Synchronized
    fun caughtUp(time: Long) = abs(had(time) / want - 1) < 0.002f

    /** The same, but as near as the frame needs it to be found again in a photo. */
    @Synchronized
    fun close(time: Long) = abs(had(time) / want - 1) < 0.02f

    /** How much to enlarge the picture of this [time], when it's drawn at [clock]. Both in nanoseconds. */
    @Synchronized
    fun scale(time: Long, clock: Long): Float {
        val dt = ((clock - drawn) / 1e9f).coerceIn(0f, 0.05f)
        drawn = clock
        val was = seen
        seen *= (want / seen).pow(1 - exp(-dt / LAG))
        if (abs(want / seen - 1) < 0.0005f) seen = want
        // The camera hasn't got anything wider yet. Once it does, the screen goes on from here, without a jump.
        seen = max(seen, had(time))
        moving = seen != was
        return over(time)
    }

    /** How much larger than the camera made it the picture of this [time] is on the screen. */
    @Synchronized
    fun over(time: Long): Float =
        // Never smaller than the picture: there's nothing around it.
        max(1f, seen / had(time)).let { if (it < 1.0005f) 1f else it }

    private companion object {
        const val SPARE = 1.3f
        const val STEP = 1.12f
        /** Seconds. Takes the shake out of the fingers, and is too short to notice. */
        const val LAG = 0.045f
        /** Nanoseconds. Closer than this is the same picture. */
        const val SAME = 4_000_000L
        /** Nanoseconds. Longer ago than this, a report is about another picture. */
        const val OLD = 250_000_000L
        const val KEPT = 30
    }
}
