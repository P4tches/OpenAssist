package dev.openassist.core.voice

import dev.openassist.core.wake.WakePhrases

/**
 * Lightweight guard for speech recognized while the microphone is open for a
 * follow-up. It drops fragments/filler that don't look like a request while
 * keeping short valid answers and stop/dismiss commands.
 */
object UtteranceFilter {
    private val oneWordAllowed = setOf(
        "yes", "no", "yeah", "yep", "yup", "nope", "ok", "okay", "sure",
        "stop", "cancel", "dismiss", "wait", "again", "repeat", "continue",
        "more", "what", "why", "how", "when", "where", "who", "which",
        "weather", "time", "date", "timer", "alarm", "news", "music",
        "lights", "volume", "louder", "quieter", "play", "pause", "next",
        "previous", "thanks", "thank", "bye", "goodbye", "nevermind",
        "never", "reset", "clear", "add", "remove", "change", "start",
        "end", "done", "ready", "help"
    )

    private val fillerWords = setOf(
        "the", "a", "an", "and", "or", "but", "so", "to", "of", "in", "on",
        "at", "is", "it", "this", "that", "i", "you", "he", "she", "we",
        "they", "uh", "uhh", "uhm", "um", "umm", "hmm", "mm", "mmm", "like"
    )

    private const val AUTO_FOLLOW_UP_MIN_CONFIDENCE = 0.55

    fun shouldAccept(
        text: String,
        confidence: Double? = null,
        autoFollowUp: Boolean = false
    ): Boolean {
        val tokens = BargeInPolicy.tokens(text)
        if (tokens.isEmpty()) return false
        if (StopCommandPhrase.matches(text) || WakePhrases.isDismissPhrase(text)) {
            return true
        }
        if (autoFollowUp && confidence != null && confidence < AUTO_FOLLOW_UP_MIN_CONFIDENCE) {
            return false
        }
        if (tokens.size == 1) return tokens[0] in oneWordAllowed
        val content = tokens.filterNot { it in fillerWords }
        if (content.isEmpty()) return false
        return content.size >= 2
    }
}
