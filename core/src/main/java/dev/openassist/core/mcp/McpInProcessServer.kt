package dev.openassist.core.mcp

import kotlinx.serialization.json.JsonObject

/** Built-in MCP server that runs in-process and exposes Android capabilities. */
interface McpInProcessServer {
    val id: String
    val name: String
    val description: String

    suspend fun listTools(): List<McpTool>

    suspend fun callTool(toolName: String, arguments: JsonObject): String
}
