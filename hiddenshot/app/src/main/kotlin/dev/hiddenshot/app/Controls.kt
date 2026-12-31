package dev.hiddenshot.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** A few words on the picture, only when there's something to say. */
class Pill(context: Context) : TextView(context) {
    private var said: Pair<String, String>? = null

    /** A dot between the two parts, in place of their spaces, so that nobody hears it read out. */
    private val dot = object : ReplacementSpan() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Colours.ACCENT }
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) = (1.5f * paint.textSize).toInt()
        override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            c.drawCircle(x + 0.75f * paint.textSize, y - 0.35f * paint.textSize, 0.14f * paint.textSize, p)
        }
    }

    init {
        val d = resources.displayMetrics.density
        textSize = 14f
        gravity = Gravity.CENTER
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Colours.SOFT)
        setPadding((16 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
        background = Colours.shape(22 * d, 0xb0101216.toInt(), 0x24ffffff, d.toInt())
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = INVISIBLE
        alpha = 0f
    }

    /** This runs for every camera frame, so only a real change may touch the layout. */
    fun say(a: String, b: String) {
        if (said == a to b) return
        if (said == null) {
            visibility = VISIBLE
            animate().alpha(1f).setDuration(200).withEndAction(null).start()
        }
        said = a to b
        text = SpannableStringBuilder("$a  $b").apply {
            setSpan(TypefaceSpan("sans-serif-medium"), 0, a.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Color.WHITE), 0, a.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(dot, a.length, a.length + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun hush() {
        if (said == null) return
        said = null
        animate().alpha(0f).setDuration(200).withEndAction { visibility = INVISIBLE }.start()
    }
}

/**
 * Rounds the picture's corners by painting over them, because the live picture sits behind the window and can't be cut.
 * As round as the frame while that sits in a corner, so that nothing of the frame is cut off.
 */
class Corners(context: Context) : View(context) {
    var tight = false
        set(v) {
            if (field == v) return
            field = v
            mover?.cancel()
            mover = ValueAnimator.ofFloat(radius, if (v) FrameView.ROUND else ROUND).apply {
                duration = 200
                addUpdateListener { radius = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    private var radius = ROUND
    private var mover: ValueAnimator? = null
    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Colours.BACK }
    private val all = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val r = radius * resources.displayMetrics.density
        all.set(0f, 0f, width.toFloat(), height.toFloat())
        // Only what's between the two shapes: the corners.
        c.drawDoubleRoundRect(all, 0f, 0f, all, r, r, back)
    }

    private companion object { const val ROUND = 30f }
}

/** A round button with an icon, or a picture, over its name. */
class IconButton(context: Context, strong: Boolean, act: () -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private var icon = 0
    private val image = ImageView(context).apply {
        val round = 27 * d
        background = Colours.shape(round, if (strong) Colours.TINT else Colours.BUTTON)
        // In front, so that a picture lights up too.
        foreground = Colours.pressable(round, 0)
        if (strong) setColorFilter(Colours.ACCENT)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, round)
        }
        scaleType = ImageView.ScaleType.CENTER
        // The whole button is pressed, name and all.
        isDuplicateParentStateEnabled = true
    }
    private val name = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Colours.SOFT)
        setPadding(0, (8 * d).toInt(), 0, 0)
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(image, LayoutParams((54 * d).toInt(), (54 * d).toInt()))
        addView(name, LayoutParams(-1, -2))
        setOnClickListener { act() }
    }

    /** Shown in place of the icon. */
    var picture: Bitmap? = null
        set(v) { if (field !== v) { field = v; draw() } }

    fun set(icon: Int, label: String, about: String = label) {
        if (this.icon != icon) { this.icon = icon; draw() }
        if (name.text.toString() != label) name.text = label
        if (contentDescription != about) contentDescription = about
    }

    private fun draw() {
        val p = picture
        image.scaleType = if (p != null) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER
        if (p != null) image.setImageBitmap(p) else image.setImageResource(icon)
    }

    override fun setEnabled(on: Boolean) {
        super.setEnabled(on)
        name.isEnabled = on
    }
}

/** A small round button that floats at the top of the picture. With [words] it shows those, lit up, in place of its icon. */
class TopButton(context: Context, icon: Int, about: String, act: () -> Unit) : ImageView(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Colours.ACCENT; textSize = 15 * d; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    var words = ""
        set(v) { if (field != v) { field = v; paint(); invalidate() } }

    init {
        setImageResource(icon)
        scaleType = ScaleType.CENTER
        contentDescription = about
        setOnClickListener { act() }
        paint()
    }

    private fun paint() {
        val on = words.isNotEmpty()
        background = Colours.pressable(24 * d, if (on) Colours.TINT else Colours.FLOATING, if (on) Colours.TINT_LINE else Colours.LINE, d.toInt())
    }

    override fun onDraw(c: Canvas) {
        if (words.isEmpty()) super.onDraw(c) else c.drawText(words, width / 2f, height / 2f - (p.ascent() + p.descent()) / 2, p)
    }
}
