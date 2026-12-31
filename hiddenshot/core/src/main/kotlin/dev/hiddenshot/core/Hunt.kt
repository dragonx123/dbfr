package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.max

/** What the screen shows: the frame's place now, and whether it's still stuck to the scene. */
data class Aim(val idea: Idea, val box: Box, val holding: Boolean) {
    /** The same frame on a screen that shows the picture [k] times as large. */
    fun enlarged(k: Float) = if (k == 1f) this else copy(box = box.enlarged(k))
}

/** All the shots in one picture, upright, to pick from. [keys] are the same ideas the way the camera has them. */
class Choices(val scene: Img, val ideas: List<Idea>, val keys: List<Idea> = ideas)

/**
 * A search through a live camera view. Pictures come in the way the screen shows them.
 *
 * A search takes its time: [look] starts it, [watch] waits for a steady, sharp picture, [question] hands that picture
 * over, and once someone has worked out the ideas (on any thread), [answer] puts the frame where the shot is by then.
 *
 * It can also scan ahead, before anyone asks: [ahead] starts such a search, [keep] puts the answer aside, and [take]
 * shows it at once when it's wanted.
 */
class Hunt {
    private var tracker: Tracker? = null
    private var ideas: List<Idea> = emptyList()
    private var at = 0
    private val shown = ArrayList<Box>()
    /** The picture the ideas are from, and the quarter turns that make it upright. */
    private var scene: Pair<Img, Int>? = null
    /** The last second or so, to match a photo to the moment it was taken. */
    private class Moment(val time: Long, val idea: Idea, val tracker: Tracker)
    private val trail = ArrayDeque<Moment>()

    /** A place someone tapped, as it was in the first picture of the tracker it's kept with. */
    private var pin: Pair<Tracker, Box>? = null

    private var steady: Steady? = null
    private var kept: Kept? = null
    private var asked: Question? = null
    /** The best picture so far, what was already shown in it, and where it has gone since. */
    private class Kept(val img: Img, val avoid: List<Box>, val tracker: Tracker) {
        /** False for a view with nothing to hold on to, like a blank wall. */
        val held = tracker.holding
        /** The camera has moved on to something else. */
        val gone get() = held && (!tracker.holding || tracker.now(Box.FULL).iou(Box.FULL) < 0.6f)
    }

    private var patient = false
    private var ready: Ready? = null
    /** Ideas that were worked out before anyone asked. */
    private class Ready(val kept: Kept, val turn: Int, val found: List<Idea>) {
        /** When the first picture after the scan came. A slow phone gets its pause too. */
        var since = -1L
    }

    /** What's worth framing in [img]? It's upright, and so are the frames to [avoid]: they were shown before. */
    class Question(val img: Img, val avoid: List<Box>, internal val turn: Int) {
        /** Takes a while. Any thread will do. */
        fun ideas(faces: List<Box> = emptyList(), seen: List<Seen> = emptyList()): List<Idea> =
            // Everything has been shown: go round again.
            Finder.find(img, faces, avoid, seen = seen).ifEmpty { if (avoid.isEmpty()) emptyList() else Finder.find(img, faces, seen = seen) }
    }

    val aim: Aim? get() = tracker?.let { Aim(ideas[at], it.box, it.holding || now - held < BLINK) }
    /** The time of the last picture, and of the last one the frame was found in. */
    private var now = 0L
    private var held = 0L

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

    /** The shots that were found with the one on the screen. Null without a frame. */
    fun choices(): Choices? {
        val (img, turn) = scene ?: return null
        val keys = ideas.filter { it.kind != Kind.YOURS }
        return Choices(img.turned(turn), keys.map { it.copy(box = it.box.turned(turn)) }, keys)
    }

    /** One of the [choices]. It may be out of view by now. Null when they're from an older search. */
    fun pick(key: Idea): Aim? {
        val t = tracker ?: return null
        val i = ideas.indexOf(key)
        if (i < 0) return null
        // Whatever was being looked for isn't needed any more.
        steady = null
        kept = null
        asked = null
        at = i
        t.aim(ideas[i].box)
        trail.clear()
        return aim
    }

    /**
     * Someone moved the frame by hand: [idea] is where they want it in [img], the newest picture. From here on it
     * sticks to that part of the scene. Null when there's no frame.
     */
    fun fix(img: Img, idea: Idea): Aim? {
        val t = tracker ?: return null
        if (t.holding || t.track(img)) {
            t.aimHere(idea.box)
            // The ideas that are left still come after this one.
            ideas = ideas.take(at + 1) + idea.copy(box = t.home) + ideas.drop(at + 1)
            at++
        } else {
            // The old view is gone, and the other ideas with it.
            tracker = Tracker(img, idea.box)
            scene = img to 0
            ideas = listOf(idea)
            at = 0
            shown.clear()
        }
        shown += ideas[at].box
        trail.clear()
        return aim
    }

    /** Starts a search. The frame there is now stays until the answer comes. */
    fun look() {
        ready = null
        start(false)
    }

    private fun start(quietly: Boolean) {
        patient = quietly
        steady = Steady(!quietly)
        kept = null
        asked = null
    }

    /** Scans ahead when there's no frame and no fresh answer. Call it for every picture; it mostly does nothing. */
    fun ahead(time: Long, turn: Int) {
        if (tracker != null || steady != null || asked != null) return
        val r = ready
        if (r != null && r.since < 0) r.since = time
        val age = if (r == null) 0L else time - r.since
        if (r == null || r.turn != turn || r.kept.gone || age > OLD || age > OLD / 5 && !r.kept.held) start(true)
    }

    /** Puts the answer aside until it's wanted. */
    fun keep(q: Question, found: List<Idea>) {
        val k = kept
        if (!expects(q) || k == null) return
        ready = Ready(k, q.turn, found)
        kept = null
        asked = null
    }

    /** The answer that was put aside, if it still fits what the camera sees. */
    fun take(turn: Int): Aim? {
        val r = ready ?: return null
        val t = r.kept.tracker
        if (r.turn != turn || r.kept.gone || !t.holding) return null
        // What has slid out of view since comes last.
        val (here, off) = r.found.partition { t.now(it.box.turned(-turn)).visible() > 0.97f }
        return if (here.isEmpty()) null else show(r.kept, turn, here + off)
    }

    /** Someone is waiting: hurries the search that's going on, or starts one. */
    fun soon() {
        val s = steady
        if (s != null) { patient = false; s.hurry() } else if (asked == null || kept?.gone != false) look()
    }

    /**
     * While searching, each camera picture goes through here. Null when there's no search waiting for one. [zoom] is how
     * much the camera zoomed since the last picture.
     */
    fun watch(img: Img, time: Long, zoom: Float = 1f): Steady.Step? {
        ready?.kept?.tracker?.track(img, zoom)
        val s = steady
        if (s == null) {
            if (asked != null) kept?.tracker?.track(img, zoom)
            return null
        }
        val step = s.add(img, time)
        if (step == Steady.Step.BEST) {
            val t = tracker?.takeIf { it.holding }
            kept = Kept(img, if (t == null) emptyList() else shown.map { t.now(it) }, Tracker(img, Box.FULL))
        } else kept?.tracker?.track(img, zoom)
        // A slow turn never looks like a jump, but what was kept is out of date all the same.
        if (patient && kept?.gone == true) { start(true); return Steady.Step.WAIT }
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
        return show(k, q.turn, found)
    }

    private fun show(k: Kept, turn: Int, found: List<Idea>): Aim? {
        val seen = k.avoid
        stop()
        if (found.isEmpty()) return null
        ideas = found.map { it.copy(box = it.box.turned(-turn)) }
        shown += seen
        shown += ideas.map { it.box }
        scene = k.img to turn
        tracker = k.tracker.also { it.aim(ideas[0].box) }
        return aim
    }

    /** Follows the frame into the next camera picture, taken at [time]. [zoom] is how much the camera zoomed since the last. */
    fun follow(img: Img, time: Long, zoom: Float = 1f): Aim? {
        val t = tracker ?: return null
        now = time
        if (t.track(img, zoom)) held = time
        trail.addLast(Moment(time, ideas[at], t.copy()))
        while (trail.size > 24) trail.removeFirst()
        return aim
    }

    /** Holds on to [box] in the newest picture, for as long as there's a frame on this scene. */
    fun pin(box: Box) { pin = tracker?.takeIf { it.holding }?.let { it to it.first(box) } }

    /** Where that is now. */
    fun pinned(): Box? = pin?.takeIf { (t, _) -> t === tracker && t.holding }?.let { (t, b) -> t.now(b) }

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
        ready = null
        steady = null
        kept = null
        asked = null
        tracker = null
        pin = null
        scene = null
        ideas = emptyList()
        at = 0
        shown.clear()
        trail.clear()
    }

    private companion object {
        /** People walk in and light changes, so a view that stays put is scanned again after a while. In nanoseconds. */
        const val OLD = 10_000_000_000L
        /** Losing the scene for a moment, in a blur or behind something that moves, isn't losing the shot. */
        const val BLINK = 700_000_000L
    }
}

/** Finds the frame inside the finished photo. Call it on the same thread as the [Hunt]. */
fun interface Cutter { fun cut(still: Img, time: Long): Box }

object Guide {
    /**
     * One short instruction. [box] is in the upright picture. [met] when its middle is in the [Ring], [crooked] when the
     * phone is, and [auto] when the photo is about to be taken by itself. Someone who is [learning] hears more, and with a
     * [selfie], which is a mirror, there's no left and right. With [zooms] a touch on the frame gets closer,
     * and [nearing] is after that touch.
     */
    fun say(
        box: Box, holding: Boolean, met: Boolean, crooked: Boolean, auto: Boolean,
        selfie: Boolean = false, learning: Boolean = false, zooms: Boolean = false, nearing: Boolean = false,
    ): String {
        if (!holding) return "Lost it. Point back at the shot"
        val dx = box.cx - 0.5f
        val dy = box.cy - 0.5f
        if (!met) {
            if (box.visible() < 0.98f && max(abs(dx), abs(dy)) <= 0.05f) return "Step back a little"
            if (selfie) return "Bring the dot into the ring"
            val way = if (abs(dx) > abs(dy)) (if (dx > 0) "Turn right" else "Turn left") else (if (dy > 0) "Tilt down" else "Tilt up")
            if (nearing) return "$way to zoom in"
            return if (learning) "$way until the dot is in the ring" else way
        }
        if (crooked) return "Straighten the phone"
        if (auto) return "Hold still"
        if (max(box.w, box.h) < 0.6f) return if (zooms) "Tap the frame to zoom in, or shoot now" else "Step closer, or shoot now"
        return if (learning) "That's it. Press the round button" else "That's it. Shoot"
    }
}
