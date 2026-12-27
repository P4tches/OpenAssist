package dev.openassist.voice

/** One-shot handoff of wake-phrase audio from WakeWordService to the assistant UI. */
object SpeakerAnchorHandoff {
    private const val STALE_AFTER_NS = 15_000_000_000L
    private val lock = Any()
    private var pcm = ShortArray(0)
    private var setAtNs = 0L

    fun set(samples: ShortArray) {
        synchronized(lock) {
            pcm = samples.copyOf()
            setAtNs = System.nanoTime()
        }
    }

    fun claim(): ShortArray? = claimAt(System.nanoTime())

    internal fun claimAt(nowNs: Long): ShortArray? = synchronized(lock) {
        if (pcm.isEmpty()) return null
        if (nowNs - setAtNs > STALE_AFTER_NS) {
            clearLocked()
            return null
        }
        val out = pcm
        clearLocked()
        out
    }

    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    private fun clearLocked() {
        pcm = ShortArray(0)
        setAtNs = 0L
    }
}
