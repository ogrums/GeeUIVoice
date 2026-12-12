/** Measures the delay between the request to speak and the moment the sound becomes audible. */
package com.geeui.voice.engine

/** Wraps a voice to record when speaking was requested and when the sound really started. If the player did not signal that moment (tests, empty file), it is taken at the end of the call. */
class TimingTts(
    private val inner: TextToSpeech,
    private val now: () -> Long = { System.currentTimeMillis() },
) : TextToSpeech {
    /** The moment playback was requested. */
    var speakAt: Long? = null
        private set
    /** The moment the sound started to be heard. */
    var firstAudibleAt: Long? = null
        private set

    /** Clears the timestamps, before a new turn. */
    fun reset() {
        speakAt = null
        firstAudibleAt = null
    }

    /** Delay in milliseconds between the request and the first audible moment. */
    fun firstAudioMs(): Long? {
        val start = speakAt ?: return null
        val audible = firstAudibleAt ?: return null
        return (audible - start).coerceAtLeast(0)
    }

    override fun whenAudible(action: (() -> Unit)?) {
        inner.whenAudible {
            if (firstAudibleAt == null) firstAudibleAt = now()
            action?.invoke()
        }
    }

    override fun speak(text: String, language: String) {
        speakAt = now()
        inner.speak(text, language)
        if (firstAudibleAt == null) firstAudibleAt = now()
    }

    override fun stop() = inner.stop()
}
