package dev.openassist.core.voice

/**
 * Splits streamed text into speakable sentences as deltas arrive.
 */
class SentenceSplitter(private val maxPendingChars: Int = 800) {
    private val buffer = StringBuilder()

    fun append(delta: String): List<String> {
        buffer.append(delta)
        return drain()
    }

    fun flush(): List<String> {
        val out = drain().toMutableList()
        val rest = buffer.toString().trim()
        if (rest.isNotEmpty()) out += rest
        buffer.clear()
        return out
    }

    fun reset() {
        buffer.clear()
    }

    private fun drain(): List<String> {
        val out = mutableListOf<String>()
        while (true) {
            val text = buffer.toString()
            var cut = -1
            for (i in text.indices) {
                val c = text[i]
                if (c == '\n') {
                    cut = i + 1
                    break
                }
                if (c == '.' || c == '!' || c == '?') {
                    if (i + 1 >= text.length) break
                    val next = text[i + 1]
                    val followingIsBoundary = next.isWhitespace() || next == '"' || next == '\'' || next == ')' || next == '”'
                    val prev = if (i > 0) text[i - 1] else ' '
                    val decimal = c == '.' && prev.isDigit() && next.isDigit()
                    if (followingIsBoundary && !decimal) {
                        cut = i + 1
                        break
                    }
                }
            }
            if (cut > 0) {
                val sentence = text.substring(0, cut).trim()
                if (sentence.isNotEmpty()) out += sentence
                buffer.delete(0, cut)
                while (buffer.isNotEmpty() && buffer[0].isWhitespace()) buffer.deleteCharAt(0)
            } else if (buffer.length >= maxPendingChars) {
                val sentence = buffer.toString().trim()
                if (sentence.isNotEmpty()) out += sentence
                buffer.clear()
                break
            } else {
                break
            }
        }
        return out
    }
}
