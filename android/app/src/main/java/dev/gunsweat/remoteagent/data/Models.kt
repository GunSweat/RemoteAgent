package dev.gunsweat.remoteagent.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class CacheTokens(val read: Long = 0, val write: Long = 0)

@Serializable
data class TokenUsage(
    val input: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0,
    val cache: CacheTokens = CacheTokens(),
)

@Serializable
data class ServerInfo(
    val version: String = "",
    val pid: Long = 0,
    val hostname: String? = null,
    val urls: List<String> = emptyList(),
    val paths: ServerPaths? = null,
)

@Serializable
data class ServerPaths(val tmp: String = "")

@Serializable
data class ProjectTime(
    val created: Long = 0,
    val updated: Long = 0,
    val active: Long = 0,
)

@Serializable
data class Project(
    val id: String = "",
    val canonical: String = "",
    val vcs: String? = null,
    val name: String? = null,
    val time: ProjectTime = ProjectTime(),
    val sandboxes: List<String> = emptyList(),
)

@Serializable
data class LocationRef(val directory: String = "")

@Serializable
data class SessionTime(
    val created: Long = 0,
    val updated: Long = 0,
    val busy: Long? = null,
    val idle: Long? = null,
    val viewed: Long? = null,
    val archived: Long? = null,
)

@Serializable
data class ModelRef(
    val id: String,
    val providerID: String,
    val variant: String? = null,
)

@Serializable
data class SessionInfo(
    val id: String = "",
    val parentID: String? = null,
    val projectID: String = "",
    val agent: String? = null,
    val model: ModelRef? = null,
    val cost: Double = 0.0,
    val tokens: TokenUsage = TokenUsage(),
    val outcome: String? = null,
    val time: SessionTime = SessionTime(),
    val title: String? = null,
    val location: LocationRef? = null,
    val subpath: String? = null,
    /** Which program the chat belongs to: "opencode", "claude-code" or "codex". */
    val source: String = "opencode",
    /** Open in a terminal on the computer right now. */
    val terminal: Boolean = false,
    val writable: Boolean = true,
) {
    val isOpenCode: Boolean get() = source == "opencode"
    val sourceName: String
        get() = when (source) {
            "opencode" -> "OpenCode"
            "claude-code" -> "Claude Code"
            "codex" -> "Codex"
            else -> source
        }
}

@Serializable
data class CursorInfo(
    val previous: String? = null,
    val next: String? = null,
)

@Serializable
data class SessionsResponse(
    val data: List<SessionInfo> = emptyList(),
    val cursor: CursorInfo? = null,
)

@Serializable
data class MessagesResponse(
    val data: List<MessageDto> = emptyList(),
    val cursor: CursorInfo? = null,
)

@Serializable
data class ActiveSessionsResponse(
    val data: Map<String, SessionActiveState> = emptyMap(),
)

@Serializable
data class SessionActiveState(val type: String = "idle")

@Serializable
data class ApiData<T>(val data: T)

@Serializable
data class ModelVariant(val id: String = "")

@Serializable
data class ModelExperimental(
    val defaultVariant: String? = null,
)

@Serializable
data class ModelLimit(
    val context: Long = 0,
    val output: Long = 0,
)

@Serializable
data class ModelInfo(
    val id: String = "",
    val modelID: String = "",
    val providerID: String = "",
    val name: String = "",
    val type: String = "chat",
    val family: String? = null,
    val variants: List<ModelVariant> = emptyList(),
    val experimental: ModelExperimental? = null,
    val status: String = "active",
    val enabled: Boolean = true,
    val limit: ModelLimit? = null,
) {
    fun ref(variant: String? = null): ModelRef = ModelRef(
        id = id.ifEmpty { modelID },
        providerID = providerID,
        variant = variant ?: experimental?.defaultVariant,
    )
}

@Serializable
data class ModelListResponse(
    val location: LocationRef? = null,
    val data: List<ModelInfo> = emptyList(),
)

@Serializable
data class AgentInfo(
    val id: String = "",
    val name: String = "",
    val description: String? = null,
    val mode: String = "primary",
    val hidden: Boolean = false,
    val color: String? = null,
    val model: ModelRef? = null,
    val source: String? = null,
)

@Serializable
data class AgentListResponse(
    val location: LocationRef? = null,
    val data: List<AgentInfo> = emptyList(),
)

@Serializable
data class CommandInfo(
    val name: String = "",
    val description: String? = null,
)

@Serializable
data class CommandListResponse(
    val location: LocationRef? = null,
    val data: List<CommandInfo> = emptyList(),
)

@Serializable
data class StructuredError(
    val type: String? = null,
    val message: String = "",
    val status: Int? = null,
)

@Serializable
data class MessageTime(
    val created: Long = 0,
    val firstToken: Long? = null,
    val streamed: Long? = null,
    val completed: Long? = null,
)

@Serializable
data class PartTime(
    val created: Long? = null,
    val completed: Long? = null,
)

@Serializable
data class RetryInfo(
    val attempt: Int = 0,
    val at: Long = 0,
    val error: StructuredError? = null,
)

@Serializable
data class ShellOutput(
    val output: String = "",
    val cursor: Long = 0,
    val size: Long = 0,
    val truncated: Boolean = false,
)

@Serializable
data class PromptFile(
    val uri: String? = null,
    val name: String? = null,
    val mime: String? = null,
    val description: String? = null,
)

@Serializable
data class ToolContentDto(
    val type: String = "text",
    val text: String? = null,
    val uri: String? = null,
    val mime: String? = null,
    val name: String? = null,
)

@Serializable
data class ToolStateDto(
    val status: String = "streaming",
    val input: JsonElement? = null,
    val metadata: JsonElement? = null,
    val content: List<ToolContentDto> = emptyList(),
    val error: StructuredError? = null,
    val data: JsonElement? = null,
)

@Serializable
data class ContentPartDto(
    val type: String = "",
    val text: String? = null,
    val id: String? = null,
    val name: String? = null,
    val executed: Boolean? = null,
    val state: ToolStateDto? = null,
    val time: PartTime? = null,
    /** Only used while a response is streaming in this client. */
    val ordinal: Int? = null,
)

@Serializable
data class MessageDto(
    val id: String = "",
    val type: String = "assistant",
    val time: MessageTime = MessageTime(),
    val text: String? = null,
    val description: String? = null,
    val agent: String? = null,
    val model: ModelRef? = null,
    val content: List<ContentPartDto> = emptyList(),
    val outcome: String? = null,
    val error: StructuredError? = null,
    val retry: RetryInfo? = null,
    val finish: String? = null,
    val cost: Double? = null,
    val tokens: TokenUsage? = null,
    val files: List<PromptFile> = emptyList(),
    val command: String? = null,
    val shellID: String? = null,
    val status: String? = null,
    val exit: JsonElement? = null,
    val output: ShellOutput? = null,
    val summary: String? = null,
    val reason: String? = null,
    val skill: String? = null,
    val name: String? = null,
    val previous: JsonElement? = null,
    val location: LocationRef? = null,
) {
    val isLive: Boolean
        get() = time.completed == null && type == "assistant"
}

@Serializable
data class PermissionRequest(
    val id: String = "",
    val sessionID: String = "",
    val action: String = "",
    val resources: List<String> = emptyList(),
    val save: List<String> = emptyList(),
    val metadata: JsonElement? = null,
    val source: JsonElement? = null,
    val message: String? = null,
)

@Serializable
data class PermissionListResponse(
    val location: LocationRef? = null,
    val data: List<PermissionRequest> = emptyList(),
)

@Serializable
data class FormOption(
    val value: String = "",
    val label: String = "",
    val description: String? = null,
)

@Serializable
data class FormField(
    val key: String = "",
    val type: String = "string",
    val title: String? = null,
    val description: String? = null,
    val required: Boolean = false,
    val hidden: Boolean = false,
    val options: List<FormOption> = emptyList(),
    val custom: Boolean = false,
    val placeholder: String? = null,
    val format: String? = null,
    val minLength: Int? = null,
    val maxLength: Int? = null,
    val minimum: JsonElement? = null,
    val maximum: JsonElement? = null,
    @SerialName("default") val defaultValue: JsonElement? = null,
)

@Serializable
data class FormInfo(
    val id: String = "",
    val sessionID: String = "",
    val title: String = "",
    val fields: List<FormField> = emptyList(),
    val metadata: JsonElement? = null,
)

@Serializable
data class FormListResponse(
    val location: LocationRef? = null,
    val data: List<FormInfo> = emptyList(),
)

@Serializable
data class DiffFileInfo(
    val file: String = "",
    val patch: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val status: String = "modified",
)

@Serializable
data class DiffResponse(val data: List<DiffFileInfo> = emptyList())

@Serializable
data class FsEntry(
    val path: String = "",
    val type: String = "file",
)

@Serializable
data class FsListResponse(
    val location: LocationRef? = null,
    val data: List<FsEntry> = emptyList(),
)

@Serializable
data class InboxInfo(
    val id: String = "",
    val type: String = "user",
    val time: MessageTime = MessageTime(),
)

@Serializable
data class InboxResponse(val data: List<InboxInfo> = emptyList())

@Serializable
data class PairingTokenResponse(val token: String = "")

@Serializable
data class ApiErrorBody(
    val message: String? = null,
    @SerialName("_tag") val tag: String? = null,
    val error: ApiErrorBody? = null,
)

/**
 * The agent a model or mode belongs to. Claude Code and Codex name themselves;
 * everything else is a model provider of OpenCode.
 */
fun agentSource(provider: String): String = if (provider == "claude-code" || provider == "codex") provider else "opencode"
