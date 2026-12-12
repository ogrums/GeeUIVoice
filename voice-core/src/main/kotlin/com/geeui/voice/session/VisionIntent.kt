/** Phrases that ask the robot to look: only these trigger a photo. */
package com.geeui.voice.session

/** Phrases that ask the robot to look. Only these take a photo: no camera otherwise, no continuous capture. The decision is made here, before the chat, so the photo goes with the question. */
object VisionIntent {
    /** Recognized wordings (“qu'est-ce que tu vois”, “regarde ça”, “lis ça”, and so on). */
    private val PHRASES = listOf(
        "qu'est-ce que tu vois", "qu'est ce que tu vois", "que vois-tu", "que vois tu", "tu vois quoi",
        "tu vois ça", "tu vois ca", "regarde ça", "regarde ca", "regarde ce", "regarde cette",
        "regarde mon", "regarde ma", "regarde mes", "lis ça", "lis ca", "lis ce", "lis cette", "lis-moi",
        "lis moi", "décris ce que", "decris ce que", "c'est quoi ça", "c'est quoi ca",
        "qu'est-ce que c'est que ça", "qu'est-ce que je tiens", "qu'est ce que je tiens",
        "combien de doigts", "de quelle couleur est", "what do you see", "look at this",
    )

    /** True if the user’s sentence asks to look. */
    fun wants(text: String): Boolean {
        val t = " " + text.lowercase().replace('’', '\'').replace(Regex("\\s+"), " ").trim() + " "
        return PHRASES.any { t.contains(it) }
    }

    /** Text added to the chat when the camera could not answer, so the model does not invent a description. */
    const val BLIND = "(RUX a voulu regarder mais n'a pas pu : caméra indisponible) "
}
