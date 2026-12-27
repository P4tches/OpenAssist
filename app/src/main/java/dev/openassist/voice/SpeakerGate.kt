package dev.openassist.voice

import android.content.Context
import android.util.Log
import dev.openassist.core.voice.SpeakerGatePolicy

/**
 * Loose per-session speaker gate anchored to the voice that said the wake word.
 * Not persistent enrollment: cleared when the conversation ends.
 */
object SpeakerGate {
    private const val TAG = "SpeakerGate"
    @Volatile
    private var anchor: FloatArray? = null

    val isActive: Boolean get() = anchor != null

    fun setAnchor(embedding: FloatArray?) {
        anchor = embedding
        Log.i(TAG, if (embedding != null) "Speaker gate anchored" else "Speaker gate inactive")
    }

    fun clear() {
        anchor = null
    }

    fun acceptsPcm16(context: Context, pcm16: ShortArray): Boolean {
        if (anchor == null) return true
        val embedding = SpeakerVerifier.embedding(context, pcm16) ?: return true
        return compare(embedding)
    }

    fun acceptsFloats(context: Context, audio: FloatArray?): Boolean {
        if (anchor == null) return true
        if (audio == null || audio.isEmpty()) return true
        val embedding = SpeakerVerifier.embedding(context, audio) ?: return true
        return compare(embedding)
    }

    private fun compare(embedding: FloatArray): Boolean {
        val reference = anchor ?: return true
        val score = SpeakerGatePolicy.cosineSimilarity(reference, embedding)
        val accepted = SpeakerGatePolicy.shouldAccept(reference, embedding)
        Log.d(TAG, "Speaker similarity=$score accepted=$accepted")
        return accepted
    }
}
