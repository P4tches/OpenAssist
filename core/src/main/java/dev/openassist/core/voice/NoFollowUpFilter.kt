package dev.openassist.core.voice

/** Marker an LLM can append to a reply to end the voice session after TTS. */
object NoFollowUpMarker {
    const val TOKEN = "[[NO_FOLLOWUP]]"
    val ACCEPTED_TOKENS = listOf(TOKEN, "[NO_FOLLOWUP]")
}

/**
 * Streaming filter that removes no-follow-up marker tokens before text reaches
 * the UI or TTS. Holds back possible marker suffixes split across deltas.
 */
class NoFollowUpStreamFilter(
    private val markers: List<String> = NoFollowUpMarker.ACCEPTED_TOKENS
) {
    var noFollowUpExpected: Boolean = false
        private set

    private val pending = StringBuilder()

    fun append(delta: String): String {
        pending.append(delta)
        removeCompleteMarkers()
        val holdBack = longestMarkerPrefixSuffix()
        val emitLength = pending.length - holdBack
        if (emitLength <= 0) return ""
        val out = pending.substring(0, emitLength)
        pending.delete(0, emitLength)
        return out
    }

    fun finish(): String {
        removeCompleteMarkers()
        val out = pending.toString()
        pending.clear()
        return out
    }

    private fun removeCompleteMarkers() {
        var changed = true
        while (changed) {
            changed = false
            for (marker in markers) {
                val index = pending.indexOf(marker, 0, ignoreCase = true)
                if (index >= 0) {
                    pending.delete(index, index + marker.length)
                    noFollowUpExpected = true
                    changed = true
                    break
                }
            }
        }
    }

    private fun longestMarkerPrefixSuffix(): Int {
        var keep = 0
        for (marker in markers) {
            val max = minOf(pending.length, marker.length - 1)
            for (length in max downTo 1) {
                if (pending.regionMatches(
                        thisOffset = pending.length - length,
                        other = marker,
                        otherOffset = 0,
                        length = length,
                        ignoreCase = true
                    )
                ) {
                    if (length > keep) keep = length
                    break
                }
            }
        }
        return keep
    }
}
