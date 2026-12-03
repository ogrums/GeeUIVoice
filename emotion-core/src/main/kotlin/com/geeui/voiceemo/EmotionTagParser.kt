/** Lit au début d'une réponse la balise d'émotion ([happy], sad, etc.) et la sépare du texte à dire. */
package com.geeui.voiceemo

/** Consigne donnée au modèle : commencer chaque réponse par une seule balise d'émotion. Ce n'est pas un réglage du modèle lui-même. */
const val FRENCH_EMOTION_SYSTEM_PROMPT: String =
    "Commence toujours ta réponse par une seule balise parmi " +
        "[happy] [sad] [angry] [fear] [surprise] [disgust] [neutral] qui décrit " +
        "le ton de ta réponse. Prends neutral dès que le ton est ordinaire, et " +
        "happy seulement si la réponse est vraiment joyeuse. Puis réponds " +
        "normalement sans répéter la balise."

/** Texte d'une réponse une fois la balise retirée, avec l'émotion et, parfois, un visage plus précis (amour, réflexion…). */
data class EmotionText(val emotion: Emotion, val text: String, val face: String? = null)

/** Lit le texte au fur et à mesure. Il retient une éventuelle balise en tête ([happy], « sad : », etc.) jusqu'à pouvoir décider. Il faut appeler finish à la fin, sinon un court texte sans balise pourrait être perdu. « Neutralement » n'est pas pris pour une balise. */
class EmotionTagParser {
    private var atStart = true
    private val pending = StringBuilder()

    /** Ajoute un morceau de texte reçu. Renvoie l'émotion dès que la balise de tête est complète, ou un texte vide en attendant. */
    fun consume(chunk: String): EmotionText {
        if (!atStart) return EmotionText(Emotion.NEUTRAL, chunk)
        pending.append(chunk)
        return emit(finished = false)
    }

    /** À appeler quand la réponse est terminée : libère le texte encore en attente, pour ne rien perdre. */
    fun finish(): EmotionText = if (!atStart) EmotionText(Emotion.NEUTRAL, "") else emit(finished = true)

    /** Regarde le texte en attente et décide s'il commence par une balise, une parenthèse, une étoile, ou un mot nu. */
    private fun emit(finished: Boolean): EmotionText {
        if (pending.isEmpty()) {
            if (finished) atStart = false
            return EmotionText(Emotion.NEUTRAL, "")
        }
        val s = pending.toString()
        var i = 0
        while (i < s.length && s[i].isWhitespace()) i++
        if (i == s.length) {
            if (finished) return flushPlain()
            return EmotionText(Emotion.NEUTRAL, "")
        }
        return when (s[i]) {
            '[' -> emitBracket(s, i, finished)
            '(' -> emitWrapped(s, i, ')', finished)
            '*' -> emitWrapped(s, i, '*', finished)
            else -> emitBare(s, i, finished)
        }
    }

    /** Traite une balise entre crochets, du type [happy]. Une balise inconnue est laissée dans le texte. */
    private fun emitBracket(s: String, open: Int, finished: Boolean): EmotionText {
        val end = s.indexOf(']', startIndex = open + 1)
        if (end >= 0) {
            val raw = s.substring(open + 1, end)
            atStart = false
            val text = s.substring(end + 1)
            pending.clear()
            val emotion = Emotion.parse(raw)
            FaceCodes.NUANCE[raw.trim().lowercase()]?.let { (e, face) -> return EmotionText(e, text, face) }
            // An unknown opening tag is not an emotion tag and stays in the reply.
            return if (raw.trim().lowercase() !in TAGS) {
                EmotionText(Emotion.NEUTRAL, s.substring(0, open) + "[$raw]$text")
            } else {
                EmotionText(emotion, text)
            }
        }
        if (finished || s.length - open > MAX_TAG_LENGTH) return flushPlain()
        return EmotionText(Emotion.NEUTRAL, "")
    }

    /** Traite une émotion entre parenthèses ou entre étoiles, par exemple (sad) ou *happy*. */
    private fun emitWrapped(s: String, open: Int, close: Char, finished: Boolean): EmotionText {
        val end = s.indexOf(close, startIndex = open + 1)
        if (end < 0) {
            if (finished || s.length - open > MAX_TAG_LENGTH) return flushPlain()
            return EmotionText(Emotion.NEUTRAL, "")
        }
        val raw = s.substring(open + 1, end).trim().lowercase()
        if (raw !in TAGS) return flushPlain()
        return takeEmotion(s, end + 1, Emotion.parse(raw), finished)
    }

    /** Traite un mot d'émotion nu en tête, suivi d'un séparateur (deux-points, virgule ou espace), par exemple « neutral Je ne peux pas… ». */
    private fun emitBare(s: String, start: Int, finished: Boolean): EmotionText {
        var wordEnd = start
        while (wordEnd < s.length && s[wordEnd].isLetter()) wordEnd++
        val word = s.substring(start, wordEnd).lowercase()
        if (wordEnd == s.length) {
            if (finished) return flushPlain()
            if (TAGS.any { it.startsWith(word) }) return EmotionText(Emotion.NEUTRAL, "")
            return flushPlain()
        }
        if (word !in TAGS || !isSeparator(s[wordEnd])) return flushPlain()
        return takeEmotion(s, wordEnd, Emotion.parse(word), finished)
    }

    /** Une fois l'émotion reconnue, saute les séparateurs et renvoie le reste du texte. S'il n'y a rien derrière, on attend encore un peu (sauf à la fin). */
    private fun takeEmotion(s: String, from: Int, emotion: Emotion, finished: Boolean): EmotionText {
        var rest = from
        while (rest < s.length && isSeparator(s[rest])) rest++
        if (rest >= s.length) {
            if (finished) return flushPlain()
            return EmotionText(Emotion.NEUTRAL, "")
        }
        atStart = false
        pending.clear()
        return EmotionText(emotion, s.substring(rest))
    }

    /** Aucune balise valable : on rend tout le texte tel quel, sans émotion. */
    private fun flushPlain(): EmotionText {
        val text = pending.toString()
        pending.clear()
        atStart = false
        return EmotionText(Emotion.NEUTRAL, text)
    }

    private companion object {
        const val MAX_TAG_LENGTH = 20
        val TAGS = setOf("happy", "sad", "angry", "fear", "surprise", "disgust", "neutral")

        /** Vrai si le caractère sépare la balise du texte (deux-points, virgule ou espace). */
        fun isSeparator(c: Char): Boolean = c == ':' || c == ',' || c.isWhitespace()
    }
}
