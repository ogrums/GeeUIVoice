/** Phrases acceptées pour le mot de réveil « Hey Dobby », et le niveau de certitude exigé. */
package com.geeui.voice.session

/** Phrases que le reconnaisseur local a le droit d'entendre pour « Hey Dobby », réglées sur des enregistrements de la voix Phonon. « dobi » n'est pas dans le dictionnaire. Un simple « dobby » n'est accepté que s'il est très sûr, pour limiter les faux réveils. */
object DobbyPhrase {
    /** Liste fermée de phrases envoyée au reconnaisseur (y compris un joker pour l'inconnu). */
    const val GRAMMAR =
        """["hey dobby", "hé dobby", "et dobby", "salut dobby", "dobby", "[unk]"]"""

    /** Les phrases de réveil acceptées. */
    val PHRASES: Set<String> = setOf(
        "hey dobby",
        "hé dobby",
        "et dobby",
        "salut dobby",
        "dobby",
    )

    /** Certitude minimale sur le mot « dobby » dans une phrase à deux mots. */
    const val MIN_DOBBY_CONF = 0.55f

    /** Seuil plus haut pour un « dobby » tout seul, plus court et plus facile à inventer. */
    const val MIN_BARE_CONF = 0.85f

    /** Décision : accepté ou non, la phrase normalisée, et la raison (inconnu, pas une phrase, trop peu sûr, accepté). */
    data class Verdict(val accepted: Boolean, val phrase: String, val reason: String)

    /** Nettoie le texte (minuscules, accents, ponctuation) pour le comparer aux phrases prévues. */
    fun normalize(raw: String): String =
        raw.lowercase()
            .replace('\u00c9', 'é')
            .replace('\u00e9', 'é')
            .replace(Regex("[^a-zàâçéèêëîïôùûüÿñæœ\\[\\] ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Dit si cette reconnaissance est un vrai réveil. On peut fournir la certitude du mot « dobby », ou à défaut une certitude globale. */
    fun consider(
        text: String,
        dobbyConf: Float? = null,
        minWordConf: Float? = null,
    ): Verdict {
        val phrase = normalize(text)
        if (phrase.isEmpty() || phrase == "[unk]") {
            return Verdict(false, phrase, "unk")
        }
        if (phrase !in PHRASES) {
            return Verdict(false, phrase, "not-phrase")
        }
        val conf = dobbyConf ?: minWordConf
        val need = if (phrase == "dobby") MIN_BARE_CONF else MIN_DOBBY_CONF
        if (conf != null && conf < need) {
            return Verdict(false, phrase, "low-conf")
        }
        return Verdict(true, phrase, "accepted")
    }
}
