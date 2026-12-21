/** At rest, fetches a sentence the sidecar wants spoken first (a reminder, a follow-up, and so on). */
package com.geeui.voice.session

import com.geeui.voice.engine.jsonUnquote

/** A sentence the sidecar wants the robot to say, with its id and its type. */
data class Initiative(val id: String, val kind: String, val text: String)

/** Slow mood snapshot parsed from the sidecar reply (label plus optional 0..1 axes). */
data class MoodVector(val label: String, val energy: Float, val valence: Float, val curiosity: Float)

/** At rest, asks the sidecar whether there is something to say first (a reminder, a follow-up). A network error does not interrupt anything: we simply say nothing this time. */
class InitiativePoller(
    private val fetch: () -> String?,
    private val ack: (id: String, status: String) -> Unit,
    private val idle: () -> Boolean,
    private val say: (String) -> Unit,
    private val onMood: (String) -> Unit = {},
    private val onMoodVector: (MoodVector) -> Unit = {},
) {
    /** Looks up an initiative, has it spoken, and marks it as handled. Returns the spoken item, or nothing. */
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
        parseMoodVector(raw)?.let { mv ->
            try {
                onMoodVector(mv)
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

    /** Tells the sidecar that the initiative was spoken (or dropped), without failing the turn on an error. */
    private fun safeAck(id: String, status: String) {
        try {
            ack(id, status)
        } catch (_: Exception) {
        }
    }

    companion object {
        /** Reads the list of initiatives in the sidecar reply, without a JSON library. */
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

        /** Reads the full slow mood vector (label + energy/valence/curiosity) when present in the sidecar reply. */
        fun parseMoodVector(raw: String): MoodVector? {
            val at = raw.indexOf("\"mood\"")
            if (at < 0) return null
            val open = raw.indexOf('{', at)
            if (open < 0) return null
            val close = objectEnd(raw, open)
            if (close < 0) return null
            val obj = raw.substring(open, close + 1)
            val label = field(obj, "label")?.takeIf { it.isNotBlank() } ?: return null
            val energy = numberField(obj, "energy") ?: return null
            val valence = numberField(obj, "valence") ?: return null
            val curiosity = numberField(obj, "curiosity") ?: return null
            return MoodVector(label, energy.coerceIn(0f, 1f), valence.coerceIn(0f, 1f), curiosity.coerceIn(0f, 1f))
        }

        /** Reads a numeric field in a simple JSON object. */
        private fun numberField(obj: String, key: String): Float? {
            val marker = "\"$key\""
            var at = obj.indexOf(marker)
            if (at < 0) return null
            at = obj.indexOf(':', at + marker.length)
            if (at < 0) return null
            val rest = obj.substring(at + 1).trimStart()
            var end = 0
            while (end < rest.length && (rest[end] in '0'..'9' || rest[end] == '.' || rest[end] == '-' || rest[end] == '+')) end++
            if (end == 0) return null
            return rest.substring(0, end).toFloatOrNull()
        }

        /** Reads the robot’s mood in the same reply, or nothing if the sidecar does not send one. */
        fun parseMood(raw: String): String? {
            val at = raw.indexOf("\"mood\"")
            if (at < 0) return null
            val open = raw.indexOf('{', at)
            if (open < 0) return null
            val close = objectEnd(raw, open)
            if (close < 0) return null
            return field(raw.substring(open, close + 1), "label")?.takeIf { it.isNotBlank() }
        }

        /** Reads a text field in a simple JSON object. */
        private fun field(obj: String, key: String): String? {
            val marker = "\"$key\""
            var at = obj.indexOf(marker)
            if (at < 0) return null
            at = obj.indexOf(':', at + marker.length)
            if (at < 0) return null
            val rest = obj.substring(at + 1).trimStart()
            return if (rest.startsWith("\"")) jsonUnquote(rest) else null
        }

        /** Finds the end of a JSON object, taking quoted texts into account. */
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
