package dev.hiddenshot.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/** A name, a slider and its number, for the row under the picture. */
class Slide(context: Context, private val onMove: (Int) -> Unit) : ViewGroup(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private var show: (Int) -> String = Int::toString
    private val name = words(Color.WHITE)
    private val number = words(Colours.ACCENT).apply { gravity = Gravity.END }
    private val bar = Bar()

    init {
        name.ellipsize = TextUtils.TruncateAt.END
        addView(name)
        addView(bar)
        addView(number)
    }

    /** The slider comes first: with large text on a small screen the name gets shorter, and then goes. */
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs)
        fun most(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.AT_MOST)
        fun just(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)
        number.measure(most(w), most(h))
        val room = w - number.measuredWidth - dp(110)
        name.measure(most(dp(130)), most(h))
        // A few letters say nothing. What's in use is marked in the strip and in the drawer anyway.
        if (name.measuredWidth > room) name.measure(if (room < dp(80)) just(0) else most(room), most(h))
        bar.measure(just(max(0, w - name.measuredWidth - number.measuredWidth)), just(h))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0
        for (v in listOf(name, bar, number)) {
            val y = (b - t - v.measuredHeight) / 2
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            x += v.measuredWidth
        }
    }

    private fun words(colour: Int) = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(colour)
    }

    /**
     * What the slider is for: its name, how a screen reader calls it, its ends, where it is now and how its number is
     * written. This runs for every camera picture, so only a real change may touch the layout.
     */
    fun set(label: String, about: String, least: Int, most: Int, now: Int, write: (Int) -> String) {
        show = write
        if (name.text.toString() != label) name.text = label
        if (bar.contentDescription != about) bar.contentDescription = about
        if (bar.min != least || bar.max != most) {
            bar.min = least
            bar.max = most
            // As wide as the longest number, so the slider doesn't change under the finger.
            bar.invalidate()
            number.minWidth = maxOf(number.paint.measureText(write(least)), number.paint.measureText(write(most))).toInt() + 1
        }
        if (bar.now != now) { bar.now = now; bar.invalidate() }
        if (bar.progress != now) bar.progress = now
        say()
    }

    private fun say() {
        val t = show(bar.now)
        if (number.text.toString() == t) return
        number.text = t
        // Otherwise a screen reader calls 0 in the middle "50 percent".
        if (Build.VERSION.SDK_INT >= 30) bar.stateDescription = t
    }

    /** Draws itself, but moves, and talks to a screen reader, like any Android slider. */
    private inner class Bar : SeekBar(context), SeekBar.OnSeekBarChangeListener {
        /** Where it is. A finger right next to 0 counts as 0, when 0 is in the middle. */
        var now = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; setShadowLayer(4 * d, 0f, 1.5f * d, 0x80000000.toInt()) }

        init {
            thumb = null
            progressDrawable = null
            background = null
            // Half a knob, and a little air.
            setPadding(dp(19), 0, dp(19), 0)
            setOnSeekBarChangeListener(this)
        }

        override fun onProgressChanged(b: SeekBar, value: Int, byHand: Boolean) {
            if (!byHand) return
            val v = if (min < 0 && abs(value) <= (if (max > 100) 1 else 2)) 0 else value
            if (v == now) return
            now = v
            say()
            invalidate()
            onMove(v)
        }
        override fun onStartTrackingTouch(b: SeekBar) {}
        override fun onStopTrackingTouch(b: SeekBar) {}

        @SuppressLint("MissingSuperCall")
        override fun onDraw(c: Canvas) {
            val l = paddingLeft.toFloat(); val w = width - paddingLeft - paddingRight; val y = height / 2f
            fun x(v: Int) = l + w * (v - min) / (max - min).coerceAtLeast(1)
            val from = x(if (min < 0) 0 else min); val at = x(now)
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = 6 * d
            p.color = 0xff2a2d33.toInt()
            c.drawLine(l, y, l + w, y, p)
            p.color = Colours.ACCENT
            c.drawLine(from, y, at, y, p)
            if (min < 0) {
                p.color = Color.WHITE
                p.strokeWidth = 2 * d
                c.drawLine(from, y - 7 * d, from, y + 7 * d, p)
            }
            c.drawCircle(at, y, (if (isPressed) 13 else 11) * d, knob)
        }
        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    }
}
