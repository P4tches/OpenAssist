package dev.openassist.core.voice

/**
 * Normalizes text for on-device Kokoro TTS, which uses a fixed pronunciation
 * lexicon. Numbers and clock times are spelled out so they are not skipped as
 * out-of-vocabulary tokens.
 */
object SpeechTextNormalizer {
    private val time = Regex("""(?<![A-Za-z0-9])([01]?\d|2[0-3]):([0-5]\d)(?![A-Za-z0-9])""")
    private val ordinal = Regex(
        """(?<![A-Za-z0-9])(\d{1,4})(st|nd|rd|th)(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val number = Regex(
        """(?<![A-Za-z0-9])(-?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?)(?![A-Za-z0-9])"""
    )

    private val ones = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
        "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen",
        "sixteen", "seventeen", "eighteen", "nineteen"
    )
    private val tens = arrayOf(
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy",
        "eighty", "ninety"
    )
    private val bigUnits = listOf(
        1_000_000_000_000L to "trillion",
        1_000_000_000L to "billion",
        1_000_000L to "million",
        1_000L to "thousand"
    )
    private val ordinalIrregular = mapOf(
        "one" to "first",
        "two" to "second",
        "three" to "third",
        "four" to "fourth",
        "five" to "fifth",
        "six" to "sixth",
        "seven" to "seventh",
        "eight" to "eighth",
        "nine" to "ninth",
        "ten" to "tenth",
        "eleven" to "eleventh",
        "twelve" to "twelfth",
        "thirteen" to "thirteenth",
        "fourteen" to "fourteenth",
        "fifteen" to "fifteenth",
        "sixteen" to "sixteenth",
        "seventeen" to "seventeenth",
        "eighteen" to "eighteenth",
        "nineteen" to "nineteenth",
        "twenty" to "twentieth",
        "thirty" to "thirtieth",
        "forty" to "fortieth",
        "fifty" to "fiftieth",
        "sixty" to "sixtieth",
        "seventy" to "seventieth",
        "eighty" to "eightieth",
        "ninety" to "ninetieth",
        "hundred" to "hundredth",
        "thousand" to "thousandth",
        "million" to "millionth",
        "billion" to "billionth",
        "trillion" to "trillionth"
    )

    fun normalize(text: String): String {
        var s = time.replace(text) { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val minute = match.groupValues[2].toIntOrNull() ?: return@replace match.value
            when {
                minute == 0 -> "${cardinal(hour.toLong())} o'clock"
                minute < 10 -> "${cardinal(hour.toLong())} oh ${cardinal(minute.toLong())}"
                else -> "${cardinal(hour.toLong())} ${cardinal(minute.toLong())}"
            }
        }
        s = ordinal.replace(s) { match ->
            val value = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            ordinalWords(value)
        }
        s = number.replace(s) { match ->
            spellNumber(match.value)
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun spellNumber(raw: String): String {
        val cleaned = raw.replace(",", "")
        if (cleaned.startsWith("-")) {
            val rest = cleaned.drop(1)
            return "minus ${spellNumber(rest)}"
        }
        val parts = cleaned.split('.', limit = 2)
        val wholeRaw = parts[0]
        val fraction = parts.getOrNull(1)
        val whole = if (wholeRaw.length > 1 && wholeRaw.startsWith("0")) {
            digits(wholeRaw)
        } else {
            if (wholeRaw.length > 13) digits(wholeRaw)
            else wholeRaw.toLongOrNull()?.let { cardinal(it) } ?: digits(wholeRaw)
        }
        if (fraction == null) return whole
        return "$whole point ${digits(fraction)}"
    }

    private fun digits(value: String): String =
        value.mapNotNull { c -> c.digitToIntOrNull()?.let { ones[it] } }.joinToString(" ")

    private fun cardinal(value: Long): String {
        if (value == 0L) return "zero"
        if (value < 0L) return "minus ${cardinal(-value)}"
        val chunks = mutableListOf<String>()
        var remaining = value
        for ((unit, name) in bigUnits) {
            if (remaining >= unit) {
                chunks += "${cardinal(remaining / unit)} $name"
                remaining %= unit
            }
        }
        if (remaining >= 100) {
            chunks += "${ones[(remaining / 100).toInt()]} hundred"
            remaining %= 100
        }
        if (remaining >= 20) {
            val ten = tens[(remaining / 10).toInt()]
            val one = remaining % 10
            chunks += if (one == 0L) ten else "$ten ${ones[one.toInt()]}"
        } else if (remaining > 0) {
            chunks += ones[remaining.toInt()]
        }
        return chunks.joinToString(" ")
    }

    private fun ordinalWords(value: Int): String {
        val words = cardinal(value.toLong())
        val lastSpace = words.lastIndexOf(' ')
        val prefix = if (lastSpace >= 0) words.substring(0, lastSpace + 1) else ""
        val last = if (lastSpace >= 0) words.substring(lastSpace + 1) else words
        val ordinalLast = ordinalIrregular[last] ?: last
        return prefix + ordinalLast
    }
}
