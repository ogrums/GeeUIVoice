/** Which wake word can open a conversation: Hi RUX, Hey Dobby, or both. */
package com.geeui.voice.session

/** Wake word allowed on the robot: the original one (“Hi RUX”), ours (“Hey Dobby”), or both. */
enum class WakeSource {
    /** Stock Lex « Hi RUX » only. */
    HIRUX,
    /** Our Vosk « Hey Dobby » only. */
    DOBBY,
    /** Both, either one starts a conversation. */
    BOTH,
}

fun WakeSource.usesHirux(): Boolean = this == WakeSource.HIRUX || this == WakeSource.BOTH

fun WakeSource.usesDobby(): Boolean = this == WakeSource.DOBBY || this == WakeSource.BOTH

/** Reads the setting (hirux, dobby, or both by default). */
fun parseWakeSource(raw: String?): WakeSource = when (
    raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')
) {
    "hirux", "hi-rux", "lex", "rux" -> WakeSource.HIRUX
    "dobby", "hey-dobby", "hé-dobby", "he-dobby" -> WakeSource.DOBBY
    else -> WakeSource.BOTH
}
