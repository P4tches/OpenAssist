package dev.openassist.voice

import android.content.Context
import dev.openassist.core.data.SettingsRepository
import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ModelStoreTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun `tts model is ready only with matching version and complete files`() {
        val spec = ttsSpec(
            id = uniqueId("tts"),
            files = listOf(TtsModelFile("model.bin", 5, "ignored"))
        )
        assertFalse(TtsModelStore.isReady(context, spec))

        val dir = TtsModelStore.modelDir(context, spec)
        assertTrue(dir.mkdirs())
        File(dir, "model.bin").writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        assertFalse("missing marker is not ready", TtsModelStore.isReady(context, spec))

        TtsModelStore.writeReadyMarker(dir, spec.copy(version = "other-version"))
        assertFalse("wrong marker version is not ready", TtsModelStore.isReady(context, spec))

        TtsModelStore.writeReadyMarker(dir, spec)
        assertTrue(TtsModelStore.isReady(context, spec))

        File(dir, "model.bin").writeBytes(byteArrayOf(1, 2, 3))
        assertFalse("wrong file length is not ready", TtsModelStore.isReady(context, spec))
    }

    @Test
    fun `ensureModel writes custom and combined piper lexicons`() {
        val spec = ttsSpec(
            id = uniqueId("tts"),
            files = listOf(
                TtsModelFile("model.bin", 3, "ignored"),
                TtsModelFile("base.txt", 4, "ignored")
            ),
            baseLexiconName = "base.txt",
            customLexiconName = "custom.txt",
            customLexicon = "custom line"
        )
        val dir = TtsModelStore.modelDir(context, spec)
        assertTrue(dir.mkdirs())
        File(dir, "model.bin").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "base.txt").writeText("base")
        TtsModelStore.writeReadyMarker(dir, spec)

        assertEquals(dir, TtsModelStore.ensureModel(context, spec))
        assertEquals("custom line", File(dir, "custom.txt").readText())
        assertEquals("base\ncustom line", File(dir, "combined-lexicon.txt").readText())
        assertEquals(
            File(dir, "combined-lexicon.txt").absolutePath,
            TtsModelStore.lexiconPath(dir, spec)
        )

        // Idempotent second call preserves the generated lexicon.
        TtsModelStore.ensureModel(context, spec)
        assertEquals("base\ncustom line", File(dir, "combined-lexicon.txt").readText())
    }

    @Test
    fun `kitten lexicons are passed as a comma separated pair`() {
        val spec = ttsSpec(
            id = uniqueId("tts"),
            engine = SettingsRepository.TTS_ENGINE_KITTEN,
            files = listOf(
                TtsModelFile("model.bin", 2, "ignored"),
                TtsModelFile("base.txt", 3, "ignored")
            ),
            baseLexiconName = "base.txt",
            customLexiconName = "custom.txt",
            customLexicon = "custom"
        )
        val dir = TtsModelStore.modelDir(context, spec)
        assertTrue(dir.mkdirs())
        File(dir, "model.bin").writeBytes(byteArrayOf(1, 2))
        File(dir, "base.txt").writeText("abc")
        TtsModelStore.writeReadyMarker(dir, spec)

        TtsModelStore.ensureModel(context, spec)
        assertEquals("custom", File(dir, "custom.txt").readText())
        assertEquals(
            "${File(dir, "base.txt").absolutePath},${File(dir, "custom.txt").absolutePath}",
            TtsModelStore.lexiconPath(dir, spec)
        )
        assertFalse(File(dir, "combined-lexicon.txt").exists())
    }

    @Test
    fun `ensureModel fails clearly and deleteModel removes the directory`() {
        val spec = ttsSpec(
            id = uniqueId("tts"),
            files = listOf(TtsModelFile("model.bin", 5, "ignored"))
        )
        val error = assertThrows(IOException::class.java) {
            TtsModelStore.ensureModel(context, spec)
        }
        assertTrue(error.message!!.contains(spec.displayName))
        assertTrue(error.message!!.contains("not downloaded"))

        val dir = TtsModelStore.modelDir(context, spec)
        assertTrue(dir.mkdirs())
        File(dir, "model.bin").writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        TtsModelStore.writeReadyMarker(dir, spec)
        assertTrue(TtsModelStore.isReady(context, spec))

        assertTrue(TtsModelStore.deleteModel(context, spec))
        assertFalse(dir.exists())
        assertFalse(TtsModelStore.isReady(context, spec))
    }

    @Test
    fun `x-asr model readiness and deletion follow version and file sizes`() {
        val spec = asrSpec(
            id = uniqueId("xasr"),
            files = listOf(XAsrModelFile("encoder.onnx", 4, "ignored"))
        )
        val error = assertThrows(IOException::class.java) {
            XAsrModelStore.ensureModel(context, spec)
        }
        assertTrue(error.message!!.contains("Test ASR"))
        assertTrue(error.message!!.contains("not downloaded"))

        val dir = XAsrModelStore.modelDir(context, spec)
        assertTrue(dir.mkdirs())
        File(dir, "encoder.onnx").writeBytes(byteArrayOf(1, 2, 3, 4))
        XAsrModelStore.writeReadyMarker(dir, spec.copy(version = "wrong"))
        assertFalse(XAsrModelStore.isReady(context, spec))

        XAsrModelStore.writeReadyMarker(dir, spec)
        assertTrue(XAsrModelStore.isReady(context, spec))
        assertEquals(XAsrModelStore.modelDir(context, spec), XAsrModelStore.ensureModel(context, spec))

        File(dir, "encoder.onnx").writeBytes(byteArrayOf(1, 2))
        assertFalse(XAsrModelStore.isReady(context, spec))
        assertTrue(XAsrModelStore.deleteModel(context, spec))
        assertFalse(dir.exists())
    }

    private fun ttsSpec(
        id: String,
        files: List<TtsModelFile>,
        engine: String = SettingsRepository.TTS_ENGINE_PIPER,
        baseLexiconName: String? = null,
        customLexiconName: String? = null,
        customLexicon: String? = null
    ): TtsModelSpec = TtsModels.PIPER.copy(
        id = id,
        engine = engine,
        baseUrl = "https://example.invalid/",
        version = "test-version-1",
        files = files,
        baseLexiconName = baseLexiconName,
        customLexiconName = customLexiconName,
        customLexicon = customLexicon
    )

    private fun asrSpec(
        id: String,
        files: List<XAsrModelFile>
    ): XAsrModelSpec = XAsrModelSpec(
        id = id,
        displayName = "Test ASR",
        summary = "test",
        baseUrl = "https://example.invalid/",
        version = "test-version-1",
        files = files
    )

    private fun uniqueId(prefix: String): String = "${prefix}_${UUID.randomUUID()}"
}
