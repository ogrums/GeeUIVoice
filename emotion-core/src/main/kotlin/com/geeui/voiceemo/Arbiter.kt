/** Picks the emotion to keep when the voice and the text disagree. */
package com.geeui.voiceemo

/** Chooses between the emotion heard in the voice and the one read in the text: the more certain one wins. */
object Arbiter {
    /** How close the two confidence scores must be to count as a tie (then we stay neutral). */
    const val TIE = 0.15f

    /** Combines the voice vote and the text vote. If the two emotions differ and are almost a tie, it returns neutral so a doubtful reading does not change the mood. */
    fun merge(audio: Affect, text: Affect): Affect {
        if (audio.confidence <= 0f) return text
        if (text.confidence <= 0f) return audio
        if (audio.emotion == text.emotion) {
            val c = (audio.confidence + text.confidence) / 2f
            return Affect(audio.emotion, c.coerceIn(0f, 1f))
        }
        val gap = kotlin.math.abs(audio.confidence - text.confidence)
        if (gap < TIE) return Affect(Emotion.NEUTRAL, gap)
        return if (audio.confidence > text.confidence) audio else text
    }
}
