package dev.hiddenshot.app

import android.content.Context
import android.util.Log
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Seen
import dev.hiddenshot.core.Spotter
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Recognises things in a picture (a chair, a plant, a cup), with a model that's inside the app. Nothing leaves the phone. */
class Eyes(private val context: Context) {
    private val model by lazy {
        try {
            val bytes = context.assets.open("things.tflite").use { it.readBytes() }
            val file = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
            Interpreter(file, Interpreter.Options().setNumThreads(2).setUseXNNPACK(true))
        } catch (e: Throwable) {
            // The app still finds shots, only less cleverly.
            Log.w(TAG, "no model", e)
            null
        }
    }

    private val worker = Executors.newSingleThreadExecutor()

    /** Tries the model once on an empty picture, so the first search isn't slower than the rest. */
    fun wake() { worker.execute { look(Img(64, 64, FloatArray(4096), FloatArray(4096), FloatArray(4096))) } }

    /** Starts looking. Ask the answer for its things when you need them, for at most as long as you give it. */
    fun see(img: Img): Look = Look(worker.submit(Callable { look(img) }))

    class Look(private val task: Future<List<Seen>>) {
        fun things(seconds: Long): List<Seen> = try {
            task.get(seconds, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            // Better a frame without knowing the things than no frame.
            Log.w(TAG, "Things: too slow")
            task.cancel(false)
            emptyList()
        }
    }

    private fun look(img: Img): List<Seen> {
        val m = model ?: return emptyList()
        return try {
            val began = System.nanoTime()
            val bytes = Spotter.input(img)
            val input = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).rewind()
            val sure = floats(Spotter.count * Spotter.KINDS)
            val off = floats(Spotter.count * 4)
            // One answer has a number for every kind of thing, the other a place. Their order isn't fixed.
            val first = m.getOutputTensor(0).shape().last() == Spotter.KINDS
            val ready = System.nanoTime()
            m.runForMultipleInputsOutputs(arrayOf(input), mapOf(0 to (if (first) sure else off), 1 to (if (first) off else sure)))
            val done = System.nanoTime()
            Spotter.read(img, sure, off).also { all ->
                val ms = listOf(ready - began, done - ready, System.nanoTime() - done).joinToString("+") { "${it / 1_000_000}" }
                Log.i(TAG, "Things: ${all.size} in $ms ms: ${all.joinToString { "${it.name} %.2f".format(it.sure) }}")
            }
        } catch (e: Throwable) {
            Log.w(TAG, "things", e)
            emptyList()
        }
    }

    private fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private companion object { const val TAG = "HiddenShot" }
}
