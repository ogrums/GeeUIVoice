/** Dialogue avec le serveur Lemonade (et le sidecar) : transcription, discussion, voix, émotion entendue et photo. */
package com.geeui.voice.engine

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** Client HTTP vers le serveur de transcription, de discussion et de voix. Il choisit aussi les modèles disponibles, transcrit, discute, et lit les informations renvoyées (émotion de la voix, prénom de la personne, actions autorisées). */
class LemonadeClient(
    /** Adresse de base du serveur (Lemonade ou sidecar). */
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
    /** Joint une photo à la prochaine question seulement ; elle est oubliée ensuite. */
    @Volatile private var nextImage: ByteArray? = null

    fun attachImage(jpeg: ByteArray) {
        nextImage = jpeg
    }

    /** Choisit le modèle de transcription réellement disponible sur le serveur, en respectant le nom demandé si possible. */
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

    /** Choisit le modèle de discussion disponible, ou le premier modèle de discussion trouvé. */
    fun resolveChat(): String {
        resolvedChat?.let { return it }
        val names = listModels()
        val asked = chatModel.trim()
        val hit = if (asked.isEmpty()) null else match(asked, names)
        val picked = hit ?: asked.ifEmpty { names.firstOrNull { isChat(it) } ?: "" }
        resolvedChat = picked
        return picked
    }

    /** Trouve dans la liste un nom de modèle égal, ou qui contient le nom demandé. */
    private fun match(asked: String, names: List<String>): String? =
        names.firstOrNull { it.equals(asked, ignoreCase = true) }
            ?: names.firstOrNull {
                it.endsWith("/$asked", ignoreCase = true) || it.endsWith(":$asked", ignoreCase = true)
            }

    /** Vrai si ce nom ressemble à un modèle de discussion (et non à une voix ou une transcription). */
    private fun isChat(id: String): Boolean {
        val n = id.lowercase()
        return !n.contains("whisper") && !n.contains("kokoro") && !n.contains("tts") && !isTts(id)
    }

    /** Choisit le modèle de voix disponible. */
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

    /** Vrai si ce nom ressemble à un modèle de voix. */
    private fun isTts(id: String): Boolean {
        val n = id.lowercase()
        return n.contains("kokoro") || n.contains("piper") || n.contains("tts") || n.contains("speech")
    }
    /** Envoie la phrase au modèle de discussion et renvoie le texte de la réponse (sans diffusion au fur et à mesure). */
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

    /** Émotion reconnue dans la voix de l'utilisateur (ou « neutral »). */
    var lastAudioEmotion: String = "neutral"
        private set
    /** Certitude associée à cette émotion. */
    var lastAudioConfidence: Double = 0.0
        private set
    /** Émotion brute renvoyée par le serveur, avant interprétation. */
    var lastAudioEmotionRaw: String = "neutral"
        private set
    /** Certitude brute renvoyée par le serveur. */
    var lastAudioRawConfidence: Double = 0.0
        private set

    /** Prénom de la personne reconnue, s'il est connu. */
    var lastSpeakerName: String = ""
        private set
    /** Rôle de la personne (par exemple enfant ou invité), s'il est connu. */
    var lastSpeakerRole: String = ""
        private set
    /** Actions autorisées pour cette personne, ou rien si aucune restriction n'a été envoyée. */
    var lastAllowedActions: Set<String>? = null
        private set

    /** Envoie l'enregistrement à transcrire et renvoie le texte. Met aussi à jour l'émotion entendue et l'identité du locuteur quand le serveur les fournit. */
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

    /** Fait l'appel de transcription proprement dit (fichier envoyé comme formulaire). */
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

    /** Lit une liste de mots dans une réponse JSON, pour une clé donnée. */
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

    /** Lit un texte dans une réponse JSON, pour une clé donnée. */
    private fun stringField(raw: String, key: String): String? {
        val marker = "\"$key\":"
        val at = raw.indexOf(marker)
        return if (at < 0) null else unquote(raw.substring(at + marker.length).trimStart())
    }

    /** Lit un nombre dans une réponse JSON, pour une clé donnée. */
    private fun numberField(raw: String, key: String): Double? {
        val marker = "\"$key\":"
        val at = raw.indexOf(marker)
        if (at < 0) return null
        val tail = raw.substring(at + marker.length).trimStart()
        return tail.takeWhile { it.isDigit() || it == '.' || it == '-' || it == '+' || it == 'e' || it == 'E' }.toDoubleOrNull()
    }

    /** Demande au serveur de lire un texte et renvoie le fichier son. Si le format mp3 est refusé, réessaie sans préciser le format. */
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

    /** Demande une réponse au fur et à mesure, et transmet chaque morceau de texte dès qu'il arrive. */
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

    /** Envoie un message au serveur et renvoie la réponse sous forme de texte. */
    private fun post(path: String, contentType: String, body: ByteArray): String {
        return try {
            String(postBytes(path, contentType, body))
        } catch (e: IllegalStateException) {
            "ERR " + (e.message ?: "")
        }
    }

    /** Demande au serveur la liste des modèles installés. */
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

    /** Envoie un message au serveur et renvoie la réponse brute (un fichier son, par exemple). */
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

    /** Ouvre une connexion HTTP vers ce chemin, avec le bon type de contenu et le délai d'attente. */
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

    /** Prépare le message de discussion (consigne, phrase de l'utilisateur, photo éventuelle). */
    private fun messages(userText: String, stream: Boolean): String {
        val sys = systemPrompt.trim()
        val system = if (sys.isEmpty()) "" else """{"role":"system","content":${json(sys)}},"""
        val flag = if (stream) ""","stream":true""" else ""
        val image = nextImage
        nextImage = null
        val content = if (image == null) json(userText) else userContent(userText, image)
        return """{"model":"${resolveChat()}"$flag,"messages":[$system{"role":"user","content":$content}]}"""
    }

    /** Construit le contenu d'un message qui contient à la fois du texte et une photo (encodée pour le transport). */
    internal fun userContent(text: String, jpeg: ByteArray): String {
        val b64 = java.util.Base64.getEncoder().encodeToString(jpeg)
        return """[{"type":"text","text":${json(text)}},""" +
            """{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$b64"}}]"""
    }

    /** Extrait le texte utile d'un morceau de réponse en flux. */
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

    /** Met un texte entre guillemets pour l'envoyer en JSON. */
    private fun json(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    /** Enlève les guillemets et les codes d'échappement d'un texte JSON. */
    private fun unquote(raw: String): String = jsonUnquote(raw)
}

/** Discussion qui passe par Lemonade, y compris en flux et avec une photo. */
class LemonadeChat(private val client: LemonadeClient) : Chat, StreamingChat {
    override fun reply(userText: String): String = client.chat(userText)

    /** Joint une photo à la prochaine question seulement ; elle est oubliée ensuite. */
    override fun attachImage(jpeg: ByteArray) = client.attachImage(jpeg)

    override fun stream(userText: String, onDelta: (String) -> Unit) {
        client.chatStream(userText, onDelta)
    }
}

/** Voix qui passe par Lemonade. La voix française ou anglaise est choisie selon la langue, et la vitesse d'émotion est demandée au serveur si possible. */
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

    override fun stop() {
        lastAudio = ByteArray(0)
    }
}

/** Transcription qui passe par Lemonade. */
class LemonadeStt(private val client: LemonadeClient) : SpeechToText {
    /** Envoie l'enregistrement à transcrire et renvoie le texte. Met aussi à jour l'émotion entendue et l'identité du locuteur quand le serveur les fournit. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String = client.transcribe(pcm16le)
}

/** Transcription par le sidecar, qui ramène aussi l'émotion de la voix et l'identité de la personne. En cas d'échec, on reprend sur Lemonade. */
class EmotionStt(
    private val sidecar: LemonadeClient,
    private val fallback: LemonadeStt,
    private val onSidecarResult: (Boolean) -> Unit = {},
) : SpeechToText {
    /** Dernière émotion entendue, déjà mise en forme pour le reste de l'application. */
    var lastAudioAffect = com.geeui.voiceemo.Affect.UNKNOWN
        private set
    /** Prénom renvoyé par le sidecar pour ce tour. */
    val lastSpeakerName: String get() = sidecar.lastSpeakerName
    /** Rôle renvoyé par le sidecar pour ce tour. */
    val lastSpeakerRole: String get() = sidecar.lastSpeakerRole
    /** Actions autorisées renvoyées par le sidecar pour ce tour. */
    val lastAllowedActions: Set<String>? get() = sidecar.lastAllowedActions
    /** Émotion de la voix renvoyée par le sidecar. */
    val lastAudioEmotion: String get() = sidecar.lastAudioEmotion
    /** Certitude de cette émotion. */
    val lastAudioConfidence: Double get() = sidecar.lastAudioConfidence
    /** Émotion brute renvoyée par le sidecar. */
    val lastAudioEmotionRaw: String get() = sidecar.lastAudioEmotionRaw
    /** Certitude brute renvoyée par le sidecar. */
    val lastAudioRawConfidence: Double get() = sidecar.lastAudioRawConfidence

    /** Envoie l'enregistrement à transcrire et renvoie le texte. Met aussi à jour l'émotion entendue et l'identité du locuteur quand le serveur les fournit. */
    override fun transcribe(pcm16le: ByteArray, sampleRate: Int): String {
        val raw = sidecar.transcribe(pcm16le)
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
            fallback.transcribe(pcm16le, sampleRate)
        }
    }
}

/** Prépare le champ de vitesse à envoyer au serveur, borné entre 0,5 et 2. Vide s'il n'y a rien à changer. */
internal fun speedField(speed: Float): String {
    if (speed == 1f || speed.isNaN()) return ""
    val v = speed.coerceIn(0.5f, 2f)
    return ",\"speed\":" + String.format(java.util.Locale.ROOT, "%.3f", v)
}

/** Décode un texte JSON entre guillemets (retours à la ligne, accents écrits en codes, etc.). */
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

/** Vrai si le texte ressemble à une erreur de serveur plutôt qu'à une vraie réponse, pour éviter de la lire à voix haute. */
fun isErrorText(text: String): Boolean {
    val t = text.trimStart()
    return t.startsWith("ERR ") ||
        t.startsWith("<!DOCTYPE", ignoreCase = true) ||
        t.startsWith("<html", ignoreCase = true)
}

/** Note une erreur du serveur dans le journal, en la raccourcissant. */
internal fun logLemonadeError(detail: String) {
    val short = detail.replace("\n", " ").take(240)
    System.err.println("GeeUIVoice lemonade: $short")
}
