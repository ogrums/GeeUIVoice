package com.geeui.voice.face

/**
 * Similarity transform (rotation + uniform scale + translation) that moves the five YuNet
 * landmarks onto the standard 112x112 template used by SFace (same points as OpenCV
 * FaceRecognizerSF.alignCrop). Least squares, Umeyama without reflection.
 *
 * Returns the 2x3 affine matrix [a, -b, tx, b, a, ty] mapping source pixels to template pixels,
 * ready for android.graphics.Matrix (setValues with the last row 0 0 1).
 */
object FaceAlign {
    val TEMPLATE_112 = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        56.0252f, 71.7366f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f,
    )

    fun similarity(src: FloatArray, dst: FloatArray = TEMPLATE_112): FloatArray {
        require(src.size == dst.size && src.size >= 4 && src.size % 2 == 0) { "need matching point lists" }
        val n = src.size / 2
        var sx = 0.0
        var sy = 0.0
        var dx = 0.0
        var dy = 0.0
        for (i in 0 until n) {
            sx += src[2 * i]
            sy += src[2 * i + 1]
            dx += dst[2 * i]
            dy += dst[2 * i + 1]
        }
        sx /= n; sy /= n; dx /= n; dy /= n
        // Closed form for a 2D similarity: a = Σ(u·u' + v·v') / Σ|u|², b = Σ(u·v' - v·u') / Σ|u|².
        var num1 = 0.0
        var num2 = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val u = src[2 * i] - sx
            val v = src[2 * i + 1] - sy
            val up = dst[2 * i] - dx
            val vp = dst[2 * i + 1] - dy
            num1 += u * up + v * vp
            num2 += u * vp - v * up
            den += u * u + v * v
        }
        require(den > 1e-9) { "landmarks collapsed to one point" }
        val a = num1 / den
        val b = num2 / den
        val tx = dx - (a * sx - b * sy)
        val ty = dy - (b * sx + a * sy)
        return floatArrayOf(a.toFloat(), (-b).toFloat(), tx.toFloat(), b.toFloat(), a.toFloat(), ty.toFloat())
    }

    /** Apply [m] (from [similarity]) to one point. */
    fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        (m[0] * x + m[1] * y + m[2]) to (m[3] * x + m[4] * y + m[5])
}
