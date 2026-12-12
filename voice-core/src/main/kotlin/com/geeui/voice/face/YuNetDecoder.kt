package com.geeui.voice.face

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One face found by YuNet, in the pixel coordinates of the model input (e.g. 320x320). */
data class FaceBox(
    val score: Float,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /** Five points: right eye, left eye, nose tip, right mouth corner, left mouth corner (x0, y0, … x4, y4). */
    val landmarks: FloatArray,
) {
    val area: Float get() = w * h

    /** Same face, moved back to the original image: `orig = (model - pad) / scale`. */
    fun unLetterbox(scale: Float, padX: Float, padY: Float): FaceBox = FaceBox(
        score,
        (x - padX) / scale,
        (y - padY) / scale,
        w / scale,
        h / scale,
        FloatArray(landmarks.size) { i -> (landmarks[i] - if (i % 2 == 0) padX else padY) / scale },
    )
}

/**
 * Turns the 12 raw outputs of YuNet (face_detection_yunet_2023mar, OpenCV Zoo, MIT) into boxes.
 *
 * Output order, as exported by rknn-toolkit 1.4.0 and checked against the ONNX on the robot:
 * cls_8, cls_16, cls_32, obj_8, obj_16, obj_32, bbox_8, bbox_16, bbox_32, kps_8, kps_16, kps_32.
 * Anchor-free: one prior per cell, score = sqrt(cls * obj), box centre = (cell + offset) * stride,
 * size = exp(log size) * stride, landmarks = (cell + offset) * stride.
 */
class YuNetDecoder(
    private val inputW: Int = 320,
    private val inputH: Int = 320,
    private val scoreThreshold: Float = 0.6f,
    private val nmsThreshold: Float = 0.3f,
    private val topK: Int = 20,
) {
    private val strides = intArrayOf(8, 16, 32)

    fun decode(outputs: List<FloatArray>): List<FaceBox> {
        require(outputs.size == 12) { "YuNet needs 12 outputs, got ${outputs.size}" }
        val found = ArrayList<FaceBox>()
        for ((s, stride) in strides.withIndex()) {
            val cols = inputW / stride
            val rows = inputH / stride
            val cls = outputs[s]
            val obj = outputs[3 + s]
            val bbox = outputs[6 + s]
            val kps = outputs[9 + s]
            val cells = rows * cols
            require(cls.size >= cells && obj.size >= cells && bbox.size >= cells * 4 && kps.size >= cells * 10) {
                "YuNet output $s too small for ${inputW}x$inputH"
            }
            for (i in 0 until cells) {
                val score = sqrt(clamp01(cls[i]) * clamp01(obj[i]))
                if (score < scoreThreshold) continue
                val r = i / cols
                val c = i % cols
                val cx = (c + bbox[i * 4]) * stride
                val cy = (r + bbox[i * 4 + 1]) * stride
                val w = exp(bbox[i * 4 + 2]) * stride
                val h = exp(bbox[i * 4 + 3]) * stride
                val lm = FloatArray(10) { k ->
                    if (k % 2 == 0) (c + kps[i * 10 + k]) * stride else (r + kps[i * 10 + k]) * stride
                }
                found.add(FaceBox(score, cx - w / 2, cy - h / 2, w, h, lm))
            }
        }
        return nms(found)
    }

    private fun nms(boxes: List<FaceBox>): List<FaceBox> {
        val sorted = boxes.sortedByDescending { it.score }
        val kept = ArrayList<FaceBox>()
        for (b in sorted) {
            if (kept.size >= topK) break
            if (kept.none { iou(it, b) > nmsThreshold }) kept.add(b)
        }
        return kept
    }

    companion object {
        private fun clamp01(v: Float): Float = min(1f, max(0f, v))

        fun iou(a: FaceBox, b: FaceBox): Float {
            val x1 = max(a.x, b.x)
            val y1 = max(a.y, b.y)
            val x2 = min(a.x + a.w, b.x + b.w)
            val y2 = min(a.y + a.h, b.y + b.h)
            val inter = max(0f, x2 - x1) * max(0f, y2 - y1)
            val union = a.area + b.area - inter
            return if (union <= 0f) 0f else inter / union
        }
    }
}

/**
 * Fit a [srcW]x[srcH] image into a square [size] input, keeping the aspect ratio,
 * centred with padding. The face boxes are mapped back with [FaceBox.unLetterbox].
 */
data class Letterbox(val scale: Float, val padX: Float, val padY: Float, val drawW: Int, val drawH: Int) {
    companion object {
        fun of(srcW: Int, srcH: Int, size: Int = 320): Letterbox {
            require(srcW > 0 && srcH > 0) { "empty image" }
            val scale = min(size.toFloat() / srcW, size.toFloat() / srcH)
            val w = (srcW * scale).toInt().coerceIn(1, size)
            val h = (srcH * scale).toInt().coerceIn(1, size)
            return Letterbox(scale, (size - w) / 2f, (size - h) / 2f, w, h)
        }
    }
}
