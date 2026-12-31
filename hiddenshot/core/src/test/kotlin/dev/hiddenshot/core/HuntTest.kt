package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuntTest {
    private val world = Pictures.World(2)

    /** A whole search in front of a view that doesn't move. */
    private fun Hunt.find(img: Img, turn: Int): Aim? {
        look()
        var time = 0L
        while (watch(img, time) != Steady.Step.DONE) time += 33_000_000L
        val q = question(turn)!!
        return answer(q, q.ideas())
    }

    private fun Hunt.another(img: Img, turn: Int) = next() ?: find(img, turn)

    @Test fun `find, follow, then cut the same place out of the photo`() {
        val hunt = Hunt()
        val first = hunt.find(world.view(450f, 450f), 0)!!.box
        for (i in 1..15) hunt.follow(world.view(450f + i, 450f), i * 33L)
        // The photo comes a moment later, from a slightly different spot and brighter.
        val box = hunt.cutter()!!.cut(world.view(471f, 447f, 1f, 0f, 1.15f, 5f), 16 * 33L)
        val want = world.seen(first, 450f, 450f, 471f, 447f, 1f).clipped()
        assertTrue("want $want, got $box", want.iou(box) > 0.95f)
    }

    @Test fun `the photo keeps its frame when another idea is picked before it arrives`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        val first = hunt.find(img, 0)!!.box
        for (i in 1..3) hunt.follow(img, i * 33L)
        val cutter = hunt.cutter()!!
        hunt.another(img, 0)
        hunt.follow(img, 133L)
        assertTrue(first.iou(cutter.cut(img, 120L)) > 0.97f)
        hunt.stop()
        assertTrue(first.iou(cutter.cut(img, 120L)) > 0.97f)
    }

    @Test fun `losing the scene for a moment doesn't lose the shot`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        val first = hunt.find(img, 0)!!.box
        val start = 5_000_000_000L
        fun at(i: Int) = start + i * 100_000_000L
        for (i in 0..3) assertTrue(hunt.follow(img, at(i))!!.holding)
        // Half a second of nothing to see.
        for (i in 4..8) hunt.follow(Pictures.plain(), at(i))!!.let { assertTrue(it.holding); assertTrue(first.iou(it.box) > 0.97f) }
        assertTrue(first.iou(hunt.cutter()!!.cut(img, at(8))) > 0.97f)
        // Any longer, and it says so.
        for (i in 9..12) hunt.follow(Pictures.plain(), at(i))
        assertTrue(!hunt.aim!!.holding)
        assertTrue(hunt.follow(img, at(13))!!.holding)
    }

    @Test fun `another idea is a different frame, again and again`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        var last = hunt.find(img, 0)!!.box
        repeat(20) {
            val next = hunt.another(img, 0)
            assertNotNull("ran out after $it", next)
            assertTrue("same frame twice", next!!.box.iou(last) < 0.7f)
            last = next.box
        }
    }

    @Test fun `sideways, the frame lands on the same spot on the screen`() {
        val img = Pictures.ball(0.3f, 0.6f, 0.07f)
        for (turn in 0..3) {
            val b = Hunt().find(img, turn)!!.box
            assertTrue("turn $turn: $b", b.l < 0.24f && b.r > 0.36f && b.t < 0.55f && b.b > 0.65f)
        }
    }

    @Test fun `the frame lands on the shot, even when the phone moves while it's being worked out`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        hunt.look()
        var time = 0L
        while (hunt.watch(img, time) != Steady.Step.DONE) time += 33_000_000L
        val q = hunt.question(0)!!
        for (i in 1..20) hunt.watch(world.view(450f + 2 * i, 450f - i), time + i * 33_000_000L)
        val ideas = q.ideas()
        val got = hunt.answer(q, ideas)!!
        assertTrue(got.holding)
        val want = world.seen(ideas[0].box, 450f, 450f, 490f, 430f, 1f)
        assertTrue("want $want, got ${got.box}", want.iou(got.box) > 0.95f)
    }

    @Test fun `a search that was stopped puts no frame on the screen`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        hunt.look()
        var time = 0L
        while (hunt.watch(img, time) != Steady.Step.DONE) time += 33_000_000L
        val q = hunt.question(0)!!
        hunt.stop()
        assertTrue(!hunt.expects(q))
        assertNull(hunt.answer(q, q.ideas()))
    }

    /** Points the camera without tapping. Says when each scan was done. */
    private fun Hunt.point(from: Int, to: Int, view: (Int) -> Img): List<Int> {
        val done = ArrayList<Int>()
        for (i in from until to) {
            val time = i * 33_000_000L
            ahead(time, 0)
            if (watch(view(i), time) == Steady.Step.DONE) { val q = question(0)!!; keep(q, q.ideas()); done += i }
        }
        return done
    }

    @Test fun `it scans before the tap, so the frame is there at once`() {
        val hunt = Hunt()
        assertEquals(1, hunt.point(0, 60) { world.view(450f, 450f) }.size)
        assertNull("nothing shows before the tap", hunt.aim)
        assertNull(hunt.cutter())
        // The phone drifts a little before the tap.
        hunt.point(60, 70) { world.view(450f + (it - 59), 450f) }
        val got = hunt.take(0)!!
        val want = world.seen(Hunt().find(world.view(450f, 450f), 0)!!.box, 450f, 450f, 460f, 450f, 1f)
        assertTrue("want $want, got ${got.box}", got.holding && want.iou(got.box) > 0.9f)
        assertNotNull(hunt.next())
    }

    @Test fun `an old scan is never shown on another view`() {
        val hunt = Hunt()
        val other = Pictures.World(9)
        assertEquals(1, hunt.point(0, 60) { world.view(450f, 450f) }.size)
        hunt.point(60, 62) { other.view(300f, 300f) }
        assertNull(hunt.take(0))
        assertEquals("it scans the new view", 1, hunt.point(62, 120) { other.view(300f, 300f) }.size)
        assertNotNull(hunt.take(0))
    }

    @Test fun `a view that stays put isn't scanned over and over`() =
        assertEquals(2, Hunt().point(0, 500) { world.view(450f, 450f) }.size)

    @Test fun `a slow phone gets its pause too`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        fun at(i: Int) = i * 33_000_000L
        hunt.ahead(0, 0)
        val done = (0 until 100).first { hunt.watch(img, at(it)) == Steady.Step.DONE }
        val q = hunt.question(0)!!
        val ideas = q.ideas()
        // The answer takes 12 seconds.
        for (i in 1..360) { hunt.ahead(at(done + i), 0); assertNull(hunt.watch(img, at(done + i))) }
        hunt.keep(q, ideas)
        assertEquals(0, hunt.point(done + 361, done + 361 + 250) { img }.size)
        assertNotNull(hunt.take(0))
    }

    @Test fun `while the phone moves it waits, until someone taps`() {
        val hunt = Hunt()
        fun shaky(i: Int) = world.view(450f + 6 * (i % 2), 450f)
        assertEquals(0, hunt.point(0, 150) { shaky(it) }.size)
        assertNull(hunt.take(0))
        hunt.soon()
        val end = (150 until 300).first { hunt.watch(shaky(it), it * 33_000_000L) == Steady.Step.DONE }
        assertTrue("$end", end < 240)
        val q = hunt.question(0)!!
        assertNotNull(hunt.answer(q, q.ideas()))
    }

    @Test fun `it waits for the phone to be still, and keeps a sharp picture`() {
        val sharp = world.view(450f, 450f)
        val shaken = Img(sharp.w, sharp.h, FloatArray(sharp.w * sharp.h) { i ->
            (-5..5).map { sharp.y[i / sharp.w * sharp.w + (i % sharp.w + it).coerceIn(0, sharp.w - 1)] }.average().toFloat()
        }, sharp.cb, sharp.cr)
        val s = Steady()
        val steps = ArrayList<Steady.Step>()
        for (i in 0 until 90) {
            val step = s.add(if (i < 10) shaken else sharp, i * 33_000_000L)
            steps += step
            if (step == Steady.Step.DONE) break
        }
        assertTrue("$steps", steps.lastIndexOf(Steady.Step.BEST) in 10..12)
        assertTrue("about a second, not ${steps.size} pictures", steps.size in 30..45)
        // It never waits for ever: a view that keeps moving a little is taken as it is.
        val shaky = Steady()
        val end = (0 until 200).first { shaky.add(world.view(450f + 6 * (it % 2), 450f), it * 33_000_000L) == Steady.Step.DONE }
        assertTrue("$end", end < 90)
    }

    @Test fun `a blank wall finds nothing`() {
        val hunt = Hunt()
        assertNull(hunt.find(Pictures.plain(), 0))
        assertNull(hunt.aim)
        assertNull(hunt.follow(Pictures.plain(), 1))
        assertNull(hunt.cutter())
    }

    @Test fun `the guide points towards the frame`() {
        assertEquals("Turn right", Guide.say(Box(0.6f, 0.4f, 0.9f, 0.6f), true, false, false, false))
        assertEquals("Tilt up", Guide.say(Box(0.4f, 0f, 0.6f, 0.2f), true, false, false, false))
        assertEquals("Step closer, or shoot now", Guide.say(Box(0.35f, 0.35f, 0.65f, 0.65f), true, true, false, false))
        assertEquals("That's it. Shoot", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), true, true, false, false))
        // The dot isn't in the ring yet, so the words don't say that it is.
        assertEquals("Turn left", Guide.say(Box(0.02f, 0.1f, 0.82f, 0.9f), true, false, false, false))
        // Too big for the picture, so turning doesn't help.
        assertEquals("Step back a little", Guide.say(Box(-0.1f, -0.1f, 1.12f, 1.1f), true, false, false, false))
        assertEquals("Straighten the phone", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), true, true, true, false))
        assertEquals("First the dot", "Turn left", Guide.say(Box(0.02f, 0.1f, 0.82f, 0.9f), true, false, true, false))
        assertEquals("Hold still", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), true, true, false, true))
        assertEquals("Lost it. Point back at the shot", Guide.say(Box(0.1f, 0.1f, 0.9f, 0.9f), false, false, false, false))
    }

    @Test fun `any of the shots can be picked, and each one is shown the right way up`() {
        val hunt = Hunt()
        assertNull(hunt.choices())
        val first = hunt.find(world.view(450f, 450f), 1)!!
        val all = hunt.choices()!!
        assertTrue("only ${all.ideas.size}", all.ideas.size >= 3)
        assertEquals(first.idea, all.keys[0])
        for ((i, k) in all.keys.withIndex()) assertTrue(k.box.turned(1).iou(all.ideas[i].box) > 0.999f)
        val img = world.view(450f, 450f)
        assertEquals(img.h, all.scene.w)
        for (i in 1..4) hunt.follow(world.view(450f + i, 450f), i * 33L)
        val last = hunt.pick(all.keys.last())!!
        assertEquals(all.keys.last(), last.idea)
        val want = world.seen(last.idea.box, 450f, 450f, 454f, 450f, 1f)
        assertTrue("want $want, got ${last.box}", want.iou(last.box) > 0.95f)
        // Back to the first one, and on from there.
        assertEquals(first.idea, hunt.pick(all.keys[0])!!.idea)
        hunt.follow(img, 5 * 33L)
        assertEquals(all.keys[1], hunt.next()!!.idea)
        assertNull("one from an older search", hunt.pick(first.idea.yours(mine)))
        // Someone's own frame isn't one of the shots that were found.
        hunt.fix(world.view(454f, 450f), first.idea.yours(mine))
        assertEquals(all.keys, hunt.choices()!!.keys)
        hunt.stop()
        assertNull(hunt.choices())
    }

    @Test fun `a place in the scene is found again while the phone moves`() {
        val hunt = Hunt()
        assertNull(hunt.pinned())
        hunt.pin(mine)
        assertNull("nothing to hold on to without a frame", hunt.pinned())
        hunt.find(world.view(450f, 450f), 0)
        assertNull(hunt.pinned())
        hunt.pin(mine)
        assertTrue(mine.iou(hunt.pinned()!!) > 0.98f)
        for (i in 1..15) hunt.follow(world.view(450f + 2 * i, 450f), i * 33L)
        val want = world.seen(mine, 450f, 450f, 480f, 450f, 1f)
        assertTrue("want $want, got ${hunt.pinned()}", want.iou(hunt.pinned()!!) > 0.93f)
        // The frame may go to another shot meanwhile.
        hunt.next()
        assertTrue(want.iou(hunt.pinned()!!) > 0.93f)
        hunt.stop()
        assertNull(hunt.pinned())
    }

    @Test fun `a small frame can be touched to get closer`() {
        val small = Box(0.35f, 0.35f, 0.65f, 0.65f)
        assertEquals("Tap the frame to zoom in, or shoot now", Guide.say(small, true, true, false, false, zooms = true))
        assertEquals("Step closer, or shoot now", Guide.say(small, true, true, false, false))
        // Touched, but at the side: it can only go on once it's in the middle.
        val side = Box(0.6f, 0.4f, 0.9f, 0.7f)
        assertEquals("Turn right to zoom in", Guide.say(side, true, false, false, false, learning = true, nearing = true))
    }

    @Test fun `someone new gets longer instructions`() {
        val left = Box(0.02f, 0.1f, 0.82f, 0.9f)
        val there = Box(0.1f, 0.1f, 0.9f, 0.9f)
        assertEquals("Turn left until the dot is in the ring", Guide.say(left, true, false, false, false, learning = true))
        assertEquals("That's it. Press the round button", Guide.say(there, true, true, false, false, learning = true))
        assertEquals("Hold still", Guide.say(there, true, true, false, true, learning = true))
        // In a mirror left and right only confuse.
        assertEquals("Bring the dot into the ring", Guide.say(left, true, false, false, false, selfie = true))
    }

    private val mine = Box(0.3f, 0.35f, 0.75f, 0.7f)

    @Test fun `a frame that was corrected by hand stays on the scene`() {
        val hunt = Hunt()
        val idea = hunt.find(world.view(450f, 450f), 0)!!.idea
        for (i in 1..8) hunt.follow(world.view(450f + i, 450f), i * 33L)
        val fixed = hunt.fix(world.view(458f, 450f), idea.yours(mine))!!
        assertEquals("Your frame", fixed.idea.title)
        assertTrue(fixed.holding)
        assertTrue("${fixed.box}", mine.iou(fixed.box) > 0.999f)
        for (i in 9..20) hunt.follow(world.view(450f + i, 450f), i * 33L)
        val want = world.seen(mine, 458f, 450f, 470f, 450f, 1f)
        assertTrue("want $want, got ${hunt.aim!!.box}", want.iou(hunt.aim!!.box) > 0.95f)
        assertTrue(want.iou(hunt.cutter()!!.cut(world.view(470f, 450f), 20 * 33L)) > 0.95f)
    }

    @Test fun `a photo right after the correction is cut at the new place`() {
        val hunt = Hunt()
        val img = world.view(450f, 450f)
        val idea = hunt.find(img, 0)!!.idea
        for (i in 1..5) hunt.follow(img, i * 33L)
        hunt.fix(img, idea.yours(mine))
        assertTrue(mine.iou(hunt.cutter()!!.cut(img, 5 * 33L)) > 0.97f)
    }

    @Test fun `after a correction another idea still comes, where it belongs`() {
        val still = Hunt(); val hunt = Hunt()
        val idea = hunt.find(world.view(450f, 450f), 0)!!.idea
        still.find(world.view(450f, 450f), 0)
        for (i in 1..10) { hunt.follow(world.view(450f + i, 450f), i * 33L); still.follow(world.view(450f + i, 450f), i * 33L) }
        hunt.fix(world.view(460f, 450f), idea.yours(mine))
        val want = still.next()!!; val got = hunt.next()!!
        assertEquals(want.idea.title, got.idea.title)
        assertTrue("want ${want.box}, got ${got.box}", want.box.iou(got.box) > 0.95f)
    }

    @Test fun `a correction finds its hold again when the scene was lost`() {
        val hunt = Hunt()
        val idea = hunt.find(world.view(200f, 200f), 0)!!.idea
        for (i in 1..40) hunt.follow(Pictures.plain(), i * 33_000_000L)
        assertTrue(!hunt.aim!!.holding)
        val now = hunt.fix(world.view(700f, 700f), idea.yours(mine))!!
        assertTrue(now.holding && mine.iou(now.box) > 0.999f)
        // The other ideas were for a view that's gone.
        assertNull(hunt.next())
    }

    /**
     * Two fingers zoom in and out again. The pictures come five late, as on a phone, and the frame has to be on its part
     * of the scene on the screen the whole time. [told] is whether the camera says which zoom a picture has.
     */
    private fun pinch(seed: Long, told: Boolean) {
        val scene = Pictures.World(seed)
        val ms = 1_000_000L
        val hunt = Hunt()
        val found = hunt.find(scene.view(450f, 450f), 0)!!
        val home = Box(0.38f, 0.4f, 0.62f, 0.6f)
        hunt.fix(scene.view(450f, 450f), found.idea.yours(home))
        val zoom = Zoom().apply { reset(8f) }
        val coming = ArrayDeque<Pair<Long, Float>>()
        repeat(5) { coming += (1000L + it * 33) * ms to 1f }
        var camera = 1f
        var last = 1f
        var fingers = 1f
        for (i in 5..95) {
            val time = (1000L + i * 33) * ms
            // To 2.2x and back, each in two thirds of a second, with a rest between them.
            val f = when (i) { in 10..30 -> 1 + (i - 10) * 0.06f; in 31..50 -> 2.2f; in 51..70 -> 2.2f - (i - 50) * 0.06f; else -> 1f }
            if (f != fingers) { zoom.by(f / fingers); fingers = f } else if (i == 40 || i == 80) zoom.rest()
            camera = zoom.ask(camera)
            coming += time to camera
            if (told) zoom.took(time, camera)
            val (at, had) = coming.removeFirst()
            // The hand isn't quite still either.
            val cx = 450 + 3 * Math.sin(i * 0.5).toFloat(); val cy = 450 + 2 * Math.cos(i * 0.7).toFloat()
            val grown = zoom.had(at) / last
            last = zoom.had(at)
            val aim = hunt.follow(scene.view(cx, cy, had), at, grown)!!
            assertTrue("seed $seed lost it at $i", aim.holding)
            zoom.scale(at, time)
            val k = zoom.over(at)
            val want = scene.seen(home, 450f, 450f, cx, cy, had * k)
            val got = aim.enlarged(k).box
            assertTrue("seed $seed at $i, zoom ${had * k}: want $want, got $got", want.iou(got) > 0.9f)
        }
        assertEquals(1f, camera, 0.001f)
    }

    @Test fun `the frame stays on the scene while two fingers zoom`() { for (seed in 1L..4L) pinch(seed, true) }

    @Test fun `also when the camera doesn't say how far it zoomed`() { for (seed in 1L..4L) pinch(seed, false) }

    @Test fun `without a frame there's nothing to correct`() {
        val hunt = Hunt()
        val idea = hunt.find(world.view(450f, 450f), 0)!!.idea
        hunt.stop()
        assertNull(hunt.fix(world.view(450f, 450f), idea.yours(mine)))
    }

    @Test fun `the correction lands under the finger, also with the phone closer and tilted`() {
        val hunt = Hunt()
        val idea = hunt.find(world.view(450f, 450f), 0)!!.idea
        for (i in 1..10) hunt.follow(world.view(450f + i, 450f, 1f + i * 0.01f, i * 0.01f), i * 33L)
        val fixed = hunt.fix(world.view(460f, 450f, 1.1f, 0.1f), idea.yours(mine))!!
        assertTrue("${fixed.box}", fixed.holding && mine.iou(fixed.box) > 0.999f)
    }
}
