package dev.openassist.core.mcp

import dev.openassist.core.model.McpServerConfig
import java.util.UUID

/**
 * A starting point for an MCP server hosted outside OpenAssist. Adding a
 * template creates a regular entry in the user's own servers, pre-filled with
 * the endpoint and connection hints; it is not a separate connection type.
 */
data class McpCommunityTemplate(
    val id: String,
    val name: String,
    val description: String,
    val setupInstructions: String,
    val url: String,
    val allowInsecureTls: Boolean = false
) {
    fun newServer(): McpServerConfig = McpServerConfig(
        id = UUID.randomUUID().toString(),
        name = name,
        url = url,
        allowInsecureTls = allowInsecureTls
    )
}

val communityMcpTemplates: List<McpCommunityTemplate> = listOf(
    McpCommunityTemplate(
        id = "home-assistant",
        name = "Home Assistant",
        description = "Control your lights, climate, media, and other Home Assistant entities and read their current state. Uses the Device control tool set only.",
        setupInstructions = "In Home Assistant, enable the Model Context Protocol integration " +
            "(Settings > Devices & services > Add integration > Model Context Protocol), then copy the " +
            "Device control URL from Settings > System > AI (it ends with /api/mcp/assist, which exposes " +
            "only tools for controlling devices). Replace homeassistant.local with your instance's " +
            "hostname or IP address. Home Assistant supports OAuth 2.0 with PKCE, so after saving, tap " +
            "Authorize and sign in. For a remote instance, use its HTTPS URL. For a local HTTP instance " +
            "replace https with http and explicitly enable Allow insecure connections.",
        url = "https://homeassistant.local:8123/api/mcp/assist",
        allowInsecureTls = false
    )
)
