/** The robot “bus”: commands to speak, move, change face, move the ears, and turn on the antenna. */
package com.geeui.voice.bus

import com.geeui.voiceemo.SdkPose

/** What the robot can do on request (speech, motion, face, ears, light). In real use, the Android app sends these orders to the robot service. In tests, a recorder (RecordingBus) is used. */
interface RobotBus {
    /** Sends an internal command (volume, photo, restart, open an app, and so on). */
    fun speechCmd(command: String, data: String)
    /** Has the robot say a text with its built-in voice (not our usual speech synthesis). */
    fun speakText(text: String)
    /** Starts a body motion (walk forward, a gesture, and so on), with a number, a step count, and a speed. */
    fun controlMotion(number: Int, step: Int, speed: Int)
    /** Shows a face, identified by its code (for example h0059). */
    fun showFace(faceId: String)
    /** Sends fine RuxFace parameters (eyes, blush, look, mouth, action) as a JSON string. */
    fun showFaceParams(paramsJson: String) {}
    /** Moves the ears: gesture type, steps, speed, and angle. */
    fun ears(cmd: Int, step: Int, speedMs: Int, angle: Int)
    /** Turns the antenna light on or off, with a numbered colour. */
    fun antennaLight(on: Boolean, color: Int)
}

/** Turns a colour name (RED, BLUE, PURPLE, and so on) into a number the robot understands, or nothing if the name is unknown. */
fun lightId(name: String?): Int? = when (name) {
    "RED" -> 1
    "GREEN" -> 2
    "BLUE" -> 3
    "ORANGE" -> 4
    "WHITE" -> 5
    "YELLOW" -> 6
    "PURPLE" -> 7
    "CYAN" -> 8
    "BLACK" -> 9
    else -> null
}

/** Face, ears, antenna light, and the emotion gesture. Neutral turns the light off and does not step. */
fun RobotBus.applyPose(pose: SdkPose) {
    showFace(pose.faceId)
    ears(pose.earCmd, pose.earStep, pose.earSpeedMs, pose.earAngle)
    val color = lightId(pose.light)
    if (color == null) antennaLight(false, 0) else antennaLight(true, color)
    val action = pose.action
    if (action != null) controlMotion(action, 1, 3)
}

/** How long the pose stays visible after the sentence ends, before returning to rest. This is a short tail (0.8 s), not a 3 s hold. */
object PoseTiming {
    /** Wait after the sentence before returning to rest, in milliseconds (800). */
    const val REST_AFTER_MS = 800L
}
/** Motion 0 is AT+MOVEW,0 (立正). The rest face is RestFace.current (h0059, or the robot mood). Angle 0 is rewritten to 90, so the ears come back to 15. */
fun RobotBus.standAtAttention() {
    showFace(RestFace.current)
    antennaLight(false, 0)
    ears(3, 1, 400, 15)
    controlMotion(0, 1, 1)
}

/** Prepares the JSON message that GeeUIFace and the task service accept to change the face. */
fun faceCommand(id: String): String =
    """{"face":"$id","filePrefix":null,"times":null,"desc":null,"id":0,"is24HourGesture":false}"""

/** Path of the face video inside our app. These files are not visible as-is on the robot’s disk. */
fun bundledFace(id: String) = "video/$id.mp4"

/** Default rest face (h0059). */
const val IDLE_FACE = "h0059"

/** Listening face (h0347), the original assistant’s face at the start of a sentence. It is in the robot’s GeeUIFace app, not in the public list h0001–h0302. */
const val LISTEN_FACE = "h0347"
/** Waiting face (h0242) while the sentence is sent to transcription and chat. There is no separate “thinking” step. */
const val BACKEND_FACE = "h0242"
/** Another name for the waiting face (BACKEND_FACE), so think_face settings still work. */
const val THINK_FACE = BACKEND_FACE
/** Speaking face (h0292): the eyes and a moving mouth. */
const val SPEAK_FACE = "h0292"
/**
 * « J'ai entendu » : shown at the wake word, until the microphone really captures (then [LISTEN_FACE]).
 * h0046 = surprise (RuxFace: wide eyes, open mouth, clearly unlike the smiling listen face).
 */
const val ATTENTION_FACE = "h0046"

/** Dialogue face numbers, configurable (listen, wait, speak). Defaults are h0347, h0242, and h0292. */
object DialogueFaces {
    @Volatile var listen: String = LISTEN_FACE
    @Volatile var think: String = THINK_FACE
    @Volatile var speak: String = SPEAK_FACE
    @Volatile var attention: String = ATTENTION_FACE
    /**
     * True from the wake word until the recorder really delivers audio: the "hear" mode then
     * shows [attention] instead of [listen], so the listen face means « I am listening now ».
     */
    @Volatile var awaitingMic: Boolean = false
    /** talk_face=speak (default): mouth clip while speaking. false = talk_face=emotion. */
    @Volatile var speakDuringTalk: Boolean = true

    fun reset() {
        listen = LISTEN_FACE
        think = THINK_FACE
        speak = SPEAK_FACE
        attention = ATTENTION_FACE
        awaitingMic = false
        speakDuringTalk = true
    }

    /** True if this face is a reply emotion, and not a rest, listening, or waiting face. */
    fun isEmotion(pose: String): Boolean =
        pose.isNotBlank() && !RestFace.isRest(pose) && pose != listen && pose != think && pose != attention

    /** Reads the setting: “speak” (default, the mouth during the sentence) or “emotion” (the emotion during the sentence). */
    fun parseTalkFace(raw: String?): Boolean =
        raw?.trim()?.lowercase() !in setOf("emotion", "émotion", "emo")

    /** Reads a face number (h0180, H0180, or 0180). An unknown value keeps the fallback that was provided. */
    fun parseId(raw: String?, fallback: String): String {
        val trimmed = raw?.trim()?.lowercase().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val id = if (trimmed.startsWith("h")) trimmed else "h$trimmed"
        return if (id.matches(Regex("h\\d{4}"))) id else fallback
    }
}

/** Which face to show on screen for the step (listen, wait, speak, rest) and whether the robot is talking. The same decision is sent to the robot, even if our screen is not in front. An emotion wins over the mouth if that mode was chosen. After the sentence, the emotion stays until the return to rest. A flash of the waiting face when coming back to calm is avoided. */
fun dialogueFace(mode: String, playing: Boolean, pose: String): String {
    // The listen / backend clips are states, not emotions: they must not stay on while speaking.
    val emotion = DialogueFaces.isEmotion(pose)
    // talk_face=speak (default): the mouth clip while the robot speaks, emotion after it.
    // talk_face=emotion: the answer's emotion face replaces the mouth.
    val emotionWhileTalking = emotion && !DialogueFaces.speakDuringTalk
    return when {
        playing -> if (emotionWhileTalking) pose else DialogueFaces.speak
        mode == "talk" && emotionWhileTalking -> pose
        mode == "hear" -> if (DialogueFaces.awaitingMic) DialogueFaces.attention else DialogueFaces.listen
        mode == "think" || mode == "talk" -> DialogueFaces.think
        // Back at rest the pose can still be the listen / backend clip for a moment
        // (mode changes before the rest face is recorded): show the rest face, not a flash of h0242.
        pose == DialogueFaces.listen || pose == DialogueFaces.think -> RestFace.current
        else -> pose
    }
}

/** True if the focus-mode button screen was requested. Otherwise the face is shown full screen, with the microphone open. */
fun debugLaunch(mode: String?, debug: String? = null): Boolean {
    if (mode?.trim()?.equals("debug", ignoreCase = true) == true) return true
    val flag = debug?.trim()?.lowercase()
    return flag == "1" || flag == "true" || flag == "yes"
}

/** Fake bus for tests: it sends nothing to the robot, it only records each order received. */
class RecordingBus(private val clock: () -> Long = { System.currentTimeMillis() }) : RobotBus {
    /** List of orders received, as text, for checks. */
    val events = mutableListOf<String>()
    /** List of faces that were requested, with the time they were requested. */
    val faces = mutableListOf<com.geeui.voice.session.FaceEvent>()

    /** Sends an internal command (volume, photo, restart, open an app, and so on). */
    override fun speechCmd(command: String, data: String) {
        events += "speech $command $data"
    }

    /** Has the robot say a text with its built-in voice (not our usual speech synthesis). */
    override fun speakText(text: String) {
        events += "tts $text"
    }

    /** Starts a body motion (walk forward, a gesture, and so on), with a number, a step count, and a speed. */
    override fun controlMotion(number: Int, step: Int, speed: Int) {
        events += "motion $number $step $speed"
    }

    /** Shows a face, identified by its code (for example h0059). */
    override fun showFace(faceId: String) {
        events += "face $faceId"
        faces += com.geeui.voice.session.FaceEvent(faceId, clock())
    }

    /** Moves the ears: gesture type, steps, speed, and angle. */
    override fun ears(cmd: Int, step: Int, speedMs: Int, angle: Int) {
        events += "ears $cmd $step $speedMs $angle"
    }

    /** Turns the antenna light on or off, with a numbered colour. */
    override fun antennaLight(on: Boolean, color: Int) {
        events += if (on) "light $color" else "light off"
    }
}
