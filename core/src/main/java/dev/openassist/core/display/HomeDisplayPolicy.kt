package dev.openassist.core.display

import kotlin.math.log10

/** Pure timing/brightness policy for Home Display idle dimming. */
object HomeDisplayPolicy {
    const val IDLE_DIM_DELAY_MS = 60_000L
    const val FALLBACK_DIMMED_BRIGHTNESS = 0.15f

    fun dimBrightnessForLux(lux: Float): Float {
        val normalized = (log10(lux.coerceAtLeast(0f) + 1f) / 3f).coerceIn(0f, 1f)
        return 0.02f + 0.53f * normalized
    }

    fun shouldStartDimmed(): Boolean = true

    fun shouldScheduleDim(active: Boolean, interactionNonce: Int): Boolean =
        !active && interactionNonce > 0
}
