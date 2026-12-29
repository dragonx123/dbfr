package dev.hiddenshot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class FinderTest {
    @Test fun `a blank wall has no shot`() = assertEquals(emptyList<Idea>(), Finder.find(Pictures.plain()))

    @Test fun `it frames the thing that stands out, whole`() {
        for ((cx, cy) in listOf(0.3f to 0.3f, 0.7f to 0.65f, 0.5f to 0.8f)) {
            val best = Finder.find(Pictures.ball(cx, cy, 0.08f)).first()
            val b = best.box
            assertTrue("$cx,$cy: $best", b.l < cx - 0.08f && b.r > cx + 0.08f && b.t < cy - 0.06f && b.b > cy + 0.06f)
            assertTrue("a shot inside the picture, not all of it", b.area < 0.63f)
        }
    }

    @Test fun `the ideas are really different, best first, and inside the picture`() {
        val ideas = Finder.find(Pictures.ball(0.4f, 0.4f, 0.1f))
        assertTrue("only ${ideas.size}", ideas.size >= 3)
        for (i in ideas.indices) {
            val b = ideas[i].box
            assertTrue(b.l >= 0 && b.t >= 0 && b.r <= 1 && b.b <= 1)
            for (j in 0 until i) assertTrue(b.iou(ideas[j].box) <= 0.55f)
        }
        assertEquals(ideas.maxOf { it.score }, ideas[0].score, 0f)
    }

    @Test fun `one big thing that fills the view still gets three ideas`() {
        val ideas = Finder.find(Pictures.ball(0.5f, 0.5f, 0.3f))
        assertEquals("$ideas", 3, ideas.size)
        for (i in ideas.indices) for (j in 0 until i) assertTrue(ideas[i].box.iou(ideas[j].box) <= 0.7f)
    }

    @Test fun `it doesn't offer what was already turned down`() {
        val img = Pictures.ball(0.4f, 0.4f, 0.1f)
        val seen = Finder.find(img).map { it.box }
        for (n in Finder.find(img, avoid = seen)) assertTrue(seen.none { it.iou(n.box) > 0.6f })
    }

    @Test fun `a face comes first and is never cut`() {
        val face = Box(0.55f, 0.3f, 0.75f, 0.47f)
        val best = Finder.find(Pictures.ball(0.2f, 0.8f, 0.06f), listOf(face)).first()
        assertEquals(Kind.PORTRAIT, best.kind)
        assertEquals(face.area, best.box.overlap(face), 0.001f)
    }

    @Test fun `the view comes before a bush in the grass`() {
        val best = Finder.find(Pictures.lake()).first().box
        assertTrue("no sky in $best", best.t < 0.08f)
        assertTrue("no water in $best", best.b > 0.25f)
    }

    @Test fun `people sitting together stay together`() {
        val faces = listOf(0.3f, 0.44f, 0.58f).map { Box(it, 0.4f, it + 0.07f, 0.5f) }
        val best = Finder.find(Pictures.ball(0.85f, 0.85f, 0.06f), faces).first()
        for (f in faces) assertEquals("$best cuts $f", f.area, best.box.overlap(f), 0.0001f)
    }

    @Test fun `the best shot in a crowd has no cut face and no body without its head`() {
        val table = Pictures.plate()
        for (at in listOf(0.1f, 0.35f, 0.6f, 0.8f)) {
            val face = Box(at, 0.12f, at + 0.1f, 0.28f)
            val best = Finder.find(table, listOf(face)).first().box
            val shown = best.overlap(face) / face.area
            assertTrue("face at $at is ${shown * 100}% in $best", shown < 0.02f || shown > 0.97f)
            val chest = Box(at, 0.3f, at + 0.1f, 0.5f)
            if (shown < 0.02f) assertTrue("a chest without a head at $at in $best", best.overlap(chest) < 0.5f * chest.area)
        }
    }

    @Test fun `it sees a mirror image`() {
        val img = Pictures.of(240, 320) { x, y ->
            val d = abs(x - 120)
            Pictures.grey((128 + 60 * sin(d / 9f) * sin(y / 23f + d / 40f) + d / 4).toInt())
        }
        val m = Finder.find(img).firstOrNull { it.kind == Kind.MIRROR }
        assertTrue("no mirror in ${Finder.find(img)}", m != null && abs(m.box.cx - 0.5f) < 0.03f)
    }

    @Test fun `it puts a horizon on a third`() {
        val img = Pictures.of(320, 240) { _, y -> if (y < 130) 0x9cc4ee else 0x2c5a30 }
        val h = Finder.find(img).first { it.kind == Kind.HORIZON }.box
        val at = (130f / 240 - h.t) / h.h
        assertTrue("line at $at", minOf(abs(at - 1f / 3), abs(at - 2f / 3)) < 0.05f)
    }

    private fun Box.holds(l: Float, t: Float, r: Float, b: Float) = this.l < l && this.t < t && this.r > r && this.b > b

    @Test fun `a tree standing free is shown whole`() {
        val best = Finder.find(Pictures.loneTree()).first()
        assertTrue("$best", best.box.holds(0.52f, 0.22f, 0.78f, 0.74f))
    }

    @Test fun `a flower that fills most of the view is shown whole`() {
        val best = Finder.find(Pictures.bigFlower()).first()
        assertTrue("$best", best.box.holds(0.133f, 0.23f, 0.867f, 0.69f))
    }

    @Test fun `trunks are framed side by side, but leaves alone are not trunks`() {
        val best = Finder.find(Pictures.wood(trunks = true)).first { it.kind == Kind.UPRIGHTS }.box
        assertTrue("$best", listOf(0.2f, 0.36f, 0.55f, 0.72f, 0.88f).count { it > best.l && it < best.r } >= 3)
        assertTrue(Finder.find(Pictures.wood(trunks = false)).none { it.kind == Kind.UPRIGHTS })
    }

    @Test fun `below a wood, the lawn is never the best shot`() {
        val best = Finder.find(Pictures.wood(trunks = true, lawnFrom = 0.6f)).first().box
        assertTrue("$best", best.t < 0.45f)
    }

    @Test fun `trees against the sky`() {
        val found = Finder.find(Pictures.treeline())
        assertTrue("$found", found.any { it.kind == Kind.SKYLINE })
    }

    @Test fun `an object is framed whole, even where a long line runs behind it`() {
        val best = Finder.find(Pictures.headOnWall()).first()
        assertTrue("$best", best.box.holds(0.42f, 0.27f, 0.68f, 0.56f))
    }

    @Test fun `a plate with several colours on it is one thing`() {
        val best = Finder.find(Pictures.plate()).first()
        assertTrue("$best", best.box.holds(0.45f, 0.35f, 0.8f, 0.82f))
    }

    private fun scene(img: Img) = Finder.Scene(img.shrunk(160, 160 * img.h / img.w), emptyList(), img)

    @Test fun `the rim of a bowl is found, and leaves have no rim`() {
        val s = scene(Pictures.bowl())
        val rim = Plates.find(s).first().box(s)
        // The outside of the rim, or the inside, where the food begins.
        val rings = listOf(1f, 0.85f).map { Box((200 - 165 * it) / 400, (150 - 125 * it) / 300, (200 + 165 * it) / 400, (150 + 125 * it) / 300) }
        assertTrue("$rim", rings.any { it.iou(rim) > 0.8f })
        assertEquals(0, Plates.find(scene(Pictures.wood(trunks = false))).size)
    }

    @Test fun `food that fills the view gets close-ups after the whole dish`() {
        val found = Finder.find(Pictures.bowl())
        assertTrue("$found", found.size >= 3)
        assertTrue("$found", found.first().kind != Kind.DETAIL && found.any { it.kind == Kind.DETAIL })
    }

    @Test fun `the part that's out of focus is told from the sharp part`() {
        val s = scene(Pictures.halfBlurred())
        assertTrue(s.blur(Box(0.05f, 0.1f, 0.45f, 0.9f)) < 0.1f)
        assertTrue(s.blur(Box(0.55f, 0.1f, 0.95f, 0.9f)) > 0.6f)
    }

    @Test fun `a plate's rim is no skyline`() {
        fun outside(img: Img) = scene(img).let { s -> Woods.skyline(s)?.let { Woods.outside(s, it) } }
        assertEquals(true, outside(Pictures.lake()))
        assertTrue(outside(Pictures.plateOnTop()) != true)
    }

    @Test fun `a recognised thing beats a louder patch that isn't one`() {
        // Something dull but recognised on the left, a red ball on the right.
        val img = Pictures.ball(0.8f, 0.7f, 0.1f, 400, 300)
        val plant = Seen("potted plant", Box(0.12f, 0.2f, 0.32f, 0.6f), 0.9f)
        assertTrue(Finder.find(img).first().box.overlap(plant.box) < 0.5f * plant.box.area)
        val best = Finder.find(img, seen = listOf(plant)).first()
        assertTrue("$best", best.box.overlap(plant.box) > 0.97f * plant.box.area)
        assertEquals("plant", best.what)
        assertTrue(best.title.endsWith(": plant"))
        // Hardly sure of it: no reason to go there.
        assertEquals(Finder.find(img), Finder.find(img, seen = listOf(plant.copy(sure = 0.36f))))
    }

    @Test fun `a frame doesn't cut a person off at the neck, also when no face was found`() {
        val person = Seen("person", Box(0.4f, 0f, 0.62f, 0.95f), 0.9f)
        val cup = Seen("cup", Box(0.5f, 0.6f, 0.6f, 0.72f), 0.9f)
        for (idea in Finder.find(Pictures.ball(0.55f, 0.66f, 0.05f, 400, 300), seen = listOf(person, cup)).take(1)) {
            val head = Box(0.44f, 0f, 0.58f, 0.13f)
            assertTrue("$idea", idea.box.overlap(head) > 0.9f * head.area || idea.box.overlap(person.box) < 0.08f * idea.box.area)
        }
    }

    @Test fun `in a dim room, the unlit part is never the best shot`() {
        val best = Finder.find(Pictures.dimRoom()).first().box
        assertTrue("$best", best.t > 0.35f)
    }
}
