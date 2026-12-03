/** Face shown at rest, optionally following the robot’s mood. */
package com.geeui.voice.bus

/** Face shown at rest (after a line, and on the idle screen). Default is h0059; the mood sent by the sidecar may pick another. These are GeeUIFace videos. */
object RestFace {
    /** Map from a mood (calm, happy, sad, and so on) to a face number. An unknown mood falls back to h0059. */
    val BY_MOOD = mapOf(
        "calme" to IDLE_FACE, // h0059 常规环, boucle neutre
        "content" to "h0060", // 笑容环, boucle sourire (pas h0063 回正黄)
        "joyeux" to "h0020", // 快乐, joie (h0006 est un rire en X, pas un sourire)
        "ennuye" to "h0042", // 左下斜, regard en bas à gauche (pas d'ennui dédié)
        "boudeur" to "h0058", // 皱眉环, boucle froncée (pas h0119 哭泣)
        "triste" to "h0010", // 哭泣1, larmes
        "fatigue" to "h0039", // 睡觉, yeux qui se ferment
    )

    @Volatile
    /** The rest face in effect right now. */
    var current: String = IDLE_FACE

    /** Returns the face that matches this mood, or the neutral face if it is unknown. */
    fun forMood(label: String): String = BY_MOOD[label.trim().lowercase()] ?: IDLE_FACE

    /** True if this is the plain rest face, a face from the calm rotation, or the current mood face. */
    fun isRest(face: String): Boolean = face == IDLE_FACE || face == current || IdleFaces.isIdle(face)

    /** True if the mood is the default calm loop, so the calm-face rotation may run. */
    fun isCalm(): Boolean = current == IDLE_FACE
}
