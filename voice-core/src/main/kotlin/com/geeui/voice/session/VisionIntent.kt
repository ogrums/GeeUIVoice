/** Phrases qui demandent au robot de regarder : seulement celles-ci déclenchent une photo. */
package com.geeui.voice.session

/** Phrases qui demandent au robot de regarder. Seulement celles-là prennent une photo : pas de caméra autrement, pas de capture continue. La décision se fait ici, avant la discussion, pour que la photo parte avec la question. */
object VisionIntent {
    /** Formulations reconnues (« qu'est-ce que tu vois », « regarde ça », « lis ça »…). */
    private val PHRASES = listOf(
        "qu'est-ce que tu vois", "qu'est ce que tu vois", "que vois-tu", "que vois tu", "tu vois quoi",
        "tu vois ça", "tu vois ca", "regarde ça", "regarde ca", "regarde ce", "regarde cette",
        "regarde mon", "regarde ma", "regarde mes", "lis ça", "lis ca", "lis ce", "lis cette", "lis-moi",
        "lis moi", "décris ce que", "decris ce que", "c'est quoi ça", "c'est quoi ca",
        "qu'est-ce que c'est que ça", "qu'est-ce que je tiens", "qu'est ce que je tiens",
        "combien de doigts", "de quelle couleur est", "what do you see", "look at this",
    )

    /** Vrai si la phrase de l'utilisateur demande de regarder. */
    fun wants(text: String): Boolean {
        val t = " " + text.lowercase().replace('’', '\'').replace(Regex("\\s+"), " ").trim() + " "
        return PHRASES.any { t.contains(it) }
    }

    /** Texte ajouté à la discussion quand la caméra n'a pas pu répondre, pour que le modèle n'invente pas une description. */
    const val BLIND = "(RUX a voulu regarder mais n'a pas pu : caméra indisponible) "
}
