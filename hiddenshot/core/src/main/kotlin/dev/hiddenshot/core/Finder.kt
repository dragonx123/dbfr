package dev.hiddenshot.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class Kind(val title: String, val why: String) {
    PORTRAIT("Portrait", "Just the face, with a little room around it."),
    THIRDS("Off to one side", "The subject sits on a third line, not in the middle."),
    CENTRED("Dead centre", "The subject is strong enough to hold the middle."),
    CLOSE("Close-up", "Fill the frame and let the detail do the work."),
    SPACE("Breathing room", "A small subject with a lot of calm around it."),
    MIRROR("Mirror", "The left and right sides match."),
    PATTERN("Pattern", "Edge to edge texture, with nothing else in the way."),
    HORIZON("Wide horizon", "The line across the scene sits on a third."),
    UPRIGHTS("Tall lines", "Trunks, stems or posts from top to bottom give it a rhythm."),
    FRAME("Natural frame", "What's around the gap leads the eye into it."),
    SKYLINE("Against the sky", "The uneven edge against the sky is the picture."),
    DETAIL("Detail", "Go in close, to where the colours and textures meet."),
    YOURS("Your frame", "Drag a corner, a side, or the middle."),
}

/** One hidden shot: where it is in the picture, and why it works. */
data class Idea(val kind: Kind, val box: Box, val score: Float, val what: String? = null) {
    /** Like "Close-up: plant". */
    val title get() = if (what == null) kind.title else "${kind.title}: $what"

    /** The frame after someone moved it to [box] by hand. */
    fun yours(box: Box) = Idea(Kind.YOURS, box, score)
}

/**
 * Finds good smaller pictures inside a picture, without a network. It measures what stands out (contrast in light
 * and colour), takes in what the app recognised there, then tries many crops and scores each one's composition.
 */
object Finder {
    private const val SIDE = 160
    private val ASPECTS = floatArrayOf(4f / 5, 3f / 4, 1f, 4f / 3, 3f / 2, 16f / 9)
    private val FILLS = floatArrayOf(0.26f, 0.38f, 0.5f, 0.64f, 0.82f)
    private const val MIN_SIDE = 0.24f
    private const val MIN_AREA = 0.07f
    private const val MAX_AREA = 0.62f
    private const val MIN_SCORE = 0.44f
    private const val EDGE = 0.5f
    private const val WIDE = 0.1f
    private const val SCENIC = 0.7f
    private const val INSIDE = 0.3f
    private const val OUT = 0.1f
    private const val SLICE = 0.6f
    private const val BLUR = 0.5f
    /** With fewer ideas than this, frames that overlap more are welcome too. */
    private const val FEW = 3
    private const val TASTE = 0.5f
    private const val TOGETHER = 0.08f
    /** Kinds that stay true when the frame moves a little. Dead centre, or a horizon on a third, doesn't. */
    private val LOOSE = setOf(Kind.PORTRAIT, Kind.THIRDS, Kind.CLOSE, Kind.PATTERN)
    /** Right, down, bigger. */
    private val MOVES = listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f),
        floatArrayOf(1f, 0f, 1f), floatArrayOf(-1f, 0f, 1f), floatArrayOf(0f, 1f, 1f), floatArrayOf(0f, -1f, 1f))
    private const val LAST_SCORE = 0.3f
    private const val HAS = 0.7f
    private const val CUT = 0.45f
    private const val CHANCE = 1.5f

    /** The best ideas, best first, all clearly different from each other. Empty when nothing stands out. */
    fun find(img: Img, faces: List<Box> = emptyList(), avoid: List<Box> = emptyList(), limit: Int = 8, seen: List<Seen> = emptyList()): List<Idea> {
        val k = min(1f, SIDE.toFloat() / max(img.w, img.h))
        val small = img.shrunk(max(8, (img.w * k).toInt()), max(8, (img.h * k).toInt()))
        val scene = Scene(small, faces, if (img.w > small.w * 1.5f) img else small)
        val known = Known(seen, faces)
        val heads = faces + known.heads
        val all = ArrayList<Idea>()
        val sky = if (scene.flat) null else Woods.skyline(scene)?.takeIf { Woods.outside(scene, it) }
        val whole = (sky?.let { Woods.standing(scene, it) } ?: emptyList()) + (if (scene.flat) emptyList() else blooms(scene))
        val things = if (scene.flat) emptyList() else Things.find(scene)
        val objects = things.take(8).map { Subject(it.x0, it.y0, it.x1, it.y1, (it.x0 + it.x1) / 2f, (it.y0 + it.y1) / 2f, min(1f, 0.45f + 1.1f * it.score), false, true) }
        val plates = if (scene.flat || sky != null) emptyList() else Plates.find(scene)
        val dishes = plates.map { it.box(scene).clipped() to it.fit }.map { (b, fit) ->
            Subject((b.l * scene.w).toInt(), (b.t * scene.h).toInt(), (b.r * scene.w).toInt(), (b.b * scene.h).toInt(), b.cx * scene.w, b.cy * scene.h, min(1f, 0.5f + 0.7f * fit), false, true)
        }
        val named = if (scene.flat) emptyList() else known.subjects().map { (b, worth) ->
            Subject((b.l * scene.w).toInt(), (b.t * scene.h).toInt(), (b.r * scene.w).toInt(), (b.b * scene.h).toInt(), b.cx * scene.w, b.cy * scene.h, min(1f, 0.5f + 0.5f * worth), false, true)
        }
        (subjects(scene, heads) + whole + objects + company(scene, heads) + dishes + named).forEach { crops(scene, it, all) }
        val solid = things.map { Box(it.x0.toFloat() / scene.w, it.y0.toFloat() / scene.h, it.x1.toFloat() / scene.w, it.y1.toFloat() / scene.h) to it.score }
        if (!scene.flat) {
            Woods.uprights(scene, all)
            Woods.frames(scene, sky, whole, all)
            if (sky != null) Woods.skylines(scene, sky, all)
            mirrors(scene, all)
            patterns(scene, all)
            if (sky == null) details(scene, all)
            horizons(scene, all)
        }
        val judged = all.map { it.copy(score = it.score - sliced(scene, whole, it.box) - 0.45f * max(0f, scene.gloom(it.box) - scene.gloom(Box(0f, 0f, 1f, 1f)))) }
        // One big plain thing scores low all over. Then its best frames will do.
        val bar = min(MIN_SCORE, max(0.25f, (judged.maxOfOrNull { it.score } ?: 0f) - 0.03f))
        val fair = judged.filter { it.score >= bar }
        val gaps = Gaps(scene, things)
        val crowd = ((scene.busySum.mean(0, 0, scene.w, scene.h) - 0.2f) / 0.2f).coerceIn(0f, 1f)
        val layers = Layers(scene)
        val scenic = SCENIC * min(1f, layers.all) * if (faces.isNotEmpty()) 0f else if (sky != null) 1f else INSIDE
        val open = sky?.let { l -> Sums(scene.w, scene.h, FloatArray(scene.w * scene.h) { if (it / scene.w < l[it % scene.w]) 1f else 0f }) }
        // Where there's a sky, a view of only the ground needs a good reason.
        fun low(b: Box) = if (open == null) 0f else
            OUT * (1f - open.mean((b.l * scene.w).toInt(), (b.t * scene.h).toInt(), (b.r * scene.w).toInt(), (b.b * scene.h).toInt()) / 0.08f).coerceIn(0f, 1f)
        fun fit(b: Box) = scenic * (layers.mix(b) / max(0.1f, layers.all) - 0.85f).coerceIn(-0.6f, 0.15f) - low(b) -
            SLICE * edgeCut(scene, b.l * scene.w, b.t * scene.h, b.w * scene.w, b.h * scene.h) + objects(solid, b) - EDGE * gaps.cut(b) - people(heads, b) + known.fit(b) + WIDE * crowd * min(1f, b.area / 0.4f) -
            (if (sky == null) BLUR * scene.blur(b) else 0f)
        val (close, others) = fair.partition { it.kind == Kind.DETAIL }
        val main = settled(others.map { it.copy(score = it.score + fit(it.box) - if (it.kind == Kind.UPRIGHTS) WIDE * crowd else 0f) }, ::fit)
        // A detail cuts through things on purpose. It's a nice second idea, after one that shows the whole.
        val top = (main.maxOfOrNull { it.score } ?: 1f) - 0.03f
        return pick(main + close.map { it.copy(score = min(top, it.score - people(heads, it.box))) }, avoid, limit).map { it.copy(what = known.subject(it.box)) }
    }

    /** Cutting a flower or a free-standing tree in half is worst, and leaving it out is a bit of a waste. */
    private fun sliced(s: Scene, whole: List<Subject>, b: Box): Float = whole.minOfOrNull {
        val t = box(s, it)
        val shown = b.overlap(t) / t.area
        val free = b.l <= max(0f, t.l - 0.01f) && b.t <= max(0f, t.t - 0.01f) && b.r >= min(1f, t.r + 0.01f) && b.b >= min(1f, t.b + 0.01f)
        when {
            free || shown < 0.5f && b.overlap(t) > 0.9f * b.area -> 0f // all of it, or a detail from inside it
            shown > 0.92f -> 0.12f
            shown > 0.02f -> 0.3f
            else -> 0.12f
        }
    } ?: 0f

    /** Better with an object whole in the frame, worse for each one the edge runs through. */
    private fun objects(solid: List<Pair<Box, Float>>, b: Box): Float {
        var has = 0f
        var intact = 1f
        for ((t, chance) in solid) {
            val both = b.overlap(t)
            val shown = both / t.area
            if (shown > 0.97f) has = max(has, chance * min(1f, both / b.area / 0.12f))
            else if (shown > 0.06f && both > 0.03f * b.area && both < 0.9f * b.area) intact *= 1f - min(1f, CHANCE * chance)
        }
        return HAS * has - CUT * (1f - intact)
    }

    /** Where the likely objects are, to tell how much of a frame's edge runs through them. */
    private class Gaps(s: Scene, things: List<Things.Shape>) {
        private val w = s.w; private val h = s.h
        private val solid = FloatArray(w * h).also { v ->
            for (t in things) for (y in t.y0 until t.y1) for (x in t.x0 until t.x1) v[y * w + x] = 1f - (1f - v[y * w + x]) * (1f - min(1f, CHANCE * t.score))
        }
        private val sums = Sums(w, h, solid)
        /** 0 when all four sides lie in the gaps between things. A side on the picture's own edge cuts nothing. */
        fun cut(b: Box): Float {
            val x0 = (b.l * w).toInt(); val y0 = (b.t * h).toInt(); val x1 = (b.r * w).toInt(); val y1 = (b.b * h).toInt()
            var sum = 0f
            if (x0 > 1) sum += sums.sum(x0, y0, x0 + 1, y1)
            if (x1 < w - 1) sum += sums.sum(x1 - 1, y0, x1, y1)
            if (y0 > 1) sum += sums.sum(x0, y0, x1, y0 + 1)
            if (y1 < h - 1) sum += sums.sum(x0, y1 - 1, x1, y1)
            return sum / max(1, 2 * (x1 - x0 + y1 - y0))
        }
    }

    /** Slides and resizes the best frames a little, so their edges fall between things and not through them. */
    private fun settled(all: List<Idea>, fit: (Box) -> Float): List<Idea> {
        val best = all.sortedByDescending { it.score }
        val chosen = ArrayList<Idea>()
        for (i in best) {
            if (chosen.size == 60) break
            if (chosen.none { it.kind == i.kind && it.box.iou(i.box) > 0.8f }) chosen += i
        }
        return best + chosen.filter { it.kind in LOOSE }.map { from ->
            var now = from.box
            var value = fit(now)
            val start = value
            for (step in floatArrayOf(0.06f, 0.03f, 0.015f)) for (turn in 0 until 4) {
                var next = now
                for (m in MOVES) {
                    val dx = m[0] * step * now.w; val dy = m[1] * step * now.h; val g = m[2] * step / 2
                    val b = Box(now.l + dx - g * now.w, now.t + dy - g * now.h, now.r + dx + g * now.w, now.b + dy + g * now.h)
                    if (b.l < 0f || b.t < 0f || b.r > 1f || b.b > 1f || b.area > MAX_AREA || min(b.w, b.h) < MIN_SIDE) continue
                    // Not too far, or the reason for the shot is lost.
                    val v = fit(b) - 0.25f * (1f - b.iou(from.box))
                    if (v > value + 0.004f) { value = v; next = b }
                }
                if (next == now) break
                now = next
            }
            from.copy(box = now, score = from.score + value - start)
        }
    }

    /** A cut face spoils a picture, and so does a body without its head. Several people together make it better. */
    private fun people(faces: List<Box>, b: Box): Float {
        var worst = 0f
        var whole = 0
        for (f in faces) {
            val shown = b.overlap(f) / max(1e-6f, f.area)
            if (shown > 0.97f) whole++
            if (shown in 0.02f..0.97f) worst = max(worst, 0.4f)
            if (shown < 0.5f) {
                val body = Box(f.cx - 1.4f * f.w, f.b, f.cx + 1.4f * f.w, f.b + 3f * f.h).clipped()
                val both = b.overlap(body)
                if (both > 0.08f * b.area && both > 0.15f * body.area) worst = max(worst, 0.3f)
            }
        }
        return worst - TOGETHER * (whole - 1).coerceIn(0, 3)
    }

    /** People sitting together: all their heads and shoulders in one frame. */
    private fun company(s: Scene, faces: List<Box>): List<Subject> {
        if (faces.size < 2) return emptyList()
        val left = faces.sortedBy { it.l }.toMutableList()
        val out = ArrayList<Subject>()
        while (left.isNotEmpty()) {
            val group = mutableListOf(left.removeAt(0))
            var more = true
            while (more) {
                more = false
                val near = left.filter { f -> group.any { g -> abs(f.cx - g.cx) < 3f * (f.w + g.w) / 2 && abs(f.cy - g.cy) < 1.5f * (f.h + g.h) / 2 && f.h < 2 * g.h && g.h < 2 * f.h } }
                if (near.isNotEmpty()) { group += near; left.removeAll(near); more = true }
            }
            if (group.size < 2) continue
            val b = Box(group.minOf { it.l - 0.7f * it.w }, group.minOf { it.t - 0.3f * it.h }, group.maxOf { it.r + 0.7f * it.w }, group.maxOf { it.b + it.h }).clipped()
            val x0 = (b.l * s.w).toInt(); val y0 = (b.t * s.h).toInt(); val x1 = (b.r * s.w).toInt(); val y1 = (b.b * s.h).toInt()
            out += Subject(x0, y0, x1, y1, (x0 + x1) / 2f, (y0 + y1) / 2f, 1f, false, true)
        }
        return out
    }

    private fun pick(all: List<Idea>, avoid: List<Box>, limit: Int): List<Idea> {
        // Everything here was worth showing on its own, so even a hard scene keeps its best few.
        val least = min(LAST_SCORE, (all.maxOfOrNull { it.score } ?: 0f) - 0.15f)
        val left = all.filter { c -> c.score >= least && avoid.none { it.iou(c.box) > 0.6f } }.toMutableList()
        val good = left.toList()
        val out = ArrayList<Idea>()
        while (out.size < limit && left.isNotEmpty()) {
            fun worth(c: Idea): Float =
                c.score - 0.45f * (out.maxOfOrNull { it.box.iou(c.box) } ?: 0f) -
                    (if (c.kind == Kind.PATTERN) 0.14f else 0.07f) * out.count { it.kind == c.kind }
            val best = left.maxByOrNull { worth(it) }!!
            out += best
            val full = out.count { it.kind == Kind.PATTERN } >= 2
            left.removeAll { it.box.iou(best.box) > 0.55f || full && it.kind == Kind.PATTERN }
        }
        // One thing that fills the view makes every good frame overlap. A closer relative beats having nothing more to show.
        while (out.size < min(FEW, limit)) {
            fun near(c: Idea) = out.maxOfOrNull { it.box.iou(c.box) } ?: 0f
            out += good.filter { near(it) <= 0.7f }.maxByOrNull { it.score - 0.45f * near(it) } ?: break
        }
        return out
    }

    // ---- what stands out ----

    internal class Sums(val w: Int, val h: Int, src: FloatArray) {
        private val s = DoubleArray((w + 1) * (h + 1))
        init {
            for (y in 0 until h) {
                var row = 0.0
                for (x in 0 until w) {
                    row += src[y * w + x]
                    s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row
                }
            }
        }
        fun sum(x0: Int, y0: Int, x1: Int, y1: Int): Float {
            val a = x0.coerceIn(0, w); val b = y0.coerceIn(0, h)
            val c = x1.coerceIn(a, w); val d = y1.coerceIn(b, h)
            return (s[d * (w + 1) + c] - s[b * (w + 1) + c] - s[d * (w + 1) + a] + s[b * (w + 1) + a]).toFloat()
        }
        fun mean(x0: Int, y0: Int, x1: Int, y1: Int): Float {
            val a = x0.coerceIn(0, w); val b = y0.coerceIn(0, h)
            val c = x1.coerceIn(a, w); val d = y1.coerceIn(b, h)
            val n = (c - a) * (d - b)
            return if (n <= 0) 0f else sum(a, b, c, d) / n
        }
    }

    internal class Scene(val img: Img, faces: List<Box>, big: Img = img) {
        val w = img.w
        val h = img.h
        /** How much each spot stands out, 0..1. */
        val pop: FloatArray
        val popSum: Sums
        /** How busy each spot is, 0..1. */
        val busy: FloatArray
        val busySum: Sums
        /** Fine detail: high where the picture is sharp, low where it's out of focus. */
        val fineSum: Sums
        val flat: Boolean
        /** Busy but shapeless, like a lawn or gravel, 0..1. */
        private val litterSum: Sums
        /** Dark with nothing to see in it, like an unlit corner of a room. */
        private val gloomSum: Sums
        /** How much of a frame is dark and empty, 0..1. */
        fun gloom(b: Box) = gloomSum.mean((b.l * w).toInt(), (b.t * h).toInt(), (b.r * w).toInt(), (b.b * h).toInt())
        /** 1 where the picture is in focus, 0 where it's out of focus or has nothing in it. */
        private val crispSum: Sums
        fun crisp(b: Box) = crispSum.mean((b.l * w).toInt(), (b.t * h).toInt(), (b.r * w).toInt(), (b.b * h).toInt())
        /** 0 when at least a good part of a frame is in focus, 1 when none of it is. */
        fun blur(b: Box): Float {
            val part = FloatArray(16) {
                val x = b.l + (it % 4) * b.w / 4; val y = b.t + (it / 4) * b.h / 4
                crispSum.mean((x * w).toInt(), (y * h).toInt(), ((x + b.w / 4) * w).toInt(), ((y + b.h / 4) * h).toInt())
            }
            part.sort()
            return (1f - part.takeLast(7).sum() / 7 / 0.5f).coerceIn(0f, 1f)
        }
        fun litter(x0: Int, y0: Int, x1: Int, y1: Int) = litterSum.mean(x0, y0, x1, y1)

        init {
            val raw = FloatArray(w * h)
            val m = max(w, h) / 160f
            val rings = arrayOf(1 to 10, 3 to 20, 6 to 40)
            for ((plane, weight) in listOf(img.y to 1f, img.cb to 2f, img.cr to 2f)) {
                val s = Sums(w, h, plane)
                for ((near, far) in rings) {
                    val a = max(1, (near * m).toInt())
                    val b = max(3, (far * m).toInt())
                    for (y in 0 until h) for (x in 0 until w) {
                        raw[y * w + x] += weight / rings.size * abs(
                            s.mean(x - a, y - a, x + a + 1, y + a + 1) - s.mean(x - b, y - b, x + b + 1, y + b + 1))
                    }
                }
            }
            val sorted = raw.sortedArray()
            val mid = sorted[sorted.size / 2]
            val top = sorted[(sorted.size * 0.985f).toInt().coerceAtMost(sorted.size - 1)]
            flat = top - mid < 7f
            val span = max(7f, top - mid)
            val lifted = FloatArray(w * h) { ((raw[it] - mid) / span).coerceIn(0f, 1f) }
            val soft = Sums(w, h, lifted)
            pop = FloatArray(w * h) { val x = it % w; val y = it / w; soft.mean(x - 1, y - 1, x + 2, y + 2) }
            for (f in faces) for (y in (f.t * h).toInt().coerceAtLeast(0) until (f.b * h).toInt().coerceAtMost(h))
                for (x in (f.l * w).toInt().coerceAtLeast(0) until (f.r * w).toInt().coerceAtMost(w)) pop[y * w + x] = 1f
            popSum = Sums(w, h, pop)

            busy = FloatArray(w * h)
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                busy[i] = ((abs(img.y[i + 1] - img.y[i - 1]) + abs(img.y[i + w] - img.y[i - w])) / 60f).coerceAtMost(1f)
            }
            busySum = Sums(w, h, busy)
            val fine = FloatArray(w * h)
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                fine[i] = abs(4 * img.y[i] - img.y[i - 1] - img.y[i + 1] - img.y[i - w] - img.y[i + w])
            }
            fineSum = Sums(w, h, fine)
            // Blur hardly shows in the small copy, so this looks at the bigger one.
            val lines = FloatArray(big.w * big.h)
            for (y in 1 until big.h - 1) for (x in 1 until big.w - 1) {
                val i = y * big.w + x
                lines[i] = abs(4 * big.y[i] - big.y[i - 1] - big.y[i + 1] - big.y[i - big.w] - big.y[i + big.w])
            }
            val sums = Sums(big.w, big.h, lines)
            val k = big.w.toFloat() / w; val reach = 3.5f * m * k
            val near = FloatArray(w * h) { val x = (it % w + 0.5f) * k; val y = (it / w + 0.5f) * k
                sums.mean((x - reach).toInt(), (y - reach).toInt(), (x + reach).toInt() + 1, (y + reach).toInt() + 1) }
            val clear = max(6f, near.sortedArray()[near.size * 9 / 10])
            crispSum = Sums(w, h, FloatArray(w * h) { (near[it] / clear / 0.8f).coerceIn(0f, 1f) })

            gloomSum = Sums(w, h, FloatArray(w * h) {
                val x = it % w; val y = it / w
                if (img.y[it] < 45f && busySum.mean(x - 2, y - 2, x + 3, y + 3) < 0.12f) 1f else 0f
            })
            val light = Sums(w, h, img.y)
            val a = max(1, (2 * m).toInt()); val d = max(2, (3 * m).toInt()); val r = max(3, (6 * m).toInt())
            fun soft(x: Int, y: Int) = light.mean(x - a, y - a, x + a + 1, y + a + 1)
            val shape = Sums(w, h, FloatArray(w * h) {
                val x = (it % w).coerceIn(d, w - 1 - d); val y = (it / w).coerceIn(d, h - 1 - d)
                abs(soft(x + d, y) - soft(x - d, y)) + abs(soft(x, y + d) - soft(x, y - d))
            })
            litterSum = Sums(w, h, FloatArray(w * h) {
                val x = it % w; val y = it / w
                val grain = 60 * busySum.mean(x - r, y - r, x + r + 1, y + r + 1)
                val ratio = shape.mean(x - r, y - r, x + r + 1, y + r + 1) / (grain + 4)
                ((0.62f - ratio) / 0.2f).coerceIn(0f, 1f) * ((grain - 8) / 8).coerceIn(0f, 1f)
            })
        }
    }

    internal class Subject(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val cx: Float, val cy: Float,
                          val strength: Float, val face: Boolean, val whole: Boolean = false) {
        val w get() = x1 - x0
        val h get() = y1 - y0
    }

    internal class Blob(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val cx: Float, val cy: Float, val count: Int, val mass: Float) {
        val w get() = x1 - x0
        val h get() = y1 - y0
        fun sides(s: Scene) = listOf(x0 == 0, y0 == 0, x1 == s.w, y1 == s.h).count { it }
    }

    /** The connected patches where [v] is at least [cut]. */
    internal fun blobs(s: Scene, v: FloatArray, cut: Float): List<Blob> {
        val out = ArrayList<Blob>()
        val seen = BooleanArray(v.size)
        val stack = IntArray(v.size)
        for (start in v.indices) {
            if (seen[start] || v[start] < cut) continue
            var n = 0
            fun add(i: Int) { if (!seen[i] && v[i] >= cut) { seen[i] = true; stack[n++] = i } }
            add(start)
            var x0 = s.w; var y0 = s.h; var x1 = 0; var y1 = 0
            var count = 0
            var mass = 0f; var mx = 0f; var my = 0f
            while (n > 0) {
                val i = stack[--n]
                val x = i % s.w; val y = i / s.w
                count++; mass += v[i]; mx += v[i] * x; my += v[i] * y
                x0 = min(x0, x); x1 = max(x1, x + 1); y0 = min(y0, y); y1 = max(y1, y + 1)
                if (x > 0) add(i - 1)
                if (x < s.w - 1) add(i + 1)
                if (y > 0) add(i - s.w)
                if (y < s.h - 1) add(i + s.w)
            }
            out += Blob(x0, y0, x1, y1, mx / mass, my / mass, count, mass)
        }
        return out
    }

    private fun subjects(s: Scene, faces: List<Box>): List<Subject> {
        val out = ArrayList<Subject>()
        for (f in faces) {
            val x0 = (f.l * s.w).toInt().coerceIn(0, s.w - 1); val x1 = (f.r * s.w).toInt().coerceIn(x0 + 1, s.w)
            val y0 = (f.t * s.h).toInt().coerceIn(0, s.h - 1); val y1 = (f.b * s.h).toInt().coerceIn(y0 + 1, s.h)
            out += Subject(x0, y0, x1, y1, (x0 + x1) / 2f, (y0 + y1) / 2f, 1f, true)
        }
        if (s.flat) return out
        val mean = s.pop.average().toFloat()
        val dev = sqrt(s.pop.fold(0.0) { a, v -> a + (v - mean) * (v - mean) } / s.pop.size).toFloat()
        val base = (mean + dev).coerceIn(0.25f, 0.6f)
        val found = ArrayList<Subject>()
        for (cut in floatArrayOf(base, min(0.8f, base * 1.6f))) {
            for (b in blobs(s, s.pop, cut)) {
                if (b.count < s.pop.size * 0.0015f) continue
                // A long shape hugging the picture's edge is background, not a subject.
                val size = sqrt(b.count.toFloat() / s.pop.size)
                val strength = (b.mass / b.count * 0.75f + size * 1.1f).coerceAtMost(1f) - 0.2f * b.sides(s)
                found += Subject(b.x0, b.y0, b.x1, b.y1, b.cx, b.cy, strength, false)
            }
        }
        found.sortByDescending { it.strength }
        for (c in found) {
            if (out.size >= 10) break
            val b = box(s, c.x0.toFloat(), c.y0.toFloat(), c.w.toFloat(), c.h.toFloat())
            if (out.none { box(s, it.x0.toFloat(), it.y0.toFloat(), it.w.toFloat(), it.h.toFloat()).iou(b) > 0.6f }) out += c
        }
        return out
    }

    /** Big shapes of one colour, like a flower. Their middle doesn't stand out from their rim, so [subjects] sees only pieces. */
    private fun blooms(s: Scene): List<Subject> {
        val cb = s.img.cb.sortedArray().let { it[it.size / 2] }
        val cr = s.img.cr.sortedArray().let { it[it.size / 2] }
        val far = FloatArray(s.w * s.h) { hypot(s.img.cb[it] - cb, s.img.cr[it] - cr) }
        return blobs(s, far, 32f).filter {
            val part = it.count.toFloat() / far.size
            part in 0.03f..0.5f && it.count > 0.45f * it.w * it.h && it.sides(s) <= 1
        }.map {
            val size = sqrt(it.count.toFloat() / far.size)
            Subject(it.x0, it.y0, it.x1, it.y1, it.cx, it.cy, (0.7f + 0.5f * size).coerceAtMost(1f) - 0.2f * it.sides(s), false, true)
        }
    }

    internal fun box(s: Scene, x: Float, y: Float, w: Float, h: Float) =
        Box(x / s.w, y / s.h, (x + w) / s.w, (y + h) / s.h).clipped()

    internal fun box(s: Scene, c: Subject) = box(s, c.x0.toFloat(), c.y0.toFloat(), c.w.toFloat(), c.h.toFloat())

    /** How blurry a part is next to the rest of the picture: 0 is sharp. */
    internal fun soft(s: Scene, x: Float, y: Float, cw: Float, ch: Float): Float {
        val here = s.fineSum.mean(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt())
        return 1f - (here / max(1f, s.fineSum.mean(0, 0, s.w, s.h) * 0.9f)).coerceAtMost(1f)
    }

    internal fun near(v: Float, target: Float, width: Float) = exp(-((v - target) / width) * ((v - target) / width))

    private fun sizeOk(s: Scene, cw: Float, ch: Float): Boolean {
        val a = cw / s.w; val b = ch / s.h
        return a <= 1f && b <= 1f && min(a, b) >= MIN_SIDE && a * b in MIN_AREA..MAX_AREA
    }

    /** What the crop's edge runs through: 0 is calm, 1 cuts right through things that stand out. */
    internal fun edgeCut(s: Scene, x: Float, y: Float, cw: Float, ch: Float): Float {
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = (x + cw).toInt(); val y1 = (y + ch).toInt()
        val b = max(2, (min(cw, ch) * 0.05f).toInt())
        val all = s.popSum.sum(x0, y0, x1, y1) - s.popSum.sum(x0 + b, y0 + b, x1 - b, y1 - b)
        val n = max(1, (x1 - x0) * (y1 - y0) - (x1 - x0 - 2 * b) * (y1 - y0 - 2 * b))
        return (all / n).coerceIn(0f, 1f)
    }

    private fun crops(s: Scene, c: Subject, out: MutableList<Idea>) {
        val usual = s.fineSum.mean(0, 0, s.w, s.h)
        val spots = floatArrayOf(1f / 3, 0.5f, 2f / 3)
        for (aspect in ASPECTS) for (fill in if (c.whole) FILLS + 0.9f else FILLS) {
            if (c.face && fill > 0.7f) continue
            val cw = max(c.w.toFloat(), c.h * aspect) / fill
            val ch = cw / aspect
            if (!sizeOk(s, cw, ch)) continue
            for (ax in spots) for (ay in spots) {
                val x = (c.cx - ax * cw).coerceIn(0f, s.w - cw)
                val y = (c.cy - ay * ch).coerceIn(0f, s.h - ch)
                // The whole subject fits, with a margin (unless the picture itself ends there).
                val rim = if (fill > 0.85f) 0.03f else 0.05f
                val mx = cw * rim; val my = ch * rim
                if (c.x0 < x + mx && c.x0 > 1 || c.x1 > x + cw - mx && c.x1 < s.w - 1) continue
                if (c.y0 < y + my && c.y0 > 1 || c.y1 > y + ch - my && c.y1 < s.h - 1) continue
                val px = (c.cx - x) / cw
                val py = (c.cy - y) / ch
                val third = max(near(px, 1f / 3, 0.09f), near(px, 2f / 3, 0.09f)) *
                    (0.7f + 0.3f * max(near(py, 1f / 3, 0.12f), max(near(py, 2f / 3, 0.12f), near(py, 0.5f, 0.12f))))
                val centre = near(px, 0.5f, 0.06f) * near(py, 0.5f, 0.09f)
                val x0 = x.toInt(); val y0 = y.toInt(); val x1 = (x + cw).toInt(); val y1 = (y + ch).toInt()
                val inside = max(0.001f, s.popSum.sum(x0, y0, x1, y1))
                val own = s.popSum.sum(c.x0, c.y0, c.x1, c.y1) / inside
                val rest = max(1, (x1 - x0) * (y1 - y0) - c.w * c.h)
                val calm = 1f - (max(0f, s.busySum.sum(x0, y0, x1, y1) - s.busySum.sum(c.x0, c.y0, c.x1, c.y1)) / rest * 2.2f).coerceAtMost(1f)
                // Out-of-focus background can stand out too, but it's no subject.
                val soft = 1f - (s.fineSum.mean(c.x0, c.y0, c.x1, c.y1) / max(1f, usual * 0.9f)).coerceAtMost(1f)
                val detail = (s.busySum.mean(c.x0, c.y0, c.x1, c.y1) * 3f).coerceAtMost(1f)

                val kind: Kind
                val place: Float
                when {
                    c.face -> {
                        kind = Kind.PORTRAIT
                        place = max(centre, max(third, near(px, 0.5f, 0.08f) * near(py, 0.38f, 0.08f))) * near(fill, 0.45f, 0.35f)
                    }
                    fill > 0.7f -> { kind = Kind.CLOSE; place = 0.35f + 0.55f * detail }
                    fill < 0.3f -> { kind = Kind.SPACE; place = third * calm * calm }
                    centre > third -> { kind = Kind.CENTRED; place = centre * 0.92f }
                    else -> { kind = Kind.THIRDS; place = third }
                }
                val area = cw * ch / (s.w * s.h)
                val score = 0.32f * c.strength + 0.26f * place + 0.2f * own + 0.12f * calm + 0.1f * detail +
                    (if (c.face) 0.12f else if (c.whole) 0.08f else 0f) - 0.55f * edgeCut(s, x, y, cw, ch) -
                    (if (c.face) 0f else 0.4f * soft + 0.35f * s.litter(x0, y0, x1, y1)) - 0.25f * max(0f, area - 0.4f)
                out += Idea(kind, box(s, x, y, cw, ch), score)
            }
        }
    }

    internal inline fun windows(s: Scene, aspects: FloatArray, widths: FloatArray, visit: (Float, Float, Float, Float) -> Unit) {
        val step = max(2f, min(s.w, s.h) / 24f)
        for (a in aspects) for (f in widths) {
            var cw = s.w * f
            if (cw / a > s.h) cw = s.h * a * f
            val ch = cw / a
            if (!sizeOk(s, cw, ch)) continue
            var y = 0f
            while (y <= s.h - ch) {
                var x = 0f
                while (x <= s.w - cw) { visit(x, y, cw, ch); x += step }
                y += step
            }
        }
    }

    private fun mirrors(s: Scene, out: MutableList<Idea>) {
        val n = 14
        val left = FloatArray(n * n)
        val right = FloatArray(n * n)
        windows(s, floatArrayOf(4f / 5, 1f, 4f / 3), floatArrayOf(0.45f, 0.6f, 0.75f)) { x, y, cw, ch ->
            var ml = 0f; var mr = 0f
            for (j in 0 until n) for (i in 0 until n) {
                val yy = (y + (j + 0.5f) / n * ch).toInt().coerceAtMost(s.h - 1) * s.w
                val d = (i + 0.5f) / n * cw / 2
                left[j * n + i] = s.img.y[yy + (x + d).toInt()]
                right[j * n + i] = s.img.y[yy + min(s.w - 1, (x + cw - d).toInt())]
                ml += left[j * n + i]; mr += right[j * n + i]
            }
            var ab = 0f; var aa = 0f; var bb = 0f
            // Bands that only change top to bottom (sky over ground, a lawn's edge) match too, but they're no mirror.
            for (j in 0 until n) {
                var ra = 0f; var rb = 0f
                for (i in 0 until n) { ra += left[j * n + i]; rb += right[j * n + i] }
                ra = 0.7f * ra / n + 0.3f * ml / (n * n)
                rb = 0.7f * rb / n + 0.3f * mr / (n * n)
                for (i in 0 until n) {
                    val a = left[j * n + i] - ra; val b = right[j * n + i] - rb
                    ab += a * b; aa += a * a; bb += b * b
                }
            }
            val across = min(aa, bb)
            val match = if (aa < 1f || bb < 1f) 0f else ab / sqrt(aa * bb)
            val spread = sqrt(across / (n * n))
            if (match > 0.88f && spread > 14f) out += Idea(Kind.MIRROR, box(s, x, y, cw, ch),
                0.5f + 2.6f * (match - 0.88f) + 0.1f * min(1f, spread / 45f) - 0.1f * edgeCut(s, x, y, cw, ch))
        }
    }

    private fun patterns(s: Scene, out: MutableList<Idea>) {
        val usual = s.busySum.mean(0, 0, s.w, s.h)
        val fine = s.fineSum.mean(0, 0, s.w, s.h)
        val light = Sums(s.w, s.h, s.img.y)
        val cells = FloatArray(16)
        windows(s, floatArrayOf(4f / 5, 1f, 3f / 2), floatArrayOf(0.3f, 0.42f, 0.56f)) { x, y, cw, ch ->
            var mean = 0f
            var least = 1f
            var dark = 255f; var bright = 0f
            for (j in 0 until 4) for (i in 0 until 4) {
                val v = s.busySum.mean((x + i * cw / 4).toInt(), (y + j * ch / 4).toInt(),
                    (x + (i + 1) * cw / 4).toInt(), (y + (j + 1) * ch / 4).toInt())
                cells[j * 4 + i] = v
                mean += v / 16
                least = min(least, v)
                val y4 = light.mean((x + i * cw / 4).toInt(), (y + j * ch / 4).toInt(), (x + (i + 1) * cw / 4).toInt(), (y + (j + 1) * ch / 4).toInt())
                dark = min(dark, y4); bright = max(bright, y4)
            }
            // Half wood and half lawn is two textures, not one.
            val same = 1f - ((bright - dark - 40f) / 60f).coerceIn(0f, 1f)
            val even = if (mean <= 0f) 0f else least / mean
            if (mean > 0.16f && mean > usual * 0.95f && even > 0.6f) {
                var dev = 0f
                for (v in cells) dev += abs(v - mean) / mean / 16
                val soft = 1f - (s.fineSum.mean(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt()) / max(1f, fine * 0.9f)).coerceAtMost(1f)
                out += Idea(Kind.PATTERN, box(s, x, y, cw, ch), 0.2f + 0.16f * same + 0.35f * (even - 0.6f) / 0.4f + 0.25f * (0.4f - dev).coerceIn(0f, 0.4f) - 0.4f * soft -
                    0.45f * s.litter(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt()))
            }
        }
    }

    /**
     * Close in on the best bit of something that fills the view, like a plate of food: in focus, colourful, and with
     * different things in it.
     */
    private fun details(s: Scene, out: MutableList<Idea>) {
        val vivid = Sums(s.w, s.h, FloatArray(s.w * s.h) { hypot(s.img.cb[it], s.img.cr[it]) })
        val square = Sums(s.w, s.h, FloatArray(s.w * s.h) { val v = hypot(s.img.cb[it], s.img.cr[it]); v * v })
        val usual = vivid.mean(0, 0, s.w, s.h)
        windows(s, floatArrayOf(4f / 5, 1f, 4f / 3), floatArrayOf(0.34f, 0.44f, 0.54f)) { x, y, cw, ch ->
            val x0 = x.toInt(); val y0 = y.toInt(); val x1 = (x + cw).toInt(); val y1 = (y + ch).toInt()
            val b = box(s, x, y, cw, ch)
            val crisp = s.crisp(b)
            if (crisp < 0.38f) return@windows
            val colour = vivid.mean(x0, y0, x1, y1)
            val rich = (colour / (usual + 6f) / 1.5f).coerceAtMost(1f)
            val mixed = (sqrt(max(0f, square.mean(x0, y0, x1, y1) - colour * colour)) / 18f).coerceAtMost(1f)
            out += Idea(Kind.DETAIL, b, 0.1f + TASTE * (0.35f * rich + 0.2f * mixed + 0.45f * crisp) - 0.15f * edgeCut(s, x, y, cw, ch) - 0.2f * s.litter(x0, y0, x1, y1))
        }
    }

    private fun horizons(s: Scene, out: MutableList<Idea>) {
        val g = max(2, s.h / 40)
        val sums = Sums(s.w, s.h, s.img.y)
        val cols = 12
        for (aspect in floatArrayOf(3f / 2, 16f / 9)) for (f in floatArrayOf(0.65f, 0.8f, 0.95f)) {
            val cw = s.w * f
            val ch = cw / aspect
            if (!sizeOk(s, cw, ch)) continue
            var x = 0f
            while (x <= s.w - cw) {
                for (row in g * 2 until s.h - g * 2) {
                    var sum = 0f
                    var total = 0f
                    var same = 0
                    var least = Float.MAX_VALUE
                    for (c in 0 until cols) {
                        val a = (x + c * cw / cols).toInt(); val b = (x + (c + 1) * cw / cols).toInt()
                        val d = sums.mean(a, row, b, row + g) - sums.mean(a, row - g, b, row)
                        sum += d; total += abs(d); least = min(least, abs(d))
                        if (d > 0) same++
                    }
                    val step = abs(sum) / cols
                    if (step < 14f || abs(sum) < 0.92f * total || same in 1 until cols || least < 0.35f * step) continue
                    for (at in floatArrayOf(1f / 3, 2f / 3)) {
                        val y = row - at * ch
                        if (y < 0 || y + ch > s.h) continue
                        // The bigger part should be the more interesting one.
                        val above = s.busySum.mean(x.toInt(), y.toInt(), (x + cw).toInt(), row)
                        val below = s.busySum.mean(x.toInt(), row, (x + cw).toInt(), (y + ch).toInt())
                        val fits = if ((at > 0.5f) == (above > below)) 0.06f else 0f
                        out += Idea(Kind.HORIZON, box(s, x, y, cw, ch),
                            0.42f + 0.16f * min(1f, step / 50f) + fits - 0.2f * edgeCut(s, x, y, cw, ch) - 0.3f * soft(s, x, y, cw, ch) -
                                0.5f * s.litter(x.toInt(), y.toInt(), (x + cw).toInt(), (y + ch).toInt()))
                    }
                }
                x += max(2f, s.w / 20f)
            }
        }
    }
}
