package dev.gunsweat.remoteagent.data

data class ActiveConnection(
    val baseUrl: String,
    val credential: String,
    val serverInfo: ServerInfo,
    val label: String,
)

enum class StreamStatus { IDLE, CONNECTING, LIVE, RECONNECTING, PAUSED }

data class Notice(val id: Long, val text: String)

data class AppUiState(
    val booting: Boolean = true,
    val connecting: Boolean = false,
    val connectError: String? = null,
    val needsPassword: Boolean = false,
    val linkInput: String = "",
    val active: ActiveConnection? = null,
    val recents: List<RecentConnection> = emptyList(),
    val projects: List<Project> = emptyList(),
    val sessions: List<SessionInfo> = emptyList(),
    val activeSessionIds: Set<String> = emptySet(),
    val models: List<ModelInfo> = emptyList(),
    val defaultModel: ModelInfo? = null,
    val agents: List<AgentInfo> = emptyList(),
    val commands: List<CommandInfo> = emptyList(),
    val selectedSessionId: String? = null,
    val currentAgentId: String? = null,
    val currentModel: ModelRef? = null,
    val messages: List<MessageDto> = emptyList(),
    /** Streaming assistant messages keyed by message id; overrides the persisted copy while present. */
    val liveMessages: Map<String, MessageDto> = emptyMap(),
    val olderCursor: String? = null,
    val loadingSession: Boolean = false,
    val loadingOlder: Boolean = false,
    val permissions: List<PermissionRequest> = emptyList(),
    val forms: List<FormInfo> = emptyList(),
    val stream: StreamStatus = StreamStatus.IDLE,
    val retryAt: Long? = null,
    val retryMessage: String? = null,
    val notice: Notice? = null,
    /** A message that could not be sent, to be put back into the text field. */
    val draft: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
) {
    val selectedSession: SessionInfo?
        get() = sessions.firstOrNull { it.id == selectedSessionId }

    val displayMessages: List<MessageDto>
        get() {
            if (liveMessages.isEmpty()) return messages
            val liveIds = liveMessages.keys
            val liveSorted = liveMessages.values.sortedBy { it.time.created }
            if (liveSorted.isEmpty()) return messages
            // Persisted messages are already sorted; merge the (tiny) live list in O(n) instead of
            // sorting the entire conversation on every streamed token.
            val result = ArrayList<MessageDto>(messages.size + liveSorted.size)
            var i = 0
            var j = 0
            while (i < messages.size || j < liveSorted.size) {
                while (i < messages.size && messages[i].id in liveIds) i++
                val persisted = messages.getOrNull(i)
                val live = liveSorted.getOrNull(j)
                when {
                    persisted == null && live == null -> break
                    live == null || (persisted != null && persisted.time.created <= live.time.created) -> {
                        result += persisted!!
                        i++
                    }
                    else -> {
                        result += live
                        j++
                    }
                }
            }
            return result
        }
}
