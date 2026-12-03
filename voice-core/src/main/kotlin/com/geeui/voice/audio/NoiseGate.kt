/** Filtre le bruit de fond devant le mot de réveil, pour ne pas écouter en permanence. */
package com.geeui.voice.audio

/** Barrière d'énergie devant l'écoute du mot de réveil. Un seuil fixe trop bas laissait presque tout passer (le micro du robot gonfle le bruit de la pièce). En mode automatique, le seuil suit le bruit ambiant : il baisse vite si ça s'apaise, monte lentement, et un son ne passe que s'il est nettement plus fort. Un ventilateur est appris en 1 à 2 minutes, sans rendre le mot de réveil inaudible. */
class NoiseGate(
    private val fixed: Int? = null,
    private val minGate: Int = 50,
    private val maxGate: Int = 300,
    private val factor: Double = 2.0,
) {
    /** Niveau de bruit de fond actuellement estimé. */
    var floor: Double = minGate.toDouble()
        private set

    /** Seuil à dépasser pour qu'un son soit envoyé au reconnaisseur. En mode fixe, c'est la valeur réglée ; en mode auto, c'est un multiple du bruit de fond, limité entre un minimum et un maximum. */
    val gate: Int
        get() = fixed ?: (floor * factor).toInt().coerceIn(minGate, maxGate)

    /** Dit si ce morceau d'audio doit être écouté pour le mot de réveil. En mode auto, met aussi à jour le bruit de fond (très peu pendant la parole, pour que « Hey Dobby » lui-même ne relève pas le seuil). */
    fun pass(rms: Double): Boolean {
        val open = rms >= gate
        if (fixed == null) {
            // Down fast, up slowly; while the gate is open (speech) almost not at all,
            // so « Hey Dobby » itself does not raise the gate.
            val k = when {
                rms < floor -> 0.2
                open -> 0.001
                else -> 0.01
            }
            floor += (rms - floor) * k
            if (floor < 1.0) floor = 1.0
        }
        return open
    }

    companion object {
        /** Lit le réglage : « auto » (défaut) ou un nombre fixe, par exemple « 50 ». */
        fun parse(raw: String?): NoiseGate {
            val v = raw?.trim()?.lowercase().orEmpty()
            val n = v.toIntOrNull()
            return if (n != null && n > 0) NoiseGate(fixed = n) else NoiseGate()
        }
    }
}
