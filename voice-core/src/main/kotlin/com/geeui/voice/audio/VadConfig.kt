/** Réglages du détecteur de parole, exprimés en millisecondes, adaptés au micro du robot. */
package com.geeui.voice.audio

/** Réglages par défaut pour le micro du robot (un peu de souffle). Si la pièce déclenche toute seule, on augmente le seuil. Si les mots sont coupés, on allonge le silence de fin. Si la réponse tarde, on le raccourcit. Les instants juste avant le début détecté sont aussi envoyés, pour garder la première syllabe. */
data class VadConfig(
    val threshold: Int = 800,
    val startMs: Int = 80,
    val hangoverMs: Int = 600,
    val minSpeechMs: Int = 280,
    val maxSpeechMs: Int = 8_000,
    val preRollMs: Int = 400,
    val frameMs: Int = 20,
) {
    /** Construit le détecteur de parole à partir de ces durées (converties en nombre de morceaux de 20 ms). */
    fun toVad(): EnergyVad = EnergyVad(
        threshold = threshold,
        startFrames = frames(startMs),
        hangoverFrames = frames(hangoverMs),
        minSpeechFrames = frames(minSpeechMs),
        maxSpeechFrames = frames(maxSpeechMs),
        preRollFrames = (preRollMs / frameMs).coerceAtLeast(0),
    )

    /** Convertit une durée en nombre de morceaux audio, au moins 1. */
    private fun frames(ms: Int): Int = (ms / frameMs).coerceAtLeast(1)

    companion object {
        /** Lit les réglages depuis les options (vad_threshold, vad_start_ms, etc.), ou garde les valeurs par défaut. */
        fun from(values: Map<String, String?>): VadConfig {
            val base = VadConfig()
            return base.copy(
                threshold = values["vad_threshold"]?.toIntOrNull() ?: base.threshold,
                startMs = values["vad_start_ms"]?.toIntOrNull() ?: base.startMs,
                hangoverMs = values["vad_hangover_ms"]?.toIntOrNull() ?: base.hangoverMs,
                minSpeechMs = values["vad_min_ms"]?.toIntOrNull() ?: base.minSpeechMs,
                maxSpeechMs = values["vad_max_ms"]?.toIntOrNull() ?: base.maxSpeechMs,
                preRollMs = values["vad_preroll_ms"]?.toIntOrNull() ?: base.preRollMs,
            )
        }
    }
}
