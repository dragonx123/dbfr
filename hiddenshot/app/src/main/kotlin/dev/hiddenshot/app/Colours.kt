package dev.hiddenshot.app

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/** The app's colours. The one in the theme and the one in the icon are written there. */
object Colours {
    /** The frame, and whatever is in use. */
    const val ACCENT = 0xffb79cff.toInt()
    /** The accent at a fifth, for what's behind an icon in that colour. */
    const val TINT = 0xff353148.toInt()
    const val TINT_LINE = 0x73b79cff
    /** Words on the accent. */
    const val INK = 0xff1a1230.toInt()
    /** The frame while the scene can't be found. */
    const val LOST = 0xffb8bcc2.toInt()

    /** Behind everything. */
    const val BACK = 0xff0a0b0d.toInt()
    const val PANEL = 0xff14161a.toInt()
    const val BUTTON = 0xff23262c.toInt()
    /** What floats on the picture. */
    const val FLOATING = 0xdb0f1115.toInt()
    const val LINE = 0x1affffff
    const val PRESSED = 0x40ffffff
    const val SOFT = 0xffd0d4da.toInt()

    /** A shape with round corners, filled, and with a line around it if [line] isn't 0. */
    fun shape(radius: Float, fill: Int, line: Int = 0, width: Int = 0) =
        GradientDrawable().apply { cornerRadius = radius; setColor(fill); if (line != 0) setStroke(width, line) }

    /** The same, lighting up under a finger. */
    fun pressable(radius: Float, fill: Int, line: Int = 0, width: Int = 0) =
        RippleDrawable(ColorStateList.valueOf(PRESSED), shape(radius, fill, line, width), null)
}
