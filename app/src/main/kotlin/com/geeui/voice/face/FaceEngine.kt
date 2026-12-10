package com.geeui.voice.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import java.io.Closeable

/**
 * YuNet 320 int8 (detection) + SFace int8 (128-float embedding) on the NPU.
 * Bench on the robot (runtime 1.4.0): YuNet 320 ≈ 28 ms with output conversion, SFace ≈ 7 ms,
 * box within 1 px of the ONNX, SFace cosine 0.994 with the ONNX.
 * Works on Bitmaps in memory only; nothing is written to disk.
 */
class FaceEngine private constructor(
    private val detector: RknnModel,
    private val recognizer: RknnModel,
) : Closeable {
    private val decoder = YuNetDecoder(DET_SIZE, DET_SIZE)
    private val probe = YuNetDecoder(DET_SIZE, DET_SIZE, scoreThreshold = 0.15f)

    /** Best raw face score of the last [detect], even below the keep threshold (diagnostics only). */
    @Volatile var lastBestScore: Float = 0f
        private set
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    val version: String get() = detector.version

    /** Faces in [image] coordinates, best score first. */
    fun detect(image: Bitmap): List<FaceBox> {
        val lb = Letterbox.of(image.width, image.height, DET_SIZE)
        val input = Bitmap.createBitmap(DET_SIZE, DET_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(input)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(image, null, RectF(lb.padX, lb.padY, lb.padX + lb.drawW, lb.padY + lb.drawH), paint)
            val outputs = detector.run(bgr(input))
            lastBestScore = probe.decode(outputs).maxOfOrNull { it.score } ?: 0f
            return decoder.decode(outputs).map { it.unLetterbox(lb.scale, lb.padX, lb.padY) }
        } finally {
            input.recycle()
        }
    }

    /** Aligned 112x112 crop of [face] → normalized SFace embedding. */
    fun embed(image: Bitmap, face: FaceBox): FloatArray {
        val m = FaceAlign.similarity(face.landmarks)
        val matrix = Matrix().apply { setValues(floatArrayOf(m[0], m[1], m[2], m[3], m[4], m[5], 0f, 0f, 1f)) }
        val crop = Bitmap.createBitmap(REC_SIZE, REC_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(crop)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(image, matrix, paint)
            val out = recognizer.run(bgr(crop))
            return FaceMath.normalized(out[0])
        } finally {
            crop.recycle()
        }
    }

    override fun close() {
        detector.close()
        recognizer.close()
    }

    companion object {
        const val DET_SIZE = 320
        const val REC_SIZE = 112
        const val DET_ASSET = "face/yunet320_int8.rknn"
        const val REC_ASSET = "face/sface_int8.rknn"

        fun load(context: Context): FaceEngine {
            val det = RknnModel.fromAsset(context, DET_ASSET)
            val rec = try {
                RknnModel.fromAsset(context, REC_ASSET)
            } catch (e: Exception) {
                det.close()
                throw e
            }
            return FaceEngine(det, rec)
        }

        /** ARGB bitmap → uint8 NHWC BGR, the order the models were converted with. */
        fun bgr(bitmap: Bitmap): ByteArray {
            val w = bitmap.width
            val h = bitmap.height
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            val out = ByteArray(w * h * 3)
            for (i in px.indices) {
                val c = px[i]
                out[3 * i] = (c and 0xFF).toByte()
                out[3 * i + 1] = ((c shr 8) and 0xFF).toByte()
                out[3 * i + 2] = ((c shr 16) and 0xFF).toByte()
            }
            return out
        }
    }
}
