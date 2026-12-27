package dev.openassist.voice

/**
 * In-process PCM handoff from the wake-word listener to the chat transcriber.
 * The wake service keeps recording briefly after detections while AssistActivity
 * starts, so the first word or two aren't lost while the UI and recognizer spin up.
 */
object WakeAudioHandoff {
    private const val MAX_SAMPLES = 16_000 * 4 // four seconds of 16 kHz mono
    private const val STALE_AFTER_NS = 10_000_000_000L
    private val lock = Any()
    private var buffer = ShortArray(0)
    private var size = 0
    private var active = false
    private var claimed = false
    private var startedAtNs = 0L

    fun begin(preRoll: List<ShortArray>) {
        synchronized(lock) {
            buffer = ShortArray(0)
            size = 0
            active = true
            claimed = false
            startedAtNs = System.nanoTime()
            for (chunk in preRoll) appendLocked(chunk, chunk.size)
        }
    }

    fun append(samples: ShortArray, count: Int) {
        synchronized(lock) {
            if (!active) return
            appendLocked(samples, count)
        }
    }

    private fun appendLocked(samples: ShortArray, count: Int) {
        val take = minOf(count, MAX_SAMPLES - size)
        if (take <= 0) return
        if (size + take > buffer.size) {
            val newSize = maxOf(size + take, maxOf(1600, buffer.size * 2)).coerceAtMost(MAX_SAMPLES)
            buffer = buffer.copyOf(newSize)
        }
        System.arraycopy(samples, 0, buffer, size, take)
        size += take
    }

    fun isClaimed(): Boolean = synchronized(lock) { claimed }

    /** Called by the transcriber. Returns false when there is no pending wake audio. */
    fun claim(): Boolean = synchronized(lock) {
        if (claimed) return false
        if (!active && size == 0) return false
        if (System.nanoTime() - startedAtNs > STALE_AFTER_NS) {
            clearLocked()
            return false
        }
        claimed = true
        true
    }

    fun producerFinished() {
        synchronized(lock) { active = false }
    }

    fun awaitProducerFinished(timeoutMs: Long) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (synchronized(lock) { active } && System.nanoTime() < deadline) {
            try {
                Thread.sleep(5)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    fun drain(): ShortArray = synchronized(lock) {
        val out = buffer.copyOf(size)
        clearLocked()
        out
    }

    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    private fun clearLocked() {
        buffer = ShortArray(0)
        size = 0
        active = false
        claimed = false
        startedAtNs = 0L
    }
}
