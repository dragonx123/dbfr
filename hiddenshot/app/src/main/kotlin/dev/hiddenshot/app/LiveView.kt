package dev.hiddenshot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.SystemClock
import android.util.Log
import dev.hiddenshot.core.Auto
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Glue
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Ring
import dev.hiddenshot.core.Zoom
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The live picture, developed with the chosen recipe as you watch, and the frame on it. The two are drawn in one go,
 * each picture with the frame that was found in that very picture, so the frame stays glued to the scene. The dot in
 * the middle of the frame shows where to point the phone: it has to come into the ring in the middle of the picture.
 */
class LiveView(context: Context, private val zoom: Zoom) : GLSurfaceView(context), GLSurfaceView.Renderer {
    /** Called on the main thread with the texture the camera should draw into. */
    var onTexture: (SurfaceTexture) -> Unit = {}
    @Volatile var displayTurn = 0
    /** Called on the main thread when the dot has come into the ring, or has left it. */
    var onMet: (Boolean) -> Unit = {}
    /** Called on the main thread when it's time to take the photo by itself. */
    var onShoot: () -> Unit = {}
    /** Whether it may do that. */
    @Volatile var auto = false
        set(v) { if (field != v) { field = v; requestRender() } }
    /** It's about to. */
    @Volatile var waiting = false
        private set
    /** How the phone is held: how far from straight, and whether that shows. */
    private class Held(val lean: Float, val quarter: Int, val crooked: Boolean)
    @Volatile private var how = Held(0f, 0, false)

    /** The frame, and where a glide to it began: at [from], [since] this many milliseconds on the clock. */
    private class Mark(val glue: Glue, val from: Box?, val since: Long)
    @Volatile private var mark: Mark? = null
    @Volatile private var holding = true
    /** Where the frame was last drawn. */
    @Volatile var drawn: Box? = null
        private set
    /** While someone drags the frame it's here, and not where the tracker has it. */
    @Volatile var finger: Box? = null
        set(v) { field = v; requestRender() }
    @Volatile private var blinked = 0L
    private val dp = resources.displayMetrics.density
    // The drawing thread only.
    private var wide = 1f
    private var keptWide = 1
    private var keptHigh = 1
    private var high = 1f
    private val ring = Ring()
    private val self = Auto()
    /** How clearly the level shows, and when that was last worked out. */
    private var level = 0f
    private var levelled = 0L
    /** The last few camera pictures, each kept until its own frame is known. */
    private class Kept(val texture: Int, val buffer: Int) { var time = 0L }
    private var kept = emptyList<Kept>()
    /** The time of the picture that's on the screen. */
    private var shown = 0L
    private var glued = 0
    private var guessed = 0
    /** For the log: the zoom on the screen when it last stood still, by the last picture, and its biggest step since. */
    private var stood = 1f
    private var was = 1f
    private var leap = 1f
    private var steps = 0

    private var texture: SurfaceTexture? = null
    @Volatile private var lut: Lut? = null
    @Volatile private var fresh = false
    private var keeping = 0
    private var program = 0
    private val names = IntArray(2)
    private val st = FloatArray(16)

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Shows the frame that [glue] knows the place of. [glide] slides it there from where the last one was. Any thread. */
    fun show(glue: Glue, hold: Boolean, glide: Boolean) {
        holding = hold
        synchronized(this) {
            mark = Mark(glue, if (glide) drawn ?: Box(-0.1f, -0.1f, 1.1f, 1.1f) else null, SystemClock.uptimeMillis())
            // A glide is drawn as often as the screen can, not only when the camera has a new picture.
            if (glide) renderMode = RENDERMODE_CONTINUOUSLY
        }
        renew()
        requestRender()
    }

    /** This frame may have a photo taken by itself, also when it had one. */
    fun renew() = queueEvent { self.renew(SystemClock.uptimeMillis()) }

    /** The phone is turned [lean] degrees from straight. */
    fun tilted(lean: Float, quarter: Int, crooked: Boolean) {
        val was = how
        how = Held(lean, quarter, crooked)
        if (crooked || was.crooked) requestRender()
    }

    /** The frame dims for a moment: the photo is being taken. */
    fun blink() {
        queueEvent { self.used() }
        blinked = SystemClock.uptimeMillis()
        requestRender()
    }

    /** No frame. Any thread. */
    fun clear() {
        synchronized(this) { mark = null }
        requestRender()
    }

    /** The tracker has found the frame in the newest picture: time to draw the two together. Any thread. */
    fun moved(hold: Boolean) {
        holding = hold
        requestRender()
    }

    /** Two fingers changed the zoom. */
    fun zoomed() = requestRender()

    fun use(table: Lut) {
        lut = table
        fresh = true
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        keeping = link(KEEP)
        program = link(FRAGMENT)
        // The old ones went with the old surface.
        kept = emptyList()
        GLES20.glGenTextures(2, names, 0)
        for ((i, kind) in listOf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_2D).withIndex()) {
            GLES20.glBindTexture(kind, names[i])
            smooth(kind)
        }
        fresh = true
        texture?.release()
        val made = SurfaceTexture(names[0])
        made.setOnFrameAvailableListener { requestRender() }
        texture = made
        post { onTexture(made) }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        wide = w.toFloat()
        high = h.toFloat()
        for (k in kept) {
            GLES20.glDeleteTextures(1, intArrayOf(k.texture), 0)
            GLES20.glDeleteFramebuffers(1, intArrayOf(k.buffer), 0)
        }
        // The camera's picture is never wider than this, so neither is a kept one.
        keptWide = min(w, 1080)
        keptHigh = h * keptWide / w
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        kept = List(KEPT) {
            val n = IntArray(2)
            GLES20.glGenTextures(1, n, 0)
            GLES20.glGenFramebuffers(1, n, 1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, n[0])
            smooth(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, keptWide, keptHigh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, n[1])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, n[0], 0)
            Kept(n[0], n[1])
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun smooth(kind: Int) {
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    /** Puts the camera's newest picture with the others, upright, in place of the oldest. */
    private fun keep(time: Long) {
        if (kept.any { it.time == time }) return
        // A clock that jumped back: the others would never go.
        if (kept.any { it.time > time }) kept.forEach { it.time = 0 }
        val k = kept.minBy { it.time }
        k.time = time
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, k.buffer)
        GLES20.glViewport(0, 0, keptWide, keptHigh)
        GLES20.glUseProgram(keeping)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(keeping, "cam"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(keeping, "st"), 1, false, st, 0)
        fill(keeping, displayTurn / 90)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    /** The glide of [m] is over. Not if a new one has begun in the meantime. */
    private fun rest(m: Mark?) = synchronized(this) {
        if (mark === m) { mark = m?.let { Mark(it.glue, null, 0) }; renderMode = RENDERMODE_WHEN_DIRTY }
    }

    /** Where the frame goes on the picture that's about to be drawn. */
    private fun place(m: Mark?, time: Long, new: Boolean, scale: Float): Box? {
        val now = m?.glue?.at(time)
        if (m == null || now == null) {
            // Cleared in the middle of a glide.
            if (renderMode != RENDERMODE_WHEN_DIRTY) rest(m)
            return null
        }
        if (new) {
            if (now.exact) glued++ else guessed++
            if (glued + guessed == 150) {
                Log.i("HiddenShot", "Glued: $glued of 150 pictures")
                glued = 0
                guessed = 0
            }
        }
        val to = now.box.enlarged(scale)
        val from = m.from ?: return to
        val t = (SystemClock.uptimeMillis() - m.since) / GLIDE
        if (t >= 1f) {
            rest(m)
            return to
        }
        // Quick at first, then settling.
        val k = 1f - (1f - t.coerceAtLeast(0f)).pow(3.6f)
        return Box(from.l + (to.l - from.l) * k, from.t + (to.t - from.t) * k, from.r + (to.r - from.r) * k, from.b + (to.b - from.b) * k)
    }

    /** Says how evenly it zoomed, once it's done. */
    private fun note(seen: Float, time: Long) {
        if (seen != was) {
            leap = max(leap, max(seen / was, was / seen))
            steps++
            was = seen
        }
        if (zoom.moving || steps == 0 || !zoom.caughtUp(time)) return
        Log.i("HiddenShot", "Zoom: from %.2f to %.2f in %d steps, the biggest %.3f".format(java.util.Locale.ROOT, stood, seen, steps, leap))
        stood = seen
        leap = 1f
        steps = 0
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val tex = texture ?: return
        val look = lut ?: return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        tex.updateTexImage()
        if (tex.timestamp == 0L) return
        if (kept.isEmpty()) return
        tex.getTransformMatrix(st)
        keep(tex.timestamp)
        val m = mark
        val times = kept.map { it.time }.filter { it > 0 }
        val time = if (m == null) times.max() else m.glue.next(times, shown)
        val new = time != shown
        shown = time
        GLES20.glViewport(0, 0, wide.toInt(), high.toInt())
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, kept.first { it.time == time }.texture)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, names[1])
        if (fresh) {
            // First the flag, then the colours: a recipe picked at this very moment is then loaded with the next picture.
            fresh = false
            val table = lut ?: return
            val n = Lut.SIZE
            val b = Bitmap.createBitmap(table.strip, n * n, n, Bitmap.Config.ARGB_8888)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            b.recycle()
        }
        GLES20.glUseProgram(program)
        fun at(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glUniform1i(at("cam"), 0)
        GLES20.glUniform1i(at("lut"), 1)
        // The screen zooms by itself, as often as it can, and the camera's pictures catch up with it.
        val scale = zoom.scale(time, System.nanoTime())
        if (zoom.moving) requestRender()
        note(scale * zoom.had(time), time)
        val part = 1 / scale
        val edge = (1 - part) / 2
        GLES20.glUniformMatrix4fv(at("st"), 1, false, floatArrayOf(part, 0f, 0f, 0f, 0f, part, 0f, 0f, 0f, 0f, 1f, 0f, edge, edge, 0f, 1f), 0)
        GLES20.glUniform1f(at("dark"), look.vignette)
        val framed = place(m, time, new, scale).let { finger ?: it }
        drawn = framed
        // The saved photo ends at the frame, so that's where the recipe's dark corners go.
        val b = framed ?: Box.FULL
        GLES20.glUniform4f(at("box"), b.l, b.t, b.r, b.b)
        GLES20.glUniform2f(at("size"), wide, high)
        GLES20.glUniform1f(at("dp"), dp)
        val ink = if (holding || finger != null) Colours.ACCENT else Colours.LOST
        GLES20.glUniform4f(at("ink"), (ink shr 16 and 255) / 255f, (ink shr 8 and 255) / 255f, (ink and 255) / 255f,
            if (framed == null) 0f else (0.3f + 0.7f * (SystemClock.uptimeMillis() - blinked) / 220f).coerceIn(0.3f, 1f))
        aim(framed, ::at)
        fill(program, 0)
    }

    /** The dot in the middle of the frame, and the ring it has to come into. */
    private fun aim(framed: Box?, at: (String) -> Int) {
        val was = ring.met
        if (framed == null) ring.reset() else {
            // A dot that would be off the picture waits at its edge.
            val pad = 28 * dp
            val x = (framed.cx * wide).coerceIn(pad, wide - pad)
            val y = (framed.cy * high).coerceIn(pad, high - pad)
            val free = holding && finger == null && mark?.from == null
            ring.see((x - wide / 2) / dp, (y - high / 2) / dp, framed.visible(), free, SystemClock.uptimeMillis())
            GLES20.glUniform2f(at("mark"), x, y)
            GLES20.glUniform4f(at("ring"), wide / 2 + ring.x * dp, high / 2 + ring.y * dp, ring.shut, ring.pulse)
            GLES20.glUniform1f(at("tick"), ring.tick)
            val now = SystemClock.uptimeMillis()
            val h = how
            // First the dot goes into the ring, then the phone gets straight, and then it shoots.
            if (self.see(auto && ring.met && !h.crooked, (x - wide / 2) / dp, (y - high / 2) / dp, now)) post { onShoot() }
            waiting = self.waiting
            GLES20.glUniform1f(at("count"), if (waiting) self.filled else -1f)
            val goal = if (ring.met && h.crooked) 1f else 0f
            level += (goal - level).coerceIn(-1f, 1f) * min((now - levelled) / 120f, 1f)
            if (abs(goal - level) < 0.02f) level = goal
            levelled = now
            // Down the screen is more, so clockwise is too. The true level goes the other way than the phone.
            val flat = Math.toRadians(90.0 * h.quarter)
            val real = flat - Math.toRadians(h.lean.toDouble())
            GLES20.glUniform4f(at("lines"), cos(flat).toFloat(), sin(flat).toFloat(), cos(real).toFloat(), sin(real).toFloat())
            val half = (if (h.quarter == 0) framed.w * wide else framed.h * high) / 2 / dp
            GLES20.glUniform2f(at("level"), level, (half - 14).coerceIn(54f, 110f))
            if (ring.moving || waiting || level != goal) requestRender()
        }
        if (framed == null) { waiting = false; level = 0f }
        val met = ring.met
        if (met != was) post { onMet(met) }
    }

    /** Draws over the whole surface with [program], the picture turned by [turns] quarters. */
    private fun fill(program: Int, turns: Int) {
        val pos = GLES20.glGetAttribLocation(program, "pos")
        val uv = GLES20.glGetAttribLocation(program, "uv")
        val corners = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for ((x, y) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)) {
            var u = x
            var v = y
            repeat(turns) { val t = u; u = v; v = 1 - t }
            corners.put(x * 2 - 1).put(y * 2 - 1).put(u).put(v)
        }
        corners.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, corners)
        GLES20.glEnableVertexAttribArray(pos)
        val second = corners.duplicate().apply { position(2) }
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, second)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun link(fragment: String): Int {
        fun part(kind: Int, code: String): Int {
            val s = GLES20.glCreateShader(kind)
            GLES20.glShaderSource(s, code)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, part(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(p, part(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(p)
        return p
    }

    private companion object {
        /** Enough for the longest that a picture waits, at 30 a second. */
        const val KEPT = 6
        const val GLIDE = 700f

        const val VERTEX = """
            attribute vec2 pos;
            attribute vec2 uv;
            uniform mat4 st;
            varying vec2 at;
            varying vec2 spot;
            void main() {
                gl_Position = vec4(pos, 0.0, 1.0);
                at = (st * vec4(uv, 0.0, 1.0)).xy;
                spot = vec2(pos.x * 0.5 + 0.5, 0.5 - pos.y * 0.5);
            }"""

        const val KEEP = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES cam;
            varying vec2 at;
            void main() { gl_FragColor = vec4(clamp(texture2D(cam, at).rgb, 0.0, 1.0), 1.0); }"""

        // The recipe table is 32 squares side by side; blue falls between two of them.
        const val FRAGMENT = """
            #define ROUND ${FrameView.ROUND}
            #define RING ${Ring.RADIUS}
            precision highp float;
            uniform sampler2D cam;
            uniform sampler2D lut;
            uniform float dark;
            uniform vec4 box;
            uniform vec2 size;
            uniform float dp;
            uniform vec4 ink;
            uniform vec2 mark;
            uniform vec4 ring;
            uniform float tick;
            uniform float count;
            uniform vec4 lines;
            uniform vec2 level;
            varying vec2 at;
            varying vec2 spot;
            // How much of a pixel is inside something whose edge is this many dp away.
            float cover(float inside) { return clamp(inside * dp + 0.5, 0.0, 1.0); }
            // How far from the level on both sides of the ring, which goes this way.
            float side(vec2 v, vec2 way) {
                vec2 q = abs(vec2(dot(v, way), way.x * v.y - way.y * v.x));
                return length(vec2(q.x - clamp(q.x, 34.0, level.y), q.y));
            }
            void main() {
                vec3 c = clamp(texture2D(cam, at).rgb, 0.0, 1.0) * 31.0;
                float low = min(floor(c.b), 30.0);
                vec2 p = vec2((c.r + 0.5) / 1024.0, (c.g + 0.5) / 32.0);
                vec3 a = texture2D(lut, p + vec2(low / 32.0, 0.0)).rgb;
                vec3 b = texture2D(lut, p + vec2((low + 1.0) / 32.0, 0.0)).rgb;
                vec2 n = (spot - box.xy) / (box.zw - box.xy) * 2.0 - 1.0;
                float d = min(dot(n, n) / 2.0, 1.0);
                vec3 col = mix(a, b, c.b - low) * (1.0 - dark * 1.6 * d * d);
                if (ink.a > 0.0) {
                    // In pixels, from the middle of the frame. All four corners look the same, so one is enough.
                    vec2 hs = (box.zw - box.xy) * 0.5 * size;
                    vec2 q = abs((spot - (box.xy + box.zw) * 0.5) * size);
                    // The same sizes as in FrameView.
                    float arm = max(min(30.0 * dp, min(hs.x, hs.y) * 2.0 / 3.0), 0.01);
                    float round = min(ROUND * dp, arm * 0.5);
                    vec2 e = q - hs + round;
                    // How far outside the frame. Less than 0 inside it.
                    float beyond = length(max(e, 0.0)) + min(max(e.x, e.y), 0.0) - round;
                    // Darker outside the frame.
                    col = mix(col, vec3(0.024, 0.031, 0.047), 0.46 * clamp(beyond + 0.5, 0.0, 1.0));
                    // The corner itself, ending round, with a soft shadow, so that it shows on a bright sky too.
                    vec2 from = hs - arm;
                    float corner = q.x > from.x && q.y > from.y ? abs(beyond)
                        : min(length(q - vec2(from.x, hs.y)), length(q - vec2(hs.x, from.y)));
                    col *= 1.0 - 0.45 * ink.a * (1.0 - smoothstep(dp, dp * 5.0, corner));
                    col = mix(col, ink.rgb, ink.a * clamp(dp * 1.5 + 0.5 - corner, 0.0, 1.0));

                    // The dot and the ring, in dp from their middles.
                    vec2 v = (spot * size - ring.xy) / dp;
                    float r = length(v);
                    float m = length(spot * size - mark) / dp;
                    if (level.x > 0.0 && r < level.y + 8.0) {
                        float phone = 1.5 - side(v, lines.xy);
                        float real = 1.5 - side(v, lines.zw);
                        float shown = ink.a * level.x;
                        col *= 1.0 - 0.45 * shown * smoothstep(-4.0, 0.0, max(phone, real));
                        col = mix(col, vec3(1.0), 0.6 * shown * cover(phone));
                        col = mix(col, ink.rgb, shown * cover(real));
                    }
                    if (min(r, m) < RING + 24.0) {
                        vec3 tone = mix(vec3(1.0), ink.rgb, ring.z);
                        float rim = mix(1.0, 1.25, ring.z) - abs(r - RING);
                        // The tick outside the ring, on the side of the dot.
                        vec2 to = mark - size * 0.5;
                        vec2 u = to / max(length(to), 1.0);
                        vec2 w = vec2(dot(v, u) - RING - 12.0, abs(u.x * v.y - u.y * v.x));
                        float hook = 1.2 - length(w - vec2(-1.0, 1.0) * clamp((w.y - w.x) * 0.5, 0.0, 5.5));
                        float close = max(max(rim, 8.0 - m), hook - (1.0 - tick) * 6.0);
                        col *= 1.0 - 0.45 * ink.a * smoothstep(-4.0, 0.0, close);
                        col = mix(col, tone, ink.a * mix(0.08, 0.25, ring.z) * cover(RING - r));
                        col = mix(col, tone, ink.a * cover(rim));
                        col = mix(col, vec3(1.0), ink.a * tick * cover(hook));
                        if (count >= 0.0) {
                            // It fills up from the top, clockwise, and its ends are round.
                            float turn = 6.2832 * count;
                            float here = atan(v.x, -v.y);
                            if (here < 0.0) here += 6.2832;
                            float track = 2.0 - abs(r - RING - 9.0);
                            float ends = 2.0 - min(length(v - vec2(0.0, -RING - 9.0)), length(v - (RING + 9.0) * vec2(sin(turn), -cos(turn))));
                            col *= 1.0 - 0.3 * ink.a * smoothstep(-3.0, 0.0, track);
                            col = mix(col, vec3(1.0), ink.a * 0.3 * cover(track));
                            if (count > 0.0) col = mix(col, vec3(1.0), ink.a * cover(here <= turn ? track : ends));
                        }
                        col = mix(col, ink.rgb, ink.a * (1.0 - ring.w) * 0.7 * cover(1.0 - abs(r - RING - 14.0 * ring.w)));
                        col = mix(col, ink.rgb, ink.a * cover(8.0 - m));
                        col = mix(col, vec3(1.0), ink.a * 0.85 * (1.0 - ring.z) * cover(0.75 - abs(m - 8.0)));
                    }
                }
                gl_FragColor = vec4(col, 1.0);
            }"""
    }
}
