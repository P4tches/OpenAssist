package dev.openassist.core.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextNormalizerTest {
    @Test
    fun `spells out integers and ordinals`() {
        assertEquals("twenty six", SpeechTextNormalizer.normalize("26"))
        assertEquals("one thousand two hundred thirty four", SpeechTextNormalizer.normalize("1,234"))
        assertEquals("first", SpeechTextNormalizer.normalize("1st"))
        assertEquals("twenty first", SpeechTextNormalizer.normalize("21st"))
        assertEquals("one hundredth", SpeechTextNormalizer.normalize("100th"))
    }

    @Test
    fun `spells out decimals and leading zeros`() {
        assertEquals("three point one four", SpeechTextNormalizer.normalize("3.14"))
        assertEquals("zero zero seven", SpeechTextNormalizer.normalize("007"))
        assertEquals("minus five", SpeechTextNormalizer.normalize("-5"))
    }

    @Test
    fun `normalizes clock times`() {
        assertEquals("ten thirty", SpeechTextNormalizer.normalize("10:30"))
        assertEquals("ten oh five", SpeechTextNormalizer.normalize("10:05"))
        assertEquals("nine o'clock", SpeechTextNormalizer.normalize("9:00"))
    }

    @Test
    fun `leaves words and punctuation intact`() {
        assertEquals(
            "It is seventy two degrees today.",
            SpeechTextNormalizer.normalize("It is 72 degrees today.")
        )
        assertEquals("version two", SpeechTextNormalizer.normalize("version 2"))
    }
}
