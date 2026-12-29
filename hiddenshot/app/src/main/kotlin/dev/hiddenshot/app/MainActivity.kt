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
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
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
import android.widget.LinearLayout
import android.widget.TextView
import dev.hiddenshot.core.Aim
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Cutter
import dev.hiddenshot.core.Finder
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
import kotlin.math.min

class MainActivity : Activity(), CameraEngine.Listener {
    private val ui = Handler(Looper.getMainLooper())
    private val luts = ConcurrentHashMap<String, Lut>()
    private fun lut(r: Recipe) = luts.getOrPut(r.id) { Lut(r) }

    private lateinit var camera: CameraEngine
    private lateinit var live: LiveView
    private lateinit var frame: FrameView
    private lateinit var strip: RecipeStrip
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private lateinit var leftButton: TextView
    private lateinit var rightButton: TextView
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
    private var busy = false
    private var lastSaved: Uri? = null
    private var note: Runnable? = null

    // Camera thread only.
    private val hunt = Hunt()
    /** The best picture of the search so far, at full size. */
    private var closer: Img? = null
    private var latest: Img? = null
    private var stripAt = 0L
    private var pending: Shot? = null
    private class Shot(val cutter: Cutter?, val recipe: Recipe, val turn: Int)

    // The live frame, as the screen last knew it.
    private var aim: Aim? = null
    /** A search is going on. */
    private var looking = false

    /** A photo from the phone, open for finding shots in. */
    private class Opened(val uri: Uri, val plain: Bitmap, val small: Img, val taken: Long) {
        var ideas: List<Idea>? = null
        var at = 0
        val idea get() = ideas?.getOrNull(at)
    }
    private var opened: Opened? = null
    /** Counts the photo pictures being developed, so an old one never lands on top of a newer one. */
    private var round = 0

    // ---- screen ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        camera = CameraEngine(this, this)
        eyes.wake()
        recipe = Recipe.ALL.firstOrNull { it.id == getPreferences(MODE_PRIVATE).getString("recipe", null) } ?: recipe

        live = LiveView(this).apply { onTexture = { texture = it; openCamera() } }
        frame = FrameView(this).apply { onZoom = { camera.zoomBy(it) } }
        allow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xff0e1013.toInt())
            setPadding(dp(32), 0, dp(32), 0)
            isClickable = true
            addView(label(18f, Color.WHITE).apply { text = "Hidden Shot needs the camera to look for shots"; gravity = Gravity.CENTER })
            addView(label(14f, SOFT).apply {
                text = "Pictures stay on this phone. You can also use photos you already have."
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(20))
            })
            addView(button("Allow camera", true) { askForCamera() }, LinearLayout.LayoutParams(-2, dp(48)))
            visibility = View.GONE
        }
        // The picture is 3:4 and as wide as the screen, or smaller on a short screen.
        val stage = object : FrameLayout(this) {
            override fun onMeasure(ws: Int, hs: Int) {
                val w = MeasureSpec.getSize(ws)
                val room = if (MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(hs)
                val h = min(w * 4 / 3, room)
                super.onMeasure(MeasureSpec.makeMeasureSpec(min(w, h * 3 / 4), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            }
        }
        stage.addView(live)
        stage.addView(frame)
        stage.addView(allow)

        title = label(18f, Color.WHITE).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        hint = label(14f, SOFT).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
            addView(title)
            addView(hint)
            setOnClickListener { lastSaved?.let(::view) }
            isClickable = false
        }

        strip = RecipeStrip(this, ::lut) { choose(it) }

        leftButton = button("Photos", false) { onLeft() }
        rightButton = button("Find a shot", true) { onRight() }
        shutter = Shutter().apply { setOnClickListener { onShutter() } }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            addView(leftButton, LinearLayout.LayoutParams(0, dp(52), 1f))
            addView(shutter, LinearLayout.LayoutParams(dp(76), dp(76)).apply { setMargins(dp(12), 0, dp(12), 0) })
            addView(rightButton, LinearLayout.LayoutParams(0, dp(52), 1f))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(words, LinearLayout.LayoutParams(-1, dp(68)))
            // Takes what the fixed rows leave, and gives back what a 3:4 picture doesn't need.
            addView(FrameLayout(this@MainActivity).apply {
                addView(stage, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(strip, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(12), 0, dp(10)) })
            addView(bar, LinearLayout.LayoutParams(-1, dp(84)).apply { bottomMargin = dp(10) })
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

    private fun label(size: Float, colour: Int) = TextView(this).apply { textSize = size; setTextColor(colour) }

    private fun button(text: String, strong: Boolean, act: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER
        maxLines = 1
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (strong) 0xff241800.toInt() else 0xffeceef0.toInt())
        setPadding(dp(14), 0, dp(14), 0)
        val shape = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(if (strong) FrameView.ACCENT else 0xff24282d.toInt()) }
        background = RippleDrawable(ColorStateList.valueOf(0x40ffffff), shape, null)
        setOnClickListener { act() }
    }

    private inner class Shutter : View(this@MainActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        /** A frame is ready to be cut out: the button fills with the frame's colour. */
        var framed = false
            set(v) { if (field != v) { field = v; invalidate() } }

        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f
            val a = if (isEnabled) 255 else 90
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(4).toFloat()
            p.color = Color.WHITE
            p.alpha = a
            c.drawCircle(width / 2f, height / 2f, r - dp(3), p)
            p.style = Paint.Style.FILL
            p.color = if (framed) FrameView.ACCENT else Color.WHITE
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
        name(leftButton, when { o != null -> "Back"; a != null -> "Clear"; else -> "Photos" })
        name(rightButton, if (framed) "Another idea" else "Find a shot")
        shutter.framed = framed
        shutter.contentDescription = when { o != null -> "Save"; framed -> "Take what's in the frame"; else -> "Take a photo" }
        shutter.isEnabled = !busy && (o != null || hasCamera())
        shutter.invalidate()
        rightButton.isEnabled = o != null || hasCamera() && !looking
        rightButton.alpha = if (rightButton.isEnabled) 1f else 0.4f
        if (note != null || looking && o == null) return
        val idea = if (o != null) o.idea else a?.idea
        when {
            idea != null -> {
                say(idea.title, if (o != null) idea.kind.why
                else Guide.say(a!!.box.turned(held), a.holding))
            }
            o != null -> say("Your photo", "Pick a recipe, or let the app look for a shot in it.")
            else -> say(recipe.name, recipe.about)
        }
    }

    private fun say(a: String, b: String) {
        name(title, a)
        name(hint, b)
    }

    /** This runs for every camera frame, so only a real change may touch the layout. */
    private fun name(v: TextView, text: String) { if (v.text.toString() != text) v.text = text }

    /** Says something for a few seconds, then goes back to normal. */
    private fun tell(a: String, b: String, saved: Uri? = null) {
        note?.let(ui::removeCallbacks)
        lastSaved = saved
        (title.parent as View).isClickable = saved != null
        say(a, b)
        note = Runnable {
            note = null
            lastSaved = null
            (title.parent as View).isClickable = false
            refresh()
        }.also { ui.postDelayed(it, 3500) }
    }

    private fun choose(r: Recipe) {
        recipe = r
        getPreferences(MODE_PRIVATE).edit().putString("recipe", r.id).apply()
        strip.mark(r)
        live.use(r, lut(r))
        if (opened != null) redevelop()
        tell(r.name, r.about)
        refresh()
    }

    // ---- buttons ----

    private fun onLeft() {
        when {
            opened != null -> closePhoto()
            aim != null -> dropFrame()
            else -> pickPhoto()
        }
    }

    private fun onRight() {
        val o = opened
        if (o != null) return nextInPhoto(o)
        val again = aim != null
        if (looking) return
        clearNote()
        camera.handler.post {
            val ready = if (again) hunt.next() else null
            if (ready != null) return@post found(ready)
            hunt.look()
            ui.post {
                if (opened != null) return@post
                looking = true
                frame.searching = true
                say("Looking around", "Hold still while I take a careful look.")
                refresh()
            }
        }
    }

    /** Camera thread. Waits for a steady, sharp picture, then works out the ideas while the camera goes on. */
    private fun search(img: Img, time: Long) {
        when (hunt.watch(img, time)) {
            Steady.Step.BEST -> closer = camera.sharp(img)
            Steady.Step.DONE -> {
                val turn = held
                val q = hunt.question(turn) ?: return
                val big = closer?.turned(turn) ?: q.img
                closer = null
                ui.post { if (looking) say("Choosing the frame", "Checking what's in the view.") }
                thinking.execute {
                    val ideas = try { val look = eyes.see(big); q.ideas(Stills.faces(big), look.things(3)) } catch (e: Throwable) { Log.w("HiddenShot", "search", e); emptyList() }
                    camera.handler.post { if (hunt.expects(q)) found(hunt.answer(q, ideas)) }
                }
            }
            else -> {}
        }
    }

    /** Camera thread. */
    private fun found(it: Aim?) = ui.post {
        stopLooking()
        if (opened != null) return@post
        clearNote()
        aim = it
        frame.show(it?.box, it?.holding ?: true, true)
        live.box = it?.box ?: Box.FULL
        if (it == null) tell("Nothing stands out here", "Try another angle, or get closer to something.")
        else rightButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        refresh()
    }.let {}

    private fun stopLooking() {
        looking = false
        frame.searching = false
    }

    private fun clearNote() {
        note?.let(ui::removeCallbacks)
        note = null
        lastSaved = null
        (title.parent as View).isClickable = false
    }

    private fun dropFrame() {
        camera.handler.post { hunt.stop(); closer = null }
        stopLooking()
        aim = null
        live.box = Box.FULL
        frame.show(null, true, false)
        clearNote()
        refresh()
    }

    private fun onShutter() {
        if (busy) return
        val o = opened
        if (o != null) return savePhoto(o)
        val a = aim
        if (a != null && !a.holding) return tell("Lost the frame", "Point back at the shot, or tap Another idea.")
        if (a != null && a.box.visible() < 0.9f) return tell("Part of the frame is out of view", "Bring all of it onto the screen first.")
        busy = true
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        frame.alpha = 0.3f
        frame.animate().alpha(1f).setDuration(220).start()
        refresh()
        val r = recipe
        val turn = held
        val framed = a != null
        camera.handler.post {
            pending = Shot(if (framed) hunt.cutter() else null, r, turn)
            camera.shoot()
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
    }

    override fun onPause() {
        super.onPause()
        resumed = false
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
        search(img, time)
        val now = hunt.follow(img, time)
        if (now != null) ui.post {
            // A frame that was cleared, or replaced by a new idea, in the meantime stays as it is.
            if (aim?.idea == now.idea && opened == null) {
                aim = now
                frame.show(now.box, now.holding, false)
                live.box = now.box
                refresh()
            }
        }
        if (time - stripAt > 900_000_000L) {
            stripAt = time
            val up = img.turned(held)
            work.execute {
                val small = strip.develop(up)
                ui.post { if (opened == null) strip.show(small) }
            }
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
        val b = Stills.cut(whole, box, shot.turn)
        Stills.develop(b, lut(shot.recipe))
        val uri = Stills.save(this, b, shot.recipe, taken)
        val size = "${b.width} × ${b.height}"
        b.recycle()
        ui.post { done("Saved", "$size, in Pictures/Hidden Shot. Tap to open.", uri) }
    }

    private fun done(a: String, b: String, uri: Uri? = null) {
        busy = false
        tell(a, b, uri)
        refresh()
    }

    override fun onProblem(text: String) {
        ui.post { stopLooking(); if (resumed && opened == null) tell(text, "Close other camera apps, then open Hidden Shot again.") }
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
                val pictures = strip.develop(o.small)
                ui.post {
                    if (isDestroyed) return@post
                    camera.close()
                    aim = null
                    camera.handler.post { hunt.stop(); closer = null }
                    stopLooking()
                    opened = o
                    allow.visibility = View.GONE
                    frame.show(null, true, false)
                    frame.photo = plain
                    strip.show(pictures)
                    clearNote()
                    redevelop()
                    refresh()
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

    /** Shows the open photo with the chosen recipe. */
    private fun redevelop() {
        val o = opened ?: return
        val r = recipe
        val mine = ++round
        work.execute {
            if (mine != round) return@execute
            attempt {
                val b = o.plain.copy(Bitmap.Config.ARGB_8888, true)
                Stills.develop(b, lut(r))
                ui.post { if (opened === o && mine == round) frame.photo = b }
            }
        }
    }

    private fun nextInPhoto(o: Opened) {
        val have = o.ideas
        if (have != null && have.isNotEmpty()) {
            // Round and round: after the last idea comes the first.
            o.at = (o.at + 1) % have.size
            return showIdea(o)
        }
        work.execute {
            val look = eyes.see(Stills.small(o.plain, Spotter.SIDE))
            val found = Finder.find(o.small, Stills.faces(Stills.small(o.plain, 1024)), seen = look.things(10))
            ui.post {
                if (opened !== o) return@post
                o.ideas = found
                o.at = 0
                if (found.isEmpty()) tell("Nothing stands out in this one", "You can still save it with a recipe.")
                showIdea(o)
            }
        }
    }

    private fun showIdea(o: Opened) {
        if (o.idea != null) clearNote()
        frame.show(o.idea?.box, true, true)
        refresh()
    }

    private fun savePhoto(o: Opened) {
        busy = true
        refresh()
        shutter.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        tell("Saving", "Your original stays as it is.")
        val shot = Shot(null, recipe, 0)
        val box = o.idea?.box ?: Box.FULL
        work.execute { attempt { finish(Stills.open(contentResolver, o.uri), box, shot, o.taken) } }
    }

    private fun closePhoto() {
        opened = null
        round++
        frame.photo = null
        frame.show(null, true, false)
        clearNote()
        openCamera()
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            opened != null -> closePhoto()
            aim != null -> dropFrame()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private companion object {
        const val SOFT = 0xffb4b9bf.toInt()
        /** Lives as long as the app, so closing the screen doesn't stop a photo from being saved. */
        val work = Executors.newSingleThreadExecutor()
        /** Looking for shots, so that a photo being saved doesn't hold it up. */
        val thinking = Executors.newSingleThreadExecutor()
    }
}
