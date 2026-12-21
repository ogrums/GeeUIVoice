/** Action tags at the end of a reply ([move:forward], [light:blue], and so on): read them, remove them from the spoken text, and tell whether the user confirmed. */
package com.geeui.voice.session

import com.geeui.voice.bus.lightId
import com.geeui.voice.skill.SkillHit

/** An action requested at the end of a reply, for example [move:forward] or [light:blue]. */
data class RobotAction(val tag: String, val kind: String, val hit: SkillHit?, val light: Int?) {
    /** True if we must first ask “Je peux y aller ?” (walk forward or go home). */
    val needsConfirmation: Boolean get() = kind == "move" || kind == "home"
}

/** Reads the action tags described in the documentation. An unknown tag is not an action (it is left to the other tag readers). Each recognized tag is removed from the text spoken aloud. */
object ActionTags {
    /** The recognized action types: move, volume, light, photo, go home. */
    val KINDS = setOf("move", "volume", "light", "photo", "home")
    /** Pattern that finds an action tag in the text. */
    private val TAG = Regex("\\[(move|volume|light|photo|home)(?::([a-zA-Z]+))?]")
    /** Colour names accepted for turning the antenna on. */
    private val COLORS = setOf("red", "green", "blue", "orange", "white", "yellow", "purple", "cyan")

    /** Turns a tag and its argument into a concrete action, or nothing if the combination is not recognized. */
    fun parse(tag: String, kind: String, arg: String?): RobotAction? {
        val a = arg?.lowercase()
        return when (kind) {
            "move" -> when (a) {
                "forward" -> RobotAction(tag, kind, SkillHit("actin", mapOf("number" to "98")), null)
                "back" -> RobotAction(tag, kind, SkillHit("actin", mapOf("number" to "64")), null)
                else -> null
            }
            "volume" -> when (a) {
                "up" -> RobotAction(tag, kind, SkillHit("volumeUp"), null)
                "down" -> RobotAction(tag, kind, SkillHit("volumeDown"), null)
                else -> null
            }
            "photo" -> if (a == null) RobotAction(tag, kind, SkillHit("takePhoto"), null) else null
            "home" -> if (a == null) RobotAction(tag, kind, SkillHit("goHome"), null) else null
            "light" -> when {
                a == "off" -> RobotAction(tag, kind, null, 0)
                a in COLORS -> RobotAction(tag, kind, null, lightId(a!!.uppercase()))
                else -> null
            }
            else -> null
        }
    }

    /** Splits the text to say from the actions, in the order they appear. */
    fun split(text: String): Pair<String, List<RobotAction>> {
        val actions = mutableListOf<RobotAction>()
        val clean = TAG.replace(text) { m ->
            parse(m.value, m.groupValues[1], m.groupValues[2].ifEmpty { null })?.let { actions += it }
            ""
        }
        return clean.replace(Regex("[ \\t]{2,}"), " ").trim() to actions
    }

    /** Explicit movement wording in the user's sentence (French or English). Bare "pas" is never enough: "je ne sais pas" must not walk. */
    private val MOVE_INTENT = Regex(
        "(?<![\\p{L}\\d_])(avan[cç][\\p{L}\\d_]*|recul[\\p{L}\\d_]*|boug[\\p{L}\\d_]*|march[\\p{L}\\d_]*|d[ée]pla[cç][\\p{L}\\d_]*|viens|venir|approch[\\p{L}\\d_]*|[ée]loign[\\p{L}\\d_]*|" +
            "(un|quelques|deux|trois) pas|forward|backward|back|move|walk|come here|tout droit)(?![\\p{L}\\d_])",
        RegexOption.IGNORE_CASE,
    )
    /** Explicit go-home / recharge wording in the user's sentence. */
    private val HOME_INTENT = Regex(
        "(?<![\\p{L}\\d_])(base|r?e?charg[\\p{L}\\d_]*|recharg[\\p{L}\\d_]*|station|socle|dock[\\p{L}\\d_]*|rentr[\\p{L}\\d_]*|maison|dodo|repos[\\p{L}\\d_]*|home)(?![\\p{L}\\d_])",
        RegexOption.IGNORE_CASE,
    )

    /** True if the user's own sentence explicitly asks for this kind of action. Only move and home are checked; other kinds always pass. */
    fun intended(kind: String, userText: String): Boolean {
        val t = userText.replace('’', '\'')
        return when (kind) {
            "move" -> MOVE_INTENT.containsMatchIn(t)
            "home" -> HOME_INTENT.containsMatchIn(t)
            else -> true
        }
    }

    /** Drops move/home actions the user did not ask for (the small model sometimes appends them to ordinary replies). The tags stay removed from the spoken text either way. */
    fun keepIntended(actions: List<RobotAction>, userText: String): List<RobotAction> =
        actions.filter { intended(it.kind, userText) }

    /** Pattern that recognizes a confirmation (oui, vas-y, d'accord, ok, and so on). */
    private val YES = Regex("^\\W*(oui|ouais|vas[- ]y|d'accord|ok|okay|go|yes|allez)\\b", RegexOption.IGNORE_CASE)

    /** True if the sentence is a confirmation. */
    fun isYes(text: String): Boolean = YES.containsMatchIn(text.replace('’', '\''))
}
