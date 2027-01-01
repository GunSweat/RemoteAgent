package dev.gunsweat.remoteagent.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.gunsweat.remoteagent.data.ActiveSessionsResponse
import dev.gunsweat.remoteagent.data.AgentInfo
import dev.gunsweat.remoteagent.data.ApiData
import dev.gunsweat.remoteagent.data.ApiException
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.ActiveConnection
import dev.gunsweat.remoteagent.data.CommandInfo
import dev.gunsweat.remoteagent.data.ContentPartDto
import dev.gunsweat.remoteagent.data.EventDto
import dev.gunsweat.remoteagent.data.EventSignal
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.data.InboxInfo
import dev.gunsweat.remoteagent.data.LiveReducer
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.data.MessageTime
import dev.gunsweat.remoteagent.data.ModelInfo
import dev.gunsweat.remoteagent.data.ModelRef
import dev.gunsweat.remoteagent.data.Notice
import dev.gunsweat.remoteagent.data.OpenCodeApi
import dev.gunsweat.remoteagent.data.PermissionRequest
import dev.gunsweat.remoteagent.data.Project
import dev.gunsweat.remoteagent.data.PromptAttachment
import dev.gunsweat.remoteagent.data.PromptFile
import dev.gunsweat.remoteagent.data.RecentConnection
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.data.SessionTime
import dev.gunsweat.remoteagent.data.StreamStatus
import dev.gunsweat.remoteagent.data.TokenUsage
import dev.gunsweat.remoteagent.util.LinkParser
import dev.gunsweat.remoteagent.util.ParsedLink
import dev.gunsweat.remoteagent.util.asObjectOrNull
import dev.gunsweat.remoteagent.util.asStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SecureStore(application)
    private val http = OpenCodeApi.defaultHttpClient()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val noticeIds = AtomicLong(0)

    private val _state = MutableStateFlow(
        AppUiState(
            recents = store.loadRecents(),
            themeMode = store.themeMode(),
        ),
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var api: OpenCodeApi? = null
    private var streamJob: Job? = null
    private var refreshAllJob: Job? = null
    private var sessionsJob: Job? = null
    private var messagesJob: Job? = null
    private var olderJob: Job? = null
    private var foreground = true
    private var sessionGeneration = 0L
    private var started = false

    init {
        viewModelScope.launch {
            val recents = _state.value.recents
            val last = recents.firstOrNull()
            if (last != null && last.token.isNotEmpty()) {
                doConnect(rawInput = last.baseUrl, passwordOverride = null, direct = last.baseUrl to last.token, fromAuto = true)
            } else if (last != null) {
                doConnect(rawInput = last.baseUrl, passwordOverride = null, direct = last.baseUrl to "", fromAuto = true)
            } else {
                _state.update { it.copy(booting = false) }
            }
            started = true
        }
    }

    // ------------------------------------------------------------------ connection lifecycle

    fun connect(rawInput: String, password: String? = null) {
        _state.update { it.copy(linkInput = rawInput, connectError = null) }
        viewModelScope.launch {
            doConnect(rawInput, password?.takeIf { it.isNotBlank() }, direct = null, fromAuto = false)
        }
    }

    fun connectRecent(recent: RecentConnection) {
        _state.update { it.copy(linkInput = recent.baseUrl, connectError = null) }
        viewModelScope.launch {
            doConnect(recent.baseUrl, null, direct = recent.baseUrl to recent.token, fromAuto = false)
        }
    }

    fun forgetRecent(baseUrl: String) {
        store.removeRecent(baseUrl)
        _state.update { it.copy(recents = store.loadRecents()) }
    }

    private suspend fun doConnect(
        rawInput: String,
        passwordOverride: String?,
        direct: Pair<String, String>?,
        fromAuto: Boolean,
    ) {
        if (_state.value.connecting) return
        _state.update { it.copy(connecting = true, connectError = null, needsPassword = false, booting = fromAuto && _state.value.active == null) }
        var redeeming = false
        try {
            val baseUrl: String
            val credential: String?
            if (direct != null) {
                baseUrl = direct.first
                credential = direct.second.ifBlank { null }
            } else {
                when (val parsed = LinkParser.parse(rawInput)) {
                    is ParsedLink.Pairing -> {
                        if (isPublicHttp(parsed.baseUrl)) throw IOException("This address is not encrypted. Use the https link from “remoteagent pair”.")
                        redeeming = true
                        val redeemed = OpenCodeApi(parsed.baseUrl, null, http).redeemPairing(parsed.code)
                        baseUrl = parsed.baseUrl
                        credential = redeemed.ifBlank { passwordOverride ?: parsed.fallbackToken }
                        redeeming = false
                    }
                    is ParsedLink.Server -> {
                        baseUrl = parsed.baseUrl
                        credential = passwordOverride ?: parsed.password
                    }
                }
            }

            if (isPublicHttp(baseUrl)) throw IOException("This address is not encrypted. Use the https link from “remoteagent pair”.")

            // Validate credentials and server compatibility before replacing any active state.
            val probeApi = OpenCodeApi(baseUrl, credential, http)
            val info = try {
                probeApi.serverInfo()
            } catch (e: ApiException) {
                if (e.unauthorized && credential == null && !fromAuto) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            booting = false,
                            needsPassword = true,
                            connectError = "This server requires a password. Enter it below, or paste a pairing link from “remoteagent pair”.",
                        )
                    }
                    return
                }
                throw e
            }

            val label = info.hostname?.takeIf { it.isNotBlank() }
                ?: baseUrl.toHttpUrlOrNull()?.host
                ?: baseUrl
            val finalCredential = credential ?: ""
            api = OpenCodeApi(baseUrl, finalCredential, http)
            store.saveRecent(baseUrl, label, finalCredential)
            sessionGeneration++
            cancelSessionJobs()
            refreshAllJob?.cancel()
            _state.update {
                it.copy(
                    booting = false,
                    connecting = false,
                    connectError = null,
                    needsPassword = false,
                    active = ActiveConnection(baseUrl, finalCredential, info, label),
                    recents = store.loadRecents(),
                    projects = emptyList(),
                    sessions = emptyList(),
                    activeSessionIds = emptySet(),
                    models = emptyList(),
                    defaultModel = null,
                    agents = emptyList(),
                    commands = emptyList(),
                    selectedSessionId = null,
                    currentAgentId = null,
                    currentModel = null,
                    messages = emptyList(),
                    liveMessages = emptyMap(),
                    olderCursor = null,
                    loadingSession = false,
                    loadingOlder = false,
                    permissions = emptyList(),
                    forms = emptyList(),
                    stream = StreamStatus.IDLE,
                    retryAt = null,
                    retryMessage = null,
                )
            }
            refreshAll()
            startStream()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val message = when {
                redeeming -> when {
                    t is ApiException && t.unauthorized -> "That pairing link was already used or has expired. Run “remoteagent pair” for a fresh link."
                    t is ApiException && t.statusCode == 404 -> "That pairing link is no longer valid. Run “remoteagent pair” for a fresh link."
                    else -> friendlyError(t)
                }
                direct != null && t is ApiException && t.unauthorized ->
                    "Saved credentials for this server are no longer valid. Paste a fresh pairing link from “remoteagent pair”."
                t is ApiException && t.unauthorized -> "Incorrect password, or the pairing link has expired. Try a fresh link from “remoteagent pair”."
                else -> friendlyError(t)
            }
            _state.update { it.copy(connecting = false, booting = false, connectError = message) }
        }
    }

    fun disconnect() {
        val base = _state.value.active?.baseUrl ?: _state.value.linkInput
        forceDisconnect(message = null, input = base)
    }

    private fun forceDisconnect(message: String?, input: String? = null) {
        api = null
        streamJob?.cancel()
        streamJob = null
        refreshAllJob?.cancel()
        cancelSessionJobs()
        sessionGeneration++
        val previousBase = _state.value.active?.baseUrl
        _state.update {
            it.copy(
                booting = false,
                connecting = false,
                connectError = message,
                needsPassword = false,
                linkInput = input ?: it.linkInput.ifBlank { previousBase.orEmpty() },
                active = null,
                projects = emptyList(),
                sessions = emptyList(),
                activeSessionIds = emptySet(),
                models = emptyList(),
                defaultModel = null,
                agents = emptyList(),
                commands = emptyList(),
                selectedSessionId = null,
                currentAgentId = null,
                currentModel = null,
                messages = emptyList(),
                liveMessages = emptyMap(),
                olderCursor = null,
                loadingSession = false,
                loadingOlder = false,
                permissions = emptyList(),
                forms = emptyList(),
                stream = StreamStatus.IDLE,
                retryAt = null,
                retryMessage = null,
            )
        }
    }

    /** Plain HTTP is fine inside the home network, but not on the internet. */
    private fun isPublicHttp(baseUrl: String): Boolean {
        val url = baseUrl.toHttpUrlOrNull() ?: return false
        val host = url.host
        val private = host == "localhost" || host == "::1" || host.endsWith(".local") || !host.contains('.') && !host.contains(':') ||
            Regex("^(127|10)\\.[0-9.]+$|^(192\\.168|169\\.254)\\.[0-9.]+$|^172\\.(1[6-9]|2[0-9]|3[01])\\.[0-9.]+$|^100\\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\\.[0-9.]+$").matches(host)
        return !url.isHttps && !private
    }

    private fun friendlyError(t: Throwable): String = when (t) {
        is UnknownHostException -> "Can't find that server. Check the address and your connection."
        is ConnectException -> "Connection refused. Make sure “remoteagent” is running on your computer."
        is SocketTimeoutException -> "The server took too long to respond."
        is SSLException -> "Secure connection failed: ${t.message ?: "TLS error"}"
        is ApiException -> when (t.statusCode) {
            404 -> "RemoteAgent was not found at this address."
            403 -> "This server refused the connection (403)."
            else -> t.message ?: "Server error (${t.statusCode})"
        }
        is IOException -> t.message ?: "Network error"
        else -> t.message ?: "Something went wrong"
    }

    // ------------------------------------------------------------------ foreground / realtime

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (!value) {
            streamJob?.cancel()
            streamJob = null
            if (api != null) _state.update { it.copy(stream = StreamStatus.PAUSED) }
        } else {
            if (api != null) {
                startStream()
                refreshSessionsOnly()
                refreshPending()
            }
        }
    }

    private fun startStream() {
        streamJob?.cancel()
        val currentApi = api ?: return
        if (!foreground) return
        val base = currentApi.baseUrl
        streamJob = viewModelScope.launch {
            var attempt = 0
            var wasLive = false
            while (isActive) {
                if (api?.baseUrl != base) break
                if (!wasLive) {
                    _state.update { it.copy(stream = if (attempt == 0) StreamStatus.CONNECTING else StreamStatus.RECONNECTING) }
                }
                try {
                    currentApi.eventStream().collect { signal ->
                        when (signal) {
                            EventSignal.Connected -> {
                                val reconnected = attempt > 0 || wasLive.not() && _state.value.stream == StreamStatus.RECONNECTING
                                attempt = 0
                                wasLive = true
                                _state.update { it.copy(stream = StreamStatus.LIVE, retryAt = null, retryMessage = null) }
                                onStreamConnected(reconnected)
                            }
                            is EventSignal.Event -> handleEvent(signal.event)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    if (t is ApiException && t.unauthorized) {
                        forceDisconnect("This phone is no longer connected. Scan a new code.", input = base)
                        return@launch
                    }
                }
                if (!isActive) break
                wasLive = false
                attempt++
                _state.update { it.copy(stream = StreamStatus.RECONNECTING) }
                val delayMs = minOf(15_000L, 1_000L shl (attempt - 1).coerceIn(0, 4))
                delay(delayMs)
            }
        }
    }

    private fun onStreamConnected(reconnected: Boolean) {
        refreshSessionsOnly()
        refreshPending()
        if (_state.value.selectedSessionId != null) {
            reloadCurrentMessages(clearLive = false, delayMs = 120)
        }
        viewModelScope.launch {
            val currentApi = api ?: return@launch
            safeCall { currentApi.activeSessions() }.onSuccess { response ->
                if (api?.baseUrl != currentApi.baseUrl) return@onSuccess
                _state.update { it.copy(activeSessionIds = response.data.filterValues { it.type == "running" }.keys) }
            }
        }
    }

    private fun handleEvent(event: EventDto) {
        val data = event.data
        when (event.type) {
            "session.status" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                val status = data["status"].asObjectOrNull() ?: return
                when (status["type"].asStringOrNull()) {
                    "busy", "retry" -> {
                        _state.update { it.copy(activeSessionIds = it.activeSessionIds + sid) }
                        if (status["type"].asStringOrNull() == "retry") {
                            val message = status["message"].asStringOrNull() ?: "Retrying request"
                            _state.update { it.copy(retryMessage = message, retryAt = status["next"].asStringOrNull()?.toLongOrNull()) }
                        }
                    }
                    "idle" -> {
                        _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid, retryMessage = null, retryAt = null) }
                    }
                }
            }

            "session.execution.started" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { it.copy(activeSessionIds = it.activeSessionIds + sid, retryMessage = null, retryAt = null) }
                refreshSessionsDebounced()
            }

            "session.execution.succeeded", "session.execution.interrupted" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid, retryMessage = null, retryAt = null) }
                if (sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = true, delayMs = 140)
                refreshSessionsDebounced()
                refreshPending()
            }

            "session.execution.failed" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid, retryMessage = null, retryAt = null) }
                val message = data["error"]?.asObjectOrNull()?.get("message").asStringOrNull()
                if (!message.isNullOrBlank()) showNotice("Run failed: $message")
                if (sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = true, delayMs = 140)
                refreshSessionsDebounced()
                refreshPending()
            }

            "session.idle" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid) }
                if (sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = true, delayMs = 140)
                refreshSessionsDebounced()
                refreshPending()
            }

            "session.step.started", "session.step.first-token", "session.step.streamed", "session.step.ended", "session.step.failed",
            "session.text.started", "session.text.delta", "session.text.ended",
            "session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended",
            "session.tool.input.started", "session.tool.input.delta", "session.tool.input.ended",
            "session.tool.called", "session.tool.durable", "session.tool.progress", "session.tool.success", "session.tool.failed",
            "session.retry.scheduled", "session.retry.cleared", "session.retry.started",
            "session.message.content.updated" -> applyLiveEvent(event)

            // A chat in a terminal went on: its text comes from the computer's chat file.
            "session.messages.changed" -> {
                val sid = data["sessionID"].asStringOrNull()
                if (sid != null && sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = false, delayMs = 60)
            }

            "session.shell.started" -> {
                val sid = data["sessionID"].asStringOrNull()
                if (sid != null) _state.update { it.copy(activeSessionIds = it.activeSessionIds + sid) }
            }
            "session.shell.ended" -> {
                val sid = data["sessionID"].asStringOrNull()
                if (sid != null) {
                    _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid) }
                    if (sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = false, delayMs = 100)
                }
            }

            "session.compaction.started" -> {
                val sid = data["sessionID"].asStringOrNull()
                if (sid != null) _state.update { it.copy(activeSessionIds = it.activeSessionIds + sid) }
            }
            "session.compaction.ended", "session.compaction.failed" -> {
                val sid = data["sessionID"].asStringOrNull()
                if (sid != null) {
                    _state.update { it.copy(activeSessionIds = it.activeSessionIds - sid) }
                    if (sid == _state.value.selectedSessionId) reloadCurrentMessages(clearLive = true, delayMs = 120)
                }
                refreshSessionsDebounced()
            }

            "permission.asked" -> {
                runCatching { json.decodeFromJsonElement(PermissionRequest.serializer(), data) }.getOrNull()?.let { request ->
                    _state.update { s ->
                        s.copy(permissions = s.permissions.filterNot { it.id == request.id } + request)
                    }
                    if (request.sessionID == _state.value.selectedSessionId) Unit
                    else refreshSessionsDebounced()
                }
            }
            "permission.replied" -> {
                val requestId = data["requestID"].asStringOrNull()
                if (requestId != null) _state.update { s -> s.copy(permissions = s.permissions.filterNot { it.id == requestId }) }
            }

            "form.created" -> {
                val formElement = data["form"] ?: data
                runCatching { json.decodeFromJsonElement(FormInfo.serializer(), formElement) }.getOrNull()?.let { form ->
                    _state.update { s -> s.copy(forms = s.forms.filterNot { it.id == form.id } + form) }
                    if (form.sessionID == _state.value.selectedSessionId) Unit
                }
            }
            "form.replied", "form.cancelled" -> {
                val formId = data["id"].asStringOrNull()
                if (formId != null) _state.update { s -> s.copy(forms = s.forms.filterNot { it.id == formId }) }
            }

            "session.agent.selected" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                val agent = data["agent"].asStringOrNull() ?: return
                _state.update { s ->
                    s.copy(
                        sessions = s.sessions.map { if (it.id == sid) it.copy(agent = agent) else it },
                        currentAgentId = if (s.selectedSessionId == sid) agent else s.currentAgentId,
                    )
                }
            }
            "session.model.selected" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                val model = data["model"]?.let { runCatching { json.decodeFromJsonElement(ModelRef.serializer(), it) }.getOrNull() } ?: return
                _state.update { s ->
                    s.copy(
                        sessions = s.sessions.map { if (it.id == sid) it.copy(model = model) else it },
                        currentModel = if (s.selectedSessionId == sid) model else s.currentModel,
                    )
                }
            }
            "session.usage.updated" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                val cost = data["cost"].asStringOrNull()?.toDoubleOrNull()
                val tokens = data["tokens"]?.let { runCatching { json.decodeFromJsonElement(TokenUsage.serializer(), it) }.getOrNull() }
                _state.update { s ->
                    s.copy(sessions = s.sessions.map {
                        if (it.id == sid) it.copy(cost = cost ?: it.cost, tokens = tokens ?: it.tokens) else it
                    })
                }
            }
            "session.renamed" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                val title = data["title"].asStringOrNull() ?: return
                _state.update { s ->
                    s.copy(sessions = s.sessions.map { if (it.id == sid) it.copy(title = title) else it })
                }
            }
            "session.deleted" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { s ->
                    s.copy(
                        sessions = s.sessions.filterNot { it.id == sid },
                        activeSessionIds = s.activeSessionIds - sid,
                    )
                }
                if (_state.value.selectedSessionId == sid) clearSelectedSession()
            }
            "session.archived" -> {
                val sid = data["sessionID"].asStringOrNull() ?: return
                _state.update { s -> s.copy(sessions = s.sessions.filterNot { it.id == sid }) }
                if (_state.value.selectedSessionId == sid) clearSelectedSession()
            }
            "session.created", "session.unarchived", "session.forked" -> refreshSessionsDebounced()
            "session.updated" -> refreshSessionsDebounced()
        }
    }

    private fun applyLiveEvent(event: EventDto) {
        val sid = _state.value.selectedSessionId ?: return
        if (event.data["sessionID"].asStringOrNull() != sid) return
        val current = _state.value
        val messageId = event.data["assistantMessageID"].asStringOrNull()
        var live = current.liveMessages
        if (messageId != null && messageId !in live) {
            val canonical = current.messages.firstOrNull { it.id == messageId }
            if (canonical != null) {
                live = live + (messageId to seedPartOrdinals(canonical))
            }
        }
        _state.update { it.copy(liveMessages = LiveReducer.apply(sid, live, event)) }
    }

    private fun seedPartOrdinals(message: MessageDto): MessageDto {
        val counters = HashMap<String, Int>()
        val seeded = message.content.map { part ->
            if (part.type == "text" || part.type == "reasoning") {
                val ordinal = counters.getOrDefault(part.type, 0)
                counters[part.type] = ordinal + 1
                part.copy(ordinal = ordinal)
            } else part
        }
        return message.copy(content = seeded)
    }

    // ------------------------------------------------------------------ data refresh

    private fun refreshAll() {
        val currentApi = api ?: return
        refreshAllJob?.cancel()
        refreshAllJob = viewModelScope.launch {
            val projectsD = async { safeCall { currentApi.projects() } }
            val sessionsD = async { safeCall { currentApi.sessions() } }
            val activeD = async { safeCall { currentApi.activeSessions() } }
            val agentsD = async { safeCall { currentApi.agents() } }
            val modelsD = async { safeCall { currentApi.models() } }
            val defaultModelD = async { safeCall { currentApi.defaultModel() } }
            val commandsD = async { safeCall { currentApi.commands() } }
            val permissionsD = async { safeCall { currentApi.permissions() } }
            val formsD = async { safeCall { currentApi.forms() } }

            val results = listOf(projectsD, sessionsD, activeD, agentsD, modelsD, defaultModelD, commandsD, permissionsD, formsD)
            val firstFailure = listOf<Result<*>>(projectsD.await(), sessionsD.await(), activeD.await(), agentsD.await(), modelsD.await(), defaultModelD.await(), commandsD.await(), permissionsD.await(), formsD.await())
                .firstOrNull { it.isFailure }?.exceptionOrNull()
            if (firstFailure.isUnauthorized()) {
                forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                return@launch
            }
            val projects = projectsD.await().getOrElse { _state.value.projects }
            val sessions = sessionsD.await().getOrElse { null }
            val active = activeD.await().getOrNull()
            val agents = agentsD.await().getOrNull()?.data ?: _state.value.agents
            val models = modelsD.await().getOrNull()?.data ?: _state.value.models
            val defaultModel = defaultModelD.await().getOrNull()?.data
            val commands = commandsD.await().getOrNull()?.data ?: _state.value.commands
            val permissions = permissionsD.await().getOrNull()?.data ?: _state.value.permissions
            val forms = formsD.await().getOrNull()?.data ?: _state.value.forms
            if (api?.baseUrl != currentApi.baseUrl) return@launch

            _state.update { s ->
                s.copy(
                    projects = projects,
                    sessions = sessions?.data ?: s.sessions,
                    activeSessionIds = active?.data?.filterValues { it.type == "running" }?.keys ?: s.activeSessionIds,
                    agents = agents,
                    models = models,
                    defaultModel = defaultModel ?: s.defaultModel,
                    commands = commands,
                    permissions = permissions,
                    forms = forms,
                )
            }
            // If a session is open without a resolved model/agent, fill it from freshly loaded defaults.
            resolveCurrentSelectionFromDefaults()
            // Active sessions are known now; pick up location-scoped pending permissions/forms.
            refreshPending()
        }
    }

    private fun resolveCurrentSelectionFromDefaults() {
        val current = _state.value
        if (current.selectedSessionId == null) return
        val agent = current.currentAgentId ?: defaultAgentId(current.agents, null)
        val model = current.currentModel ?: current.defaultModel?.ref()
        if (agent != current.currentAgentId || model != current.currentModel) {
            _state.update { it.copy(currentAgentId = agent, currentModel = model) }
        }
    }

    private fun defaultAgentId(agents: List<AgentInfo>, explicit: String?): String? =
        explicit ?: agents.firstOrNull { it.id == "build" }?.id
        ?: agents.firstOrNull { !it.hidden && it.mode != "subagent" }?.id
        ?: agents.firstOrNull()?.id

    private fun refreshSessionsDebounced() {
        sessionsJob?.cancel()
        sessionsJob = viewModelScope.launch {
            delay(260)
            refreshSessionsOnly()
        }
    }

    private fun refreshSessionsOnly() {
        val currentApi = api ?: return
        viewModelScope.launch {
            val result = safeCall { currentApi.sessions() }
            val projectsResult = safeCall { currentApi.projects() }
            result.onSuccess { response ->
                if (api?.baseUrl != currentApi.baseUrl) return@onSuccess
                _state.update { s ->
                    // Preserve locally-known fields the list endpoint may omit (agent/model) when possible.
                    val incoming = response.data.map { fresh ->
                        val old = s.sessions.firstOrNull { it.id == fresh.id }
                        if (old != null) fresh.copy(
                            agent = fresh.agent ?: old.agent,
                            model = fresh.model ?: old.model,
                            title = fresh.title ?: old.title,
                            location = fresh.location ?: old.location,
                        ) else fresh
                    }
                    s.copy(
                        sessions = incoming,
                        projects = projectsResult.getOrNull() ?: s.projects,
                    )
                }
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
            }
        }
    }

    private fun refreshPending() {
        val currentApi = api ?: return
        // Pending permissions/forms are location-scoped on the server. Refresh the server default
        // location plus every active (or open) session so requests in project directories are found.
        val targetIds = (_state.value.activeSessionIds + listOfNotNull(_state.value.selectedSessionId))
            .filter { it.isNotBlank() }
            .take(24)
        viewModelScope.launch {
            val basePermsD = async { safeCall { currentApi.permissions() } }
            val baseFormsD = async { safeCall { currentApi.forms() } }
            val scoped = targetIds.map { id ->
                async {
                    id to (safeCall { currentApi.sessionPermissions(id) } to safeCall { currentApi.sessionForms(id) })
                }
            }
            val fetchedPerms = LinkedHashMap<String, PermissionRequest>()
            val fetchedForms = LinkedHashMap<String, FormInfo>()
            basePermsD.await().getOrNull()?.data?.forEach { fetchedPerms[it.id] = it }
            baseFormsD.await().getOrNull()?.data?.forEach { fetchedForms[it.id] = it }
            for (deferred in scoped) {
                val (_, pair) = deferred.await()
                pair.first.getOrNull()?.data?.forEach { fetchedPerms[it.id] = it }
                pair.second.getOrNull()?.data?.forEach { fetchedForms[it.id] = it }
            }
            if (api?.baseUrl != currentApi.baseUrl) return@launch
            _state.update { s ->
                // Keep live SSE entries outside the refreshed set, replace entries for targets.
                val mergedPerms = LinkedHashMap<String, PermissionRequest>()
                s.permissions.forEach { item -> mergedPerms[item.id] = item }
                targetIds.forEach { id -> mergedPerms.entries.removeAll { it.value.sessionID == id } }
                fetchedPerms.values.forEach { mergedPerms[it.id] = it }

                val mergedForms = LinkedHashMap<String, FormInfo>()
                s.forms.forEach { item -> mergedForms[item.id] = item }
                targetIds.forEach { id -> mergedForms.entries.removeAll { it.value.sessionID == id } }
                fetchedForms.values.forEach { mergedForms[it.id] = it }

                s.copy(
                    permissions = mergedPerms.values.toList(),
                    forms = mergedForms.values.toList(),
                )
            }
        }
    }

    // ------------------------------------------------------------------ sessions

    fun openSession(sessionId: String) {
        if (_state.value.selectedSessionId == sessionId && _state.value.loadingSession) return
        val currentApi = api ?: return
        val existing = _state.value.sessions.firstOrNull { it.id == sessionId }
        sessionGeneration++
        val generation = sessionGeneration
        cancelSessionJobs()
        _state.update {
            it.copy(
                selectedSessionId = sessionId,
                currentAgentId = existing?.agent,
                currentModel = existing?.model,
                messages = emptyList(),
                liveMessages = emptyMap(),
                olderCursor = null,
                loadingSession = true,
                loadingOlder = false,
                retryAt = null,
                retryMessage = null,
            )
        }
        messagesJob = viewModelScope.launch {
            val detailD = async { safeCall { currentApi.session(sessionId) } }
            val messagesD = async { safeCall { currentApi.messages(sessionId, limit = 40, order = "desc", cursor = null) } }
            val detail = detailD.await()
            val messages = messagesD.await()
            if (generation != sessionGeneration) return@launch
            val detailFailure = detail.exceptionOrNull() ?: messages.exceptionOrNull()
            if (detailFailure.isUnauthorized()) {
                forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                return@launch
            }
            val freshSession = detail.getOrNull()?.data
            val response = messages.getOrNull()
            if (response == null) {
                _state.update { it.copy(loadingSession = false) }
                showNotice("Couldn't load messages: ${friendlyError(messages.exceptionOrNull() ?: IOException("Unknown error"))}")
                return@launch
            }
            val ordered = response.data.sortedBy { it.time.created }
            val lastAssistant = ordered.lastOrNull { it.type == "assistant" && it.model != null }
            val current = _state.value
            val resolvedAgent = freshSession?.agent ?: lastAssistant?.agent ?: current.currentAgentId
                ?: defaultAgentId(current.agents, existing?.agent)
            val resolvedModel = freshSession?.model ?: lastAssistant?.model ?: current.currentModel ?: current.defaultModel?.ref()
            _state.update { s ->
                val mergedSession = if (freshSession != null) {
                    freshSession.copy(
                        // session.get omits title on some versions; retain list metadata if missing.
                        title = freshSession.title ?: existing?.title,
                        agent = freshSession.agent ?: existing?.agent,
                        model = freshSession.model ?: existing?.model,
                    )
                } else existing
                val sessions = if (mergedSession != null) {
                    if (s.sessions.any { it.id == sessionId }) s.sessions.map { if (it.id == sessionId) mergedSession else it }
                    else listOf(mergedSession) + s.sessions
                } else s.sessions
                s.copy(
                    sessions = sessions,
                    messages = ordered,
                    liveMessages = emptyMap(),
                    olderCursor = response.cursor?.next,
                    loadingSession = false,
                    currentAgentId = resolvedAgent,
                    currentModel = resolvedModel,
                )
            }
            refreshPending()
        }
    }

    private fun cancelSessionJobs() {
        messagesJob?.cancel()
        olderJob?.cancel()
        messagesJob = null
        olderJob = null
    }

    private fun clearSelectedSession() {
        sessionGeneration++
        cancelSessionJobs()
        _state.update {
            it.copy(
                selectedSessionId = null,
                currentAgentId = null,
                currentModel = null,
                messages = emptyList(),
                liveMessages = emptyMap(),
                olderCursor = null,
                loadingSession = false,
                loadingOlder = false,
                retryAt = null,
                retryMessage = null,
            )
        }
    }

    fun closeSession() {
        clearSelectedSession()
    }

    fun loadOlder() {
        val current = _state.value
        val cursor = current.olderCursor ?: return
        if (current.loadingOlder || current.loadingSession) return
        val sid = current.selectedSessionId ?: return
        val currentApi = api ?: return
        val generation = sessionGeneration
        _state.update { it.copy(loadingOlder = true) }
        olderJob?.cancel()
        olderJob = viewModelScope.launch {
            val result = safeCall { currentApi.messages(sid, limit = 40, cursor = cursor) }
            if (generation != sessionGeneration) return@launch
            result.onSuccess { response ->
                _state.update { s ->
                    val known = s.messages.associateBy { it.id }.toMutableMap()
                    response.data.forEach { known.putIfAbsent(it.id, it) }
                    s.copy(
                        messages = known.values.sortedBy { it.time.created },
                        olderCursor = response.cursor?.next,
                        loadingOlder = false,
                    )
                }
            }.onFailure { t ->
                _state.update { it.copy(loadingOlder = false) }
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Couldn't load older messages: ${friendlyError(t)}")
            }
        }
    }

    private fun reloadCurrentMessages(clearLive: Boolean, delayMs: Long = 0) {
        val current = _state.value
        val sid = current.selectedSessionId ?: return
        val currentApi = api ?: return
        val generation = sessionGeneration
        if (current.loadingSession) return
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            val result = safeCall { currentApi.messages(sid, limit = 40, order = "desc", cursor = null) }
            if (generation != sessionGeneration || _state.value.selectedSessionId != sid) return@launch
            result.onSuccess { response ->
                _state.update { s ->
                    val incoming = response.data
                    val incomingIds = incoming.map { it.id }.toSet()
                    val merged = (s.messages.filter { it.id !in incomingIds } + incoming).sortedBy { it.time.created }
                    val live = if (clearLive && s.activeSessionIds.none { it == sid }) emptyMap()
                    else s.liveMessages.filterKeys { it !in incomingIds }
                    s.copy(
                        messages = merged,
                        liveMessages = live,
                        olderCursor = s.olderCursor ?: response.cursor?.next,
                    )
                }
                resolveCurrentSelectionFromDefaults()
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
            }
        }
    }

    fun refreshNow() {
        refreshSessionsOnly()
        refreshPending()
        if (_state.value.selectedSessionId != null) reloadCurrentMessages(clearLive = false)
    }

    /** Creates a chat and sends the first message. */
    fun startChat(directory: String, agent: String, model: ModelRef?, text: String, onResult: (Boolean) -> Unit) {
        val currentApi = api ?: return onResult(false)
        viewModelScope.launch {
            safeCall {
                // A Claude Code mode is set after the chat exists.
                val mode = agent.takeIf { it.startsWith("claude:") }
                val created = currentApi.createSession(null, if (mode != null) "claude" else agent, model, directory).data
                // Claude Code chats take their model separately.
                if (model != null && !created.isOpenCode) currentApi.switchModel(created.id, model)
                if (mode != null) currentApi.switchAgent(created.id, mode)
                created.copy(model = model ?: created.model, agent = mode ?: created.agent)
            }.onSuccess { session ->
                _state.update { s -> s.copy(sessions = listOf(session) + s.sessions.filterNot { it.id == session.id }) }
                openSession(session.id)
                onResult(true)
                // The message must not be overwritten by the still empty chat.
                messagesJob?.join()
                sendPrompt(text, emptyList()) { _state.update { it.copy(draft = text) } }
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("The chat could not be started: ${friendlyError(t)}")
                onResult(false)
            }
        }
    }

    fun clearDraft() = _state.update { it.copy(draft = null) }

    fun renameSession(sessionId: String, title: String) {
        val currentApi = api ?: return
        if (title.isBlank()) return
        _state.update { s -> s.copy(sessions = s.sessions.map { if (it.id == sessionId) it.copy(title = title.trim()) else it }) }
        viewModelScope.launch {
            safeCall { currentApi.updateSession(sessionId, title = title.trim()) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Rename failed: ${friendlyError(t)}")
                    refreshSessionsOnly()
                }
            }
        }
    }

    fun deleteSession(sessionId: String) {
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.deleteSession(sessionId) }.onSuccess {
                _state.update { s -> s.copy(sessions = s.sessions.filterNot { it.id == sessionId }, activeSessionIds = s.activeSessionIds - sessionId) }
                if (_state.value.selectedSessionId == sessionId) clearSelectedSession()
                showNotice("Chat deleted")
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Delete failed: ${friendlyError(t)}")
            }
        }
    }

    fun archiveSession(sessionId: String) {
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.updateSession(sessionId, archived = true) }.onSuccess {
                _state.update { s -> s.copy(sessions = s.sessions.filterNot { it.id == sessionId }) }
                if (_state.value.selectedSessionId == sessionId) clearSelectedSession()
                showNotice("Chat removed from the list")
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Archive failed: ${friendlyError(t)}")
            }
        }
    }

    fun forkSession(sessionId: String) {
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.forkSession(sessionId) }.onSuccess { response ->
                val forked = response.data
                _state.update { s -> s.copy(sessions = listOf(forked) + s.sessions.filterNot { it.id == forked.id }) }
                openSession(forked.id)
                showNotice("This is the copy")
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Fork failed: ${friendlyError(t)}")
            }
        }
    }

    fun compactSession(sessionId: String) {
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.compactSession(sessionId) }.onSuccess {
                showNotice("Compacting conversation…")
                _state.update { it.copy(activeSessionIds = it.activeSessionIds + sessionId) }
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Compaction failed: ${friendlyError(t)}")
            }
        }
    }

    // ------------------------------------------------------------------ conversation actions

    fun sendPrompt(text: String, attachments: List<PromptAttachment>, onFailure: () -> Unit = {}) {
        val sid = _state.value.selectedSessionId ?: return
        val currentApi = api ?: return
        viewModelScope.launch {
            val result = safeCall { currentApi.prompt(sid, text, attachments) }
            result.onSuccess { response ->
                val inbox: InboxInfo = response.data
                val optimistic = MessageDto(
                    id = inbox.id.ifBlank { "local_${System.currentTimeMillis()}" },
                    type = "user",
                    time = MessageTime(created = inbox.time.created.takeIf { it > 0 } ?: System.currentTimeMillis()),
                    text = text,
                    files = attachments.map { PromptFile(uri = it.name, name = it.name) },
                )
                if (_state.value.selectedSessionId == sid) {
                    _state.update { s ->
                        if (s.messages.any { it.id == optimistic.id } || s.liveMessages.containsKey(optimistic.id)) s
                        else s.copy(messages = (s.messages + optimistic).sortedBy { it.time.created })
                    }
                }
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Couldn't send: ${friendlyError(t)}")
                    onFailure()
                }
            }
        }
    }

    fun sendCommand(name: String, arguments: String, onFailure: () -> Unit = {}) {
        val sid = _state.value.selectedSessionId ?: return
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.runCommand(sid, name, arguments) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Command failed: ${friendlyError(t)}")
                    onFailure()
                }
            }
        }
    }

    fun sendShell(command: String, onFailure: () -> Unit = {}) {
        val sid = _state.value.selectedSessionId ?: return
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.runSessionShell(sid, command) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Shell command failed: ${friendlyError(t)}")
                    onFailure()
                }
            }
        }
    }

    fun stopSession() {
        val sid = _state.value.selectedSessionId ?: return
        val currentApi = api ?: return
        viewModelScope.launch {
            safeCall { currentApi.interrupt(sid) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Couldn't stop: ${friendlyError(t)}")
            }
        }
    }

    fun replyPermission(request: PermissionRequest, decision: String) {
        val currentApi = api ?: return
        _state.update { s -> s.copy(permissions = s.permissions.filterNot { it.id == request.id }) }
        viewModelScope.launch {
            safeCall { currentApi.replyPermission(request.sessionID, request.id, decision) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Permission reply failed: ${friendlyError(t)}")
                    refreshPending()
                }
            }
        }
    }

    fun replyForm(form: FormInfo, answer: JsonObject, onResult: (Boolean) -> Unit) {
        val currentApi = api ?: return onResult(false)
        viewModelScope.launch {
            safeCall { currentApi.replyForm(form.sessionID, form.id, answer) }.onSuccess {
                _state.update { s -> s.copy(forms = s.forms.filterNot { it.id == form.id }) }
                onResult(true)
            }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else showNotice("Couldn't submit answer: ${friendlyError(t)}")
                onResult(false)
            }
        }
    }

    fun switchAgent(agentId: String) {
        val current = _state.value
        val sid = current.selectedSessionId ?: return
        val currentApi = api ?: return
        if (current.currentAgentId == agentId) return
        _state.update { s ->
            s.copy(
                currentAgentId = agentId,
                sessions = s.sessions.map { if (it.id == sid) it.copy(agent = agentId) else it },
            )
        }
        viewModelScope.launch {
            safeCall { currentApi.switchAgent(sid, agentId) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Couldn't switch agent: ${friendlyError(t)}")
                    _state.update { s -> s.copy(currentAgentId = current.currentAgentId) }
                }
            }
        }
    }

    fun switchModel(model: ModelRef) {
        val current = _state.value
        val sid = current.selectedSessionId ?: return
        val currentApi = api ?: return
        if (current.currentModel == model) return
        _state.update { s ->
            s.copy(
                currentModel = model,
                sessions = s.sessions.map { if (it.id == sid) it.copy(model = model) else it },
            )
        }
        viewModelScope.launch {
            safeCall { currentApi.switchModel(sid, model) }.onFailure { t ->
                if (t.isUnauthorized()) forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
                else {
                    showNotice("Couldn't switch model: ${friendlyError(t)}")
                    _state.update { s -> s.copy(currentModel = current.currentModel) }
                }
            }
        }
    }

    // ------------------------------------------------------------------ data helpers for sheets

    suspend fun loadDiff(): Result<List<dev.gunsweat.remoteagent.data.DiffFileInfo>> {
        val sid = _state.value.selectedSessionId ?: return Result.failure(IOException("No chat is open"))
        val currentApi = api ?: return Result.failure(IOException("Not connected"))
        val result = safeCall { currentApi.diff(sid) }
        result.exceptionOrNull()?.takeIf { it.isUnauthorized() }?.let {
            forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
        }
        return result.map { it.data }
    }

    suspend fun listFiles(path: String): Result<dev.gunsweat.remoteagent.data.FsListResponse> {
        val directory = currentLocationDirectory()
        val currentApi = api ?: return Result.failure(IOException("Not connected"))
        val result = safeCall { currentApi.listFiles(directory, path) }
        result.exceptionOrNull()?.takeIf { it.isUnauthorized() }?.let {
            forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
        }
        return result
    }

    suspend fun readFile(relativePath: String): Result<String> {
        val directory = currentLocationDirectory()
        val currentApi = api ?: return Result.failure(IOException("Not connected"))
        val result = safeCall { currentApi.readFile(directory, relativePath) }
        result.exceptionOrNull()?.takeIf { it.isUnauthorized() }?.let {
            forceDisconnect("This phone is no longer connected. Scan a new code.", input = currentApi.baseUrl)
        }
        return result
    }

    private fun currentLocationDirectory(): String {
        val current = _state.value
        val session = current.sessions.firstOrNull { it.id == current.selectedSessionId }
        return session?.location?.directory?.takeIf { it.isNotBlank() }
            ?: current.projects.firstOrNull()?.canonical
            ?: "/"
    }

    // ------------------------------------------------------------------ attachments, theme, notices

    fun readAttachment(uri: Uri, onResult: (Result<PromptAttachment>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    var name = "attachment"
                    var size = -1L
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                        }
                    }
                    if (size > OpenCodeApi.allowedUploadBytes()) {
                        throw IOException("Attachment is too large (max ${OpenCodeApi.allowedUploadBytes() / (1024 * 1024)} MB)")
                    }
                    val bytes = resolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > OpenCodeApi.allowedUploadBytes()) {
                                throw IOException("Attachment is too large (max ${OpenCodeApi.allowedUploadBytes() / (1024 * 1024)} MB)")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: throw IOException("Couldn't read that file")
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    PromptAttachment(dataUrl = "data:$mime;base64,$base64", name = name)
                }
            }
            onResult(result)
        }
    }

    fun cycleTheme() {
        val next = when (_state.value.themeMode) {
            dev.gunsweat.remoteagent.data.ThemeMode.SYSTEM -> dev.gunsweat.remoteagent.data.ThemeMode.DARK
            dev.gunsweat.remoteagent.data.ThemeMode.DARK -> dev.gunsweat.remoteagent.data.ThemeMode.LIGHT
            dev.gunsweat.remoteagent.data.ThemeMode.LIGHT -> dev.gunsweat.remoteagent.data.ThemeMode.SYSTEM
        }
        store.saveThemeMode(next)
        _state.update { it.copy(themeMode = next) }
    }

    fun showNotice(text: String) {
        _state.update { it.copy(notice = Notice(noticeIds.incrementAndGet(), text)) }
    }

    fun clearNotice(id: Long) {
        _state.update { if (it.notice?.id == id) it.copy(notice = null) else it }
    }

    private suspend fun <T> safeCall(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private fun Throwable?.isUnauthorized(): Boolean = this is ApiException && unauthorized
}
