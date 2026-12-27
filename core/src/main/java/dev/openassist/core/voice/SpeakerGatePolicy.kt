package dev.openassist.core.voice

import kotlin.math.sqrt

/** Pure scoring/decision logic for the loose per-session speaker gate. */
object SpeakerGatePolicy {
    const val SIMILARITY_THRESHOLD = 0.30f

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-12) 0f else (dot / denom).toFloat()
    }

    /**
     * Accepts by default when either side is unavailable, so a missing model or
     * too-short audio never blocks normal assistant use.
     */
    fun shouldAccept(
        anchor: FloatArray?,
        candidate: FloatArray?,
        threshold: Float = SIMILARITY_THRESHOLD
    ): Boolean {
        if (anchor == null || candidate == null) return true
        if (anchor.isEmpty() || candidate.isEmpty() || anchor.size != candidate.size) return true
        return cosineSimilarity(anchor, candidate) >= threshold
    }
}
