package com.songerizer.ml

import kotlin.math.sqrt

/**
 * Small shared vector helpers for Einstein's search (see EinsteinRepository). The song
 * embeddings are already L2-normalized (see MiniLmEmbedder / pop_embeddings_all-MiniLM-L6-v2.py),
 * so cosine similarity is just a dot product -- but [cosine] normalizes defensively so it's
 * also correct for a freshly averaged centroid that hasn't been re-normalized.
 */
object VectorMath {

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 0f) dot / denom else 0f
    }

    /** Mean of [vectors], re-normalized to unit length. Null when [vectors] is empty. */
    fun centroid(vectors: List<FloatArray>): FloatArray? {
        if (vectors.isEmpty()) return null
        val dim = vectors[0].size
        val mean = FloatArray(dim)
        for (v in vectors) for (d in 0 until dim) mean[d] += v[d]
        for (d in 0 until dim) mean[d] /= vectors.size
        return normalize(mean)
    }

    fun normalize(v: FloatArray): FloatArray {
        var normSq = 0f
        for (x in v) normSq += x * x
        val norm = sqrt(normSq)
        if (norm > 0f) for (i in v.indices) v[i] /= norm
        return v
    }
}
