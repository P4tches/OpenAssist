package dev.openassist.core.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDisplayPolicyTest {
    @Test
    fun `dim brightness is bounded and increases with ambient light`() {
        assertEquals(0.02f, HomeDisplayPolicy.dimBrightnessForLux(0f), 1e-6f)
        assertEquals(
            HomeDisplayPolicy.dimBrightnessForLux(0f),
            HomeDisplayPolicy.dimBrightnessForLux(-10f),
            1e-6f
        )
        assertEquals(0.39f, HomeDisplayPolicy.dimBrightnessForLux(124f), 0.02f)
        assertTrue(
            HomeDisplayPolicy.dimBrightnessForLux(500f) >
                HomeDisplayPolicy.dimBrightnessForLux(124f)
        )
        assertTrue(
            HomeDisplayPolicy.dimBrightnessForLux(1_000f) >
                HomeDisplayPolicy.dimBrightnessForLux(500f)
        )
        assertEquals(0.55f, HomeDisplayPolicy.dimBrightnessForLux(1_000_000f), 1e-4f)
    }

    @Test
    fun `fresh launch starts dimmed and only schedules dim after interaction`() {
        assertTrue(HomeDisplayPolicy.shouldStartDimmed())
        assertFalse(HomeDisplayPolicy.shouldScheduleDim(active = true, interactionNonce = 1))
        assertFalse(HomeDisplayPolicy.shouldScheduleDim(active = false, interactionNonce = 0))
        assertTrue(HomeDisplayPolicy.shouldScheduleDim(active = false, interactionNonce = 1))
        assertEquals(60_000L, HomeDisplayPolicy.IDLE_DIM_DELAY_MS)
        assertEquals(0.15f, HomeDisplayPolicy.FALLBACK_DIMMED_BRIGHTNESS, 1e-6f)
    }

    @Test
    fun `speech duration estimate grows with words and punctuation`() {
        assertEquals(0L, HomeDisplayPolicy.estimateSpeechDurationMs("   "))
        val short = HomeDisplayPolicy.estimateSpeechDurationMs("Hello there")
        val long = HomeDisplayPolicy.estimateSpeechDurationMs(
            "Hello there. This is a much longer response with several words."
        )
        assertTrue(short >= 2_000L)
        assertTrue(long > short)
    }
}
