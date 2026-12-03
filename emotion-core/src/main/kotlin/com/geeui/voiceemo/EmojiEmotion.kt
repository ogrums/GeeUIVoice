/** Transforme les emoji d'une réponse en expression du robot, et les retire avant la lecture à voix haute. */
package com.geeui.voiceemo

/** Un emoji reconnu : l'émotion correspondante, et parfois un visage plus précis (par ex. un cœur). */
data class EmojiCue(val emotion: Emotion, val face: String?)

/** Lit les emoji dans une réponse (souvent à la fin, comme 😊) : ils deviennent une expression du robot et ne sont jamais lus à haute voix. */
object EmojiEmotion {
    /** Emoji qui ont un visage plus précis que l'émotion générale (amour, rire, clin d'œil, etc.). */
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

    /** Correspondance entre un emoji et une émotion de base (joie, tristesse, colère…). */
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

    /** Motif qui reconnaît tous les emoji, afin de les enlever du texte lu à voix haute. */
    private val EMOJI = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{2300}-\\x{23FF}" +
            "\\x{2190}-\\x{21FF}\\x{203C}\\x{2049}\\x{3030}\\x{303D}\\x{3297}\\x{3299}" +
            "\\x{FE0E}\\x{FE0F}\\x{200D}\\x{20E3}\\x{E0020}-\\x{E007F}]",
    )

    /** Renvoie l'émotion du premier emoji connu dans le texte, ou rien s'il n'y en a pas. */
    fun of(text: String): Emotion? = cue(text)?.emotion

    /** Comme of, mais indique aussi un visage particulier quand l'emoji est plus nuancé (🥰, 😂, 🤔…). */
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

    /** Enlève tous les emoji du texte et nettoie les espaces, pour que la voix ne les épelle pas. */
    fun strip(text: String): String = text.replace(EMOJI, "").replace(Regex(" {2,}"), " ").trim()
}
