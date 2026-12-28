package dev.openassist.core.engine

import dev.openassist.core.mcp.McpClient
import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.McpServerConfig
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.SkillConfig
import dev.openassist.core.model.ToolCall
import dev.openassist.core.model.ToolSpec
import dev.openassist.core.provider.ProviderClient
import dev.openassist.core.provider.StreamEvent
import dev.openassist.core.shell.ShellExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class ChatEngine(
    private val providers: ProviderClient,
    private val shell: ShellExecutor,
    private val mcp: McpClient = McpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    private sealed class McpBinding {
        data class Remote(
            val server: McpServerConfig,
            val toolName: String
        ) : McpBinding()

        data class InProcess(
            val server: McpInProcessServer,
            val toolName: String
        ) : McpBinding()
    }

    companion object {
        const val SHELL_TOOL_NAME = "run_shell"
        const val USE_SKILL_TOOL_NAME = "use_skill"
        const val CHIME_TOOL_NAME = "acknowledge_request"
        const val DEFAULT_MAX_TOOL_CALLS = 20

        val CHIME_TOOL = ToolSpec(
            name = CHIME_TOOL_NAME,
            description = "Play a short ding-bong chime to acknowledge that a request has been completed, " +
                "instead of writing or speaking a confirmation. STRONGLY PREFER this tool whenever an " +
                "action has just succeeded and a simple confirmation is enough, especially after any " +
                "device-control, smart-home, timer, volume, or app action tool call. For example: after " +
                "successfully turning a light on or off, adjusting a device, or completing a quick command, " +
                "call acknowledge_request with {} as the final action and do not write a text reply. " +
                "Do not call it when the user asked a question that needs an answer, requested information, " +
                "or needs error details. Never call it together with a confirmation sentence.",
            parametersJson = """
                {
                  "type": "object",
                  "properties": {}
                }
            """.trimIndent()
        )

        val SHELL_TOOL = ToolSpec(
            name = SHELL_TOOL_NAME,
            description = "Run a command with /system/bin/sh -c inside the Android app's sandbox. " +
                "Supports shell pipes/redirection and any binary available to an app process. " +
                "No root; filesystem access is limited to the app's permissions. " +
                "Working directory, HOME, and TMPDIR default to this conversation's " +
                "workspace directory (also exposed as OPENASSIST_WORKSPACE). " +
                "Returns JSON with exit_code, stdout, stderr, and timed_out.",
            parametersJson = """
                {
                  "type": "object",
                  "properties": {
                    "command": {
                      "type": "string",
                      "description": "Shell command to run"
                    }
                  },
                  "required": ["command"]
                }
            """.trimIndent()
        )
    }

    /**
     * Runs one assistant turn, executing tool calls requested by the model
     * until it produces a final text reply or maxToolCalls is reached.
     */
    suspend fun run(
        config: ProviderConfig,
        apiKey: String?,
        history: List<ChatMessage>,
        allowShell: Boolean,
        onText: suspend (String) -> Unit,
        onToolCall: suspend (Int) -> Unit = {},
        mcpServers: List<McpServerConfig> = emptyList(),
        inProcessServers: List<McpInProcessServer> = emptyList(),
        skills: List<SkillConfig> = emptyList(),
        conversationWorkspaceId: String? = null,
        maxToolCalls: Int = DEFAULT_MAX_TOOL_CALLS,
        allowChimeAcknowledgement: Boolean = false,
        onChimeAcknowledgement: suspend () -> Unit = {}
    ): String {
        val messages = history.toMutableList()
        val mcpBindings = linkedMapOf<String, McpBinding>()
        val mcpTools = mutableListOf<ToolSpec>()
        val enabledSkills = skills
            .filter { it.enabled && it.name.isNotBlank() && it.instructions.isNotBlank() }
            .associateBy { it.name.trim().lowercase() }
        val enabledMcpServers = mcpServers.filter { it.enabled }
        val remoteTools = coroutineScope {
            enabledMcpServers.map { server ->
                async {
                    try {
                        mcp.listTools(server)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        for ((server, discovered) in enabledMcpServers.zip(remoteTools)) {
            val slug = sanitizeToolName(server.name.ifBlank { server.url }).take(24)
            val disabledTools = server.disabledTools.toSet()
            for (tool in discovered) {
                if (tool.name in disabledTools) continue
                val base = sanitizeToolName("mcp_${slug}_${tool.name}")
                var exposed = base
                var suffix = 2
                while (exposed in mcpBindings) {
                    exposed = "${base.take(56)}_${suffix++}"
                }
                mcpBindings[exposed] = McpBinding.Remote(server, tool.name)
                mcpTools += ToolSpec(
                    name = exposed,
                    description = buildString {
                        if (tool.description.isNotBlank()) {
                            append(tool.description.trim())
                            append(' ')
                        }
                        append("(MCP server: ${server.displayName})")
                    },
                    parametersJson = tool.inputSchemaJson
                )
            }
        }
        val inProcessTools = coroutineScope {
            inProcessServers.map { server ->
                async {
                    try {
                        server.listTools()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        for ((server, discovered) in inProcessServers.zip(inProcessTools)) {
            val slug = sanitizeToolName(server.id).take(24)
            for (tool in discovered) {
                val base = sanitizeToolName("mcp_${slug}_${tool.name}")
                var exposed = base
                var suffix = 2
                while (exposed in mcpBindings) {
                    exposed = "${base.take(56)}_${suffix++}"
                }
                mcpBindings[exposed] = McpBinding.InProcess(server, tool.name)
                mcpTools += ToolSpec(
                    name = exposed,
                    description = buildString {
                        if (tool.description.isNotBlank()) {
                            append(tool.description.trim())
                            append(' ')
                        }
                        append("(Built-in MCP server: ${server.name})")
                    },
                    parametersJson = tool.inputSchemaJson
                )
            }
        }
        val tools = buildList {
            if (allowShell) add(SHELL_TOOL)
            if (allowChimeAcknowledgement) add(CHIME_TOOL)
            addAll(mcpTools)
            if (enabledSkills.isNotEmpty()) add(useSkillTool(enabledSkills.values.toList()))
        }
        // The system prompt is passed through exactly as configured by the user.
        val effectiveConfig = config
        val allText = StringBuilder()
        val toolCallLimit = maxToolCalls.coerceAtLeast(1)
        val toolLimitNotice = "Maximum of $toolCallLimit tool calls reached for this turn. " +
            "No more tools can be called. Respond with your final answer using the information you already have."
        var toolCallCount = 0
        var toolsExhausted = false

        while (true) {
            val toolCallBuilders = sortedMapOf<Int, ToolCallBuilder>()
            val turnText = StringBuilder()
            var finishReason: String? = null
            val availableTools = if (toolsExhausted) emptyList() else tools

            providers.streamTurn(effectiveConfig, apiKey, messages, availableTools).collect { event ->
                when (event) {
                    is StreamEvent.Text -> {
                        turnText.append(event.delta)
                        allText.append(event.delta)
                        onText(event.delta)
                    }
                    is StreamEvent.ToolCallDelta -> {
                        val builder = toolCallBuilders.getOrPut(event.index) { ToolCallBuilder() }
                        if (!event.id.isNullOrBlank()) builder.id = event.id
                        if (!event.name.isNullOrBlank()) builder.name += event.name
                        builder.arguments.append(event.argumentsDelta)
                    }
                    is StreamEvent.Finish -> finishReason = event.reason
                }
            }

            val calls = toolCallBuilders.values.mapNotNull { it.build() }
            if (calls.isEmpty()) {
                if (finishReason == null || finishReason == "stop" || finishReason == "end_turn") return allText.toString()
                return allText.toString()
            }
            if (toolsExhausted) return allText.toString()

            messages.add(
                ChatMessage(
                    role = "assistant",
                    content = turnText.toString(),
                    toolCalls = calls
                )
            )

            var limitNoticeSent = false
            var chimeRequested = false
            val results = arrayOfNulls<String>(calls.size)
            // Execute independent tool calls concurrently, while keeping calls
            // to the same server (and shell commands) in their original order.
            val lanes = linkedMapOf<String, MutableList<Pair<Int, ToolCall>>>()
            for ((index, call) in calls.withIndex()) {
                when {
                    call.name == CHIME_TOOL_NAME -> {
                        chimeRequested = true
                        results[index] = "{\"acknowledged\":true}"
                    }
                    toolCallCount >= toolCallLimit -> {
                        results[index] = toolLimitNotice
                        limitNoticeSent = true
                    }
                    else -> {
                        toolCallCount++
                        onToolCall(toolCallCount)
                        val lane = toolExecutionLane(call, mcpBindings)
                        lanes.getOrPut(lane) { mutableListOf() }.add(index to call)
                    }
                }
            }
            if (lanes.isNotEmpty()) {
                coroutineScope {
                    for (laneCalls in lanes.values) {
                        launch(Dispatchers.IO) {
                            for ((index, call) in laneCalls) {
                                results[index] = executeTool(
                                    call,
                                    allowShell,
                                    mcpBindings,
                                    enabledSkills,
                                    conversationWorkspaceId
                                )
                            }
                        }
                    }
                }
            }
            for (index in calls.indices) {
                messages.add(
                    ChatMessage(
                        role = "tool",
                        content = results[index] ?: "{\"error\":\"Tool execution failed\"}",
                        toolCallId = calls[index].id
                    )
                )
            }
            if (chimeRequested) {
                onChimeAcknowledgement()
                return allText.toString()
            }
            if (toolCallCount >= toolCallLimit) {
                if (!limitNoticeSent) {
                    messages.add(ChatMessage(role = "user", content = toolLimitNotice))
                }
                toolsExhausted = true
            }
        }
    }

    private fun toolExecutionLane(
        call: ToolCall,
        mcpBindings: Map<String, McpBinding>
    ): String {
        if (call.name == SHELL_TOOL_NAME) return "shell"
        if (call.name == USE_SKILL_TOOL_NAME) return "skill:${call.id}"
        return when (val binding = mcpBindings[call.name]) {
            is McpBinding.Remote -> "remote:${binding.server.id}"
            is McpBinding.InProcess -> "inproc:${binding.server.id}"
            null -> "unknown:${call.id}"
        }
    }

    private suspend fun executeTool(
        call: ToolCall,
        allowShell: Boolean,
        mcpBindings: Map<String, McpBinding>,
        enabledSkills: Map<String, SkillConfig>,
        conversationWorkspaceId: String?
    ): String {
        if (call.name == USE_SKILL_TOOL_NAME) {
            val skillName = try {
                json.parseToJsonElement(call.arguments).jsonObject["name"]
                    ?.jsonPrimitive?.contentOrNull
            } catch (_: Exception) {
                null
            }
            val skill = skillName?.trim()?.lowercase()?.let { enabledSkills[it] }
            if (skill == null) {
                return buildJsonObject {
                    put("error", "Skill not found: ${skillName ?: "(missing name)"}")
                }.toString()
            }
            return buildJsonObject {
                put("skill", skill.displayName)
                put("instructions", skill.instructions)
            }.toString()
        }
        val binding = mcpBindings[call.name]
        if (binding != null) {
            return try {
                when (binding) {
                    is McpBinding.Remote ->
                        mcp.callTool(binding.server, binding.toolName, call.arguments)
                    is McpBinding.InProcess -> {
                        val args = try {
                            json.parseToJsonElement(call.arguments) as? JsonObject
                        } catch (_: Exception) {
                            null
                        } ?: JsonObject(emptyMap())
                        binding.server.callTool(binding.toolName, args)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                buildJsonObject {
                    put("error", e.message ?: "MCP tool call failed")
                }.toString()
            }
        }
        if (call.name != SHELL_TOOL_NAME) {
            return "Unknown tool: ${call.name}"
        }
        if (!allowShell) {
            return "{\"error\":\"Shell commands are disabled in Settings\"}"
        }
        val command = try {
            json.parseToJsonElement(call.arguments).jsonObject["command"]?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) {
            null
        }
        if (command.isNullOrBlank()) {
            return "{\"error\":\"Missing or invalid command argument\"}"
        }

        val result = shell.run(command, conversationWorkspaceId)
        return buildJsonObject {
            put("exit_code", result.exitCode)
            put("stdout", result.stdout)
            put("stderr", result.stderr)
            put("timed_out", result.timedOut)
        }.toString()
    }

    private fun useSkillTool(skills: List<SkillConfig>): ToolSpec {
        val sorted = skills.sortedBy { it.displayName.lowercase() }
        val names = sorted.map { it.displayName }
        val descriptions = sorted.joinToString("\n") { skill ->
            "- ${skill.displayName}: ${skill.description.ifBlank { "No description" }}"
        }
        val nameListJson = names.joinToString(", ") { "\"${it.replace("\"", "\\\"")}\"" }
        val description = buildString {
            append("Load the full instructions for an enabled skill before answering when it matches the user's request. ")
            append("Available skills:\n")
            append(descriptions)
        }
        return ToolSpec(
            name = USE_SKILL_TOOL_NAME,
            description = description,
            parametersJson = """
                {
                  "type": "object",
                  "properties": {
                    "name": {
                      "type": "string",
                      "enum": [$nameListJson],
                      "description": "Name of the skill to load"
                    }
                  },
                  "required": ["name"]
                }
            """.trimIndent()
        )
    }

    private fun sanitizeToolName(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_")
            .trim('_')
            .ifBlank { "tool" }
            .take(64)

    private class ToolCallBuilder {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()

        fun build(): ToolCall? {
            if (name.isBlank() && arguments.isBlank()) return null
            val callId = id.ifBlank { "call_${System.nanoTime()}" }
            return ToolCall(
                id = callId,
                name = name.trim(),
                arguments = arguments.toString().ifBlank { "{}" }
            )
        }
    }
}
