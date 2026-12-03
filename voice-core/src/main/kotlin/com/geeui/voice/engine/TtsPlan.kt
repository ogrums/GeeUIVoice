/** Choice of voice for a line (standard or more expressive) and sending it to the matching server. */
package com.geeui.voice.engine

import com.geeui.voiceemo.TtsEngine
import com.geeui.voiceemo.TtsRoute

/** Plan filled in just before speaking, and read by the player: which engine, which emotion, which voice colouring. */
class TtsPlan {
    /** Engine planned for this line (Kokoro by default, or CosyVoice). */
    var engine: TtsEngine = TtsEngine.KOKORO
    /** Emotion announced to the expressive voice (neutral, happy, and so on). */
    var emotion: String = "neutral"
    /** Voice colouring (speed, pitch, volume) planned for this line. */
    var prosody: com.geeui.voiceemo.Prosody = com.geeui.voiceemo.Prosody.NEUTRAL
}

/** Speaks with CosyVoice when the plan asks for it. If the sound is empty or it fails, it switches to Kokoro so a missing sidecar does not cut the line. */
class PlannedTts(
    private val plan: TtsPlan,
    private val kokoro: ClipTts,
    private val cosy: ClipTts,
) : ClipTts {
    private var used: ClipTts = kokoro
    private var audible: (() -> Unit)? = null

    override val lastAudio: ByteArray
        get() = used.lastAudio

    override val speedApplied: Boolean
        get() = used.speedApplied

    override fun whenAudible(action: (() -> Unit)?) {
        audible = action
    }

    override fun speak(text: String, language: String) {
        if (plan.engine == TtsEngine.COSYVOICE) {
            try {
                cosy.speak(text, language)
                if (cosy.lastAudio.isNotEmpty()) {
                    used = cosy
                    heard()
                    return
                }
            } catch (_: Exception) {
            }
        }
        used = kokoro
        kokoro.speak(text, language)
        heard()
    }

    /** Told the listener that the sound was really starting, only once. */
    private fun heard() {
        val action = audible
        audible = null
        action?.invoke()
    }

    override fun stop() {
        cosy.stop()
        kokoro.stop()
    }
}

/** Sends the text to the expressive-voice server. The network call is injected so tests stay offline. */
class CosyTts(
    private val plan: TtsPlan,
    private val post: (text: String, emotion: String) -> ByteArray,
) : ClipTts {
    override var lastAudio: ByteArray = ByteArray(0)
        private set

    override fun speak(text: String, language: String) {
        lastAudio = post(TtsRoute.clip(text), plan.emotion)
    }

    override fun stop() {
        lastAudio = ByteArray(0)
    }

    companion object {
        /** Name of the CosyVoice model in use. */
        const val MODEL = "Fun-CosyVoice3-0.5B-2512"

        /** Prepares the message sent to the server (text, emotion, wav file). */
        fun body(text: String, emotion: String, model: String = MODEL): String =
            """{"model":${json(model)},"input":${json(text)},"voice":${json(emotion.ifBlank { "neutral" })},"response_format":"wav"}"""

        /** Puts a text in quotes, escaping special characters, so it can be sent as JSON. */
        internal fun json(value: String): String {
            val out = StringBuilder(value.length + 2)
            out.append('"')
            for (c in value) {
                when (c) {
                    '\\' -> out.append("\\\\")
                    '"' -> out.append("\\\"")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> out.append(c)
                }
            }
            out.append('"')
            return out.toString()
        }
    }
}
