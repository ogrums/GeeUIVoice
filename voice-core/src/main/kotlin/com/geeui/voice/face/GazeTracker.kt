package com.geeui.voice.face

import kotlin.math.abs

/** Normalized gaze target sent to RuxFace, in [-1, 1] for both axes. */
data class GazePoint(val gx: Float, val gy: Float)

/**
 * Turns YuNet face boxes into smooth, rate-limited gaze targets for RuxFace.
 *
 * Uses the midpoint of the two eye landmarks when available (more stable than the box center),
 * applies a small central deadzone and low-pass smoothing, and enforces a minimum send interval
 * (3-4 Hz max) so broadcasts stay light.
 */
class GazeTracker(
    private val mirrorX: Boolean = true,
    private val deadzone: Float = 0.06f,
    private val alpha: Float = 0.45f,
    private val minDelta: Float = 0.04f,
    private val minPeriodMs: Long = 250L,
) {
    private var smoothX = 0f
    private var smoothY = 0f
    private var hasSmooth = false
    private var lastSentX = 0f
    private var lastSentY = 0f
    private var lastSentAt = -1L

    /** Computes a raw normalized target in [-1, 1] from [box] in an image of size [width]x[height]. */
    fun rawTarget(box: FaceBox, width: Int, height: Int): GazePoint {
        if (width <= 0 || height <= 0) return GazePoint(0f, 0f)
        val cx: Float
        val cy: Float
        if (box.landmarks.size >= 4) {
            cx = (box.landmarks[0] + box.landmarks[2]) * 0.5f
            cy = (box.landmarks[1] + box.landmarks[3]) * 0.5f
        } else {
            cx = box.x + box.w * 0.5f
            cy = box.y + box.h * 0.5f
        }
        var nx = ((cx / width) * 2f - 1f).coerceIn(-1f, 1f)
        if (mirrorX) nx = -nx
        val ny = ((cy / height) * 2f - 1f).coerceIn(-1f, 1f)
        return GazePoint(applyDeadzone(nx), applyDeadzone(ny))
    }

    /**
     * Feeds one detected [box] at [nowMs]. Returns a [GazePoint] when an update should be sent
     * to RuxFace, or null if rate-limited or unchanged since the last send.
     */
    fun update(box: FaceBox, width: Int, height: Int, nowMs: Long): GazePoint? {
        val raw = rawTarget(box, width, height)
        if (!hasSmooth) {
            smoothX = raw.gx
            smoothY = raw.gy
            hasSmooth = true
        } else {
            smoothX += (raw.gx - smoothX) * alpha
            smoothY += (raw.gy - smoothY) * alpha
        }
        val first = lastSentAt < 0L
        if (!first && nowMs - lastSentAt < minPeriodMs) return null
        val moved = abs(smoothX - lastSentX) >= minDelta || abs(smoothY - lastSentY) >= minDelta
        if (!first && !moved && nowMs - lastSentAt < 900L) return null
        lastSentX = smoothX
        lastSentY = smoothY
        lastSentAt = nowMs
        return GazePoint(smoothX, smoothY)
    }

    /** Clears smoothing and rate-limit state when the dialogue window ends. */
    fun reset() {
        smoothX = 0f
        smoothY = 0f
        hasSmooth = false
        lastSentX = 0f
        lastSentY = 0f
        lastSentAt = -1L
    }

    private fun applyDeadzone(v: Float): Float = if (abs(v) < deadzone) 0f else v
}
