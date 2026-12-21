package com.geeui.voice.face

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** What one look at the camera gave. [name] is null for an unknown face or no face. */
data class FaceResult(
    val name: String?,
    val score: Float,
    val faces: Int,
    val ms: Long,
    val error: String = "",
    val timing: FaceTiming? = null,
    /** When the look ended ([System.currentTimeMillis]). */
    val at: Long = 0L,
) {
    fun summary(): String = when {
        error.isNotEmpty() -> "visage : $error"
        faces == 0 -> "visage : personne (${ms} ms)"
        name != null -> "visage : $name ${"%.2f".format(score)} (${ms} ms)"
        else -> "visage : inconnu ${"%.2f".format(score)} (${ms} ms)"
    }
}

/**
 * Face recognition at wake time, fully on the robot: one photo when the wake word fires,
 * YuNet + SFace on the NPU, match against the local gallery. No image is kept or shown,
 * only embeddings (128 floats per sample) in the app's private files. Nothing goes to the cloud.
 */
class FaceRecognizer(
    private val context: Context,
    threshold: Float = FaceStore.DEFAULT_THRESHOLD,
    private val camera: FaceCamera = FaceCamera(context),
    private val now: () -> Long = { System.currentTimeMillis() },
) : Closeable {
    val store = FaceStore(threshold)
    val greeter = FaceGreeter()
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "geeui-face") }
    private val busy = AtomicBoolean(false)
    @Volatile private var engine: FaceEngine? = null
    @Volatile var lastResult: FaceResult? = null
        private set

    private val gallery: File get() = File(File(context.filesDir, "face"), "gallery.tsv")

    init {
        // Models loaded at start (≈ 0.1 s on the NPU) so the first wake only waits for the camera.
        worker.execute {
            loadGallery()
            engineOrNull()
        }
    }

    /** Wake word accepted: look once in the background. Skipped while a previous look runs. */
    fun onWake(onResult: (FaceResult) -> Unit = {}) {
        if (!busy.compareAndSet(false, true)) return
        worker.execute {
            try {
                val result = recognizeOnce()
                lastResult = result
                if (result.name != null) greeter.onRecognized(result.name, now()) else greeter.onNobody()
                onResult(result)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Takes [shots] photos and adds the largest face of each to [name]. Blocks (call off the main thread). */
    fun enroll(name: String, shots: Int = 3): String {
        val clean = FaceStore.clean(name)
        if (clean.isEmpty()) return "nom vide"
        val (added, last) = enrollSamples(clean, shots)
        return if (added == 0) "aucun visage enregistré ($last)" else "$clean : $added échantillon(s), ${store.count(clean)} au total"
    }

    /** Samples added for [name] (0 = no usable face) and the last error. The camera stays open between shots. */
    fun enrollSamples(name: String, shots: Int = 3): Pair<Int, String> = worker.submit<Pair<Int, String>> {
        val clean = FaceStore.clean(name)
        if (clean.isEmpty()) return@submit 0 to "nom vide"
        var added = 0
        var last = ""
        // "Photo taken" animation (setting shutter_fx): begin, a 3 s countdown, then one message per real capture.
        val fx = shutter?.takeIf { it.enabled() }
        var taken = 0
        fx?.begin(com.geeui.voice.bus.ShutterTiming.COUNTDOWN_S, shots)
        if (fx != null) SystemClock.sleep(com.geeui.voice.bus.ShutterTiming.FIRST_SHOT_DELAY_MS)
        repeat(shots) { i ->
            if (i > 0) SystemClock.sleep(if (fx != null) com.geeui.voice.bus.ShutterTiming.SHOT_GAP_MS else SHOT_GAP_MS)
            val look = embedLargest(onCapture = if (fx != null) ({ taken++; fx.shot(taken, shots) }) else null)
            if (look.embedding != null) {
                store.enroll(clean, look.embedding)
                added++
            } else {
                last = look.error
            }
            look.timing?.let { Log.i(TAG, "enrôlement $clean ${i + 1}/$shots : ${it.summary()}") }
        }
        if (fx != null && taken < shots) fx.end()   // stopped before the last photo: the face must come back
        if (added > 0) saveGallery()
        added to last
    }.get(30, TimeUnit.SECONDS)

    /** Name recognized at the last wake if it ended less than [maxAgeMs] ago; waits for a look in progress. */
    fun recent(maxAgeMs: Long = 30_000L, waitMs: Long = 3_500L): String? {
        val until = SystemClock.elapsedRealtime() + waitMs
        while (busy.get() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
        val last = lastResult ?: return null
        return last.name?.takeIf { now() - last.at <= maxAgeMs }
    }

    /**
     * Lightweight YuNet-only look for eye contact (~28 ms on NPU, no SFace embedding).
     * Skips immediately if wake recognition or enrollment is running, and shares CameraLock
     * with RobotCamera so on-demand photos are never blocked.
     */
    fun detectGazeTarget(): Triple<FaceBox, Int, Int>? {
        // Atomic CAS guarantees YuNet gaze NEVER overlaps onWake()/enroll() on the RK3566 NPU.
        if (!busy.compareAndSet(false, true)) return null
        return try {
            val eng = engineOrNull() ?: return null
            val frame = camera.grab() ?: return null
            val bitmap = frame.bitmap
            try {
                val w = bitmap.width
                val h = bitmap.height
                val best = eng.detect(bitmap)
                    .filter { it.w >= MIN_FACE_PX && it.h >= MIN_FACE_PX }
                    .maxByOrNull { it.area }
                best?.let { Triple(it, w, h) }
            } finally {
                bitmap.recycle()
            }
        } finally {
            busy.set(false)
        }
    }

    /** Closes the camera session immediately (called when an active dialogue window ends). */
    fun releaseCamera() {
        FaceCamera.releaseActive()
    }

    /** One look now, on the face worker (blocks). */
    fun lookNow(): FaceResult = worker.submit<FaceResult> { recognizeOnce() }.get(15, TimeUnit.SECONDS)

    fun forget(name: String): Boolean = worker.submit<Boolean> {
        val gone = store.forget(name)
        if (gone) saveGallery()
        gone
    }.get(5, TimeUnit.SECONDS)

    fun recognizeOnce(): FaceResult {
        val look = embedLargest()
        val end = now()
        look.timing?.let { Log.i(TAG, it.summary()) }
        val emb = look.embedding
            ?: return FaceResult(null, 0f, look.faces, look.ms, if (look.faces == 0 && look.error == NO_FACE) "" else look.error, look.timing, end)
        val match = store.match(emb)
        return FaceResult(match.name, match.score, look.faces, look.ms, timing = look.timing, at = end)
    }

    private class Look(
        val embedding: FloatArray?,
        val error: String,
        val faces: Int,
        val ms: Long,
        val timing: FaceTiming?,
    )

    /** Link to the "photo taken" animation, set by the loop. Null or disabled = enrollment as before. */
    @Volatile var shutter: ShutterHook? = null

    /** What the enrollment tells the animation. [enabled] is checked at the start of each enrollment. */
    interface ShutterHook {
        fun enabled(): Boolean
        fun begin(countdown: Int, shots: Int)
        fun shot(n: Int, of: Int)
        fun end()
    }

    /** [onCapture] is called when the camera frame is really in hand (before detection). */
    private fun embedLargest(onCapture: (() -> Unit)? = null): Look {
        val start = SystemClock.elapsedRealtime()
        val eng = engineOrNull() ?: return Look(null, loadError, 0, 0, null)
        val frame = camera.grab()
            ?: return Look(null, "caméra : ${camera.lastError}", 0, SystemClock.elapsedRealtime() - start, null)
        try { onCapture?.invoke() } catch (_: Exception) { }
        val bitmap = frame.bitmap
        try {
            val t0 = SystemClock.elapsedRealtime()
            val faces = eng.detect(bitmap).filter { it.w >= MIN_FACE_PX && it.h >= MIN_FACE_PX }
            val t1 = SystemClock.elapsedRealtime()
            val diag = frame.stats + " ; meilleur score brut ${"%.2f".format(eng.lastBestScore)}"
            val face = faces.maxByOrNull { it.area }
            if (face == null) {
                val timing = frame.timing.copy(detectMs = t1 - t0, totalMs = t1 - start, diag = diag)
                return Look(null, NO_FACE, 0, t1 - start, timing)
            }
            val emb = eng.embed(bitmap, face)
            val t2 = SystemClock.elapsedRealtime()
            val timing = frame.timing.copy(detectMs = t1 - t0, embedMs = t2 - t1, totalMs = t2 - start, diag = diag)
            return Look(emb, "", faces.size, t2 - start, timing)
        } finally {
            bitmap.recycle()
        }
    }

    @Volatile private var loadError = ""

    @Synchronized
    private fun engineOrNull(): FaceEngine? {
        engine?.let { return it }
        if (loadError.isNotEmpty()) return null
        return try {
            FaceEngine.load(context).also { engine = it }
        } catch (e: Throwable) {
            loadError = "NPU indisponible : ${e.message ?: e.javaClass.simpleName}"
            null
        }
    }

    private fun loadGallery() {
        try {
            if (gallery.isFile) store.load(gallery.readText())
        } catch (_: Exception) {
        }
    }

    private fun saveGallery() {
        val dir = gallery.parentFile ?: return
        dir.mkdirs()
        val tmp = File(dir, "gallery.tsv.tmp")
        tmp.writeText(store.serialize())
        if (!tmp.renameTo(gallery)) {
            gallery.writeText(store.serialize())
            tmp.delete()
        }
    }

    override fun close() {
        camera.close()
        worker.shutdownNow()
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
        engine?.close()
        engine = null
    }

    companion object {
        private const val TAG = "GeeUIVoiceTest"
        private const val NO_FACE = "aucun visage"
        /** Between enrollment shots: a slightly different pose each time. */
        const val SHOT_GAP_MS = 300L
        /** Below this, at 640 px wide, SFace embeddings are too blurry to trust. */
        const val MIN_FACE_PX = 40f
    }
}
