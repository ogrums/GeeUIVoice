/** Filters background noise in front of the wake word, so we are not listening all the time. */
package com.geeui.voice.audio

/** An energy gate in front of wake-word listening. A fixed threshold that is too low let almost everything through (the robot microphone boosts room noise). In automatic mode, the threshold follows the background noise: it drops quickly if things quieten, rises slowly, and a sound only passes if it is clearly louder. A fan is learned in 1 to 2 minutes, without making the wake word inaudible. */
class NoiseGate(
    private val fixed: Int? = null,
    private val minGate: Int = 50,
    private val maxGate: Int = 300,
    private val factor: Double = 2.0,
) {
    /** The background noise level currently estimated. */
    var floor: Double = minGate.toDouble()
        private set

    /** Threshold a sound must pass to be sent to the recognizer. In fixed mode, this is the set value; in auto mode, it is a multiple of the background noise, limited between a minimum and a maximum. */
    val gate: Int
        get() = fixed ?: (floor * factor).toInt().coerceIn(minGate, maxGate)

    /** Says whether this audio chunk should be listened to for the wake word. In auto mode, it also updates the background noise (very little during speech, so “Hey Dobby” itself does not raise the threshold). */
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
        /** Reads the setting: “auto” (default) or a fixed number, for example “50”. */
        fun parse(raw: String?): NoiseGate {
            val v = raw?.trim()?.lowercase().orEmpty()
            val n = v.toIntOrNull()
            return if (n != null && n > 0) NoiseGate(fixed = n) else NoiseGate()
        }
    }
}
