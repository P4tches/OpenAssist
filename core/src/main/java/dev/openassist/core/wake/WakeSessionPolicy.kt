package dev.openassist.core.wake

/** Timing rules for a wake-word-triggered conversation. */
object WakeSessionPolicy {
    const val CONTINUE_WINDOW_MS: Long = 2 * 60 * 1000L

    fun shouldContinueConversation(
        lastActivityAt: Long?,
        now: Long = System.currentTimeMillis(),
        windowMs: Long = CONTINUE_WINDOW_MS
    ): Boolean {
        if (lastActivityAt == null) return false
        val elapsed = now - lastActivityAt
        return elapsed in 0..windowMs
    }
}
