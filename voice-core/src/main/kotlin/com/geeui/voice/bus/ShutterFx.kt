/** The "photo taken" animation of RuxFace (camera shutter): setting, timing, and the short moments when the microphone must ignore the click sound. */
package com.geeui.voice.bus

/** Which shutter sound goes with the animation. OFF (default) = no animation at all, nothing is sent to RuxFace. VIDEO = the closing sound then a click for each photo. IA = the short AI-made click. */
enum class ShutterFx(val sound: String) {
    OFF("off"), VIDEO("video"), IA("ia");

    companion object {
        /** Reads the setting: video or on selects VIDEO, ia or ai selects IA; everything else, including empty, is OFF. */
        fun parse(raw: String?): ShutterFx = when (raw?.trim()?.lowercase()) {
            "video", "on", "true", "yes" -> VIDEO
            "ia", "ai" -> IA
            else -> OFF
        }
    }
}

/** Timing of the shutter animation. The values come from the RuxFace measurements on the robot (PROPOSITION-animation-objectif.md, v6). */
object ShutterTiming {
    /** Closing sound at the start (video sound), in milliseconds. */
    const val VIDEO_ARM_MS = 275L
    /** Click for each photo (video sound), in milliseconds. */
    const val VIDEO_CLICK_MS = 362L
    /** Delay between RuxFace starting a sound and the speaker really playing it (about 80 ms on the robot). */
    const val OUTPUT_LATENCY_MS = 80L
    /** The microphone ignores the closing sound at the start: 275 + 80 = 355 ms (video sound). */
    const val MIC_MUTE_VIDEO_ARM_MS = 355L
    /** The microphone ignores each click: 362 + 80 = 442 ms (video sound). */
    const val MIC_MUTE_VIDEO_SHOT_MS = 442L
    /** The microphone ignores the short AI click: 150 + 80 = 230 ms (IA sound, one per photo, nothing at the start). */
    const val MIC_MUTE_MS = 230L
    /** Seconds counted down (3, 2, 1) before the first photo of "Retiens mon visage". */
    const val COUNTDOWN_S = 3
    /** From the start message to the first photo: the countdown plus the 0.45 s it takes the eyes to become the shutter icon. */
    const val FIRST_SHOT_DELAY_MS = 3_450L
    /** Time between two photos of "Retiens mon visage" (the animation draws one dot every 0.8 s). */
    const val SHOT_GAP_MS = 800L
}

/**
 * Remembers until when the microphone must ignore what it hears because the shutter sound is playing
 * (`sfxUntil`, in wall-clock milliseconds). The loop reads it with [muted]; the link to RuxFace moves it
 * forward each time it starts the animation or tells it a photo was taken.
 */
class SfxMute {
    /** Wall-clock time (ms) until which the microphone is ignored. 0 = not muted. */
    @Volatile var sfxUntil: Long = 0L
        private set

    /** The animation starts at [now]: the closing sound (video sound only) plays. */
    fun arm(now: Long, fx: ShutterFx) = extend(now + armMs(fx))

    /** A photo is taken at [now]: its click plays. */
    fun shot(now: Long, fx: ShutterFx) = extend(now + shotMs(fx))

    /** True while the sound plays (so the microphone has to ignore it). */
    fun muted(now: Long): Boolean = now < sfxUntil

    /** Forgets everything (the loop stops). */
    fun clear() { sfxUntil = 0L }

    @Synchronized private fun extend(until: Long) { if (until > sfxUntil) sfxUntil = until }

    companion object {
        /** Milliseconds of microphone mute for the closing sound at the start. */
        fun armMs(fx: ShutterFx): Long = when (fx) {
            ShutterFx.VIDEO -> ShutterTiming.MIC_MUTE_VIDEO_ARM_MS
            else -> 0L
        }

        /** Milliseconds of microphone mute for the click of one photo. */
        fun shotMs(fx: ShutterFx): Long = when (fx) {
            ShutterFx.VIDEO -> ShutterTiming.MIC_MUTE_VIDEO_SHOT_MS
            ShutterFx.IA -> ShutterTiming.MIC_MUTE_MS
            ShutterFx.OFF -> 0L
        }
    }
}
