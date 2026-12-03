/** Quel mot de réveil peut ouvrir une conversation : Hi RUX, Hey Dobby, ou les deux. */
package com.geeui.voice.session

/** Mot de réveil autorisé sur le robot : celui d'origine (« Hi RUX »), le nôtre (« Hey Dobby »), ou les deux. */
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

/** Lit le réglage (hirux, dobby, ou les deux par défaut). */
fun parseWakeSource(raw: String?): WakeSource = when (
    raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')
) {
    "hirux", "hi-rux", "lex", "rux" -> WakeSource.HIRUX
    "dobby", "hey-dobby", "hé-dobby", "he-dobby" -> WakeSource.DOBBY
    else -> WakeSource.BOTH
}
