package dev.openassist.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoFollowUpFilterTest {
    @Test
    fun `removes trailing marker from a single chunk`() {
        val filter = NoFollowUpStreamFilter()
        assertEquals("Done. ", filter.append("Done. [[NO_FOLLOWUP]]"))
        assertTrue(filter.noFollowUpExpected)
        assertEquals("", filter.finish())
    }

    @Test
    fun `handles marker split across multiple chunks`() {
        val filter = NoFollowUpStreamFilter()
        val out = StringBuilder()
        out.append(filter.append("Goodnight. [[NO_"))
        out.append(filter.append("FOLLOW"))
        out.append(filter.append("UP]]"))
        out.append(filter.finish())
        assertEquals("Goodnight. ", out.toString())
        assertTrue(filter.noFollowUpExpected)
    }

    @Test
    fun `supports single-bracket and lowercase marker`() {
        val filter = NoFollowUpStreamFilter()
        assertEquals("Okay.", filter.append("Okay.[no_followup]"))
        assertTrue(filter.noFollowUpExpected)
    }

    @Test
    fun `treats normal bracket text as normal output`() {
        val filter = NoFollowUpStreamFilter()
        val out = filter.append("Use [brackets] here") + filter.finish()
        assertEquals("Use [brackets] here", out)
        assertFalse(filter.noFollowUpExpected)
    }

    @Test
    fun `flushes partial marker-like suffix when stream ends`() {
        val filter = NoFollowUpStreamFilter()
        val out = filter.append("Text [[NO") + filter.finish()
        assertEquals("Text [[NO", out)
        assertFalse(filter.noFollowUpExpected)
    }
}
