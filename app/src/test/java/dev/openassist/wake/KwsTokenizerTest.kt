package dev.openassist.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KwsTokenizerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun tokenizer(vararg tokens: String): KwsTokenizer {
        val file = temp.newFile("tokens.txt")
        file.writeText(tokens.mapIndexed { i, t -> "$t ${i + 3}" }.joinToString("\n"))
        return KwsTokenizer(file)
    }

    @Test
    fun `encodes phrases with word-boundary marker and longest matches`() {
        val t = tokenizer("▁HE", "Y", "▁AS", "S", "IST", "ANT", "▁O", "K")
        assertEquals("▁HE Y ▁AS S IST ANT", t.encode("Hey Assistant"))
        assertEquals("▁O K ▁AS S IST ANT", t.encode("Ok Assistant"))
        assertNull(t.encode("Hey Zed"))
    }
}
