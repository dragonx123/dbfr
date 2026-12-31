package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.sqrt

/** The place someone tapped, at [x], [y] in the picture: that's what should be sharp and bright. One thread. */
class Spot(img: Img, x: Float, y: Float) {
    var x = x
        private set
    var y = y
        private set
    private var scene = look(img)
    private var since = -1L

    /**
     * Whether it still counts, for a picture taken at [time] in nanoseconds. Not once the phone points somewhere else.
     * While a frame is [held] to the scene, the phone may move: that's how someone gets to the shot. [zoom] is how much the
     * camera zoomed since the last picture.
     */
    fun stays(img: Img, time: Long, held: Boolean, zoom: Float = 1f): Boolean {
        val now = look(img)
        if (zoom != 1f) {
            x = (0.5f + (x - 0.5f) * zoom).coerceIn(0f, 1f)
            y = (0.5f + (y - 0.5f) * zoom).coerceIn(0f, 1f)
        }
        if (held || zoom != 1f) { scene = now; since = -1; return true }
        if (alike(scene, now) > 0.55f) { since = -1; return true }
        if (since < 0) since = time
        return time - since < PASSING
    }

    /** The scene moved, and the place is at [to] now. True when that's far enough to tell the camera. */
    fun follow(to: Box): Boolean {
        val nx = to.cx.coerceIn(0f, 1f)
        val ny = to.cy.coerceIn(0f, 1f)
        if (abs(nx - x) < 0.04f && abs(ny - y) < 0.04f) return false
        x = nx
        y = ny
        return true
    }

    /** Light and dark in broad strokes. */
    private fun look(img: Img): FloatArray = img.shrunk(12, 12).y

    /** 1 for the same view, also when it got lighter or darker. Around 0 for another. */
    private fun alike(a: FloatArray, b: FloatArray): Float {
        val ma = a.average().toFloat()
        val mb = b.average().toFloat()
        var ab = 0f; var aa = 0f; var bb = 0f
        for (i in a.indices) { val p = a[i] - ma; val q = b[i] - mb; ab += p * q; aa += p * p; bb += q * q }
        // Two blank walls.
        if (aa < 1f && bb < 1f) return 1f
        return ab / sqrt(aa * bb).coerceAtLeast(1e-6f)
    }

    companion object {
        /** Nanoseconds. Someone who walks through the picture doesn't change what it's of. */
        private const val PASSING = 800_000_000L
        /** Half as wide as the place is. */
        private const val HALF = 0.08f

        fun around(x: Float, y: Float) = Box(x - HALF, y - HALF, x + HALF, y + HALF)

        /**
         * Where [x], [y] in the picture is on the camera's sensor. That one is turned clockwise by [turn] degrees to make the
         * picture, then shown as in a mirror if it's [mirrored], and [zoom] times as large.
         */
        fun onSensor(x: Float, y: Float, turn: Int, mirrored: Boolean, zoom: Float): Box {
            val b = around(x, y).clipped().let { if (mirrored) it.mirrored() else it }.turned(-turn / 90)
            return b.enlarged(1 / zoom)
        }
    }
}
