/** Chooses which voice to use to speak a reply (expressive voice or standard voice). */
package com.geeui.voiceemo

enum class TtsEngine { KOKORO, COSYVOICE }

/** Chooses the voice engine. CosyVoice (more expressive) is used only if the sidecar answered recently and the emotion is not neutral. Otherwise Kokoro is used. A text that is too long is cut before it is sent. */
object TtsRoute {
    /** Maximum length of a text sent to CosyVoice (180 characters). */
    const val MAX_CHARS = 180
    /** Delay (15 s) after which the sidecar is treated as unreachable. */
    const val HEALTH_MS = 15_000L

    /** Chooses between CosyVoice and Kokoro from the emotion, the text, and how recently the sidecar answered. */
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

    /** Shortens a text that is too long, preferably at the end of a sentence, because the sidecar refuses anything beyond MAX_CHARS. */
    fun clip(text: String): String {
        val clean = text.trim()
        if (clean.length <= MAX_CHARS) return clean
        val window = clean.substring(0, MAX_CHARS)
        val cut = window.lastIndexOfAny(charArrayOf('.', '!', '?', '…'))
        return if (cut >= 40) window.substring(0, cut + 1).trim() else window.trim()
    }
}
