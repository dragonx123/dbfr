package dev.hiddenshot.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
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
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.hiddenshot.core.Aim
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Cutter
import dev.hiddenshot.core.Edit
import dev.hiddenshot.core.Finder
import dev.hiddenshot.core.Glue
import dev.hiddenshot.core.Guide
import dev.hiddenshot.core.Hunt
import dev.hiddenshot.core.Idea
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe
import dev.hiddenshot.core.Spotter
import dev.hiddenshot.core.Steady
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
    private lateinit var slide: Slide
    private lateinit var pill: Pill
    private lateinit var corners: Corners
    private lateinit var look: TextView
    private lateinit var leftButton: IconButton
    private lateinit var rightButton: IconButton
    private lateinit var shutter: Shutter
    private lateinit var allow: LinearLayout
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
    /** [table] is the look as it was when the photo was taken. [shape] is only for an opened photo. */
    private class Shot(val cutter: Cutter?, val recipe: Recipe, val table: Lut, val turn: Int, val shape: Shape? = null)

    // The live frame, as the screen last knew it.
    private var aim: Aim? = null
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
        /** How the photo stood when [ideas] were found. They don't fit it any other way. */
        var ideasFor: Shape? = null
        var looking = false
        /** The frame on the photo: one of the ideas, or someone's own. */
        var idea: Idea? = null
        @Volatile var edit = Edit.NONE
        var shape = Shape.NONE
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
        for (r in Recipe.ALL) kept.getInt("strength.${r.id}", 100).let { if (it != 100) strengths[r.id] = it }

        live = LiveView(this, camera.zoom).apply { onTexture = { texture = it; openCamera() } }
        frame = FrameView(this).apply {
            onZoom = { if (it == null) camera.zoom.rest() else { camera.zoom.by(it); live.zoomed() } }
            onLive = { if (aim == null) null else live.drawn }
            onDrag = ::dragged
            onCorner = { corners.tight = it }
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
        val words = FrameLayout(this).apply { addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL)) }
        val gap = LookDrawer.GAP
        fun room(right: Int, bottom: Int) = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16 + right), dp(16 + bottom)) }
        stage.addView(words, room(0, 0))

        strip = EditStrip(this, { tool = it; refresh() }, ::turnPhoto, ::resetPhoto)
        stage.addView(strip, FrameLayout.LayoutParams(-1, dp(EditStrip.HEIGHT), Gravity.BOTTOM).apply { setMargins(dp(gap), 0, dp(gap), dp(gap)) })
        editTab = round(R.drawable.ic_edit, "Edit the photo") { if (strip.isOpen) strip.close() else { drawer.close(); strip.open() } }
        editTab.visibility = View.GONE
        strip.onOpen = { open ->
            light(editTab, open)
            words.layoutParams = room(0, if (open) EditStrip.HEIGHT + gap - 4 else 0)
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
            words.layoutParams = room(if (open) LookDrawer.WIDTH + gap else 0, 0)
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
                addView(editTab, FrameLayout.LayoutParams(dp(48), -1, Gravity.START).apply { leftMargin = dp(SIDE) })
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(GAP); bottomMargin = dp(GAP) })
            spare()
            addView(bar, LinearLayout.LayoutParams(-1, dp(142)).apply { setMargins(dp(SIDE), 0, dp(SIDE), dp(GAP)) })
            spare()
            setOnApplyWindowInsetsListener { v, i ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(s.left, s.top, s.right, s.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
                }
                i
            }
        }
        // The live picture sits behind the window, so nothing above it may be painted over it.
        root.background = null
        setContentView(root)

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
        shutter.framed = framed
        shutter.contentDescription = when { o != null -> "Save"; framed -> "Take what's in the frame"; else -> "Take a photo" }
        shutter.isEnabled = !busy && (o != null || hasCamera())
        shutter.invalidate()
        rightButton.isEnabled = if (o != null) !o.looking else hasCamera() && !looking
        rightButton.alpha = if (rightButton.isEnabled) 1f else 0.4f
        if (note != null) return
        val idea = if (o != null) o.idea else a?.idea
        when {
            idea != null -> {
                pill.say(idea.title, if (o != null && strip.isOpen) COMPARE else if (o != null || finger != null) idea.kind.why
                else Guide.say(a!!.box.turned(held), a.holding))
            }
            o != null -> pill.say("Your photo", if (strip.isOpen) COMPARE else "Pick a film, edit it, or find a shot in it.")
            else -> pill.hush()
        }
    }

    /** The row under the picture: the name of the look, or the slider of what's open. */
    private fun refreshRow() {
        val o = opened
        val r = recipe
        if (look.text.toString() != r.name) look.text = r.name
        val edits = o != null && strip.isOpen
        val sliding = edits || drawer.isOpen && r.id != "none"
        show(editTab, o != null)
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
        } else if (sliding) slide.set(r.name, "Strength of ${r.name}", 0, 100, strength(r), Int::toString)
    }

    private fun show(v: View, on: Boolean) { val to = if (on) View.VISIBLE else View.GONE; if (v.visibility != to) v.visibility = to }

    /** The slider under the picture was moved: it changes the tool in use, or how strong the look is. */
    private fun slid(v: Int) {
        val o = opened
        if (o != null && strip.isOpen) {
            if (tool == Tool.STRAIGHTEN) o.shape = o.shape.copy(tilt = v) else o.edit = tool.put(o.edit, v)
            redevelop()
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

    private fun choose(r: Recipe) {
        recipe = r
        getPreferences(MODE_PRIVATE).edit().putString("recipe", r.id).apply()
        drawer.mark(r)
        useLook()
        refresh()
    }

    // ---- buttons ----

    private fun onLeft() {
        when {
            opened != null -> closePhoto()
            // A tap that was on its way to Photos when the frame came mustn't clear it.
            aim != null -> if (SystemClock.uptimeMillis() - framedAt > 400) dropFrame()
            else -> pickPhoto()
        }
    }

    private fun onRight() {
        drawer.close()
        strip.close()
        frame.letGo()
        val o = opened
        if (o != null) return nextInPhoto(o)
        if (looking) return
        looking = true
        clearNote()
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
        // Cleared in the meantime: then it stays away.
        ui.post { if (then == cleared) show(seen) }
    }

    private fun show(it: Aim?) {
        looking = false
        if (opened != null) return
        clearNote()
        if (aim == null && it != null) framedAt = SystemClock.uptimeMillis()
        aim = it
        // Someone may be dragging the frame that's gone now.
        if (it == null) { finger = null; live.finger = null }
        frame.show(it?.box, it?.holding ?: true, true)
        if (it == null) tell("Nothing stands out here", "Try another angle, or get closer to something.")
        else hint()
        if (it != null) rightButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        refresh()
    }

    /** The very first frame says that it can be changed. */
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
            if (last == null) clearNote()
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
            ui.post {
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
        camera.handler.post { seenTo = now; forget() }
        looking = false
        aim = null
        finger = null
        live.finger = null
        live.clear()
        frame.show(null, true, false)
        clearNote()
        refresh()
    }

    private fun onShutter() {
        if (busy) return
        frame.letGo()
        val o = opened
        if (o != null) return savePhoto(o)
        val a = aim
        if (a != null) Log.i("HiddenShot", "Shutter: ${if (a.holding) "holding" else "lost"}, ${(a.box.visible() * 100).toInt()}% in view")
        if (a != null && !a.holding) return tell("Lost the frame", "Point back at the shot, or tap Another.")
        if (a != null && a.box.visible() < 0.9f) return tell("Part of the frame is out of view", "Bring all of it onto the screen first.")
        busy = true
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        live.blink()
        frame.alpha = 0.3f
        frame.animate().alpha(1f).setDuration(220).start()
        refresh()
        val r = recipe
        val table = lut(r)
        val turn = held
        val framed = a != null
        camera.handler.post {
            val go = Runnable {
                due = null
                pending = Shot(if (framed) hunt.cutter() else null, r, table, turn)
                camera.shoot()
            }
            // The frame is looked up in the photo, and that goes best when both have the same zoom.
            if (!framed || camera.zoom.close(clock)) return@post go.run()
            due = go
            camera.handler.postDelayed({ if (due === go) go.run() }, 1200)
        }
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
        camera.open(t, displayTurn())
    }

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
        live.onResume()
        // The camera opens when the live view has made its texture again (see onTexture).
        if (!hasCamera() && !asked && opened == null) askForCamera()
        openCamera()
        refresh()
        // It may have been deleted in the meantime.
        loadLastShot()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        getPreferences(MODE_PRIVATE).edit().apply { for (r in Recipe.ALL) putInt("strength.${r.id}", strength(r)) }.apply()
        tilt.disable()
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
                val small = Stills.small(whole, size.w, size.h)
                // The search for the frame shares its memory with the live one, so it runs there.
                val cut = {
                    val box = shot.cutter.cut(small, time)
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
        ui.post { done("Saved", "$size, in Pictures/Hidden Shot. Tap to open.", uri) }
    }

    private fun done(a: String, b: String, uri: Uri? = null) {
        busy = false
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
                    aim = null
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
                    if (o.shown != shape) { o.shown = shape; frame.show(o.idea?.box, true, false) }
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
            val found = try {
                val b = if (shape == Shape.NONE) o.plain else Stills.shape(o.plain, shape)
                val look = eyes.see(Stills.small(b, Spotter.SIDE))
                Finder.find(Stills.small(b), Stills.faces(Stills.small(b, 1024)), seen = look.things(10))
            } catch (e: Throwable) { Log.w("HiddenShot", "search", e); emptyList() }
            ui.post {
                o.looking = false
                if (opened !== o) return@post
                // Turned or straightened in the meantime.
                if (o.shape != shape) return@post nextInPhoto(o)
                o.ideas = found
                o.ideasFor = shape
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
        clearNote()
        hint()
        frame.show(o.idea?.box, true, true)
        // Its dark corners go with the frame.
        redevelop()
        refresh()
    }

    private fun savePhoto(o: Opened) {
        busy = true
        refresh()
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        tell("Saving", "Your original stays as it is.")
        val shot = Shot(null, recipe, lut(recipe).with(o.edit), 0, o.shape)
        val box = o.idea?.box ?: Box.FULL
        work.execute { attempt { finish(Stills.open(contentResolver, o.uri), box, shot, o.taken) } }
    }

    private fun closePhoto() {
        opened = null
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
            drawer.isOpen -> drawer.close()
            strip.isOpen -> strip.close()
            opened != null -> closePhoto()
            aim != null -> dropFrame()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private companion object {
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
