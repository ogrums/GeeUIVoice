/** Balises d'action à la fin d'une réponse ([move:forward], [light:blue]…) : les lire, les retirer du texte dit, et savoir si l'utilisateur a confirmé. */
package com.geeui.voice.session

import com.geeui.voice.bus.lightId
import com.geeui.voice.skill.SkillHit

/** Une action demandée à la fin d'une réponse, par exemple [move:forward] ou [light:blue]. */
data class RobotAction(val tag: String, val kind: String, val hit: SkillHit?, val light: Int?) {
    /** Vrai s'il faut d'abord demander « Je peux y aller ? » (avancer ou rentrer). */
    val needsConfirmation: Boolean get() = kind == "move" || kind == "home"
}

/** Lit les balises d'action prévues par la documentation. Une balise inconnue n'est pas une action (elle est laissée aux autres lecteurs de balises). Chaque balise reconnue est enlevée du texte lu à voix haute. */
object ActionTags {
    /** Les types d'actions reconnus : bouger, volume, lumière, photo, rentrer. */
    val KINDS = setOf("move", "volume", "light", "photo", "home")
    /** Motif qui trouve une balise d'action dans le texte. */
    private val TAG = Regex("\\[(move|volume|light|photo|home)(?::([a-zA-Z]+))?]")
    /** Noms de couleurs acceptés pour allumer l'antenne. */
    private val COLORS = setOf("red", "green", "blue", "orange", "white", "yellow", "purple", "cyan")

    /** Traduit une balise et son argument en action concrète, ou rien si la combinaison n'est pas reconnue. */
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

    /** Sépare le texte à dire des actions, dans l'ordre où elles apparaissent. */
    fun split(text: String): Pair<String, List<RobotAction>> {
        val actions = mutableListOf<RobotAction>()
        val clean = TAG.replace(text) { m ->
            parse(m.value, m.groupValues[1], m.groupValues[2].ifEmpty { null })?.let { actions += it }
            ""
        }
        return clean.replace(Regex("[ \\t]{2,}"), " ").trim() to actions
    }

    /** Motif qui reconnaît une confirmation (oui, vas-y, d'accord, ok…). */
    private val YES = Regex("^\\W*(oui|ouais|vas[- ]y|d'accord|ok|okay|go|yes|allez)\\b", RegexOption.IGNORE_CASE)

    /** Vrai si la phrase est une confirmation. */
    fun isYes(text: String): Boolean = YES.containsMatchIn(text.replace('’', '\''))
}
