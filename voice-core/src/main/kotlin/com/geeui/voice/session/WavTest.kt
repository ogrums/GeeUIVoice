/** A test turn triggered by a sound file, to check the whole chain without speaking into the microphone. */
package com.geeui.voice.session

import com.geeui.voice.audio.pcm16ToWav
import com.geeui.voice.audio.readWav
import com.geeui.voice.audio.toMono16k
import com.geeui.voice.engine.SpeechToText
import com.geeui.voice.engine.TimingChat
import com.geeui.voice.engine.TimingTts

/** Controls access to the sound-file test: only certain folders are allowed, and the file must end with .wav. */
object WavTestAccess {
    const val ACTION = "com.geeui.voice.TEST_WAV"

    val prefixes = listOf(
        "/sdcard/geeui/",
        "/storage/emulated/0/geeui/",
        "/sdcard/Android/data/com.geeui.voice/",
        "/storage/emulated/0/Android/data/com.geeui.voice/",
        "/data/local/tmp/geeui/",
    )

    /** True if this path is allowed as a test input. */
    fun allowedPath(path: String): Boolean {
        if (path.isEmpty() || path.any { it == '\u0000' || it == '\n' || it == '\r' }) return false
        val n = path.replace('\\', '/')
        if (n.split('/').any { it == ".." }) return false
        if (!n.endsWith(".wav", ignoreCase = true)) return false
        return prefixes.any { n.startsWith(it) }
    }
}

/** Tags found in the reply (face, emotion, actions). */
data class WavTestTags(
    val face: String = "",
    val emotion: String = "",
    val actions: List<String> = emptyList(),
)

/** Emotion heard in the file, returned by the sidecar, or empty if it did not answer. */
data class WavTestAudio(
    val emotion: String = "",
    val confidence: Double = 0.0,
    val raw: String = "",
    val rawConfidence: Double = 0.0,
)

/** Durations measured during the turn (transcription, first word, first sound, total). */
data class WavTestTimings(
    val stt: Long = 0,
    val firstToken: Long = 0,
    val ttsFirstAudio: Long = 0,
    val total: Long = 0,
)

/** Full report of a test turn: heard text, reply, faces, timings, any error. */
data class WavTestResult(
    val ok: Boolean,
    val path: String = "",
    val transcript: String = "",
    val reply: String = "",
    val rawReply: String = "",
    val tags: WavTestTags = WavTestTags(),
    val audio: WavTestAudio = WavTestAudio(),
    val timings: WavTestTimings = WavTestTimings(),
    val ttsFile: String = "",
    val error: String? = null,
    val faces: List<FaceEvent> = emptyList(),
    val faceDuringSpeech: String = "",
) {
    /** Writes the report into a file that is easy to reread. */
    fun toJson(): String = buildString {
        append("{\n")
        field("ok", ok, last = false)
        field("path", path)
        field("transcript", transcript)
        field("reply", reply)
        field("raw_reply", rawReply)
        append("  \"tags\": {\n")
        append("    \"face\": ").append(q(tags.face)).append(",\n")
        append("    \"emotion\": ").append(q(tags.emotion)).append(",\n")
        append("    \"actions\": [").append(tags.actions.joinToString(", ") { q(it) }).append("]\n")
        append("  },\n")
        append("  \"audio\": {\n")
        append("    \"emotion\": ").append(q(audio.emotion)).append(",\n")
        append("    \"confidence\": ").append(audio.confidence).append(",\n")
        append("    \"raw\": ").append(q(audio.raw)).append(",\n")
        append("    \"raw_confidence\": ").append(audio.rawConfidence).append("\n")
        append("  },\n")
        append("  \"timings_ms\": {\n")
        append("    \"stt\": ").append(timings.stt).append(",\n")
        append("    \"first_token\": ").append(timings.firstToken).append(",\n")
        append("    \"tts_first_audio\": ").append(timings.ttsFirstAudio).append(",\n")
        append("    \"total\": ").append(timings.total).append("\n")
        append("  },\n")
        append("  \"faces\": [").append(faces.joinToString(", ") { it.toJson() }).append("],\n")
        field("face_during_speech", faceDuringSpeech)
        field("tts_file", ttsFile)
        append("  \"error\": ").append(if (error == null) "null" else q(error)).append("\n")
        append("}\n")
    }

    private fun StringBuilder.field(name: String, value: String, last: Boolean = false) {
        append("  \"").append(name).append("\": ").append(q(value))
        append(if (last) "\n" else ",\n")
    }

    private fun StringBuilder.field(name: String, value: Boolean, last: Boolean = false) {
        append("  \"").append(name).append("\": ").append(value)
        append(if (last) "\n" else ",\n")
    }

    companion object {
        /** Builds a failure report, with the path and the error message. */
        fun fail(path: String, error: String) = WavTestResult(ok = false, path = path, error = error)
    }
}

/** Puts a text in quotes for the result file. */
internal fun q(value: String): String = buildString {
    append('"')
    for (c in value) when (c) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
    }
    append('"')
}

/** Emotion names recognized in the tags of a test reply. */
private val EMOTIONS = setOf("happy", "sad", "angry", "fear", "surprise", "disgust", "neutral")
/** Pattern that finds a square-bracket tag in the reply. */
private val TAG = Regex("\\[([^\\]]{1,80})]")

/** Reads the leading emotion tag and the other tags (actions, reminders, and so on) in a raw reply. */
fun extractTags(raw: String, face: String = ""): WavTestTags {
    var emotion = ""
    val actions = mutableListOf<String>()
    for (m in TAG.findAll(raw)) {
        val body = m.groupValues[1].trim()
        if (body.isEmpty()) continue
        val key = body.substringBefore(':').trim().lowercase()
        if (emotion.isEmpty() && key in EMOTIONS) emotion = key
        else actions += body
    }
    return WavTestTags(face = face, emotion = emotion, actions = actions)
}

/** Runs a full turn from a sound file: transcription, chat, speech, then a report. */
class WavTestTurn(
    private val stt: SpeechToText,
    private val session: VoiceSession,
    private val chat: TimingChat,
    private val tts: TimingTts,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val sampleRate: Int = 16_000,
) {
    /** Runs the turn on this file and returns the report (success or an explained error). */
    fun run(
        wav: ByteArray,
        path: String = "",
        face: () -> String = { "" },
        audio: () -> WavTestAudio = { WavTestAudio() },
        faces: () -> List<FaceEvent> = { emptyList() },
    ): WavTestResult {
        chat.reset()
        tts.reset()
        val t0 = now()
        val pcm = try {
            readWav(wav).toMono16k()
        } catch (e: Exception) {
            return WavTestResult.fail(path, e.message ?: "WAV illisible")
        }
        val tStt0 = now()
        val transcript = try {
            stt.transcribe(pcm16ToWav(pcm, sampleRate), sampleRate).trim()
        } catch (e: Exception) {
            return WavTestResult.fail(path, "STT: ${e.message ?: e.javaClass.simpleName}")
        }
        val sttMs = now() - tStt0
        val heardAudio = try {
            audio()
        } catch (_: Exception) {
            WavTestAudio()
        }
        if (transcript.isEmpty()) {
            return WavTestResult(
                ok = false,
                path = path,
                audio = heardAudio,
                timings = WavTestTimings(stt = sttMs, total = now() - t0),
                error = "transcription vide",
            )
        }
        val reply = try {
            session.onUserText(transcript)
        } catch (e: Exception) {
            return WavTestResult.fail(path, "chat/TTS: ${e.message ?: e.javaClass.simpleName}").copy(
                transcript = transcript,
                audio = heardAudio,
                timings = WavTestTimings(stt = sttMs, total = now() - t0),
            )
        }
        val shown = try { faces() } catch (_: Exception) { emptyList() }
        val during = faceDuringSpeech(shown).ifBlank { face() }
        return WavTestResult(
            ok = true,
            path = path,
            transcript = transcript,
            reply = reply,
            rawReply = chat.raw,
            tags = extractTags(chat.raw, during),
            audio = heardAudio,
            timings = WavTestTimings(
                stt = sttMs,
                firstToken = chat.firstTokenMs() ?: 0,
                ttsFirstAudio = tts.firstAudioMs() ?: 0,
                total = now() - t0,
            ),
            faces = shown,
            faceDuringSpeech = during,
        )
    }
}
