/** Alternance facultative de visages calmes au repos (désactivée par défaut, car changer de vidéo peut figer l'écran). */
package com.geeui.voice.bus

/** Peut faire défiler des visages calmes au repos (h0135 à h0175). C'est éteint par défaut : sur ce robot, changer de vidéo trop souvent peut planter le décodeur et figer l'écran. On le réactive avec idle_faces=on, en laissant assez de temps entre deux changements. */
object IdleFaces {
    /** Délai minimal sûr entre deux changements de visage au repos, en secondes (60). */
    const val MIN_SECONDS = 60
    /** Délai maximal tiré au hasard entre deux visages, en secondes (120). */
    const val MAX_SECONDS = 120
    /** Délai moyen par défaut, en secondes (90). */
    const val DEFAULT_SECONDS = 90

    /** Visages de la plage h0135–h0175 qu'on n'utilise pas au repos (stupéfaction, grands yeux, réflexion). */
    val EXCLUDED = mapOf(
        "h0142" to "Stupéfaction",
        "h0148" to "Stupéfaction 2",
        "h0149" to "Réfléchit un peu",
        "h0170" to "Réflexion",
        "h0157" to "Yeux écarquillés",
        "h0158" to "Regard les yeux écarquillés",
        "h0160" to "Grands yeux écarquillés",
        "h0164" to "Grands yeux écarquillés 2",
        "h0172" to "Yeux écarquillés 4",
    )

    /** Liste intégrée des visages calmes : h0135 à h0175, moins ceux exclus. */
    val DEFAULT = (135..175).map { "h${it.toString().padStart(4, '0')}" }.filter { it !in EXCLUDED }

    /** Vrai si ce visage fait partie de la liste calme intégrée. */
    fun isIdle(face: String): Boolean = face in DEFAULT

    /** Lit le réglage : vide, off ou h0059 = désactivé ; on/auto = liste intégrée ; sinon une liste de codes hNNNN (même s'ils étaient exclus). */
    fun parseList(raw: String?): List<String> {
        val trimmed = raw?.trim().orEmpty()
        val key = trimmed.lowercase()
        if (trimmed.isEmpty() || key in setOf("off", "0", "false", "non", "none", "h0059", "0059")) {
            return emptyList()
        }
        if (key in setOf("on", "auto", "default")) return DEFAULT
        val ids = trimmed.split(Regex("[,;\\s]+")).mapNotNull { token ->
            val id = DialogueFaces.parseId(token, "")
            id.takeIf { it.isNotEmpty() }
        }.distinct()
        return ids
    }

    /** Lit l'intervalle. Vide = défaut. Un nombre jusqu'à 180 est en secondes, au-delà en millisecondes. Toujours borné entre 60 et 180 secondes. */
    fun parseInterval(raw: String?): Long {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return 0L
        val n = trimmed.toLongOrNull() ?: return 0L
        val ms = if (n <= 180L) n * 1000L else n
        return ms.coerceIn(MIN_SECONDS * 1000L, 180_000L)
    }

    /** Prochain délai d'attente avant de changer de visage, en millisecondes. */
    fun nextDelayMs(
        configured: Long,
        random: () -> Int = { java.util.Random().nextInt(MAX_SECONDS - MIN_SECONDS + 1) },
    ): Long {
        if (configured > 0L) return configured.coerceAtLeast(MIN_SECONDS * 1000L)
        return (MIN_SECONDS + random()) * 1000L
    }

    /** Choisit le prochain visage dans la liste, en évitant de répéter le visage actuel s'il y en a au moins deux. */
    fun next(current: String, list: List<String>, random: (Int) -> Int = { java.util.Random().nextInt(it) }): String {
        if (list.isEmpty()) return IDLE_FACE
        if (list.size == 1) return list[0]
        val choices = list.filter { it != current }
        if (choices.isEmpty()) return list[0]
        return choices[random(choices.size)]
    }
}
