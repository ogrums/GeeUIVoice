/** How the rest video is played on screen (looping, once, or replayed from time to time). */
package com.geeui.voice.bus

/** How the rest face is played on our screen. Leaving it looping keeps the decoder busy all day (about a quarter of one processor core). With replaySec = 0 and loop = false, it plays once and holds the last image. */
data class IdleVideo(val loop: Boolean, val replaySec: Int = 0) {
    companion object {
        /** Play the rest face in a continuous loop. */
        val LOOP = IdleVideo(loop = true)
        /** Play it once, then hold the last image. */
        val ONCE = IdleVideo(loop = false)
        /** Choice of 14 November 2026: one playback every 30 seconds. */
        val DEFAULT = IdleVideo(loop = false, replaySec = 30)

        /** Reads the setting: a number of seconds between plays (minimum 10, default 30), “loop” for a continuous loop, or “once” for a single play. */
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
