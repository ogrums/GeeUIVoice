package com.geeui.voice.face

/**
 * Camera YUV_420_888 → ARGB pixels, in memory only. Full-range BT.601 (JFIF), what Camera2
 * gives for YUV. Integer maths: about 20 ms for 640×480 on the RK3566, versus a JPEG
 * encode in the HAL plus a decode in the app.
 */
object Yuv {
    fun toArgb(
        width: Int,
        height: Int,
        y: ByteArray,
        yRowStride: Int,
        u: ByteArray,
        v: ByteArray,
        uvRowStride: Int,
        uvPixelStride: Int,
        out: IntArray = IntArray(width * height),
    ): IntArray {
        require(out.size >= width * height) { "out trop petit" }
        for (j in 0 until height) {
            val yRow = j * yRowStride
            val uvRow = (j shr 1) * uvRowStride
            val o = j * width
            for (i in 0 until width) {
                val yy = y[yRow + i].toInt() and 0xFF
                val k = uvRow + (i shr 1) * uvPixelStride
                val cb = (u[k].toInt() and 0xFF) - 128
                val cr = (v[k].toInt() and 0xFF) - 128
                val r = clamp(yy + ((1436 * cr) shr 10))
                val g = clamp(yy - ((352 * cb + 731 * cr) shr 10))
                val b = clamp(yy + ((1815 * cb) shr 10))
                out[o + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    private fun clamp(c: Int) = if (c < 0) 0 else if (c > 255) 255 else c
}
