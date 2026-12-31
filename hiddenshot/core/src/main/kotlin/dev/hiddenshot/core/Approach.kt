package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Zooms in on the frame once someone touches it, until it fills the screen. The camera only zooms in on the middle, so for a
 * frame at the side it goes on while the phone turns there. The whole frame always stays on the screen. Any thread.
 */
class Approach {
    private enum class State { OFF, IN, PAUSED, OUT }
    private var state = State.OFF
    /** The zoom from before. */
    private var back = 1f
    private var want = 1f
    /** How fast it goes: the logarithm of the zoom, for each second. */
    private var speed = 0f
    /** It's where it should be, and stays there for as long as that's about right. */
    private var there = false
    private var last = 0L
    private var seen = 0L

    /** It's nearer than before, and can go back. */
    @get:Synchronized
    val near get() = (state == State.IN || state == State.PAUSED) && want > back * 1.05f

    /** It follows the frame. */
    @get:Synchronized
    val going get() = state == State.IN

    /** Someone touched the frame, and the zoom is at [now]. */
    @Synchronized
    fun start(now: Float) {
        if (state == State.OFF) { back = now; want = now }
        if (state != State.IN) rest(State.IN)
        // The first picture after this decides whether there's a frame.
        seen = 0
    }

    /** Someone changes the frame by hand. It stays this near. */
    @Synchronized
    fun pause() { if (state == State.IN) rest(State.PAUSED) }

    /** Back to the zoom from before. */
    @Synchronized
    fun leave() { if (state != State.OFF) rest(State.OUT) }

    /** Someone zooms by hand. */
    @Synchronized
    fun stop() = rest(State.OFF)

    private fun rest(next: State) { state = next; speed = 0f; there = false }

    /**
     * The zoom to go to now, from [want]. The frame is at [box] in the picture of [time], in nanoseconds, which has the zoom
     * [had]. Null when it's lost. The camera can zoom up to [most].
     */
    @Synchronized
    fun step(box: Box?, had: Float, want: Float, most: Float, time: Long): Float {
        this.want = want
        val dt = ((time - last) / 1e9f).coerceIn(0f, 0.05f)
        last = time
        if (state == State.OFF || state == State.PAUSED) return want
        if (box != null || seen == 0L) seen = time
        val goal = when {
            state == State.OUT || time - seen > LOST -> back
            box == null -> { speed = 0f; return want }
            else -> (had * fit(box)).coerceIn(back, MOST.coerceIn(back, maxOf(back, most)))
        }
        val far = ln(goal / want)
        // A hand always shakes a little.
        if (there && abs(far) < SLACK) return want
        there = false
        speed += ((far * 4).coerceIn(-FASTEST, FASTEST) - speed).coerceIn(-PULL * dt, PULL * dt)
        val step = speed * dt
        if (abs(far) < 0.004f || abs(step) >= abs(far) && step * far > 0) {
            there = true
            speed = 0f
            if (state == State.OUT) state = State.OFF
            this.want = goal
            return goal
        }
        this.want = want * exp(step)
        return this.want
    }

    /** How many times larger the picture can get with all of [b] on the screen, and a little room around it. */
    private fun fit(b: Box): Float = ROOM / maxOf(abs(b.l - 0.5f), abs(b.r - 0.5f), abs(b.t - 0.5f), abs(b.b - 0.5f)).coerceAtLeast(0.01f)

    companion object {
        /** Closer than this only shows how the camera makes up what it can't see. */
        const val MOST = 5f
        private const val ROOM = 0.46f
        /** With this much too much zoom the frame would just touch the edge of the screen. */
        private const val SLACK = 0.08f
        private const val FASTEST = 1f
        private const val PULL = 3.5f
        /** Nanoseconds. After this it goes back out, where the frame is easier to find. */
        private const val LOST = 1_000_000_000L
    }
}
