/** Optional rotation of calm faces at rest (off by default, because changing video can freeze the screen). */
package com.geeui.voice.bus

/** Can cycle calm faces at rest (h0135 to h0175). It is off by default: on this robot, changing video too often can crash the decoder and freeze the screen. Turn it back on with idle_faces=on, leaving enough time between changes. */
object IdleFaces {
    /** Safe minimum delay between two rest-face changes, in seconds (60). */
    const val MIN_SECONDS = 60
    /** Maximum random delay between two faces, in seconds (120). */
    const val MAX_SECONDS = 120
    /** Default average delay, in seconds (90). */
    const val DEFAULT_SECONDS = 90

    /** Faces in the h0135–h0175 range that we do not use at rest (amazement, wide eyes, thinking). */
    val EXCLUDED = mapOf(
        "h0142" to "Stupéfaction",
        "h0148" to "Stupéfaction 2",
        "h0149" to "Réfléchit un peu",
        "h0170" to "Réflexion",
        "h0157" to "Yeux écarquillés",
        "h0158" to "Regard les yeux écarquillés",
        "h0160" to "Grands yeux écarquillés",
        "h0164" to "Grands yeux écarquillés 2",
        "h0172" to "Yeux écarquillés 4",
    )

    /** Built-in list of calm faces: h0135 to h0175, minus the excluded ones. */
    val DEFAULT = (135..175).map { "h${it.toString().padStart(4, '0')}" }.filter { it !in EXCLUDED }

    /** True if this face is in the built-in calm list. */
    fun isIdle(face: String): Boolean = face in DEFAULT

    /** Reads the setting: empty, off, or h0059 = disabled; on/auto = built-in list; otherwise a list of hNNNN codes (even if they were excluded). */
    fun parseList(raw: String?): List<String> {
        val trimmed = raw?.trim().orEmpty()
        val key = trimmed.lowercase()
        if (trimmed.isEmpty() || key in setOf("off", "0", "false", "non", "none", "h0059", "0059")) {
            return emptyList()
        }
        if (key in setOf("on", "auto", "default")) return DEFAULT
        val ids = trimmed.split(Regex("[,;\\s]+")).mapNotNull { token ->
            val id = DialogueFaces.parseId(token, "")
            id.takeIf { it.isNotEmpty() }
        }.distinct()
        return ids
    }

    /** Reads the interval. Empty = default. A number up to 180 is in seconds, above that in milliseconds. Always limited to between 60 and 180 seconds. */
    fun parseInterval(raw: String?): Long {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return 0L
        val n = trimmed.toLongOrNull() ?: return 0L
        val ms = if (n <= 180L) n * 1000L else n
        return ms.coerceIn(MIN_SECONDS * 1000L, 180_000L)
    }

    /** Next wait before changing face, in milliseconds. */
    fun nextDelayMs(
        configured: Long,
        random: () -> Int = { java.util.Random().nextInt(MAX_SECONDS - MIN_SECONDS + 1) },
    ): Long {
        if (configured > 0L) return configured.coerceAtLeast(MIN_SECONDS * 1000L)
        return (MIN_SECONDS + random()) * 1000L
    }

    /** Picks the next face in the list, avoiding a repeat of the current face if there are at least two. */
    fun next(current: String, list: List<String>, random: (Int) -> Int = { java.util.Random().nextInt(it) }): String {
        if (list.isEmpty()) return IDLE_FACE
        if (list.size == 1) return list[0]
        val choices = list.filter { it != current }
        if (choices.isEmpty()) return list[0]
        return choices[random(choices.size)]
    }
}
