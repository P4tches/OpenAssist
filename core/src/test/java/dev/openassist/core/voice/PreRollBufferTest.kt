package dev.openassist.core.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PreRollBufferTest {
    @Test
    fun `keeps only the most recent bounded samples`() {
        val buffer = PreRollBuffer(maxSamples = 4)
        for (value in 1..6) {
            buffer.append(shortArrayOf(value.toShort()))
        }
        assertEquals(4, buffer.size)
        assertArrayEquals(shortArrayOf(3, 4, 5, 6), buffer.takeLast(10))
        assertArrayEquals(shortArrayOf(5, 6), buffer.takeLast(2))
        assertArrayEquals(shortArrayOf(6), buffer.takeLast(1))
    }

    @Test
    fun `stitches multi sample chunks in order`() {
        val buffer = PreRollBuffer(maxSamples = 10)
        buffer.append(shortArrayOf(1, 2, 3, 4, 5), 5)
        buffer.append(shortArrayOf(6, 7, 8, 9), 4)
        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9), buffer.takeLast(9))
        assertArrayEquals(shortArrayOf(7, 8, 9), buffer.takeLast(3))
        assertArrayEquals(ShortArray(0), buffer.takeLast(0))
        assertArrayEquals(ShortArray(0), buffer.takeLast(-5))
    }

    @Test
    fun `clear resets buffered samples`() {
        val buffer = PreRollBuffer(maxSamples = 8)
        buffer.append(shortArrayOf(1, 2, 3))
        buffer.clear()
        assertEquals(0, buffer.size)
        assertArrayEquals(ShortArray(0), buffer.takeLast(3))
    }
}
