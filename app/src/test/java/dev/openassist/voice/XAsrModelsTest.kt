package dev.openassist.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XAsrModelsTest {
    @Test
    fun `registry exposes downloadable X-ASR streaming model`() {
        assertEquals(XAsrModels.XASR_ZH_EN_480, XAsrModels.byId(null))
        assertEquals(XAsrModels.XASR_ZH_EN_480, XAsrModels.byId("missing"))
        assertEquals(XAsrModels.XASR_ZH_EN_480, XAsrModels.byId(XAsrModels.DEFAULT_ID))
        assertEquals(1, XAsrModels.all.size)
        val spec = XAsrModels.XASR_ZH_EN_480
        assertFalse(spec.isBundled)
        assertTrue(spec.baseUrl.startsWith("https://"))
        assertEquals(4, spec.files.size)
        assertTrue(spec.files.all { it.sizeBytes > 0 && it.crc32c.length == 8 })
        assertEquals(169_227_953L, spec.totalSizeBytes)
    }
}
