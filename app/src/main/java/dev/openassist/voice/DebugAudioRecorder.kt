package dev.openassist.voice

import android.content.Context
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** App-private storage for opt-in debug WAV captures of STT microphone audio. */
object DebugAudioStore {
    private const val DIR = "debug-audio"

    fun directory(context: Context): File =
        File(context.applicationContext.filesDir, DIR)

    fun listFiles(context: Context): List<File> =
        directory(context)
            .listFiles { file -> file.isFile && file.extension == "wav" }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

    fun clear(context: Context): Int {
        val files = listFiles(context)
        var deleted = 0
        for (file in files) {
            if (file.delete()) deleted++
        }
        return deleted
    }
}

/**
 * Streaming 16 kHz mono 16-bit WAV writer. The header is patched on [close]
 * so long recordings do not need to be buffered in memory.
 */
class DebugAudioRecorder(
    private val outputDir: File,
    private val sampleRate: Int = 16_000,
    private val maxDurationSeconds: Int = DEFAULT_MAX_DURATION_SECONDS
) : Closeable {
    private val maxDataBytes: Long = sampleRate.toLong() * 2L * maxDurationSeconds.coerceAtLeast(1)
    var file: File? = null
        private set
    private var randomAccess: RandomAccessFile? = null
    private var dataBytes = 0L

    @Synchronized
    fun start(): File {
        close()
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw IllegalStateException("Could not create ${outputDir.absolutePath}")
        }
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())
        var target = File(outputDir, "stt-$stamp.wav")
        var suffix = 1
        while (target.exists()) {
            target = File(outputDir, "stt-$stamp-${suffix++}.wav")
        }
        val raf = RandomAccessFile(target, "rw")
        raf.setLength(0)
        randomAccess = raf
        file = target
        dataBytes = 0L
        writeHeader(0L)
        return target
    }

    @Synchronized
    fun append(samples: ShortArray, count: Int = samples.size) {
        val raf = randomAccess ?: return
        val remainingBytes = maxDataBytes - dataBytes
        if (remainingBytes < 2) return
        val n = minOf(count, samples.size, (remainingBytes / 2).toInt())
        if (n <= 0) return
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val value = samples[i].toInt()
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        raf.write(bytes)
        dataBytes += bytes.size
    }

    @Synchronized
    override fun close() {
        val raf = randomAccess ?: return
        try {
            writeHeader(dataBytes)
        } finally {
            randomAccess = null
            runCatching { raf.close() }
        }
    }

    private fun writeHeader(dataSize: Long) {
        val raf = randomAccess ?: return
        val clamped = dataSize.coerceIn(0L, 0xFFFF_FFFFL - 36L)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray(Charsets.US_ASCII))
            .putInt((36L + clamped).toInt())
            .put("WAVE".toByteArray(Charsets.US_ASCII))
            .put("fmt ".toByteArray(Charsets.US_ASCII))
            .putInt(16)
            .putShort(1)
            .putShort(1)
            .putInt(sampleRate)
            .putInt(sampleRate * 2)
            .putShort(2)
            .putShort(16)
            .put("data".toByteArray(Charsets.US_ASCII))
            .putInt(clamped.toInt())
            .array()
        raf.seek(0)
        raf.write(header)
        raf.seek(HEADER_BYTES + dataSize)
    }

    private companion object {
        const val HEADER_BYTES = 44
        const val DEFAULT_MAX_DURATION_SECONDS = 300
    }
}
