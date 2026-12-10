package com.geeui.voice.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.geeui.voice.RobotCamera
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
    private val camera: RobotCamera = RobotCamera(context, maxWidth = 640, warmupFrames = 4, timeoutMs = 3_000),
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
        worker.execute { loadGallery() }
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
    fun enroll(name: String, shots: Int = 3): String = worker.submit<String> {
        val clean = FaceStore.clean(name)
        if (clean.isEmpty()) return@submit "nom vide"
        var added = 0
        var last = ""
        repeat(shots) {
            val (emb, err) = embedLargest()
            if (emb != null) {
                store.enroll(clean, emb)
                added++
            } else {
                last = err
            }
        }
        if (added > 0) saveGallery()
        if (added == 0) "aucun visage enregistré ($last)" else "$clean : $added échantillon(s), ${store.count(clean)} au total"
    }.get(30, TimeUnit.SECONDS)

    fun forget(name: String): Boolean = worker.submit<Boolean> {
        val gone = store.forget(name)
        if (gone) saveGallery()
        gone
    }.get(5, TimeUnit.SECONDS)

    fun recognizeOnce(): FaceResult {
        val start = now()
        val (emb, err, faces) = embedLargestWithCount()
        val ms = now() - start
        if (emb == null) return FaceResult(null, 0f, faces, ms, if (faces == 0 && err == NO_FACE) "" else err)
        val match = store.match(emb)
        return FaceResult(match.name, match.score, faces, ms)
    }

    private fun embedLargest(): Pair<FloatArray?, String> {
        val (emb, err, _) = embedLargestWithCount()
        return emb to err
    }

    private fun embedLargestWithCount(): Triple<FloatArray?, String, Int> {
        val eng = engineOrNull() ?: return Triple(null, loadError, 0)
        val jpeg = camera.snapshot() ?: return Triple(null, "caméra : ${camera.lastError}", 0)
        val bitmap: Bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return Triple(null, "photo illisible", 0)
        try {
            val faces = eng.detect(bitmap).filter { it.w >= MIN_FACE_PX && it.h >= MIN_FACE_PX }
            val face = faces.maxByOrNull { it.area } ?: return Triple(null, NO_FACE, 0)
            return Triple(eng.embed(bitmap, face), "", faces.size)
        } finally {
            bitmap.recycle()
        }
    }

    @Volatile private var loadError = ""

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
        worker.shutdownNow()
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
        engine?.close()
        engine = null
    }

    companion object {
        private const val NO_FACE = "aucun visage"
        /** Below this, at 640 px wide, SFace embeddings are too blurry to trust. */
        const val MIN_FACE_PX = 40f
    }
}
