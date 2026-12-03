/** Comment la vidéo de repos est jouée à l'écran (en boucle, une fois, ou rejouée de temps en temps). */
package com.geeui.voice.bus

/** Façon de jouer le visage de repos sur notre écran. Le laisser tourner en boucle occupe le décodeur toute la journée (environ un quart d'un cœur du processeur). Avec replaySec = 0 et loop = false, on joue une fois et on garde la dernière image. */
data class IdleVideo(val loop: Boolean, val replaySec: Int = 0) {
    companion object {
        /** Jouer le visage de repos en boucle continue. */
        val LOOP = IdleVideo(loop = true)
        /** Le jouer une seule fois, puis garder la dernière image. */
        val ONCE = IdleVideo(loop = false)
        /** Choix du 14 novembre 2026 : une lecture toutes les 30 secondes. */
        val DEFAULT = IdleVideo(loop = false, replaySec = 30)

        /** Lit le réglage : un nombre de secondes entre deux lectures (minimum 10, défaut 30), « loop » pour la boucle, ou « once » pour une seule fois. */
        fun parse(raw: String?): IdleVideo {
            val v = raw?.trim()?.lowercase().orEmpty()
            if (v.isEmpty()) return DEFAULT
            v.toIntOrNull()?.let { return IdleVideo(loop = false, replaySec = it.coerceAtLeast(10)) }
            return when (v) {
                "once", "une", "1x", "still", "fixe" -> ONCE
                "loop", "boucle" -> LOOP
                else -> DEFAULT
            }
        }
    }
}
