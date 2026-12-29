package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.max

/** What the screen shows: the frame's place now, and whether it's still stuck to the scene. */
data class Aim(val idea: Idea, val box: Box, val holding: Boolean)

/**
 * A search through a live camera view. Pictures come in the way the screen shows them.
 *
 * A search takes its time: [look] starts it, [watch] waits for a steady, sharp picture, [question] hands that picture
 * over, and once someone has worked out the ideas (on any thread), [answer] puts the frame where the shot is by then.
 */
class Hunt {
    private var tracker: Tracker? = null
    private var ideas: List<Idea> = emptyList()
    private var at = 0
    private val shown = ArrayList<Box>()
    /** The last second or so, to match a photo to the moment it was taken. */
    private class Moment(val time: Long, val idea: Idea, val tracker: Tracker)
    private val trail = ArrayDeque<Moment>()

    private var steady: Steady? = null
    private var kept: Kept? = null
    private var asked: Question? = null
    /** The best picture so far, what was already shown in it, and where it has gone since. */
    private class Kept(val img: Img, val avoid: List<Box>, val tracker: Tracker)

    /** What's worth framing in [img]? It's upright, and so are the frames to [avoid]: they were shown before. */
    class Question(val img: Img, val avoid: List<Box>, internal val turn: Int) {
        /** Takes a while. Any thread will do. */
        fun ideas(faces: List<Box> = emptyList(), seen: List<Seen> = emptyList()): List<Idea> =
            // Everything has been shown: go round again.
            Finder.find(img, faces, avoid, seen = seen).ifEmpty { if (avoid.isEmpty()) emptyList() else Finder.find(img, faces, seen = seen) }
    }

    val aim: Aim? get() = tracker?.let { Aim(ideas[at], it.box, it.holding) }

    /** The next idea for the same scene. Null when the view has moved on or the ideas ran out: time for a new [look]. */
    fun next(): Aim? {
        val t = tracker ?: return null
        if (!t.holding) return null
        for (i in at + 1 until ideas.size) {
            if (t.now(ideas[i].box).visible() > 0.97f) {
                at = i
                t.aim(ideas[i].box)
                trail.clear()
                return aim
            }
        }
        return null
    }

    /** Starts a search. The frame there is now stays until the answer comes. */
    fun look() {
        steady = Steady()
        kept = null
        asked = null
    }

    /** While searching, each camera picture goes through here. Null when there's no search waiting for one. */
    fun watch(img: Img, time: Long): Steady.Step? {
        val s = steady
        if (s == null) {
            if (asked != null) kept?.tracker?.track(img)
            return null
        }
        val step = s.add(img, time)
        if (step == Steady.Step.BEST) {
            val t = tracker?.takeIf { it.holding }
            kept = Kept(img, if (t == null) emptyList() else shown.map { t.now(it) }, Tracker(img, Box.FULL))
        } else kept?.tracker?.track(img)
        if (step == Steady.Step.DONE) steady = null
        return step
    }

    /** After DONE. [turn] says how many quarter turns clockwise make the picture upright, for a phone held sideways. */
    fun question(turn: Int): Question? = kept?.let { k ->
        Question(k.img.turned(turn), k.avoid.map { it.turned(turn) }, turn).also { asked = it }
    }

    /** False once the search was stopped, or another one began. */
    fun expects(q: Question) = q === asked

    /** Null when nothing stands out. */
    fun answer(q: Question, found: List<Idea>): Aim? {
        val k = kept
        if (!expects(q) || k == null) return aim
        val seen = k.avoid
        stop()
        if (found.isEmpty()) return null
        ideas = found.map { it.copy(box = it.box.turned(-q.turn)) }
        shown += seen
        shown += ideas.map { it.box }
        tracker = k.tracker.also { it.aim(ideas[0].box) }
        return aim
    }

    /** Follows the frame into the next camera picture, taken at [time]. */
    fun follow(img: Img, time: Long): Aim? {
        val t = tracker ?: return null
        t.track(img)
        trail.addLast(Moment(time, ideas[at], t.copy()))
        while (trail.size > 24) trail.removeFirst()
        return aim
    }

    /** Remembers where the frame is, to cut the full-size photo that's about to be taken. */
    fun cutter(): Cutter? {
        val now = tracker?.copy() ?: return null
        val idea = ideas[at]
        return Cutter { still, time -> cut(now, idea, still, time) }
    }

    private fun cut(atTap: Tracker, idea: Idea, still: Img, time: Long): Box {
        // Start from the camera picture closest in time to the photo, then line up with the photo itself.
        val near = trail.filter { it.idea == idea }.minByOrNull { abs(it.time - time) }?.tracker?.copy() ?: atTap.copy()
        val before = near.box
        val box = if (near.track(still)) near.box else before
        return box.clipped()
    }

    fun stop() {
        steady = null
        kept = null
        asked = null
        tracker = null
        ideas = emptyList()
        at = 0
        shown.clear()
        trail.clear()
    }
}

/** Finds the frame inside the finished photo. Call it on the same thread as the [Hunt]. */
fun interface Cutter { fun cut(still: Img, time: Long): Box }

object Guide {
    /** One short instruction. [box] is in the upright picture. */
    fun say(box: Box, holding: Boolean): String {
        if (!holding) return "Lost it. Point back at the shot"
        val dx = box.cx - 0.5f
        val dy = box.cy - 0.5f
        val off = box.visible() < 0.98f
        if (off || max(abs(dx), abs(dy)) > 0.1f) {
            return if (abs(dx) > abs(dy)) (if (dx > 0) "Turn right" else "Turn left")
            else (if (dy > 0) "Tilt down" else "Tilt up")
        }
        if (max(box.w, box.h) < 0.6f) return "Step closer, or shoot now"
        return "That's it. Shoot"
    }
}
