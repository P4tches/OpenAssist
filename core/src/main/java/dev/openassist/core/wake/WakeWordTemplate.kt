package dev.openassist.core.wake

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * An enrolled wake phrase represented as a sequence of MFCC+delta vectors.
 * Stored locally (DataStore) as a compact Base64 blob.
 */
class WakeWordTemplate private constructor(
    val frames: List<FloatArray>
) {
    val frameCount: Int get() = frames.size
    val featureDim: Int get() = frames.firstOrNull()?.size ?: 0

    fun encode(): String {
        val dims = featureDim
        val buffer = ByteBuffer.allocate(16 + frames.size * dims * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(FORMAT_VERSION)
        buffer.putInt(frames.size)
        buffer.putInt(dims)
        buffer.putInt(0)
        for (frame in frames) {
            for (value in frame) buffer.putFloat(value)
        }
        return Base64.getEncoder().encodeToString(buffer.array())
    }

    companion object {
        private const val FORMAT_VERSION = 1

        fun fromFrames(frames: List<FloatArray>): WakeWordTemplate {
            require(frames.isNotEmpty()) { "Template needs at least one frame" }
            return WakeWordTemplate(frames.map { it.copyOf() })
        }

        fun decode(raw: String): WakeWordTemplate? {
            if (raw.isBlank()) return null
            return try {
                val bytes = Base64.getDecoder().decode(raw)
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val version = buffer.int
                if (version != FORMAT_VERSION) return null
                val frameCount = buffer.int
                val dims = buffer.int
                buffer.int
                if (frameCount <= 0 || dims !in 1..128) return null
                if (buffer.remaining() < frameCount * dims * 4) return null
                val frames = List(frameCount) {
                    FloatArray(dims) { buffer.float }
                }
                if (frames.any { frame -> frame.any { !it.isFinite() } }) return null
                WakeWordTemplate(frames)
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Builds a template from a short enrollment recording by trimming
         * silence around the loudest region.
         */
        fun fromPcm(
            pcm: ShortArray,
            extractor: MfccExtractor = MfccExtractor(),
            minFrames: Int = 12
        ): WakeWordTemplate? {
            val frames = extractor.extractPcm(pcm)
            if (frames.size < minFrames) return null
            val maxDb = frames.maxOf { it.db }
            val threshold = max(maxDb - 25f, -55f)
            val first = frames.indexOfFirst { it.db >= threshold }
            val last = frames.indexOfLast { it.db >= threshold }
            if (first < 0 || last < first) return null
            val start = (first - 2).coerceAtLeast(0)
            val end = (last + 3).coerceAtMost(frames.size)
            val selected = frames.subList(start, end).map { it.features.copyOf() }
            if (selected.size < minFrames) return null
            return WakeWordTemplate(selected)
        }
    }
}

/** Mean-normalizes a feature sequence for speaker/level robustness. */
internal fun normalizeFrames(frames: List<FloatArray>, meanFrameCount: Int = frames.size): List<FloatArray> {
    if (frames.isEmpty()) return emptyList()
    val dims = frames.first().size
    val usable = meanFrameCount.coerceIn(1, frames.size)
    val mean = FloatArray(dims)
    for (i in 0 until usable) {
        val frame = frames[i]
        for (d in 0 until dims) mean[d] += frame[d]
    }
    for (d in 0 until dims) mean[d] /= usable
    return frames.map { frame ->
        FloatArray(dims) { d -> frame[d] - mean[d] }
    }
}

/**
 * Open-ended DTW matcher. The enrolled template may match a prefix of the
 * candidate utterance (e.g. "hey assistant, what time is it?") and may start
 * slightly inside the detected speech segment.
 */
class WakeWordMatcher(
    template: WakeWordTemplate,
    val threshold: Float
) {
    private val templateFrames: List<FloatArray> = normalizeFrames(template.frames)
    val templateFrameCount: Int get() = templateFrames.size

    fun score(candidate: List<FloatArray>): Float {
        if (candidate.isEmpty() || templateFrames.isEmpty()) return Float.POSITIVE_INFINITY
        val m = templateFrames.size
        val n = candidate.size
        if (n < minCandidateFrames()) return Float.POSITIVE_INFINITY
        val meanN = min(n, m)
        val c = normalizeFrames(candidate, meanN)

        // Allow only a small start offset (VAD pre-roll), but not an
        // arbitrary mid-utterance start, which caused many false triggers.
        // The end stays free so "wake phrase + command" still matches.
        var prev = FloatArray(n + 1)
        var curr = FloatArray(n + 1)
        for (j in 0..n) prev[j] = if (j <= maxStartFrames) 0f else Float.POSITIVE_INFINITY
        for (i in 1..m) {
            curr[0] = Float.POSITIVE_INFINITY
            val t = templateFrames[i - 1]
            for (j in 1..n) {
                val cost = frameDistance(t, c[j - 1])
                val best = min(prev[j - 1], min(prev[j], curr[j - 1]))
                curr[j] = best + cost
            }
            val swap = prev
            prev = curr
            curr = swap
        }
        var bestEnd = Float.POSITIVE_INFINITY
        for (j in 1..n) {
            if (prev[j] < bestEnd) bestEnd = prev[j]
        }
        return bestEnd / m
    }

    fun matches(candidate: List<FloatArray>): Boolean = score(candidate) <= threshold

    private fun minCandidateFrames(): Int = max(6, (templateFrameCount * 0.55f).toInt())

    private val maxStartFrames: Int = 15

    private fun frameDistance(a: FloatArray, b: FloatArray): Float {
        val dims = min(a.size, b.size)
        if (dims == 0) return Float.POSITIVE_INFINITY
        var sum = 0f
        for (i in 0 until dims) sum += abs(a[i] - b[i])
        return sum / dims
    }
}

/** Streaming VAD + wake-phrase detector over [FeatureFrame]s. */
class WakeWordDetector(
    template: WakeWordTemplate,
    sensitivity: Float = DEFAULT_SENSITIVITY,
    private val silenceFrames: Int = 20,
    private val cooldownFrames: Int = 70
) {
    val threshold: Float = thresholdForSensitivity(sensitivity)
    private val matcher = WakeWordMatcher(template, threshold)
    private val utterance = ArrayList<FloatArray>()
    private val recent = ArrayDeque<FloatArray>()
    private var noiseFloorDb = -52f
    private var inUtterance = false
    private var silenceRun = 0
    private var framesSinceCheck = 0
    private var speechFrames = 0
    private var confirmations = 0
    private var cooldown = 0
    private val maxUtteranceFrames = max(300, template.frameCount * 3)

    fun onFrame(frame: FeatureFrame): Boolean {
        if (cooldown > 0) cooldown--
        val speech = frame.db > max(noiseFloorDb + SPEECH_MARGIN_DB, ABSOLUTE_SPEECH_DB)
        if (!speech) {
            noiseFloorDb = 0.95f * noiseFloorDb + 0.05f * frame.db.coerceIn(-70f, -20f)
        }
        if (!inUtterance) {
            if (speech) {
                inUtterance = true
                utterance.clear()
                utterance.addAll(recent)
                utterance.add(frame.features)
                recent.clear()
                silenceRun = 0
                framesSinceCheck = 0
                speechFrames = 0
                confirmations = 0
            } else {
                recent.addLast(frame.features)
                while (recent.size > 2) recent.removeFirst()
            }
            return false
        }

        if (speech) {
            silenceRun = 0
            utterance.add(frame.features)
            framesSinceCheck++
            speechFrames++
        } else {
            silenceRun++
            if (silenceRun <= 10) utterance.add(frame.features)
        }

        if (utterance.size > maxUtteranceFrames) {
            resetUtterance()
            return false
        }

        val minLen = max(6, (matcher.templateFrameCount * 0.6f).toInt())
        val minSpeechFrames = max(4, (matcher.templateFrameCount * 0.4f).toInt())
        if (speech && framesSinceCheck >= 8 && utterance.size >= minLen &&
            speechFrames >= minSpeechFrames
        ) {
            framesSinceCheck = 0
            if (cooldown == 0) {
                if (matcher.matches(utterance)) {
                    confirmations++
                    if (confirmations >= 2) {
                        trigger()
                        return true
                    }
                } else {
                    confirmations = 0
                }
            }
        }
        if (silenceRun >= silenceFrames) {
            val matched = cooldown == 0 &&
                utterance.size >= minLen &&
                speechFrames >= minSpeechFrames &&
                matcher.score(utterance) <= threshold
            resetUtterance()
            if (matched) {
                trigger()
                return true
            }
        }
        return false
    }

    fun reset() {
        inUtterance = false
        silenceRun = 0
        framesSinceCheck = 0
        speechFrames = 0
        confirmations = 0
        cooldown = 0
        utterance.clear()
        recent.clear()
        noiseFloorDb = -52f
    }

    private fun trigger() {
        resetUtterance()
        cooldown = cooldownFrames
    }

    private fun resetUtterance() {
        inUtterance = false
        silenceRun = 0
        framesSinceCheck = 0
        speechFrames = 0
        confirmations = 0
        utterance.clear()
        recent.clear()
    }

    companion object {
        const val DEFAULT_SENSITIVITY = 0.5f
        private const val SPEECH_MARGIN_DB = 8f
        private const val ABSOLUTE_SPEECH_DB = -42f

        /** Maps a 0..1 UI sensitivity to a DTW distance threshold (higher = more permissive). */
        fun thresholdForSensitivity(sensitivity: Float): Float {
            val clamped = sensitivity.coerceIn(0f, 1f)
            return 0.7f + 1.3f * clamped
        }
    }
}

/** Phrases that end an active voice conversation without sending a turn. */
object WakePhrases {
    private val dismissPhrases = setOf(
        "stop",
        "stop listening",
        "cancel",
        "never mind",
        "nevermind",
        "that's all",
        "thats all",
        "that is all",
        "thank you",
        "thanks",
        "goodbye",
        "bye",
        "dismiss",
        "exit",
        "quit",
        "end conversation"
    )

    fun isDismissPhrase(text: String): Boolean {
        val normalized = text.lowercase()
            .replace(Regex("[^a-z0-9' ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return normalized in dismissPhrases
    }
}
