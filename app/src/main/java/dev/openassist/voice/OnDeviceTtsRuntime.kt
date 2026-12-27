package dev.openassist.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import dev.openassist.core.data.SettingsRepository
import java.io.File

/**
 * Process-wide cache of the active on-device TTS model. Loading the ONNX
 * session takes a moment and allocates memory, so previews and the chat screen
 * share one instance.
 */
object OnDeviceTtsRuntime {
    private const val TAG = "OnDeviceTtsRuntime"
    private val lock = Any()
    private var engine: OfflineTts? = null
    private var loadedSpecId: String? = null
    private var lastError: String? = null

    fun preload(context: Context, spec: TtsModelSpec) {
        val appContext = context.applicationContext
        if (!TtsModelStore.isReady(appContext, spec)) return
        synchronized(lock) {
            if (engine != null && loadedSpecId == spec.id) return
            runCatching { getOrLoadLocked(appContext, spec) }
                .onFailure { e ->
                    lastError = e.message ?: "Could not load ${spec.displayName} model"
                    Log.e(TAG, "preload failed", e)
                }
        }
    }

    fun stream(
        context: Context,
        spec: TtsModelSpec,
        text: String,
        sid: Int,
        speed: Float,
        extra: Map<String, String>,
        onChunk: (samples: FloatArray, sampleRate: Int) -> Boolean
    ): Boolean {
        val appContext = context.applicationContext
        synchronized(lock) {
            val tts = try {
                getOrLoadLocked(appContext, spec)
            } catch (e: Exception) {
                lastError = e.message ?: "Could not load ${spec.displayName} model"
                Log.e(TAG, "load failed", e)
                return false
            }
            val sampleRate = runCatching { tts.sampleRate() }.getOrDefault(0)
            if (sampleRate <= 0) {
                lastError = "${spec.displayName} returned an invalid sample rate"
                return false
            }
            val config = GenerationConfig(
                silenceScale = 0.05f,
                speed = speed,
                sid = sid,
                extra = extra
            )
            var produced = false
            try {
                tts.generateWithConfigAndCallback(text, config) { samples ->
                    if (samples.isNotEmpty() && onChunk(samples, sampleRate)) {
                        produced = true
                        1
                    } else {
                        0
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "${spec.displayName} synthesis failed"
                Log.e(TAG, "generate failed", e)
            }
            return produced
        }
    }

    fun lastError(): String? = synchronized(lock) { lastError }

    fun release() {
        synchronized(lock) {
            runCatching { engine?.release() }
            engine = null
            loadedSpecId = null
        }
    }

    private fun getOrLoadLocked(context: Context, spec: TtsModelSpec): OfflineTts {
        val existing = engine
        if (existing != null && loadedSpecId == spec.id) return existing
        if (!TtsModelStore.isReady(context, spec)) {
            throw IllegalStateException("${spec.displayName} voice model is not downloaded")
        }
        val dir = TtsModelStore.ensureModel(context, spec)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val modelConfig = when (spec.engine) {
            SettingsRepository.TTS_ENGINE_PIPER -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(dir, "model.onnx").absolutePath,
                    lexicon = TtsModelStore.lexiconPath(dir, spec),
                    tokens = File(dir, "tokens.txt").absolutePath
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            SettingsRepository.TTS_ENGINE_KITTEN -> OfflineTtsModelConfig(
                kitten = OfflineTtsKittenModelConfig(
                    model = File(dir, "model.onnx").absolutePath,
                    voices = File(dir, "voices.bin").absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    lexicon = TtsModelStore.lexiconPath(dir, spec),
                    lengthScale = 1.0f
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            else -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = File(dir, "model.onnx").absolutePath,
                    voices = File(dir, "voices.bin").absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    lexicon = TtsModelStore.lexiconPath(dir, spec)
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
        }
        val config = OfflineTtsConfig(
            model = modelConfig,
            maxNumSentences = 1,
            silenceScale = 0.2f
        )
        runCatching { existing?.release() }
        val created = OfflineTts(assetManager = null, config = config)
        engine = created
        loadedSpecId = spec.id
        lastError = null
        return created
    }
}
