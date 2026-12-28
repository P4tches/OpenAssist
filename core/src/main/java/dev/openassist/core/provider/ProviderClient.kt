package dev.openassist.core.provider

import dev.openassist.core.model.ChatMessage
import dev.openassist.core.model.ProviderConfig
import dev.openassist.core.model.ProviderType
import dev.openassist.core.model.ThinkingLevel
import dev.openassist.core.model.ToolCall
import dev.openassist.core.model.ToolSpec
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

sealed interface StreamEvent {
    data class Text(val delta: String) : StreamEvent
    data class ToolCallDelta(
        val index: Int,
        val id: String? = null,
        val name: String? = null,
        val argumentsDelta: String = ""
    ) : StreamEvent
    data class Finish(val reason: String?) : StreamEvent
}

class ProviderClient(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    companion object {
        const val DEFAULT_ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private val VERSION_SUFFIX = Regex("/v\\d+[A-Za-z0-9.\\-]*$")
        private val NO_VERSION_HOSTS = setOf(
            "api.perplexity.ai",
            "models.inference.ai.azure.com",
            "models.github.ai"
        )

        fun normalizeBase(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            require(trimmed.isNotBlank()) { "Base URL is required" }
            val host = trimmed
                .substringAfter("://", "")
                .substringBefore("/")
                .substringBefore("?")
            return when {
                trimmed.endsWith("/v1") -> trimmed
                VERSION_SUFFIX.containsMatchIn(trimmed) -> trimmed
                trimmed.endsWith("/openai") -> trimmed
                host in NO_VERSION_HOSTS -> trimmed
                else -> "$trimmed/v1"
            }
        }

        fun endpoint(baseUrl: String, path: String): String =
            "${normalizeBase(baseUrl)}/${path.trimStart('/')}"
    }

    /** Backwards-compatible text-only streaming. */
    fun streamChat(
        config: ProviderConfig,
        apiKey: String?,
        messages: List<ChatMessage>
    ): Flow<String> = streamTurn(config, apiKey, messages, emptyList())
        .filterIsInstance<StreamEvent.Text>()
        .map { it.delta }

    fun streamTurn(
        config: ProviderConfig,
        apiKey: String?,
        messages: List<ChatMessage>,
        tools: List<ToolSpec> = emptyList()
    ): Flow<StreamEvent> = flow {
        executeStream(config, apiKey, messages, tools, this)
    }.flowOn(Dispatchers.IO)

    suspend fun listModels(config: ProviderConfig, apiKey: String?): List<String> =
        withContext(Dispatchers.IO) {
            val url = endpoint(config.baseUrl, "models")
            val builder = Request.Builder().url(url).get()
            addHeaders(builder, config, apiKey, streaming = false)
            val client = HttpClientFactory.build(config)
            val call = client.newCall(builder.build())
            val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    currentCoroutineContext().ensureActive()
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw httpError(response, body)
                    parseModels(body, config)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw mapIoException(e)
            } finally {
                handle.dispose()
            }
        }

    private suspend fun executeStream(
        config: ProviderConfig,
        apiKey: String?,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        collector: FlowCollector<StreamEvent>
    ) {
        val payload = when (config.type) {
            ProviderType.OPENAI -> openAiRequestBody(config, messages, tools)
            ProviderType.ANTHROPIC -> anthropicRequestBody(config, messages, tools)
        }
        val path = when (config.type) {
            ProviderType.OPENAI -> "chat/completions"
            ProviderType.ANTHROPIC -> "messages"
        }
        val url = endpoint(config.baseUrl, path)
        val requestBuilder = Request.Builder()
            .url(url)
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA))
        addHeaders(requestBuilder, config, apiKey, streaming = config.stream)
        val client = HttpClientFactory.build(config)
        val call = client.newCall(requestBuilder.build())
        val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                currentCoroutineContext().ensureActive()
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    throw httpError(response, body)
                }
                if (!config.stream) {
                    val body = response.body?.string().orEmpty()
                    when (config.type) {
                        ProviderType.OPENAI -> parseOpenAiNonStream(body, collector)
                        ProviderType.ANTHROPIC -> parseAnthropicNonStream(body, collector)
                    }
                    return
                }
                val source = response.body?.source() ?: throw ProviderException(
                    ErrorKind.MALFORMED, "Empty response body"
                )
                var anthropicEvent: String? = null
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.isBlank()) {
                        anthropicEvent = null
                        continue
                    }
                    if (line.startsWith(":")) continue
                    if (line.startsWith("event:")) {
                        anthropicEvent = line.removePrefix("event:").trim()
                        continue
                    }
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    when (config.type) {
                        ProviderType.OPENAI -> parseOpenAiSseData(data, collector)
                        ProviderType.ANTHROPIC -> parseAnthropicSseData(data, anthropicEvent, collector)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderException) {
            throw e
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive) throw CancellationException("Canceled", e)
            throw mapIoException(e)
        } finally {
            handle.dispose()
        }
    }

    private fun addHeaders(
        builder: Request.Builder,
        config: ProviderConfig,
        apiKey: String?,
        streaming: Boolean
    ) {
        builder.header("Accept", if (streaming) "text/event-stream" else "application/json")
        config.headers.forEach { (key, value) ->
            if (key.isNotBlank()) builder.header(key.trim(), value)
        }
        when (config.type) {
            ProviderType.OPENAI -> {
                if (!apiKey.isNullOrBlank()) builder.header("Authorization", "Bearer $apiKey")
            }
            ProviderType.ANTHROPIC -> {
                if (!apiKey.isNullOrBlank()) builder.header("x-api-key", apiKey)
                val version = config.headers.entries
                    .firstOrNull { it.key.equals("anthropic-version", ignoreCase = true) }
                    ?.value ?: DEFAULT_ANTHROPIC_VERSION
                builder.header("anthropic-version", version)
            }
        }
        builder.header("Content-Type", "application/json")
    }

    private fun openAiRequestBody(
        config: ProviderConfig,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>
    ): JsonObject {
        val apiMessages = buildJsonArray {
            if (config.systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", config.systemPrompt)
                })
            }
            messages.forEach { message ->
                val isToolResult = message.role == "tool"
                if (!isToolResult && message.content.isBlank() && message.toolCalls.isEmpty()) return@forEach
                add(buildJsonObject {
                    put("role", message.role)
                    if (isToolResult) {
                        put("tool_call_id", message.toolCallId.orEmpty())
                        put("content", message.content)
                    } else if (message.toolCalls.isNotEmpty()) {
                        if (message.content.isNotBlank()) put("content", message.content)
                        put("tool_calls", buildJsonArray {
                            message.toolCalls.forEach { call ->
                                add(buildJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.arguments)
                                    })
                                })
                            }
                        })
                    } else {
                        put("content", message.content)
                    }
                })
            }
        }
        return buildJsonObject {
            put("model", config.model)
            put("messages", apiMessages)
            put("temperature", effectiveTemperature(config))
            put("max_tokens", config.maxTokens.coerceAtLeast(1))
            put("stream", config.stream)
            if (config.thinkingLevel.enabled) {
                put("reasoning_effort", config.thinkingLevel.apiValue)
            }
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { spec ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", spec.name)
                                put("description", spec.description)
                                put("parameters", json.parseToJsonElement(spec.parametersJson))
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
            mergeExtraBody(config)
        }
    }

    private fun anthropicRequestBody(
        config: ProviderConfig,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>
    ): JsonObject {
        // Normalize into alternating user/assistant turns with content block arrays.
        data class Turn(val role: String, val blocks: MutableList<JsonElement>)
        val turns = mutableListOf<Turn>()

        fun addTurn(role: String, blocks: List<JsonElement>) {
            if (blocks.isEmpty()) return
            val last = turns.lastOrNull()
            if (last != null && last.role == role) {
                last.blocks.addAll(blocks)
            } else {
                turns.add(Turn(role, blocks.toMutableList()))
            }
        }

        messages.forEach { message ->
            when (message.role) {
                "user", "assistant" -> {
                    if (message.content.isBlank() && message.toolCalls.isEmpty()) return@forEach
                    val blocks = mutableListOf<JsonElement>()
                    if (message.content.isNotBlank()) {
                        blocks.add(buildJsonObject {
                            put("type", "text")
                            put("text", message.content)
                        })
                    }
                    message.toolCalls.forEach { call ->
                        blocks.add(buildJsonObject {
                            put("type", "tool_use")
                            put("id", call.id)
                            put("name", call.name)
                            put("input", parseToolInput(call.arguments))
                        })
                    }
                    addTurn(message.role, blocks)
                }
                "tool" -> {
                    if (message.toolCallId.isNullOrBlank()) return@forEach
                    addTurn(
                        "user",
                        listOf(buildJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", message.toolCallId)
                            put("content", message.content)
                        })
                    )
                }
            }
        }

        val apiMessages = buildJsonArray {
            turns.forEach { turn ->
                add(buildJsonObject {
                    put("role", turn.role)
                    put("content", JsonArray(turn.blocks))
                })
            }
        }
        val thinkingBudget = config.thinkingLevel.anthropicBudgetTokens
        val maxTokens = if (thinkingBudget != null) {
            // Anthropic requires budget_tokens < max_tokens, with headroom for the reply.
            maxOf(config.maxTokens.coerceAtLeast(1), thinkingBudget + 1024)
        } else {
            config.maxTokens.coerceAtLeast(1)
        }
        return buildJsonObject {
            put("model", config.model)
            put("max_tokens", maxTokens)
            if (config.systemPrompt.isNotBlank()) put("system", config.systemPrompt)
            put("messages", apiMessages)
            put("temperature", effectiveTemperature(config))
            put("stream", config.stream)
            if (thinkingBudget != null) {
                put("thinking", buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", thinkingBudget)
                })
            }
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { spec ->
                        add(buildJsonObject {
                            put("name", spec.name)
                            put("description", spec.description)
                            put("input_schema", json.parseToJsonElement(spec.parametersJson))
                        })
                    }
                })
            }
            mergeExtraBody(config)
        }
    }

    private fun effectiveTemperature(config: ProviderConfig): Double =
        if (config.thinkingLevel.enabled) 1.0 else config.temperature

    private fun parseToolInput(arguments: String): JsonElement {
        if (arguments.isBlank()) return JsonObject(emptyMap())
        return try {
            json.parseToJsonElement(arguments)
        } catch (_: Exception) {
            JsonObject(emptyMap())
        }
    }

    private fun JsonObjectBuilder.mergeExtraBody(config: ProviderConfig) {
        val raw = config.extraBody.trim()
        if (raw.isEmpty() || raw == "{}") return
        val extra = try {
            json.parseToJsonElement(raw).jsonObject
        } catch (e: Exception) {
            throw ProviderException(ErrorKind.MALFORMED, "extraBody is not valid JSON: ${e.message}")
        }
        extra.forEach { (key, value) -> put(key, value) }
    }

    private suspend fun parseOpenAiSseData(data: String, collector: FlowCollector<StreamEvent>) {
        val obj = parseObject(data)
        obj["error"]?.let { errorElement ->
            val message = errorElement.messageOrNull() ?: errorElement.toString()
            throw ProviderException(ErrorKind.SERVER, message)
        }
        val choices = obj["choices"] as? JsonArray ?: return
        val first = choices.firstOrNull()?.jsonObject ?: return
        val delta = first["delta"] as? JsonObject
        val content = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
            ?: (first["text"] as? JsonPrimitive)?.contentOrNull
        if (!content.isNullOrEmpty()) collector.emit(StreamEvent.Text(content))
        val toolCalls = delta?.get("tool_calls") as? JsonArray
        toolCalls?.forEachIndexed { position, element ->
            val call = element as? JsonObject ?: return@forEachIndexed
            val index = call["index"]?.jsonPrimitive?.intOrNull ?: position
            val id = call["id"]?.jsonPrimitive?.contentOrNull
            val function = call["function"] as? JsonObject
            val name = function?.get("name")?.jsonPrimitive?.contentOrNull
            val arguments = function?.get("arguments")?.jsonPrimitive?.contentOrNull ?: ""
            collector.emit(
                StreamEvent.ToolCallDelta(
                    index = index,
                    id = id,
                    name = name,
                    argumentsDelta = arguments
                )
            )
        }
        val finishReason = first["finish_reason"]?.jsonPrimitive?.contentOrNull
        if (finishReason != null) collector.emit(StreamEvent.Finish(finishReason))
    }

    private suspend fun parseAnthropicSseData(
        data: String,
        eventName: String?,
        collector: FlowCollector<StreamEvent>
    ) {
        val obj = parseObject(data)
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: eventName
        when (type) {
            "error" -> {
                val error = obj["error"] as? JsonObject
                val message = error?.get("message")?.jsonPrimitive?.contentOrNull ?: data
                throw ProviderException(ErrorKind.SERVER, message)
            }
            "content_block_start" -> {
                val index = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                val block = obj["content_block"] as? JsonObject ?: return
                when (block["type"]?.jsonPrimitive?.contentOrNull) {
                    "text" -> {
                        val text = block["text"]?.jsonPrimitive?.contentOrNull
                        if (!text.isNullOrEmpty()) collector.emit(StreamEvent.Text(text))
                    }
                    "tool_use" -> {
                        collector.emit(
                            StreamEvent.ToolCallDelta(
                                index = index,
                                id = block["id"]?.jsonPrimitive?.contentOrNull,
                                name = block["name"]?.jsonPrimitive?.contentOrNull,
                                argumentsDelta = ""
                            )
                        )
                    }
                }
            }
            "content_block_delta" -> {
                val index = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                val delta = obj["delta"] as? JsonObject ?: return
                when (delta["type"]?.jsonPrimitive?.contentOrNull) {
                    "input_json_delta" -> {
                        val partial = delta["partial_json"]?.jsonPrimitive?.contentOrNull ?: ""
                        collector.emit(
                            StreamEvent.ToolCallDelta(index = index, argumentsDelta = partial)
                        )
                    }
                    else -> {
                        val text = delta["text"]?.jsonPrimitive?.contentOrNull
                        if (!text.isNullOrEmpty()) collector.emit(StreamEvent.Text(text))
                    }
                }
            }
            "message_delta" -> {
                val delta = obj["delta"] as? JsonObject
                val stopReason = delta?.get("stop_reason")?.jsonPrimitive?.contentOrNull
                if (stopReason != null) collector.emit(StreamEvent.Finish(stopReason))
            }
            "message_stop" -> collector.emit(StreamEvent.Finish("stop"))
        }
    }

    private suspend fun parseOpenAiNonStream(body: String, collector: FlowCollector<StreamEvent>) {
        val obj = parseObject(body)
        obj["error"]?.let { throw ProviderException(ErrorKind.SERVER, it.messageOrNull() ?: it.toString()) }
        val first = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return
        val message = first["message"] as? JsonObject ?: return
        val content = message["content"]?.jsonPrimitive?.contentOrNull
        if (!content.isNullOrEmpty()) collector.emit(StreamEvent.Text(content))
        val toolCalls = message["tool_calls"] as? JsonArray
        toolCalls?.forEachIndexed { index, element ->
            val call = element as? JsonObject ?: return@forEachIndexed
            val function = call["function"] as? JsonObject
            collector.emit(
                StreamEvent.ToolCallDelta(
                    index = index,
                    id = call["id"]?.jsonPrimitive?.contentOrNull,
                    name = function?.get("name")?.jsonPrimitive?.contentOrNull,
                    argumentsDelta = function?.get("arguments")?.jsonPrimitive?.contentOrNull ?: ""
                )
            )
        }
        val finishReason = first["finish_reason"]?.jsonPrimitive?.contentOrNull
        collector.emit(StreamEvent.Finish(finishReason))
    }

    private suspend fun parseAnthropicNonStream(body: String, collector: FlowCollector<StreamEvent>) {
        val obj = parseObject(body)
        if (obj["type"]?.jsonPrimitive?.contentOrNull == "error") {
            val message = (obj["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
            throw ProviderException(ErrorKind.SERVER, message ?: body)
        }
        val content = obj["content"] as? JsonArray ?: return
        content.forEachIndexed { index, element ->
            val block = element as? JsonObject ?: return@forEachIndexed
            when (block["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> {
                    val text = block["text"]?.jsonPrimitive?.contentOrNull
                    if (!text.isNullOrEmpty()) collector.emit(StreamEvent.Text(text))
                }
                "tool_use" -> {
                    collector.emit(
                        StreamEvent.ToolCallDelta(
                            index = index,
                            id = block["id"]?.jsonPrimitive?.contentOrNull,
                            name = block["name"]?.jsonPrimitive?.contentOrNull,
                            argumentsDelta = block["input"]?.toString() ?: "{}"
                        )
                    )
                }
            }
        }
        val stopReason = obj["stop_reason"]?.jsonPrimitive?.contentOrNull
        collector.emit(StreamEvent.Finish(stopReason))
    }

    private fun parseModels(body: String, config: ProviderConfig): List<String> {
        val obj = parseObject(body)
        val data = obj["data"] as? JsonArray ?: return listOfNotNull(config.model.takeIf { it.isNotBlank() })
        val models = data.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            item["id"]?.jsonPrimitive?.contentOrNull ?: item["name"]?.jsonPrimitive?.contentOrNull
        }
        return models.distinct().sorted()
    }

    private fun parseObject(text: String): JsonObject {
        return try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw ProviderException(ErrorKind.MALFORMED, e.message ?: "Invalid JSON")
        }
    }

    private fun JsonElement.messageOrNull(): String? {
        return when (this) {
            is JsonObject -> this["message"]?.jsonPrimitive?.contentOrNull ?: this.toString()
            is JsonPrimitive -> this.contentOrNull
            else -> toString()
        }
    }

    private fun httpError(response: Response, body: String): ProviderException {
        val code = response.code
        val message = extractErrorMessage(body).ifBlank { response.message.ifBlank { "HTTP $code" } }
        val kind = when (code) {
            401, 403 -> ErrorKind.AUTH
            404 -> ErrorKind.NOT_FOUND
            429 -> ErrorKind.RATE_LIMIT
            in 500..599 -> ErrorKind.SERVER
            else -> ErrorKind.NETWORK
        }
        val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
        return ProviderException(kind, "HTTP $code: $message", retryAfter)
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val element = json.parseToJsonElement(body)
            val obj = element as? JsonObject ?: return body.take(300)
            val error = obj["error"]
            when (error) {
                is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull ?: body.take(300)
                is JsonPrimitive -> error.contentOrNull ?: body.take(300)
                else -> obj["message"]?.jsonPrimitive?.contentOrNull ?: body.take(300)
            }
        } catch (_: Exception) {
            body.take(300)
        }
    }

    private fun mapIoException(e: IOException): ProviderException {
        if (e is CancellationException) throw e
        return when (e) {
            is SocketTimeoutException -> ProviderException(ErrorKind.TIMEOUT, e.message ?: "Socket timeout")
            is InterruptedIOException -> ProviderException(ErrorKind.TIMEOUT, e.message ?: "Request interrupted")
            is SSLException -> ProviderException(ErrorKind.TLS, e.message ?: "SSL error")
            else -> ProviderException(ErrorKind.NETWORK, e.message ?: e.javaClass.simpleName)
        }
    }
}
