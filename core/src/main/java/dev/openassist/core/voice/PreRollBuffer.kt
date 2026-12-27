package dev.openassist.core.voice

/** Keeps a bounded rolling window of recent 16-bit audio samples without per-append allocations. */
class PreRollBuffer(private val maxSamples: Int) {
    private val capacity = maxSamples.coerceAtLeast(0)
    private val buffer = ShortArray(capacity)
    private var writeIndex = 0
    private var stored = 0

    val size: Int get() = stored

    fun append(samples: ShortArray, count: Int = samples.size) {
        val take = minOf(count, samples.size)
        if (take <= 0 || capacity == 0) return
        val keep = minOf(take, capacity)
        val sourceOffset = take - keep
        for (i in 0 until keep) {
            buffer[writeIndex] = samples[sourceOffset + i]
            writeIndex = (writeIndex + 1) % capacity
        }
        stored = minOf(capacity, stored + keep)
    }

    fun takeLast(samples: Int): ShortArray {
        val want = minOf(samples.coerceAtLeast(0), stored)
        if (want <= 0) return ShortArray(0)
        val out = ShortArray(want)
        var index = ((writeIndex - want) % capacity + capacity) % capacity
        for (i in 0 until want) {
            out[i] = buffer[index]
            index = (index + 1) % capacity
        }
        return out
    }

    fun clear() {
        writeIndex = 0
        stored = 0
    }
}
