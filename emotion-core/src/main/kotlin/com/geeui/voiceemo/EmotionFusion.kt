/** Décide, pour une réponse, quelle émotion pilote le visage et la voix. */
package com.geeui.voiceemo

/** Choisit l'émotion d'une réponse. Si la voix est assez sûre (seuil 0,70), elle l'emporte et on ignore la balise du texte. Une émotion non neutre est ensuite bloquée quelques secondes pour éviter que le visage change trop souvent. */
class EmotionFusion(
    private val clock: () -> Long = { System.currentTimeMillis() },
    val audioThreshold: Double = AUDIO_THRESHOLD,
    private val cooldownMs: Long = COOLDOWN_MS,
) {
    private var lastReactionAt = 0L

    /** Calcule l'émotion de ce tour à partir de la voix et, si besoin, de la balise du texte. Peut renvoyer neutre pendant le court délai d'attente après une réaction. */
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

    /** Résultat : l'émotion choisie et un score de certitude. */
    data class Result(val emotion: Emotion, val score: Double)

    companion object {
        /** Niveau de certitude de la voix au-delà duquel on ignore la balise écrite par le modèle. */
        const val AUDIO_THRESHOLD = 0.70
        /** Score attribué à une balise de texte quand on s'en sert (voix absente ou trop incertaine). */
        const val TEXT_SCORE = 0.70
        /** Durée pendant laquelle on ne change plus le visage après une émotion (4 secondes). */
        const val COOLDOWN_MS = 4_000L

        /** Ancien nom de AUDIO_THRESHOLD, conservé pour le code qui l'utilise encore. */
        const val THRESHOLD = AUDIO_THRESHOLD
    }
}
