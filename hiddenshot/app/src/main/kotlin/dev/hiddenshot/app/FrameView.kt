package dev.hiddenshot.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Grip
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the frame over a photo in photo mode, and takes the fingers. Over the live picture it only draws the place that
 * someone tapped: the frame there is drawn by [LiveView], together with the picture.
 */
class FrameView(context: Context) : View(context) {
    /** Two fingers moved apart by this much, again and again. Null once they're off. */
    var onZoom: (Float?) -> Unit = {}
    /** The frame as someone drags it, again and again. Null once it's let go, and stays where it was last. */
    var onDrag: (Box?) -> Unit = {}
    /** Where the frame is on the live picture, which isn't drawn here. */
    var onLive: () -> Box? = { null }
    /** A tap on the picture, and where: 0 to 1, from the left and from the top. True when that's inside the frame. */
    var onTap: (Float, Float, Boolean) -> Unit = { _, _, _ -> }
    /** Whether the frame has come right into a corner of the picture. */
    var onCorner: (Boolean) -> Unit = {}
    /** The open photo without its film and its edits. Shown while a finger rests on the picture. */
    var plain: Bitmap? = null
    /** Lines to hold the photo's own lines against, for straightening. */
    var grid = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A photo to show under the frame. Null shows the live picture behind this view. */
    var photo: Bitmap? = null
        set(v) { field = v; if (v == null) { nearer?.cancel(); nearness = 0f; subject = null; closeUp = false }; setBackgroundColor(if (v != null) Colours.BACK else Color.TRANSPARENT); invalidate() }

    private val d = resources.displayMetrics.density
    private var box: Box? = null
    private var from: Box? = null
    private var slide = 1f
    private var mover: ValueAnimator? = null
    private var holding = true
    private val area = RectF()
    private val r = RectF()
    private val shade = Paint().apply { color = 0x7506080c }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    /** The corners of the frame, with a soft shadow, so that they show on a bright sky too. */
    private val arms = Paint(line).apply { strokeWidth = 3 * d; setShadowLayer(4 * d, 0f, 0f, 0x80000000.toInt()) }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val near = 24 * d
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var grip: Grip? = null
    /** The frame, and the finger, when it came down. */
    private var start = Box.FULL
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    /** It came down inside the frame. */
    private var inside = false
    /** Only one finger so far, and it hasn't moved. */
    private var tapping = false
    private var comparing = false
        set(v) { if (field != v) { field = v; invalidate() } }
    private val compare = Runnable { comparing = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    /** The sides of the frame that Android was asked to leave alone, in steps of 16 pixels. */
    private var kept = emptyList<Int>()

    /** Only for a double tap that turns into a drag. For two fingers it starts late, and then with a jump. */
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { if (span == 0f) zoomBy(g.scaleFactor); return true }
    })
    /** How far apart two fingers are. 0 without them. */
    private var span = 0f
    private var zooming = false

    private fun zoomBy(factor: Float) { zooming = true; onZoom(factor) }

    private fun zoom(e: MotionEvent) {
        pinch.onTouchEvent(e)
        val gone = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val on = (0 until e.pointerCount).filter { it != gone }
        val over = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        // Fingers that all but touch would zoom wildly.
        val now = if (over || on.size < 2) 0f else max(hypot(e.getX(on[0]) - e.getX(on[1]), e.getY(on[0]) - e.getY(on[1])), 40 * d)
        if (e.actionMasked == MotionEvent.ACTION_MOVE && span > 0f && now != span) zoomBy(now / span)
        // The camera gets ready before they move.
        if (span == 0f && now > 0f) zoomBy(1f)
        val lifted = over || span > 0f && now == 0f
        span = now
        if (lifted && zooming) { zooming = false; onZoom(null) }
    }

    /** Shows the frame at [to]. [glide] slides it there from where it was, for a new idea. */
    fun show(to: Box?, hold: Boolean, glide: Boolean) {
        if (to == null) { grip = null; dragging = false } else if (dragging) return
        if (glide || to == null) approach(false)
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
        box = to
        holding = hold
        invalidate()
    }

    private fun mix(a: Box, b: Box, t: Float) =
        Box(a.l + (b.l - a.l) * t, a.t + (b.t - a.t) * t, a.r + (b.r - a.r) * t, a.b + (b.b - a.b) * t)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (photo == null) zoom(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fit()
                downX = e.x; downY = e.y
                tapping = true
                val b = if (photo == null) onLive() else box
                grip = b?.let { Grip.on(it, (e.x - area.left) / area.width(), (e.y - area.top) / area.height(), near / area.width(), near / area.height()) }
                start = b ?: Box.FULL
                val x = (e.x - area.left) / area.width(); val y = (e.y - area.top) / area.height()
                inside = b != null && x > b.l && x < b.r && y > b.t && y < b.b
                if (plain != null) postDelayed(compare, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> move(e)
            // Two fingers zoom. What the first one did so far stays.
            MotionEvent.ACTION_POINTER_DOWN -> { tapping = false; letGo() }
            MotionEvent.ACTION_UP -> {
                move(e)
                letGo()
                if (tapping && e.eventTime - e.downTime < ViewConfiguration.getLongPressTimeout()) onTap((e.x / width).coerceIn(0f, 1f), (e.y / height).coerceIn(0f, 1f), inside)
            }
            MotionEvent.ACTION_CANCEL -> letGo()
        }
        return true
    }

    private fun move(e: MotionEvent) {
        if (!dragging) {
            if (hypot(e.x - downX, e.y - downY) < slop) return
            tapping = false
            removeCallbacks(compare)
            comparing = false
            if (grip == null) return
            dragging = true
            mover?.cancel()
            slide = 1f
        }
        val to = grip?.drag(start, (e.x - downX) / area.width(), (e.y - downY) / area.height()) ?: return
        box = to
        invalidate()
        onDrag(to)
    }

    /** The end of a drag, also when something else needs the frame to be in its place. */
    fun letGo() {
        removeCallbacks(compare)
        comparing = false
        grip = null
        if (dragging) { dragging = false; onDrag(null) }
    }

    /** Where the photo is in this view. */
    private fun fit() {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        photo?.let {
            val k = min(width.toFloat() / it.width, height.toFloat() / it.height)
            val w = it.width * k; val h = it.height * k
            area.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            val s = subject
            if (s != null && nearness > 0f) {
                // Large enough for the frame to fill the view, and moved so that it's in the middle. No empty edge comes in for that.
                val n = min(0.92f * min(width / (s.w * w), height / (s.h * h)), MOST).coerceAtLeast(1f)
                fun place(size: Float, at: Float, view: Float) = if (size <= view) (view - size) / 2 else (view / 2 - at * size).coerceIn(view - size, 0f)
                val l = place(w * n, s.cx, width.toFloat()); val t = place(h * n, s.cy, height.toFloat())
                fun go(from: Float, to: Float) = from + (to - from) * nearness
                area.set(go(area.left, l), go(area.top, t), go(area.right, l + w * n), go(area.bottom, t + h * n))
            }
        }
    }

    /** What an open photo is enlarged for, and how far that is: from 0 to 1. */
    private var subject: Box? = null
    private var nearness = 0f
    private var nearer: ValueAnimator? = null
    /** An open photo is enlarged, or about to be. */
    var closeUp = false
        private set

    /** Enlarges the open photo until the frame fills the view, or shows all of it again. The photo itself stays as it is. */
    fun approach(on: Boolean) {
        if (on == closeUp || on && (photo == null || box == null)) return
        closeUp = on
        if (on) subject = box
        nearer?.cancel()
        nearer = ValueAnimator.ofFloat(nearness, if (on) 1f else 0f).apply {
            duration = 650
            interpolator = PathInterpolator(0.3f, 0f, 0.15f, 1f)
            addUpdateListener { nearness = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** The place someone tapped on the live picture, and how far its circle is: it closes in, and then goes. */
    private var spotX = 0f
    private var spotY = 0f
    private var spotted = 1f
    private var spotter: ValueAnimator? = null
    private val spot = Paint(line).apply { color = Color.WHITE; strokeWidth = 1.8f * d; setShadowLayer(3 * d, 0f, 0f, 0x80000000.toInt()) }

    /** Shows that the camera goes by what's at [x], [y]. */
    fun mark(x: Float, y: Float) {
        spotX = x
        spotY = y
        spotter?.cancel()
        spotter = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200
            interpolator = null
            addUpdateListener { spotted = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun drawSpot(c: Canvas) {
        if (photo != null || spotted >= 1f) return
        val close = (spotted / 0.12f).coerceAtMost(1f)
        spot.alpha = (255 * ((1 - spotted) / 0.25f).coerceAtMost(1f)).toInt()
        c.drawCircle(spotX * width, spotY * height, (44 - 12 * close) * d, spot)
    }

    private var inCorner = false

    private fun corner(shown: Boolean) {
        val far = if (shown) Box(r.left / width, r.top / height, r.right / width, r.bottom / height).toCorner(width.toFloat(), height.toFloat()) else width.toFloat()
        // Not back and forth when it's just at the limit.
        val now = far < (if (inCorner) 20 else 14) * d
        if (now == inCorner) return
        inCorner = now
        // Not in the middle of drawing.
        post { onCorner(now) }
    }

    /** A drag that starts at the edge of the screen is for the frame, and not Android's swipe to go back. */
    private fun keepSides(shown: Boolean) {
        val reach = 40 * d
        val at = if (!shown) emptyList() else listOf(r.left, r.right).filter { it < reach || it > width - reach }
            .flatMap { x -> listOf(r.top, r.centerY(), r.bottom).flatMap { listOf(x.toInt() / 16, it.toInt() / 16) } }
        if (at == kept) return
        kept = at
        // Android honours 200 dp on each side.
        systemGestureExclusionRects = at.chunked(2).map { (x, y) ->
            Rect(x * 16 - reach.toInt(), y * 16 - (32 * d).toInt(), x * 16 + reach.toInt(), y * 16 + (32 * d).toInt())
        }
    }

    override fun onDraw(c: Canvas) {
        fit()
        drawSpot(c)
        photo?.let { c.drawBitmap(plain?.takeIf { comparing } ?: it, null, area, smooth) }
        if (grid && photo != null) {
            line.color = 0x66ffffff
            line.strokeWidth = 1f * d
            for (i in 1..5) {
                c.drawLine(area.left, area.top + area.height() * i / 6, area.right, area.top + area.height() * i / 6, line)
                c.drawLine(area.left + area.width() * i / 6, area.top, area.left + area.width() * i / 6, area.bottom, line)
            }
        }
        val target = box ?: run { keepSides(false); corner(false); return }
        val b = if (slide < 1f) mix(from ?: target, target, slide) else target
        r.set(area.left + b.l * area.width(), area.top + b.t * area.height(), area.left + b.r * area.width(), area.top + b.b * area.height())
        keepSides(true)
        corner(true)

        if (photo == null) return
        c.save()
        c.clipRect(area)
        c.save()
        // As round as its corners, but never rounder than a small frame can be.
        val arm = min(30 * d, min(r.width(), r.height()) / 3)
        val round = min(ROUND * d, arm / 2)
        path.rewind()
        path.addRoundRect(r, round, round, Path.Direction.CW)
        c.clipOutPath(path)
        c.drawRect(area, shade)
        c.restore()

        arms.color = if (holding) Colours.ACCENT else Colours.LOST
        path.rewind()
        for ((x, sx) in listOf(r.left to 1f, r.right to -1f)) for ((y, sy) in listOf(r.top to 1f, r.bottom to -1f)) {
            path.moveTo(x, y + sy * arm)
            path.lineTo(x, y + sy * round)
            path.arcTo(min(x, x + sx * 2 * round), min(y, y + sy * 2 * round), max(x, x + sx * 2 * round), max(y, y + sy * 2 * round),
                if (sx > 0) 180f else 0f, sx * sy * 90f, false)
            path.lineTo(x + sx * arm, y)
        }
        c.drawPath(path, arms)
        c.restore()
    }

    companion object {
        /** How round the frame's corners are, in dp. Only on the screen: a photo has square ones. */
        const val ROUND = 14f
        /** How many times larger an open photo gets at most. After that there's nothing more to see. */
        private const val MOST = 4f
    }
}
