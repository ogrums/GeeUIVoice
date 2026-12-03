/** Mesure le délai entre la demande de parole et le moment où le son devient audible. */
package com.geeui.voice.engine

/** Entoure une voix pour noter quand on a demandé de parler et quand le son a vraiment commencé. Si le lecteur n'a pas signalé ce moment (tests, fichier vide), on le prend à la fin de l'appel. */
class TimingTts(
    private val inner: TextToSpeech,
    private val now: () -> Long = { System.currentTimeMillis() },
) : TextToSpeech {
    /** Moment où la lecture a été demandée. */
    var speakAt: Long? = null
        private set
    /** Moment où le son a commencé à s'entendre. */
    var firstAudibleAt: Long? = null
        private set

    /** Efface les horodatages, avant un nouveau tour. */
    fun reset() {
        speakAt = null
        firstAudibleAt = null
    }

    /** Délai en millisecondes entre la demande et le premier instant audible. */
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
