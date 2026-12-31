package dev.hiddenshot.core

import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The sums around the recognition model (EfficientDet-Lite2, made by Google, trained on the COCO photos): what goes
 * in, and what its numbers mean. The model itself runs in the app.
 */
object Spotter {
    const val SIDE = 448
    const val KINDS = 90
    private const val LEAST = 0.35f
    private const val MOST = 25

    /** Anchor boxes, as middle x, middle y, width and height in pixels. The model says how each one is off. */
    private val anchors: FloatArray by lazy {
        val out = ArrayList<Float>()
        for (level in 3..7) {
            val step = 1 shl level
            val n = (SIDE + step - 1) / step
            for (y in 0 until n) for (x in 0 until n) for (size in 0..2) for ((w, h) in SHAPES) {
                val side = 4 * step * 2.0.pow(size / 3.0).toFloat()
                out += (x + 0.5f) * step; out += (y + 0.5f) * step; out += side * w; out += side * h
            }
        }
        out.toFloatArray()
    }
    val count get() = anchors.size / 4

    /** The picture as the model wants it: red, green, blue, fitted into the top left of a square. */
    fun input(img: Img): ByteArray {
        val (w, h) = size(img)
        val out = ByteArray(SIDE * SIDE * 3) { 127 }
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * img.h / h - 0.5f).coerceIn(0f, img.h - 1.001f); val y0 = fy.toInt(); val dy = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * img.w / w - 0.5f).coerceIn(0f, img.w - 1.001f); val x0 = fx.toInt(); val dx = fx - x0
                val i = y0 * img.w + x0
                fun at(v: FloatArray) = (v[i] * (1 - dx) + v[i + 1] * dx) * (1 - dy) + (v[i + img.w] * (1 - dx) + v[i + img.w + 1] * dx) * dy
                val l = at(img.y); val cb = at(img.cb); val cr = at(img.cr)
                fun put(c: Int, v: Float) { out[(y * SIDE + x) * 3 + c] = (v + 0.5f).toInt().coerceIn(0, 255).toByte() }
                put(0, l + 1.402f * cr); put(1, l - 0.344f * cb - 0.714f * cr); put(2, l + 1.772f * cb)
            }
        }
        return out
    }

    private fun size(img: Img): Pair<Int, Int> {
        val k = SIDE.toFloat() / max(img.w, img.h)
        return max(2, (img.w * k + 0.5f).toInt()) to max(2, (img.h * k + 0.5f).toInt())
    }

    /** Turns the model's answer about [img] into things. [sure] has [KINDS] numbers per anchor, [off] has four. */
    fun read(img: Img, sure: FloatBuffer, off: FloatBuffer): List<Seen> {
        val (w, h) = size(img)
        class Hit(val i: Int, val kind: Int, val v: Float)
        val hits = ArrayList<Hit>()
        // Over three million numbers, so in big bites: one by one is slow on a phone.
        val all = FloatArray(count * KINDS)
        sure.position(0)
        sure.get(all)
        var at = 0
        while (at < all.size) {
            if (all[at] < LEAST) { at++; continue }
            val i = at / KINDS
            var kind = 0; var v = 0f
            for (k in 0 until KINDS) { val s = all[i * KINDS + k]; if (s > v) { v = s; kind = k } }
            if (NAMES[kind].isNotEmpty()) hits += Hit(i, kind, v)
            at = (i + 1) * KINDS
        }
        hits.sortByDescending { it.v }
        val out = ArrayList<Seen>()
        for (t in hits) {
            if (out.size == MOST) break
            val a = 4 * t.i
            val cy = off.get(a) * anchors[a + 3] + anchors[a + 1]; val cx = off.get(a + 1) * anchors[a + 2] + anchors[a]
            val bh = exp(min(6f, off.get(a + 2))) * anchors[a + 3]; val bw = exp(min(6f, off.get(a + 3))) * anchors[a + 2]
            val b = Box((cx - bw / 2) / w, (cy - bh / 2) / h, (cx + bw / 2) / w, (cy + bh / 2) / h).clipped()
            // The same thing found twice, or taken for two different things.
            if (b.area <= 0f || out.any { val o = it.box.iou(b); o > 0.8f || o > 0.5f && it.name == NAMES[t.kind] }) continue
            out += Seen(NAMES[t.kind], b, t.v)
        }
        return out
    }

    private val SHAPES = listOf(1f to 1f, 1.4f to 0.7f, 0.7f to 1.4f)
    private val NAMES = ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant,,stop sign,parking meter,bench," +
        "bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,,backpack,umbrella,,,handbag,tie,suitcase,frisbee,skis,snowboard," +
        "sports ball,kite,baseball bat,baseball glove,skateboard,surfboard,tennis racket,bottle,,wine glass,cup,fork,knife,spoon,bowl," +
        "banana,apple,sandwich,orange,broccoli,carrot,hot dog,pizza,donut,cake,chair,couch,potted plant,bed,,dining table,,,toilet,,tv," +
        "laptop,mouse,remote,keyboard,cell phone,microwave,oven,toaster,sink,refrigerator,,book,clock,vase,scissors,teddy bear," +
        "hair drier,toothbrush,").split(",")
}
