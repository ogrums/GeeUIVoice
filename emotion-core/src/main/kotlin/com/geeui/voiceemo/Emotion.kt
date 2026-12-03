/** The emotions the robot understands (face, voice, and body). */
package com.geeui.voiceemo

/** The emotions that voice, face, and body all understand. DISGUST matches the audio model’s “disgusted” label. */
enum class Emotion {
    NEUTRAL, HAPPY, SAD, ANGRY, FEAR, SURPRISE, DISGUST;

    companion object {
        /** Turns a word (French or English, for example “triste” or “sad”) into an emotion. Anything unknown becomes neutral. */
        fun parse(raw: String?): Emotion {
            val key = raw?.trim()?.lowercase().orEmpty()
            return when (key) {
                "happy", "cheerful", "joy" -> HAPPY
                "sad", "sadness" -> SAD
                "angry", "anger" -> ANGRY
                "fear", "afraid", "fearful" -> FEAR
                "surprise", "surprised" -> SURPRISE
                "disgust", "disgusted", "dégout", "degout", "dégoût" -> DISGUST
                else -> NEUTRAL
            }
        }
    }
}

/** An emotion plus a confidence score from 0 (no clue) to 1 (very sure). */
data class Affect(val emotion: Emotion, val confidence: Float) {
    init {
        require(confidence in 0f..1f) { "confidence out of range: $confidence" }
    }

    companion object {
        /** No emotion detected: neutral, with confidence at zero. */
        val UNKNOWN = Affect(Emotion.NEUTRAL, 0f)
    }
}
