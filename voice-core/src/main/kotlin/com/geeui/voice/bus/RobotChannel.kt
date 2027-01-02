/** Protocol P2 handler for robot-ws commands, including fine RuxFace expression parameters. */
package com.geeui.voice.bus

/** One validated command received from the sidecar over robot-ws. */
data class RobotOrder(
    val id: String?,
    val action: String,
    val fields: Map<String, String> = emptyMap(),
    val paramsJson: String? = null,
    val holdMs: Int? = null,
    val needsConfirm: Boolean = false,
)

/** Outcome of parsing one incoming server-to-robot JSON message. */
sealed class RobotFrame {
    data class Command(val order: RobotOrder) : RobotFrame()
    data class Speak(val text: String, val emotion: String) : RobotFrame()
    data class Unknown(val raw: String) : RobotFrame()
}

/** Validates and executes robot-ws commands against a RobotBus. */
object RobotChannel {
    private val KNOWN_ACTIONS = setOf("expression", "motor", "light", "antenna", "display", "photo", "volume")
    private val CONFIRM_MOTORS = setOf("forward", "back", "home")
    private val MOTOR_CODES = mapOf("forward" to 98, "back" to 64, "stop" to 0)
    private val FACE_CODE = Regex("^h\\d{4}$")

    private val FLOAT_BOUNDS = mapOf(
        "eyeL" to (0.0 to 1.0),
        "eyeR" to (0.0 to 1.0),
        "blush" to (0.0 to 1.0),
        "lookX" to (-1.0 to 1.0),
        "lookY" to (-1.0 to 1.0),
        "mouthOpen" to (0.0 to 1.2),
        "mouthSmile" to (-1.0 to 1.0),
        "mouthW" to (0.2 to 1.5),
        "happy" to (0.0 to 1.0),
        "brows" to (0.0 to 1.0),
        "level" to (0.0 to 1.0),
    )
    private val ALLOWED_MOUTHS = setOf(
        "neutral", "smile", "grin", "o", "sad", "flat", "small", "yawn",
        "closed", "open", "wide", "round", "fv", "silence",
    )
    private val ALLOWED_ACTIONS = setOf("yawn", "wink", "wink_left", "blink", "raise")

    /** Parse one JSON text frame from the sidecar into a typed RobotFrame. */
    fun parseServerFrame(raw: String): RobotFrame {
        val obj = parseFlatObject(raw) ?: return RobotFrame.Unknown(raw)
        return when (obj["type"]) {
            "speak" -> RobotFrame.Speak(
                text = obj["text"].orEmpty(),
                emotion = obj["emotion"]?.lowercase()?.ifBlank { "neutral" } ?: "neutral",
            )
            "command" -> {
                val action = obj["action"]?.lowercase().orEmpty()
                val fields = linkedMapOf<String, String>()
                for (k in listOf("code", "cmd", "color", "text", "on", "angle", "duration_ms")) {
                    obj[k]?.let { fields[k] = if (k == "text") it else it.lowercase() }
                }
                val holdMs = obj["hold_ms"]?.toIntOrNull()
                val paramsRaw = extractObjectField(raw, "params")
                val confirm = obj["needs_confirm"] == "true" ||
                    (action == "motor" && fields["cmd"] in CONFIRM_MOTORS)
                RobotFrame.Command(
                    RobotOrder(
                        id = obj["id"],
                        action = action,
                        fields = fields,
                        paramsJson = paramsRaw,
                        holdMs = holdMs,
                        needsConfirm = confirm,
                    ),
                )
            }
            else -> RobotFrame.Unknown(raw)
        }
    }

    /** Check and sanitize a params JSON object, merging optional hold_ms for RuxFace. Returns null if invalid. */
    fun sanitizeParamsJson(paramsRaw: String, holdMs: Int?): String? {
        val map = parseFlatObject(paramsRaw) ?: return null
        if (map.isEmpty()) return null
        if (holdMs != null && holdMs !in 0..10_000) return null
        val out = ArrayList<String>()
        for ((key, value) in map) {
            val bounds = FLOAT_BOUNDS[key]
            if (bounds != null) {
                val num = value.toDoubleOrNull() ?: return null
                if (num < bounds.first || num > bounds.second) return null
                out += "\"$key\":$num"
            } else if (key == "mouth") {
                val v = value.lowercase()
                if (v !in ALLOWED_MOUTHS) return null
                out += "\"mouth\":\"$v\""
            } else if (key == "action") {
                val v = value.lowercase()
                if (v !in ALLOWED_ACTIONS) return null
                out += "\"action\":\"$v\""
            } else if (key == "preset") {
                val v = value.lowercase()
                if (!v.matches(Regex("^[a-z0-9_]{1,24}$"))) return null
                out += "\"preset\":\"$v\""
            } else {
                return null
            }
        }
        if (holdMs != null && holdMs > 0) {
            out += "\"hold_ms\":$holdMs"
        }
        return "{" + out.joinToString(",") + "}"
    }

    /** Execute a validated command on the robot bus. Returns false if rejected or invalid. */
    fun execute(order: RobotOrder, bus: RobotBus, charging: Boolean = false): Boolean {
        if (order.action !in KNOWN_ACTIONS) return false
        if (charging && order.action == "motor" && order.fields["cmd"] != "stop") return false
        return when (order.action) {
            "expression" -> {
                val code = order.fields["code"]
                val hasCode = code != null && FACE_CODE.matches(code)
                if (code != null && !hasCode) return false
                val cleanParams = order.paramsJson?.let { sanitizeParamsJson(it, order.holdMs) }
                if (order.paramsJson != null && cleanParams == null) return false
                if (!hasCode && cleanParams == null) return false
                if (hasCode) bus.showFace(code!!)
                if (cleanParams != null) bus.showFaceParams(cleanParams)
                true
            }
            "motor" -> when (val cmd = order.fields["cmd"]) {
                "forward", "back", "stop" -> {
                    val number = MOTOR_CODES[cmd] ?: return false
                    bus.controlMotion(number, 1, 3)
                    true
                }
                "home" -> {
                    bus.speechCmd("goHome", "")
                    true
                }
                else -> false
            }
            "light" -> {
                if (order.fields["on"] == "false") {
                    bus.antennaLight(false, 0)
                    true
                } else {
                    val color = lightId(order.fields["color"]?.uppercase()) ?: return false
                    bus.antennaLight(true, color)
                    true
                }
            }
            "antenna" -> {
                val angle = order.fields["angle"]?.toIntOrNull()
                if (angle == null || angle !in 0..180) false
                else {
                    bus.ears(3, 1, 400, angle)
                    true
                }
            }
            "display" -> {
                val text = order.fields["text"]
                if (text.isNullOrBlank()) false
                else {
                    bus.speechCmd("display", text)
                    true
                }
            }
            "photo" -> {
                bus.speechCmd("takePhoto", "")
                true
            }
            "volume" -> when (order.fields["cmd"]) {
                "up" -> { bus.speechCmd("volumeUp", ""); true }
                "down" -> { bus.speechCmd("volumeDown", ""); true }
                else -> false
            }
            else -> false
        }
    }

    /** Build a JSON ack frame for the sidecar. */
    fun ackJson(id: String?, ok: Boolean, error: String? = null): String {
        val safeId = escapeJson(id.orEmpty())
        return if (error.isNullOrBlank()) {
            """{"type":"ack","id":"$safeId","ok":$ok}"""
        } else {
            val safeErr = escapeJson(error.take(200))
            """{"type":"ack","id":"$safeId","ok":$ok,"error":"$safeErr"}"""
        }
    }

    /** Build a JSON status frame announcing the robot's readiness to the sidecar. */
    fun statusJson(face: String = "h0059", motorReady: Boolean = true): String {
        val safeFace = if (FACE_CODE.matches(face)) face else "h0059"
        return """{"type":"status","face":"$safeFace","motor_ready":$motorReady}"""
    }

    /** Escape quotes and control characters for safe JSON string encoding. */
    private fun escapeJson(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    /** Extract a nested JSON object value for a named key, or null if absent. */
    internal fun extractObjectField(raw: String, key: String): String? {
        val needle = "\"$key\""
        val idx = raw.indexOf(needle)
        if (idx < 0) return null
        var i = idx + needle.length
        while (i < raw.length && (raw[i].isWhitespace() || raw[i] == ':')) i++
        if (i >= raw.length || raw[i] != '{') return null
        var depth = 0
        var inStr = false
        var esc = false
        val start = i
        while (i < raw.length) {
            val ch = raw[i]
            if (inStr) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == '"') inStr = false
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return raw.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    /** Parse top-level string/number/boolean properties of a JSON object without external libraries. */
    internal fun parseFlatObject(raw: String): Map<String, String>? {
        val s = raw.trim()
        if (!s.startsWith("{") || !s.endsWith("}")) return null
        val out = linkedMapOf<String, String>()
        var i = 1
        val n = s.length - 1
        while (i < n) {
            while (i < n && (s[i].isWhitespace() || s[i] == ',')) i++
            if (i >= n) break
            if (s[i] != '"') return null
            val (key, afterKey) = readJsonString(s, i) ?: return null
            i = afterKey
            while (i < n && s[i].isWhitespace()) i++
            if (i >= n || s[i] != ':') return null
            i++
            while (i < n && s[i].isWhitespace()) i++
            if (i >= n) return null
            when (s[i]) {
                '"' -> {
                    val (v, next) = readJsonString(s, i) ?: return null
                    out[key] = v
                    i = next
                }
                '{', '[' -> {
                    val next = skipComposite(s, i) ?: return null
                    i = next
                }
                else -> {
                    val start = i
                    while (i < n && s[i] != ',' && !s[i].isWhitespace()) i++
                    val token = s.substring(start, i)
                    if (token != "null") out[key] = token
                }
            }
        }
        return out
    }

    /** Read one quoted JSON string starting at s[start] == '"'. */
    private fun readJsonString(s: String, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val ch = s[i++]
            if (ch == '"') return sb.toString() to i
            if (ch == '\\') {
                if (i >= s.length) return null
                when (val e = s[i++]) {
                    '"', '\\', '/' -> sb.append(e)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(e)
                }
            } else {
                sb.append(ch)
            }
        }
        return null
    }

    /** Skip over a nested JSON object or array while parsing top-level keys. */
    private fun skipComposite(s: String, start: Int): Int? {
        var depth = 0
        var inStr = false
        var esc = false
        var i = start
        while (i < s.length) {
            val ch = s[i++]
            if (inStr) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == '"') inStr = false
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '{', '[' -> depth++
                    '}', ']' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return null
    }
}
