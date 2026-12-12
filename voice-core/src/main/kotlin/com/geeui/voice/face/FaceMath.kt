package com.geeui.voice.face

import kotlin.math.sqrt

/** Small vector helpers for face embeddings (SFace: 128 floats). */
object FaceMath {
    /** Copy of [v] scaled to length 1. A zero vector stays zero. */
    fun normalized(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x
        val norm = sqrt(sum)
        if (norm == 0.0) return v.copyOf()
        return FloatArray(v.size) { (v[it] / norm).toFloat() }
    }

    /** Cosine similarity between two embeddings of the same size, in [-1, 1]. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "embedding sizes differ: ${a.size} vs ${b.size}" }
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            na += a[i].toDouble() * a[i]
            nb += b[i].toDouble() * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    /** Element-wise mean of several embeddings, normalized. Used to summarize one person. */
    fun mean(list: List<FloatArray>): FloatArray {
        require(list.isNotEmpty()) { "no embedding" }
        val out = FloatArray(list[0].size)
        for (v in list) for (i in out.indices) out[i] += v[i]
        return normalized(out)
    }
}
