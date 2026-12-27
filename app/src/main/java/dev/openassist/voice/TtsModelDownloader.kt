package dev.openassist.voice

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

object TtsModelDownloader {
    private const val BUFFER_SIZE = 64 * 1024

    suspend fun download(
        context: Context,
        spec: TtsModelSpec,
        onProgress: (Float) -> Unit = {}
    ) {
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            val destination = TtsModelStore.modelDir(appContext, spec)
            if (!destination.exists() && !destination.mkdirs()) {
                throw IOException("Could not create ${spec.displayName} model directory")
            }
            val total = spec.totalSizeBytes.coerceAtLeast(1L)
            var completedBefore = 0L
            for (file in spec.files) {
                coroutineContext.ensureActive()
                val target = File(destination, file.name)
                if (target.isFile && target.length() == file.sizeBytes &&
                    crc32cBase64(target) == file.crc32c
                ) {
                    completedBefore += file.sizeBytes
                    onProgress((completedBefore.toFloat() / total).coerceIn(0f, 1f))
                    continue
                }
                val part = File(destination, "${file.name}.part")
                runCatching { part.delete() }
                try {
                    downloadFile(
                        url = file.url ?: (spec.baseUrl.trimEnd('/') + "/" + file.name),
                        destination = part,
                        baseCompleted = completedBefore,
                        totalBytes = total,
                        onProgress = onProgress
                    )
                    coroutineContext.ensureActive()
                    if (part.length() != file.sizeBytes) {
                        throw IOException("Downloaded ${file.name} has the wrong size")
                    }
                    if (crc32cBase64(part) != file.crc32c) {
                        throw IOException("Downloaded ${file.name} failed checksum verification")
                    }
                    runCatching { target.delete() }
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                    completedBefore += file.sizeBytes
                    onProgress((completedBefore.toFloat() / total).coerceIn(0f, 1f))
                } catch (e: CancellationException) {
                    runCatching { part.delete() }
                    throw e
                } catch (e: Exception) {
                    runCatching { part.delete() }
                    throw e
                }
            }
            TtsModelStore.ensureCustomLexicon(destination, spec)
            TtsModelStore.writeReadyMarker(destination, spec)
            onProgress(1f)
        }
    }

    private suspend fun downloadFile(
        url: String,
        destination: File,
        baseCompleted: Long,
        totalBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        var currentUrl = url
        var redirects = 0
        var connection: HttpURLConnection
        while (true) {
            val parsed = URL(currentUrl)
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Refusing insecure model download URL: $currentUrl")
            }
            connection = (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "*/*")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Download redirect missing Location for $currentUrl")
                if (++redirects > 5) throw IOException("Too many redirects for $url")
                val next = URL(parsed, location).toString()
                if (!next.startsWith("https://", ignoreCase = true)) {
                    throw IOException("Refusing redirect to insecure model URL: $next")
                }
                currentUrl = next
                continue
            }
            if (code !in 200..299) {
                val failedUrl = currentUrl
                connection.disconnect()
                throw IOException("Download failed (HTTP $code) for $failedUrl")
            }
            break
        }
        try {
            var downloaded = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                FileOutputStream(destination).buffered(BUFFER_SIZE).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val overall =
                            ((baseCompleted + downloaded).toFloat() / totalBytes).coerceIn(0f, 1f)
                        val percent = (overall * 100).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(overall)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun crc32cBase64(file: File): String {
        var crc = 0xFFFFFFFF.toInt()
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                for (i in 0 until read) {
                    crc = CRC32C_TABLE[(crc xor buffer[i].toInt()) and 0xFF] xor (crc ushr 8)
                }
            }
        }
        val value = crc.inv()
        val bytes = byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte()
        )
        return Base64.getEncoder().encodeToString(bytes)
    }

    private val CRC32C_TABLE = IntArray(256) { index ->
        var crc = index
        repeat(8) {
            crc = if ((crc and 1) != 0) (crc ushr 1) xor 0x82F63B78.toInt() else crc ushr 1
        }
        crc
    }
}
