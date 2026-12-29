package dev.hiddenshot.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import dev.hiddenshot.core.Box
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Draws the frame over the live picture, or over a photo in photo mode. */
class FrameView(context: Context) : View(context) {
    var onZoom: (Float) -> Unit = {}
    /** A photo to show under the frame. Null shows the live picture behind this view. */
    var photo: Bitmap? = null
        set(v) { field = v; setBackgroundColor(if (v != null) Color.BLACK else Color.TRANSPARENT); invalidate() }

    private val d = resources.displayMetrics.density
    private var box: Box? = null
    private var from: Box? = null
    private var slide = 1f
    private var mover: ValueAnimator? = null
    private var holding = true
    private var breath = 0f
    private var breathing: ValueAnimator? = null
    /** While looking for a shot: four corners that slowly go in and out. */
    var searching = false
        set(v) {
            if (field == v) return
            field = v
            breathing?.cancel()
            breathing = if (!v) null else ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { breath = it.animatedValue as Float; invalidate() }
                start()
            }
            invalidate()
        }
    private val area = RectF()
    private val r = RectF()
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { onZoom(g.scaleFactor); return true }
    })

    /** Shows the frame at [to]. [glide] slides it there from where it was, for a new idea. */
    fun show(to: Box?, hold: Boolean, glide: Boolean) {
        if (glide && to != null) {
            mover?.cancel()
            from = box?.let { mix(from ?: it, it, slide) } ?: Box(-0.1f, -0.1f, 1.1f, 1.1f)
            slide = 0f
            mover = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700
                interpolator = DecelerateInterpolator(1.8f)
                addUpdateListener { slide = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        if (to == null) { mover?.cancel(); from = null; slide = 1f }
        val was = box
        // A tremble of a pixel or two is evened out. A real move is followed at once.
        box = if (glide || to == null || was == null) to else mix(was, to, ((abs(to.cx - was.cx) + abs(to.cy - was.cy) + abs(to.w - was.w)) / 0.02f).coerceIn(0.25f, 1f))
        holding = hold
        invalidate()
    }

    private fun mix(a: Box, b: Box, t: Float) =
        Box(a.l + (b.l - a.l) * t, a.t + (b.t - a.t) * t, a.r + (b.r - a.r) * t, a.b + (b.b - a.b) * t)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (photo != null) return false
        pinch.onTouchEvent(e)
        return true
    }

    override fun onDraw(c: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        photo?.let {
            val k = min(width.toFloat() / it.width, height.toFloat() / it.height)
            val w = it.width * k; val h = it.height * k
            area.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            c.drawBitmap(it, null, area, smooth)
        }
        if (searching && photo == null && box == null) {
            val m = 0.1f + 0.08f * breath
            r.set(area.width() * m, area.height() * m, area.width() * (1 - m), area.height() * (1 - m))
            line.color = Color.WHITE
            corners(c, 0.7f)
        }
        val target = box ?: return
        val b = if (slide < 1f) mix(from ?: target, target, slide) else target
        r.set(area.left + b.l * area.width(), area.top + b.t * area.height(), area.left + b.r * area.width(), area.top + b.b * area.height())

        c.save()
        c.clipRect(area)
        c.save()
        c.clipOutRect(r)
        c.drawRect(area, shade)
        c.restore()

        line.color = if (holding) ACCENT else 0xffb8bcc2.toInt()
        line.strokeWidth = 1f * d
        line.alpha = 130
        c.drawRect(r, line)
        corners(c, 1f)
        if (photo == null) guide(c)
        c.restore()
    }

    /** The corners of [r], in the colour of [line]. */
    private fun corners(c: Canvas, strength: Float) {
        line.alpha = (255 * strength).toInt()
        line.strokeWidth = 3.5f * d
        val arm = min(26 * d, min(r.width(), r.height()) / 3)
        path.rewind()
        for ((x, sx) in listOf(r.left to 1f, r.right to -1f)) for ((y, sy) in listOf(r.top to 1f, r.bottom to -1f)) {
            path.moveTo(x, y + sy * arm); path.lineTo(x, y); path.lineTo(x + sx * arm, y)
        }
        c.drawPath(path, line)
        line.alpha = 255
    }

    /** Which way to move: a dot in the middle of the screen, joined to the middle of the frame. */
    private fun guide(c: Canvas) {
        val mx = area.centerX(); val my = area.centerY()
        val pad = 28 * d
        val tx = r.centerX().coerceIn(area.left + pad, area.right - pad)
        val ty = r.centerY().coerceIn(area.top + pad, area.bottom - pad)
        val far = hypot(tx - mx, ty - my)
        fill.color = Color.WHITE
        if (far < max(area.width(), area.height()) * 0.05f) {
            fill.color = if (holding) ACCENT else Color.WHITE
            c.drawCircle(mx, my, 5 * d, fill)
            return
        }
        c.drawCircle(mx, my, 4 * d, fill)
        line.color = Color.WHITE
        line.strokeWidth = 2.5f * d
        c.drawLine(mx, my, tx, ty, line)
        c.save()
        c.translate(tx, ty)
        c.rotate(Math.toDegrees(atan2(ty - my, tx - mx).toDouble()).toFloat())
        path.rewind()
        path.moveTo(-9 * d, -8 * d); path.lineTo(0f, 0f); path.lineTo(-9 * d, 8 * d)
        c.drawPath(path, line)
        c.restore()
    }

    companion object { const val ACCENT = 0xffffc44d.toInt() }
}
