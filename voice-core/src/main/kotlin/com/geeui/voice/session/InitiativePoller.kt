/** Va chercher, au repos, une phrase que le sidecar veut faire dire en premier (rappel, suivi…). */
package com.geeui.voice.session

import com.geeui.voice.engine.jsonUnquote

/** Une phrase que le sidecar veut faire dire au robot, avec son identifiant et son type. */
data class Initiative(val id: String, val kind: String, val text: String)

/** Au repos, interroge le sidecar pour savoir s'il y a quelque chose à dire en premier (rappel, suivi). Une erreur réseau n'interrompt rien : on dira simplement rien cette fois. */
class InitiativePoller(
    private val fetch: () -> String?,
    private val ack: (id: String, status: String) -> Unit,
    private val idle: () -> Boolean,
    private val say: (String) -> Unit,
    private val onMood: (String) -> Unit = {},
) {
    /** Cherche une initiative, la fait dire, et la marque comme prise en compte. Renvoie l'élément dit, ou rien. */
    fun poll(): Initiative? {
        if (!idle()) return null
        val raw = try {
            fetch()
        } catch (_: Exception) {
            null
        } ?: return null
        parseMood(raw)?.let { label ->
            try {
                onMood(label)
            } catch (_: Exception) {
            }
        }
        val item = parse(raw).firstOrNull() ?: return null
        if (!idle()) {
            safeAck(item.id, "skipped")
            return null
        }
        say(item.text)
        safeAck(item.id, "spoken")
        return item
    }

    /** Signale au sidecar que l'initiative a été dite (ou abandonnée), sans faire échouer le tour en cas d'erreur. */
    private fun safeAck(id: String, status: String) {
        try {
            ack(id, status)
        } catch (_: Exception) {
        }
    }

    companion object {
        /** Lit la liste d'initiatives dans la réponse du sidecar, sans bibliothèque JSON. */
        fun parse(raw: String): List<Initiative> {
            val start = raw.indexOf("\"items\"")
            if (start < 0) return emptyList()
            val out = mutableListOf<Initiative>()
            var i = raw.indexOf('[', start)
            if (i < 0) return emptyList()
            while (true) {
                val open = raw.indexOf('{', i)
                if (open < 0) break
                // Stop at the end of the items array: "mood" and other fields come after it.
                if (raw.substring(i, open).contains(']')) break
                val close = objectEnd(raw, open)
                if (close < 0) break
                val obj = raw.substring(open, close + 1)
                val id = field(obj, "id")
                val text = field(obj, "text")
                if (!id.isNullOrBlank() && !text.isNullOrBlank()) {
                    out += Initiative(id, field(obj, "kind") ?: "", text)
                }
                i = close + 1
            }
            return out
        }

        /** Lit l'humeur du robot dans la même réponse, ou rien si le sidecar n'en envoie pas. */
        fun parseMood(raw: String): String? {
            val at = raw.indexOf("\"mood\"")
            if (at < 0) return null
            val open = raw.indexOf('{', at)
            if (open < 0) return null
            val close = objectEnd(raw, open)
            if (close < 0) return null
            return field(raw.substring(open, close + 1), "label")?.takeIf { it.isNotBlank() }
        }

        /** Lit un champ texte dans un objet JSON simple. */
        private fun field(obj: String, key: String): String? {
            val marker = "\"$key\""
            var at = obj.indexOf(marker)
            if (at < 0) return null
            at = obj.indexOf(':', at + marker.length)
            if (at < 0) return null
            val rest = obj.substring(at + 1).trimStart()
            return if (rest.startsWith("\"")) jsonUnquote(rest) else null
        }

        /** Trouve la fin d'un objet JSON en tenant compte des textes entre guillemets. */
        private fun objectEnd(s: String, open: Int): Int {
            var depth = 0
            var inString = false
            var i = open
            while (i < s.length) {
                val c = s[i]
                if (inString) {
                    if (c == '\\') i++ else if (c == '"') inString = false
                } else when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i
                }
                i++
            }
            return -1
        }
    }
}
