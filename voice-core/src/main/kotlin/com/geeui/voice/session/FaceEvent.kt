/** History of faces shown during a turn, for test reports. */
package com.geeui.voice.session

import com.geeui.voice.bus.IDLE_FACE

/** A face change, with the time (in milliseconds since 1970). */
data class FaceEvent(val face: String, val atMs: Long) {
    /** Writes this event in a form that is easy to reread in a result file. */
    fun toJson(): String = """{"face":${q(face)},"at_ms":$atMs}"""
}

/** Emotion face shown while the robot was speaking: the last face that is not rest, before the return to calm. A turn with no emotion returns the rest face. */
fun faceDuringSpeech(events: List<FaceEvent>): String =
    events.lastOrNull { it.face.isNotBlank() && it.face != IDLE_FACE }?.face
        ?: events.lastOrNull { it.face.isNotBlank() }?.face.orEmpty()
