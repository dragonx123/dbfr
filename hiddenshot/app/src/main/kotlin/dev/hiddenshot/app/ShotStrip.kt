package dev.hiddenshot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut

/** All the shots that were found, as small pictures in a bar that floats over the bottom of the picture. */
class ShotStrip(context: Context, private val onPick: (Int) -> Unit) : HorizontalScrollView(context) {
    var isOpen = false
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val row = LinearLayout(context).apply { setPadding(dp(5), dp(5), dp(5), dp(5)) }
    private val shots = ArrayList<Shot>()

    /** A picture, with room for a ring around it. */
    private inner class Shot(val at: Int) : FrameLayout(context) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Colours.ACCENT }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Colours.BUTTON)
            foreground = Colours.pressable(0f, 0)
            isDuplicateParentStateEnabled = true
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 14 * d)
            }
        }

        init {
            setPadding(dp(5), dp(5), dp(5), dp(5))
            addView(image)
            setOnClickListener { onPick(at) }
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            if (isSelected) c.drawRoundRect(1.5f * d, 1.5f * d, width - 1.5f * d, height - 1.5f * d, 17 * d, 17 * d, ring)
        }
    }

    init {
        background = Colours.shape(24 * d, Colours.FLOATING, Colours.LINE, d.toInt())
        clipToOutline = true
        isHorizontalScrollBarEnabled = false
        visibility = GONE
        // A tap between two of them isn't a tap on the picture.
        isClickable = true
        addView(row)
    }

    /** What's in it, by name, and which one the frame is on: -1 for none. This runs for every camera picture. */
    fun show(names: List<String>, on: Int) {
        while (shots.size > names.size) row.removeView(shots.removeAt(shots.size - 1))
        while (shots.size < names.size) shots += Shot(shots.size).also { row.addView(it, LinearLayout.LayoutParams(dp(70), dp(72))) }
        for ((i, s) in shots.withIndex()) {
            val about = "Shot ${i + 1} of ${names.size}. ${names[i]}"
            if (s.contentDescription != about) s.contentDescription = about
            if (s.isSelected == (i == on)) continue
            s.isSelected = i == on
            s.invalidate()
            s.image.alpha = if (i == on) 1f else 0.85f
            // The next one stays in sight.
            if (i == on) post { smoothScrollTo(s.left - (width - s.width) / 2, 0) }
        }
    }

    /** Works out the little pictures from what's in each frame. Any thread. */
    fun develop(parts: List<Img>, lut: Lut): List<Bitmap> = parts.map {
        val k = 180f / minOf(it.w, it.h)
        val s = if (k < 1) it.shrunk((it.w * k).toInt(), (it.h * k).toInt()) else it
        val px = s.toArgb()
        lut.develop(px, s.w, s.h, 0, s.h)
        Bitmap.createBitmap(px, s.w, s.h, Bitmap.Config.ARGB_8888)
    }

    /** One for each shot. The rest go blank. */
    fun pictures(all: List<Bitmap>) { for ((i, s) in shots.withIndex()) s.image.setImageBitmap(all.getOrNull(i)) }

    /** Past the edge of the picture. */
    private val away = dp(HEIGHT + LookDrawer.GAP).toFloat()

    fun open(on: Boolean) {
        if (isOpen == on) return
        isOpen = on
        if (on && visibility != VISIBLE) translationY = away
        if (on) visibility = VISIBLE
        // Gone afterwards, so that a screen reader doesn't find it off the screen.
        animate().translationY(if (on) 0f else away).setDuration(320).setInterpolator(slide)
            .withEndAction(if (on) null else Runnable { visibility = GONE }).start()
    }

    companion object {
        /** In dp. */
        const val HEIGHT = 82
        private val slide = PathInterpolator(0.2f, 0.85f, 0.25f, 1f)
    }
}
