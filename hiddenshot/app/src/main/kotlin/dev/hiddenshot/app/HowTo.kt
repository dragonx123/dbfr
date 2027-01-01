package dev.hiddenshot.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min

/** How it works, on a page over everything: three steps with pictures, then what else there is. */
class HowTo(context: Context, private val onCover: (Boolean) -> Unit, private val onClose: () -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    val isOpen get() = visibility == VISIBLE
    private val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }

    init {
        orientation = VERTICAL
        setBackgroundColor(Colours.BACK)
        // Nothing gets through to what's behind it.
        isClickable = true
        visibility = GONE
        val page = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(24)) }
        page.addView(words("How it works", 26f, Color.WHITE, true).apply { isAccessibilityHeading = true })
        step(page, 1, "Find a shot", "Point the phone at something and tap Find a shot. A frame shows where the good picture is.")
        step(page, 2, "Dot into the ring", "Turn the phone until the violet dot is in the white ring. The words at the bottom say which way.")
        step(page, 3, "Shoot", "The ring closes with a light buzz. Press the round button. Only what's inside the frame is saved.")
        page.addView(words("Good to know", 19f, Color.WHITE, true).apply { isAccessibilityHeading = true; setPadding(0, dp(28), 0, dp(4)) })
        more(page, R.drawable.ic_find, "Not the one?", "Tap Another, or one of the small pictures. They're all the shots it found.")
        more(page, R.drawable.ic_near, "Closer?", "Tap inside the frame: it zooms in until the frame fills the screen. Tap it again to go back.")
        more(page, R.drawable.ic_drag, "Nearly right?", "Drag the frame: its middle moves it, a side or a corner changes its size.")
        more(page, R.drawable.ic_light, "Too dark, or not sharp?", "Tap that place in the picture. The slider under it makes the picture lighter or darker.")
        more(page, R.drawable.ic_straighten, "Two lines beside the ring?", "The phone is crooked. Bring the lines together.")
        more(page, R.drawable.ic_auto, "Shoots by itself", "Turn it on, get the dot in the ring and hold still. It takes the photo.")
        more(page, R.drawable.ic_volume, "Volume buttons", "They take the photo too.")
        more(page, R.drawable.ic_timer, "Self-timer", "Waits 3 or 10 seconds after you press. It's at the top, before there's a frame.")
        more(page, R.drawable.ic_flip, "Front camera", "For photos with you in them. Also at the top.")
        more(page, R.drawable.ic_looks, "Films and recipes", "Change the look of the whole picture. The slider says how strong.")
        more(page, R.drawable.ic_photos, "Photos", "Open one you already have: it finds the shots in it, and you can edit it. The original stays as it is.")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        page.addView(words("Hidden Shot $version", 13f, Color.LTGRAY).apply { gravity = Gravity.CENTER; setPadding(0, dp(28), 0, 0) })
        scroll.addView(page)
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(words("Got it", 16f, Colours.INK, true).apply {
            gravity = Gravity.CENTER
            background = Colours.pressable(26 * d, Colours.ACCENT)
            minHeight = dp(52)
            setOnClickListener { close() }
        }, LayoutParams(-1, -2).apply { setMargins(dp(20), dp(10), dp(20), dp(14)) })
    }

    fun open() { scroll.scrollTo(0, 0); visibility = VISIBLE; onCover(true) }
    fun close() { if (isOpen) { visibility = GONE; onCover(false); onClose() } }

    private fun words(text: String, size: Float, colour: Int, strong: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(colour)
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun both(title: String, text: String, size: Float) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        addView(words(title, size, Color.WHITE, true))
        addView(words(text, 14f, Colours.SOFT).apply { setPadding(0, dp(3), 0, 0); setLineSpacing(0f, 1.12f) })
    }

    private fun row(page: LinearLayout, left: View, w: Int, h: Int, right: View, above: Int) = page.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(left, LayoutParams(dp(w), dp(h)))
        addView(right, LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
    }, LayoutParams(-1, -2).apply { topMargin = dp(above) })

    private fun step(page: LinearLayout, n: Int, title: String, text: String) = row(page, Step(n), 108, 144, both("$n. $title", text, 17f), 18)

    private fun more(page: LinearLayout, icon: Int, title: String, text: String) = row(page, ImageView(context).apply {
        setImageResource(icon)
        setColorFilter(Colours.ACCENT)
        scaleType = ImageView.ScaleType.CENTER
        background = Colours.shape(22 * d, Colours.TINT)
    }, 44, 44, both(title, text, 15f), 14)

    /** A tree on a hill, framed, the way the screen shows it in this step. */
    private inner class Step(private val n: Int) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val sky = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 90f, 0xff6b8fb8.toInt(), 0xfff1c9a0.toInt(), Shader.TileMode.CLAMP) }
        private val find = context.getDrawable(R.drawable.ic_find)!!.mutate().apply { setTint(Colours.ACCENT) }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        private fun fill(colour: Int) = p.apply { style = Paint.Style.FILL; color = colour }
        private fun line(colour: Int, wide: Float) = p.apply { style = Paint.Style.STROKE; color = colour; strokeWidth = wide; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

        override fun onDraw(c: Canvas) {
            // The drawing is 108 by 144.
            c.scale(width / 108f, height / 144f)
            path.rewind()
            path.addRoundRect(0f, 0f, 108f, 144f, 16f, 16f, Path.Direction.CW)
            c.clipPath(path)
            // In the last step the phone has turned, so that the tree is in the middle.
            val x = if (n == 3) 54f else 73f
            val y = if (n == 3) 66f else 58f
            c.save()
            c.translate(x, y)
            c.drawRect(-90f, -80f, 90f, 100f, sky)
            c.drawCircle(-46f, -26f, 9f, fill(0xfffff0d0.toInt()))
            c.drawCircle(-50f, 96f, 80f, fill(0xff5f7f63.toInt()))
            c.drawCircle(24f, 118f, 96f, fill(0xff3f6148.toInt()))
            c.drawRoundRect(-2.2f, 4f, 2.2f, 26f, 2f, 2f, fill(0xff4a3426.toInt()))
            c.drawCircle(0f, -6f, 13f, fill(0xff2f7a4c.toInt()))
            c.drawCircle(-8f, 2f, 9f, p)
            c.drawCircle(8f, 2f, 9f, p)
            c.restore()

            val f = RectF(x - 27, y - 33, x + 27, y + 33)
            c.save()
            path.rewind()
            path.addRoundRect(f, 7f, 7f, Path.Direction.CW)
            c.clipOutPath(path)
            c.drawRect(0f, 0f, 108f, 144f, fill(0x8006080c.toInt()))
            c.restore()
            line(Colours.ACCENT, 2.6f)
            for ((l, sx) in listOf(f.left to 1f, f.right to -1f)) for ((t, sy) in listOf(f.top to 1f, f.bottom to -1f)) {
                path.rewind()
                path.moveTo(l, t + sy * 14)
                path.lineTo(l, t + sy * 6)
                path.quadTo(l, t, l + sx * 6, t)
                path.lineTo(l + sx * 14, t)
                c.drawPath(path, p)
            }
            when (n) {
                1 -> {
                    c.drawCircle(54f, 122f, 14f, fill(Colours.TINT))
                    find.setBounds(45, 113, 63, 131)
                    find.draw(c)
                }
                2 -> {
                    c.drawCircle(36f, 66f, 10f, line(Color.WHITE, 2f))
                    c.drawLine(50f, 63.5f, 60f, 60.8f, p)
                    c.drawLine(60f, 60.8f, 56.6f, 58f, p)
                    c.drawLine(60f, 60.8f, 57.8f, 64.8f, p)
                    c.drawCircle(x, y, 6f, fill(Color.WHITE))
                    c.drawCircle(x, y, 4.8f, fill(Colours.ACCENT))
                }
                else -> {
                    c.drawCircle(x, y, 10f, line(Colours.ACCENT, 2f))
                    c.drawCircle(x, y, 4.8f, fill(Colours.ACCENT))
                    c.drawCircle(54f, 122f, 13f, line(Colours.ACCENT, 2.2f))
                    c.drawCircle(54f, 122f, 9.6f, fill(Color.WHITE))
                }
            }
        }
    }
}

/** Asks before edits get lost. */
class Ask(context: Context, onSave: () -> Unit, onDrop: () -> Unit, private val onCover: (Boolean) -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    val isOpen get() = visibility == VISIBLE

    init {
        fun dp(v: Int) = (v * d).toInt()
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xb306080c.toInt())
        setPadding(dp(24), dp(24), dp(24), dp(24))
        visibility = GONE
        // Beside it is the same as going on. Only for fingers: to anything else its middle would be one of the buttons.
        setOnClickListener { close() }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        fun words(text: String, size: Float, colour: Int) = TextView(context).apply {
            this.text = text; textSize = size; setTextColor(colour); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            isClickable = true
            background = Colours.shape(28 * d, Colours.PANEL, Colours.LINE, dp(1))
            setPadding(dp(20), dp(24), dp(20), dp(20))
            addView(words("Save your edits?", 19f, Color.WHITE))
            addView(words("They go into a new photo. Your original stays as it is.", 14f, Colours.SOFT).apply { setPadding(0, dp(6), 0, dp(10)) })
            for ((i, b) in listOf("Save a copy" to onSave, "Don't save" to onDrop, "Keep editing" to {}).withIndex()) {
                addView(words(b.first, 16f, if (i == 0) Colours.INK else Color.WHITE).apply {
                    background = Colours.pressable(26 * d, if (i == 0) Colours.ACCENT else Colours.BUTTON)
                    minHeight = dp(52)
                    setOnClickListener { close(); b.second() }
                }, LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
        }, LayoutParams(min(dp(340), resources.displayMetrics.widthPixels - dp(48)), -2))
    }

    fun open() { visibility = VISIBLE; onCover(true) }
    fun close() { visibility = GONE; onCover(false) }
}
