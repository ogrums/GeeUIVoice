/** Accepted phrases for the “Hey Dobby” wake word, and the required confidence. */
package com.geeui.voice.session

/** Phrases the local recognizer is allowed to hear for “Hey Dobby”, tuned on recordings of the Phonon voice. “dobi” is not in the dictionary. A bare “dobby” is accepted only if it is very sure, to limit false wakes. */
object DobbyPhrase {
    /** Closed list of phrases sent to the recognizer (including a wildcard for the unknown). */
    const val GRAMMAR =
        """["hey dobby", "hé dobby", "et dobby", "salut dobby", "dobby", "[unk]"]"""

    /** The accepted wake phrases. */
    val PHRASES: Set<String> = setOf(
        "hey dobby",
        "hé dobby",
        "et dobby",
        "salut dobby",
        "dobby",
    )

    /** Minimum confidence on the word “dobby” in a two-word phrase. */
    const val MIN_DOBBY_CONF = 0.55f

    /** Higher threshold for a bare “dobby”, which is shorter and easier to invent. */
    const val MIN_BARE_CONF = 0.85f

    /** Decision: accepted or not, the normalized phrase, and the reason (unknown, not a phrase, not sure enough, accepted). */
    data class Verdict(val accepted: Boolean, val phrase: String, val reason: String)

    /** Cleans the text (lowercase, accents, punctuation) so it can be compared to the planned phrases. */
    fun normalize(raw: String): String =
        raw.lowercase()
            .replace('\u00c9', 'é')
            .replace('\u00e9', 'é')
            .replace(Regex("[^a-zàâçéèêëîïôùûüÿñæœ\\[\\] ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Says whether this recognition is a real wake. You can provide the confidence of the word “dobby”, or otherwise a global confidence. */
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
