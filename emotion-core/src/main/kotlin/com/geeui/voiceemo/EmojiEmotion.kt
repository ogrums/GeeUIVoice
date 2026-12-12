/** Turns emojis in a reply into a robot expression, and removes them before the text is spoken aloud. */
package com.geeui.voiceemo

/** A recognized emoji: the matching emotion, and sometimes a more precise face (for example a heart). */
data class EmojiCue(val emotion: Emotion, val face: String?)

/** Reads emojis in a reply (often at the end, such as 😊): they become a robot expression and are never spoken aloud. */
object EmojiEmotion {
    /** Emojis that have a more precise face than the general emotion (love, laugh, wink, and so on). */
    private val NUANCE: Map<Int, String> = buildMap {
        fun put(nuance: String, vararg emoji: String) {
            for (e in emoji) put(e.codePointAt(0), nuance)
        }
        put("love", "🥰", "😍", "😘", "❤", "💖", "💕", "💗")
        put("heart", "🫶")
        put("laugh", "😂", "🤣", "😆", "😁")
        put("wink", "😉", "😜")
        put("cry", "😭")
        put("thinking", "🤔", "🧐")
        put("sleepy", "😴", "🥱")
        put("cold", "🥶")
        put("hot", "🥵")
    }

    /** Map from an emoji to a basic emotion (happiness, sadness, anger, and so on). */
    private val MAP: Map<Int, Emotion> = buildMap {
        fun put(emotion: Emotion, vararg emoji: String) {
            for (e in emoji) put(e.codePointAt(0), emotion)
        }
        put(
            Emotion.HAPPY,
            "😊", "🙂", "😄", "😁", "😃", "😀", "😆", "😉", "😜", "🥰", "😍", "😘", "🤗", "😂", "🤣", "🫶",
            "😎", "🥳", "😋", "😇", "❤", "💖", "💕", "💗", "👍", "🎉", "✨", "🌞", "☺",
        )
        put(Emotion.SAD, "😢", "😭", "😞", "😔", "🙁", "☹", "😟", "😥", "😿", "💔", "🥺", "🥶")
        put(Emotion.SURPRISE, "😮", "😲", "🤩", "😯", "😳", "🙀", "‼", "❗")
        put(Emotion.ANGRY, "😠", "😡", "🤬", "😤", "👿")
        put(Emotion.FEAR, "😨", "😱", "😰", "😧", "😦")
        put(Emotion.DISGUST, "🤢", "🤮", "😖")
        put(Emotion.NEUTRAL, "🤔", "😐", "😶", "🙃", "😅", "🧐", "😴", "🥱", "🥵")
    }

    /** Pattern that finds every emoji, so they can be removed from the text that is spoken aloud. */
    private val EMOJI = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{2300}-\\x{23FF}" +
            "\\x{2190}-\\x{21FF}\\x{203C}\\x{2049}\\x{3030}\\x{303D}\\x{3297}\\x{3299}" +
            "\\x{FE0E}\\x{FE0F}\\x{200D}\\x{20E3}\\x{E0020}-\\x{E007F}]",
    )

    /** Returns the emotion of the first known emoji in the text, or nothing if there is none. */
    fun of(text: String): Emotion? = cue(text)?.emotion

    /** Like of, but also names a particular face when the emoji is more specific (🥰, 😂, 🤔, and so on). */
    fun cue(text: String): EmojiCue? {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            NUANCE[cp]?.let { n -> FaceCodes.NUANCE[n]?.let { return EmojiCue(it.first, it.second) } }
            MAP[cp]?.let { return EmojiCue(it, null) }
            i += Character.charCount(cp)
        }
        return null
    }

    /** Removes every emoji from the text and tidies spaces, so the voice does not spell them out. */
    fun strip(text: String): String = text.replace(EMOJI, "").replace(Regex(" {2,}"), " ").trim()
}
