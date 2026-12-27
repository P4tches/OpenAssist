package dev.openassist.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dev.openassist.core.voice.SpeakerGatePolicy

/** Wraps sherpa-onnx speaker embeddings for lightweight same-speaker checks. */
object SpeakerVerifier {
    private const val TAG = "SpeakerVerifier"
    private const val SAMPLE_RATE = 16_000
    private val lock = Any()

    @Volatile
    private var extractor: SpeakerEmbeddingExtractor? = null

    private fun extractor(context: Context): SpeakerEmbeddingExtractor? = synchronized(lock) {
        extractor ?: runCatching {
            val appContext = context.applicationContext
            val model = SpeakerModelStore.ensureModel(appContext)
            SpeakerEmbeddingExtractor(
                assetManager = null,
                config = SpeakerEmbeddingExtractorConfig(
                    model = model.absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
            )
        }.onFailure {
            Log.w(TAG, "Could not initialize speaker embedding model", it)
        }.getOrNull()?.also { extractor = it }
    }

    fun warmUp(context: Context) {
        extractor(context)
    }

    fun embedding(context: Context, pcm16: ShortArray): FloatArray? {
        if (pcm16.size < SAMPLE_RATE / 4) return null
        val floats = FloatArray(pcm16.size) { pcm16[it] / 32768.0f }
        return embedding(context, floats, SAMPLE_RATE)
    }

    fun embedding(
        context: Context,
        audio: FloatArray,
        sampleRate: Int = SAMPLE_RATE
    ): FloatArray? = synchronized(lock) {
        if (audio.size < sampleRate / 4) return null
        val ext = extractor(context) ?: return null
        runCatching {
            val stream = ext.createStream()
            try {
                stream.acceptWaveform(audio, sampleRate)
                stream.inputFinished()
                if (!ext.isReady(stream)) null else ext.compute(stream)
            } finally {
                runCatching { stream.release() }
            }
        }.onFailure {
            Log.w(TAG, "Could not compute speaker embedding", it)
        }.getOrNull()
    }

    fun similarity(a: FloatArray, b: FloatArray): Float =
        SpeakerGatePolicy.cosineSimilarity(a, b)
}
