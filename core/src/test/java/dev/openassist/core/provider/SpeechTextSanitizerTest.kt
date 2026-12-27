package dev.openassist.core.provider

import dev.openassist.core.voice.SpeechTextSanitizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextSanitizerTest {
    @Test
    fun `removes markdown punctuation and symbols`() {
        val clean = SpeechTextSanitizer.sanitize(
            "**Hello** _world_! `code` *smile* [link](https://example.com) --- 50% & more"
        )
        assertFalse(clean.contains("*"))
        assertFalse(clean.contains("_"))
        assertFalse(clean.contains("`"))
        assertFalse(clean.contains("["))
        assertFalse(clean.contains("]"))
        assertFalse(clean.contains("https://"))
        assertTrue(clean.contains("Hello world!"))
        assertTrue(clean.contains("code"))
        assertTrue(clean.contains("smile"))
        assertTrue(clean.contains("link"))
        assertTrue(clean.contains("50 percent and more"))
    }

    @Test
    fun `removes dashes and semicolons`() {
        val clean = SpeechTextSanitizer.sanitize("one — two – three - four; five ; six")
        assertFalse(clean.contains("—"))
        assertFalse(clean.contains("–"))
        assertFalse(clean.contains("-"))
        assertFalse(clean.contains(";"))
        assertTrue(clean.contains("one two three four"))
        assertTrue(clean.contains("five"))
        assertTrue(clean.contains("six"))
    }

    @Test
    fun `removes parentheses and brackets`() {
        val clean = SpeechTextSanitizer.sanitize("Answer (see note) [ok] {done}")
        assertFalse(clean.contains("("))
        assertFalse(clean.contains(")"))
        assertFalse(clean.contains("["))
        assertFalse(clean.contains("]"))
        assertFalse(clean.contains("{"))
        assertFalse(clean.contains("}"))
        assertTrue(clean.contains("Answer"))
        assertTrue(clean.contains("see note"))
    }

    @Test
    fun `strips headings bullets quotes and emoji`() {
        val clean = SpeechTextSanitizer.sanitize("# Title\n- item one\n> quote 😀")
        assertTrue(clean.contains("Title"))
        assertTrue(clean.contains("item one"))
        assertTrue(clean.contains("quote"))
        assertFalse(clean.contains("#"))
        assertFalse(clean.contains("-"))
        assertFalse(clean.contains(">"))
    }
}
