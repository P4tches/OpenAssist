package dev.openassist.core.wake

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One analysis frame of the wake-word front end. */
class FeatureFrame(
    val features: FloatArray,
    val db: Float
)

/**
 * Small, dependency-free MFCC extractor tuned for 16 kHz mono speech.
 *
 * Produces 13 static cepstral coefficients plus 13 causal delta coefficients
 * per 25 ms frame (10 ms hop). The same pipeline is used for enrollment and
 * live detection so templates and audio are directly comparable.
 */
class MfccExtractor(
    val sampleRate: Int = 16_000,
    val frameSize: Int = 400,
    val hopSize: Int = 160,
    val fftSize: Int = 512,
    val numMelFilters: Int = 26,
    val numCoeffs: Int = 13
) {
    val staticDim: Int get() = numCoeffs
    val featureDim: Int get() = numCoeffs * 2
    val frameDurationMs: Float get() = frameSize * 1000f / sampleRate

    private val window = FloatArray(frameSize) { i ->
        0.54f - 0.46f * cos(2.0 * PI * i / (frameSize - 1)).toFloat()
    }
    private val melWeights: Array<FloatArray>
    private val dct: Array<FloatArray>

    init {
        require(frameSize <= fftSize) { "frameSize must not exceed fftSize" }
        require(hopSize in 1..frameSize) { "hopSize must be inside the frame" }
        val bins = fftSize / 2 + 1
        melWeights = Array(numMelFilters) { FloatArray(bins) }
        val minMel = hzToMel(80.0)
        val maxMel = hzToMel(minOf(7600.0, sampleRate / 2.0 - 100.0))
        val centers = DoubleArray(numMelFilters + 2) { i ->
            melToHz(minMel + (maxMel - minMel) * i / (numMelFilters + 1))
        }
        for (filter in 0 until numMelFilters) {
            val left = centers[filter]
            val center = centers[filter + 1]
            val right = centers[filter + 2]
            for (bin in 0 until bins) {
                val hz = bin * sampleRate.toDouble() / fftSize
                val weight = when {
                    hz <= left || hz >= right -> 0.0
                    hz <= center -> (hz - left) / (center - left)
                    else -> (right - hz) / (right - center)
                }
                melWeights[filter][bin] = weight.toFloat()
            }
        }
        dct = Array(numCoeffs) { k ->
            val scale = sqrt(if (k == 0) 1.0 / numMelFilters else 2.0 / numMelFilters)
            FloatArray(numMelFilters) { m ->
                (scale * cos(PI * k * (m + 0.5) / numMelFilters)).toFloat()
            }
        }
    }

    /** Extract MFCC+delta frames from a complete mono 16-bit recording. */
    fun extractPcm(pcm: ShortArray): List<FeatureFrame> {
        if (pcm.size < frameSize) return emptyList()
        val out = ArrayList<FeatureFrame>()
        var prevStatic: FloatArray? = null
        var offset = 0
        while (offset + frameSize <= pcm.size) {
            val (static, db) = staticFrame(pcm, offset)
            val features = withDelta(static, prevStatic)
            prevStatic = static
            out += FeatureFrame(features, db)
            offset += hopSize
        }
        return out
    }

    internal fun staticFrame(samples: ShortArray, offset: Int): Pair<FloatArray, Float> {
        val real = FloatArray(fftSize)
        val imag = FloatArray(fftSize)
        var sumSquares = 0.0
        var previous = 0f
        for (i in 0 until frameSize) {
            val sample = samples[offset + i].toFloat() / 32768f
            sumSquares += sample * sample
            val emphasized = if (i == 0) sample else sample - 0.97f * previous
            previous = sample
            real[i] = emphasized * window[i]
        }
        val rms = sqrt(sumSquares / frameSize)
        val db = (20.0 * log10(rms + 1e-9)).toFloat()
        fft(real, imag)
        val power = FloatArray(fftSize / 2 + 1) { bin ->
            real[bin] * real[bin] + imag[bin] * imag[bin]
        }
        val logMel = FloatArray(numMelFilters) { filter ->
            val weights = melWeights[filter]
            var energy = 0f
            for (bin in weights.indices) {
                if (weights[bin] != 0f) energy += power[bin] * weights[bin]
            }
            ln((energy + 1e-10f).toDouble()).toFloat()
        }
        val mfcc = FloatArray(numCoeffs) { k ->
            var sum = 0f
            val row = dct[k]
            for (m in 0 until numMelFilters) sum += logMel[m] * row[m]
            sum
        }
        return mfcc to db
    }

    internal fun withDelta(current: FloatArray, previous: FloatArray?): FloatArray {
        val out = FloatArray(numCoeffs * 2)
        for (i in 0 until numCoeffs) {
            out[i] = current[i]
            out[numCoeffs + i] = if (previous == null) 0f else current[i] - previous[i]
        }
        return out
    }

    private fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val wRealStep = cos(angle).toFloat()
            val wImagStep = sin(angle).toFloat()
            var start = 0
            while (start < n) {
                var wReal = 1f
                var wImag = 0f
                for (k in 0 until length / 2) {
                    val a = start + k
                    val b = a + length / 2
                    val xr = real[b] * wReal - imag[b] * wImag
                    val xi = real[b] * wImag + imag[b] * wReal
                    real[b] = real[a] - xr
                    imag[b] = imag[a] - xi
                    real[a] += xr
                    imag[a] += xi
                    val nextReal = wReal * wRealStep - wImag * wImagStep
                    wImag = wReal * wImagStep + wImag * wRealStep
                    wReal = nextReal
                }
                start += length
            }
            length = length shl 1
        }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
}

/**
 * Stateful streaming wrapper that turns arbitrary PCM chunks into MFCC frames.
 */
class MfccStream(val extractor: MfccExtractor = MfccExtractor()) {
    private var pending = ShortArray(0)
    private var previousStatic: FloatArray? = null

    fun push(samples: ShortArray, offset: Int = 0, count: Int = samples.size - offset): List<FeatureFrame> {
        if (count <= 0) return emptyList()
        val combined = ShortArray(pending.size + count)
        System.arraycopy(pending, 0, combined, 0, pending.size)
        System.arraycopy(samples, offset, combined, pending.size, count)
        val frames = ArrayList<FeatureFrame>()
        var position = 0
        while (position + extractor.frameSize <= combined.size) {
            val (static, db) = extractor.staticFrame(combined, position)
            val features = extractor.withDelta(static, previousStatic)
            previousStatic = static
            frames += FeatureFrame(features, db)
            position += extractor.hopSize
        }
        pending = if (position > 0) combined.copyOfRange(position, combined.size) else combined
        return frames
    }

    fun reset() {
        pending = ShortArray(0)
        previousStatic = null
    }
}
