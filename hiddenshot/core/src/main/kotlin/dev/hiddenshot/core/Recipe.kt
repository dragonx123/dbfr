package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A colour recipe: how a photo is developed. All the amounts are 0 for "leave it alone". */
class Recipe(
    val id: String,
    val name: String,
    val about: String,
    private val light: Float = 0f,
    private val contrast: Float = 0f,
    private val colour: Float = 0f,
    /** Above 0 is warmer, below is cooler. */
    private val warmth: Float = 0f,
    /** Above 0 is pinker, below is greener. */
    private val tint: Float = 0f,
    /** Lifts black to a soft grey. */
    private val fade: Float = 0f,
    private val shadows: Triple<Float, Float, Float> = NONE,
    private val highlights: Triple<Float, Float, Float> = NONE,
    /** Turns greens towards olive (above 0) or teal (below 0). */
    private val greens: Float = 0f,
    /** Black and white: how much red, green and blue light count. */
    private val mono: Triple<Float, Float, Float>? = null,
    val grain: Float = 0f,
    val vignette: Float = 0f,
) {
    fun develop(r0: Float, g0: Float, b0: Float, out: FloatArray) {
        val gain = 2f.pow(light)
        var r = r0 * gain * (1 + 0.18f * warmth + 0.06f * tint)
        var g = g0 * gain * (1 + 0.02f * warmth - 0.08f * tint)
        var b = b0 * gain * (1 - 0.2f * warmth + 0.06f * tint)
        if (mono != null) {
            val m = r * mono.first + g * mono.second + b * mono.third
            r = m; g = m; b = m
        } else {
            if (greens != 0f) {
                // Only where green clearly leads, so skin and sky stay put.
                val lead = max(0f, g - max(r, b))
                r += lead * 0.6f * max(0f, greens)
                b += lead * 0.6f * max(0f, -greens) - lead * 0.25f * max(0f, greens)
                g -= lead * 0.18f * abs(greens)
            }
            val l = LR * r + LG * g + LB * b
            r = l + (r - l) * (1 + colour)
            g = l + (g - l) * (1 + colour)
            b = l + (b - l) * (1 + colour)
        }
        r = curve(r); g = curve(g); b = curve(b)
        val l = (LR * r + LG * g + LB * b).coerceIn(0f, 1f)
        val dark = (1 - l) * (1 - l)
        val bright = l * l
        out[0] = lift(r + shadows.first * dark + highlights.first * bright)
        out[1] = lift(g + shadows.second * dark + highlights.second * bright)
        out[2] = lift(b + shadows.third * dark + highlights.third * bright)
    }

    /** An S-curve for contrast that never clips: it bends the tones between black and white. */
    private fun curve(v: Float): Float {
        // Bright parts roll off softly.
        val x = if (v <= 0.9f) max(0f, v) else min(1f, 0.9f + 0.1f * (1 - 1 / (1 + (v - 0.9f) * 10f)) * 2f)
        val s = x * x * (3 - 2 * x)
        return if (contrast >= 0) x + (s - x) * contrast else x + (0.5f + (x - 0.5f) * 0.6f - x) * -contrast
    }

    private fun lift(v: Float) = (fade + v * (1 - fade)).coerceIn(0f, 1f)

    companion object {
        private val NONE = Triple(0f, 0f, 0f)
        private const val LR = 0.299f
        private const val LG = 0.587f
        private const val LB = 0.114f

        val ALL = listOf(
            Recipe("none", "Natural", "Just what the camera sees."),
            Recipe("golden", "Golden Hour", "Warm low sun, soft shadows.",
                light = 0.06f, contrast = 0.15f, colour = 0.12f, warmth = 0.6f, tint = 0.24f, fade = 0.02f,
                highlights = Triple(0.04f, 0f, -0.07f), vignette = 0.12f),
            Recipe("portrait", "Soft Portrait", "Gentle contrast, kind to skin.",
                light = 0.12f, contrast = -0.18f, colour = -0.08f, warmth = 0.18f, tint = 0.12f, fade = 0.03f,
                highlights = Triple(0.02f, 0.01f, 0f)),
            Recipe("slide", "Slide Film", "Deep, punchy colour for landscapes.",
                contrast = 0.55f, colour = 0.38f, warmth = 0.05f, shadows = Triple(-0.01f, -0.01f, 0.02f), vignette = 0.1f),
            Recipe("holiday", "Faded Holiday", "A print that sat in the sun for years.",
                light = 0.1f, contrast = -0.25f, colour = -0.22f, warmth = 0.3f, fade = 0.09f,
                shadows = Triple(0.04f, 0f, 0.03f), highlights = Triple(0.02f, 0.01f, -0.06f), grain = 0.35f, vignette = 0.15f),
            Recipe("street", "Street Chrome", "Muted colour, hard light, olive greens.",
                light = -0.05f, contrast = 0.4f, colour = -0.3f, warmth = 0.06f, greens = 0.7f, grain = 0.25f, vignette = 0.12f),
            Recipe("night", "Neon Night", "Teal shadows and pink light.",
                light = 0.05f, contrast = 0.35f, colour = 0.25f, warmth = -0.25f, tint = 0.25f,
                shadows = Triple(-0.02f, 0.02f, 0.06f), highlights = Triple(0.05f, -0.01f, 0.03f), grain = 0.2f),
            Recipe("cinema", "Cinema", "Orange skin against teal shadows.",
                contrast = 0.3f, colour = -0.05f, warmth = 0.12f, greens = -0.4f, fade = 0.025f,
                shadows = Triple(-0.04f, 0.015f, 0.05f), highlights = Triple(0.05f, 0.015f, -0.05f), vignette = 0.18f),
            Recipe("forest", "Forest", "Deep greens, cool shade.",
                light = -0.08f, contrast = 0.2f, colour = 0.05f, warmth = -0.08f, tint = -0.12f, greens = -0.35f,
                shadows = Triple(-0.01f, 0.02f, 0.015f), vignette = 0.12f),
            Recipe("snow", "Cold Morning", "Pale blue and quiet.",
                light = 0.14f, contrast = -0.05f, colour = -0.25f, warmth = -0.4f, fade = 0.03f,
                shadows = Triple(0f, 0.01f, 0.04f)),
            Recipe("mono", "Classic Mono", "Black and white with a full range.",
                contrast = 0.35f, mono = Triple(0.3f, 0.59f, 0.11f), grain = 0.3f, vignette = 0.08f),
            Recipe("hardmono", "Red Filter Mono", "Dark skies, bright skin, heavy grain.",
                light = 0.02f, contrast = 0.85f, mono = Triple(0.75f, 0.25f, 0f), grain = 0.6f, vignette = 0.2f),
            Recipe("sepia", "Old Album", "Brown tones and dark corners.",
                contrast = -0.08f, mono = Triple(0.35f, 0.55f, 0.1f), fade = 0.05f,
                shadows = Triple(0.06f, 0.02f, -0.02f), highlights = Triple(0.03f, 0f, -0.1f), grain = 0.4f, vignette = 0.3f),
        )
    }
}

/** A recipe worked out in advance for a grid of colours, so it's quick for video and for full-size photos. */
class Lut(private val recipe: Recipe) {
    /** [SIZE] squares of [SIZE] x [SIZE], side by side: red across, green down, blue picks the square. */
    val strip = IntArray(SIZE * SIZE * SIZE)
    private val v = FloatArray(SIZE * SIZE * SIZE * 3)

    init {
        val o = FloatArray(3)
        val m = (SIZE - 1).toFloat()
        for (b in 0 until SIZE) for (g in 0 until SIZE) for (r in 0 until SIZE) {
            recipe.develop(r / m, g / m, b / m, o)
            val i = (b * SIZE + g) * SIZE + r
            for (c in 0..2) v[i * 3 + c] = o[c] * 255f
            strip[g * SIZE * SIZE + b * SIZE + r] = (0xff shl 24) or
                ((o[0] * 255 + 0.5f).toInt() shl 16) or ((o[1] * 255 + 0.5f).toInt() shl 8) or (o[2] * 255 + 0.5f).toInt()
        }
    }

    /**
     * Develops rows of a photo in place. [px] holds full rows of a [w] x [h] picture, starting at row [y0].
     * Every row depends only on its own position, so the work can be split up freely.
     */
    fun develop(px: IntArray, w: Int, h: Int, y0: Int, rows: Int) {
        val k = (SIZE - 1) / 255f
        val grain = recipe.grain * 26f
        val clump = max(1, min(w, h) / 1100)
        for (y in y0 until y0 + rows) {
            val ny = (y + 0.5f) / h * 2 - 1
            for (x in 0 until w) {
                val at = (y - y0) * w + x
                val p = px[at]
                val fr = (p shr 16 and 255) * k; val fg = (p shr 8 and 255) * k; val fb = (p and 255) * k
                val ir = min(SIZE - 2, fr.toInt()); val ig = min(SIZE - 2, fg.toInt()); val ib = min(SIZE - 2, fb.toInt())
                val dr = fr - ir; val dg = fg - ig; val db = fb - ib
                val i = ((ib * SIZE + ig) * SIZE + ir) * 3
                var shade = 1f
                if (recipe.vignette > 0f) {
                    val nx = (x + 0.5f) / w * 2 - 1
                    shade = shade(nx, ny, recipe.vignette)
                }
                val r = mix(i, dr, dg, db) * shade
                val g = mix(i + 1, dr, dg, db) * shade
                val b = mix(i + 2, dr, dg, db) * shade
                var n = 0f
                if (grain > 0f) {
                    val l = (r + g + b) / 765f
                    n = noise(x / clump, y / clump) * grain * (0.35f + 2.6f * l * (1 - l))
                }
                px[at] = (p and (0xff shl 24)) or (clamp(r + n) shl 16) or (clamp(g + n) shl 8) or clamp(b + n)
            }
        }
    }

    private fun clamp(f: Float) = if (f <= 0f) 0 else if (f >= 255f) 255 else (f + 0.5f).toInt()

    private fun mix(i: Int, r: Float, g: Float, b: Float): Float {
        val gs = SIZE * 3; val bs = SIZE * SIZE * 3
        val a = v[i] + (v[i + 3] - v[i]) * r
        val c = v[i + gs] + (v[i + gs + 3] - v[i + gs]) * r
        val d = v[i + bs] + (v[i + bs + 3] - v[i + bs]) * r
        val e = v[i + bs + gs] + (v[i + bs + gs + 3] - v[i + bs + gs]) * r
        val low = a + (c - a) * g
        return low + (d + (e - d) * g - low) * b
    }

    companion object {
        const val SIZE = 32

        /** Darkening towards the corners. The preview's shader uses the same sum. */
        fun shade(nx: Float, ny: Float, amount: Float): Float {
            val d = ((nx * nx + ny * ny) / 2f).coerceAtMost(1f)
            return 1 - amount * 1.6f * d * d
        }

        /** Even noise, -1 to 1, that's the same every time for the same spot. */
        fun noise(x: Int, y: Int): Float {
            var n = x * 374761393 + y * 668265263
            n = (n xor (n ushr 13)) * 1274126177
            n = n xor (n ushr 16)
            return (n and 0xffff) / 32767.5f - 1f
        }
    }
}
