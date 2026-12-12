package com.geeui.voice.face

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Best known person for one embedding. [name] is null below the threshold. */
data class FaceMatch(val name: String?, val score: Float, val best: String?)

/**
 * Local gallery of known faces: a few embeddings per person, never an image.
 * Kept on the robot only (app private file), never sent anywhere.
 *
 * Text format, one sample per line: `name<TAB>base64(float32 little endian)`.
 */
class FaceStore(
    /** Cosine threshold for SFace. OpenCV suggests 0.363; on LFW int8 NPU, FAR 1e-3 ≈ 0.362. */
    var threshold: Float = DEFAULT_THRESHOLD,
    private val maxPerPerson: Int = 10,
) {
    private val people = LinkedHashMap<String, MutableList<FloatArray>>()

    val names: List<String> get() = synchronized(people) { people.keys.toList() }

    fun count(name: String): Int = synchronized(people) { people[clean(name)]?.size ?: 0 }

    /** Adds one sample for [name]; the oldest one goes when the person already has [maxPerPerson]. */
    fun enroll(name: String, embedding: FloatArray) {
        val key = clean(name)
        require(key.isNotEmpty()) { "empty name" }
        synchronized(people) {
            val list = people.getOrPut(key) { ArrayList() }
            if (list.isNotEmpty()) require(list[0].size == embedding.size) { "embedding size changed" }
            list.add(FaceMath.normalized(embedding))
            while (list.size > maxPerPerson) list.removeAt(0)
        }
    }

    fun forget(name: String): Boolean = synchronized(people) { people.remove(clean(name)) != null }

    fun clear() = synchronized(people) { people.clear() }

    /** Highest cosine over every sample of every person. */
    fun match(embedding: FloatArray): FaceMatch {
        var bestName: String? = null
        var bestScore = -1f
        synchronized(people) {
            for ((name, list) in people) {
                for (sample in list) {
                    if (sample.size != embedding.size) continue
                    val s = FaceMath.cosine(sample, embedding)
                    if (s > bestScore) {
                        bestScore = s
                        bestName = name
                    }
                }
            }
        }
        return FaceMatch(if (bestScore >= threshold) bestName else null, bestScore, bestName)
    }

    fun serialize(): String = buildString {
        synchronized(people) {
            for ((name, list) in people) for (sample in list) {
                append(name).append('\t').append(encode(sample)).append('\n')
            }
        }
    }

    /** Replaces the gallery with [text]. Broken lines are skipped. Returns the number of samples read. */
    fun load(text: String): Int {
        var read = 0
        synchronized(people) {
            people.clear()
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val name = clean(line.substring(0, tab))
                val vector = try {
                    decode(line.substring(tab + 1).trim())
                } catch (_: IllegalArgumentException) {
                    null
                } ?: continue
                if (name.isEmpty() || vector.isEmpty()) continue
                people.getOrPut(name) { ArrayList() }.add(vector)
                read++
            }
        }
        return read
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.40f

        /** A name fits on one line of the file: no tab, no line break, trimmed, 40 chars max. */
        fun clean(name: String): String =
            name.replace(Regex("[\\t\\r\\n]"), " ").trim().take(40)

        fun encode(v: FloatArray): String {
            val buf = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (x in v) buf.putFloat(x)
            return Base64.getEncoder().encodeToString(buf.array())
        }

        fun decode(s: String): FloatArray? {
            val bytes = Base64.getDecoder().decode(s)
            if (bytes.isEmpty() || bytes.size % 4 != 0) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.getFloat() }
        }

        /** Parses the `face_threshold` setting; blank or invalid keeps [DEFAULT_THRESHOLD]. */
        fun parseThreshold(raw: String?): Float {
            val v = raw?.trim()?.replace(',', '.')?.toFloatOrNull() ?: return DEFAULT_THRESHOLD
            return if (v in 0.2f..0.9f) v else DEFAULT_THRESHOLD
        }
    }
}
