package dev.gunsweat.remoteagent.data

import dev.gunsweat.remoteagent.util.asObjectOrNull
import dev.gunsweat.remoteagent.util.asStringOrNull
import dev.gunsweat.remoteagent.util.firstString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Pure reducer for streaming assistant output. Events are translated into the same [MessageDto]
 * shape returned by the REST API, so the renderer uses one code path for live and persisted data.
 */
object LiveReducer {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; coerceInputValues = true }

    fun apply(
        sessionId: String,
        live: Map<String, MessageDto>,
        event: EventDto,
    ): Map<String, MessageDto> {
        val data = event.data
        if (data.string("sessionID") != sessionId) return live
        val now = event.created ?: System.currentTimeMillis()

        when (event.type) {
            "session.step.started" -> {
                val id = data.string("assistantMessageID") ?: return live
                val model = data["model"]?.let { runCatching { json.decodeFromJsonElement(ModelRef.serializer(), it) }.getOrNull() }
                val agent = data.string("agent")
                val started = data.long("started") ?: now
                val map = LinkedHashMap(live)
                val existing = map[id]
                map[id] = (existing ?: MessageDto(id = id, type = "assistant", content = emptyList())).copy(
                    agent = agent ?: existing?.agent,
                    model = model ?: existing?.model,
                    time = (existing?.time ?: MessageTime()).copy(created = if (existing == null) started else existing.time.created),
                )
                return map
            }

            "session.text.started", "session.text.delta", "session.text.ended",
            "session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended" -> {
                val id = data.string("assistantMessageID") ?: return live
                val kind = if (event.type.contains("reasoning")) "reasoning" else "text"
                val ordinal = data.int("ordinal") ?: 0
                val map = ensureMessage(live, id, now)
                val message = map[id] ?: return live
                val existingIndex = message.content.indexOfFirst { it.type == kind && it.ordinal == ordinal }
                val existing = message.content.getOrNull(existingIndex)
                val updatedPart: ContentPartDto = when {
                    event.type.endsWith(".started") -> ContentPartDto(
                        type = kind,
                        text = "",
                        ordinal = ordinal,
                        time = PartTime(created = now),
                    )
                    event.type.endsWith(".delta") -> {
                        val base = existing ?: ContentPartDto(
                            type = kind,
                            text = "",
                            ordinal = ordinal,
                            time = PartTime(created = now),
                        )
                        base.copy(text = base.text.orEmpty() + data.string("delta").orEmpty())
                    }
                    else -> {
                        val base = existing ?: ContentPartDto(
                            type = kind,
                            text = "",
                            ordinal = ordinal,
                            time = PartTime(created = now),
                        )
                        base.copy(
                            text = data.string("text") ?: base.text.orEmpty(),
                            time = (base.time ?: PartTime(created = now)).copy(completed = now),
                        )
                    }
                }
                val content = message.content.toMutableList()
                if (existingIndex >= 0) content[existingIndex] = updatedPart else content += updatedPart
                map[id] = message.copy(content = content)
                return map
            }

            "session.tool.input.started" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                val name = data.string("name") ?: "tool"
                val map = ensureMessage(live, id, now)
                val message = map[id] ?: return live
                val content = message.content.toMutableList()
                val index = content.indexOfFirst { it.type == "tool" && it.id == toolId }
                val part = ContentPartDto(
                    type = "tool",
                    id = toolId,
                    name = name,
                    executed = false,
                    state = ToolStateDto(status = "streaming", input = JsonPrimitive("")),
                    time = PartTime(created = now),
                )
                if (index >= 0) content[index] = content[index].copy(name = name) else content += part
                map[id] = message.copy(content = content)
                return map
            }

            "session.tool.input.delta" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                val delta = data.string("delta").orEmpty()
                return updateTool(live, id, toolId) { part ->
                    val old = part.state?.input.asStringOrNull().orEmpty()
                    part.copy(state = part.state?.copy(input = JsonPrimitive(old + delta)))
                }
            }

            "session.tool.input.ended" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                val text = data.string("text").orEmpty()
                return updateTool(live, id, toolId) { part ->
                    part.copy(state = part.state?.copy(input = JsonPrimitive(text)))
                }
            }

            "session.tool.called" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                val map = ensureMessage(live, id, now)
                val message = map[id] ?: return live
                val content = message.content.toMutableList()
                val index = content.indexOfFirst { it.type == "tool" && it.id == toolId }
                val input = data["input"] ?: JsonObject(emptyMap())
                val executed = data["executed"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true
                val old = content.getOrNull(index)
                val newState = ToolStateDto(
                    status = "running",
                    input = input,
                    metadata = JsonObject(emptyMap()),
                )
                val part = (old ?: ContentPartDto(type = "tool", id = toolId, name = "tool", time = PartTime(created = now))).copy(
                    executed = executed,
                    state = newState,
                )
                if (index >= 0) content[index] = part else content += part
                map[id] = message.copy(content = content)
                return map
            }

            "session.tool.progress" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                val metadata = data["metadata"]
                return updateTool(live, id, toolId) { part ->
                    part.copy(state = part.state?.copy(metadata = metadata ?: part.state.metadata))
                }
            }

            "session.tool.success" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                return finishTool(live, id, toolId, now, failed = false, data = data)
            }

            "session.tool.failed" -> {
                val id = data.string("assistantMessageID") ?: return live
                val toolId = data.string("id") ?: return live
                return finishTool(live, id, toolId, now, failed = true, data = data)
            }

            "session.message.content.updated" -> {
                val id = data.string("messageID") ?: return live
                val message = live[id] ?: return live
                val content = data["content"]?.let {
                    runCatching { json.decodeFromJsonElement(ListSerializer(ContentPartDto.serializer()), it) }.getOrNull()
                } ?: return live
                val map = LinkedHashMap(live)
                map[id] = message.copy(content = content)
                return map
            }

            "session.step.ended" -> {
                val id = data.string("assistantMessageID") ?: return live
                val message = live[id] ?: return live
                val map = LinkedHashMap(live)
                map[id] = message.copy(
                    finish = data.string("finish"),
                    cost = data.double("cost") ?: message.cost,
                    tokens = data["tokens"]?.let { runCatching { json.decodeFromJsonElement(TokenUsage.serializer(), it) }.getOrNull() } ?: message.tokens,
                    time = message.time.copy(completed = now),
                )
                return map
            }

            "session.step.failed" -> {
                val id = data.string("assistantMessageID") ?: return live
                val message = live[id] ?: return live
                val error = data["error"]?.let { runCatching { json.decodeFromJsonElement(StructuredError.serializer(), it) }.getOrNull() }
                val map = LinkedHashMap(live)
                map[id] = message.copy(
                    finish = "error",
                    error = error,
                    time = message.time.copy(completed = now),
                )
                return map
            }

            "session.retry.scheduled" -> {
                val id = data.string("assistantMessageID") ?: return live
                val map = ensureMessage(live, id, now)
                val message = map[id] ?: return live
                val attempt = data.int("attempt") ?: 0
                val error = data["error"]?.let { runCatching { json.decodeFromJsonElement(StructuredError.serializer(), it) }.getOrNull() }
                map[id] = message.copy(retry = RetryInfo(attempt = attempt, at = data.long("at") ?: now, error = error))
                return map
            }

            "session.retry.cleared", "session.retry.started" -> {
                val id = data.string("assistantMessageID") ?: return live
                val message = live[id] ?: return live
                val map = LinkedHashMap(live)
                map[id] = message.copy(retry = null)
                return map
            }
        }
        return live
    }

    private fun ensureMessage(live: Map<String, MessageDto>, id: String, now: Long): LinkedHashMap<String, MessageDto> {
        val map = LinkedHashMap(live)
        if (id !in map) {
            map[id] = MessageDto(id = id, type = "assistant", time = MessageTime(created = now), content = emptyList())
        }
        return map
    }

    private fun updateTool(
        live: Map<String, MessageDto>,
        messageId: String,
        toolId: String,
        transform: (ContentPartDto) -> ContentPartDto,
    ): Map<String, MessageDto> {
        val message = live[messageId] ?: return live
        val index = message.content.indexOfFirst { it.type == "tool" && it.id == toolId }
        if (index < 0) return live
        val content = message.content.toMutableList()
        content[index] = transform(content[index])
        val map = LinkedHashMap(live)
        map[messageId] = message.copy(content = content)
        return map
    }

    private fun finishTool(
        live: Map<String, MessageDto>,
        messageId: String,
        toolId: String,
        now: Long,
        failed: Boolean,
        data: JsonObject,
    ): Map<String, MessageDto> {
        val message = live[messageId] ?: return live
        val index = message.content.indexOfFirst { it.type == "tool" && it.id == toolId }
        if (index < 0) return live
        val part = message.content[index]
        val content = decodeToolContent(data["content"])
        val metadata = data["metadata"]
        val executed = data["executed"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: part.executed
        val oldState = part.state ?: ToolStateDto(status = if (failed) "error" else "completed")
        val error = if (failed) {
            data["error"]?.let { runCatching { json.decodeFromJsonElement(StructuredError.serializer(), it) }.getOrNull() }
                ?: StructuredError(message = "Tool failed")
        } else null
        val updated = part.copy(
            executed = executed,
            state = oldState.copy(
                status = if (failed) "error" else "completed",
                content = content,
                metadata = metadata ?: oldState.metadata,
                error = error,
            ),
            time = (part.time ?: PartTime()).copy(completed = now),
        )
        val list = message.content.toMutableList()
        list[index] = updated
        val map = LinkedHashMap(live)
        map[messageId] = message.copy(content = list)
        return map
    }

    private fun decodeToolContent(element: JsonElement?): List<ToolContentDto> {
        if (element == null || element is JsonNull) return emptyList()
        if (element is JsonArray) {
            return runCatching { json.decodeFromJsonElement(ListSerializer(ToolContentDto.serializer()), element) }.getOrDefault(emptyList())
        }
        return emptyList()
    }

    // ------------------------------------------------------------ tiny JSON accessors

    private fun JsonObject.string(key: String): String? = this[key].asStringOrNull()

    private fun JsonObject.long(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.contentOrNullString()?.toLongOrNull()
    }

    private fun JsonObject.int(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.contentOrNullString()?.toIntOrNull()
    }

    private fun JsonObject.double(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNullString()?.toDoubleOrNull()
    }

    private fun JsonPrimitive.contentOrNullString(): String? = if (this is JsonNull) null else content

    @Suppress("unused")
    private fun JsonObject.first(key: String): String? = firstString(key)
}
