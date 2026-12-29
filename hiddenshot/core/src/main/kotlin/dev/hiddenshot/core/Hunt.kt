package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.max

/** What the screen shows: the frame's place now, and whether it's still stuck to the scene. */
data class Aim(val idea: Idea, val box: Box, val holding: Boolean)

/**
 * A search through a live camera view. Pictures come in the way the screen shows them; [turn] says how
 * many quarter turns clockwise make them upright, for a phone held sideways.
 */
class Hunt(private val faces: (Img) -> List<Box> = { emptyList() }) {
    private var tracker: Tracker? = null
    private var ideas: List<Idea> = emptyList()
    private var at = 0
    private val shown = ArrayList<Box>()
    /** The last second or so, to match a photo to the moment it was taken. */
    private class Moment(val time: Long, val idea: Idea, val tracker: Tracker)
    private val trail = ArrayDeque<Moment>()

    val aim: Aim? get() = tracker?.let { Aim(ideas[at], it.box, it.holding) }

    /** Starts over on this picture. Null when nothing stands out. */
    fun find(img: Img, turn: Int): Aim? {
        shown.clear()
        return search(img, turn)
    }

    /** The next idea for the same scene, or a fresh look when the view has moved on or the ideas ran out. */
    fun another(img: Img, turn: Int): Aim? {
        val t = tracker ?: return find(img, turn)
        if (t.holding) {
            for (i in at + 1 until ideas.size) {
                if (t.now(ideas[i].box).visible() > 0.97f) {
                    at = i
                    t.aim(ideas[i].box)
                    trail.clear()
                    return aim
                }
            }
            val seen = shown.map { t.now(it) }
            shown.clear()
            shown += seen
        } else shown.clear()
        // Everything has been shown: go round again.
        return search(img, turn) ?: find(img, turn)
    }

    private fun search(img: Img, turn: Int): Aim? {
        val up = img.turned(turn)
        val found = Finder.find(up, faces(up), shown.map { it.turned(turn) })
            .map { it.copy(box = it.box.turned(-turn)) }
        if (found.isEmpty()) { stop(); return null }
        ideas = found
        at = 0
        shown += found.map { it.box }
        trail.clear()
        tracker = Tracker(img, found[0].box)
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
