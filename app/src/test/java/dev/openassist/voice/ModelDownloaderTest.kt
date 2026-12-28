package dev.openassist.voice

import android.content.Context
import dev.openassist.core.data.SettingsRepository
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32C
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ModelDownloaderTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private lateinit var previousSocketFactory: SSLSocketFactory
    private lateinit var previousHostnameVerifier: HostnameVerifier

    @Before
    fun trustTestServer() {
        previousSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        previousHostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
        HttpsURLConnection.setDefaultSSLSocketFactory(sslContext.socketFactory)
        HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
    }

    @After
    fun restoreDefaults() {
        HttpsURLConnection.setDefaultSSLSocketFactory(previousSocketFactory)
        HttpsURLConnection.setDefaultHostnameVerifier(previousHostnameVerifier)
    }

    @Test
    fun `tts download verifies checksum writes model marker and custom lexicon`() = runBlocking {
        val server = startHttpsServer()
        try {
            val payload = "hello model"
            val spec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = payload.length.toLong(),
                crc = crc32cBase64(payload.toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(payload))
            val progress = mutableListOf<Float>()

            TtsModelDownloader.download(context, spec) { progress += it }

            assertEquals(1, server.requestCount)
            assertEquals("/models/model.bin", server.takeRequest().path)
            val dir = TtsModelStore.modelDir(context, spec)
            assertEquals(payload, File(dir, "model.bin").readText())
            assertEquals("custom lexicon", File(dir, "openassist-lexicon.txt").readText())
            assertTrue(TtsModelStore.isReady(context, spec))
            assertEquals(1f, progress.last())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `tts download skips files that are already complete and verified`() = runBlocking {
        val server = startHttpsServer()
        try {
            val payload = "already here"
            val spec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = payload.length.toLong(),
                crc = crc32cBase64(payload.toByteArray())
            )
            val dir = TtsModelStore.modelDir(context, spec)
            assertTrue(dir.mkdirs())
            File(dir, "model.bin").writeText(payload)
            TtsModelStore.writeReadyMarker(dir, spec)

            TtsModelDownloader.download(context, spec)

            assertEquals(0, server.requestCount)
            assertEquals(payload, File(dir, "model.bin").readText())
            assertTrue(TtsModelStore.isReady(context, spec))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `tts download rejects wrong size and removes partial files`() = runBlocking {
        val server = startHttpsServer()
        try {
            val expected = "0123456789"
            val spec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = expected.length.toLong(),
                crc = crc32cBase64(expected.toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("short"))

            val error = assertThrows(IOException::class.java) {
                runBlocking { TtsModelDownloader.download(context, spec) }
            }
            assertTrue(error.message!!.contains("wrong size"))
            assertDownloadCleanup(spec)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `tts download rejects checksum mismatch and removes partial files`() = runBlocking {
        val server = startHttpsServer()
        try {
            val expected = "hello model"
            val spec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = expected.length.toLong(),
                crc = crc32cBase64(expected.toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("HELLO MODEL"))

            val error = assertThrows(IOException::class.java) {
                runBlocking { TtsModelDownloader.download(context, spec) }
            }
            assertTrue(error.message!!.contains("failed checksum verification"))
            assertDownloadCleanup(spec)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `tts download rejects insecure base url and redirects to http`() = runBlocking {
        val insecureSpec = ttsSpec(
            baseUrl = "http://models.example.invalid/",
            payloadSize = 3,
            crc = crc32cBase64("abc".toByteArray())
        )
        val insecureError = assertThrows(IOException::class.java) {
            runBlocking { TtsModelDownloader.download(context, insecureSpec) }
        }
        assertTrue(insecureError.message!!.contains("Refusing insecure model download URL"))
        assertDownloadCleanup(insecureSpec)

        val server = startHttpsServer()
        try {
            val redirectSpec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = 3,
                crc = crc32cBase64("abc".toByteArray())
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "http://insecure.example/model.bin")
            )
            val redirectError = assertThrows(IOException::class.java) {
                runBlocking { TtsModelDownloader.download(context, redirectSpec) }
            }
            assertTrue(redirectError.message!!.contains("Refusing redirect to insecure model URL"))
            assertDownloadCleanup(redirectSpec)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `tts download follows https redirects and surfaces http errors`() = runBlocking {
        val server = startHttpsServer()
        try {
            val payload = "redirected"
            val redirectSpec = ttsSpec(
                baseUrl = server.url("/models/").toString(),
                payloadSize = payload.length.toLong(),
                crc = crc32cBase64(payload.toByteArray())
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", server.url("/other/model.bin").toString())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(payload))
            TtsModelDownloader.download(context, redirectSpec)
            assertEquals(payload, File(TtsModelStore.modelDir(context, redirectSpec), "model.bin").readText())
            assertEquals("/models/model.bin", server.takeRequest().path)
            assertEquals("/other/model.bin", server.takeRequest().path)

            val errorSpec = ttsSpec(
                baseUrl = server.url("/missing/").toString(),
                payloadSize = 3,
                crc = crc32cBase64("abc".toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(404).setBody("nope"))
            val error = assertThrows(IOException::class.java) {
                runBlocking { TtsModelDownloader.download(context, errorSpec) }
            }
            assertTrue(error.message!!.contains("Download failed (HTTP 404)"))
            assertDownloadCleanup(errorSpec)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `x-asr download verifies checksum and rejects wrong content`() = runBlocking {
        val server = startHttpsServer()
        try {
            val payload = "speech model"
            val spec = asrSpec(
                baseUrl = server.url("/xasr/").toString(),
                payloadSize = payload.length.toLong(),
                crc = crc32cBase64(payload.toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(payload))
            val progress = mutableListOf<Float>()

            XAsrModelDownloader.download(context, spec) { progress += it }

            assertEquals("/xasr/encoder.onnx", server.takeRequest().path)
            val dir = XAsrModelStore.modelDir(context, spec)
            assertEquals(payload, File(dir, "encoder.onnx").readText())
            assertTrue(XAsrModelStore.isReady(context, spec))
            assertEquals(1f, progress.last())

            val badSpec = asrSpec(
                baseUrl = server.url("/xasr/").toString(),
                payloadSize = payload.length.toLong(),
                crc = crc32cBase64("different!!!".toByteArray())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(payload))
            val error = assertThrows(IOException::class.java) {
                runBlocking { XAsrModelDownloader.download(context, badSpec) }
            }
            assertTrue(error.message!!.contains("failed checksum verification"))
            val badDir = XAsrModelStore.modelDir(context, badSpec)
            assertFalse(File(badDir, "encoder.onnx").exists())
            assertFalse(File(badDir, "encoder.onnx.part").exists())
            assertFalse(XAsrModelStore.isReady(context, badSpec))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `x-asr download refuses insecure base urls`() = runBlocking {
        val spec = asrSpec(
            baseUrl = "http://models.example.invalid/",
            payloadSize = 3,
            crc = crc32cBase64("abc".toByteArray())
        )
        val error = assertThrows(IOException::class.java) {
            runBlocking { XAsrModelDownloader.download(context, spec) }
        }
        assertTrue(error.message!!.contains("Refusing insecure model download URL"))
        val dir = XAsrModelStore.modelDir(context, spec)
        assertFalse(File(dir, "encoder.onnx").exists())
        assertFalse(File(dir, "encoder.onnx.part").exists())
        assertFalse(XAsrModelStore.isReady(context, spec))
    }

    private fun assertDownloadCleanup(spec: TtsModelSpec) {
        val dir = TtsModelStore.modelDir(context, spec)
        assertFalse(File(dir, "model.bin").exists())
        assertFalse(File(dir, "model.bin.part").exists())
        assertFalse(TtsModelStore.isReady(context, spec))
    }

    private fun startHttpsServer(): MockWebServer {
        val keyStore = KeyStore.getInstance("PKCS12")
        val stream = javaClass.classLoader?.getResourceAsStream("test-server.pfx")
        assertNotNull("missing test-server.pfx test fixture", stream)
        stream!!.use { keyStore.load(it, "changeit".toCharArray()) }
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, "changeit".toCharArray())
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(keyManagerFactory.keyManagers, null, null)
        return MockWebServer().apply {
            useHttps(sslContext.socketFactory, false)
            start()
        }
    }

    private fun ttsSpec(baseUrl: String, payloadSize: Long, crc: String): TtsModelSpec =
        TtsModels.PIPER.copy(
            id = "tts_download_${UUID.randomUUID()}",
            engine = SettingsRepository.TTS_ENGINE_PIPER,
            baseUrl = baseUrl,
            version = "test-version-1",
            files = listOf(TtsModelFile("model.bin", payloadSize, crc)),
            baseLexiconName = null,
            customLexiconName = "openassist-lexicon.txt",
            customLexicon = "custom lexicon"
        )

    private fun asrSpec(baseUrl: String, payloadSize: Long, crc: String): XAsrModelSpec =
        XAsrModelSpec(
            id = "xasr_download_${UUID.randomUUID()}",
            displayName = "Test ASR",
            summary = "test",
            baseUrl = baseUrl,
            version = "test-version-1",
            files = listOf(XAsrModelFile("encoder.onnx", payloadSize, crc))
        )

    private fun crc32cBase64(data: ByteArray): String {
        val crc = CRC32C().apply { update(data) }.value
        val bytes = byteArrayOf(
            (crc ushr 24).toByte(),
            (crc ushr 16).toByte(),
            (crc ushr 8).toByte(),
            crc.toByte()
        )
        return Base64.getEncoder().encodeToString(bytes)
    }
}
