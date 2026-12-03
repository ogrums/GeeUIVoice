/** Devine une émotion à partir de mots-clés dans ce que l'utilisateur a dit. */
package com.geeui.voiceemo

/** Cherche dans la phrase transcrits des mots comme « content » ou « triste ». Un mot clair suffit : la certitude est assez haute pour éventuellement changer le visage. Aucun second modèle n'est utilisé. */
object TextAffect {
    private val groups = listOf(
        Emotion.ANGRY to listOf("colère", "colere", "furieux", "furieuse", "angry", "rage"),
        Emotion.SAD to listOf("triste", "tristesse", "sad", "pleure"),
        Emotion.FEAR to listOf("peur", "afraid", "fear", "effrayé", "effraye"),
        Emotion.SURPRISE to listOf("surprise", "surpris", "incroyable", "wow"),
        Emotion.HAPPY to listOf("content", "heureux", "heureuse", "happy", "joie", "super"),
        Emotion.DISGUST to listOf("dégoût", "degout", "dégoûtant", "degoutant", "beurk", "disgust", "disgusting"),
    )

    /** Parcourt le texte et renvoie la première émotion dont un mot est présent, ou « inconnue » s'il n'y en a aucun. */
    fun of(text: String): Affect {
        val lower = text.lowercase()
        for ((emotion, words) in groups) {
            if (words.any { lower.contains(it) }) return Affect(emotion, 0.8f)
        }
        return Affect.UNKNOWN
    }
}
