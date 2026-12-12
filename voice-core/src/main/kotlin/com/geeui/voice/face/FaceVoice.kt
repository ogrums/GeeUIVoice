package com.geeui.voice.face

import java.text.Normalizer

/** What [FaceVoice] needs from the recognizer. Implementations may block for a look (1–3 s). */
interface FaceDesk {
    /** Name recognized at this wake (a few seconds ago), or null. May wait for a look in progress. */
    fun recent(): String?

    /** One fresh look now: name of the face in front of the camera, or null. */
    fun whoIsThere(): String?

    /** Photos of the person in front of the camera added under [name]; 0 = no usable face. */
    fun enroll(name: String): Int

    fun forget(name: String): Boolean
}

/**
 * Face phrases, handled on the robot without the LLM:
 * « retiens mon visage » (name from the phrase, the face or voice recognized, or asked),
 * « oublie mon visage » (only the face in front of the camera), « tu me reconnais ? ».
 * Returns the line to say, or null when the text is not a face phrase.
 */
class FaceVoice(
    private val desk: FaceDesk,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private var askedAt = 0L
    private var misses = 0

    /** True while « comment tu t'appelles ? » waits for the answer: the mic must stay open for it. */
    val asking: Boolean get() = askedAt > 0L && now() - askedAt <= ASK_MS

    /** The question has just been spoken and the mic is open again: the answer window starts now. */
    fun listening() {
        if (askedAt > 0L) askedAt = now()
    }

    /** [speaker]: name given by the sidecar voice recognition for this turn ("" = unknown). */
    fun handle(text: String, speaker: String = "", say: (String) -> Unit = {}): String? {
        if (askedAt > 0L) {
            val fresh = now() - askedAt <= ASK_MS
            // A face phrase of its own (« retiens mon visage, je suis Bob », « tu me reconnais ? »)
            // is handled as such, not taken for a badly heard name.
            if (fresh && intent(text) == null) return answerName(text, say)
            askedAt = 0L
            misses = 0
        }
        return when (intent(text)) {
            Intent.ENROLL -> {
                val name = nameIn(text) ?: nameAfterEnroll(text) ?: desk.recent() ?: cleanName(speaker)
                if (name == null) {
                    askedAt = now()
                    misses = 0
                    ASK_NAME
                } else {
                    enroll(name, say)
                }
            }
            Intent.FORGET -> {
                val who = desk.whoIsThere() ?: desk.recent()
                when {
                    who == null -> NOTHING_TO_FORGET
                    desk.forget(who) -> "C'est fait, $who, j'ai oublié ton visage."
                    else -> NOTHING_TO_FORGET
                }
            }
            Intent.WHO -> {
                val who = desk.recent() ?: desk.whoIsThere()
                if (who != null) "Oui, tu es $who." else UNKNOWN_FACE
            }
            null -> null
        }
    }

    private fun answerName(text: String, say: (String) -> Unit): String {
        if (CANCEL.containsMatchIn(norm(text))) {
            askedAt = 0L
            misses = 0
            return CANCELLED
        }
        val name = nameIn(text) ?: bareName(text)
        if (name == null) {
            // One more try (the mic reopens), then give up: no endless questions.
            if (++misses < MAX_TRIES) {
                askedAt = now()
                return ASK_AGAIN
            }
            askedAt = 0L
            misses = 0
            return NO_NAME
        }
        askedAt = 0L
        misses = 0
        return enroll(name, say)
    }

    private fun enroll(name: String, say: (String) -> Unit): String {
        say("Regarde-moi sans bouger, $name.")
        val added = try {
            desk.enroll(name)
        } catch (_: Exception) {
            0
        }
        return if (added > 0) "C'est noté, $name. Je te reconnaîtrai." else NO_FACE
    }

    enum class Intent { ENROLL, FORGET, WHO }

    companion object {
        const val ASK_MS = 20_000L
        const val MAX_TRIES = 2
        const val ASK_NAME = "D'accord. Comment tu t'appelles ?"
        const val ASK_AGAIN = "Je n'ai pas compris. Redis-moi ton prénom, ou dis « annule »."
        const val CANCELLED = "D'accord, je ne retiens rien."
        const val NO_NAME = "Je n'ai pas compris ton prénom. Redis « retiens mon visage » quand tu veux."
        const val NO_FACE = "Je ne vois pas bien ton visage. Mets-toi face à moi, à un bras de distance, et redemande-moi."
        const val NOTHING_TO_FORGET = "Je ne reconnais pas ton visage, je n'ai rien à oublier."
        const val UNKNOWN_FACE = "Non, je ne connais pas encore ton visage. Dis « retiens mon visage » pour que je l'apprenne."

        private const val FACE = "(visage|tete|figure|frimousse)"
        private val ENROLL = Regex("\\b(retiens|retenir|memorise|memoriser|enregistre|enregistrer|apprends|apprendre|souviens toi de|rappelle toi de)( bien)? (de )?(mon|ma) $FACE\\b")
        private val FORGET = Regex("\\b(oublie|oublier|efface|effacer|supprime|supprimer)( bien)? (mon|ma) $FACE\\b")
        private val WHO = Regex("\\b(tu me reconnais|tu sais qui je suis|qui suis je)\\b")
        private val CANCEL = Regex("^(non|nan|laisse tomber|annule|annuler|rien|pas maintenant|stop|tant pis|ca ne fait rien|oublie ca|finalement non)\\b")
        private val NAME = Regex(
            "(?:je m'?appelle|je m appelle|mon (?:pre)?nom c'?est|mon (?:pré)?nom est|moi c'?est|appelle[- ]moi|je suis)\\s+([\\p{L}][\\p{L}'-]*(?:\\s+[\\p{L}][\\p{L}'-]*)?)",
            RegexOption.IGNORE_CASE,
        )
        private val NOT_NAMES = setOf(
            "oui", "non", "bien", "la", "là", "ici", "content", "contente", "fatigue", "fatigué", "fatiguée",
            "un", "une", "le", "ton", "votre", "ta", "pas", "moi", "toi", "comment", "quoi",
            "euh", "heu", "hum", "hmm", "bah", "ben", "ah", "oh", "hein", "alors", "merci", "stp", "svp", "plait", "maintenant", "ok", "voila", "bonjour", "salut",
            "inconnu", "inconnue", "unknown", "guest", "invite", "invité", "invitée",
        )

        fun intent(text: String): Intent? {
            val t = norm(text)
            return when {
                FORGET.containsMatchIn(t) -> Intent.FORGET
                ENROLL.containsMatchIn(t) -> Intent.ENROLL
                WHO.containsMatchIn(t) -> Intent.WHO
                else -> null
            }
        }

        /** « je m'appelle John », « moi c'est Marie Claire » → the name, capitalized. */
        fun nameIn(text: String): String? {
            val m = NAME.find(text.replace('’', '\'')) ?: return null
            return cleanName(m.groupValues[1])
        }

        /** « retiens mon visage, Bob » / « retiens mon visage. Bob. » : the name said after the phrase. */
        fun nameAfterEnroll(text: String): String? {
            val t = norm(text)
            val m = ENROLL.find(t) ?: return null
            // Same words, in the original text: skip as many words as the phrase has.
            val skip = t.substring(0, m.range.last + 1).split(' ').size
            val words = text.replace('’', '\'').trim().split(Regex("\\s+"))
            if (words.size <= skip) return null
            val rest = words.drop(skip).joinToString(" ")
                .replace(Regex("^[\\s,.;:!?-]+"), "")
                .replace(Regex("^(c'?est|c est|je suis|moi c'?est)\\s+", RegexOption.IGNORE_CASE), "")
            return bareName(rest)
        }

        /** Answer to « comment tu t'appelles ? »: one or two words, « John. », « c'est John ». */
        fun bareName(text: String): String? {
            val t = text.replace('’', '\'').trim().trimEnd('.', '!', '?', ',', ' ')
                .replace(Regex("^(c'?est|c est)\\s+", RegexOption.IGNORE_CASE), "")
            val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 2) return null
            if (!words.all { it.matches(Regex("[\\p{L}][\\p{L}'-]*")) }) return null
            return cleanName(words.joinToString(" "))
        }

        fun cleanName(raw: String): String? {
            val words = raw.trim().trimEnd('.', '!', '?', ',').split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
            if (words.isEmpty()) return null
            if (words.any { it.lowercase() in NOT_NAMES }) return null
            val name = words.joinToString(" ") { w ->
                w.lowercase().split('-').joinToString("-") { part -> part.replaceFirstChar { it.titlecase() } }
            }
            return FaceStore.clean(name).takeIf { it.isNotEmpty() }
        }

        private fun norm(text: String): String {
            val n = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            return n.replace(Regex("[’'\\-]"), " ").replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        }
    }
}
