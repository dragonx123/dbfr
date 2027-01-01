package dev.hiddenshot.core

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/** The frame has to stay on the scene in a real hand, in a real room. */
class HandTest {
    private val wide = (PI / 180).toFloat()

    /** Turns smoothly by so many degrees in so many pictures, with an arm that moves along and a hand that shakes. */
    private fun turn(yaw: Float, pitch: Float, pictures: Int, i: Float): Hand {
        val t = (i / pictures).coerceIn(0f, 1f)
        val s = t * t * (3 - 2 * t)
        val shake = 0.25f * wide
        return Hand(
            x = 0.12f * s * yaw / 20 + 0.004f * sin(i * 0.31f), y = 0.08f * s * pitch / 20 + 0.004f * sin(i * 0.23f), z = 0.03f * s,
            yaw = yaw * wide * s + shake * sin(i * 0.7f), pitch = pitch * wide * s + shake * sin(i * 0.53f), roll = 1.5f * wide * sin(i * 0.11f))
    }

    /** [lost] is the longest time without the scene, in pictures, [worst] how far off the frame was at most, and [end] at the end. */
    private class Result(val lost: Int, val worst: Float, val end: Float)

    /** While the hand goes along [path] the camera is [open] for that part of the time between two pictures. */
    private fun follow(room: Room, frame: Box, pictures: Int, noise: Float = 2f, open: Float = 0.5f, blind: IntRange = 0..-1, path: (Float) -> Hand): Result {
        val start = path(0f)
        val t = Tracker(room.view(start, noise = noise), frame)
        assertTrue("nothing to hold on to", t.holding)
        var gone = 0; var lost = 0; var worst = 0f; var end = 0f
        for (i in 1..pictures) {
            val a = path(i.toFloat()); val b = path(i + open)
            t.track(if (i in blind) Pictures.plain() else room.view(a, b, noise))
            gone = if (t.holding || i in blind) 0 else gone + 1
            lost = maxOf(lost, gone)
            val (x, y) = room.seen(frame.cx, frame.cy, start, Room.mix(a, b, 0.5f))
            end = hypot(t.box.cx - x, (t.box.cy - y) * 4 / 3)
            if (i !in blind) worst = maxOf(worst, end)
        }
        return Result(lost, worst, end)
    }

    /** Holds the phone over the desk, and slides and turns it by so many centimetres and degrees. */
    private fun over(x: Float, z: Float, yaw: Float, pictures: Int, i: Float): Hand {
        val t = (i / pictures).coerceIn(0f, 1f)
        val s = t * t * (3 - 2 * t)
        val a = Room.ABOVE
        return Hand(a.x + x / 100 * s + 0.002f * sin(i * 0.31f), a.y + 0.01f * s + 0.002f * sin(i * 0.23f), z / 100 * s,
            yaw * wide * s + 0.2f * wide * sin(i * 0.7f), a.pitch + 0.2f * wide * sin(i * 0.53f), 2 * wide * sin(i * 0.11f))
    }

    /** Somewhere to the right and a bit lower, where someone would turn to. */
    private val side = Box(0.53f, 0.41f, 0.93f, 0.75f)
    private val keys = Box(0.33f, 0.3f, 0.93f, 0.7f)

    /** All of them at the same time: every picture is worked out ray by ray. */
    private fun all(vararg cases: Pair<String, () -> Result>, check: (Result) -> Boolean) {
        val bad = cases.toList().parallelStream().map { it.first to it.second() }.toList().filter { !check(it.second) }
        assertTrue(bad.joinToString { (n, r) -> "$n: lost for ${r.lost}, off by ${r.worst}, at the end ${r.end}" }, bad.isEmpty())
    }

    @Test fun `turning to a shot in a room keeps it`() = all(
        *(1L..3L).map { s -> "room $s" to { follow(Room(s), side, 45) { turn(14f, 5f, 30, it) } } }.toTypedArray(),
        "to the left" to { follow(Room(4), Box(0.07f, 0.35f, 0.47f, 0.69f), 40) { turn(-14f, 3f, 30, it) } },
    ) { it.lost == 0 && it.worst < 0.05f }

    @Test fun `turning far keeps it too, if a bit less exactly`() = all(
        "far" to { follow(Room(1), Box(0.6f, 0.43f, 0.98f, 0.77f), 70) { turn(22f, 8f, 60, it) } },
    ) { it.lost == 0 && it.worst < 0.06f }

    @Test fun `moving a little over a keyboard keeps it`() = all(
        *(1L..3L).map { s -> "keyboard $s" to { follow(Room(s, desk = true), keys, 45) { over(6f, 2f, 5f, 30, it) } } }.toTypedArray(),
        "closer" to { follow(Room(3, desk = true), keys, 30) { over(6f, -3f, 0f, 15, it) } },
        "to the left" to { follow(Room(2, desk = true), Box(0.09f, 0.3f, 0.69f, 0.7f), 40) { over(-5f, 3f, -5f, 25, it) } },
    ) { it.lost == 0 && it.worst < 0.015f }

    /** Turns the phone like a steering wheel, slowly, and then quickly back and a bit further, while it slides to the right. */
    private fun wheel(far: Float, back: Float, quick: Int, i: Float): Hand {
        fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val there = ease(i / 30); val again = ease((i - 36) / quick)
        val a = Room.ABOVE
        return Hand(a.x + 0.05f * again, a.y, 0f, 0f, a.pitch + 0.2f * wide * sin(i * 0.53f), (-far * there + (far + back) * again) * wide)
    }

    @Test fun `turning the phone quickly like a steering wheel keeps it`() = all(
        *(1L..3L).map { s -> "keyboard $s" to { follow(Room(s, desk = true), keys, 60, 3f, 0.8f) { wheel(15f, 5f, 9, it) } } }.toTypedArray(),
        "the other way" to { follow(Room(2, desk = true), keys, 60, 3f, 0.8f) { wheel(-15f, -5f, 9, it) } },
        "very quickly" to { follow(Room(1, desk = true), keys, 60, 3f, 0.8f) { wheel(18f, 6f, 5, it) } },
        // It only says that it's lost after 21 pictures.
    ) { it.lost <= 4 && it.end < 0.03f }

    @Test fun `a dark room, or a phone that skips pictures, doesn't matter`() = all(
        "dark room" to { follow(Room(1, 0.5f), side, 35, 7f, 0.95f) { turn(14f, 5f, 25, it) } },
        "dark desk" to { follow(Room(1, desk = true), keys, 35, 7f, 0.95f) { over(6f, 2f, 5f, 25, it) } },
        "slow in a room" to { follow(Room(3), side, 20, 3f, 0.3f) { turn(14f, 5f, 30, it * 3) } },
        "slow over a desk" to { follow(Room(3, desk = true), keys, 20, 3f, 0.3f) { over(6f, 2f, 5f, 30, it * 3) } },
    ) { it.lost == 0 && it.worst < 0.03f }

    @Test fun `after a jerk, or a moment of nothing, it has the shot again`() = all(
        "jerk in a room" to { follow(Room(2), side, 25, 3f, 0.9f) { turn(14f, 5f, 8, it) } },
        "jerk over a desk" to { follow(Room(3, desk = true), keys, 25, 3f, 0.9f) { over(6f, 2f, 5f, 8, it) } },
        "nothing in a room" to { follow(Room(3), side, 40, 3f, 0.5f, 12..20) { turn(14f, 5f, 30, it) } },
        "nothing over a desk" to { follow(Room(2, desk = true), keys, 40, 3f, 0.5f, 12..20) { over(6f, 2f, 5f, 30, it) } },
        // It only says that it's lost after 21 pictures.
    ) { it.lost <= 12 && it.end < 0.03f }
}
