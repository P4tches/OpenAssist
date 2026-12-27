package dev.openassist.wake

import java.io.File

/**
 * Small greedy BPE encoder for the bundled English keyword-spotting model.
 * Produces the token sequence expected by sherpa-onnx keywords files.
 */
class KwsTokenizer(tokensFile: File) {
    private val tokens: Set<String>
    private val maxTokenLength: Int

    init {
        val loaded = HashSet<String>()
        tokensFile.readLines().forEach { line ->
            val token = line.substringBefore(' ').trim()
            if (token.isNotEmpty() && !token.startsWith("<")) loaded += token
        }
        tokens = loaded
        maxTokenLength = loaded.maxOfOrNull { it.length } ?: 1
    }

    fun encode(phrase: String): String? {
        val cleaned = phrase.uppercase()
            .replace(Regex("[^A-Z0-9' ]"), " ")
            .trim()
            .replace(Regex("\\s+"), "▁")
        if (cleaned.isEmpty()) return null
        val normalized = "▁$cleaned"
        val out = ArrayList<String>()
        var index = 0
        while (index < normalized.length) {
            var match: String? = null
            val maxLen = minOf(maxTokenLength, normalized.length - index)
            for (len in maxLen downTo 1) {
                val candidate = normalized.substring(index, index + len)
                if (candidate in tokens) {
                    match = candidate
                    break
                }
            }
            if (match == null) return null
            out += match
            index += match.length
        }
        return out.joinToString(" ")
    }
}
