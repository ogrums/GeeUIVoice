/** Choix de la voix pour une réplique (voix standard ou plus expressive) et envoi au serveur correspondant. */
package com.geeui.voice.engine

import com.geeui.voiceemo.TtsEngine
import com.geeui.voiceemo.TtsRoute

/** Consigne remplie juste avant de parler, et lue par le lecteur : quel moteur, quelle émotion, quel accent de voix. */
class TtsPlan {
    /** Moteur prévu pour cette réplique (Kokoro par défaut, ou CosyVoice). */
    var engine: TtsEngine = TtsEngine.KOKORO
    /** Émotion annoncée à la voix expressive (neutral, happy…). */
    var emotion: String = "neutral"
    /** Accent de voix (vitesse, hauteur, volume) prévu pour cette réplique. */
    var prosody: com.geeui.voiceemo.Prosody = com.geeui.voiceemo.Prosody.NEUTRAL
}

/** Lit avec CosyVoice quand le plan le demande. Si le son est vide ou en cas d'échec, on bascule sur Kokoro pour qu'un sidecar absent ne coupe pas la réplique. */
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

    /** Prévenait l'écouteur que le son commence vraiment, une seule fois. */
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

/** Envoie le texte au serveur de voix expressive. L'appel réseau est injecté pour que les tests restent hors ligne. */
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
        /** Nom du modèle CosyVoice utilisé. */
        const val MODEL = "Fun-CosyVoice3-0.5B-2512"

        /** Prépare le message envoyé au serveur (texte, émotion, fichier wav). */
        fun body(text: String, emotion: String, model: String = MODEL): String =
            """{"model":${json(model)},"input":${json(text)},"voice":${json(emotion.ifBlank { "neutral" })},"response_format":"wav"}"""

        /** Met un texte entre guillemets en échappant les caractères spéciaux, pour l'envoyer en JSON. */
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
