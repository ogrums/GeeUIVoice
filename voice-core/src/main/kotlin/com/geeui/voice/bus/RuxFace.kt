/** Branchement du visage vectoriel RuxFace : qui dessine le visage, quel message envoyer, et comment la bouche suit la voix. */
package com.geeui.voice.bus

import kotlin.math.log10
import kotlin.math.sqrt

/** Qui dessine le visage du robot. GEEUIFACE (défaut) : les vidéos préenregistrées. RUXFACE : le visage vectoriel de l'application RuxFace, piloté par messages. Si RuxFace n'est pas installé, on revient tout seul aux vidéos. */
enum class FaceBackend {
    GEEUIFACE, RUXFACE;

    companion object {
        /** Lit le réglage : ruxface, rux, gl, opengl ou vectoriel choisissent RuxFace ; tout le reste, y compris vide, choisit GeeUIFace. */
        fun parse(raw: String?): FaceBackend = when (raw?.trim()?.lowercase()) {
            "ruxface", "rux", "gl", "opengl", "vector", "vectoriel" -> RUXFACE
            else -> GEEUIFACE
        }
    }
}

/** Messages que l'application RuxFace écoute (voir son mode d'emploi, section Pilotage). Les numéros de visage hNNNN sont les mêmes que pour GeeUIFace. */
object RuxFaceProtocol {
    /** Nom de l'application RuxFace sur le robot. */
    const val PACKAGE = "com.ogrums.ruxface"
    /** Écran principal de RuxFace, à amener au premier plan. */
    const val ACTIVITY = "com.ogrums.ruxface.MainActivity"
    /** Message pour changer de visage ou d'état (numéro hNNNN ou identifiant d'état). */
    const val ACTION_STATE = "com.ogrums.ruxface.STATE"
    /** Message pour l'ouverture de la bouche, d'après le volume de la voix (0 fermée, 1 grande ouverte). */
    const val ACTION_LEVEL = "com.ogrums.ruxface.LEVEL"
    /** Message pour régler le visage en détail (yeux, bouche, une action comme un clin d'œil). */
    const val ACTION_PARAMS = "com.ogrums.ruxface.PARAMS"
    /** Intervalle entre deux envois du volume de la bouche pendant la parole (40 ms). */
    const val LEVEL_PERIOD_MS = 40L
    /** Durée pendant laquelle RuxFace garde une valeur de bouche si aucun nouveau message n'arrive (160 ms). */
    const val LEVEL_HOLD_MS = 160
    /** Délai au-delà duquel on renvoie le visage même s'il n'a pas changé, au cas où RuxFace aurait été relancé (5 s). */
    const val RESEND_MS = 5_000L
}

/** Calcule le visage à montrer selon l'étape du dialogue, comme le ferait l'écran de l'application, y compris l'émotion qui reste environ 3 s après la phrase. Sert quand c'est RuxFace qui est devant, pas notre écran. */
class FaceDirector(private val afterglowMs: Long = 3_000L) {
    private var speechEmotion = ""
    private var wasPlaying = false
    private var speechEndedAt = 0L
    private var spoke = false

    /** Renvoie le visage du moment (écoute, attente, parole, émotion, repos). Évite un retour éclair au visage d'attente juste après la parole, par exemple si la réponse arrive un peu tard ou entre deux phrases. */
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

/** Volume d'une phrase enregistrée au fil du temps, pour ouvrir la bouche : une valeur de 0 (fermée) à 1 (grande ouverte) tous les instants. Le silence reste vers 0, un son fort va vers 1. */
class SpeechEnvelope private constructor(val levels: FloatArray, val windowMs: Int) {
    /** Ouverture de la bouche à cet instant de la lecture (0 avant ou après le son). */
    fun at(positionMs: Int): Float {
        if (positionMs < 0) return 0f
        val i = positionMs / windowMs
        return if (i < levels.size) levels[i] else 0f
    }

    /** Durée totale du son, en millisecondes. */
    val durationMs: Int get() = levels.size * windowMs

    companion object {
        /** Calcule l'enveloppe à partir d'un son brut 16 bits. Si le fichier a plusieurs canaux, le premier suffit pour la bouche. */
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

        /** Calcule l'enveloppe depuis un fichier WAV 16 bits. Renvoie rien pour un autre format (mp3, etc.). */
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
