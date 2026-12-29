package dev.hiddenshot.app

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.PointF
import android.media.ExifInterface
import android.media.FaceDetector
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import dev.hiddenshot.core.Box
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Lut
import dev.hiddenshot.core.Recipe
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

/** Everything that happens to a finished picture: open, cut, develop, save. */
object Stills {
    /** The biggest picture worked on at once, so a 200-megapixel photo can't run the phone out of memory. */
    private const val MAX_PIXELS = 24_000_000.0
    private val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    private val pool = Executors.newFixedThreadPool(cores)

    fun open(jpeg: ByteArray): Bitmap = open(ImageDecoder.createSource(ByteBuffer.wrap(jpeg)), MAX_PIXELS)
    fun open(from: ContentResolver, uri: Uri, maxPixels: Double = MAX_PIXELS): Bitmap =
        open(ImageDecoder.createSource(from, uri), maxPixels)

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

    /** Applies a recipe to the bitmap itself, in strips, on several threads. */
    fun develop(b: Bitmap, lut: Lut) {
        val strip = max(16, min(128, b.height / cores))
        (0 until b.height step strip).map { y ->
            pool.submit(Callable {
                val rows = min(strip, b.height - y)
                val px = IntArray(b.width * rows)
                b.getPixels(px, 0, b.width, 0, y, b.width, rows)
                lut.develop(px, b.width, b.height, y, rows)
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
        val uri = files.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), about)
            ?: throw IOException("no place to save")
        try {
            val ok = files.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } ?: false
            if (!ok) throw IOException("photo not written")
            try {
                files.openFileDescriptor(uri, "rw")?.use {
                    ExifInterface(it.fileDescriptor).apply {
                        val day = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(taken))
                        setAttribute(ExifInterface.TAG_DATETIME, day)
                        setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, day)
                        setAttribute(ExifInterface.TAG_SOFTWARE, "Hidden Shot, ${recipe.name}")
                        saveAttributes()
                    }
                }
            } catch (e: Exception) {
                Log.w("HiddenShot", "photo saved without its date", e)
            }
            files.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            files.delete(uri, null, null)
            throw e
        }
    }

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
