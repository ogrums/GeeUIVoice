package com.geeui.voice.session

/** Setting follow_up_listen: how long the mic stays open after each reply of the robot. */
object FollowUpListen {
    const val DEFAULT = "8"
    const val MAX_S = 30

    /** Seconds from the setting, in ms. Blank or invalid = default (8 s); 0, off, non = disabled. */
    fun parseMs(raw: String?): Long {
        val s = raw?.trim()?.lowercase().orEmpty()
        if (s.isEmpty()) return DEFAULT.toLong() * 1000
        if (s in setOf("off", "non", "no", "false")) return 0L
        val n = s.replace(',', '.').toDoubleOrNull() ?: return DEFAULT.toLong() * 1000
        if (n <= 0.0) return 0L
        return (n.coerceAtMost(MAX_S.toDouble()) * 1000).toLong()
    }

    /** True if the reply ends with a question mark (only used for the log). */
    fun endsWithQuestion(answer: String): Boolean =
        answer.trimEnd().trimEnd('"', '»', ')', ']', ' ', '\u2026').let { it.endsWith("?") || it.endsWith("؟") }
}
