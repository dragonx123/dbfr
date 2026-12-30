package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** What someone changed in an opened photo. -100 to 100, and 0 for "leave it alone". [corners] only goes up. */
data class Edit(
    val light: Int = 0,
    val contrast: Int = 0,
    val warmth: Int = 0,
    val colour: Int = 0,
    val shadows: Int = 0,
    val corners: Int = 0,
) {
    fun develop(r0: Float, g0: Float, b0: Float, out: FloatArray) {
        val w = warmth / 100f
        val r = (tone(r0) * (1 + 0.18f * w)).coerceIn(0f, 1f)
        val g = (tone(g0) * (1 + 0.02f * w)).coerceIn(0f, 1f)
        val b = (tone(b0) * (1 - 0.2f * w)).coerceIn(0f, 1f)
        val l = 0.299f * r + 0.587f * g + 0.114f * b
        val c = colour / 100f
        out[0] = (r + (r - l) * c).coerceIn(0f, 1f)
        out[1] = (g + (g - l) * c).coerceIn(0f, 1f)
        out[2] = (b + (b - l) * c).coerceIn(0f, 1f)
    }

    /** Bends the tones and never cuts any off. Black and white stay what they are, except that less contrast greys them. */
    private fun tone(v: Float): Float {
        var x = v
        if (light > 0) x = 1 - (1 - x).pow(2f.pow(light * 0.009f))
        if (light < 0) x = x.pow(2f.pow(light * -0.009f))
        val c = contrast / 100f
        x += if (c >= 0) (x * x * (3 - 2 * x) - x) * c else (0.5f + (x - 0.5f) * 0.6f - x) * -c
        return x + x * (1 - x) * (1 - x) * (1 - x) * shadows / (if (shadows > 0) 80f else 110f)
    }

    companion object { val NONE = Edit() }
}

/** Straightening a photo. */
object Level {
    /** The furthest a photo can be tilted, in degrees. */
    const val MOST = 15

    /** How much a [w] x [h] picture that's tilted by [degrees] has to grow to fill its own shape, with no empty corners. */
    fun zoom(w: Float, h: Float, degrees: Float): Float {
        val a = Math.toRadians(degrees.toDouble())
        return (cos(a) + abs(sin(a)) * max(w / h, h / w)).toFloat()
    }
}
