/** Finds the start and end of a spoken sentence in the microphone, so we know when to send the audio for transcription. */
package com.geeui.voice.audio

/** Splits speech on the robot (the transcription server does not do this). A sentence starts after a few slightly loud moments, and ends after a silence. The very first sounds, often too quiet, are still kept so the start of a word is not cut off. */
class EnergyVad(
    val threshold: Int = 600,
    private val startFrames: Int = 3,
    private val hangoverFrames: Int = 25,
    private val minSpeechFrames: Int = 12,
    private val maxSpeechFrames: Int = 400,
    private val preRollFrames: Int = 0,
) {
    private val speech = ArrayList<ShortArray>()
    /** The last moments before the sentence is declared started, so they can be stuck back on at the beginning. */
    private val recent = ArrayDeque<ShortArray>()
    private var preRoll = 0
    private var loudRun = 0
    private var quietRun = 0
    private var inSpeech = false

    /** Resets the detector, as if nothing had been heard yet. */
    fun reset() {
        speech.clear()
        recent.clear()
        preRoll = 0
        loudRun = 0
        quietRun = 0
        inSpeech = false
    }

    /** Adds a short microphone chunk (20 ms). Returns “sentence started”, “sentence ended” (with the audio), or “nothing new”. */
    fun push(frame: ShortArray): VadEvent {
        val loud = rms(frame) >= threshold
        if (!inSpeech) {
            recent.addLast(frame)
            while (recent.size > preRollFrames + startFrames) recent.removeFirst()
            if (!loud) {
                loudRun = 0
                return VadEvent.None
            }
            loudRun++
            if (loudRun < startFrames) return VadEvent.None
            inSpeech = true
            quietRun = 0
            preRoll = recent.size - loudRun
            speech.addAll(recent)
            recent.clear()
            return VadEvent.SpeechStart
        }
        speech.add(frame)
        if (loud) quietRun = 0 else quietRun++
        val tooLong = speech.size - preRoll >= maxSpeechFrames
        if (quietRun < hangoverFrames && !tooLong) return VadEvent.None
        val pcm = concat(speech)
        val longEnough = speech.size - preRoll >= minSpeechFrames
        reset()
        return if (longEnough) VadEvent.SpeechEnd(pcm) else VadEvent.None
    }

    /** Measures the volume of an audio chunk (an energy value). */
    private fun rms(frame: ShortArray): Int {
        if (frame.isEmpty()) return 0
        var acc = 0.0
        for (s in frame) acc += s * s.toDouble()
        return kotlin.math.sqrt(acc / frame.size).toInt()
    }

    /** Joins every chunk of a sentence end to end. */
    private fun concat(frames: List<ShortArray>): ShortArray {
        val n = frames.sumOf { it.size }
        val out = ShortArray(n)
        var at = 0
        for (f in frames) {
            f.copyInto(out, at)
            at += f.size
        }
        return out
    }
}

sealed class VadEvent {
    data object None : VadEvent()
    data object SpeechStart : VadEvent()
    data class SpeechEnd(val pcm: ShortArray) : VadEvent()
}
