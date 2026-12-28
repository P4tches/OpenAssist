package dev.openassist.core.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordTuningTest {
    @Test
    fun `sensitivity and threshold map inversely`() {
        assertEquals(0.35f, WakeWordTuning.thresholdForSensitivity(0f), 1e-5f)
        assertEquals(0.20f, WakeWordTuning.thresholdForSensitivity(0.5f), 1e-5f)
        assertEquals(0.05f, WakeWordTuning.thresholdForSensitivity(1f), 1e-5f)
        for (s in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val roundTrip = WakeWordTuning.sensitivityForThreshold(
                WakeWordTuning.thresholdForSensitivity(s)
            )
            assertEquals(s, roundTrip, 1e-4f)
        }
    }

    @Test
    fun `calibration chooses a margin above the hardest fully detected threshold`() {
        val detections = mapOf(
            0.35f to 1,
            0.30f to 2,
            0.25f to 3,
            0.20f to 3,
            0.15f to 3
        )
        val choice = WakeWordTuning.chooseCalibration(detections, totalAttempts = 3)
        assertEquals(0.20f, choice.threshold, 1e-5f)
        assertEquals(0.5f, choice.sensitivity, 1e-5f)
    }

    @Test
    fun `partial calibration moves to a more sensitive threshold`() {
        val detections = mapOf(
            0.35f to 0,
            0.30f to 1,
            0.25f to 2,
            0.20f to 2,
            0.15f to 2
        )
        val choice = WakeWordTuning.chooseCalibration(detections, totalAttempts = 3)
        assertEquals(0.15f, choice.threshold, 1e-5f)
        assertTrue(choice.sensitivity > 0.5f)
    }

    @Test
    fun `calibration never makes detection stricter than the default sensitivity`() {
        val detections = mapOf(
            0.35f to 3,
            0.30f to 3,
            0.25f to 3,
            0.20f to 3,
            0.15f to 3
        )
        val choice = WakeWordTuning.chooseCalibration(detections, totalAttempts = 3)
        assertEquals(0.5f, choice.sensitivity, 1e-5f)
        assertEquals(0.20f, choice.threshold, 1e-5f)
    }

    @Test
    fun `derived calibration threshold resolves to the exact tested key`() {
        val detections = mapOf(
            0.35f to 3,
            0.30f to 3,
            0.25f to 3,
            0.20f to 3
        )
        val choice = WakeWordTuning.chooseCalibration(detections, totalAttempts = 3)
        assertEquals(0.20f, WakeWordTuning.resolveCalibrationThreshold(choice.threshold), 0f)
    }

    @Test
    fun `no detections falls back to maximum sensitivity`() {
        val detections = mapOf(0.35f to 0, 0.20f to 0, 0.05f to 0)
        val choice = WakeWordTuning.chooseCalibration(detections, totalAttempts = 3)
        assertEquals(1f, choice.sensitivity, 1e-5f)
        assertEquals(WakeWordTuning.MIN_THRESHOLD, choice.threshold, 1e-5f)
    }

    @Test
    fun `phrase threshold overrides global sensitivity when calibrated`() {
        assertEquals(
            0.12f,
            WakeWordTuning.effectiveThreshold(0.12f, globalSensitivity = 0f),
            1e-5f
        )
        assertEquals(
            WakeWordTuning.thresholdForSensitivity(0.75f),
            WakeWordTuning.effectiveThreshold(null, globalSensitivity = 0.75f),
            1e-5f
        )
    }

    @Test
    fun `keyword line embeds per-keyword threshold token`() {
        assertEquals(
            "▁HE Y ▁AS S IST ANT #0.2000",
            WakeWordTuning.keywordLine("▁HE Y ▁AS S IST ANT", 0.2f)
        )
    }
}
