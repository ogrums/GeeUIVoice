/** For a reply, decides which emotion should drive the face and the voice. */
package com.geeui.voiceemo

/** Picks the emotion for a reply. If the voice is sure enough (threshold 0.70), it wins and the text tag is ignored. A non-neutral emotion is then held for a few seconds so the face does not change too often. */
class EmotionFusion(
    private val clock: () -> Long = { System.currentTimeMillis() },
    val audioThreshold: Double = AUDIO_THRESHOLD,
    private val cooldownMs: Long = COOLDOWN_MS,
) {
    private var lastReactionAt = 0L

    /** Computes this turn’s emotion from the voice and, if needed, the text tag. May return neutral during the short wait after a reaction. */
    fun fuse(
        audioEmotion: Emotion,
        audioConfidence: Double,
        textEmotion: Emotion,
        textTagPresent: Boolean,
    ): Result {
        val audioConf = audioConfidence.coerceIn(0.0, 1.0)
        val result = when {
            audioEmotion != Emotion.NEUTRAL && audioConf >= audioThreshold ->
                Result(audioEmotion, audioConf)
            textTagPresent && textEmotion != Emotion.NEUTRAL ->
                Result(textEmotion, TEXT_SCORE)
            else ->
                Result(Emotion.NEUTRAL, audioConf)
        }
        if (result.emotion == Emotion.NEUTRAL) return result
        val now = clock()
        if (lastReactionAt != 0L && now - lastReactionAt < cooldownMs) {
            return Result(Emotion.NEUTRAL, result.score)
        }
        lastReactionAt = now
        return result
    }

    /** Result: the chosen emotion and a confidence score. */
    data class Result(val emotion: Emotion, val score: Double)

    companion object {
        /** Voice confidence above which the written tag from the model is ignored. */
        const val AUDIO_THRESHOLD = 0.70
        /** Score given to a text tag when we use it (no voice, or the voice is too uncertain). */
        const val TEXT_SCORE = 0.70
        /** How long the face is held after an emotion (4 seconds) before it can change again. */
        const val COOLDOWN_MS = 4_000L

        /** Older name for AUDIO_THRESHOLD, kept for code that still uses it. */
        const val THRESHOLD = AUDIO_THRESHOLD
    }
}
