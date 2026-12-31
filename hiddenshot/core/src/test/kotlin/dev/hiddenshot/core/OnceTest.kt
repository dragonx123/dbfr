package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OnceTest {
    private val queue = ArrayDeque<() -> Unit>()
    private val did = ArrayList<String>()
    private val once = Once({ queue += it }) { did += "picture" }

    @Test fun `a busy thread has one picture waiting, however many come`() {
        repeat(100) { once.ask() }
        assertEquals(1, queue.size)
    }

    @Test fun `a tap gets its turn after the picture that was waiting`() {
        // A camera that brings four pictures in the time that one takes.
        repeat(4) { once.ask() }
        queue += { did += "tap" }
        repeat(2) { queue.removeFirst()(); repeat(4) { once.ask() } }
        assertEquals(listOf("picture", "tap"), did)
    }

    @Test fun `the next picture isn't missed`() {
        once.ask()
        queue.removeFirst()()
        once.ask()
        queue.removeFirst()()
        assertEquals(2, did.size)
    }

    @Test fun `one that comes while the last is being worked on is asked for again`() {
        lateinit var busy: Once
        var n = 0
        busy = Once({ queue += it }) { if (n++ == 0) busy.ask() }
        busy.ask()
        queue.removeFirst()()
        assertEquals(1, queue.size)
    }
}
