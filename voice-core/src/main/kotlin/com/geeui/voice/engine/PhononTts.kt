/** Voix Phonon (serveur Gradium) et bascule automatique vers une autre voix si elle échoue. */
package com.geeui.voice.engine

/** Lit le texte avec la voix Phonon, via un petit serveur au format habituel. Ce serveur n'accepte pas de changer la vitesse : le lecteur du robot s'en charge. L'appel réseau est injecté pour que les tests puissent tourner hors ligne. */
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
        /** Voix Phonon par défaut (Hélène). */
        const val VOICE = "Hélène"

        /** Prépare le message envoyé au serveur (texte, voix, fichier mp3 — un wav en flux n'a pas de durée dans son en-tête). */
        fun body(text: String, voice: String = VOICE): String =
            """{"model":"tts-1","input":${CosyTts.json(text)},"voice":${CosyTts.json(voice.ifBlank { "default" })},"response_format":"mp3"}"""
    }
}

/** Essaie d'abord une voix, et bascule sur l'autre si le son est vide ou si ça échoue, pour qu'un serveur arrêté ne coupe pas la réplique. */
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
