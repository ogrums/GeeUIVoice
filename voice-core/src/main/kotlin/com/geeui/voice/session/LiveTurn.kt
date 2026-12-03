/** Boucle en temps réel : le micro arrive par petits morceaux, une phrase en sort, puis la réponse. */
package com.geeui.voice.session

import com.geeui.voice.audio.EnergyVad
import com.geeui.voice.audio.VadEvent
import com.geeui.voice.audio.pcm16ToWav
import com.geeui.voice.engine.SpeechToText
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.engine.isErrorText

/** Boucle en temps réel. Les morceaux de micro arrivent, une phrase en sort. Pendant que le robot parle, et un court instant après, les morceaux sont ignorés pour qu'il ne transcrive pas sa propre réponse. */
class LiveTurn(
    private val vad: EnergyVad,
    private val stt: SpeechToText,
    private val tts: TextToSpeech,
    private val session: VoiceSession,
    private val sampleRate: Int = 16_000,
    /** Appelé avec le texte transcrit, avant de chercher la réponse. */
    var onUserText: (String) -> Unit = {},
    /** Appelé avec la réponse une fois qu'elle est prête. */
    var onAnswer: (String) -> Unit = {},
    /** Appelé quand l'utilisateur commence à parler. */
    var onListen: () -> Unit = {},
    /** Appelé à la fin de la phrase, pendant la transcription et la discussion. */
    var onThink: () -> Unit = {},
    /** Appelé quand on revient au repos (rien d'utile à transcrire, par exemple). */
    var onIdle: () -> Unit = {},
    /** Faux pendant que le haut-parleur joue, et un court instant après, pour ignorer l'écho. */
    var allowBargeIn: () -> Boolean = { true },
) {
    /** Vrai tant qu'une phrase est en cours d'écoute. */
    var listening: Boolean = false
        private set

    /** Où exécuter la transcription et la discussion (en général un autre fil, pour ne pas bloquer le micro). */
    var worker: (() -> Unit) -> Unit = { it() }

    /** Reçoit un morceau de micro. Détecte le début et la fin de phrase, coupe la parole du robot si on l'interrompt, puis lance la transcription et la réponse. */
    fun onFrame(frame: ShortArray) {
        if (!allowBargeIn()) {
            vad.reset()
            listening = false
            return
        }
        when (val event = vad.push(frame)) {
            VadEvent.None -> Unit
            VadEvent.SpeechStart -> {
                if (!allowBargeIn()) return
                listening = true
                tts.stop()
                onListen()
            }
            is VadEvent.SpeechEnd -> {
                listening = false
                onThink()
                val pcm = event.pcm
                worker {
                    val text = stt.transcribe(pcm16ToWav(pcm, sampleRate), sampleRate).trim()
                    if (text.isEmpty() || isErrorText(text)) {
                        onIdle()
                        return@worker
                    }
                    onUserText(text)
                    val answer = session.onUserText(text)
                    if (answer.isNotEmpty()) onAnswer(answer)
                }
            }
        }
    }
}
