package com.geeui.voice.face

/**
 * Where the time of one look goes, in ms (-1 = step not reached). [warm] means the camera
 * session was still open from a look a moment ago, so there was no open and no exposure wait.
 */
data class FaceTiming(
    val warm: Boolean = false,
    /** openCamera → onOpened. */
    val openMs: Long = -1,
    /** onOpened → capture session configured. */
    val sessionMs: Long = -1,
    /** Frame asked → first frame received. */
    val firstFrameMs: Long = -1,
    /** Frame asked → kept frame (exposure settled). */
    val frameMs: Long = -1,
    val frames: Int = 0,
    /** YUV → bitmap. */
    val convertMs: Long = -1,
    /** YuNet on the NPU, with letterbox and decode. */
    val detectMs: Long = -1,
    /** Alignment + SFace on the NPU. */
    val embedMs: Long = -1,
    val totalMs: Long = -1,
    /** Frame statistics and best raw detector score, to tell a dark / broken frame from « nobody ». */
    val diag: String = "",
) {
    fun summary(): String {
        val parts = mutableListOf<String>()
        parts += if (warm) "caméra déjà ouverte" else "ouverture ${ms(openMs)}"
        if (!warm && sessionMs >= 0) parts += "session ${ms(sessionMs)}"
        if (firstFrameMs >= 0) parts += "1re image ${ms(firstFrameMs)}"
        if (frameMs >= 0) parts += "image gardée ${ms(frameMs)} ($frames images)"
        if (convertMs >= 0) parts += "conversion ${ms(convertMs)}"
        if (detectMs >= 0) parts += "détection ${ms(detectMs)}"
        if (embedMs >= 0) parts += "empreinte ${ms(embedMs)}"
        if (totalMs >= 0) parts += "total ${ms(totalMs)}"
        if (diag.isNotEmpty()) parts += diag
        return "temps visage : " + parts.joinToString(", ")
    }

    private fun ms(v: Long) = if (v < 0) "?" else "$v ms"
}
