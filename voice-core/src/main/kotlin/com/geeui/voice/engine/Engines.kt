/** Contrats des pièces interchangeables : mot de réveil, transcription, voix et discussion. Aucune n'appelle un service cloud du fabricant. */
package com.geeui.voice.engine

/** Écoute du mot de réveil. On peut le remplacer par une autre réalisation, ou par une version vide pour les tests. */
interface WakeWord {
    /** Commence à écouter. Appelle onWake lorsque le mot de réveil est entendu. */
    fun start(onWake: () -> Unit)
    /** Arrête l'écoute ou la lecture en cours. */
    fun stop()
}

/** Transforme un enregistrement en texte. */
interface SpeechToText {
    /** Transcrit un son. Quand il vient de la boucle vocale, c'est déjà un petit fichier WAV. */
    fun transcribe(pcm16le: ByteArray, sampleRate: Int): String
}

/** Lit un texte à voix haute. */
interface TextToSpeech {
    /** Dit ce texte dans cette langue. */
    fun speak(text: String, language: String)
    /** Arrête l'écoute ou la lecture en cours. */
    fun stop()

    /** Action à lancer au moment où le son commence vraiment à sortir, pas seulement quand le fichier est reçu. */
    fun whenAudible(action: (() -> Unit)?) {}
}

/** Une voix qui garde aussi le dernier fichier audio, pour que le lecteur Android puisse le jouer. */
interface ClipTts : TextToSpeech {
    /** Dernier son produit, encore disponible pour être joué. */
    val lastAudio: ByteArray

    /** Vrai si le serveur a déjà appliqué la vitesse d'émotion : le lecteur sur le robot ne doit pas la remettre. */
    val speedApplied: Boolean get() = false
}

/** Produit une réponse écrite à une phrase de l'utilisateur. */
interface Chat {
    /** Renvoie la réponse à cette phrase. */
    fun reply(userText: String): String

    /** Joint une photo à la prochaine question seulement (vision à la demande). Ignoré si la discussion ne gère pas les images. */
    fun attachImage(jpeg: ByteArray) {}
}

/** Discussion qui envoie la réponse au fur et à mesure, pour commencer à parler avant la fin du texte. */
interface StreamingChat : Chat {
    /** Demande une réponse et appelle onDelta à chaque morceau de texte reçu. */
    fun stream(userText: String, onDelta: (String) -> Unit)
}

/** Mot de réveil factice, pour les tests : il n'écoute rien. */
class NoWake : WakeWord {
    /** Commence à écouter. Appelle onWake lorsque le mot de réveil est entendu. */
    override fun start(onWake: () -> Unit) = Unit
    /** Arrête l'écoute ou la lecture en cours. */
    override fun stop() = Unit
}

/** Transcription factice, pour les tests : elle renvoie toujours un texte vide. */
class NoStt : SpeechToText {
    /** Transcrit un son. Quand il vient de la boucle vocale, c'est déjà un petit fichier WAV. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String = ""
}

/** Voix factice, pour les tests : elle n'émet aucun son, elle mémorise les textes demandés. */
class EchoTts : TextToSpeech {
    /** Textes qui auraient dû être dits, pour vérifier les tests. */
    val spoken = mutableListOf<String>()
    /** Dit ce texte dans cette langue. */
    override fun speak(text: String, language: String) {
        spoken += "$language:$text"
    }
    /** Arrête l'écoute ou la lecture en cours. */
    override fun stop() = Unit
}

/** Discussion factice : elle répète la phrase de l'utilisateur, sans vrai modèle. */
class FixedChat : Chat {
    /** Renvoie la réponse à cette phrase. */
    override fun reply(userText: String): String =
        "Je n'ai pas encore de modèle. Tu as dit : $userText"
}

/** Choisit la plus grande taille de photo qui ne dépasse pas la largeur maximale (sinon la plus petite) : assez net pour lire une page, assez léger à envoyer. */
fun pickJpegSize(sizes: List<Pair<Int, Int>>, maxWidth: Int): Pair<Int, Int>? =
    sizes.filter { it.first <= maxWidth }.maxByOrNull { it.first * it.second } ?: sizes.minByOrNull { it.first * it.second }
