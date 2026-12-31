package dev.hiddenshot.core

/** Whether the row with all the shots is out. It makes room once the phone points at one of them. */
class Shelf {
    var out = false
        private set
    /** It went away by itself, so it comes back by itself. */
    private var ducked = false

    private fun set(to: Boolean, itself: Boolean = false) { out = to; ducked = itself }

    /** There are new shots, or another one was picked. */
    fun found() = set(true)
    fun met(now: Boolean) { if (now && out) set(false, true) else if (!now && ducked) set(true) }
    /** Someone corrects the frame, so they've chosen. */
    fun dragged() = set(false)
    /** A tap on the picture. */
    fun tapped() = set(!out)
}
