/** Reads the emotion tag at the start of a reply ([happy], sad, and so on) and splits it from the text to speak. */
package com.geeui.voiceemo

/** Instruction given to the model: start every reply with a single emotion tag. This is not a setting of the model itself. */
const val FRENCH_EMOTION_SYSTEM_PROMPT: String =
    "Commence toujours ta réponse par une seule balise parmi " +
        "[happy] [sad] [angry] [fear] [surprise] [disgust] [neutral] qui décrit " +
        "le ton de ta réponse. Prends neutral dès que le ton est ordinaire, et " +
        "happy seulement si la réponse est vraiment joyeuse. Puis réponds " +
        "normalement sans répéter la balise."

/** The reply text after the tag is removed, with the emotion and sometimes a more precise face (love, thinking, and so on). */
data class EmotionText(val emotion: Emotion, val text: String, val face: String? = null)

/** Reads the text as it arrives. It holds a possible tag at the start ([happy], “sad :”, and so on) until it can decide. Call finish at the end, or a short text with no tag could be lost. “Neutralement” is not treated as a tag. */
class EmotionTagParser {
    private var atStart = true
    private val pending = StringBuilder()

    /** Adds a received piece of text. Returns the emotion as soon as the leading tag is complete, or an empty text while waiting. */
    fun consume(chunk: String): EmotionText {
        if (!atStart) return EmotionText(Emotion.NEUTRAL, chunk)
        pending.append(chunk)
        return emit(finished = false)
    }

    /** Call this when the reply is finished: it releases any text still held, so nothing is lost. */
    fun finish(): EmotionText = if (!atStart) EmotionText(Emotion.NEUTRAL, "") else emit(finished = true)

    /** Looks at the held text and decides whether it starts with a tag, parentheses, stars, or a bare word. */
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

    /** Handles a square-bracket tag such as [happy]. An unknown tag is left in the text. */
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

    /** Handles an emotion in parentheses or stars, for example (sad) or *happy*. */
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

    /** Handles a bare emotion word at the start, followed by a separator (colon, comma, or space), for example “neutral Je ne peux pas…”. */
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

    /** Once the emotion is recognized, skips separators and returns the rest of the text. If nothing follows yet, it waits a little longer (except at the end). */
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

    /** No valid tag: returns the whole text as is, with no emotion. */
    private fun flushPlain(): EmotionText {
        val text = pending.toString()
        pending.clear()
        atStart = false
        return EmotionText(Emotion.NEUTRAL, text)
    }

    private companion object {
        const val MAX_TAG_LENGTH = 20
        val TAGS = setOf("happy", "sad", "angry", "fear", "surprise", "disgust", "neutral")

        /** True if the character separates the tag from the text (colon, comma, or space). */
        fun isSeparator(c: Char): Boolean = c == ':' || c == ',' || c.isWhitespace()
    }
}
