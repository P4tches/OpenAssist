package dev.openassist.core.provider

import dev.openassist.core.voice.SentenceSplitter
import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSplitterTest {
    @Test
    fun `emits complete sentences across chunks`() {
        val splitter = SentenceSplitter()
        assertEquals(emptyList<String>(), splitter.append("Hello wor"))
        assertEquals(listOf("Hello world."), splitter.append("ld. Next"))
        assertEquals(listOf("Next sentence!"), splitter.append(" sentence! Tail"))
        assertEquals(listOf("Tail"), splitter.flush())
    }

    @Test
    fun `does not split decimals`() {
        val splitter = SentenceSplitter()
        assertEquals(emptyList<String>(), splitter.append("Value is 3.14 today"))
        assertEquals(emptyList<String>(), splitter.append("."))
        assertEquals(listOf("Value is 3.14 today."), splitter.flush())
    }

    @Test
    fun `splits on newlines and flushes tail`() {
        val splitter = SentenceSplitter()
        assertEquals(listOf("Line one"), splitter.append("Line one\nLine two"))
        assertEquals(listOf("Line two"), splitter.flush())
    }
}
