/** Speech-detector settings, in milliseconds, tuned for the robot microphone. */
package com.geeui.voice.audio

/** Default settings for the robot microphone (a little hiss). If the room triggers on its own, raise the threshold. If words are cut off, lengthen the end silence. If the reply comes late, shorten it. The moments just before the detected start are sent too, to keep the first syllable. */
data class VadConfig(
    val threshold: Int = 800,
    val startMs: Int = 80,
    val hangoverMs: Int = 600,
    val minSpeechMs: Int = 280,
    val maxSpeechMs: Int = 8_000,
    val preRollMs: Int = 400,
    val frameMs: Int = 20,
) {
    /** Builds the speech detector from these durations (converted into a number of 20 ms chunks). */
    fun toVad(): EnergyVad = EnergyVad(
        threshold = threshold,
        startFrames = frames(startMs),
        hangoverFrames = frames(hangoverMs),
        minSpeechFrames = frames(minSpeechMs),
        maxSpeechFrames = frames(maxSpeechMs),
        preRollFrames = (preRollMs / frameMs).coerceAtLeast(0),
    )

    /** Converts a duration into a number of audio chunks, at least 1. */
    private fun frames(ms: Int): Int = (ms / frameMs).coerceAtLeast(1)

    companion object {
        /** Reads the settings from the options (vad_threshold, vad_start_ms, and so on), or keeps the defaults. */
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
