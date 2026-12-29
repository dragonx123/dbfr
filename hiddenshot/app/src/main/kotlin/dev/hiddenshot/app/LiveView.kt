package dev.hiddenshot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** The live picture, developed with the chosen recipe as you watch. */
class LiveView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    /** Called on the main thread with the texture the camera should draw into. */
    var onTexture: (SurfaceTexture) -> Unit = {}
    /** Where the saved photo's edges are, for the dark corners. */
    @Volatile var box: Box = Box.FULL
    @Volatile var displayTurn = 0

    private var texture: SurfaceTexture? = null
    @Volatile private var recipe: Recipe = Recipe.ALL[0]
    @Volatile private var lut: Lut? = null
    @Volatile private var fresh = false
    private var program = 0
    private val names = IntArray(2)
    private val st = FloatArray(16)

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun use(r: Recipe, table: Lut) {
        recipe = r
        lut = table
        fresh = true
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = link()
        GLES20.glGenTextures(2, names, 0)
        for ((i, kind) in listOf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_2D).withIndex()) {
            GLES20.glBindTexture(kind, names[i])
            GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        fresh = true
        texture?.release()
        val made = SurfaceTexture(names[0])
        made.setOnFrameAvailableListener { requestRender() }
        texture = made
        post { onTexture(made) }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) = GLES20.glViewport(0, 0, w, h)

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val tex = texture ?: return
        val table = lut ?: return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        tex.updateTexImage()
        if (tex.timestamp == 0L) return
        tex.getTransformMatrix(st)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, names[1])
        if (fresh) {
            fresh = false
            val n = Lut.SIZE
            val b = Bitmap.createBitmap(table.strip, n * n, n, Bitmap.Config.ARGB_8888)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            b.recycle()
        }
        GLES20.glUseProgram(program)
        fun at(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glUniform1i(at("cam"), 0)
        GLES20.glUniform1i(at("lut"), 1)
        GLES20.glUniformMatrix4fv(at("st"), 1, false, st, 0)
        GLES20.glUniform1f(at("dark"), recipe.vignette)
        val b = box
        GLES20.glUniform4f(at("box"), b.l, b.t, b.r, b.b)

        val pos = GLES20.glGetAttribLocation(program, "pos")
        val uv = GLES20.glGetAttribLocation(program, "uv")
        val corners = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for ((x, y) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)) {
            var u = x
            var v = y
            repeat(displayTurn / 90) { val t = u; u = v; v = 1 - t }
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

    private fun link(): Int {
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
        GLES20.glAttachShader(p, part(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glLinkProgram(p)
        return p
    }

    private companion object {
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

        // The recipe table is 32 squares side by side; blue falls between two of them.
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES cam;
            uniform sampler2D lut;
            uniform float dark;
            uniform vec4 box;
            varying vec2 at;
            varying vec2 spot;
            void main() {
                vec3 c = clamp(texture2D(cam, at).rgb, 0.0, 1.0) * 31.0;
                float low = min(floor(c.b), 30.0);
                vec2 p = vec2((c.r + 0.5) / 1024.0, (c.g + 0.5) / 32.0);
                vec3 a = texture2D(lut, p + vec2(low / 32.0, 0.0)).rgb;
                vec3 b = texture2D(lut, p + vec2((low + 1.0) / 32.0, 0.0)).rgb;
                vec2 n = (spot - box.xy) / (box.zw - box.xy) * 2.0 - 1.0;
                float d = min(dot(n, n) / 2.0, 1.0);
                gl_FragColor = vec4(mix(a, b, c.b - low) * (1.0 - dark * 1.6 * d * d), 1.0);
            }"""
    }
}
