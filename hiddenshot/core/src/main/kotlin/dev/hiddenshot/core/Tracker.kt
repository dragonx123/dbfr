package dev.hiddenshot.core

import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Move, turn and scale: x' = a*x - b*y + tx, y' = b*x + a*y + ty. */
class Pose(val a: Float, val b: Float, val tx: Float, val ty: Float) {
    val scale get() = hypot(a, b)
    val turn get() = atan2(b, a)
    fun x(px: Float, py: Float) = a * px - b * py + tx
    fun y(px: Float, py: Float) = b * px + a * py + ty

    /** This pose first, then [o]. */
    fun then(o: Pose) = Pose(o.a * a - o.b * b, o.b * a + o.a * b, o.x(tx, ty), o.y(tx, ty))

    /** What's left of this one after [o]: first [o], then the answer, is the same as this. */
    fun after(o: Pose): Pose {
        val s = o.a * o.a + o.b * o.b
        val back = Pose(o.a / s, -o.b / s, -(o.a * o.tx + o.b * o.ty) / s, (o.b * o.tx - o.a * o.ty) / s)
        return back.then(this)
    }

    companion object { val SAME = Pose(1f, 0f, 0f, 0f) }
}

/**
 * Keeps a frame stuck to the scene while the camera moves. It remembers small patches of the picture
 * around the frame, looks for them in each new picture, and moves the frame the way they moved.
 */
class Tracker private constructor() {
    private class Level(val w: Int, val h: Int, val v: FloatArray) {
        /** Pixel i covers i to i+1, so positions scale cleanly between levels. */
        fun at(x: Float, y: Float): Float {
            val fx = (x - 0.5f).coerceIn(0f, w - 1.001f)
            val fy = (y - 0.5f).coerceIn(0f, h - 1.001f)
            val ix = fx.toInt(); val iy = fy.toInt()
            val dx = fx - ix; val dy = fy - iy
            val i = iy * w + ix
            return (v[i] * (1 - dx) + v[i + 1] * dx) * (1 - dy) + (v[i + w] * (1 - dx) + v[i + w + 1] * dx) * dy
        }
    }

    private lateinit var key: Array<Level>
    private lateinit var last: Array<Level>
    private var px = FloatArray(0)
    private var py = FloatArray(0)
    /** From the first picture to [key], and from [key] to the latest picture. */
    private var base = Pose.SAME
    private var pose = Pose.SAME
    /** The frame's place in the first picture. */
    var home = Box.FULL
        private set

    /** False while the scene can't be recognised (moved too fast, or something is in the way). */
    var holding = false
        private set

    /** Where the frame is in the latest picture. It can reach outside it. */
    val box: Box get() = place(base.then(pose))

    constructor(img: Img, box: Box) : this() {
        key = pyramid(img)
        last = key
        early = key to base
        home = box
        choose(box)
        holding = px.size >= MIN_POINTS
    }

    fun copy(): Tracker = Tracker().also {
        it.key = key; it.last = last; it.px = px; it.py = py; it.patches = patches
        it.base = base; it.pose = pose; it.early = early; it.home = home; it.holding = holding
    }

    /** Follows another box, given as a place in the first picture, without losing the scene. */
    fun aim(boxInFirst: Box) {
        home = boxInFirst
        choose(place(base))
        if (px.size < MIN_POINTS) holding = false
    }

    /** Follows another box, given as a place in the latest picture. */
    fun aimHere(box: Box) = aim(first(box))

    /** Where a box from the latest picture was in the first one. */
    fun first(box: Box): Box {
        val w = key[0].w.toFloat(); val h = key[0].h.toFloat()
        val p = base.then(pose)
        // Back through the pose, to the first picture.
        val x = box.cx * w - p.tx; val y = box.cy * h - p.ty
        val s = p.a * p.a + p.b * p.b
        val cx = (p.a * x + p.b * y) / s / w; val cy = (p.a * y - p.b * x) / s / h
        val hw = box.w / p.scale / 2; val hh = box.h / p.scale / 2
        return Box(cx - hw, cy - hh, cx + hw, cy + hh)
    }

    /** Where a box from the first picture is now. */
    fun now(boxInFirst: Box): Box = place(base.then(pose), boxInFirst)

    private fun place(p: Pose, b: Box = home): Box {
        val w = key[0].w.toFloat(); val h = key[0].h.toFloat()
        val cx = p.x(b.cx * w, b.cy * h) / w
        val cy = p.y(b.cx * w, b.cy * h) / h
        val hw = b.w * p.scale / 2; val hh = b.h * p.scale / 2
        return Box(cx - hw, cy - hh, cx + hw, cy + hh)
    }

    /**
     * Looks for the scene in the next picture (same size as the first). True if it was found. [zoom] is how much the
     * camera zoomed since the last picture, as far as anyone knows.
     */
    fun track(img: Img, zoom: Float = 1f): Boolean {
        val cur = pyramid(img)
        val before = pose
        if (zoom != 1f) pose = pose.then(Pose(zoom, 0f, (1 - zoom) * img.w / 2, (1 - zoom) * img.h / 2))
        val shift = coarse(last.last(), cur.last(), 1f, 0.45f)
        val moved = pose.then(Pose(1f, 0f, shift.x * COARSE, shift.y * COARSE))
        // With no shift, both guesses are the same one.
        val guesses = if (shift.x == 0f && shift.y == 0f) listOf(pose) else listOf(pose, moved)
        // The zoom may show only in a later picture.
        var found = if (holding) best(cur, if (zoom == 1f) guesses else guesses + before) else null
        // Someone who turns or moves the phone sees things from another side, and then the reference picture no longer fits.
        // The last picture was taken a moment ago, so that one does.
        if (found == null && holding && last !== key && far(before)) {
            val was = Reference()
            refer(last, before)
            val near = guesses.map { it.after(before) }
            if (px.size >= MIN_POINTS) found = best(cur, if (zoom == 1f) near else near + Pose.SAME)
            if (found == null) was.restore()
        }
        // Something plain has few corners, but it still has edges.
        if (found == null && holding) found = lay(cur, if (zoom == 1f) guesses else guesses + before)
        if (found == null) found = search(cur)
        last = cur
        holding = found != null
        if (found == null) {
            // Best guess until the scene is recognised again.
            if (shift.match > 0.6f) pose = moved
            return false
        }
        pose = found.pose
        // A new reference picture before the old one looks too different to match.
        val stale = pose.scale !in 0.8f..1.25f || abs(pose.turn) > 0.26f || found.inView < 0.6f
        if (stale && box.visible() > 0.6f) {
            val was = Reference()
            refer(cur, pose)
            if (px.size < MIN_POINTS * 2) was.restore()
        } else if (++count % 3 == 0) early(cur)
        return true
    }

    /** The first picture and [base] back then. Every other reference is only as good as the way it was found. */
    private var early: Pair<Array<Level>, Pose>? = null
    private var count = 0

    /** Goes back to the first picture, once the scene looks about the same again. */
    private fun early(cur: Array<Level>) {
        val (first, at) = early ?: return
        val there = base.then(pose).after(at)
        if (key === first || there.scale !in 0.75f..1.33f || abs(there.turn) > 0.2f) return
        val was = Reference()
        key = first; base = at; pose = there
        choose(place(base))
        val found = (if (px.size >= MIN_POINTS) best(cur, listOf(there), 0.8f) else null) ?: lay(cur, listOf(there), 0.92f)
        if (found == null) was.restore() else pose = found.pose
    }

    /** Has the phone really moved since the reference picture, and not just the hand shaken? */
    private fun far(p: Pose): Boolean {
        val x = key[0].w / 2f; val y = key[0].h / 2f
        return hypot(p.x(x, y) - x, p.y(x, y) - y) > key[0].w / 24f
    }

    /** What the scene is compared with, to go back to. */
    private inner class Reference {
        private val key = this@Tracker.key; private val base = this@Tracker.base; private val pose = this@Tracker.pose
        private val px = this@Tracker.px; private val py = this@Tracker.py; private val patches = this@Tracker.patches
        fun restore() {
            this@Tracker.key = key; this@Tracker.base = base; this@Tracker.pose = pose
            this@Tracker.px = px; this@Tracker.py = py; this@Tracker.patches = patches
        }
    }

    /** From now on the scene is compared with this [picture], in which it was at [at]. */
    private fun refer(picture: Array<Level>, at: Pose) {
        base = base.then(at)
        pose = Pose.SAME
        key = picture
        choose(box)
    }

    // ---- choosing patches ----

    private fun choose(near: Box) {
        val img = key[0]
        val b = Box(near.l * img.w, near.t * img.h, near.r * img.w, near.b * img.h)
        val growX = b.w * 0.35f; val growY = b.h * 0.35f
        val cell = max(8, min(img.w, img.h) / 22)
        val found = ArrayList<FloatArray>()
        var cy = EDGE
        while (cy + cell <= img.h - EDGE) {
            var cx = EDGE
            while (cx + cell <= img.w - EDGE) {
                var best = 0f; var bx = 0; var by = 0
                for (y in cy until cy + cell step 2) for (x in cx until cx + cell step 2) {
                    val c = corner(img, x, y)
                    if (c > best) { best = c; bx = x; by = y }
                }
                if (best > 110f) {
                    val x = bx + 0.5f; val y = by + 0.5f
                    val weight = when {
                        x in b.l..b.r && y in b.t..b.b -> 1f
                        x in b.l - growX..b.r + growX && y in b.t - growY..b.b + growY -> 0.5f
                        else -> 0f
                    }
                    found += floatArrayOf(sqrt(best), x, y, weight)
                }
                cx += cell
            }
            cy += cell
        }
        // Most patches sit on or near the frame, where the scene is as far away as the subject. The rest are
        // spread over the whole picture: on a repeating pattern, only they can tell one square from the next.
        val close = found.filter { it[3] > 0f }.sortedByDescending { it[0] * it[3] }.take(POINTS * 3 / 5)
        val wide = ArrayList<FloatArray>()
        for (c in found.sortedByDescending { it[0] }) {
            if (wide.size >= POINTS - close.size) break
            if (c[3] < 1f && c !in close && wide.count { abs(it[1] - c[1]) < img.w / 6f && abs(it[2] - c[2]) < img.h / 6f } < 3) wide += c
        }
        val all = close + wide
        px = FloatArray(all.size) { all[it][1] }
        py = FloatArray(all.size) { all[it][2] }
        patches = arrayOfNulls(all.size * key.size)
    }

    /** How well a spot can be pinned down in both directions (the smaller eigenvalue of its gradients). */
    private fun corner(img: Level, x: Int, y: Int): Float {
        var xx = 0f; var yy = 0f; var xy = 0f
        for (j in y - 2..y + 2) for (i in x - 2..x + 2) {
            val k = j * img.w + i
            val gx = (img.v[k + 1] - img.v[k - 1]) / 2
            val gy = (img.v[k + img.w] - img.v[k - img.w]) / 2
            xx += gx * gx; yy += gy * gy; xy += gx * gy
        }
        return (xx + yy) / 2 - sqrt((xx - yy) * (xx - yy) / 4 + xy * xy)
    }

    // ---- finding them again ----

    /** [inView] is how many of the patches should be in the picture. */
    private class Found(val pose: Pose, val inView: Float)

    /** Solves from every guess, and keeps the answer that lays the whole picture best over the new one. */
    private fun best(cur: Array<Level>, guesses: List<Pose>, least: Float = 0.45f): Found? {
        var top = least
        var pick: Found? = null
        for (g in guesses) {
            val f = solve(cur, g) ?: continue
            val m = agreement(cur, f.pose)
            // An earlier guess is the calmer one, so a later one has to be clearly better.
            if (m > top + (if (pick == null) 0f else 0.02f)) { top = m; pick = f }
        }
        // Something moving inside the frame, like a playing television, drags it along. When most of the picture lines
        // up better the way it was, it's that thing that moved and not the phone.
        val f = pick ?: return null
        return if (calmer(cur, guesses.first(), f.pose)) Found(guesses.first(), f.inView) else f
    }

    /** Does more of the picture line up with [still] than with [moved]? Every patch has one vote, however loud it is. */
    private fun calmer(cur: Array<Level>, still: Pose, moved: Pose): Boolean {
        val k = key[1]; val c = cur[1]
        var votes = 0
        for (top in 2 until k.h - BLOCK step BLOCK) for (left in 2 until k.w - BLOCK step BLOCK) {
            // How far off each way is, leaving out a change in overall brightness.
            fun off(p: Pose): Float {
                val d = FloatArray(BLOCK * BLOCK / 4)
                var n = 0
                for (y in top until top + BLOCK step 2) for (x in left until left + BLOCK step 2) {
                    val px = x + 0.5f; val py = y + 0.5f
                    val u = p.x(px * 2, py * 2) / 2; val v = p.y(px * 2, py * 2) / 2
                    if (u < 0 || v < 0 || u > c.w || v > c.h) return -1f
                    d[n++] = k.v[y * k.w + x] - c.at(u, v)
                }
                val mean = d.sum() / n
                var sum = 0f
                for (e in d) sum += abs(e - mean)
                return sum / n
            }
            val a = off(still); val b = off(moved)
            if (a < 0 || b < 0) continue
            // A plain patch looks the same both ways and doesn't vote.
            if (a < b - 0.4f && a < b * 0.8f) votes++ else if (b < a - 0.4f && b < a * 0.8f) votes--
        }
        return votes > 0
    }

    /** How alike the reference picture and the new one are when laid over each other this way, up to 1. */
    private fun agreement(cur: Array<Level>, p: Pose): Float {
        val k = key[1]; val c = cur[1]
        var n = 0
        var a = 0f; var b = 0f; var aa = 0f; var bb = 0f; var ab = 0f
        for (y in 2 until k.h step 3) for (x in 2 until k.w step 3) {
            val px = x + 0.5f; val py = y + 0.5f
            val u = p.x(px * 2, py * 2) / 2; val v = p.y(px * 2, py * 2) / 2
            if (u < 0 || v < 0 || u > c.w || v > c.h) continue
            val s = k.v[y * k.w + x]; val t = c.at(u, v)
            n++; a += s; b += t; aa += s * s; bb += t * t; ab += s * t
        }
        if (n < 60) return 0f
        val va = aa - a * a / n; val vb = bb - b * b / n
        return if (va < n || vb < n) 0f else (ab - a * b / n) / sqrt(va * vb)
    }

    /** Lays the whole reference picture over the new one, from the best of the [guesses]. Null when it doesn't fit well anywhere. */
    private fun lay(cur: Array<Level>, guesses: List<Pose>, least: Float = 0.85f): Found? {
        var top = least
        var pick: Pose? = null
        for (g in guesses) {
            var p = g
            for (l in 2 downTo 1) p = slide(key[l], cur[l], 1f / (1 shl l), p) ?: return null
            if (p.scale !in 0.4f..2.5f) continue
            val m = agreement(cur, p)
            // Where there's little to go by, a jump to somewhere else has to be clearly better.
            if (m > top + (if (pick == null) 0f else 0.05f)) { top = m; pick = p }
        }
        // As with the corners: something that moves in the scene isn't the phone.
        return pick?.let { Found(if (calmer(cur, guesses.first(), it)) guesses.first() else it, 1f) }
    }

    /**
     * Moves, turns and sizes [k] until its edges are on those of [c], starting from [guess]. Both are [f] times as large as
     * the picture. What the edges don't tell, such as how far along a straight one it is, stays as guessed.
     */
    private fun slide(k: Level, c: Level, f: Float, guess: Pose): Pose? {
        var p = guess
        val at = place(base)
        val mx = k.w / 2f; val my = k.h / 2f
        val all = (k.w / 2 - 1) * (k.h / 2 - 1)
        val here = FloatArray(all); val there = FloatArray(all); val spot = IntArray(all)
        for (round in 0 until 14) {
            var n = 0
            var a = 0f; var b = 0f; var aa = 0f; var bb = 0f
            for (y in 1 until k.h - 1 step 2) for (x in 1 until k.w - 1 step 2) {
                val u = p.x((x + 0.5f) / f, (y + 0.5f) / f) * f; val v = p.y((x + 0.5f) / f, (y + 0.5f) / f) * f
                if (u < 1 || v < 1 || u > c.w - 1 || v > c.h - 1) continue
                val s = k.v[y * k.w + x]; val t = c.at(u, v)
                here[n] = s; there[n] = t; spot[n] = y * k.w + x
                a += s; b += t; aa += s * s; bb += t * t
                n++
            }
            if (n < 100) return null
            val va = aa - a * a / n; val vb = bb - b * b / n
            if (va < n || vb < n) return null
            val gain = sqrt(va / vb).coerceIn(0.5f, 2f)
            // How each spot's brightness changes with the size, the turn, and a move to the right and down.
            val m = Array(4) { DoubleArray(5) }
            val j = FloatArray(4)
            for (i in 0 until n) {
                val q = spot[i]; val x = q % k.w; val y = q / k.w
                val gx = (k.v[q + 1] - k.v[q - 1]) / 2; val gy = (k.v[q + k.w] - k.v[q - k.w]) / 2
                val e = (there[i] - b / n) * gain - (here[i] - a / n)
                val rx = (x + 0.5f - mx) / mx; val ry = (y + 0.5f - my) / mx
                j[0] = gx * rx + gy * ry; j[1] = gy * rx - gx * ry; j[2] = gx; j[3] = gy
                val near = x + 0.5f in at.l * k.w..at.r * k.w && y + 0.5f in at.t * k.h..at.b * k.h
                // Whatever looks very different has moved by itself, or something is in front of it.
                val weight = (if (near) 1f else 0.4f) / (1 + e * e / 400)
                for (r in 0..3) {
                    for (o in 0..3) m[r][o] += (weight * j[r] * j[o]).toDouble()
                    m[r][4] += (weight * j[r] * e).toDouble()
                }
            }
            // The size is easier to tell than how far along an edge it is.
            for (r in 0..3) m[r][r] += (if (r < 2) 2.0 else 8.0) * n
            val d = solve(m)
            // The step is one in the reference picture, so it's undone there.
            val size = 1 + d[0] / mx; val turn = d[1] / mx
            val step = Pose(size, turn, (mx - size * mx + turn * my + d[2]) / f, (my - turn * mx - size * my + d[3]) / f)
            p = p.after(step)
            if (abs(d[0]) + abs(d[1]) + abs(d[2]) + abs(d[3]) < 0.02f) break
        }
        return p
    }

    /** Four equations with four unknowns. */
    private fun solve(m: Array<DoubleArray>): FloatArray {
        for (c in 0..3) {
            val best = (c..3).maxBy { abs(m[it][c]) }
            val t = m[c]; m[c] = m[best]; m[best] = t
            for (r in 0..3) if (r != c) {
                val k = m[r][c] / m[c][c]
                for (o in c..4) m[r][o] -= k * m[c][o]
            }
        }
        return FloatArray(4) { (m[it][4] / m[it][it]).toFloat() }
    }

    private fun solve(cur: Array<Level>, guess: Pose): Found? {
        val w = cur[0].w; val h = cur[0].h
        val fx = FloatArray(px.size); val fy = FloatArray(px.size)
        val qx = FloatArray(px.size); val qy = FloatArray(px.size)
        var n = 0
        var expected = 0
        val out = FloatArray(2)
        for (i in px.indices) {
            val gx = guess.x(px[i], py[i]); val gy = guess.y(px[i], py[i])
            if (gx < 0 || gy < 0 || gx > w || gy > h) continue
            expected++
            if (follow(cur, i, guess, gx, gy, out)) {
                fx[n] = px[i]; fy[n] = py[i]; qx[n] = out[0]; qy[n] = out[1]
                n++
            }
        }
        if (n < MIN_POINTS) return null
        // Many pairs of patches each propose a movement; keep the one most patches agree with.
        val rnd = Random(7)
        val limit = max(1.2f, w / 160f)
        var best = 0
        var pick: Pose? = null
        fun agrees(p: Pose, i: Int) = hypot(p.x(fx[i], fy[i]) - qx[i], p.y(fx[i], fy[i]) - qy[i]) < limit
        repeat(80) {
            val i = rnd.nextInt(n); val j = rnd.nextInt(n)
            val dx = fx[j] - fx[i]; val dy = fy[j] - fy[i]
            val d = dx * dx + dy * dy
            if (d < 150f) return@repeat
            val ex = qx[j] - qx[i]; val ey = qy[j] - qy[i]
            val a = (dx * ex + dy * ey) / d; val b = (dx * ey - dy * ex) / d
            val p = Pose(a, b, qx[i] - a * fx[i] + b * fy[i], qy[i] - b * fx[i] - a * fy[i])
            val c = (0 until n).count { agrees(p, it) }
            if (c > best) { best = c; pick = p }
        }
        var p = pick ?: return null
        repeat(2) {
            val ins = (0 until n).filter { agrees(p, it) }
            if (ins.size >= MIN_POINTS) p = fit(ins, fx, fy, qx, qy)
        }
        val inliers = (0 until n).count { agrees(p, it) }
        if (inliers < MIN_POINTS || inliers < expected * 0.35f || p.scale !in 0.4f..2.5f) return null
        return Found(p, expected.toFloat() / px.size)
    }

    private fun fit(ins: List<Int>, fx: FloatArray, fy: FloatArray, qx: FloatArray, qy: FloatArray): Pose {
        var mx = 0f; var my = 0f; var ux = 0f; var uy = 0f
        for (i in ins) { mx += fx[i]; my += fy[i]; ux += qx[i]; uy += qy[i] }
        val n = ins.size
        mx /= n; my /= n; ux /= n; uy /= n
        var a = 0f; var b = 0f; var d = 0f
        for (i in ins) {
            val x = fx[i] - mx; val y = fy[i] - my; val u = qx[i] - ux; val v = qy[i] - uy
            a += x * u + y * v; b += x * v - y * u; d += x * x + y * y
        }
        a /= d; b /= d
        return Pose(a, b, ux - a * mx + b * my, uy - b * mx - a * my)
    }

    /** One patch of the reference picture at one size, with how its brightness slopes. */
    private class Patch(val v: FloatArray, val sx: FloatArray, val sy: FloatArray, val mean: Float, val spread: Float,
                        val xx: Float, val yy: Float, val xy: Float)
    /** They only change with the reference picture, so they're worked out once and kept. */
    private var patches = arrayOfNulls<Patch>(0)
    private val cv = FloatArray(PATCH * PATCH)

    private fun patch(point: Int, l: Int): Patch {
        patches[point * key.size + l]?.let { return it }
        val f = 1f / (1 shl l)
        val k = key[l]
        val r = PATCH / 2
        val cx = px[point] * f; val cy = py[point] * f
        val tv = FloatArray(PATCH * PATCH); val tx = FloatArray(PATCH * PATCH); val ty = FloatArray(PATCH * PATCH)
        var mean = 0f
        var xx = 0f; var yy = 0f; var xy = 0f
        for (j in 0 until PATCH) for (i in 0 until PATCH) {
            val u = cx + i - r; val v = cy + j - r
            val n = j * PATCH + i
            tv[n] = k.at(u, v)
            tx[n] = (k.at(u + 1, v) - k.at(u - 1, v)) / 2
            ty[n] = (k.at(u, v + 1) - k.at(u, v - 1)) / 2
            mean += tv[n]; xx += tx[n] * tx[n]; yy += ty[n] * ty[n]; xy += tx[n] * ty[n]
        }
        mean /= tv.size
        var spread = 0f
        for (v in tv) spread += (v - mean) * (v - mean)
        return Patch(tv, tx, ty, mean, spread, xx, yy, xy).also { patches[point * key.size + l] = it }
    }

    /** Slides one patch, coarse to fine, until it lines up. Ignores overall brightness and contrast. */
    private fun follow(cur: Array<Level>, point: Int, g: Pose, gx: Float, gy: Float, out: FloatArray): Boolean {
        var qx = gx; var qy = gy
        val r = PATCH / 2
        var ncc = 0f
        // Where it is by rougher shapes. In a blurred picture that's all there is.
        var rough = 0f; var rx = 0f; var ry = 0f
        for (l in key.indices.reversed()) {
            val f = 1f / (1 shl l)
            val c = cur[l]
            val t = patch(point, l)
            val tv = t.v; val tx = t.sx; val ty = t.sy
            val mean = t.mean; val spread = t.spread
            val xx = t.xx; val yy = t.yy; val xy = t.xy
            val det = xx * yy - xy * xy
            if (det < 1f || spread < 1f) { if (l == 0) return false else continue }
            var ux = qx * f; var uy = qy * f
            for (step in 0 until 12) {
                var cm = 0f
                for (j in 0 until PATCH) for (i in 0 until PATCH) {
                    val dx = (i - r).toFloat(); val dy = (j - r).toFloat()
                    val v = c.at(ux + g.a * dx - g.b * dy, uy + g.b * dx + g.a * dy)
                    cv[j * PATCH + i] = v
                    cm += v
                }
                cm /= cv.size
                var cs = 0f; var cross = 0f
                for (n in cv.indices) { cs += (cv[n] - cm) * (cv[n] - cm); cross += (cv[n] - cm) * (tv[n] - mean) }
                if (cs < 1f) break
                ncc = cross / sqrt(cs * spread)
                val gain = sqrt(spread / cs).coerceIn(0.4f, 2.5f)
                var ex = 0f; var ey = 0f
                for (n in cv.indices) {
                    val e = (cv[n] - cm) * gain - (tv[n] - mean)
                    ex += tx[n] * e; ey += ty[n] * e
                }
                val dx = (yy * ex - xy * ey) / det
                val dy = (xx * ey - xy * ex) / det
                ux -= g.a * dx - g.b * dy
                uy -= g.b * dx + g.a * dy
                if (abs(dx) + abs(dy) < 0.02f) break
            }
            // A coarse level that ran away is worse than the guess it started from.
            if (l > 0 && hypot(ux - qx * f, uy - qy * f) > PATCH) continue
            qx = ux / f; qy = uy / f
            if (l == 1) { rough = ncc; rx = qx; ry = qy }
        }
        if (ncc <= 0.8f && rough > 0.88f) { ncc = rough; qx = rx; qy = ry }
        out[0] = qx; out[1] = qy
        return ncc > 0.8f && qx >= 0 && qy >= 0 && qx <= cur[0].w && qy <= cur[0].h
    }

    private class Shift(val x: Float, val y: Float, val match: Float)

    /** After losing the scene: tries the whole small picture at a few sizes. */
    private fun search(cur: Array<Level>): Found? {
        val tries = SIZES.map { it to coarse(key.last(), cur.last(), it, 0.35f) }.sortedByDescending { it.second.match }
            .take(3).filter { it.second.match > 0.5f }
        val guesses = listOf(pose) + tries.map { (size, s) -> Pose(size, 0f, s.x * COARSE, s.y * COARSE) }
        // Without knowing where it was a moment ago, it has to be sure.
        return best(cur, guesses, 0.6f) ?: lay(cur, guesses, 0.92f)
    }

    /** The shift that best lays the tiny picture [from], scaled by [size], over [to]. */
    private fun coarse(from: Level, to: Level, size: Float, overlap: Float): Shift {
        val w = to.w; val h = to.h
        val fw = from.w * size; val fh = from.h * size
        val src = if (size == 1f) from.v else FloatArray(w * h) { from.at((it % w + 0.5f) / size, (it / w + 0.5f) / size) }
        var best = -1f; var bx = 0; var by = 0
        val rx = ((1 - overlap) * w).toInt(); val ry = ((1 - overlap) * h).toInt()
        // Room for a bigger or smaller copy, which only lines up away from its corner.
        val ox = min(0f, w - fw).toInt(); val oy = min(0f, h - fh).toInt()
        val px = max(0f, w - fw).toInt(); val py = max(0f, h - fh).toInt()
        for (dy in -ry + oy..ry + py) for (dx in -rx + ox..rx + px) {
            val x0 = max(0, dx); val x1 = min(w, min(w + dx, (fw + dx).toInt()))
            val y0 = max(0, dy); val y1 = min(h, min(h + dy, (fh + dy).toInt()))
            val n = (x1 - x0) * (y1 - y0)
            if (x1 <= x0 || y1 <= y0 || n < overlap * overlap * w * h) continue
            var a = 0f; var b = 0f; var aa = 0f; var bb = 0f; var ab = 0f
            for (y in y0 until y1) {
                var i = y * w + x0
                var j = (y - dy) * w + x0 - dx
                for (x in x0 until x1) {
                    val p = src[j++]; val q = to.v[i++]
                    a += p; b += q; aa += p * p; bb += q * q; ab += p * q
                }
            }
            val va = aa - a * a / n; val vb = bb - b * b / n
            if (va < n || vb < n) continue
            // A slight pull towards small moves, so repeating patterns don't jump.
            val m = (ab - a * b / n) / sqrt(va * vb) - 0.0015f * hypot(dx.toFloat() - (ox + px) / 2f, dy.toFloat() - (oy + py) / 2f)
            if (m > best) { best = m; bx = dx; by = dy }
        }
        if (best < 0f) return Shift(0f, 0f, 0f)
        return Shift(bx.toFloat(), by.toFloat(), best)
    }

    companion object {
        private const val LEVELS = 4
        private const val COARSE = (1 shl (LEVELS - 1)).toFloat()
        private const val PATCH = 9
        private const val EDGE = 6
        private const val BLOCK = 8
        private const val POINTS = 60
        private const val MIN_POINTS = 7
        private val SIZES = floatArrayOf(1f, 1.2f, 0.83f, 1.45f, 0.69f)

        private fun pyramid(img: Img): Array<Level> {
            var w = img.w; var h = img.h; var v = img.y
            return Array(LEVELS) { l ->
                if (l > 0) {
                    val nw = w / 2; val nh = h / 2
                    val o = FloatArray(nw * nh)
                    for (y in 0 until nh) for (x in 0 until nw) {
                        val i = 2 * y * w + 2 * x
                        o[y * nw + x] = (v[i] + v[i + 1] + v[i + w] + v[i + w + 1]) / 4
                    }
                    w = nw; h = nh; v = o
                }
                Level(w, h, v)
            }
        }
    }
}
