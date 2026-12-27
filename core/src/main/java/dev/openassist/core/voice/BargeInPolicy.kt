package dev.openassist.core.voice

import dev.openassist.core.wake.WakePhrases

/** Pure text policies for deciding when speech should interrupt the assistant. */
object BargeInPolicy {
    private val singleWordBackchannels = setOf(
        "m", "mm", "mmm", "hmm", "hm", "uh", "uhh", "uhm", "um", "umm",
        "ok", "okay", "k", "yeah", "yep", "yup", "yes", "yay",
        "sure", "right", "cool", "alright", "thanks", "thank",
        "interesting", "wow", "huh", "ah", "oh"
    )

    private val phraseBackchannels = setOf(
        "uh huh", "uhhuh", "mm hmm", "mmhmm", "i see", "got it",
        "all right", "thank you", "sounds good", "makes sense"
    )

    private val fillerPunctuation = Regex("[^a-z0-9' ]")
    private val whitespace = Regex("\\s+")

    fun normalize(text: String): String =
        text.lowercase()
            .replace(fillerPunctuation, " ")
            .replace(whitespace, " ")
            .trim()

    fun tokens(text: String): List<String> =
        normalize(text).split(' ').filter { it.isNotBlank() }

    /** Short acknowledgements that should not interrupt an ongoing reply. */
    fun isBackchannel(text: String): Boolean {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return true
        if (normalized in phraseBackchannels) return true
        val words = normalized.split(' ')
        return words.size <= 2 && words.all { it in singleWordBackchannels }
    }

    /**
     * True when [text] looks like the assistant's own speech being picked up
     * by the microphone. Handles number formatting differences (150 vs "one
     * hundred and fifty") and near-verbatim ASR echo.
     */
    fun isEcho(text: String, assistantText: String): Boolean {
        val heard = echoTokens(text)
        if (heard.isEmpty()) return true
        val spokenTokens = echoTokens(assistantText)
        if (spokenTokens.isEmpty()) return false
        val spoken = spokenTokens.toSet()
        if (heard.all { it in spoken }) return true
        val overlap = heard.count { it in spoken }
        if (heard.size <= 3) {
            return overlap >= 1 && overlap * 2 >= heard.size
        }
        return overlap.toFloat() / heard.size >= 0.7f
    }

    private val smallNumbers = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4,
        "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9,
        "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13,
        "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19
    )
    private val tensNumbers = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90
    )

    private fun echoTokens(text: String): List<String> {
        val raw = tokens(text)
        val out = ArrayList<String>(raw.size)
        var i = 0
        while (i < raw.size) {
            val start = i
            if (raw[i] in smallNumbers || raw[i] in tensNumbers || raw[i] == "hundred") {
                var total = 0
                var current = 0
                var consumed = false
                while (i < raw.size) {
                    val t = raw[i]
                    val small = smallNumbers[t]
                    val ten = tensNumbers[t]
                    when {
                        small != null -> {
                            current += small
                            i++
                            consumed = true
                        }
                        ten != null -> {
                            current += ten
                            i++
                            consumed = true
                        }
                        t == "hundred" -> {
                            current = (if (current == 0) 1 else current) * 100
                            i++
                            consumed = true
                        }
                        t == "thousand" -> {
                            total += (if (current == 0) 1 else current) * 1000
                            current = 0
                            i++
                            consumed = true
                        }
                        t == "and" && consumed && i + 1 < raw.size &&
                            (raw[i + 1] in smallNumbers || raw[i + 1] in tensNumbers) -> {
                            i++
                        }
                        else -> break
                    }
                }
                if (consumed) {
                    out += (total + current).toString()
                    continue
                }
                i = start
            }
            out += raw[i]
            i++
        }
        return out
    }

    fun shouldBargeIn(
        text: String,
        assistantText: String,
        bargeInEnabled: Boolean = true
    ): Boolean {
        if (!bargeInEnabled) return false
        if (normalize(text).isEmpty()) return false
        if (isBackchannel(text)) return false
        if (isEcho(text, assistantText)) return false
        return true
    }

    private val leadingWakeFillers = setOf("um", "uh", "uhh", "uhm", "so", "ok", "okay")

    fun stripWakePhrase(text: String, wakePhrases: List<String>): String {
        var result = text.trim()
        for (phrase in wakePhrases) {
            if (normalize(phrase).isEmpty()) continue
            val words = phrase.trim().split(Regex("\\s+")).map { Regex.escape(it) }
            val pattern = Regex(
                "(?i)\\b" + words.joinToString("\\s+") + "\\b[\\s,.:;!?\\-]*"
            )
            val first = pattern.find(result)
            if (first != null) {
                val prefix = result.substring(0, first.range.first).trim()
                val prefixTokens = tokens(prefix)
                if (prefixTokens.isEmpty() || prefixTokens.all { it in leadingWakeFillers }) {
                    result = result.substring(first.range.last + 1)
                }
            }
            result = pattern.replace(result, "").trim()
            result = result.trimStart(',', '.', '?', '!', ':', ';', '-', ' ')
        }
        return result.trim()
    }

    fun isDismissCommand(text: String): Boolean =
        StopCommandPhrase.matches(text) || WakePhrases.isDismissPhrase(text)
}
