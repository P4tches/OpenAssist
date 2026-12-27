package dev.openassist.core.data

import dev.openassist.core.model.McpServerConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLogicTest {
    @Test
    fun `theme mode normalizes missing and unknown values to auto`() {
        assertEquals("auto", SettingsRepository.normalizeThemeMode(null))
        assertEquals("auto", SettingsRepository.normalizeThemeMode(""))
        assertEquals("auto", SettingsRepository.normalizeThemeMode("sepia"))
        assertEquals("auto", SettingsRepository.normalizeThemeMode("auto"))
        assertEquals("light", SettingsRepository.normalizeThemeMode("light"))
        assertEquals("dark", SettingsRepository.normalizeThemeMode("dark"))
    }

    @Test
    fun `disabled tool names are trimmed filtered deduplicated and sorted`() {
        assertEquals(
            listOf("alpha", "beta", "gamma"),
            SettingsRepository.normalizeDisabledTools(
                listOf(" gamma ", "beta", "alpha", "alpha", "", "   ")
            )
        )
        assertEquals(emptyList<String>(), SettingsRepository.normalizeDisabledTools(emptyList()))
    }

    @Test
    fun `legacy MCP server JSON without disabledTools still decodes`() {
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(McpServerConfig.serializer())
        val legacy = """[{"id":"old","name":"Old","url":"https://example.com/mcp","enabled":true}]"""
        val decoded = json.decodeFromString(serializer, legacy)
        assertEquals(1, decoded.size)
        assertEquals("old", decoded[0].id)
        assertTrue(decoded[0].disabledTools.isEmpty())
        assertTrue(decoded[0].enabled)
    }

    @Test
    fun `disabledTools survives MCP server JSON round trip`() {
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(McpServerConfig.serializer())
        val original = listOf(
            McpServerConfig(
                id = "srv",
                name = "Demo",
                url = "https://example.com/mcp",
                disabledTools = listOf("search", "echo")
            )
        )
        val encoded = json.encodeToString(serializer, original)
        val decoded = json.decodeFromString(serializer, encoded)
        assertEquals(listOf("search", "echo"), decoded.single().disabledTools)
        assertFalse(encoded.contains("\"disabledTools\":[]"))
    }
}
