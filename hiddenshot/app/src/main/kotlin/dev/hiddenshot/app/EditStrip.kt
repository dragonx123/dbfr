package dev.hiddenshot.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.animation.PathInterpolator
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.hiddenshot.core.Edit
import dev.hiddenshot.core.Level

/** What can be changed in an opened photo with the slider. */
enum class Tool(val title: String, val icon: Int, val least: Int = -100, val most: Int = 100) {
    LIGHT("Light", R.drawable.ic_light),
    CONTRAST("Contrast", R.drawable.ic_contrast),
    WARMTH("Warmth", R.drawable.ic_warmth),
    COLOUR("Colour", R.drawable.ic_colour),
    SHADOWS("Shadows", R.drawable.ic_shadows),
    CORNERS("Corners", R.drawable.ic_corners, 0),
    /** In tenths of a degree. */
    STRAIGHTEN("Straighten", R.drawable.ic_straighten, -10 * Level.MOST, 10 * Level.MOST);

    fun of(e: Edit, s: Shape) = when (this) {
        LIGHT -> e.light
        CONTRAST -> e.contrast
        WARMTH -> e.warmth
        COLOUR -> e.colour
        SHADOWS -> e.shadows
        CORNERS -> e.corners
        STRAIGHTEN -> s.tilt
    }

    /** Not for [STRAIGHTEN], which changes the [Shape]. */
    fun put(e: Edit, v: Int) = when (this) {
        LIGHT -> e.copy(light = v)
        CONTRAST -> e.copy(contrast = v)
        WARMTH -> e.copy(warmth = v)
        COLOUR -> e.copy(colour = v)
        SHADOWS -> e.copy(shadows = v)
        CORNERS -> e.copy(corners = v)
        STRAIGHTEN -> e
    }

    fun write(v: Int): String {
        val sign = if (v > 0 && least < 0) "+" else if (v < 0) "−" else ""
        val n = Math.abs(v)
        return if (this == STRAIGHTEN) "$sign${n / 10}.${n % 10}°" else "$sign$n"
    }
}

/** The editing tools, in a bar that slides up and floats over the bottom of the picture. */
class EditStrip(context: Context, onTool: (Tool) -> Unit, onTurn: () -> Unit, onReset: () -> Unit) : HorizontalScrollView(context) {
    var onOpen: (Boolean) -> Unit = {}
    var isOpen = false
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val tools = Tool.entries.map { t -> t to Item(t.title, t.icon) { onTool(t) } }
    private val turn = Item("Turn", R.drawable.ic_turn, onTurn)
    private val reset = Item("Reset", R.drawable.ic_reset, onReset)

    private inner class Item(val title: String, icon: Int, act: () -> Unit) : LinearLayout(context) {
        /** Changed from how the photo was. */
        var changed = false
            set(v) { if (field != v) { field = v; image.invalidate() } }
        private val image = object : ImageView(context) {
            private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Colours.ACCENT }
            override fun onDraw(c: Canvas) {
                super.onDraw(c)
                if (!changed) return
                c.drawCircle(width - 7 * d, 7 * d, 3.5f * d, dot)
            }
        }.apply { setImageResource(icon); scaleType = ImageView.ScaleType.CENTER }
        private val name = TextView(context).apply { text = title; textSize = 12f; gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(5), 0, 0) }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            minimumWidth = dp(60)
            addView(image, LayoutParams(dp(44), dp(44)))
            addView(name, LayoutParams(-2, -2))
            contentDescription = title
            setOnClickListener { act() }
            pick(false)
        }

        fun pick(on: Boolean) {
            isSelected = on
            image.background = Colours.pressable(22 * d, if (on) Colours.TINT else 0x14ffffff)
            image.isDuplicateParentStateEnabled = true
            image.setColorFilter(if (on) Colours.ACCENT else -1)
            name.setTextColor(if (on) Colours.ACCENT else Colours.SOFT)
        }
    }

    init {
        background = Colours.shape(24 * d, Colours.FLOATING, Colours.LINE, d.toInt())
        clipToOutline = true
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        visibility = GONE
        // A tap between two tools isn't a tap on the picture.
        isClickable = true
        addView(LinearLayout(context).apply {
            setPadding(dp(6), 0, dp(6), 0)
            for (i in tools.map { it.second } + turn + reset) addView(i, LinearLayout.LayoutParams(-2, -1))
        })
    }

    /** Marks the tool in use, and what was changed. */
    fun show(tool: Tool, edit: Edit, shape: Shape) {
        for ((t, i) in tools) {
            if (i.isSelected != (t == tool)) i.pick(t == tool)
            i.changed = t.of(edit, shape) != 0
        }
        turn.changed = shape.turn != 0
        val any = edit != Edit.NONE || shape != Shape.NONE
        reset.isEnabled = any
        reset.alpha = if (any) 1f else 0.4f
    }

    /** Past the edge of the picture. */
    private val away = dp(HEIGHT + LookDrawer.GAP).toFloat()

    fun open() {
        if (isOpen) return
        isOpen = true
        if (visibility != VISIBLE) translationY = away
        visibility = VISIBLE
        animate().translationY(0f).setDuration(320).setInterpolator(slide).withEndAction(null).start()
        onOpen(true)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        animate().translationY(away).setDuration(320).setInterpolator(slide).withEndAction { visibility = GONE }.start()
        onOpen(false)
    }

    companion object {
        /** In dp. */
        const val HEIGHT = 88
        private val slide = PathInterpolator(0.2f, 0.85f, 0.25f, 1f)
    }
}
