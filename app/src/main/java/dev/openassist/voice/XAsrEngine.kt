package dev.openassist.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.HomophoneReplacerConfig
import com.k2fsa.sherpa.onnx.OnlineCtcFstDecoderConfig
import com.k2fsa.sherpa.onnx.OnlineLMConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Process-wide cache for the X-ASR recognizer. Model loading takes a couple of
 * seconds on the phone, so keeping it warm avoids losing the start of the first
 * utterance after a wake word.
 */
object XAsrEngine {
    private val lock = Any()
    private var cachedId: String? = null
    private var recognizer: OnlineRecognizer? = null

    fun get(context: Context, spec: XAsrModelSpec): OnlineRecognizer {
        synchronized(lock) {
            val existing = recognizer
            if (existing != null && cachedId == spec.id) return existing
            val appContext = context.applicationContext
            val modelDir = XAsrModelStore.ensureModel(appContext, spec)
            val created = OnlineRecognizer(
                assetManager = null,
                config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = File(modelDir, XAsrModelStore.ENCODER).absolutePath,
                            decoder = File(modelDir, XAsrModelStore.DECODER).absolutePath,
                            joiner = File(modelDir, XAsrModelStore.JOINER).absolutePath
                        ),
                        tokens = File(modelDir, XAsrModelStore.TOKENS).absolutePath,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu",
                        modelType = "zipformer2"
                    ),
                    lmConfig = OnlineLMConfig(),
                    ctcFstDecoderConfig = OnlineCtcFstDecoderConfig(),
                    hr = HomophoneReplacerConfig(),
                    endpointConfig = EndpointConfig(
                        rule1 = EndpointRule(
                            mustContainNonSilence = false,
                            minTrailingSilence = 1.2f,
                            minUtteranceLength = 0f
                        ),
                        rule2 = EndpointRule(
                            mustContainNonSilence = true,
                            minTrailingSilence = 0.6f,
                            minUtteranceLength = 0f
                        ),
                        rule3 = EndpointRule(
                            mustContainNonSilence = false,
                            minTrailingSilence = 0f,
                            minUtteranceLength = 20f
                        )
                    ),
                    enableEndpoint = true,
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 4
                )
            )
            runCatching { existing?.release() }
            recognizer = created
            cachedId = spec.id
            return created
        }
    }

    fun isLoaded(id: String? = null): Boolean = synchronized(lock) {
        recognizer != null && (id == null || cachedId == id)
    }
}
