/** Choisit l'émotion retenue quand la voix et le texte ne sont pas d'accord. */
package com.geeui.voiceemo

/** Arbitre entre l'émotion entendue dans la voix et celle lue dans le texte : la plus sûre l'emporte. */
object Arbiter {
    /** Écart de certitude en dessous duquel on considère que c'est un match nul (on reste neutre). */
    const val TIE = 0.15f

    /** Combine le vote de la voix et celui du texte. Si les deux émotions diffèrent et sont presque à égalité, on renvoie neutre pour ne pas changer d'humeur sur un doute. */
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
