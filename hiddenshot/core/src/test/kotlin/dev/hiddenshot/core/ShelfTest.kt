package dev.hiddenshot.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfTest {
    private val shelf = Shelf()

    @Test fun `it makes room when the phone points at the shot, and comes back`() {
        shelf.found()
        assertTrue(shelf.out)
        shelf.met(true)
        assertFalse(shelf.out)
        shelf.met(false)
        assertTrue(shelf.out)
    }

    @Test fun `it stays away after someone put it away`() {
        shelf.found()
        shelf.tapped()
        shelf.met(true)
        shelf.met(false)
        assertFalse(shelf.out)
        shelf.tapped()
        assertTrue(shelf.out)
    }

    @Test fun `someone who corrects the frame has chosen, until there are new shots`() {
        shelf.found()
        shelf.met(true)
        shelf.dragged()
        shelf.met(false)
        assertFalse(shelf.out)
        shelf.found()
        assertTrue(shelf.out)
    }
}
