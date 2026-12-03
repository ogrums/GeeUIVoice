/** Visage montré au repos, éventuellement selon l'humeur du robot. */
package com.geeui.voice.bus

/** Visage affiché au repos (après une réplique, et sur l'écran inactif). Par défaut h0059 ; l'humeur envoyée par le sidecar peut en choisir un autre. Ce sont les vidéos de GeeUIFace. */
object RestFace {
    /** Correspondance entre une humeur (calme, content, triste…) et un numéro de visage. Une humeur inconnue reprend h0059. */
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
    /** Visage de repos en vigueur en ce moment. */
    var current: String = IDLE_FACE

    /** Renvoie le visage qui correspond à cette humeur, ou le visage neutre si elle est inconnue. */
    fun forMood(label: String): String = BY_MOOD[label.trim().lowercase()] ?: IDLE_FACE

    /** Vrai s'il s'agit du visage de repos simple, d'un visage de la rotation calme, ou du visage d'humeur actuel. */
    fun isRest(face: String): Boolean = face == IDLE_FACE || face == current || IdleFaces.isIdle(face)

    /** Vrai si l'humeur est la boucle calme par défaut, donc la rotation de visages calmes peut tourner. */
    fun isCalm(): Boolean = current == IDLE_FACE
}
