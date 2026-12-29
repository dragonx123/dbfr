package dev.hiddenshot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe

/** The recipes in a row. Each one shows your own picture developed that way. */
class RecipeStrip(context: Context, private val luts: (Recipe) -> Lut, private val onPick: (Recipe) -> Unit) : HorizontalScrollView(context) {
    private val d = resources.displayMetrics.density
    private val row = LinearLayout(context)
    private val chips = ArrayList<Chip>()

    private class Chip(val recipe: Recipe, val view: LinearLayout, val image: ImageView, val name: TextView)

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        val pad = (12 * d).toInt()
        row.setPadding(pad, 0, pad, 0)
        addView(row)
        for (r in Recipe.ALL) {
            val image = object : ImageView(context) {
                private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * d; color = FrameView.ACCENT }
                override fun onDraw(c: Canvas) {
                    super.onDraw(c)
                    if (isSelected) c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 14 * d, 14 * d, ring)
                }
            }.apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xff1b1e22.toInt())
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 14 * d)
                }
            }
            val name = TextView(context).apply {
                text = r.name
                textSize = 12f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, (5 * d).toInt(), 0, 0)
            }
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((5 * d).toInt(), 0, (5 * d).toInt(), 0)
                addView(image, LinearLayout.LayoutParams((62 * d).toInt(), (62 * d).toInt()))
                addView(name, LinearLayout.LayoutParams((92 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
                contentDescription = "${r.name}. ${r.about}"
                setOnClickListener { onPick(r) }
            }
            row.addView(chip)
            chips += Chip(r, chip, image, name)
        }
    }

    fun mark(r: Recipe) {
        for (c in chips) {
            val on = c.recipe === r
            c.view.isSelected = on
            c.image.isSelected = on
            c.image.invalidate()
            c.name.setTextColor(if (on) FrameView.ACCENT else 0xffc3c7cc.toInt())
            c.name.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    /** Works out all the little pictures. Any thread. */
    fun develop(img: Img): List<Bitmap> {
        val side = 80
        val k = side.toFloat() / minOf(img.w, img.h)
        val w = maxOf(side, (img.w * k).toInt()); val h = maxOf(side, (img.h * k).toInt())
        val px = img.shrunk(minOf(w, img.w), minOf(h, img.h)).let { it.toArgb() to (it.w to it.h) }
        val (pw, ph) = px.second
        return chips.map {
            val p = px.first.copyOf()
            luts(it.recipe).develop(p, pw, ph, 0, ph)
            Bitmap.createBitmap(p, pw, ph, Bitmap.Config.ARGB_8888)
        }
    }

    fun show(pictures: List<Bitmap>) = chips.forEachIndexed { i, c -> c.image.setImageBitmap(pictures[i]) }
}
