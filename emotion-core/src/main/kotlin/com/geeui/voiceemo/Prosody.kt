/** Voice settings (speed, pitch, volume) according to the emotion of the reply. */
package com.geeui.voiceemo

/** How to speak a reply: speed, pitch, and volume. The value 1 means “unchanged”. */
data class Prosody(val speed: Float = 1f, val pitch: Float = 1f, val gain: Float = 1f) {
    /** True if the voice is not changed at all. */
    val isNeutral: Boolean get() = speed == 1f && pitch == 1f && gain == 1f

    companion object {
        /** A flat voice: everything stays at 1. */
        val NEUTRAL = Prosody()
    }
}

/** How the voice is coloured by the chosen emotion. The change from the normal voice follows confidence: below 0.45, nothing changes. We stay around ±15%; beyond that the voice sounds fake. */
object EmotionProsody {
    /** Master switch: set it to false to keep a flat voice, whatever the emotion. */
    @Volatile
    var enabled: Boolean = true

    /** Full-strength voice settings for each emotion (happiness a little faster, sadness slower and softer, and so on). */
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

    /** Threshold below which the voice stays flat. At 0.45, a voice just sure enough to change the face also varies the tone a little. */
    const val FLOOR = 0.45

    /** Computes how strong the colouring is: 0 at the threshold, 1 when fully confident. */
    fun strength(score: Double): Float {
        val t = FLOOR
        return ((score - t) / (1.0 - t)).coerceIn(0.0, 1.0).toFloat()
    }

    /** Returns the voice (speed, pitch, volume) to use for this emotion and this confidence. */
    fun of(emotion: Emotion, score: Double): Prosody {
        if (!enabled || emotion == Emotion.NEUTRAL) return Prosody.NEUTRAL
        val full = TABLE[emotion] ?: return Prosody.NEUTRAL
        val k = strength(score)
        if (k == 0f) return Prosody.NEUTRAL
        fun mix(v: Float) = 1f + (v - 1f) * k
        return withEnergyBias(Prosody(speed = mix(full.speed), pitch = mix(full.pitch), gain = mix(full.gain)), moodEnergy)
    }

    /** Optional slow mood energy (0..1, 0.65 = neutral). Adds at most ±6% speed/pitch bias. */
    @Volatile
    var moodEnergy: Float = 0.65f

    /** Applies a gentle energy bias around 0.65 without changing a neutral setting. */
    fun withEnergyBias(base: Prosody, energy: Float): Prosody {
        val delta = (energy.coerceIn(0f, 1f) - 0.65f)
        if (kotlin.math.abs(delta) < 0.02f) return base
        val factor = (1f + delta * 0.15f).coerceIn(0.94f, 1.06f)
        return Prosody(
            speed = (base.speed * factor).coerceIn(0.85f, 1.18f),
            pitch = (base.pitch * (1f + (factor - 1f) * 0.6f)).coerceIn(0.90f, 1.15f),
            gain = base.gain,
        )
    }
}
