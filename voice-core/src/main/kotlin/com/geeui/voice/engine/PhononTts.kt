/** Phonon voice (Gradium server) and automatic switch to another voice if it fails. */
package com.geeui.voice.engine

/** Speaks the text with the Phonon voice, through a small server in the usual format. This server does not accept a speed change: the robot player handles that. The network call is injected so tests can run offline. */
class PhononTts(
    private val voice: String = VOICE,
    private val post: (body: String) -> ByteArray,
) : ClipTts {
    override var lastAudio: ByteArray = ByteArray(0)
        private set

    override fun speak(text: String, language: String) {
        lastAudio = post(body(text, voice))
    }

    override fun stop() {
        lastAudio = ByteArray(0)
    }

    companion object {
        /** Default Phonon voice (Hélène). */
        const val VOICE = "Hélène"

        /** Prepares the message sent to the server (text, voice, mp3 file — a streaming wav has no duration in its header). */
        fun body(text: String, voice: String = VOICE): String =
            """{"model":"tts-1","input":${CosyTts.json(text)},"voice":${CosyTts.json(voice.ifBlank { "default" })},"response_format":"mp3"}"""
    }
}

/** Tries one voice first, and switches to the other if the sound is empty or it fails, so a stopped server does not cut the line. */
class FallbackTts(
    private val primary: ClipTts,
    private val fallback: ClipTts,
) : ClipTts {
    private var used: ClipTts = fallback

    override val lastAudio: ByteArray
        get() = used.lastAudio

    override val speedApplied: Boolean
        get() = used.speedApplied

    override fun speak(text: String, language: String) {
        try {
            primary.speak(text, language)
            if (primary.lastAudio.isNotEmpty() && primary.lastAudio[0] != '{'.code.toByte()) {
                used = primary
                return
            }
        } catch (_: Exception) {
        }
        used = fallback
        fallback.speak(text, language)
    }

    override fun stop() {
        primary.stop()
        fallback.stop()
    }
}
