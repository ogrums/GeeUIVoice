/** Liste des émotions que le robot comprend (visage, voix et corps). */
package com.geeui.voiceemo

/** Les émotions que la voix, le visage et le corps comprennent tous. DISGUST correspond à la classe « disgusted » du modèle audio. */
enum class Emotion {
    NEUTRAL, HAPPY, SAD, ANGRY, FEAR, SURPRISE, DISGUST;

    companion object {
        /** Traduit un mot (français ou anglais, par ex. « triste » ou « sad ») en émotion. Tout ce qui n'est pas reconnu devient neutre. */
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

/** Une émotion accompagnée d'un niveau de certitude entre 0 (aucun indice) et 1 (très sûr). */
data class Affect(val emotion: Emotion, val confidence: Float) {
    init {
        require(confidence in 0f..1f) { "confidence out of range: $confidence" }
    }

    companion object {
        /** Aucune émotion détectée : neutre, avec une certitude à zéro. */
        val UNKNOWN = Affect(Emotion.NEUTRAL, 0f)
    }
}
