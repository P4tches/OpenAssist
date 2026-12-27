package dev.openassist.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class DebugAudioRecorderTest {
    @Test
    fun `writes a valid wav header and pcm samples`() {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "openassist-debug-audio-${System.nanoTime()}"
        )
        try {
            val recorder = DebugAudioRecorder(dir, sampleRate = 16_000)
            val file = recorder.start()
            recorder.append(shortArrayOf(1, -2, 32767, -32768), 4)
            recorder.close()

            assertEquals(file, recorder.file)
            assertNotNull(file)
            val bytes = file.readBytes()
            assertEquals(44 + 8, bytes.size)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertArrayEquals("RIFF".toByteArray(), bytes.copyOfRange(0, 4))
            assertEquals(36 + 8, buffer.getInt(4))
            assertArrayEquals("WAVE".toByteArray(), bytes.copyOfRange(8, 12))
            assertEquals(16_000, buffer.getInt(24))
            assertEquals(16, buffer.getShort(34).toInt())
            assertArrayEquals("data".toByteArray(), bytes.copyOfRange(36, 40))
            assertEquals(8, buffer.getInt(40))
            assertEquals(1.toShort(), buffer.getShort(44))
            assertEquals((-2).toShort(), buffer.getShort(46))
            assertEquals(32767.toShort(), buffer.getShort(48))
            assertEquals((-32768).toShort(), buffer.getShort(50))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `repeated starts create distinct files and closing without samples works`() {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "openassist-debug-audio-${System.nanoTime()}"
        )
        try {
            val recorder = DebugAudioRecorder(dir)
            val first = recorder.start()
            recorder.close()
            val second = recorder.start()
            recorder.close()
            assertEquals(false, first == second)
            assertEquals(44, first.readBytes().size)
            assertEquals(44, second.readBytes().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `stops writing after the configured duration cap`() {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "openassist-debug-audio-${System.nanoTime()}"
        )
        try {
            val recorder = DebugAudioRecorder(dir, sampleRate = 1_000, maxDurationSeconds = 1)
            val file = recorder.start()
            recorder.append(ShortArray(1_500) { 1 }, 1_500)
            recorder.append(ShortArray(1_500) { 2 }, 1_500)
            recorder.close()
            assertEquals(44 + 2_000, file.readBytes().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
