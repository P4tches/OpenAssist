package dev.openassist.core.wake

import java.util.Locale
import kotlin.math.abs

/** Shared KWS threshold/margin policy for live listening and voice calibration. */
object WakeWordTuning {
    const val KEYWORDS_SCORE = 2.0f
    const val MIN_CALIBRATION_ATTEMPTS = 2
    const val TARGET_CALIBRATION_ATTEMPTS = 3

    // Positive-only calibration should never make live detection stricter than
    // the default; it can only boost sensitivity when attempts need it.
    const val MIN_CALIBRATION_SENSITIVITY = 0.5f
    const val MIN_THRESHOLD = 0.05f
    const val MAX_THRESHOLD = 0.35f
    const val CALIBRATION_MARGIN = 0.05f
    val CALIBRATION_THRESHOLDS = floatArrayOf(0.35f, 0.30f, 0.25f, 0.20f, 0.15f, 0.10f, 0.05f)

    data class CalibrationChoice(
        val sensitivity: Float,
        val threshold: Float
    )

    fun thresholdForSensitivity(sensitivity: Float): Float {
        val clamped = sensitivity.coerceIn(0f, 1f)
        return MAX_THRESHOLD - (MAX_THRESHOLD - MIN_THRESHOLD) * clamped
    }

    fun sensitivityForThreshold(threshold: Float): Float {
        val span = MAX_THRESHOLD - MIN_THRESHOLD
        return ((MAX_THRESHOLD - threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)) / span)
            .coerceIn(0f, 1f)
    }

    /** Threshold to use for a phrase: its calibrated value, or the global fallback. */
    fun effectiveThreshold(calibratedThreshold: Float?, globalSensitivity: Float): Float =
        (calibratedThreshold ?: thresholdForSensitivity(globalSensitivity))
            .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)

    /**
     * Formats a keywords-file line for sherpa-onnx, whose encoder accepts a
     * trailing `#threshold` token to override `keywordsThreshold` per keyword.
     */
    fun keywordLine(encodedTokens: String, threshold: Float): String {
        val clamped = threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        val formatted = String.format(Locale.US, "%.4f", clamped)
        return "$encodedTokens #$formatted"
    }

    /** Snaps a derived threshold back to the nearest tested threshold key. */
    fun resolveCalibrationThreshold(threshold: Float): Float =
        CALIBRATION_THRESHOLDS.minByOrNull { abs(it - threshold) } ?: threshold

    /**
     * Picks a threshold/margin from positive-sample detection counts.
     * Highest detected threshold = least sensitive setting that still worked;
     * subtract a margin so the final setting favors reliable detection.
     */
    fun chooseCalibration(
        detectionsByThreshold: Map<Float, Int>,
        totalAttempts: Int
    ): CalibrationChoice {
        val total = totalAttempts.coerceAtLeast(1)
        val ordered = detectionsByThreshold.entries.sortedByDescending { it.key }
        val strictestAllowed = thresholdForSensitivity(MIN_CALIBRATION_SENSITIVITY)
        val fullThreshold = ordered.firstOrNull { it.value >= total }?.key
        if (fullThreshold != null) {
            val chosen = (fullThreshold - CALIBRATION_MARGIN)
                .coerceAtMost(strictestAllowed)
                .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
            return CalibrationChoice(sensitivityForThreshold(chosen), chosen)
        }
        val bestCount = ordered.maxOfOrNull { it.value } ?: 0
        if (bestCount <= 0) {
            return CalibrationChoice(1f, MIN_THRESHOLD)
        }
        val bestThreshold = ordered.filter { it.value == bestCount }.maxOfOrNull { it.key }
            ?: MIN_THRESHOLD
        val chosen = (bestThreshold - CALIBRATION_MARGIN * 2f)
            .coerceAtMost(strictestAllowed)
            .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        return CalibrationChoice(sensitivityForThreshold(chosen), chosen)
    }
}
