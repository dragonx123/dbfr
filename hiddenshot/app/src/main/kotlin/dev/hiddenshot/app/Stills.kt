package dev.hiddenshot.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.media.ExifInterface
import android.media.FaceDetector
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Level
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How an opened photo was turned, in quarters to the right, and tilted, in tenths of a degree. */
data class Shape(val turn: Int = 0, val tilt: Int = 0) {
    val degrees get() = tilt / 10f
    companion object { val NONE = Shape() }
}

/** Everything that happens to a finished picture: open, cut, develop, save. */
object Stills {
    /** The biggest picture worked on at once, so a 200-megapixel photo can't run the phone out of memory. */
    private const val MAX_PIXELS = 24_000_000.0
    private val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    private val pool = Executors.newFixedThreadPool(cores)

    fun open(jpeg: ByteArray): Bitmap = open(ImageDecoder.createSource(ByteBuffer.wrap(jpeg)), MAX_PIXELS)
    fun open(from: ContentResolver, uri: Uri, maxPixels: Double = MAX_PIXELS): Bitmap =
        try {
            open(ImageDecoder.createSource(from, uri), maxPixels)
        } catch (e: ImageDecoder.DecodeException) {
            if (e.error == ImageDecoder.DecodeException.SOURCE_MALFORMED_DATA) throw e
            again(from, uri, maxPixels, e)
        }

    /** Sometimes only a part comes through, although the photo is whole. Then first all of it, and a few more times. */
    private fun again(from: ContentResolver, uri: Uri, maxPixels: Double, why: Exception): Bitmap {
        for (wait in longArrayOf(0, 300, 900, 1800)) {
            Thread.sleep(wait)
            val said = from.openFileDescriptor(uri, "r")?.use { it.statSize }
            val all = from.openInputStream(uri)?.use { it.readBytes() } ?: throw why
            Log.w("HiddenShot", "Photo: only a part came through, once more after $wait ms, with ${all.size} of $said bytes")
            try { return open(ImageDecoder.createSource(ByteBuffer.wrap(all)), maxPixels) } catch (e: ImageDecoder.DecodeException) { }
        }
        throw why
    }

    private fun open(source: ImageDecoder.Source, maxPixels: Double): Bitmap =
        ImageDecoder.decodeBitmap(source) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = true
            // Recipes are made for ordinary (sRGB) colours.
            d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
            val w = info.size.width; val h = info.size.height
            val k = sqrt(maxPixels / (w.toDouble() * h))
            if (k < 1) d.setTargetSize(max(1, (w * k).toInt()), max(1, (h * k).toInt()))
        }

    /** A small copy for the finder and the tracker. */
    fun small(b: Bitmap, w: Int, h: Int): Img {
        // In halves, so nothing is skipped over.
        var s = b
        while (s.width > w * 4 && s.height > h * 4) s = step(s, b, s.width / 2, s.height / 2)
        s = step(s, b, w * 2, h * 2)
        val px = IntArray(4 * w * h)
        s.getPixels(px, 0, 2 * w, 0, 0, 2 * w, 2 * h)
        if (s !== b) s.recycle()
        return Img.fromArgb(px, 2 * w, 2 * h).shrunk(w, h)
    }

    private fun step(from: Bitmap, keep: Bitmap, w: Int, h: Int): Bitmap {
        val to = Bitmap.createScaledBitmap(from, w, h, true)
        if (to !== from && from !== keep) from.recycle()
        return to
    }

    fun small(b: Bitmap, side: Int = 320): Img {
        val k = side.toFloat() / max(b.width, b.height)
        return small(b, max(8, (b.width * k).roundToInt()), max(8, (b.height * k).roundToInt()))
    }

    /** Only what's inside [box], turned upright. */
    fun cut(b: Bitmap, box: Box, quarters: Int): Bitmap {
        val x = (box.l * b.width).roundToInt().coerceIn(0, b.width - 1)
        val y = (box.t * b.height).roundToInt().coerceIn(0, b.height - 1)
        val w = (box.w * b.width).roundToInt().coerceIn(1, b.width - x)
        val h = (box.h * b.height).roundToInt().coerceIn(1, b.height - y)
        if (w == b.width && h == b.height && quarters == 0) return b
        val m = Matrix().apply { postRotate(90f * quarters) }
        val cut = Bitmap.createBitmap(b, x, y, w, h, m, false)
        val out = if (cut.isMutable) cut else cut.copy(Bitmap.Config.ARGB_8888, true).also { cut.recycle() }
        b.recycle()
        return out
    }

    /**
     * Only what's inside [box] of a photo that was turned and straightened. A new picture; [b] stays as it is.
     * The screen and the saved photo both come from here, so they show the same.
     */
    fun shape(b: Bitmap, shape: Shape, box: Box = Box.FULL): Bitmap {
        val side = shape.turn % 2 != 0
        val w = (if (side) b.height else b.width).toFloat(); val h = (if (side) b.width else b.height).toFloat()
        val out = Bitmap.createBitmap((box.w * w).roundToInt().coerceAtLeast(1), (box.h * h).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val zoom = Level.zoom(w, h, shape.degrees)
        Canvas(out).apply {
            translate(w / 2 - box.l * w, h / 2 - box.t * h)
            rotate(90f * shape.turn + shape.degrees)
            scale(zoom, zoom)
            drawBitmap(b, -b.width / 2f, -b.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return out
    }

    /** Applies a look to the bitmap itself, in strips, on several threads. Its dark corners go around [frame]. */
    fun develop(b: Bitmap, lut: Lut, frame: Box = Box.FULL) {
        val strip = max(16, min(128, b.height / cores))
        (0 until b.height step strip).map { y ->
            pool.submit(Callable {
                val rows = min(strip, b.height - y)
                val px = IntArray(b.width * rows)
                b.getPixels(px, 0, b.width, 0, y, b.width, rows)
                lut.develop(px, b.width, b.height, y, rows, frame)
                b.setPixels(px, 0, b.width, 0, y, b.width, rows)
            })
        }.forEach { it.get() }
    }

    fun save(context: Context, b: Bitmap, recipe: Recipe, taken: Long): Uri {
        val files = context.contentResolver
        val name = "HiddenShot_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val about = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Hidden Shot")
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        // All of it is made here first, date included, and then written in one go. Whoever opens it gets a whole photo.
        val whole = File.createTempFile("photo", ".jpg", context.cacheDir)
        try {
            if (!whole.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }) throw IOException("photo not made")
            date(whole, recipe, taken)
            val uri = files.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), about)
                ?: throw IOException("no place to save")
            try {
                val to = files.openFileDescriptor(uri, "w") ?: throw IOException("photo not written")
                to.use {
                    val out = FileOutputStream(it.fileDescriptor)
                    whole.inputStream().use { from -> from.copyTo(out) }
                    it.fileDescriptor.sync()
                }
                files.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                return uri
            } catch (e: Exception) {
                files.delete(uri, null, null)
                throw e
            }
        } finally {
            whole.delete()
        }
    }

    /** When it was taken and what with. A photo without that is better than none. */
    private fun date(photo: File, recipe: Recipe, taken: Long) {
        val before = photo.readBytes()
        try {
            ExifInterface(photo).apply {
                val day = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(taken))
                setAttribute(ExifInterface.TAG_DATETIME, day)
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, day)
                setAttribute(ExifInterface.TAG_SOFTWARE, "Hidden Shot, ${recipe.name}")
                saveAttributes()
            }
        } catch (e: Exception) {
            Log.w("HiddenShot", "photo saved without its date", e)
            photo.writeBytes(before)
        }
    }

    /** The newest shot this app has saved, small, or null. An app may look at its own pictures without asking. */
    fun last(context: Context): Bitmap? = try {
        val all = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        context.contentResolver.query(
            all, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.RELATIVE_PATH} = ?",
            arrayOf(Environment.DIRECTORY_PICTURES + "/Hidden Shot/"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC",
        )?.use { if (it.moveToFirst()) it.getLong(0) else null }
            ?.let { context.contentResolver.loadThumbnail(ContentUris.withAppendedId(all, it), Size(168, 168), null) }
    } catch (e: Exception) {
        // Deleted at this very moment, for one.
        null
    }.also { Log.i("HiddenShot", "Last shot: ${if (it == null) "none" else "shown"}") }

    /**
     * How sure the detector has to be. Its numbers run from 0.5 to about 0.53. On 260 public photos of restaurants, about
     * half of what it reported was a chair, a bottle or a plate; above this line, about 9 in 10 were really faces.
     */
    private const val SURE = 0.51f

    /** Faces, found by Android's own detector on the phone. */
    fun faces(img: Img): List<Box> = try {
        val w = img.w and 1.inv()
        val all = Bitmap.createBitmap(img.toArgb(), img.w, img.h, Bitmap.Config.ARGB_8888)
        val b = Bitmap.createBitmap(all, 0, 0, w, img.h).copy(Bitmap.Config.RGB_565, false)
        val found = arrayOfNulls<FaceDetector.Face>(16)
        val n = FaceDetector(w, img.h, found.size).findFaces(b, found)
        found.take(n).filterNotNull().filter { it.confidence() > SURE }.map {
            val eyes = PointF().also(it::getMidPoint)
            val e = it.eyesDistance()
            Box((eyes.x - 1.35f * e) / img.w, (eyes.y - 1.6f * e) / img.h, (eyes.x + 1.35f * e) / img.w, (eyes.y + 2.1f * e) / img.h).clipped()
        }.also { Log.i("HiddenShot", "Faces: ${it.size}, sure ${found.take(n).map { f -> f?.confidence() }}") }
    } catch (e: Exception) {
        emptyList()
    }
}
