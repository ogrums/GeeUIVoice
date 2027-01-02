/** Talks to the Lemonade server (and the sidecar): transcription, chat, voice, heard emotion, and photo. */
package com.geeui.voice.engine

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** HTTP client to the transcription, chat, and voice server. It also picks the available models, transcribes, chats, and reads the information sent back (voice emotion, the person’s first name, allowed actions). */
class LemonadeClient(
    /** Base address of the server (Lemonade or sidecar). */
    val baseUrl: String,
    private val apiKey: String = "lemonade",
    private val chatModel: String = "gemma4e-flash-e2b-FLM",
    private val sttModel: String = "Whisper-Small",
    private val ttsModel: String = "kokoro",
    private val systemPrompt: String = SPOKEN,
) {
    @Volatile private var resolvedStt: String? = null
    @Volatile private var resolvedChat: String? = null
    @Volatile private var resolvedTts: String? = null
    /** Attaches a photo to the next question only; it is forgotten afterwards. */
    @Volatile private var nextImage: ByteArray? = null

    fun attachImage(jpeg: ByteArray) {
        nextImage = jpeg
    }

    /** Picks the transcription model actually available on the server, honouring the requested name if possible. */
    fun resolveStt(): String {
        resolvedStt?.let { return it }
        val names = listModels()
        val asked = sttModel.ifBlank { FALLBACK_STT }
        val hit = names.firstOrNull { it.equals(asked, ignoreCase = true) }
            ?: names.firstOrNull { it.endsWith("/$asked", ignoreCase = true) || it.endsWith(":$asked", ignoreCase = true) }
        val picked = when {
            names.isEmpty() -> asked
            hit != null -> hit
            else -> names.firstOrNull { it.contains(FALLBACK_STT, ignoreCase = true) } ?: FALLBACK_STT
        }
        resolvedStt = picked
        return picked
    }

    /** Picks the available chat model, or the first chat model found. */
    fun resolveChat(): String {
        resolvedChat?.let { return it }
        val names = listModels()
        val asked = chatModel.trim()
        val hit = if (asked.isEmpty()) null else match(asked, names)
        val picked = hit ?: asked.ifEmpty { names.firstOrNull { isChat(it) } ?: "" }
        resolvedChat = picked
        return picked
    }

    /** Finds in the list a model name that matches, or that contains, the requested name. */
    private fun match(asked: String, names: List<String>): String? =
        names.firstOrNull { it.equals(asked, ignoreCase = true) }
            ?: names.firstOrNull {
                it.endsWith("/$asked", ignoreCase = true) || it.endsWith(":$asked", ignoreCase = true)
            }

    /** True if this name looks like a chat model (and not a voice or a transcription). */
    private fun isChat(id: String): Boolean {
        val n = id.lowercase()
        return !n.contains("whisper") && !n.contains("kokoro") && !n.contains("tts") && !isTts(id)
    }

    /** Picks the available voice model. */
    fun resolveTts(): String {
        resolvedTts?.let { return it }
        val names = listModels()
        val asked = ttsModel.ifBlank { FALLBACK_TTS }
        val hit = match(asked, names)
        val picked = when {
            hit != null -> hit
            names.isEmpty() -> asked
            else -> names.firstOrNull { isTts(it) } ?: FALLBACK_TTS
        }
        resolvedTts = picked
        return picked
    }

    /** True if this name looks like a voice model. */
    private fun isTts(id: String): Boolean {
        val n = id.lowercase()
        return n.contains("kokoro") || n.contains("piper") || n.contains("tts") || n.contains("speech")
    }
    /** Sends the sentence to the chat model and returns the reply text (without streaming as it arrives). */
    fun chat(userText: String): String {
        val body = messages(userText, stream = false)
        val raw = post("/chat/completions", "application/json", body.toByteArray())
        if (isErrorText(raw)) {
            logLemonadeError(raw)
            return SPOKEN_ERROR
        }
        val marker = "\"content\":"
        val at = raw.indexOf(marker)
        if (at < 0) {
            logLemonadeError(raw)
            return SPOKEN_ERROR
        }
        return contentText(raw.substring(at + marker.length)) ?: ""
    }

    /** Emotion recognized in the user’s voice (or “neutral”). */
    var lastAudioEmotion: String = "neutral"
        private set
    /** Confidence associated with this emotion. */
    var lastAudioConfidence: Double = 0.0
        private set
    /** Raw emotion returned by the server, before interpretation. */
    var lastAudioEmotionRaw: String = "neutral"
        private set
    /** Raw confidence returned by the server. */
    var lastAudioRawConfidence: Double = 0.0
        private set

    /** First name of the recognized person, if it is known. */
    var lastSpeakerName: String = ""
        private set
    /** Role of the person (for example child or guest), if it is known. */
    var lastSpeakerRole: String = ""
        private set
    /** Actions allowed for this person, or nothing if no restriction was sent. */
    var lastAllowedActions: Set<String>? = null
        private set

    /** Sends the recording to transcribe and returns the text. Also updates the heard emotion and the speaker identity when the server provides them. */
    fun transcribe(wav: ByteArray): String {
        lastAudioEmotion = "neutral"
        lastAudioConfidence = 0.0
        lastAudioEmotionRaw = "neutral"
        lastAudioRawConfidence = 0.0
        lastSpeakerName = ""
        lastSpeakerRole = ""
        lastAllowedActions = null
        return transcribeCore(wav)
    }

    /** Makes the actual transcription call (the file is sent as a form). */
    private fun transcribeCore(wav: ByteArray): String {
        val boundary = "----geeui${System.nanoTime()}"
        val head = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"model\"\r\n\r\n${resolveStt()}\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"language\"\r\n\r\nfr\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"turn.wav\"\r\n" +
                "Content-Type: audio/wav\r\n\r\n"
            ).toByteArray()
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val raw = post("/audio/transcriptions", "multipart/form-data; boundary=$boundary", head + wav + tail)
        if (raw.startsWith("ERR ") && resolveStt() != FALLBACK_STT) {
            resolvedStt = FALLBACK_STT
            return transcribeCore(wav)
        }
        if (isErrorText(raw)) {
            logLemonadeError(raw)
            return ""
        }
        val marker = "\"text\":"
        val at = raw.indexOf(marker)
        if (at < 0) {
            logLemonadeError(raw)
            return ""
        }
        lastAudioEmotion = stringField(raw, "emotion") ?: "neutral"
        lastAudioConfidence = numberField(raw, "emotion_confidence") ?: 0.0
        lastAudioEmotionRaw = stringField(raw, "emotion_raw") ?: lastAudioEmotion
        lastAudioRawConfidence = numberField(raw, "emotion_raw_confidence") ?: lastAudioConfidence
        lastSpeakerName = stringField(raw, "speaker_name") ?: ""
        lastSpeakerRole = stringField(raw, "speaker_role") ?: ""
        lastAllowedActions = stringList(raw, "allowed_actions")
        // Whisper (Lemonade) wraps the text in a leading space and a trailing "\n".
        return unquote(raw.substring(at + marker.length).trimStart()).trim()
    }

    /** Reads a list of words in a JSON reply, for a given key. */
    private fun stringList(raw: String, key: String): Set<String>? {
        val marker = "\"$key\":"
        val at = raw.indexOf(marker)
        if (at < 0) return null
        val rest = raw.substring(at + marker.length).trimStart()
        if (!rest.startsWith("[")) return null
        val end = rest.indexOf(']')
        if (end < 0) return null
        return Regex("\"([^\"]*)\"").findAll(rest.substring(1, end)).map { it.groupValues[1] }.toSet()
    }

    /** Reads a text in a JSON reply, for a given key. */
    private fun stringField(raw: String, key: String): String? {
        val marker = "\"$key\":"
        val at = raw.indexOf(marker)
        return if (at < 0) null else unquote(raw.substring(at + marker.length).trimStart())
    }

    /** Reads a number in a JSON reply, for a given key. */
    private fun numberField(raw: String, key: String): Double? {
        val marker = "\"$key\":"
        val at = raw.indexOf(marker)
        if (at < 0) return null
        val tail = raw.substring(at + marker.length).trimStart()
        return tail.takeWhile { it.isDigit() || it == '.' || it == '-' || it == '+' || it == 'e' || it == 'E' }.toDoubleOrNull()
    }

    /** Asks the server to speak a text and returns the sound file. If the mp3 format is refused, it retries without specifying the format. */
    fun speech(text: String, voice: String, speed: Float = 1f): ByteArray {
        val model = resolveTts()
        if (model.isBlank()) return ByteArray(0)
        val extra = speedField(speed)
        val mp3Body = """{"model":"$model","input":${json(text)},"voice":${json(voice)}$extra,"response_format":"mp3"}"""
        return try {
            postBytes("/audio/speech", "application/json", mp3Body.toByteArray())
        } catch (e: IllegalStateException) {
            val msg = e.message.orEmpty()
            if (!msg.contains("response_format") && !msg.contains("400")) throw e
            val plain = """{"model":"$model","input":${json(text)},"voice":${json(voice)}$extra}"""
            postBytes("/audio/speech", "application/json", plain.toByteArray())
        }
    }

    /**
     * Demande la voix en PCM et rend la réponse ouverte, pour la lire morceau par morceau.
     * Même modèle, même voix et même vitesse que [speech]. Null si la requête n'a pas pu partir.
     * L'appelant ferme la réponse.
     */
    fun openSpeechStream(text: String, voice: String, speed: Float = 1f): SpeechStream? {
        val model = resolveTts()
        if (model.isBlank()) return null
        val extra = speedField(speed)
        val body = """{"model":"$model","input":${json(text)},"voice":${json(voice)}$extra,"response_format":"pcm"}"""
        var conn: HttpURLConnection? = null
        return try {
            conn = open("/audio/speech", "application/json", connectTimeoutMs = 2_000, readTimeoutMs = 60_000)
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            SpeechStream(conn, code, conn.contentType.orEmpty(), stream)
        } catch (_: Exception) {
            conn?.disconnect()
            null
        }
    }

    /** Asks for a reply as it arrives, and forwards each piece of text as soon as it comes in. */
    fun chatStream(userText: String, onDelta: (String) -> Unit) {
        val model = resolveChat()
        if (model.isBlank()) {
            onDelta("Pas de modèle de chat sur le serveur.")
            return
        }
        val body = messages(userText, stream = true)
        val conn = open("/chat/completions", "application/json")
        try {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (code !in 200..299) {
                val err = stream?.use { it.readBytes() }?.let { String(it) } ?: ""
                logLemonadeError("lemonade $code $err")
                onDelta(SPOKEN_ERROR)
                return
            }
            BufferedReader(InputStreamReader(stream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    val marker = "\"content\":"
                    var from = 0
                    while (from < data.length) {
                        val at = data.indexOf(marker, from)
                        if (at < 0) break
                        val piece = contentText(data.substring(at + marker.length))
                        if (piece != null) onDelta(piece)
                        from = at + marker.length
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Sends a message to the server and returns the reply as text. */
    private fun post(path: String, contentType: String, body: ByteArray): String {
        return try {
            String(postBytes(path, contentType, body))
        } catch (e: IllegalStateException) {
            "ERR " + (e.message ?: "")
        }
    }

    /** Asks the server for the list of installed models. */
    private fun listModels(): List<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = open("/models", "application/json", "GET", connectTimeoutMs = 3_000, readTimeoutMs = 5_000)
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            if (code !in 200..299) return emptyList()
            val out = ArrayList<String>()
            var at = 0
            val key = "\"id\":"
            while (true) {
                val i = raw.indexOf(key, at)
                if (i < 0) break
                out += unquote(raw.substring(i + key.length).trimStart())
                at = i + key.length
            }
            out
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    /** Sends a message to the server and returns the raw reply (a sound file, for example). */
    private fun postBytes(path: String, contentType: String, body: ByteArray): ByteArray {
        val conn = open(path, contentType)
        try {
            conn.doOutput = true
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (code !in 200..299) throw IllegalStateException("lemonade $code ${String(bytes)}")
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    /** Opens an HTTP connection to this path, with the right content type and timeout. */
    private fun open(
        path: String,
        contentType: String,
        method: String = "POST",
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 120_000,
    ): HttpURLConnection {
        val conn = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        conn.setRequestProperty("Content-Type", contentType)
        return conn
    }

    companion object {
        const val FALLBACK_STT = "Whisper-Small"
        const val FALLBACK_TTS = "kokoro-v1"
        const val SPOKEN = "Tu es la voix d'un petit robot. Réponds en français parlé, en une ou deux phrases courtes. Pas de markdown, pas d'étoiles, pas de listes, pas de titres."
        /** Spoken when the server returns an HTTP error instead of a reply. Never the raw body. */
        const val SPOKEN_ERROR = "Désolé, je n'arrive pas à joindre le serveur."
    }

    /** Prepares the chat message (instruction, user sentence, optional photo). */
    private fun messages(userText: String, stream: Boolean): String {
        val sys = systemPrompt.trim()
        val system = if (sys.isEmpty()) "" else """{"role":"system","content":${json(sys)}},"""
        val flag = if (stream) ""","stream":true""" else ""
        val image = nextImage
        nextImage = null
        val content = if (image == null) json(userText) else userContent(userText, image)
        return """{"model":"${resolveChat()}"$flag,"messages":[$system{"role":"user","content":$content}]}"""
    }

    /** Builds the content of a message that contains both text and a photo (encoded for transport). */
    internal fun userContent(text: String, jpeg: ByteArray): String {
        val b64 = java.util.Base64.getEncoder().encodeToString(jpeg)
        return """[{"type":"text","text":${json(text)}},""" +
            """{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$b64"}}]"""
    }

    /** Extracts the useful text from a piece of a streamed reply. */
    private fun contentText(raw: String): String? {
        val s = raw.trimStart()
        if (s.isEmpty() || s[0] != '"') return null
        val text = unquote(s)
        if (text.isBlank()) return null
        if (text.contains("finish_reason") || text.contains("completion_tokens") || text.contains("prompt_tokens")) {
            return null
        }
        return text
    }

    /** Puts a text in quotes so it can be sent as JSON. */
    private fun json(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    /** Removes quotes and escape codes from a JSON text. */
    private fun unquote(raw: String): String = jsonUnquote(raw)
}

/** Chat that goes through Lemonade, including streaming and with a photo. */
class LemonadeChat(private val client: LemonadeClient) : Chat, StreamingChat {
    override fun reply(userText: String): String = client.chat(userText)

    /** Attaches a photo to the next question only; it is forgotten afterwards. */
    override fun attachImage(jpeg: ByteArray) = client.attachImage(jpeg)

    override fun stream(userText: String, onDelta: (String) -> Unit) {
        client.chatStream(userText, onDelta)
    }
}

/** Voice that goes through Lemonade. The French or English voice is chosen from the language, and the emotion speed is requested from the server if possible. */
class LemonadeTts(
    private val client: LemonadeClient,
    private val voice: String = "",
    private val plan: TtsPlan? = null,
) : ClipTts {
    override var lastAudio: ByteArray = ByteArray(0)
        private set
    override var speedApplied: Boolean = false
        private set

    override fun speak(text: String, language: String) {
        val chosen = voice.ifBlank { if (language == "en") "af_heart" else "ff_siwis" }
        val speed = plan?.prosody?.speed ?: 1f
        lastAudio = client.speech(text, chosen, speed)
        speedApplied = speed != 1f
    }

    /** Même voix que [speak] : celle réglée, sinon ff_siwis en français et af_heart en anglais. */
    fun streamVoice(language: String): String = voice.ifBlank { if (language == "en") "af_heart" else "ff_siwis" }

    /** Ouvre la voix en flux PCM, avec la vitesse d'émotion demandée au serveur comme pour [speak]. */
    fun openStream(text: String, language: String): SpeechStream? {
        val speed = plan?.prosody?.speed ?: 1f
        val opened = client.openSpeechStream(text, streamVoice(language), speed)
        if (opened != null) speedApplied = speed != 1f
        return opened
    }

    override fun stop() {
        lastAudio = ByteArray(0)
    }
}

/** Transcription that goes through Lemonade. */
class LemonadeStt(private val client: LemonadeClient) : SpeechToText {
    /** Sends the recording to transcribe and returns the text. Also updates the heard emotion and the speaker identity when the server provides them. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String = client.transcribe(pcm16le)
}

/** Transcription through the sidecar, which also brings back the voice emotion and the person’s identity. On failure, it falls back to Lemonade. */
class EmotionStt(
    private val sidecar: LemonadeClient,
    private val fallback: SpeechToText? = null,
    private val onSidecarResult: (Boolean) -> Unit = {},
) : SpeechToText {
    /** Last heard emotion, already shaped for the rest of the app. */
    var lastAudioAffect = com.geeui.voiceemo.Affect.UNKNOWN
        private set
    /** First name returned by the sidecar for this turn. */
    val lastSpeakerName: String get() = sidecar.lastSpeakerName
    /** Role returned by the sidecar for this turn. */
    val lastSpeakerRole: String get() = sidecar.lastSpeakerRole
    /** Allowed actions returned by the sidecar for this turn. */
    val lastAllowedActions: Set<String>? get() = sidecar.lastAllowedActions
    /** Voice emotion returned by the sidecar. */
    val lastAudioEmotion: String get() = sidecar.lastAudioEmotion
    /** Confidence of this emotion. */
    val lastAudioConfidence: Double get() = sidecar.lastAudioConfidence
    /** Raw emotion returned by the sidecar. */
    val lastAudioEmotionRaw: String get() = sidecar.lastAudioEmotionRaw
    /** Raw confidence returned by the sidecar. */
    val lastAudioRawConfidence: Double get() = sidecar.lastAudioRawConfidence

    /** Sends the recording to transcribe and returns the text. Also updates the heard emotion and the speaker identity when the server provides them. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String {
        val raw = try {
            sidecar.transcribe(pcm16le)
        } catch (e: Exception) {
            "ERR " + (e.message ?: e.javaClass.simpleName)
        }
        return if (!raw.startsWith("ERR ") && !raw.startsWith("<") && !raw.startsWith("{")) {
            lastAudioAffect = com.geeui.voiceemo.Affect(
                com.geeui.voiceemo.Emotion.parse(sidecar.lastAudioEmotion),
                sidecar.lastAudioConfidence.toFloat().coerceIn(0f, 1f),
            )
            onSidecarResult(true)
            raw
        } else {
            lastAudioAffect = com.geeui.voiceemo.Affect.UNKNOWN
            onSidecarResult(false)
            fallback?.transcribe(pcm16le, sampleRate) ?: ""
        }
    }
}

/** Prepares the speed field to send to the server, limited between 0.5 and 2. Empty if there is nothing to change. */
internal fun speedField(speed: Float): String {
    if (speed == 1f || speed.isNaN()) return ""
    val v = speed.coerceIn(0.5f, 2f)
    return ",\"speed\":" + String.format(java.util.Locale.ROOT, "%.3f", v)
}

/** Decodes a quoted JSON text (line breaks, accents written as codes, and so on). */
internal fun jsonUnquote(raw: String): String {
    if (raw.isEmpty() || raw[0] != '"') return raw.take(200)
    val out = StringBuilder()
    var i = 1
    while (i < raw.length) {
        val c = raw[i]
        if (c == '"') break
        if (c != '\\' || i + 1 >= raw.length) {
            out.append(c)
            i++
            continue
        }
        when (val e = raw[i + 1]) {
            'n' -> out.append('\n')
            't' -> out.append('\t')
            'r' -> out.append('\r')
            'b' -> out.append('\b')
            'f' -> out.append('\u000C')
            'u' -> {
                val hex = raw.substring(i + 2, minOf(i + 6, raw.length))
                val code = if (hex.length == 4) hex.toIntOrNull(16) else null
                if (code == null) {
                    out.append('u')
                } else {
                    out.append(code.toChar())
                    i += 6
                    continue
                }
            }
            else -> out.append(e)
        }
        i += 2
    }
    return out.toString()
}

/** True if the text looks like a server error rather than a real reply, so it is not spoken aloud. */
fun isErrorText(text: String): Boolean {
    val t = text.trimStart()
    return t.startsWith("ERR ") ||
        t.startsWith("<!DOCTYPE", ignoreCase = true) ||
        t.startsWith("<html", ignoreCase = true)
}

/**
 * True when the chat reply is only a placeholder such as « (empty) » that
 * nanobot / a provider returns for an empty completion. Spoken as is, TTS reads « (empty) »
 * aloud (heard as « anti… »).
 */
fun isPlaceholderReply(text: String): Boolean {
    val t = text.trim().trim('(', ')', '[', ']', '.', '*', '_', ' ').lowercase()
    return t.isNotEmpty() && t in PLACEHOLDER_REPLIES
}

private val PLACEHOLDER_REPLIES = setOf("empty", "empty response", "none", "null", "nil", "n/a", "no response", "no content")

internal fun logLemonadeError(detail: String) {
    val short = detail.replace("\n", " ").take(240)
    System.err.println("GeeUIVoice lemonade: $short")
}
