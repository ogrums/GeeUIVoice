/** Repère le début et la fin d'une phrase dans le micro, pour savoir quand envoyer l'audio à transcrire. */
package com.geeui.voice.audio

/** Découpe la parole sur le robot (le serveur de transcription n'a pas ce rôle). Une phrase commence après quelques instants un peu forts, et se termine après un silence. Les tout premiers sons, souvent trop faibles, sont quand même gardés pour ne pas couper le début d'un mot. */
class EnergyVad(
    val threshold: Int = 600,
    private val startFrames: Int = 3,
    private val hangoverFrames: Int = 25,
    private val minSpeechFrames: Int = 12,
    private val maxSpeechFrames: Int = 400,
    private val preRollFrames: Int = 0,
) {
    private val speech = ArrayList<ShortArray>()
    /** Derniers instants avant que la phrase soit déclarée commencée, pour les recoller au début. */
    private val recent = ArrayDeque<ShortArray>()
    private var preRoll = 0
    private var loudRun = 0
    private var quietRun = 0
    private var inSpeech = false

    /** Remet le détecteur à zéro, comme si rien n'avait encore été entendu. */
    fun reset() {
        speech.clear()
        recent.clear()
        preRoll = 0
        loudRun = 0
        quietRun = 0
        inSpeech = false
    }

    /** Ajoute un petit morceau de micro (20 ms). Renvoie « phrase commencée », « phrase terminée » (avec l'audio) ou « rien de nouveau ». */
    fun push(frame: ShortArray): VadEvent {
        val loud = rms(frame) >= threshold
        if (!inSpeech) {
            recent.addLast(frame)
            while (recent.size > preRollFrames + startFrames) recent.removeFirst()
            if (!loud) {
                loudRun = 0
                return VadEvent.None
            }
            loudRun++
            if (loudRun < startFrames) return VadEvent.None
            inSpeech = true
            quietRun = 0
            preRoll = recent.size - loudRun
            speech.addAll(recent)
            recent.clear()
            return VadEvent.SpeechStart
        }
        speech.add(frame)
        if (loud) quietRun = 0 else quietRun++
        val tooLong = speech.size - preRoll >= maxSpeechFrames
        if (quietRun < hangoverFrames && !tooLong) return VadEvent.None
        val pcm = concat(speech)
        val longEnough = speech.size - preRoll >= minSpeechFrames
        reset()
        return if (longEnough) VadEvent.SpeechEnd(pcm) else VadEvent.None
    }

    /** Mesure le volume d'un morceau d'audio (valeur d'énergie). */
    private fun rms(frame: ShortArray): Int {
        if (frame.isEmpty()) return 0
        var acc = 0.0
        for (s in frame) acc += s * s.toDouble()
        return kotlin.math.sqrt(acc / frame.size).toInt()
    }

    /** Colle bout à bout tous les morceaux d'une phrase. */
    private fun concat(frames: List<ShortArray>): ShortArray {
        val n = frames.sumOf { it.size }
        val out = ShortArray(n)
        var at = 0
        for (f in frames) {
            f.copyInto(out, at)
            at += f.size
        }
        return out
    }
}

sealed class VadEvent {
    data object None : VadEvent()
    data object SpeechStart : VadEvent()
    data class SpeechEnd(val pcm: ShortArray) : VadEvent()
}
