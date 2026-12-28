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
    @Volatile
    private var required: Boolean = false

    val isActive: Boolean get() = anchor != null
    val isRequired: Boolean get() = required

    fun setAnchor(embedding: FloatArray?, required: Boolean = embedding != null) {
        anchor = embedding
        this.required = required
        Log.i(
            TAG,
            when {
                embedding != null -> "Speaker gate anchored"
                required -> "Speaker gate required but unavailable"
                else -> "Speaker gate inactive"
            }
        )
    }

    fun clear() {
        anchor = null
        required = false
    }

    fun acceptsPcm16(context: Context, pcm16: ShortArray): Boolean {
        val reference = anchor ?: return !required
        if (pcm16.isEmpty()) return false
        val embedding = SpeakerVerifier.embedding(context, pcm16) ?: return false
        return compare(reference, embedding)
    }

    fun acceptsFloats(context: Context, audio: FloatArray?): Boolean {
        val reference = anchor ?: return !required
        if (audio == null || audio.isEmpty()) return false
        val embedding = SpeakerVerifier.embedding(context, audio) ?: return false
        return compare(reference, embedding)
    }

    private fun compare(reference: FloatArray, embedding: FloatArray): Boolean {
        val score = SpeakerGatePolicy.cosineSimilarity(reference, embedding)
        val accepted = SpeakerGatePolicy.shouldAccept(reference, embedding)
        Log.d(TAG, "Speaker similarity=$score accepted=$accepted")
        return accepted
    }
}
