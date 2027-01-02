package dev.gunsweat.remoteagent.notify

import dev.gunsweat.remoteagent.data.EventDto
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.data.PermissionRequest
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.util.asObjectOrNull
import dev.gunsweat.remoteagent.util.asStringOrNull
import kotlinx.serialization.json.Json

enum class AlertKind { PERMISSION, QUESTION, DONE, FAILED }

data class Alert(
    val key: String,
    val kind: AlertKind,
    val sessionID: String,
    val text: String,
    val requestID: String? = null,
    /** Only when the alert shows the whole request, so nobody allows what they cannot see. */
    val canAllow: Boolean = false,
    val title: String = "",
)

sealed interface AlertAction {
    data class Show(val alert: Alert) : AlertAction
    data class Cancel(val key: String) : AlertAction
}

/** A pop-up alert shows about two lines and cuts off the rest. */
private const val MAX_TEXT = 80

/** Fields that only describe a request. Leaving them out hides nothing it does. */
private val harmless = setOf("description", "timeout")

/** Decides which events are worth an alert. Knows nothing about Android. */
class AlertRules {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; coerceInputValues = true }

    /** Open requests that have an alert: request ID to chat ID. */
    private val asking = mutableMapOf<String, String>()

    /** Chats seen working. Only those can finish. */
    private val running = mutableSetOf<String>()

    /** Before the first catch-up nothing is known about runs that are already over. */
    private var caughtUp = false

    fun event(event: EventDto): List<AlertAction> {
        val data = event.data
        val session = data["sessionID"].asStringOrNull()
        return when (event.type) {
            "permission.asked" -> decode<PermissionRequest> { json.decodeFromJsonElement(PermissionRequest.serializer(), data) }
                ?.let(::asked).orEmpty()
            "form.created" -> decode { json.decodeFromJsonElement(FormInfo.serializer(), data["form"] ?: data) }
                ?.let(::asked).orEmpty()
            "permission.replied" -> answered(data["requestID"].asStringOrNull())
            "form.replied", "form.cancelled" -> answered(data["id"].asStringOrNull())
            "session.execution.started" -> started(session)
            "session.status" -> when (data["status"].asObjectOrNull()?.get("type").asStringOrNull()) {
                "busy", "retry" -> started(session)
                "idle" -> finished(session)
                else -> emptyList()
            }
            "session.execution.succeeded", "session.idle" -> finished(session)
            "session.execution.failed" -> failed(session, data["error"].asObjectOrNull()?.get("message").asStringOrNull())
            "session.execution.interrupted", "session.deleted", "session.archived" -> dropped(session)
            else -> emptyList()
        }
    }

    /** The chats a catch-up has to ask about: OpenCode only lists requests per folder. */
    fun sessionsToCheck(active: Set<String>): Set<String> = active + asking.values + running

    /**
     * What is true on the computer after (re)connecting. Null means it could not be loaded,
     * and then nothing is removed on its account.
     */
    fun snapshot(permissions: List<PermissionRequest>?, forms: List<FormInfo>?, active: Set<String>?): List<AlertAction> {
        val actions = mutableListOf<AlertAction>()
        permissions.orEmpty().forEach { actions += asked(it) }
        forms.orEmpty().forEach { actions += asked(it) }
        if (permissions != null && forms != null) {
            val open = permissions.map { it.id } + forms.map { it.id }
            (asking.keys - open.toSet()).forEach { actions += answered(it) }
        }
        if (active != null) {
            if (caughtUp) (running - active).forEach { actions += finished(it) }
            running.clear()
            running += active
            caughtUp = true
        }
        return actions
    }

    /** Puts the chat's name on an alert. Null if this one is not worth showing. */
    fun describe(alert: Alert, session: SessionInfo?): Alert? {
        val done = alert.kind == AlertKind.DONE || alert.kind == AlertKind.FAILED
        // A subagent ending is only a step of its chat. What it asks still needs an answer.
        if (done && session?.parentID != null) return null
        return alert.copy(title = session?.title?.takeIf { it.isNotBlank() } ?: "Chat")
    }

    private inline fun <T> decode(block: () -> T): T? = runCatching(block).getOrNull()

    private fun asked(request: PermissionRequest): List<AlertAction> {
        if (request.id.isEmpty() || asking.put(request.id, request.sessionID) != null) return emptyList()
        val detail = request.resources.joinToString("\n")
        val text = "${request.action}: $detail"
        val input = request.metadata.asObjectOrNull()
        val complete = detail.isNotBlank() && text.length <= MAX_TEXT && '\n' !in text &&
            // Only "input" means an older Claude Code cut the request short.
            input?.keys != setOf("input") &&
            // Everything else the request says has to be in the text.
            input.orEmpty().all { (key, value) -> key in harmless || value.asStringOrNull() in request.resources }
        return listOf(AlertAction.Show(Alert("ask:${request.id}", AlertKind.PERMISSION, request.sessionID, text, request.id, complete)))
    }

    private fun asked(form: FormInfo): List<AlertAction> {
        if (form.id.isEmpty() || asking.put(form.id, form.sessionID) != null) return emptyList()
        val text = form.title.ifBlank { form.fields.firstOrNull()?.title.orEmpty() }.ifBlank { "The agent has a question" }
        return listOf(AlertAction.Show(Alert("ask:${form.id}", AlertKind.QUESTION, form.sessionID, text, form.id)))
    }

    private fun answered(id: String?): List<AlertAction> =
        if (id != null && asking.remove(id) != null) listOf(AlertAction.Cancel("ask:$id")) else emptyList()

    private fun started(session: String?): List<AlertAction> =
        if (session != null && running.add(session)) listOf(AlertAction.Cancel("done:$session")) else emptyList()

    private fun finished(session: String?): List<AlertAction> {
        if (session == null || !running.remove(session)) return emptyList()
        return listOf(AlertAction.Show(Alert("done:$session", AlertKind.DONE, session, "Finished")))
    }

    private fun failed(session: String?, reason: String?): List<AlertAction> {
        if (session == null) return emptyList()
        running.remove(session)
        val text = reason?.takeIf { it.isNotBlank() } ?: "Stopped with an error"
        return listOf(AlertAction.Show(Alert("done:$session", AlertKind.FAILED, session, text)))
    }

    private fun dropped(session: String?): List<AlertAction> {
        if (session == null) return emptyList()
        running.remove(session)
        return listOf(AlertAction.Cancel("done:$session"))
    }
}
