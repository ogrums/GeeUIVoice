/** Short commands understood directly (“avance”, “plus fort”) without going through the chat. */
package com.geeui.voice.skill

/** A recognized command: its id (walk forward, volume, and so on) and any parameters. */
data class SkillHit(
    val id: String,
    val slots: Map<String, String> = emptyMap(),
)

/** French and English phrases that trigger a command at once, without waiting for an online understanding service. The names also come from intents already seen on the robot. */
object SkillLexicon {
    /** Map from a spoken phrase to the command to run (walk forward, walk back, volume, photo, go home). */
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

    /** If the text is exactly a known phrase, returns the matching command; otherwise nothing. */
    fun match(text: String): SkillHit? {
        val key = text.trim().lowercase()
        return phrases[key]
    }
}
