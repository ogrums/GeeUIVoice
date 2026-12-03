/** Table des visages du robot (codes h0xxx) associés à chaque émotion ou nuance. */
package com.geeui.voiceemo

/**
 * Numéros des visages déjà présents sur le robot (fichiers vidéo h0xxx). Les noms officiels sont dans docs/tags/EXPRESSIONS-VISAGES.md.
 *
 * | clé | code | nom officiel / pourquoi |
 * | happy | h0020 | joie. h0006 (gros rire, yeux en X) est réservé à la nuance « laugh » |
 * | sad | h0119 | pleurs. h0211 (tristesse 2) n'est pas utilisé |
 * | angry | h0001 | colère. h0018 (rage) est plus fort, non utilisé |
 * | fear | h0133 | peur. Ce n'est pas l'écran musique h0134 |
 * | surprise | h0046 | surprise. h0047 est la variante « surprise 2 » |
 * | disgust | h0033 | rejet. Pas de clip « dégoût » dédié ; ce n'est ni la colère h0001 ni la boucle sourcils h0058 |
 * | neutral | h0059 | boucle de repos. Autres boucles : h0060 sourire, h0058 sourcils |
 * | love | h0027 | cœur |
 * | heart | h0116 | cœur avec les doigts |
 * | laugh | h0006 | gros rire, yeux en X (vérifié). Ancien code : h0002 |
 * | cry | h0010 | pleurs, variante |
 * | thinking | h0181 | réflexion |
 * | sleepy | h0039 | sommeil |
 * | cold | h0051 | frissons |
 * | hot | h0099 | trop chaud |
 * | wink | h0036 | un clin d'œil. Ancien code : h0131 |
 */
object FaceCodes {
    /** Visage de base pour chaque émotion (joie, tristesse, colère, etc.). */
    val EMOTION: Map<Emotion, String> = mapOf(
        Emotion.HAPPY to "h0020",
        Emotion.SAD to "h0119",
        Emotion.ANGRY to "h0001",
        Emotion.FEAR to "h0133",
        Emotion.SURPRISE to "h0046",
        Emotion.DISGUST to "h0033",
        Emotion.NEUTRAL to "h0059",
    )

    /** Visages plus fins que l'émotion générale : le nom (love, laugh…) donne à la fois l'émotion pour la voix et le code du visage. */
    val NUANCE: Map<String, Pair<Emotion, String>> = mapOf(
        "love" to (Emotion.HAPPY to "h0027"),
        "heart" to (Emotion.HAPPY to "h0116"),
        "laugh" to (Emotion.HAPPY to "h0006"),
        "wink" to (Emotion.HAPPY to "h0036"),
        "cry" to (Emotion.SAD to "h0010"),
        "thinking" to (Emotion.NEUTRAL to "h0181"),
        "sleepy" to (Emotion.NEUTRAL to "h0039"),
        "cold" to (Emotion.NEUTRAL to "h0051"),
        "hot" to (Emotion.NEUTRAL to "h0099"),
    )

    /** Renvoie le code visage de l'émotion demandée. */
    fun of(emotion: Emotion): String = EMOTION.getValue(emotion)
}
