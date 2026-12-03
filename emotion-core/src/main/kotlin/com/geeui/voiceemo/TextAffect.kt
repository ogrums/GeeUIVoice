/** Guesses an emotion from keywords in what the user said. */
package com.geeui.voiceemo

/** Looks in the transcribed sentence for words such as “content” or “triste”. One clear word is enough: confidence is high enough that it may change the face. No second model is used. */
object TextAffect {
    private val groups = listOf(
        Emotion.ANGRY to listOf("colère", "colere", "furieux", "furieuse", "angry", "rage"),
        Emotion.SAD to listOf("triste", "tristesse", "sad", "pleure"),
        Emotion.FEAR to listOf("peur", "afraid", "fear", "effrayé", "effraye"),
        Emotion.SURPRISE to listOf("surprise", "surpris", "incroyable", "wow"),
        Emotion.HAPPY to listOf("content", "heureux", "heureuse", "happy", "joie", "super"),
        Emotion.DISGUST to listOf("dégoût", "degout", "dégoûtant", "degoutant", "beurk", "disgust", "disgusting"),
    )

    /** Walks the text and returns the first emotion whose word is present, or “unknown” if there is none. */
    fun of(text: String): Affect {
        val lower = text.lowercase()
        for ((emotion, words) in groups) {
            if (words.any { lower.contains(it) }) return Affect(emotion, 0.8f)
        }
        return Affect.UNKNOWN
    }
}
