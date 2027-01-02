package dev.gunsweat.remoteagent.data

import dev.gunsweat.remoteagent.platform.deviceName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiException(
    val statusCode: Int,
    message: String,
    val unauthorized: Boolean = statusCode == 401,
) : IOException(message)

@Serializable
data class EventDto(
    val id: String? = null,
    val type: String = "",
    val created: Long? = null,
    val data: JsonObject = JsonObject(emptyMap()),
    val location: JsonElement? = null,
)

sealed interface EventSignal {
    data object Connected : EventSignal
    data class Event(val event: EventDto) : EventSignal
}

data class PromptAttachment(val dataUrl: String, val name: String)

/**
 * Talks to RemoteAgent on the computer, which speaks the OpenCode v2 HTTP API for all agents.
 * The API surface is intentionally small and stable, so plain OkHttp + kotlinx.serialization keeps
 * the APK lean and avoids reflection-heavy networking stacks.
 */
class OpenCodeApi(
    val baseUrl: String,
    private val credential: String? = null,
    private val http: OkHttpClient = defaultHttpClient(),
    /** How long the event stream may stay silent before it counts as dead. 0 waits for ever. */
    eventReadTimeoutSeconds: Long = 0,
) {
    @PublishedApi
    internal val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = false
        coerceInputValues = true
    }

    private val authHeader: String? = credential?.trim()?.takeIf { it.isNotEmpty() }?.let {
        Credentials.basic("opencode", it, Charsets.UTF_8)
    }
    private val sseClient: OkHttpClient = http.newBuilder()
        .readTimeout(eventReadTimeoutSeconds, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // ---------------------------------------------------------------- core transport

    private fun buildUrl(path: String, query: List<Pair<String, String?>>): HttpUrl {
        val base = baseUrl.trimEnd('/') + path
        val builder = base.toHttpUrl().newBuilder()
        for ((key, value) in query) {
            if (value != null) builder.addQueryParameter(key, value)
        }
        return builder.build()
    }

    private fun authorized(builder: Request.Builder): Request.Builder {
        authHeader?.let { builder.header("Authorization", it) }
        builder.header("Accept", "application/json, */*")
        // Tells the computer which agents' models this version can keep apart.
        builder.header("X-Agents", "codex")
        return builder
    }

    private suspend fun execute(
        method: String,
        path: String,
        query: List<Pair<String, String?>> = emptyList(),
        body: JsonElement? = null,
        authenticated: Boolean = true,
        maxResponseBytes: Long? = null,
    ): String = withContext(Dispatchers.IO) {
        val url = buildUrl(path, query)
        val builder = Request.Builder().url(url)
        if (authenticated) authorized(builder)
        val jsonBody = body?.let { json.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON_MEDIA) }
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> if (jsonBody != null) builder.delete(jsonBody) else builder.delete()
            "POST" -> builder.post(jsonBody ?: "{}".toRequestBody(JSON_MEDIA))
            "PUT" -> builder.put(jsonBody ?: "{}".toRequestBody(JSON_MEDIA))
            "PATCH" -> builder.patch(jsonBody ?: "{}".toRequestBody(JSON_MEDIA))
            else -> error("Unsupported method $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            val responseBody = response.body ?: ResponseBody.create(null, ByteArray(0))
            if (!response.isSuccessful) {
                val text = runCatching { responseBody.string() }.getOrDefault("")
                throw errorFrom(response.code, text)
            }
            readBody(responseBody, maxResponseBytes)
        }
    }

    private fun readBody(body: ResponseBody, maxBytes: Long?): String {
        if (maxBytes == null) return body.string()
        val source = body.source()
        source.request(maxBytes + 1)
        val buffer = source.buffer
        val length = minOf(buffer.size, maxBytes)
        return buffer.readUtf8(length)
    }

    private fun errorFrom(code: Int, text: String): ApiException {
        val parsed = runCatching { json.decodeFromString<ApiErrorBody>(text) }.getOrNull()
        val message = parsed?.error?.message ?: parsed?.message
        val fallback = when (code) {
            401 -> "Authentication required"
            403 -> "Request forbidden"
            404 -> "Not found"
            409 -> "Conflict"
            else -> "Server returned HTTP $code"
        }
        val cleaned = message?.takeIf { it.isNotBlank() && it.length < 400 } ?: fallback
        return ApiException(code, cleaned, unauthorized = code == 401)
    }

    private suspend inline fun <reified T> get(
        path: String,
        query: List<Pair<String, String?>> = emptyList(),
    ): T = json.decodeFromString(execute("GET", path, query))

    private suspend fun command(
        method: String,
        path: String,
        body: JsonElement? = null,
        query: List<Pair<String, String?>> = emptyList(),
    ) {
        execute(method, path, query = query, body = body)
    }

    // ---------------------------------------------------------------- server / auth

    suspend fun serverInfo(): ServerInfo = get("/api/info")

    // ---------------------------------------------------------------- projects & sessions

    suspend fun projects(): List<Project> = get("/api/project")

    suspend fun sessions(limit: Int = 500): SessionsResponse = get(
        "/api/session",
        listOf(
            "parentID" to "null",
            "archived" to "false",
            "order" to "desc",
            "limit" to limit.toString(),
        ),
    )

    suspend fun activeSessions(): ActiveSessionsResponse = get("/api/session/active")

    suspend fun session(id: String): ApiData<SessionInfo> = get("/api/session/${enc(id)}")

    suspend fun createSession(
        title: String?,
        agent: String?,
        model: ModelRef?,
        directory: String?,
    ): ApiData<SessionInfo> {
        val payload = buildJsonObject {
            if (!title.isNullOrBlank()) put("title", title.trim())
            if (!agent.isNullOrBlank()) put("agent", agent)
            if (model != null) put("model", modelRefJson(model))
            if (!directory.isNullOrBlank()) put("location", buildJsonObject { put("directory", directory) })
        }
        return json.decodeFromString(execute("POST", "/api/session", body = payload))
    }

    suspend fun updateSession(id: String, title: String? = null, archived: Boolean? = null) {
        val payload = buildJsonObject {
            if (title != null) put("title", title)
            if (archived != null) put("archived", archived)
        }
        command("PATCH", "/api/session/${enc(id)}", payload)
    }

    suspend fun deleteSession(id: String) {
        command("DELETE", "/api/session/${enc(id)}")
    }

    suspend fun forkSession(id: String, before: String? = null): ApiData<SessionInfo> {
        val payload = buildJsonObject { if (before != null) put("before", before) }
        return json.decodeFromString(execute("POST", "/api/session/${enc(id)}/fork", body = payload))
    }

    suspend fun compactSession(id: String) {
        command("POST", "/api/session/${enc(id)}/compact", buildJsonObject { })
    }

    suspend fun messages(
        sessionId: String,
        limit: Int = 40,
        order: String? = "desc",
        cursor: String? = null,
    ): MessagesResponse = get(
        "/api/session/${enc(sessionId)}/message",
        buildList {
            add("limit" to limit.toString())
            if (cursor != null) add("cursor" to cursor) else if (order != null) add("order" to order)
        },
    )

    suspend fun prompt(sessionId: String, text: String, files: List<PromptAttachment> = emptyList()): ApiData<InboxInfo> {
        val payload = buildJsonObject {
            put("text", text)
            if (files.isNotEmpty()) {
                put("files", buildJsonArray {
                    files.forEach { file ->
                        add(buildJsonObject {
                            put("uri", file.dataUrl)
                            put("name", file.name)
                        })
                    }
                })
            }
        }
        return json.decodeFromString(execute("POST", "/api/session/${enc(sessionId)}/prompt", body = payload))
    }

    suspend fun runCommand(sessionId: String, name: String, arguments: String) {
        val payload = buildJsonObject {
            put("name", name)
            put("text", arguments)
        }
        command("POST", "/api/session/${enc(sessionId)}/command", payload)
    }

    suspend fun runSessionShell(sessionId: String, shellCommand: String) {
        command("POST", "/api/session/${enc(sessionId)}/shell", buildJsonObject { put("command", shellCommand) })
    }

    suspend fun interrupt(sessionId: String) {
        command("POST", "/api/session/${enc(sessionId)}/interrupt", buildJsonObject { })
    }

    suspend fun switchAgent(sessionId: String, agent: String) {
        command("POST", "/api/session/${enc(sessionId)}/agent", buildJsonObject { put("agent", agent) })
    }

    suspend fun switchModel(sessionId: String, model: ModelRef) {
        command("POST", "/api/session/${enc(sessionId)}/model", buildJsonObject { put("model", modelRefJson(model)) })
    }

    suspend fun inbox(sessionId: String): InboxResponse = get("/api/session/${enc(sessionId)}/inbox")

    // ---------------------------------------------------------------- metadata

    suspend fun agents(): AgentListResponse = get("/api/agent")

    suspend fun models(): ModelListResponse = get("/api/model")

    suspend fun defaultModel(): ApiData<ModelInfo> = get("/api/model/default")

    suspend fun commands(): CommandListResponse = get("/api/command")

    suspend fun permissions(): PermissionListResponse = get("/api/permission/request")

    suspend fun forms(): FormListResponse = get("/api/form")

    /** Pending permissions are location-scoped; this session-scoped view works from any directory. */
    suspend fun sessionPermissions(sessionId: String): PermissionListResponse =
        get("/api/session/${enc(sessionId)}/permission")

    suspend fun sessionForms(sessionId: String): FormListResponse =
        get("/api/session/${enc(sessionId)}/form")

    suspend fun replyPermission(sessionId: String, requestId: String, decision: String) {
        command(
            "POST",
            "/api/session/${enc(sessionId)}/permission/${enc(requestId)}/reply",
            buildJsonObject { put("decision", decision) },
        )
    }

    suspend fun replyForm(sessionId: String, formId: String, answer: JsonObject) {
        command(
            "POST",
            "/api/session/${enc(sessionId)}/form/${enc(formId)}/reply",
            buildJsonObject { put("answer", answer) },
        )
    }

    // ---------------------------------------------------------------- diffs & files

    suspend fun diff(sessionId: String): DiffResponse = get("/api/session/${enc(sessionId)}/diff")

    suspend fun listFiles(directory: String, path: String = "."): FsListResponse = get(
        "/api/fs/list",
        listOf("location[directory]" to directory, "path" to path),
    )

    suspend fun readFile(directory: String, relativePath: String): String {
        val base = baseUrl.trimEnd('/') + "/api/fs/read"
        val url = base.toHttpUrl().newBuilder()
            .addPathSegments(relativePath.trimStart('/'))
            .addQueryParameter("location[directory]", directory)
            .build()
        val request = authorized(Request.Builder().url(url)).get().build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                val body = response.body ?: ResponseBody.create(null, ByteArray(0))
                if (!response.isSuccessful) {
                    val text = runCatching { body.string() }.getOrDefault("")
                    throw errorFrom(response.code, text)
                }
                if (body.contentLength() > MAX_FILE_BYTES) {
                    throw IOException("File is too large to preview (${body.contentLength()} bytes)")
                }
                readBody(body, MAX_FILE_BYTES)
            }
        }
    }

    // ---------------------------------------------------------------- pairing & realtime

    suspend fun redeemPairing(code: String): String {
        val name = deviceName().filter { it in ' '..'~' }.replaceFirstChar { it.uppercase() }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/auth/connect/${enc(code)}")
            .header("X-Device-Name", name)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw errorFrom(response.code, text)
                json.decodeFromString<PairingTokenResponse>(text).token
            }
        }
    }

    /**
     * Cold flow of Server-Sent Events. Reconnection is handled by the collector so UI can show
     * an accurate live/reconnecting state.
     */
    fun eventStream(): Flow<EventSignal> = callbackFlow {
        val request = authorized(Request.Builder().url("$baseUrl/api/event").header("Accept", "text/event-stream"))
            .get()
            .build()
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                trySend(EventSignal.Connected)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (data.isBlank()) return
                val event = runCatching { json.decodeFromString<EventDto>(data) }.getOrNull() ?: return
                trySend(EventSignal.Event(event))
            }

            override fun onClosed(eventSource: EventSource) {
                close(IOException("Event stream closed"))
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val error = if (response != null) {
                    ApiException(response.code, "Event stream failed (${response.code})", response.code == 401)
                } else {
                    IOException(t?.message ?: "Event stream disconnected", t)
                }
                close(error)
            }
        }
        val source = EventSources.createFactory(sseClient).newEventSource(request, listener)
        awaitClose { source.cancel() }
    }.buffer(Channel.UNLIMITED)

    companion object {
        const val MAX_FILE_BYTES: Long = 768 * 1024
        private const val MAX_UPLOAD_BYTES: Long = 8 * 1024 * 1024
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

        private fun modelRefJson(model: ModelRef): JsonObject = buildJsonObject {
            put("id", model.id)
            put("providerID", model.providerID)
            if (!model.variant.isNullOrBlank()) put("variant", model.variant)
        }

        fun isHttpUrl(raw: String): Boolean = raw.trim().toHttpUrlOrNull() != null

        fun allowedUploadBytes(): Long = MAX_UPLOAD_BYTES
    }
}
