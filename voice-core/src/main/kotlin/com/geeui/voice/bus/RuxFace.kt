/** Hook-up for the RuxFace vector face: who draws the face, which message to send, and how the mouth follows the voice. */
package com.geeui.voice.bus

import kotlin.math.log10
import kotlin.math.sqrt

/** Who draws the robot’s face. GEEUIFACE (default): the pre-recorded videos. RUXFACE: the vector face in the RuxFace app, driven by messages. If RuxFace is not installed, it falls back to the videos on its own. */
enum class FaceBackend {
    GEEUIFACE, RUXFACE;

    companion object {
        /** Reads the setting: ruxface, rux, gl, opengl, or vectoriel select RuxFace; everything else, including empty, selects GeeUIFace. */
        fun parse(raw: String?): FaceBackend = when (raw?.trim()?.lowercase()) {
            "ruxface", "rux", "gl", "opengl", "vector", "vectoriel" -> RUXFACE
            else -> GEEUIFACE
        }
    }
}

/** Messages the RuxFace app listens for (see its manual, Pilotage section). The hNNNN face numbers are the same as for GeeUIFace. */
object RuxFaceProtocol {
    /** Name of the RuxFace app on the robot. */
    const val PACKAGE = "com.ogrums.ruxface"
    /** RuxFace’s main screen, to bring to the front. */
    const val ACTIVITY = "com.ogrums.ruxface.MainActivity"
    /** Message to change the face or the state (an hNNNN number or a state id). */
    const val ACTION_STATE = "com.ogrums.ruxface.STATE"
    /** Message for how open the mouth is, from the voice volume (0 closed, 1 wide open). */
    const val ACTION_LEVEL = "com.ogrums.ruxface.LEVEL"
    /** Message to set the face in detail (eyes, mouth, an action such as a wink). */
    const val ACTION_PARAMS = "com.ogrums.ruxface.PARAMS"
    /** Message for the "photo taken" animation (mode begin, shot, end or single; see its manual). */
    const val ACTION_SHUTTER = "com.ogrums.ruxface.SHUTTER"
    /** Orthogonal eye-contact target (gx, gy in -1..1, ttl ms, optional micro). Ignored by older RuxFace versions. */
    const val ACTION_GAZE = "com.ogrums.ruxface.GAZE"
    /** Orthogonal slow mood vector (energy, valence, curiosity in 0..1). Ignored by older RuxFace versions. */
    const val ACTION_MOOD = "com.ogrums.ruxface.MOOD"
    /** Default validity of a gaze update before eyes return smoothly to center (ms). */
    const val GAZE_TTL_MS = 1500
    /** Interval between two mouth-volume sends while speaking (40 ms). */
    const val LEVEL_PERIOD_MS = 40L
    /** How long RuxFace keeps a mouth value if no new message arrives (160 ms). */
    const val LEVEL_HOLD_MS = 160
    /**
     * The face is sent again after this delay even if unchanged (RuxFace may have been restarted).
     * Every STATE re-applies the preset in RuxFace (`preset()` restarts its frame-rate ramp:
     * 60 img/s, then 30, then 20), so a resend every 5 s made the idle face change cadence
     * every 5 s. 30 s is enough to recover from a restart.
     */
    const val RESEND_MS = 30_000L
}

/** Computes the face to show for the dialogue step, as the app screen would, including the emotion that stays about 3 s after the sentence. Used when RuxFace is in front, not our screen. */
class FaceDirector(private val afterglowMs: Long = 3_000L) {
    private var speechEmotion = ""
    private var wasPlaying = false
    private var speechEndedAt = 0L
    private var spoke = false

    /** Returns the face for this moment (listen, wait, speak, emotion, rest). Avoids a brief flash back to the waiting face just after speech, for example if the reply arrives a little late or between two sentences. */
    fun next(mode: String, playing: Boolean, pose: String, rest: String, now: Long): String {
        val p = pose.ifBlank { rest }
        val face = dialogueFace(mode, playing, p)
        val dialogue = DialogueFaces
        if (playing && dialogue.isEmotion(p)) speechEmotion = p
        if (wasPlaying && !playing) speechEndedAt = now
        if (!wasPlaying && playing) speechEndedAt = 0L
        wasPlaying = playing
        if (playing) spoke = true
        if (mode == "hear" || mode == "think") spoke = false
        // "talk" with no clip playing after the robot already spoke (late answer callback,
        // gap between sentences): no flash back to the waiting face.
        val settled = if (spoke && !playing && mode == "talk" && face == dialogue.think)
            dialogueFace("idle", false, p) else face
        if (!dialogue.speakDuringTalk || speechEmotion.isBlank()) return settled
        if (mode == "hear" || mode == "think" || playing) return face
        if (speechEndedAt > 0L && now - speechEndedAt < afterglowMs) return speechEmotion
        if (speechEndedAt > 0L) speechEmotion = ""
        return settled
    }
}

/** Volume of a recorded sentence over time, to open the mouth: a value from 0 (closed) to 1 (wide open) at each moment. Silence stays near 0, a loud sound goes toward 1. */
class SpeechEnvelope private constructor(val levels: FloatArray, val windowMs: Int) {
    /** How open the mouth is at this moment of playback (0 before or after the sound). */
    fun at(positionMs: Int): Float {
        if (positionMs < 0) return 0f
        val i = positionMs / windowMs
        return if (i < levels.size) levels[i] else 0f
    }

    /** Total duration of the sound, in milliseconds. */
    val durationMs: Int get() = levels.size * windowMs

    companion object {
        /** Computes the envelope from raw 16-bit sound. If the file has several channels, the first is enough for the mouth. */
        fun fromPcm16(pcm: ByteArray, rate: Int, channels: Int, windowMs: Int = 40,
                      floorDb: Double = -45.0, topDb: Double = -12.0): SpeechEnvelope {
            val frame = 2 * channels.coerceAtLeast(1)
            val perWin = (rate.coerceAtLeast(1) * windowMs / 1000).coerceAtLeast(1)
            val frames = pcm.size / frame
            val n = (frames + perWin - 1) / perWin
            val out = FloatArray(n)
            for (w in 0 until n) {
                var sum = 0.0; var count = 0
                val end = minOf(frames, (w + 1) * perWin)
                for (f in w * perWin until end) {
                    val at = f * frame   // first channel is enough for a mouth
                    val s = ((pcm[at + 1].toInt() shl 8) or (pcm[at].toInt() and 0xff)).toShort().toDouble() / 32768.0
                    sum += s * s; count++
                }
                val rms = if (count > 0) sqrt(sum / count) else 0.0
                val db = if (rms > 1e-9) 20.0 * log10(rms) else -120.0
                out[w] = ((db - floorDb) / (topDb - floorDb)).coerceIn(0.0, 1.0).toFloat()
            }
            return SpeechEnvelope(out, windowMs)
        }

        /** Computes the envelope from a 16-bit WAV file. Returns nothing for another format (mp3, and so on). */
        fun fromWav(bytes: ByteArray, windowMs: Int = 40): SpeechEnvelope? {
            if (bytes.size < 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
            fun le16(at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
            fun le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
            var at = 12
            var channels = 1; var rate = 0; var bits = 0; var format = 0
            while (at + 8 <= bytes.size) {
                val id = String(bytes, at, 4, Charsets.US_ASCII)
                val size = le32(at + 4)
                val body = at + 8
                if (id == "fmt " && body + 16 <= bytes.size) {
                    format = le16(body); channels = le16(body + 2); rate = le32(body + 4); bits = le16(body + 14)
                } else if (id == "data") {
                    if (format != 1 || bits != 16 || rate <= 0) return null
                    val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
                    return fromPcm16(bytes.copyOfRange(body, end), rate, channels, windowMs)
                }
                if (size < 0) return null
                at = body + size + (size and 1)
            }
            return null
        }
    }
}
