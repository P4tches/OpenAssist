package dev.openassist.core.voice

/**
 * Removes Markdown/symbols so TTS does not read things like "asterisk".
 */
object SpeechTextSanitizer {
    private val imageLink = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val mdLink = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
    private val url = Regex("https?://\\S+")
    private val codeFence = Regex("```[a-zA-Z0-9_-]*|```")
    private val hr = Regex("(?m)^\\s*[-*_=]{3,}\\s*$")
    private val bullet = Regex("(?m)^\\s*(?:[-*+•]|\\d+\\.)\\s+")
    private val heading = Regex("(?m)^\\s*#{1,6}\\s*")
    private val quote = Regex("(?m)^\\s*>+\\s?")
    private val markdownChars = Regex("[*_`~\\[\\]{}^]")
    private val markdownSpaces = Regex("[#>()|]")
    private val emojiAndSymbols = Regex("[\\p{So}\\p{Sk}]")
    private val repeatedPunct = Regex("(?:\\*|_|-|=|\\.){2,}")
    private val spaceBeforePunct = Regex("\\s+([.,!?:])")
    private val dashes = Regex("[\\u2010-\\u2015\\u2212\\u2E3A\\u2E3B-]")
    private val spaces = Regex("\\s+")

    fun sanitize(text: String): String {
        var s = text
        s = imageLink.replace(s, " ")
        s = mdLink.replace(s, "$1")
        s = url.replace(s, " ")
        s = codeFence.replace(s, " ")
        s = hr.replace(s, " ")
        s = bullet.replace(s, "")
        s = heading.replace(s, "")
        s = quote.replace(s, "")
        s = markdownChars.replace(s, "")
        s = markdownSpaces.replace(s, " ")
        s = emojiAndSymbols.replace(s, " ")
        s = repeatedPunct.replace(s, " ")
        s = s.replace("&", " and ")
        s = s.replace("%", " percent ")
        s = s.replace(";", ", ")
        s = dashes.replace(s, " ")
        s = spaces.replace(s, " ")
        s = spaceBeforePunct.replace(s, "$1").trim()
        return s
    }
}
