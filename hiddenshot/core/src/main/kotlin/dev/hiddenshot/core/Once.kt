package dev.hiddenshot.core

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Has [act] done through [post], but never has two of them waiting. A phone that's slower than its camera would
 * otherwise get an ever longer queue of pictures, and a tap would have to wait behind all of them.
 */
class Once(private val post: (() -> Unit) -> Unit, private val act: () -> Unit) {
    private val waiting = AtomicBoolean()

    /** Any thread. */
    fun ask() {
        if (waiting.compareAndSet(false, true)) post {
            // First the flag: what comes from now on is for the next time.
            waiting.set(false)
            act()
        }
    }
}
