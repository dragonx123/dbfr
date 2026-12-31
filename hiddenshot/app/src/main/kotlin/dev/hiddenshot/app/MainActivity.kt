package dev.hiddenshot.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.hiddenshot.core.Aim
import dev.hiddenshot.core.Approach
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Choices
import dev.hiddenshot.core.Cutter
import dev.hiddenshot.core.Edit
import dev.hiddenshot.core.Finder
import dev.hiddenshot.core.Glue
import dev.hiddenshot.core.Guide
import dev.hiddenshot.core.Hunt
import dev.hiddenshot.core.Idea
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Plumb
import dev.hiddenshot.core.Recipe
import dev.hiddenshot.core.Shelf
import dev.hiddenshot.core.Spot
import dev.hiddenshot.core.Spotter
import dev.hiddenshot.core.Steady
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

class MainActivity : Activity(), CameraEngine.Listener {
    private val ui = Handler(Looper.getMainLooper())
    /** Every look at full strength, and the last weaker table made from it. */
    private val luts = ConcurrentHashMap<String, Lut>()
    private val weaker = ConcurrentHashMap<String, Pair<Int, Lut>>()
    /** How strong each look is, 0 to 100. Only what isn't 100. */
    private val strengths = ConcurrentHashMap<String, Int>()
    private fun strength(r: Recipe) = strengths[r.id] ?: 100

    /** The look [r], as strong as it's set now. Any thread. */
    private fun lut(r: Recipe): Lut {
        val s = strength(r)
        val full = luts.getOrPut(r.id) { Lut(r) }
        if (s == 100) return full
        return (weaker[r.id]?.takeIf { it.first == s } ?: (s to full.at(s / 100f)).also { weaker[r.id] = it }).second
    }

    private lateinit var camera: CameraEngine
    private lateinit var live: LiveView
    private lateinit var frame: FrameView
    private lateinit var drawer: LookDrawer
    private lateinit var strip: EditStrip
    private lateinit var tab: ImageView
    private lateinit var editTab: ImageView
    private lateinit var autoTab: ImageView
    private lateinit var shots: ShotStrip
    private lateinit var words: FrameLayout
    private lateinit var slide: Slide
    private lateinit var pill: Pill
    private lateinit var corners: Corners
    private lateinit var look: TextView
    private lateinit var leftButton: IconButton
    private lateinit var rightButton: IconButton
    private lateinit var shutter: Shutter
    private lateinit var allow: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var timer: TopButton
    private lateinit var count: TextView
    private lateinit var howTo: HowTo
    private lateinit var ask: Ask
    private lateinit var tilt: OrientationEventListener
    private val eyes by lazy { Eyes(applicationContext) }

    private var recipe = Recipe.ALL[0]
    private var texture: SurfaceTexture? = null
    private var resumed = false
    private var asked = false
    /** Quarter turns that make the picture upright, from how the phone is held. */
    @Volatile private var held = 0
    @Volatile private var busy = false
    private var lastSaved: Uri? = null
    private var note: Runnable? = null
    /** The last shot, small, for the Photos button. */
    private var lastShot: Bitmap? = null

    // Camera thread only.
    private val hunt = Hunt()
    /** The best picture of the search so far, at full size. */
    private var closer: Img? = null
    /** Where the frame is in each picture, for drawing the two together. */
    private val glue = Glue()
    private var clock = 0L
    /** The place someone tapped, until the phone points somewhere else. */
    private var spot: Spot? = null
    /** The zoom of the last picture. */
    private var zoomed = 1f
    /** How often the frame was cleared, and how many of those the camera thread has seen to. */
    private var cleared = 0
    private var seenTo = 0
    /** Someone tapped, so the next answer goes on the screen. */
    private var wanted = false
    private var latest: Img? = null
    /** When the drawer's little pictures were last made. 0 makes new ones right away. */
    @Volatile private var previewAt = 0L
    private var pending: Shot? = null
    /** Takes the photo as soon as the camera has zoomed as far as the screen. */
    private var due: Runnable? = null
    /**
     * [table] is the look as it was when the photo was taken. [shape] is only for an opened photo. With [front] the photo is the
     * other way around than the screen. It's [whole] when there was a frame that got lost.
     */
    private class Shot(
        val cutter: Cutter?, val recipe: Recipe, val table: Lut, val turn: Int, val shape: Shape? = null,
        val front: Boolean = false, val whole: Boolean = false,
    )

    // The live frame, as the screen last knew it.
    private var aim: Aim? = null
    /** The dot in the middle of the frame is in the ring. */
    private var inRing = false
    /** All the shots to pick from, and whether they're on the screen. */
    private var choices: Choices? = null
    private val shelf = Shelf()
    @Volatile private var picturesRound = 0
    /** It takes the photo by itself. */
    private var auto = false
    private val plumb = Plumb()
    /** Zooms in on the frame when someone touches it. */
    private val approach = Approach()
    /** The front camera is on. */
    private var front = false
    /** The self-timer, in seconds, and how many there are to go. */
    private var wait = 0
    private var left = 0
    /** How much lighter someone wants it, in tenths of a stop, and how long the slider for that stays. */
    private var lighter = 0
    private var lightUntil = 0L
    /** How often the dot came into the ring. The first few times the words say more. */
    private var rings = 0
    /** There has been a frame before. */
    private var knows = false
    /** Someone tapped and is waiting for a frame. */
    private var looking = false
    /** When the first frame came, and Photos turned into Clear. */
    private var framedAt = 0L
    /** The frame under someone's finger. */
    private var finger: Box? = null

    /** A photo from the phone, open for finding shots in and for editing. */
    private class Opened(val uri: Uri, val plain: Bitmap, small: Img, val taken: Long) {
        var ideas: List<Idea> = emptyList()
        var at = 0
        /** The picture they were found in. */
        var scene: Img? = null
        /** How the photo stood when [ideas] were found. They don't fit it any other way. */
        var ideasFor: Shape? = null
        var looking = false
        /** The frame on the photo: one of the ideas, or someone's own. */
        var idea: Idea? = null
        @Volatile var edit = Edit.NONE
        var shape = Shape.NONE
        /** The edits that are in a saved photo already, and the ones that are on their way. */
        var kept = Edit.NONE to Shape.NONE
        var saving: Pair<Edit, Shape>? = null
        /** Close it once it's saved. */
        var leaving = false
        val unsaved get() = (edit to shape).let { it != kept && it != Edit.NONE to Shape.NONE }
        /** What the screen shows by now. */
        var shown = Shape.NONE
        /** For the drawer's little pictures. */
        @Volatile var small = small
        /** The photo, turned and straightened. The developing thread only. */
        var shaped: Pair<Shape, Bitmap> = Shape.NONE to plain
    }
    @Volatile private var opened: Opened? = null
    private var tool = Tool.LIGHT
    /** Counts the photo pictures being developed, so an old one never lands on top of a newer one. */
    @Volatile private var round = 0
    private val previewRound = AtomicInteger()

    // ---- screen ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        camera = CameraEngine(this, this)
        eyes.wake()
        val kept = getPreferences(MODE_PRIVATE)
        recipe = Recipe.ALL.firstOrNull { it.id == kept.getString("recipe", null) } ?: recipe
        auto = kept.getBoolean("auto", false)
        rings = kept.getInt("rings", 0)
        knows = kept.getBoolean("knows", false)
        for (r in Recipe.ALL) kept.getInt("strength.${r.id}", 100).let { if (it != 100) strengths[r.id] = it }

        live = LiveView(this, camera.zoom).apply {
            onTexture = { texture = it; openCamera() }
            onMet = ::met
            onShoot = { if (auto && aim != null && inRing && opened == null && left == 0) { Log.i("HiddenShot", "Shoots by itself"); shoot(false) } }
        }
        frame = FrameView(this).apply {
            onZoom = { if (it == null) camera.zoom.rest() else { approach.stop(); camera.zoom.by(it); live.zoomed() } }
            onLive = { if (aim == null) null else live.drawn }
            onDrag = ::dragged
            onCorner = { corners.tight = it }
            onTap = { x, y, inside ->
                when {
                    inside -> touched(x, y)
                    opened == null -> lookAt(x, y)
                    choices != null && !strip.isOpen -> { shelf.tapped(); refresh() }
                }
            }
            contentDescription = "The picture"
        }
        allow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Colours.PANEL)
            setPadding(dp(32), 0, dp(32), 0)
            isClickable = true
            addView(label(18f, Color.WHITE).apply { text = "Hidden Shot needs the camera to look for shots"; gravity = Gravity.CENTER })
            addView(label(14f, Colours.SOFT).apply {
                text = "Pictures stay on this phone. You can also use photos you already have."
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(20))
            })
            addView(button("Allow camera", true) { askForCamera() }, LinearLayout.LayoutParams(-2, dp(48)))
            visibility = View.GONE
        }
        // The picture is 3:4 and nearly as wide as the screen, or smaller on a short screen. What's under it comes first.
        val bar = LinearLayout(this)
        val stage = object : FrameLayout(this) {
            override fun onMeasure(ws: Int, hs: Int) {
                val w = MeasureSpec.getSize(ws)
                val room = if (MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(hs) - dp(ROWS) - bar.layoutParams.height
                val h = min(w * 4 / 3, room)
                super.onMeasure(MeasureSpec.makeMeasureSpec(min(w, h * 3 / 4), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            }
        }
        stage.addView(live)
        stage.addView(frame)
        stage.addView(allow)
        // At the top, for before there's a frame. After that the frame has the whole picture.
        timer = TopButton(this, R.drawable.ic_timer, "Self-timer, off") { nextTimer() }
        top = LinearLayout(this).apply {
            fun place(right: Int) = LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(right) }
            addView(TopButton(this@MainActivity, R.drawable.ic_help, "How it works") { howTo.open() }, place(0))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(timer, place(if (camera.both) 10 else 0))
            if (camera.both) addView(TopButton(this@MainActivity, R.drawable.ic_flip, "Front or back camera") { flip() }, place(0))
        }
        stage.addView(top, FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP).apply { setMargins(dp(12), dp(12), dp(12), 0) })
        count = label(72f, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setShadowLayer(12f * resources.displayMetrics.density, 0f, 0f, 0x99000000.toInt())
            // The words under it are read out.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        stage.addView(count, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(4) })
        // While the drawer is open, a tap on the picture closes it. Under the words, which can be tapped themselves.
        val away = View(this).apply {
            contentDescription = "Close films and recipes"
            visibility = View.GONE
            setOnClickListener { drawer.close() }
        }
        stage.addView(away)
        // Above the camera question too: a photo that can't be opened has to be able to say so.
        pill = Pill(this).apply {
            setOnClickListener { lastSaved?.let(::view) }
            isClickable = false
        }
        // In a box of its own, so that it sits in the middle of what the drawer leaves free.
        words = FrameLayout(this).apply { addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL)) }
        val gap = LookDrawer.GAP
        stage.addView(words, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16), dp(16)) })
        shots = ShotStrip(this, ::pickShot)
        stage.addView(shots, FrameLayout.LayoutParams(-2, dp(ShotStrip.HEIGHT), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(gap), 0, dp(gap), dp(gap)) })

        strip = EditStrip(this, { tool = it; refresh() }, ::turnPhoto, ::resetPhoto)
        stage.addView(strip, FrameLayout.LayoutParams(-1, dp(EditStrip.HEIGHT), Gravity.BOTTOM).apply { setMargins(dp(gap), 0, dp(gap), dp(gap)) })
        editTab = round(R.drawable.ic_edit, "Edit the photo") { if (strip.isOpen) strip.close() else { drawer.close(); strip.open() } }
        editTab.visibility = View.GONE
        strip.onOpen = { open ->
            light(editTab, open)
            refresh()
            // They show the edits too.
            if (!open) drawShots()
        }
        autoTab = round(R.drawable.ic_auto, "Shoot by itself") {
            auto = !auto
            getPreferences(MODE_PRIVATE).edit().putBoolean("auto", auto).apply()
            live.renew()
            if (auto) tell("Shoots by itself", "Bring the dot into the ring, and hold still.") else tell("You shoot", "Tap the round button.")
            refresh()
        }
        drawer = LookDrawer(this, { r -> lut(r).with(opened?.edit ?: Edit.NONE) }, ::choose) {
            val o = opened
            if (o == null) previewAt = 0L else preview(o.small, o)
        }
        stage.addView(drawer, FrameLayout.LayoutParams(dp(LookDrawer.WIDTH), -1, Gravity.END).apply { setMargins(0, dp(gap), dp(gap), dp(gap)) })
        tab = round(R.drawable.ic_looks, "Films and recipes") { if (drawer.isOpen) drawer.close() else { strip.close(); drawer.open() } }
        drawer.onOpen = { open ->
            away.visibility = if (open) View.VISIBLE else View.GONE
            light(tab, open)
            refresh()
        }
        corners = Corners(this)
        stage.addView(corners)

        look = label(15f, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        slide = Slide(this, ::slid)
        leftButton = IconButton(this, false) { onLeft() }
        rightButton = IconButton(this, true) { onRight() }
        shutter = Shutter().apply { setOnClickListener { onShutter() } }
        bar.apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = Colours.shape(dp(40).toFloat(), Colours.PANEL, 0x12ffffff, dp(1))
            addView(leftButton, LinearLayout.LayoutParams(dp(96), -2))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(shutter, LinearLayout.LayoutParams(dp(84), dp(84)))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(rightButton, LinearLayout.LayoutParams(dp(96), -2))
        }

        val root = object : LinearLayout(this) {
            /** The buttons get lower before the picture gets smaller. */
            override fun onMeasure(ws: Int, hs: Int) {
                val picture = (MeasureSpec.getSize(ws) - paddingLeft - paddingRight - dp(2 * GAP)) * 4 / 3
                val left = MeasureSpec.getSize(hs) - paddingTop - paddingBottom - dp(GAP + ROWS) - picture
                bar.layoutParams.height = left.coerceIn(dp(112), dp(142))
                super.onMeasure(ws, hs)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            // What a tall screen has to spare goes between the rows.
            fun spare() = addView(View(this@MainActivity), LinearLayout.LayoutParams(1, 0, 1f))
            addView(stage, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(dp(GAP), dp(GAP), dp(GAP), 0) })
            spare()
            addView(FrameLayout(this@MainActivity).apply {
                addView(look, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(80), 0, dp(80), 0) })
                addView(slide, FrameLayout.LayoutParams(-1, -1))
                addView(tab, FrameLayout.LayoutParams(dp(48), -1, Gravity.END).apply { rightMargin = dp(SIDE) })
                for (b in listOf(editTab, autoTab)) addView(b, FrameLayout.LayoutParams(dp(48), -1, Gravity.START).apply { leftMargin = dp(SIDE) })
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(GAP); bottomMargin = dp(GAP) })
            spare()
            addView(bar, LinearLayout.LayoutParams(-1, dp(142)).apply { setMargins(dp(SIDE), 0, dp(SIDE), dp(GAP)) })
            spare()
            setOnApplyWindowInsetsListener(::inset)
        }
        // The live picture sits behind the window, so nothing above it may be painted over it.
        root.background = null
        setContentView(root)
        // While a page is over it, a screen reader stays on that page.
        val covered = { on: Boolean ->
            root.importantForAccessibility = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        ask = Ask(this, ::saveAndClose, ::closePhoto, covered)
        addContentView(ask, ViewGroup.LayoutParams(-1, -1))
        howTo = HowTo(this, covered) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("guided", true).apply()
            firstAsk()
        }
        howTo.setOnApplyWindowInsetsListener(::inset)
        addContentView(howTo, ViewGroup.LayoutParams(-1, -1))
        if (!kept.getBoolean("guided", false)) howTo.open()

        tilt = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                // Only near a clear side, so it doesn't flicker at 45 degrees.
                val q = (degrees + 45) / 90 % 4
                val off = Math.floorMod(degrees - q * 90 + 180, 360) - 180
                if (off in -30..30) held = Math.floorMod(q - displayTurn() / 90, 4)
            }
        }
        choose(recipe)
        refresh()
    }

    /** Keeps clear of the status bar, the camera's hole and Android's own buttons. */
    private fun inset(v: View, i: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= 30) {
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(s.left, s.top, s.right, s.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
        }
        return i
    }

    /** One of the two round buttons beside the name of the look. */
    private fun round(id: Int, about: String, act: () -> Unit) = ImageView(this).apply {
        setImageResource(id)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = about
        setOnClickListener { act() }
        light(this, false)
    }

    /** Shows that what this button opens is open. */
    private fun light(b: ImageView, on: Boolean) {
        b.background = Colours.pressable(dp(24).toFloat(), if (on) Colours.TINT else Colours.PANEL, if (on) Colours.TINT_LINE else Colours.LINE, dp(1))
        b.setColorFilter(if (on) Colours.ACCENT else Color.WHITE)
        b.isSelected = on
    }

    private fun label(size: Float, colour: Int) = TextView(this).apply { textSize = size; setTextColor(colour) }

    private fun button(text: String, strong: Boolean, act: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER
        maxLines = 1
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (strong) Colours.INK else Color.WHITE)
        setPadding(dp(14), 0, dp(14), 0)
        background = Colours.pressable(dp(26).toFloat(), if (strong) Colours.ACCENT else Colours.BUTTON)
        setOnClickListener { act() }
    }

    private inner class Shutter : View(this@MainActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        /** A frame is ready to be cut out: the ring takes on the frame's colour. */
        var framed = false
            set(v) { if (field != v) { field = v; invalidate() } }
        /** What's written on it: the seconds of the self-timer, or that it stops. */
        var words = ""
            set(v) { if (field != v) { field = v; invalidate() } }

        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f
            val a = if (isEnabled) 255 else 90
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(4).toFloat()
            p.color = if (framed) Colours.ACCENT else Color.WHITE
            p.alpha = a
            c.drawCircle(width / 2f, height / 2f, r - dp(2), p)
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
            p.alpha = a
            c.drawCircle(width / 2f, height / 2f, r - dp(if (isPressed) 13 else 9), p)
            if (words.isEmpty()) return
            p.color = Colours.INK
            p.alpha = a
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(20).toFloat()
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            c.drawText(words, width / 2f, height / 2f - (p.ascent() + p.descent()) / 2, p)
        }
        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
    }

    /** Puts the words and buttons in line with what's going on. */
    private fun refresh() {
        val o = opened
        val a = aim
        val framed = if (o != null) o.idea != null else a != null
        when {
            o != null -> leftButton.set(R.drawable.ic_back, "Back")
            a != null -> leftButton.set(R.drawable.ic_close, "Clear")
            else -> leftButton.set(R.drawable.ic_photos, "Photos")
        }
        leftButton.picture = if (o == null && a == null) lastShot else null
        if (framed) rightButton.set(R.drawable.ic_find, "Another", "Another idea") else rightButton.set(R.drawable.ic_find, "Find a shot")
        refreshRow()
        refreshShots()
        live.auto = auto && !busy && a != null && o == null && finger == null && !drawer.isOpen && left == 0
        show(top, o == null && a == null && left == 0 && !drawer.isOpen && hasCamera())
        shutter.framed = framed
        shutter.words = if (o != null) "" else if (left > 0) "Stop" else if (wait > 0) "$wait s" else ""
        shutter.contentDescription = when { o != null -> "Save"; left > 0 -> "Stop the self-timer"; framed -> "Take what's in the frame"; else -> "Take a photo" }
        shutter.isEnabled = !busy && (o != null || hasCamera())
        shutter.invalidate()
        rightButton.isEnabled = if (o != null) !o.looking else hasCamera() && !looking
        rightButton.alpha = if (rightButton.isEnabled) 1f else 0.4f
        if (left > 0) return pill.say("Photo in $left", "The round button stops it.")
        if (note != null) return
        val idea = if (o != null) o.idea else a?.idea
        when {
            idea != null -> {
                pill.say(idea.title, if (o != null && strip.isOpen) COMPARE else if (o != null || finger != null) idea.kind.why
                else Guide.say(a!!.box.turned(held), a.holding, inRing, plumb.crooked, live.waiting, front, rings < LEARNED,
                    zooms = camera.zoom.most > 1.5f && !approach.going, nearing = camera.zoom.most > 1.5f && approach.going))
            }
            o != null -> pill.say("Your photo", if (strip.isOpen) COMPARE else "Pick a film, edit it, or find a shot in it.")
            // Only until someone has found the button.
            !knows && !looking && hasCamera() -> pill.say("Point at something", "Then tap Find a shot.")
            else -> pill.hush()
        }
    }

    /** The slider makes the live picture lighter or darker now. */
    private fun lighting() = opened == null && !drawer.isOpen && camera.most > 0 && SystemClock.uptimeMillis() < lightUntil

    /** The row under the picture: the name of the look, or the slider of what's open. */
    private fun refreshRow() {
        val o = opened
        val r = recipe
        if (look.text.toString() != r.name) look.text = r.name
        val edits = o != null && strip.isOpen
        val lights = lighting()
        val sliding = edits || lights || drawer.isOpen && r.id != "none"
        show(editTab, o != null)
        // The slider needs its place.
        show(autoTab, o == null && !sliding)
        if (autoTab.isSelected != auto) light(autoTab, auto)
        show(slide, sliding)
        show(look, !sliding)
        frame.grid = edits && tool == Tool.STRAIGHTEN
        // Beside the round buttons.
        val side = slide.layoutParams as FrameLayout.LayoutParams
        val left = dp(if (o != null) SIDE + 48 + 10 else SIDE + 4)
        if (side.leftMargin != left) { side.setMargins(left, 0, dp(SIDE + 48 + 8), 0); slide.layoutParams = side }
        if (edits) {
            strip.show(tool, o!!.edit, o.shape)
            slide.set(tool.title, tool.title + " slider", tool.least, tool.most, tool.of(o.edit, o.shape), tool::write)
        } else if (lights) {
            val most = (10 * min(camera.most, 2f)).toInt()
            slide.set("Brightness", "Brightness slider", -most, most, lighter) { (if (it > 0) "+" else if (it < 0) "−" else "") + "${abs(it) / 10}.${abs(it) % 10}" }
        } else if (sliding) slide.set(r.name, "Strength of ${r.name}", 0, 100, strength(r), Int::toString)
    }

    /** The row with all the shots, and the words above it. */
    private fun refreshShots() {
        val o = opened
        val c = choices?.takeIf { it.ideas.size > 1 && if (o != null) o.idea != null && o.ideasFor == o.shape else aim != null }
        shots.open(c != null && shelf.out && finger == null && !drawer.isOpen && !strip.isOpen)
        if (c != null) shots.show(c.ideas.map { it.title }, c.keys.indexOf(if (o != null) o.idea else aim?.idea))
        val right = dp(16 + if (drawer.isOpen) LookDrawer.WIDTH + LookDrawer.GAP else 0)
        val up = dp(when { strip.isOpen -> EditStrip.HEIGHT + 20; shots.isOpen -> ShotStrip.HEIGHT + 20; else -> 16 })
        val at = words.layoutParams as FrameLayout.LayoutParams
        if (at.rightMargin != right || at.bottomMargin != up) { at.setMargins(dp(16), 0, right, up); words.layoutParams = at }
    }

    /** There are new shots to pick from, or none. */
    private fun offer(c: Choices?) {
        if (c != null) shelf.found()
        // The same ones keep their pictures, also when those are still on their way.
        if (c != null && c.keys == choices?.keys) return
        choices = c
        shots.pictures(emptyList())
        drawShots()
    }

    /** Develops the little pictures of the shots like the big one. */
    private fun drawShots() {
        val c = choices ?: return
        val o = opened
        val table = lut(recipe).let { if (o != null) it.with(o.edit) else it }
        val mine = ++picturesRound
        previews.execute {
            // While a slider moves there's soon a newer one.
            if (mine != picturesRound) return@execute
            val all = shots.develop(c.ideas.map { c.scene.cut(it.box) }, table)
            ui.post { if (mine == picturesRound && choices === c) { refreshShots(); shots.pictures(all) } }
        }
    }

    /** Someone tapped one of the little pictures. */
    private fun pickShot(i: Int) {
        val key = choices?.keys?.getOrNull(i) ?: return
        frame.letGo()
        val o = opened
        if (o != null) {
            o.at = i
            o.idea = key
            return showIdea(o)
        }
        approach.leave()
        camera.handler.post { hunt.pick(key)?.let(::found) }
    }

    private fun show(v: View, on: Boolean) { val to = if (on) View.VISIBLE else View.GONE; if (v.visibility != to) v.visibility = to }

    /** The slider under the picture was moved: it changes the tool in use, or how strong the look is. */
    private fun slid(v: Int) {
        val o = opened
        if (o != null && strip.isOpen) {
            if (tool == Tool.STRAIGHTEN) o.shape = o.shape.copy(tilt = v) else o.edit = tool.put(o.edit, v)
            redevelop()
        } else if (!drawer.isOpen) {
            lighter = v
            keepLight()
            camera.handler.post { camera.brighten(v / 10f) }
        } else {
            if (v == 100) strengths.remove(recipe.id) else strengths[recipe.id] = v
            useLook()
        }
        refresh()
    }

    /** The look, or its strength, has changed. */
    private fun useLook() {
        live.use(lut(recipe))
        val o = opened
        if (o != null) redevelop()
        if (drawer.isOpen) { if (o != null) preview(o.small, o) else previewAt = 0L }
        drawShots()
    }

    /** Says something for a few seconds, then goes back to normal. */
    private fun tell(a: String, b: String, saved: Uri? = null) {
        note?.let(ui::removeCallbacks)
        lastSaved = saved
        pill.isClickable = saved != null
        pill.say(a, b)
        note = Runnable {
            note = null
            lastSaved = null
            pill.isClickable = false
            refresh()
        }.also { ui.postDelayed(it, 3500) }
    }

    /** Someone tapped the frame: that gets closer to it, or back again. */
    private fun touched(x: Float, y: Float) {
        val out = if (opened != null) frame.closeUp else approach.near || approach.going
        if (out) farther()
        else if (opened != null) {
            // The other shots would be in the way.
            shelf.dragged()
            frame.approach(true)
        } else {
            if (camera.zoom.most > 1f && aim?.holding == true) approach.start(camera.zoom.want)
            lookAt(x, y, approach.going)
        }
        if (out || opened != null || approach.going) Log.i("HiddenShot", "Closer: ${if (out) "out" else "in"}")
        refresh()
    }

    private fun farther() { if (opened != null) frame.approach(false) else approach.leave() }

    /**
     * Someone tapped the live picture: what's there should be sharp, and have the right light. When it's [nearing], the place
     * moves on the screen, and gets no circle.
     */
    private fun lookAt(x: Float, y: Float, nearing: Boolean = false) {
        if (!hasCamera()) return
        // They've seen the other shots, and want to see the picture now. Another brings them back.
        shelf.dragged()
        if (!nearing) frame.mark(x, y)
        lighter = 0
        keepLight()
        refresh()
        camera.handler.post {
            val img = latest ?: return@post
            // The screen may show the picture larger than the camera has it.
            val k = camera.zoom.over(clock)
            val s = Spot(img, 0.5f + (x - 0.5f) / k, 0.5f + (y - 0.5f) / k)
            spot = s
            hunt.pin(Spot.around(s.x, s.y))
            camera.brighten(0f)
            camera.aim(s.x, s.y, true)
            Log.i("HiddenShot", "Spot: set")
        }
    }

    /** The slider for the light stays a while longer. */
    private fun keepLight() {
        // Someone with a screen reader can have set that they need longer.
        val stay = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(6000, AccessibilityManager.FLAG_CONTENT_CONTROLS)
        lightUntil = SystemClock.uptimeMillis() + stay
        ui.removeCallbacks(dim)
        ui.postDelayed(dim, stay + 50L)
    }
    private val dim = Runnable { refresh() }

    /** Camera thread. The place someone tapped goes along with the scene, and ends with it. */
    private fun followSpot(img: Img, time: Long, held: Boolean, zoom: Float) {
        val s = spot ?: return
        if (!s.stays(img, time, held, zoom)) {
            spot = null
            camera.letGo()
            Log.i("HiddenShot", "Spot: gone")
            return ui.post { lighter = 0; lightUntil = 0; refresh() }.let {}
        }
        if (!held) return
        val now = hunt.pinned()
        if (now == null) hunt.pin(Spot.around(s.x, s.y)) else if (s.follow(now)) camera.aim(s.x, s.y, false)
    }

    private fun choose(r: Recipe) {
        recipe = r
        getPreferences(MODE_PRIVATE).edit().putString("recipe", r.id).apply()
        drawer.mark(r)
        useLook()
        refresh()
    }

    // ---- buttons ----

    private fun nextTimer() {
        wait = when (wait) { 0 -> 3; 3 -> 10; else -> 0 }
        timer.words = if (wait == 0) "" else "$wait s"
        timer.contentDescription = if (wait == 0) "Self-timer, off" else "Self-timer, $wait seconds"
        if (wait == 0) tell("Self-timer off", "The photo is taken right away.") else tell("Self-timer", "The photo comes $wait seconds after you press.")
        refresh()
    }

    private fun flip() {
        if (busy) return
        front = !front
        // First the old camera stops, so that none of its pictures end up with the new one's.
        camera.close()
        dropFrame()
        openCamera()
        if (front) tell("Front camera", "Like a mirror. The saved photo is the right way around.") else tell("Back camera", "Point at something, then tap Find a shot.")
    }

    private fun onLeft() {
        stopCounting()
        when {
            opened != null -> leavePhoto()
            // A tap that was on its way to Photos when the frame came mustn't clear it.
            aim != null -> if (SystemClock.uptimeMillis() - framedAt > 400) dropFrame()
            else -> pickPhoto()
        }
    }

    private fun onRight() {
        stopCounting()
        drawer.close()
        strip.close()
        frame.letGo()
        val o = opened
        if (o != null) return nextInPhoto(o)
        if (looking) return
        looking = true
        clearNote()
        approach.leave()
        camera.handler.post {
            val ready = if (hunt.aim != null) hunt.next() else hunt.take(held)
            if (ready != null) return@post found(ready)
            // Nothing ready yet: the button stays dim until there is.
            wanted = true
            hunt.soon()
            ui.post { refresh() }
        }
    }

    /**
     * Camera thread. Scans what the camera sees, without showing it: waits for a steady, sharp picture, then works out
     * the ideas while the camera goes on. They're ready by the time someone taps.
     */
    private fun search(img: Img, time: Long, zoom: Float) {
        // Saving a photo comes first.
        if (!busy) hunt.ahead(time, held)
        when (hunt.watch(img, time, zoom)) {
            Steady.Step.BEST -> closer = camera.sharp(img)
            Steady.Step.DONE -> {
                val turn = held
                val q = hunt.question(turn) ?: return
                val big = closer?.turned(turn) ?: q.img
                closer = null
                thinking.execute {
                    val ideas = try { val look = eyes.see(big); q.ideas(Stills.faces(big), look.things(3)) } catch (e: Throwable) { Log.w("HiddenShot", "search", e); emptyList() }
                    camera.handler.post {
                        if (!hunt.expects(q)) return@post
                        if (wanted) return@post found(hunt.answer(q, ideas))
                        hunt.keep(q, ideas)
                        Log.i("HiddenShot", "Ready: ${ideas.size}")
                    }
                }
            }
            else -> {}
        }
    }

    /** Camera thread. */
    private fun forget() {
        hunt.stop()
        live.clear()
        closer = null
        wanted = false
    }

    /** Camera thread. */
    private fun found(it: Aim?) {
        wanted = false
        glue.reset()
        if (it == null) live.clear() else { glue.add(it.box, clock); live.show(glue, it.holding, true) }
        val then = seenTo
        val seen = it?.enlarged(camera.zoom.over(clock))
        val all = if (it == null) null else hunt.choices()
        // Cleared in the meantime: then it stays away.
        ui.post { if (then == cleared) { if (opened == null) offer(all); show(seen) } }
    }

    private fun show(it: Aim?) {
        looking = false
        if (opened != null) return
        clearNote()
        if (aim == null && it != null) framedAt = SystemClock.uptimeMillis()
        val another = aim != null
        aim = it
        if (it != null && !knows) { knows = true; getPreferences(MODE_PRIVATE).edit().putBoolean("knows", true).apply() }
        // Someone may be dragging the frame that's gone now.
        if (it == null) { finger = null; live.finger = null }
        frame.show(it?.box, it?.holding ?: true, true)
        if (it == null) tell("Nothing stands out here", "Try another angle, or get closer to something.")
        // The first thing to know is where to point. That a frame can be changed comes with the second one.
        else if (another) hint()
        if (it != null) rightButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        refresh()
    }

    private val makeRoom = Runnable { if (opened == null) { shelf.met(inRing); refresh() } }

    /** The phone points at the shot now, or no longer. */
    private fun met(now: Boolean) {
        inRing = now
        if (now && aim != null && opened == null) {
            Log.i("HiddenShot", "Ring: closed")
            if (rings < LEARNED) getPreferences(MODE_PRIVATE).edit().putInt("rings", ++rings).apply()
            live.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        refresh()
        // There's a moment to look around first, and a hand that slips doesn't bring them back at once.
        ui.removeCallbacks(makeRoom)
        ui.postDelayed(makeRoom, if (now) 2000 else 600)
    }

    /** Says once that the frame can be changed. */
    private fun hint() {
        val kept = getPreferences(MODE_PRIVATE)
        if (kept.getBoolean("hinted", false)) return
        kept.edit().putBoolean("hinted", true).apply()
        tell("Not quite right?", "Drag a corner, a side, or the middle.")
    }

    /** Someone drags the frame to [to]. Null when they let go: then it belongs to the scene again. */
    private fun dragged(to: Box?) {
        val o = opened
        val last = finger
        finger = to
        if (last == null && to != null) shelf.dragged()
        if (o != null) {
            val was = o.idea ?: return
            if (to != null) {
                if (last == null) clearNote()
                o.idea = was.yours(to)
            } else if (last != null) {
                // Another idea may have come in the meantime. What's on the screen counts.
                o.idea = was.yours(last)
                redevelop()
            }
            return refresh()
        }
        val a = aim
        if (a == null) { finger = null; live.finger = null; return }
        if (to != null) {
            if (last == null) { clearNote(); approach.pause() }
            live.finger = to
            aim = Aim(a.idea.yours(to), to, true)
            return refresh()
        }
        if (last == null) return
        // From here on it's known by this one.
        val yours = a.idea.yours(last)
        aim = Aim(yours, last, true)
        refresh()
        camera.handler.post {
            // The camera's picture may be a little wider than the screen.
            val more = camera.zoom.over(clock)
            val now = latest?.let { hunt.fix(it, if (more == 1f) yours else yours.yours(last.enlarged(1 / more))) }
            if (now != null) {
                glue.reset()
                glue.add(now.box, clock)
                live.show(glue, now.holding, false)
            }
            val then = seenTo
            val all = hunt.choices()
            ui.post {
                // On a new scene the other shots are gone.
                if (then == cleared && opened == null && all?.keys != choices?.keys) { offer(all); shelf.dragged() }
                if (finger == null) {
                    live.finger = null
                    // This counts, also when another idea came just before. Not when the frame was cleared.
                    if (now == null) { if (aim?.idea === yours) dropFrame() } else if (aim != null && then == cleared) aim = now.enlarged(more)
                }
                refresh()
            }
        }
    }

    private fun clearNote() {
        note?.let(ui::removeCallbacks)
        note = null
        lastSaved = null
        pill.isClickable = false
    }

    private fun dropFrame() {
        val now = ++cleared
        approach.leave()
        camera.handler.post { seenTo = now; forget() }
        looking = false
        aim = null
        offer(null)
        finger = null
        live.finger = null
        live.clear()
        frame.show(null, true, false)
        clearNote()
        refresh()
    }

    private fun onShutter() {
        if (stopCounting() || busy) return
        frame.letGo()
        val o = opened
        if (o != null) return savePhoto(o)
        if (wait == 0) return shoot(false)
        left = wait + 1
        second.run()
    }

    /** One second less to go. */
    private val second = object : Runnable {
        override fun run() {
            left--
            show(count, left > 0)
            if (left == 0) return shoot(true)
            count.text = "$left"
            count.scaleX = 1.25f
            count.scaleY = 1.25f
            count.animate().scaleX(1f).scaleY(1f).setDuration(250).start()
            shutter.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            refresh()
            ui.postDelayed(this, 1000)
        }
    }

    /** False when it wasn't counting. */
    private fun stopCounting(): Boolean {
        if (left == 0) return false
        left = 0
        ui.removeCallbacks(second)
        show(count, false)
        refresh()
        return true
    }

    /**
     * Takes a photo of what's in the frame, or of everything without one. When a frame got lost it says so. After the
     * self-timer nobody is there to read that, so then it takes a photo [anyway], of everything.
     */
    private fun shoot(anyway: Boolean) {
        if (busy) return
        frame.letGo()
        val a = aim
        if (a != null) Log.i("HiddenShot", "Shutter: ${if (a.holding) "holding" else "lost"}, ${(a.box.visible() * 100).toInt()}% in view")
        val lost = a != null && (!a.holding || a.box.visible() < 0.9f)
        if (!anyway && a != null && !a.holding) return tell("Lost the frame", "Point back at the shot, or tap Another.")
        if (!anyway && lost) return tell("Part of the frame is out of view", "Bring all of it onto the screen first.")
        busy = true
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        live.blink()
        refresh()
        val r = recipe
        val table = lut(r)
        // Without the mirror it leans the other way.
        val mirror = front
        val turn = if (mirror) -held else held
        val framed = a != null && !lost
        camera.handler.post {
            val go = Runnable {
                due = null
                pending = Shot(if (framed) hunt.cutter() else null, r, table, turn, front = mirror, whole = lost)
                camera.shoot()
            }
            // The frame is looked up in the photo, and that goes best when both have the same zoom.
            if (!framed || camera.zoom.close(clock)) return@post go.run()
            due = go
            camera.handler.postDelayed({ if (due === go) go.run() }, 1200)
        }
    }

    /** Feels where down is, for the level. */
    private val level = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            plumb.feel(e.values[0], e.values[1], e.values[2], e.timestamp)
            live.tilted(plumb.lean, (plumb.quarter + displayTurn() / 90) % 2, plumb.crooked)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    // ---- camera ----

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun displayTurn(): Int {
        @Suppress("DEPRECATION")
        return when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun openCamera() {
        allow.visibility = if (hasCamera() || opened != null) View.GONE else View.VISIBLE
        val t = texture ?: return
        if (!resumed || !hasCamera() || opened != null) return
        live.displayTurn = displayTurn()
        approach.stop()
        camera.handler.post { spot = null }
        lighter = 0
        lightUntil = 0
        camera.open(t, displayTurn(), front)
    }

    /** Once, by itself. Not over the instructions: they say what the camera is for. */
    private fun firstAsk() { if (!hasCamera() && !asked && opened == null && !howTo.isOpen) askForCamera() }

    private fun askForCamera() {
        // Android stops asking after two refusals; then only the settings page can change it.
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        asked = true
        openCamera()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        tilt.enable()
        val feel = getSystemService(SensorManager::class.java)
        feel.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { feel.registerListener(level, it, SensorManager.SENSOR_DELAY_UI) }
        live.onResume()
        // The camera opens when the live view has made its texture again (see onTexture).
        firstAsk()
        openCamera()
        refresh()
        // It may have been deleted in the meantime.
        loadLastShot()
    }

    override fun onPause() {
        super.onPause()
        stopCounting()
        resumed = false
        getPreferences(MODE_PRIVATE).edit().apply { for (r in Recipe.ALL) putInt("strength.${r.id}", strength(r)) }.apply()
        tilt.disable()
        getSystemService(SensorManager::class.java).unregisterListener(level)
        camera.close()
        texture = null
        live.onPause()
        if (opened == null) dropFrame()
    }

    override fun onDestroy() {
        super.onDestroy()
        camera.quit()
    }

    override fun onFrame(img: Img, time: Long) {
        latest = img
        clock = time
        val had = camera.zoom.had(time)
        val grown = had / zoomed
        zoomed = had
        val now = hunt.follow(img, time, grown)
        if (now != null) {
            // First of all, so that this picture goes on the screen with its own frame.
            glue.add(now.box, time)
            live.moved(now.holding)
            val seen = now.enlarged(camera.zoom.over(time))
            ui.post {
                // A frame that was cleared, or replaced by a new idea, in the meantime stays as it is.
                if (finger == null && aim?.idea == now.idea && opened == null) {
                    aim = seen
                    frame.show(seen.box, seen.holding, false)
                    refresh()
                }
            }
        }
        followSpot(img, time, now?.holding == true, grown)
        // Not while a photo is about to be taken: that one waits for the zoom.
        if (!busy) {
            val z = camera.zoom
            val to = approach.step(now?.takeIf { it.holding }?.box, had, z.want, z.most, time)
            if (to != z.want) { z.to(to); live.zoomed() }
        }
        due?.let { if (camera.zoom.close(time)) it.run() }
        search(img, time, grown)
        if (drawer.isOpen && time - previewAt > 900_000_000L) {
            previewAt = time
            preview(img.turned(held), null)
        }
    }

    /** Puts [img] in the drawer, developed in every way. It's from the open photo [of], or from the camera when that's null. */
    private fun preview(img: Img, of: Opened?) {
        val mine = previewRound.incrementAndGet()
        previews.execute {
            // While a slider moves there's soon a newer one.
            if (mine != previewRound.get()) return@execute
            val pictures = drawer.develop(img)
            ui.post { if (opened === of) drawer.show(pictures) }
        }
    }

    override fun onPhoto(jpeg: ByteArray?, time: Long) {
        val shot = pending ?: return
        pending = null
        val size = latest
        if (jpeg == null || size == null) return ui.post { done("No photo", "The camera didn't answer. Try again.") }.let {}
        val taken = System.currentTimeMillis()
        work.execute {
            try {
                val whole = Stills.open(jpeg)
                if (shot.cutter == null) return@execute finish(whole, Box.FULL, shot, taken)
                // The frame is on the screen, and the front camera's is as in a mirror.
                val small = Stills.small(whole, size.w, size.h).let { if (shot.front) it.mirrored() else it }
                // The search for the frame shares its memory with the live one, so it runs there.
                val cut = {
                    val box = shot.cutter.cut(small, time).let { if (shot.front) it.mirrored() else it }
                    work.execute { attempt { finish(whole, box, shot, taken) } }
                }
                // The camera thread is gone once the screen is closed.
                if (!camera.handler.post(cut)) cut()
            } catch (e: Throwable) { failed(e) }
        }
    }

    private fun attempt(act: () -> Unit) = try { act() } catch (e: Throwable) { failed(e) }

    private fun failed(e: Throwable) {
        Log.w("HiddenShot", "save", e)
        ui.post { done("Not saved", if (e is OutOfMemoryError) "The phone ran out of memory for this photo." else "Something went wrong. Is the phone full?") }
    }

    /** Worker thread: cut, develop, save, say so. */
    private fun finish(whole: Bitmap, box: Box, shot: Shot, taken: Long) {
        val b = if (shot.shape == null || shot.shape == Shape.NONE) Stills.cut(whole, box, shot.turn)
        else Stills.shape(whole, shot.shape, box).also { whole.recycle() }
        Stills.develop(b, shot.table)
        val uri = Stills.save(this, b, shot.recipe, taken)
        val size = "${b.width} × ${b.height}"
        b.recycle()
        ui.post { done(if (shot.whole) "Lost the frame, saved it all" else "Saved", "$size, in Pictures/Hidden Shot. Tap to open.", uri) }
    }

    private fun done(a: String, b: String, uri: Uri? = null) {
        busy = false
        opened?.let { o ->
            // Only what's really in a photo counts as saved.
            val saved = o.saving
            o.saving = null
            if (uri != null && saved != null) {
                o.kept = saved
                if (o.leaving) closePhoto()
            }
            o.leaving = false
        }
        tell(a, b, uri)
        refresh()
        if (uri != null) loadLastShot()
    }

    private fun loadLastShot() = work.execute {
        val small = Stills.last(applicationContext)
        ui.post { lastShot = small; refresh() }
    }

    override fun onProblem(text: String) {
        camera.handler.post { forget() }
        ui.post { looking = false; if (resumed && opened == null) tell(text, "Close other camera apps, then open Hidden Shot again.") }
    }

    private fun view(uri: Uri) = try {
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (e: Exception) {
        tell("No gallery app", "The photo is in Pictures/Hidden Shot.")
    }

    // ---- a photo from the phone ----

    private fun pickPhoto() {
        val pick = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, 2)
        } catch (e: Exception) {
            tell("No photo picker", "This phone has no app to pick photos with.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (code == 2 && result == RESULT_OK && uri != null) openPhoto(uri)
    }

    private fun openPhoto(uri: Uri) {
        tell("Opening your photo", "One moment.")
        work.execute {
            try {
                val plain = Stills.open(contentResolver, uri, 2_200_000.0)
                val o = Opened(uri, plain, Stills.small(plain), takenAt(uri))
                val pictures = drawer.develop(o.small, both = true)
                ui.post {
                    if (isDestroyed) return@post
                    camera.close()
                    stopCounting()
                    aim = null
                    offer(null)
                    finger = null
                    live.finger = null
                    camera.handler.post { forget() }
                    looking = false
                    opened = o
                    allow.visibility = View.GONE
                    frame.show(null, true, false)
                    frame.photo = plain
                    frame.plain = plain
                    drawer.show(pictures)
                    clearNote()
                    redevelop()
                    refresh()
                    Log.i("HiddenShot", "Photo: open")
                    nextInPhoto(o)
                }
            } catch (e: Throwable) {
                Log.w("HiddenShot", "open", e)
                ui.post { tell("Can't open that photo", "Try a JPEG, PNG or HEIC picture.") }
            }
        }
    }

    /** When the photo was taken, or now if it doesn't say. */
    private fun takenAt(uri: Uri): Long = try {
        contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }?.takeIf { it > 0 }
    } catch (e: Exception) { null } ?: System.currentTimeMillis()

    /** Shows the open photo the way it's set now: its look, its edits, and how it's turned. */
    private fun redevelop() {
        val o = opened ?: return
        val r = recipe
        val edit = o.edit
        val shape = o.shape
        val around = o.idea?.box
        val mine = ++round
        developing.execute {
            // While a slider moves there's soon a newer one.
            if (mine != round) return@execute
            try {
                if (o.shaped.first != shape) {
                    o.shaped = shape to if (shape == Shape.NONE) o.plain else Stills.shape(o.plain, shape)
                    o.small = Stills.small(o.shaped.second)
                }
                val plain = o.shaped.second
                val b = plain.copy(Bitmap.Config.ARGB_8888, true)
                Stills.develop(b, lut(r).with(edit), around ?: Box.FULL)
                ui.post {
                    // They come in order, so each one goes on the screen, also when the slider has moved on. But after
                    // another turn the frame fits only the next one.
                    if (opened !== o || shape.turn != o.shape.turn) { b.recycle(); return@post }
                    val old = frame.photo
                    frame.photo = b
                    if (old !== frame.plain) old?.recycle()
                    frame.plain = plain
                    // The frame turns at the very moment the photo does.
                    if (o.shown != shape) { o.shown = shape; frame.approach(false); frame.show(o.idea?.box, true, false) }
                }
            } catch (e: Throwable) { Log.w("HiddenShot", "develop", e) }
        }
    }

    private fun turnPhoto() {
        val o = opened ?: return
        o.shape = o.shape.copy(turn = (o.shape.turn + 1) % 4)
        o.idea = o.idea?.let { it.copy(box = it.box.turned(1)) }
        redevelop()
        refresh()
    }

    private fun resetPhoto() {
        val o = opened ?: return
        o.idea = o.idea?.let { it.copy(box = it.box.turned(-o.shape.turn)) }
        o.shape = Shape.NONE
        o.edit = Edit.NONE
        redevelop()
        refresh()
    }

    private fun nextInPhoto(o: Opened) {
        if (o.looking) return
        val shape = o.shape
        if (o.ideas.isNotEmpty() && o.ideasFor == shape) {
            // Round and round: after the last idea comes the first.
            o.at = (o.at + 1) % o.ideas.size
            o.idea = o.ideas[o.at]
            return showIdea(o)
        }
        o.looking = true
        refresh()
        thinking.execute {
            var scene: Img? = null
            val found = try {
                val b = if (shape == Shape.NONE) o.plain else Stills.shape(o.plain, shape)
                val look = eyes.see(Stills.small(b, Spotter.SIDE))
                scene = Stills.small(b, 640)
                Finder.find(Stills.small(b), Stills.faces(Stills.small(b, 1024)), seen = look.things(10))
            } catch (e: Throwable) { Log.w("HiddenShot", "search", e); emptyList() }
            ui.post {
                o.looking = false
                if (opened !== o) return@post
                // Turned or straightened in the meantime.
                if (o.shape != shape) return@post nextInPhoto(o)
                o.ideas = found
                o.ideasFor = shape
                o.scene = scene
                o.at = 0
                if (found.isEmpty()) {
                    tell("Nothing stands out in this one", "You can still give it a look, and save it.")
                    return@post refresh()
                }
                o.idea = found[0]
                showIdea(o)
            }
        }
    }

    private fun showIdea(o: Opened) {
        offer(o.scene?.let { Choices(it, o.ideas) })
        clearNote()
        hint()
        frame.show(o.idea?.box, true, true)
        // Its dark corners go with the frame.
        redevelop()
        refresh()
    }

    private fun savePhoto(o: Opened) {
        busy = true
        o.saving = o.edit to o.shape
        refresh()
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        tell("Saving", "Your original stays as it is.")
        val shot = Shot(null, recipe, lut(recipe).with(o.edit), 0, o.shape)
        val box = o.idea?.box ?: Box.FULL
        work.execute { attempt { finish(Stills.open(contentResolver, o.uri), box, shot, o.taken) } }
    }

    /** Edits that aren't in any photo yet aren't thrown away without a word. */
    private fun leavePhoto() {
        val o = opened ?: return
        // It's on its way: the edits are in it.
        if (o.unsaved && o.saving != o.edit to o.shape) ask.open() else closePhoto()
    }

    private fun saveAndClose() {
        val o = opened ?: return
        if (busy) return tell("Still saving", "One moment, then try again.")
        o.leaving = true
        savePhoto(o)
    }

    private fun closePhoto() {
        opened = null
        offer(null)
        round++
        finger = null
        strip.close()
        frame.photo = null
        frame.plain = null
        frame.show(null, true, false)
        clearNote()
        openCamera()
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            howTo.isOpen -> howTo.close()
            ask.isOpen -> ask.close()
            left > 0 -> stopCounting()
            drawer.isOpen -> drawer.close()
            strip.isOpen -> strip.close()
            if (opened != null) frame.closeUp else aim != null && approach.near -> { farther(); refresh() }
            opened != null -> leavePhoto()
            aim != null -> dropFrame()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** The volume buttons take the photo, as long as there's a camera picture to take. */
    private fun shoots(code: Int) = (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA) &&
        opened == null && !howTo.isOpen && hasCamera()

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (!shoots(code)) return super.onKeyDown(code, e)
        if (e.repeatCount == 0) onShutter()
        return true
    }

    override fun onKeyUp(code: Int, e: KeyEvent) = shoots(code) || super.onKeyUp(code, e)

    private companion object {
        /** Nobody needs the long instructions after this many times. */
        const val LEARNED = 3
        /** In dp. */
        const val GAP = 8
        const val SIDE = 16
        /** What's between the picture and the buttons, and under them. */
        const val ROWS = 48 + 3 * GAP
        const val COMPARE = "Hold the picture to compare."
        /** Lives as long as the app, so closing the screen doesn't stop a photo from being saved. */
        val work = Executors.newSingleThreadExecutor()
        /** Looking for shots, so that a photo being saved doesn't hold it up. */
        val thinking = Executors.newSingleThreadExecutor()
        /** The open photo, as it goes on the screen. A slider waits for nothing else. */
        val developing = Executors.newSingleThreadExecutor()
        /** The drawer's little pictures. They don't wait for a search or for a photo being saved. */
        val previews = Executors.newSingleThreadExecutor()
    }
}
