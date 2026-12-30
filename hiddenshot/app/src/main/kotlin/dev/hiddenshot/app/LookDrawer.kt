package dev.hiddenshot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe

/**
 * The films and the recipes, in a panel that slides in and floats over the right side of the picture. Each one shows your own picture
 * developed that way. [onNeed] asks for those little pictures; nobody has to make any while the drawer is closed.
 */
class LookDrawer(
    context: Context,
    private val luts: (Recipe) -> Lut,
    private val onPick: (Recipe) -> Unit,
    private val onNeed: () -> Unit,
) : LinearLayout(context) {
    var onOpen: (Boolean) -> Unit = {}
    @Volatile var isOpen = false
        private set

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val slide = PathInterpolator(0.2f, 0.85f, 0.25f, 1f)
    private val list = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(20)) }
    private val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }
    private val filmsButton = group("Films", true)
    private val recipesButton = group("Recipes", false)
    private val looks = Recipe.ALL.map(::Look)
    private var chosen = Recipe.ALL[0]
    /** Which of the two groups is on show. */
    @Volatile private var films = false

    private inner class Look(val recipe: Recipe) {
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xff1b1e22.toInt())
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 16 * d)
            }
        }
        /** The picture, with room for a ring around it. */
        val ringed = object : FrameLayout(context) {
            private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Colours.ACCENT }
            override fun dispatchDraw(c: Canvas) {
                super.dispatchDraw(c)
                if (isSelected) c.drawRoundRect(d, d, width - d, height - d, 20 * d, 20 * d, ring)
            }
        }.apply { setPadding(dp(5), dp(5), dp(5), dp(5)); addView(image) }
        val name = TextView(context).apply {
            text = recipe.name
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        val view = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(5))
            addView(ringed, LayoutParams(dp(94), dp(74)))
            addView(name, LayoutParams(-1, -2))
            contentDescription = "${recipe.name}. ${recipe.about}"
            setOnClickListener { onPick(recipe) }
        }
    }

    init {
        orientation = VERTICAL
        background = Colours.shape(24 * d, Colours.FLOATING, Colours.LINE, d.toInt())
        clipToOutline = true
        visibility = GONE
        // A tap between two looks isn't a tap on the picture.
        isClickable = true
        addView(LinearLayout(context).apply {
            // Lower than what a finger can hit.
            background = InsetDrawable(Colours.shape(16 * d, 0x14ffffff), 0, dp(6), 0, dp(6))
            setPadding(dp(3), 0, dp(3), 0)
            addView(filmsButton, LayoutParams(0, dp(48), 46f))
            addView(recipesButton, LayoutParams(0, dp(48), 62f))
        }, LayoutParams(-1, -2).apply { setMargins(dp(7), dp(3), dp(7), 0) })
        addView(scroll, LayoutParams(-1, 0, 1f))
        for (l in looks) list.addView(l.view, LayoutParams(-1, -2))
        group(false)
        mark(chosen)
    }

    private fun group(text: String, film: Boolean) = TextView(context).apply {
        this.text = text
        textSize = 12f
        gravity = Gravity.CENTER
        maxLines = 1
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setOnClickListener {
            if (films != film) {
                group(film)
                scroll.scrollTo(0, 0)
                onNeed()
            }
        }
    }

    private fun group(film: Boolean) {
        films = film
        for ((b, on) in listOf(filmsButton to film, recipesButton to !film)) {
            b.isSelected = on
            b.setTextColor(if (on) Colours.BACK else Colours.SOFT)
            b.background = InsetDrawable(Colours.pressable(13 * d, if (on) Color.WHITE else 0), 0, dp(9), 0, dp(9))
        }
        for (l in looks) l.view.visibility = if (l.recipe.film == film) VISIBLE else GONE
    }

    /** Past the edge of the picture. */
    private val away = dp(WIDTH + GAP).toFloat()

    /** Opens on the look in use. */
    fun open() {
        if (isOpen) return
        isOpen = true
        group(chosen.film)
        if (visibility != VISIBLE) translationX = away
        visibility = VISIBLE
        animate().translationX(0f).setDuration(420).setInterpolator(slide).withEndAction(null).start()
        post { looks.first { it.recipe === chosen }.view.let { scroll.scrollTo(0, it.top - (scroll.height - it.height) / 2) } }
        onNeed()
        onOpen(true)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        // Gone afterwards, so that a screen reader doesn't find it off the screen.
        animate().translationX(away).setDuration(420).setInterpolator(slide).withEndAction { visibility = GONE }.start()
        onOpen(false)
    }

    fun mark(r: Recipe) {
        chosen = r
        for (l in looks) {
            val on = l.recipe === r
            l.view.isSelected = on
            l.ringed.invalidate()
            l.name.setTextColor(if (on) Colours.ACCENT else Colours.SOFT)
            l.name.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    /** Works out the little pictures of the group on show, or of [both], by the id of the recipe. Any thread. */
    fun develop(img: Img, both: Boolean = false): Map<String, Bitmap> {
        val side = 120
        val k = side.toFloat() / minOf(img.w, img.h)
        val s = img.shrunk(minOf((img.w * k).toInt(), img.w), minOf((img.h * k).toInt(), img.h))
        val px = s.toArgb()
        val film = films
        return Recipe.ALL.filter { both || it.film == film }.associate {
            val p = px.copyOf()
            luts(it).develop(p, s.w, s.h, 0, s.h)
            it.id to Bitmap.createBitmap(p, s.w, s.h, Bitmap.Config.ARGB_8888)
        }
    }

    fun show(pictures: Map<String, Bitmap>) {
        for (l in looks) pictures[l.recipe.id]?.let(l.image::setImageBitmap)
    }

    companion object {
        /** In dp. */
        const val WIDTH = 128
        /** Between a floating panel and the edge of the picture. */
        const val GAP = 8
    }
}
