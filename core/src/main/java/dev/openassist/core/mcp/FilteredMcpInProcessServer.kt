package dev.openassist.core.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Wraps an in-process MCP server and hides disabled tool names from discovery. */
internal class FilteredMcpInProcessServer(
    private val delegate: McpInProcessServer,
    private val disabledToolNames: Set<String>
) : McpInProcessServer {
    override val id: String get() = delegate.id
    override val name: String get() = delegate.name
    override val description: String get() = delegate.description

    override suspend fun listTools(): List<McpTool> =
        delegate.listTools().filterNot { it.name in disabledToolNames }

    override suspend fun callTool(toolName: String, arguments: JsonObject): String =
        if (toolName in disabledToolNames) {
            buildJsonObject { put("error", "Tool is disabled: $toolName") }.toString()
        } else {
            delegate.callTool(toolName, arguments)
        }
}
