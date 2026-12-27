package dev.openassist.voice

import dev.openassist.core.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsModelsTest {
    @Test
    fun `piper is the default engine and lightweight spec`() {
        assertEquals(
            SettingsRepository.TTS_ENGINE_PIPER,
            SettingsRepository.normalizeTtsEngine(null)
        )
        val spec = TtsModels.PIPER
        assertEquals(SettingsRepository.TTS_ENGINE_PIPER, spec.engine)
        assertEquals(1, spec.voiceOptions.size)
        assertTrue(spec.totalSizeBytes in 60_000_000L..80_000_000L)
        assertTrue(spec.files.any { it.name == "model.onnx" })
        assertTrue(spec.files.any { it.name == "lexicon-en-us.txt" })
        assertEquals(0, spec.sidForVoice(spec.defaultVoiceName))
    }

    @Test
    fun `kitten exposes eight voices and kokoro keeps fifty four`() {
        val kitten = TtsModels.KITTEN
        assertEquals(SettingsRepository.TTS_ENGINE_KITTEN, kitten.engine)
        assertEquals(8, kitten.voiceOptions.size)
        assertEquals(8, kitten.voiceOptions.map { it.name }.distinct().size)
        assertEquals(1, kitten.defaultSid)
        assertEquals("kitten:1", kitten.defaultVoiceName)
        assertEquals(1, kitten.sidForVoice("kitten:1"))
        assertEquals(kitten.defaultSid, kitten.sidForVoice("kokoro:3"))

        val kokoro = TtsModels.KOKORO
        assertEquals(54, kokoro.voiceOptions.size)
        assertEquals(54, kokoro.voiceOptions.map { it.name }.distinct().size)
        assertEquals(3, kokoro.defaultSid)
        assertEquals(3, kokoro.sidForVoice("kokoro:3"))
    }

    @Test
    fun `specs are checksummed and resolve by engine and id`() {
        for (spec in TtsModels.all) {
            assertTrue(spec.files.isNotEmpty())
            assertTrue(spec.baseUrl.startsWith("https://"))
            assertTrue(spec.files.all { it.sizeBytes > 0 && it.crc32c.length == 8 })
            assertEquals(spec, TtsModels.byEngine(spec.engine))
            assertEquals(spec, TtsModels.byId(spec.id))
            assertNotNull(spec.voiceOptions.firstOrNull { it.name == spec.defaultVoiceName })
        }
        assertNull(TtsModels.byEngine(SettingsRepository.TTS_ENGINE_SYSTEM))
        assertTrue(TtsModels.PIPER.customLexicon.orEmpty().contains("openassist ||"))
        assertTrue(TtsModels.KITTEN.customLexicon.orEmpty().contains("openassist ||"))
        assertTrue(TtsModels.KOKORO.customLexicon.orEmpty().contains("openassist "))
    }
}
