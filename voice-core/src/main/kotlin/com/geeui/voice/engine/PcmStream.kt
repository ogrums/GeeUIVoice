/** Lecture en flux PCM de la voix : reconnaissance du format, recollement des octets, tampon de départ. */
package com.geeui.voice.engine

/** Règles de la lecture en flux PCM (16 bits little-endian, mono, 24 000 Hz), sans dépendance Android, pour pouvoir les tester. */
object PcmStream {
    const val RATE = 24_000
    /** Tampon de départ, comme le simulateur (180 ms de son). */
    const val PREROLL_MS = 180
    /** Octets de son à recevoir avant de démarrer la lecture. */
    const val PREROLL_BYTES = RATE * 2 * PREROLL_MS / 1000

    /** Vrai si le type annoncé est du PCM brut (le sidecar annonce audio/L16, en little-endian ici). */
    fun isPcmType(contentType: String?): Boolean {
        val c = contentType?.lowercase()?.trim().orEmpty()
        return c.startsWith("audio/l16") || c.startsWith("audio/pcm") || c.startsWith("audio/x-pcm") ||
            c.startsWith("audio/raw")
    }

    /** Vrai si les premiers octets sont un fichier connu (WAV, MP3, Ogg, FLAC) ou une erreur texte (JSON, HTML). */
    fun looksLikeFileOrText(head: ByteArray, len: Int = head.size): Boolean {
        if (len <= 0) return false
        fun ascii(at: Int, s: String): Boolean {
            if (len < at + s.length) return false
            for (i in s.indices) if (head[at + i] != s[i].code.toByte()) return false
            return true
        }
        if (ascii(0, "RIFF") || ascii(0, "ID3") || ascii(0, "OggS") || ascii(0, "fLaC")) return true
        val b0 = head[0].toInt() and 0xff
        val b1 = if (len > 1) head[1].toInt() and 0xff else 0
        if (b0 == 0xff && (b1 and 0xe0) == 0xe0) return true
        // Espaces puis { ou < : JSON ou HTML.
        var i = 0
        while (i < len && (head[i] == ' '.code.toByte() || head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte() || head[i] == '\t'.code.toByte())) i++
        if (i < len && (head[i] == '{'.code.toByte() || head[i] == '<'.code.toByte() || head[i] == '['.code.toByte())) return true
        return false
    }

    /**
     * Décide si la réponse peut être jouée comme du PCM en flux.
     * Il faut un type PCM annoncé, et des premiers octets qui ne sont pas un fichier ou une erreur.
     * Sans type PCM (Kokoro en MP3, WAV de Cosy, etc.), on garde le chemin fichier.
     */
    fun acceptAsPcm(contentType: String?, head: ByteArray, len: Int = head.size): Boolean =
        isPcmType(contentType) && len > 0 && !looksLikeFileOrText(head, len)
}

/** Recolle un octet coupé entre deux morceaux : un échantillon 16 bits fait deux octets. */
class PcmAligner {
    private var carry = -1

    /** Rend les octets complets (nombre pair), en gardant un éventuel dernier octet pour le morceau suivant. */
    fun push(chunk: ByteArray, len: Int = chunk.size): ByteArray {
        if (len <= 0) return ByteArray(0)
        val hasCarry = carry >= 0
        val total = len + if (hasCarry) 1 else 0
        val even = total - (total % 2)
        val out = ByteArray(even)
        var src = 0
        var dst = 0
        if (hasCarry && even > 0) {
            out[0] = carry.toByte()
            out[1] = chunk[0]
            src = 1
            dst = 2
        }
        while (dst < even) {
            out[dst] = chunk[src]
            out[dst + 1] = chunk[src + 1]
            src += 2
            dst += 2
        }
        carry = if (src < len) chunk[len - 1].toInt() and 0xff else -1
        return out
    }

    /** Vrai si un octet isolé reste à la fin du flux (échantillon incomplet, ignoré). */
    fun hasCarry(): Boolean = carry >= 0
}

/** Réponse ouverte d'une demande de voix en flux. À fermer après lecture. */
class SpeechStream internal constructor(
    private val conn: java.net.HttpURLConnection,
    val code: Int,
    val contentType: String,
    private val stream: java.io.InputStream?,
) : AutoCloseable {
    val ok: Boolean get() = code in 200..299 && stream != null

    /** Lit le morceau suivant dans [buf] ; -1 à la fin. */
    fun read(buf: ByteArray): Int = stream?.read(buf) ?: -1

    /** Lit tout le reste (réponse qui n'est pas du PCM, ou erreur). */
    fun readAll(): ByteArray = try {
        stream?.readBytes() ?: ByteArray(0)
    } catch (_: Exception) {
        ByteArray(0)
    }

    override fun close() {
        try {
            stream?.close()
        } catch (_: Exception) {
        }
        try {
            conn.disconnect()
        } catch (_: Exception) {
        }
    }
}
