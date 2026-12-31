package dev.hiddenshot.core

import kotlin.math.min

/**
 * Where the frame is, for the picture taken at any moment.
 *
 * The tracker gives one answer per camera picture, a little after that picture came. Drawn as they come, the frame is
 * always one picture behind, and trails when the phone moves. So the screen draws the frame together with the picture
 * it belongs to: [add] takes in each answer, [next] says which picture is ready to be shown, and [at] gives the place
 * for a picture by its time. For a picture the tracker hasn't answered yet, it goes by how the frame was moving.
 */
class Glue {
    /** [exact] when it comes from the tracker's answers and not from guessing ahead. */
    class Place(val box: Box, val exact: Boolean)

    private class Past(val time: Long, val box: Box)
    private val past = ArrayDeque<Past>()
    /** A second's worth of movement, for each edge. */
    private val speed = FloatArray(4)

    @Synchronized
    fun reset() = past.clear()

    /** Takes in the tracker's [box] for the picture taken at [time], in nanoseconds. */
    @Synchronized
    fun add(box: Box, time: Long) {
        val last = past.lastOrNull()
        val dt = if (last == null) 0f else (time - last.time) / 1e9f
        if (last == null || dt <= 0f || dt > SILENCE) {
            speed.fill(0f)
            past.clear()
        } else {
            val was = edges(last.box); val now = edges(box)
            // A jump, like finding the scene again, says nothing about how fast the phone moves.
            for (i in 0..3) speed[i] += LEARN * ((now[i] - was[i]).coerceIn(-JUMP, JUMP) / dt - speed[i])
        }
        past.addLast(Past(time, box))
        while (past.size > KEPT) past.removeFirst()
    }

    /** Where the frame is in the picture taken at [time]. Null before the first answer. */
    @Synchronized
    fun at(time: Long): Place? {
        val last = past.lastOrNull() ?: return null
        val ahead = (time - last.time) / 1e9f
        if (ahead > 0f) {
            // The same picture, clocks that don't agree, or a long silence: stay where it was.
            if (ahead < SAME || ahead > GAP) return Place(last.box, ahead < SAME)
            val b = edges(last.box)
            return Place(Box(b[0] + speed[0] * ahead, b[1] + speed[1] * ahead, b[2] + speed[2] * ahead, b[3] + speed[3] * ahead), false)
        }
        if (ahead < -GAP - (last.time - past.first().time) / 1e9f) return Place(last.box, false)
        val after = past.first { it.time >= time }
        val before = past.lastOrNull { it.time < time } ?: return Place(after.box, true)
        if (after.time - time < SAME * 1e9f) return Place(after.box, true)
        if (time - before.time < SAME * 1e9f) return Place(before.box, true)
        // A picture the tracker skipped lies between two it didn't.
        val k = (time - before.time).toFloat() / (after.time - before.time)
        val a = edges(before.box); val b = edges(after.box)
        return Place(Box(a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k, a[3] + (b[3] - a[3]) * k), true)
    }

    /**
     * Which of the last [pictures], given by their times, goes on the screen next, after the one [shown] there now.
     *
     * A picture waits until its own frame is known, which takes a moment. When several are ready they go one by one, so
     * the movement stays even. When the tracker can't keep up, the newest picture goes on without waiting.
     */
    @Synchronized
    fun next(pictures: Collection<Long>, shown: Long): Long {
        val newest = pictures.max()
        // In the dark a camera gives fewer pictures, so there it's counted in pictures.
        val oldest = min(newest - (LATE * 1e9f).toLong(), pictures.sortedDescending().getOrElse(2) { newest })
        val ready = pictures.filter { it > shown && it >= oldest && at(it)?.exact == true }
        if (ready.isNotEmpty()) return ready.min()
        // Nothing new is ready. Wait with the picture that's there, but only while an answer is really on its way.
        val answered = past.lastOrNull()?.time ?: return newest
        return if (shown in pictures && shown >= oldest && answered in oldest..newest) shown else newest
    }

    private fun edges(b: Box) = floatArrayOf(b.l, b.t, b.r, b.b)

    private companion object {
        const val LEARN = 0.6f
        /** More of the view than a hand moves between two pictures. */
        const val JUMP = 0.05f
        /** Seconds. Two pictures closer than this are the same picture. */
        const val SAME = 0.004f
        /** Seconds. Further ahead than this, a guess is worth nothing. */
        const val GAP = 0.25f
        /** Seconds. After this long without an answer, it starts afresh. */
        const val SILENCE = 0.8f
        const val KEPT = 12
        /** Seconds a picture may wait for its frame. */
        const val LATE = 0.15f
    }
}
