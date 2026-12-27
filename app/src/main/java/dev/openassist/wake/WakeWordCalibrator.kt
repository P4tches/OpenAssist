package dev.openassist.wake

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import dev.openassist.core.wake.WakeWordTuning
import java.io.File

data class WakeWordCalibrationResult(
    val attempts: Int,
    val detections: Int,
    val sensitivity: Float,
    val threshold: Float,
    val detectedAll: Boolean,
    val attemptDetections: List<Boolean>
)

private data class CalibrationKeywords(
    val modelDir: File,
    val keywordsFile: File
)

/** Offline KWS threshold calibration from a user's recorded positive attempts. */
object WakeWordCalibrator {
    private const val SAMPLE_RATE = 16_000

    /** Checks one attempt at the most permissive threshold before accepting it. */
    fun detectsAttempt(
        context: Context,
        phrase: String,
        pcm: ShortArray
    ): Boolean {
        require(pcm.size >= SAMPLE_RATE / 4) { "Recording too short" }
        val setup = prepareKeywords(context, phrase)
        val spotter = createSpotter(setup, WakeWordTuning.MIN_THRESHOLD)
        return try {
            matchesPhrase(spotter, pcm)
        } finally {
            runCatching { spotter.release() }
        }
    }

    fun calibrate(
        context: Context,
        phrase: String,
        attempts: List<ShortArray>
    ): WakeWordCalibrationResult {
        val usable = attempts.filter { it.size >= SAMPLE_RATE / 4 }
        require(usable.isNotEmpty()) { "No usable audio recorded" }
        val setup = prepareKeywords(context, phrase)
        val detectionsByThreshold = linkedMapOf<Float, Int>()
        val attemptDetectionsByThreshold = linkedMapOf<Float, List<Boolean>>()
        for (threshold in WakeWordTuning.CALIBRATION_THRESHOLDS) {
            val spotter = createSpotter(setup, threshold)
            val attemptDetections = mutableListOf<Boolean>()
            try {
                for (pcm in usable) {
                    attemptDetections += matchesPhrase(spotter, pcm)
                }
            } finally {
                runCatching { spotter.release() }
            }
            detectionsByThreshold[threshold] = attemptDetections.count { it }
            attemptDetectionsByThreshold[threshold] = attemptDetections
        }
        val choice = WakeWordTuning.chooseCalibration(detectionsByThreshold, usable.size)
        val resolvedThreshold =
            WakeWordTuning.resolveCalibrationThreshold(choice.threshold)
        val chosenDetections = detectionsByThreshold[resolvedThreshold] ?: 0
        return WakeWordCalibrationResult(
            attempts = usable.size,
            detections = chosenDetections,
            sensitivity = choice.sensitivity,
            threshold = resolvedThreshold,
            detectedAll = chosenDetections >= usable.size,
            attemptDetections = attemptDetectionsByThreshold[resolvedThreshold]
                ?: List(usable.size) { false }
        )
    }

    private fun prepareKeywords(context: Context, phrase: String): CalibrationKeywords {
        val appContext = context.applicationContext
        val modelDir = KwsModelStore.ensureModel(appContext)
        val tokenizer = KwsTokenizer(File(modelDir, KwsModelStore.TOKENS))
        val encoded = tokenizer.encode(phrase)
            ?: throw IllegalArgumentException("Could not encode wake phrase for KWS")
        val keywordsFile = File(appContext.cacheDir, "wake_calibration_keywords.txt")
        keywordsFile.writeText(encoded + "\n")
        return CalibrationKeywords(modelDir, keywordsFile)
    }

    private fun createSpotter(setup: CalibrationKeywords, threshold: Float): KeywordSpotter =
        KeywordSpotter(
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(setup.modelDir, KwsModelStore.ENCODER).absolutePath,
                        decoder = File(setup.modelDir, KwsModelStore.DECODER).absolutePath,
                        joiner = File(setup.modelDir, KwsModelStore.JOINER).absolutePath
                    ),
                    tokens = File(setup.modelDir, KwsModelStore.TOKENS).absolutePath,
                    numThreads = 1,
                    provider = "cpu",
                    modelType = "zipformer2"
                ),
                keywordsFile = setup.keywordsFile.absolutePath,
                keywordsScore = WakeWordTuning.KEYWORDS_SCORE,
                keywordsThreshold = threshold,
                numTrailingBlanks = 2
            )
        )

    private fun matchesPhrase(spotter: KeywordSpotter, pcm: ShortArray): Boolean {
        val stream = spotter.createStream()
        return try {
            val floats = FloatArray(pcm.size) { pcm[it] / 32768.0f }
            var offset = 0
            var matched = false
            while (offset < floats.size && !matched) {
                val count = minOf(3200, floats.size - offset)
                val chunk = FloatArray(count)
                System.arraycopy(floats, offset, chunk, 0, count)
                stream.acceptWaveform(chunk, SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotBlank()) {
                        matched = true
                        break
                    }
                }
                offset += count
            }
            matched
        } finally {
            runCatching { stream.release() }
        }
    }
}
