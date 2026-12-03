/** Petites commandes comprises directement (« avance », « plus fort ») sans passer par la discussion. */
package com.geeui.voice.skill

/** Une commande reconnue : son identifiant (avancer, volume…) et ses paramètres éventuels. */
data class SkillHit(
    val id: String,
    val slots: Map<String, String> = emptyMap(),
)

/** Liste de phrases françaises et anglaises qui déclenchent une commande tout de suite, sans attendre un service de compréhension en ligne. Les noms viennent aussi des intentions déjà vues sur le robot. */
object SkillLexicon {
    /** Correspondance entre une phrase dite et la commande à exécuter (avancer, reculer, volume, photo, rentrer). */
    val phrases: Map<String, SkillHit> = mapOf(
        "avance" to SkillHit("actin", mapOf("number" to "98")),
        "walk forward" to SkillHit("actin", mapOf("number" to "98")),
        "marche" to SkillHit("actin", mapOf("number" to "98")),
        "recule" to SkillHit("actin", mapOf("number" to "64")),
        "walk back" to SkillHit("actin", mapOf("number" to "64")),
        "plus fort" to SkillHit("volumeUp"),
        "volume up" to SkillHit("volumeUp"),
        "moins fort" to SkillHit("volumeDown"),
        "volume down" to SkillHit("volumeDown"),
        "tais-toi" to SkillHit("volumemix"),
        "mute" to SkillHit("volumemix"),
        "photo" to SkillHit("takePhoto"),
        "take a photo" to SkillHit("takePhoto"),
        "rentre" to SkillHit("goHome"),
        "go home" to SkillHit("goHome"),
    )

    /** Si le texte est exactement une phrase connue, renvoie la commande correspondante, sinon rien. */
    fun match(text: String): SkillHit? {
        val key = text.trim().lowercase()
        return phrases[key]
    }
}
