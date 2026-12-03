/** Réglage de la voix (vitesse, hauteur, volume) selon l'émotion de la réponse. */
package com.geeui.voiceemo

/** Façon de parler pour une réponse : vitesse, hauteur et volume. La valeur 1 veut dire « inchangé ». */
data class Prosody(val speed: Float = 1f, val pitch: Float = 1f, val gain: Float = 1f) {
    /** Vrai si la voix n'est pas du tout modifiée. */
    val isNeutral: Boolean get() = speed == 1f && pitch == 1f && gain == 1f

    companion object {
        /** Voix sans accent : tout reste à 1. */
        val NEUTRAL = Prosody()
    }
}

/** Accent donné à la voix selon l'émotion retenue. L'écart par rapport à la voix normale est proportionnel à la certitude : en dessous de 0,45, on ne change rien. On reste vers ±15 %, au-delà la voix sonne artificielle. */
object EmotionProsody {
    /** Interrupteur général : le mettre à faux garde une voix plate, quelle que soit l'émotion. */
    @Volatile
    var enabled: Boolean = true

    /** Réglages de voix « à fond » pour chaque émotion (joie un peu plus rapide, tristesse plus lente et plus douce, etc.). */
    val TABLE: Map<Emotion, Prosody> = mapOf(
        Emotion.NEUTRAL to Prosody.NEUTRAL,
        Emotion.HAPPY to Prosody(speed = 1.08f, pitch = 1.06f, gain = 1.00f),
        Emotion.SAD to Prosody(speed = 0.90f, pitch = 0.94f, gain = 0.85f),
        Emotion.ANGRY to Prosody(speed = 1.06f, pitch = 0.98f, gain = 1.15f),
        Emotion.FEAR to Prosody(speed = 1.10f, pitch = 1.08f, gain = 0.95f),
        Emotion.SURPRISE to Prosody(speed = 1.05f, pitch = 1.10f, gain = 1.05f),
        // Slightly slower, a little quieter: a recoil, not the bite of angry.
        Emotion.DISGUST to Prosody(speed = 0.95f, pitch = 0.96f, gain = 0.90f),
    )

    /** Seuil en dessous duquel la voix reste plate. À 0,45, une voix juste assez sûre pour changer le visage fait aussi un peu varier le ton. */
    const val FLOOR = 0.45

    /** Calcule la force de l'accent : 0 au seuil, 1 quand on est pleinement sûr. */
    fun strength(score: Double): Float {
        val t = FLOOR
        return ((score - t) / (1.0 - t)).coerceIn(0.0, 1.0).toFloat()
    }

    /** Renvoie la voix (vitesse, hauteur, volume) à utiliser pour cette émotion et ce niveau de certitude. */
    fun of(emotion: Emotion, score: Double): Prosody {
        if (!enabled || emotion == Emotion.NEUTRAL) return Prosody.NEUTRAL
        val full = TABLE[emotion] ?: return Prosody.NEUTRAL
        val k = strength(score)
        if (k == 0f) return Prosody.NEUTRAL
        fun mix(v: Float) = 1f + (v - 1f) * k
        return Prosody(speed = mix(full.speed), pitch = mix(full.pitch), gain = mix(full.gain))
    }
}
