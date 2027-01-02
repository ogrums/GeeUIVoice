/** Live loop: the microphone arrives in small chunks, a sentence comes out, then the reply. */
package com.geeui.voice.session

import com.geeui.voice.audio.EnergyVad
import com.geeui.voice.audio.VadEvent
import com.geeui.voice.audio.pcm16ToWav
import com.geeui.voice.engine.SpeechToText
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.engine.isErrorText

/** Live loop. Microphone chunks arrive, a sentence comes out. While the robot is speaking, and for a short moment after, the chunks are ignored so it does not transcribe its own reply. */
class LiveTurn(
    private val vad: EnergyVad,
    private val stt: SpeechToText,
    private val tts: TextToSpeech,
    private val session: VoiceSession,
    private val sampleRate: Int = 16_000,
    /** Called with the transcribed text, before looking up the reply. */
    var onUserText: (String) -> Unit = {},
    /** Called with the reply once it is ready. */
    var onAnswer: (String) -> Unit = {},
    /** Called when the user starts speaking. */
    var onListen: () -> Unit = {},
    /** Called at the end of the sentence, during transcription and chat. */
    var onThink: () -> Unit = {},
    /** Called when we return to rest (nothing useful to transcribe, for example). */
    var onIdle: () -> Unit = {},
    /** False while the speaker is playing, and for a short moment after, to ignore the echo. */
    var allowBargeIn: () -> Boolean = { true },
) {
    /** True while a sentence is being listened to. */
    var listening: Boolean = false
        private set

    /** Where to run transcription and chat (usually another thread, so the microphone is not blocked). */
    var worker: (() -> Unit) -> Unit = { it() }

    /** Receives a microphone chunk. Detects the start and end of a sentence, cuts the robot’s speech if it is interrupted, then starts transcription and the reply. */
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
                    // Any unexpected failure in a turn must not leave the face stuck on "thinking" nor kill the service.
                    try {
                        val text = stt.transcribe(pcm16ToWav(pcm, sampleRate), sampleRate).trim()
                        if (text.isEmpty() || isErrorText(text)) {
                            onIdle()
                            return@worker
                        }
                        onUserText(text)
                        val answer = session.onUserText(text)
                        if (answer.isNotEmpty()) onAnswer(answer)
                    } catch (t: Throwable) {
                        System.err.println("LiveTurn: turn failed: " + t)
                        onIdle()
                    }
                }
            }
        }
    }
}
