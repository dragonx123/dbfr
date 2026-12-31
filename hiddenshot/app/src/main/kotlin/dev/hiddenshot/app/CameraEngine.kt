package dev.hiddenshot.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import dev.hiddenshot.core.Img
import dev.hiddenshot.core.Once
import dev.hiddenshot.core.Spot
import dev.hiddenshot.core.Zoom
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The back or the front camera: a live picture for the screen, a small copy of every frame for analysis, and full-size
 * photos. All three are 4:3, so a place in one is the same place in the others.
 * Only a front camera's live picture and its small copies are as in a mirror, and its photos aren't. Everything runs on [handler].
 */
class CameraEngine(context: Context, private val listener: Listener) {
    interface Listener {
        /** On the camera thread. [img] is the way the screen shows it. */
        fun onFrame(img: Img, time: Long)
        /** On the camera thread. [jpeg] is null when the photo failed. */
        fun onPhoto(jpeg: ByteArray?, time: Long)
        fun onProblem(text: String)
    }

    private val thread = HandlerThread("camera").apply { start() }
    val handler = Handler(thread.looper)
    /** Only hears that there's a new picture, so that it can pass over the ones that [thread] has no time for. */
    private val ear = HandlerThread("pictures").apply { start() }
    private val picture = Once({ handler.post(it) }) { frames?.let(::onSmallFrame) }
    private val manager = context.getSystemService(CameraManager::class.java)!!

    private var id: String? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var frames: ImageReader? = null
    private var photos: ImageReader? = null
    private var screen: Surface? = null
    private var request: CaptureRequest.Builder? = null
    private var wanted = 0
    private var shooting = false
    private var turn = 0
    private var active = Rect()
    /** What the fingers want, and what every picture has. */
    val zoom = Zoom()
    /** What the camera was last asked for. */
    private var asked = 1f
    private var steadyFocus = false
    /** The picture is as in a mirror. */
    private var mirrored = false
    /** What this camera can do with a place in the picture: get it sharp, and get its light right. */
    private var sharpens = false
    private var meters = false
    /** The place, on the sensor. */
    private var place: MeteringRectangle? = null
    /** How much lighter than the camera would make it, in its own steps, the least and the most of them, and how large one is. */
    private var lighter = 0
    private var steps = 0..0
    private var step = 0f
    /** How much lighter or darker it can get, in stops. 0 when it can't. */
    @Volatile var most = 0f
        private set

    /** Whether there are two cameras to choose from. */
    val both by lazy {
        try {
            manager.cameraIdList.map { manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] }
                .containsAll(listOf(CameraCharacteristics.LENS_FACING_BACK, CameraCharacteristics.LENS_FACING_FRONT))
        } catch (e: Exception) { Log.w(TAG, "cameras", e); false }
    }

    /** Opens the camera. [displayTurn] is the screen's own rotation in degrees. */
    fun open(texture: SurfaceTexture, displayTurn: Int, front: Boolean) = handler.post {
        shut()
        val run = ++wanted
        try { start(texture, displayTurn, front, run) } catch (e: Exception) { fail("The camera didn't open", e) }
    }

    fun close() = handler.post { wanted++; shut() }

    fun quit() { close(); thread.quitSafely(); ear.quitSafely() }

    @SuppressLint("MissingPermission") // MainActivity asks before calling open().
    private fun start(texture: SurfaceTexture, displayTurn: Int, front: Boolean, run: Int) {
        val all = manager.cameraIdList.associateWith { manager.getCameraCharacteristics(it) }
        val side = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val (cam, about) = (all.entries.firstOrNull { it.value[CameraCharacteristics.LENS_FACING] == side }
            ?: all.entries.firstOrNull() ?: return listener.onProblem("This phone has no camera")).toPair()
        id = cam
        mirrored = about[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT
        // Seen from the other side, the screen turns the other way.
        turn = Math.floorMod((about[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90) + if (mirrored) displayTurn else -displayTurn, 360)
        place = null
        lighter = 0
        sharpens = (about[CameraCharacteristics.CONTROL_MAX_REGIONS_AF] ?: 0) > 0 &&
            about[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) == true
        meters = (about[CameraCharacteristics.CONTROL_MAX_REGIONS_AE] ?: 0) > 0
        steps = about[CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE]?.let { it.lower..it.upper } ?: 0..0
        step = about[CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP]?.toFloat() ?: 0f
        most = min(-steps.first, steps.last) * step
        Log.i(TAG, "Camera: ${if (mirrored) "front" else "back"}, gets a place sharp: $sharpens, gets its light right: $meters, lighter by $most")
        active = about[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE] ?: Rect(0, 0, 4000, 3000)
        zoom.reset((about[CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM] ?: 1f).coerceAtMost(8f))
        asked = 1f
        Log.i(TAG, "Camera: zooms up to ${about[CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM]}")
        steadyFocus = about[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]
            ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true
        val map = about[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return listener.onProblem("The camera isn't answering")
        fun fits(s: Size) = abs(s.width * 3 - s.height * 4) <= 16
        val live = map.getOutputSizes(SurfaceTexture::class.java).filter { fits(it) && it.height <= 1080 }
            .maxByOrNull { it.height } ?: Size(640, 480)
        val small = map.getOutputSizes(ImageFormat.YUV_420_888).filter { fits(it) && it.width >= 640 }
            .minByOrNull { it.width } ?: Size(640, 480)
        val jpegs = map.getOutputSizes(ImageFormat.JPEG)
        val big = jpegs.filter { fits(it) }.maxByOrNull { it.width * it.height } ?: jpegs.maxByOrNull { it.width * it.height }!!

        texture.setDefaultBufferSize(live.width, live.height)
        val shown = Surface(texture).also { screen = it }
        frames = ImageReader.newInstance(small.width, small.height, ImageFormat.YUV_420_888, 3).apply {
            setOnImageAvailableListener({ picture.ask() }, Handler(ear.looper))
        }
        photos = ImageReader.newInstance(big.width, big.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ r ->
                r.acquireNextImage()?.use { im ->
                    val buf = im.planes[0].buffer
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    shooting = false
                    listener.onPhoto(bytes, im.timestamp)
                }
            }, handler)
        }

        manager.openCamera(cam, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                if (run != wanted) return d.close()
                device = d
                try { connect(d, shown, run) } catch (e: Exception) { fail("The camera didn't start", e) }
            }
            override fun onDisconnected(d: CameraDevice) {
                d.close()
                if (run == wanted) { shut(); listener.onProblem("Another app is using the camera") }
            }
            override fun onError(d: CameraDevice, error: Int) {
                d.close()
                if (run == wanted) fail("The camera stopped", IllegalStateException("camera error $error"))
            }
        }, handler)
    }

    private fun connect(d: CameraDevice, shown: Surface, run: Int) {
        val outs = listOf(shown, frames!!.surface, photos!!.surface).map { OutputConfiguration(it) }
        d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outs, { handler.post(it) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (run != wanted) return
                    session = s
                    request = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(shown)
                        addTarget(frames!!.surface)
                        settle(this, asked)
                    }
                    repeatFrames()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (run == wanted) fail("The camera didn't start", IllegalStateException("session refused"))
                }
            }))
    }

    private fun settle(b: CaptureRequest.Builder, zoom: Float) {
        b.setTag(zoom)
        val p = place
        val nowhere = MeteringRectangle(0, 0, 0, 0, MeteringRectangle.METERING_WEIGHT_DONT_CARE)
        // For a place, it's sharpened once and then kept so.
        if (p != null && sharpens) b[CaptureRequest.CONTROL_AF_MODE] = CaptureRequest.CONTROL_AF_MODE_AUTO
        else if (steadyFocus) b[CaptureRequest.CONTROL_AF_MODE] = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        if (sharpens) b[CaptureRequest.CONTROL_AF_REGIONS] = arrayOf(p ?: nowhere)
        if (meters) b[CaptureRequest.CONTROL_AE_REGIONS] = arrayOf(p ?: nowhere)
        b[CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION] = lighter
        val w = (active.width() / zoom).toInt()
        val h = (active.height() / zoom).toInt()
        // The crop is relative to the active area, so it starts at 0, 0.
        val x = (active.width() - w) / 2
        val y = (active.height() - h) / 2
        b[CaptureRequest.SCALER_CROP_REGION] = Rect(x, y, x + w, y + h)
    }

    private fun repeatFrames() {
        val r = request ?: return
        // Straight from the camera, without waiting for this thread: the screen has to know before the picture gets there.
        try { session?.setSingleRepeatingRequest(r.build(), { it.run() }, tell) } catch (e: Exception) { Log.w(TAG, "preview", e) }
    }

    /**
     * Goes by what's at [x], [y] in the picture. [sharp] also looks for the sharpest there; without it the same thing has only
     * moved in the picture. Camera thread only, like the two below.
     */
    fun aim(x: Float, y: Float, sharp: Boolean) {
        val b = Spot.onSensor(x, y, turn, mirrored, asked)
        val w = active.width(); val h = active.height()
        val l = (b.l * w).toInt().coerceIn(0, w - 2); val t = (b.t * h).toInt().coerceIn(0, h - 2)
        place = MeteringRectangle(l, t, (b.w * w).toInt().coerceIn(1, w - 1 - l), (b.h * h).toInt().coerceIn(1, h - 1 - t), MeteringRectangle.METERING_WEIGHT_MAX - 1)
        val r = request ?: return
        settle(r, asked)
        repeatFrames()
        if (!sharp || !sharpens) return
        r[CaptureRequest.CONTROL_AF_TRIGGER] = CaptureRequest.CONTROL_AF_TRIGGER_START
        try { session?.captureSingleRequest(r.build(), { it.run() }, tell) } catch (e: Exception) { Log.w(TAG, "focus", e) }
        r[CaptureRequest.CONTROL_AF_TRIGGER] = CaptureRequest.CONTROL_AF_TRIGGER_IDLE
    }

    /** Makes the picture lighter by so many [stops], or darker. */
    fun brighten(stops: Float) {
        lighter = if (step > 0) (stops / step).roundToInt().coerceIn(steps) else 0
        request?.let { settle(it, asked); repeatFrames() }
    }

    /** The camera decides by itself again. */
    fun letGo() {
        place = null
        lighter = 0
        request?.let { settle(it, asked); repeatFrames() }
    }

    /** Says which zoom each picture has. */
    private val tell = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, time: Long, number: Long) =
            zoom.took(time, r.tag as Float)

        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            // Some cameras round it to what they can do.
            val time = result[CaptureResult.SENSOR_TIMESTAMP] ?: return
            val crop = result[CaptureResult.SCALER_CROP_REGION] ?: return
            val wanted = r[CaptureRequest.SCALER_CROP_REGION] ?: return
            if (crop.width() > 0 && abs(crop.width() - wanted.width()) > 4) zoom.took(time, active.width().toFloat() / crop.width())
        }
    }

    /** The camera goes a step further towards what the fingers want. Once per picture. */
    private fun step() {
        val next = zoom.ask(asked)
        if (next == asked) return
        asked = next
        request?.let { settle(it, next); repeatFrames() }
    }

    private var grey = ByteArray(0)
    private var greyWidth = 1

    /** The last frame at full size, turned like the [small] one that came with it. Camera thread only. */
    fun sharp(small: Img): Img {
        if (grey.isEmpty()) return small
        val none = FloatArray(grey.size)
        val big = Img(greyWidth, grey.size / greyWidth, FloatArray(grey.size) { (grey[it].toInt() and 255).toFloat() }, none, none).turned(turn / 90)
            .let { if (mirrored) it.mirrored() else it }
        // The camera only gives colour at half size.
        fun colour(from: FloatArray) = FloatArray(big.w * big.h) {
            from[min(it / big.w / 2, small.h - 1) * small.w + min(it % big.w / 2, small.w - 1)]
        }
        return Img(big.w, big.h, big.y, colour(small.cb), colour(small.cr))
    }

    private fun onSmallFrame(reader: ImageReader) {
        step()
        reader.acquireLatestImage()?.use { im ->
            val (y, u, v) = im.planes
            val img = Img.fromYuv(y.buffer, y.rowStride, u.buffer, v.buffer, u.rowStride, u.pixelStride,
                im.width, im.height, turn / 90).let { if (mirrored) it.mirrored() else it }
            // Kept at full size too: a face across the room is only a few pixels wide in the half-size picture.
            if (grey.size != im.width * im.height) grey = ByteArray(im.width * im.height)
            greyWidth = im.width
            for (row in 0 until im.height) { y.buffer.position(row * y.rowStride); y.buffer.get(grey, row * im.width, im.width) }
            listener.onFrame(img, im.timestamp)
        }
    }

    /** Takes a photo, with the zoom that the fingers asked for. The answer always comes through [Listener.onPhoto]. */
    fun shoot() = handler.post {
        val d = device
        val s = session
        val out = photos
        if (d == null || s == null || out == null || shooting) return@post listener.onPhoto(null, 0)
        shooting = true
        try {
            val r = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(out.surface)
                settle(this, zoom.want)
                this[CaptureRequest.JPEG_ORIENTATION] = turn
                this[CaptureRequest.JPEG_QUALITY] = 97.toByte()
            }
            s.capture(r.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) = lost()
            }, handler)
        } catch (e: Exception) {
            Log.w(TAG, "photo", e)
            lost()
        }
    }

    private fun lost() {
        if (!shooting) return
        shooting = false
        listener.onPhoto(null, 0)
    }

    private fun shut() {
        session = null
        request = null
        device?.close()
        device = null
        frames?.close(); frames = null
        photos?.close(); photos = null
        screen?.release(); screen = null
        lost()
    }

    private fun fail(text: String, e: Exception) {
        Log.w(TAG, text, e)
        shut()
        listener.onProblem(text)
    }

    private companion object { const val TAG = "HiddenShot" }
}
