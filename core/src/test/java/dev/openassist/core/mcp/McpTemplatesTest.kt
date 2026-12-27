package dev.openassist.core.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpTemplatesTest {
    @Test
    fun `community templates have unique ids and valid endpoints`() {
        assertTrue(communityMcpTemplates.isNotEmpty())
        assertEquals(
            communityMcpTemplates.size,
            communityMcpTemplates.map { it.id }.toSet().size
        )
        communityMcpTemplates.forEach { template ->
            assertTrue(template.name.isNotBlank())
            assertTrue(template.description.isNotBlank())
            assertTrue(template.setupInstructions.isNotBlank())
            assertTrue(template.url.startsWith("https://") || template.url.startsWith("http://"))
        }
    }

    @Test
    fun `home assistant template creates an editable server entry`() {
        val template = communityMcpTemplates.single { it.id == "home-assistant" }
        assertEquals("Home Assistant", template.name)
        assertEquals("https://homeassistant.local:8123/api/mcp/assist", template.url)
        assertFalse(template.allowInsecureTls)

        val first = template.newServer()
        val second = template.newServer()
        assertNotEquals(first.id, second.id)
        assertEquals(template.name, first.name)
        assertEquals(template.url, first.url)
        assertFalse(first.allowInsecureTls)
        assertFalse(first.id.isBlank())
    }
}
