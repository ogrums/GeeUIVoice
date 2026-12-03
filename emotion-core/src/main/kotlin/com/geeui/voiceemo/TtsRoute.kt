/** Choisit quelle voix utiliser pour lire une réponse (voix expressive ou voix standard). */
package com.geeui.voiceemo

enum class TtsEngine { KOKORO, COSYVOICE }

/** Choisit le moteur de voix. CosyVoice (plus expressif) n'est utilisé que si le sidecar a répondu récemment et que l'émotion n'est pas neutre. Sinon on prend Kokoro. Un texte trop long est coupé avant d'être envoyé. */
object TtsRoute {
    /** Longueur maximale d'un texte envoyé à CosyVoice (180 caractères). */
    const val MAX_CHARS = 180
    /** Délai (15 s) au-delà duquel on considère que le sidecar n'est plus joignable. */
    const val HEALTH_MS = 15_000L

    /** Décide entre CosyVoice et Kokoro selon l'émotion, le texte et la fraîcheur du sidecar. */
    fun choose(
        text: String,
        emotion: Emotion,
        sidecarOkAt: Long,
        now: Long,
    ): TtsEngine {
        val healthy = sidecarOkAt > 0L && now - sidecarOkAt <= HEALTH_MS
        if (!healthy || emotion == Emotion.NEUTRAL || text.isBlank()) return TtsEngine.KOKORO
        return TtsEngine.COSYVOICE
    }

    /** Raccourcit un texte trop long, de préférence à la fin d'une phrase, car le sidecar refuse au-delà de MAX_CHARS. */
    fun clip(text: String): String {
        val clean = text.trim()
        if (clean.length <= MAX_CHARS) return clean
        val window = clean.substring(0, MAX_CHARS)
        val cut = window.lastIndexOfAny(charArrayOf('.', '!', '?', '…'))
        return if (cut >= 40) window.substring(0, cut + 1).trim() else window.trim()
    }
}
