package dev.brain.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertFeedTest {
    @Test fun firstAskLearnsNowThenWaits() {
        assertEquals("https://b.example:8443/api/alerts/events", AlertFeed.url("https://b.example:8443/", null, 50))
        assertEquals("https://b.example:8443/api/alerts/events?after=7&wait=50&chats=1", AlertFeed.url("https://b.example:8443/", 7, 50))
    }

    @Test fun readsEvents() {
        val p = AlertFeed.parse("""{"seq": 9, "events": [
            {"seq": 8, "title": "TORNADO WARNING", "kind": "tornado", "message": "Jefferson, AL\nuntil Mon 00:15\n\nTAKE COVER NOW!", "priority": 5},
            {"seq": 9, "title": "Tornado Warning ended", "message": "over", "priority": 3}]}""")
        assertEquals(9L, p.seq)
        assertEquals(2, p.events.size)
        assertEquals("TORNADO WARNING", p.events[0].title)
        assertTrue(p.events[0].message.contains("TAKE COVER NOW!"))
        assertEquals(AlertFeed.WARNING, AlertFeed.channel(p.events[0].priority))
        assertEquals(AlertFeed.CLEAR, AlertFeed.channel(p.events[1].priority))
        assertEquals(AlertFeed.WATCH, AlertFeed.channel(4))
    }

    @Test fun everyAlertHasAnIcon() {
        fun icon(title: String, priority: Int, kind: String = "") = AlertFeed.icon(AlertEvent(1, title, "", priority, kind))
        assertEquals("warning", icon("Flash Flood Warning", 4, "warning"))
        assertEquals("tornado", icon("TORNADO WARNING", 5))                 // an older brain sends no kind
        assertEquals("clear", icon("Tornado Warning ended", 3))
        assertEquals("warning", icon("Blizzard Warning", 4, "something new"))
    }

    @Test fun aFinishedAnswerOpensItsChat() {
        val p = AlertFeed.parse("""{"seq": 2, "events": [{"seq": 1, "title": "Your answer is ready", "kind": "chat", "priority": 3, "chat": "20270102-101010-abc123"},
            {"seq": 2, "title": "Your answer is ready", "kind": "chat", "priority": 3, "chat": "'); evil('"}]}""")
        assertEquals(AlertFeed.ANSWER, AlertFeed.channel(p.events[0]))
        assertEquals("answer", AlertFeed.icon(p.events[0]))
        assertEquals("#chat=20270102-101010-abc123", AlertFeed.page(p.events[0]))
        assertEquals("#chat", AlertFeed.page(p.events[1]))                  // not a chat id: never used
        assertEquals("", AlertFeed.page(AlertEvent(1, "TORNADO WARNING", "", 5, "tornado")))
    }

    @Test fun oddAnswersDontCrash() {
        val p = AlertFeed.parse("""{"seq": 3, "events": [{"title": "x"}, "junk", {"seq": 3}]}""")
        assertEquals(3L, p.seq)
        assertEquals(listOf("x", "Weather alert"), p.events.map { it.title })   // never an empty title
        assertEquals(0, AlertFeed.parse("""{"seq": 1}""").events.size)
    }
}
