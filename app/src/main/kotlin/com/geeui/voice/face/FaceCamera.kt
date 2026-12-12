package com.geeui.voice.face

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import com.geeui.voice.CameraLock
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Small YUV frames for face recognition, with plain Camera2, in memory only.
 *
 * Faster than [com.geeui.voice.RobotCamera] (JPEG, still template, closed after each photo):
 * preview template, YUV at ≤ [maxWidth] (no JPEG encode / decode), the frame is kept as soon
 * as auto-exposure has converged, and the session stays open [warmMs] after the last frame so
 * the next look (enrollment shots, a second wake) needs no open. Closing runs in the background,
 * so it never delays the result. Outside these few seconds after a wake the camera is closed.
 */
class FaceCamera(
    private val context: Context,
    private val maxWidth: Int = 640,
    private val warmMs: Long = 4_000,
    private val timeoutMs: Long = 3_000,
) : Closeable {
    class Frame(val bitmap: Bitmap, val timing: FaceTiming, val stats: String = "")

    @Volatile var lastError: String = ""
        private set

    private val closer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "rux-face-camera-close") }
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var closeTask: ScheduledFuture<*>? = null
    private var generation = 0
    private var aeBoost: Int? = null

    // Written on the camera thread, read under [armLock].
    private val armLock = Object()
    @Volatile private var aeState: Int? = null
    private var armed: CountDownLatch? = null
    private var armedAt = 0L
    private var armFrames = 0
    private var armMin = 2
    private var firstAt = 0L
    private var kept: Planes? = null

    private class Planes(
        val w: Int,
        val h: Int,
        val y: ByteArray,
        val yRow: Int,
        val u: ByteArray,
        val v: ByteArray,
        val uvRow: Int,
        val uvPixel: Int,
    )

    /** One frame, opening the camera if needed. Blocks up to [timeoutMs] plus the open. */
    fun grab(): Frame? = synchronized(CameraLock) {
        lastError = ""
        closeTask?.cancel(false)
        generation++
        val start = SystemClock.elapsedRealtime()
        var open = -1L
        var configured = -1L
        val warm = session != null
        if (!warm) {
            val opened = openLocked() ?: run {
                closeLocked()
                return null
            }
            open = opened.first
            configured = opened.second
        }
        val latch = CountDownLatch(1)
        val askedAt = SystemClock.elapsedRealtime()
        synchronized(armLock) {
            kept = null
            armFrames = 0
            firstAt = 0L
            armMin = if (warm) 1 else MIN_FRAMES
            prevLuma = -100
            armedAt = askedAt
            armed = latch
        }
        val got = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        val planes: Planes?
        val frames: Int
        val first: Long
        synchronized(armLock) {
            armed = null
            planes = kept
            kept = null
            frames = armFrames
            first = firstAt
        }
        val keptAt = SystemClock.elapsedRealtime()
        if (!got || planes == null) {
            if (lastError.isEmpty()) lastError = "délai dépassé ($frames images)"
            closeLocked()
            return null
        }
        scheduleClose()
        val convertStart = SystemClock.elapsedRealtime()
        val bitmap = try {
            val argb = Yuv.toArgb(planes.w, planes.h, planes.y, planes.yRow, planes.u, planes.v, planes.uvRow, planes.uvPixel)
            Bitmap.createBitmap(argb, planes.w, planes.h, Bitmap.Config.ARGB_8888)
        } catch (e: Exception) {
            lastError = "conversion ${e.javaClass.simpleName}"
            return null
        }
        val end = SystemClock.elapsedRealtime()
        val stats = try {
            Yuv.stats(planes.w, planes.h, planes.y, planes.yRow, planes.u, planes.v) + " ${planes.w}x${planes.h} uv=${planes.uvPixel}/${planes.uvRow} ae=$aeState"
        } catch (_: Exception) {
            ""
        }
        return Frame(
            bitmap,
            FaceTiming(
                warm = warm,
                openMs = open,
                sessionMs = configured,
                firstFrameMs = if (first > 0) first - askedAt else -1,
                frameMs = keptAt - askedAt,
                frames = frames,
                convertMs = end - convertStart,
                totalMs = end - start,
            ),
            stats,
        )
    }

    /** Closes now (vision photo wants the camera, or the loop stops). */
    fun closeNow() = synchronized(CameraLock) {
        closeTask?.cancel(false)
        generation++
        closeLocked()
    }

    override fun close() {
        closeNow()
        closer.shutdown()
    }

    private fun scheduleClose() {
        val gen = generation
        closeTask = try {
            closer.schedule({
                synchronized(CameraLock) { if (gen == generation) closeLocked() }
            }, warmMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            closeLocked()
            null
        }
    }

    /** Opens camera + session. Returns (open ms, session ms) or null with [lastError]. */
    private fun openLocked(): Pair<Long, Long>? {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            lastError = "permission caméra"
            return null
        }
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = try {
            pickCamera(manager)
        } catch (e: Exception) {
            lastError = "liste caméras ${e.javaClass.simpleName}"
            null
        } ?: run {
            if (lastError.isEmpty()) lastError = "pas de caméra"
            return null
        }
        val size = pickSize(manager, id) ?: run {
            lastError = "pas de YUV"
            return null
        }
        aeBoost = try {
            // A dim room gives a face too dark for the detector: ask for +2 EV (as far as the camera allows).
            val ch = manager.getCameraCharacteristics(id)
            val range = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val step = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
            if (range == null || step <= 0f) null else minOf(range.upper, Math.round(AE_BOOST_EV / step))
        } catch (_: Exception) {
            null
        }
        val t = HandlerThread("rux-face-camera").apply { start() }
        val h = Handler(t.looper)
        thread = t
        handler = h
        val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
        reader = r
        r.setOnImageAvailableListener({ onImage(it) }, h)
        val ready = CountDownLatch(1)
        val start = SystemClock.elapsedRealtime()
        var openedAt = 0L
        var configuredAt = 0L
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    openedAt = SystemClock.elapsedRealtime()
                    device = camera
                    try {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                try {
                                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(r.surface)
                                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                        aeBoost?.let { set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, it) }
                                    }.build()
                                    s.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
                                        override fun onCaptureCompleted(
                                            ss: CameraCaptureSession,
                                            req: CaptureRequest,
                                            result: TotalCaptureResult,
                                        ) {
                                            aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                                        }
                                    }, h)
                                    session = s
                                    configuredAt = SystemClock.elapsedRealtime()
                                } catch (e: Exception) {
                                    lastError = "capture ${e.javaClass.simpleName}"
                                }
                                ready.countDown()
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                lastError = "session refusée"
                                ready.countDown()
                            }
                        }, h)
                    } catch (e: Exception) {
                        lastError = "session ${e.javaClass.simpleName}"
                        ready.countDown()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    lastError = "caméra déconnectée (prise par une autre appli ?)"
                    camera.close()
                    ready.countDown()
                    releaseArmed()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    lastError = if (error == ERROR_CAMERA_DISABLED) BLOCKED else "caméra occupée ou en erreur ($error)"
                    camera.close()
                    ready.countDown()
                    releaseArmed()
                }
            }, h)
        } catch (e: CameraAccessException) {
            lastError = when (e.reason) {
                CameraAccessException.CAMERA_DISABLED -> BLOCKED
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> "caméra occupée (${e.reason})"
                // Android 11 answers a background open with CAMERA_ERROR after « Access … restricted ».
                else -> "ouverture refusée (raison ${e.reason}) : $BLOCKED_HINT"
            }
            Log.w(TAG, "face camera: $lastError")
            return null
        } catch (e: Exception) {
            lastError = "ouverture ${e.javaClass.simpleName}"
            return null
        }
        if (!ready.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            if (lastError.isEmpty()) lastError = "ouverture : délai dépassé"
            return null
        }
        if (session == null) {
            if (lastError.isEmpty()) lastError = "session absente"
            if (lastError.startsWith(BLOCKED)) Log.w(TAG, "face camera: $lastError")
            return null
        }
        active = this
        return (openedAt - start) to (configuredAt - openedAt)
    }

    private fun onImage(r: ImageReader) {
        val image = try {
            r.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return
        try {
            synchronized(armLock) {
                val latch = armed ?: return
                if (kept != null) return
                armFrames++
                if (firstAt == 0L) firstAt = SystemClock.elapsedRealtime()
                val ae = aeState
                // Auto-exposure has converged (never assume it has before the first result arrives).
                val settled = ae == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                    ae == CaptureResult.CONTROL_AE_STATE_LOCKED || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED
                val luma = lumaOf(image)
                lastLuma = luma
                // Keep a frame once exposure is settled and it is not nearly black; give up waiting after MAX_FRAMES.
                // The camera often reports "searching" for 10 frames while the picture no longer changes:
                // a steady, not-black picture after a few frames is as good.
                val steady = armFrames >= STEADY_FRAMES && luma >= MIN_LUMA && kotlin.math.abs(luma - prevLuma) <= 3
                prevLuma = luma
                val good = (settled && luma >= MIN_LUMA) || steady
                if (armFrames < armMin || (!good && armFrames < MAX_FRAMES)) return
                val p = image.planes
                kept = Planes(
                    image.width,
                    image.height,
                    copy(p[0].buffer),
                    p[0].rowStride,
                    copy(p[1].buffer),
                    copy(p[2].buffer),
                    p[1].rowStride,
                    p[1].pixelStride,
                )
                latch.countDown()
            }
        } catch (e: Exception) {
            lastError = "image ${e.javaClass.simpleName}"
        } finally {
            image.close()
        }
    }

    @Volatile private var lastLuma = 0
    private var prevLuma = -100

    /** Mean of a sparse sample of the Y plane (cheap: ~1200 reads). */
    private fun lumaOf(image: android.media.Image): Int {
        val plane = image.planes[0]
        val buf = plane.buffer
        val stride = plane.rowStride
        var sum = 0L
        var n = 0
        var j = 0
        while (j < image.height) {
            var i = 0
            while (i < image.width) {
                val pos = j * stride + i
                if (pos < buf.limit()) {
                    sum += buf.get(pos).toInt() and 0xFF
                    n++
                }
                i += 16
            }
            j += 16
        }
        return if (n == 0) 0 else (sum / n).toInt()
    }

    private fun releaseArmed() {
        synchronized(armLock) { armed?.countDown() }
    }

    private fun copy(b: java.nio.ByteBuffer): ByteArray {
        val out = ByteArray(b.remaining())
        b.get(out)
        return out
    }

    private fun closeLocked() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        try {
            device?.close()
        } catch (_: Exception) {
        }
        device = null
        try {
            reader?.close()
        } catch (_: Exception) {
        }
        reader = null
        thread?.quitSafely()
        thread = null
        handler = null
        aeState = null
        if (active === this) active = null
    }

    private fun pickCamera(manager: CameraManager): String? {
        val ids = manager.cameraIdList
        return ids.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    }

    /** Largest YUV size not wider than [maxWidth] (640×480 on the robot), else the smallest. */
    private fun pickSize(manager: CameraManager, id: String): Size? {
        val map = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        return sizes.filter { it.width <= maxWidth }.maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }
    }

    companion object {
        private const val TAG = "GeeUIVoiceTest"
        /** Frames to skip after an open before trusting auto-exposure. */
        const val MIN_FRAMES = 2
        /** Frames after which a steady picture is accepted even if auto-exposure still says « searching ». */
        const val STEADY_FRAMES = 4
        /** Keep a frame anyway after this many, even if exposure has not converged. */
        const val MAX_FRAMES = 14
        /** Mean Y below this is nearly black: the exposure is still searching. */
        const val MIN_LUMA = 25
        /** Exposure compensation asked for, in EV. */
        const val AE_BOOST_EV = 2f
        const val BLOCKED_HINT = "Android 11 bloque la caméra d'une appli en arrière-plan : ouvrir l'écran GeeUIVoice une fois (am start -n com.geeui.voice/.VoiceActivity)"
        const val BLOCKED = "caméra bloquée par Android ; $BLOCKED_HINT"

        @Volatile private var active: FaceCamera? = null

        /** Called with [CameraLock] held, before another camera user opens the camera. */
        internal fun releaseActive() {
            active?.closeNow()
        }
    }
}
