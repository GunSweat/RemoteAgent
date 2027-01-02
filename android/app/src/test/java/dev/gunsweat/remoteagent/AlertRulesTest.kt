package dev.gunsweat.remoteagent

import dev.gunsweat.remoteagent.data.EventDto
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.data.PermissionRequest
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.notify.Alert
import dev.gunsweat.remoteagent.notify.AlertAction
import dev.gunsweat.remoteagent.notify.AlertKind
import dev.gunsweat.remoteagent.notify.AlertRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertRulesTest {
    private val rules = AlertRules()

    private fun event(type: String, data: String) =
        rules.event(EventDto(type = type, data = Json.parseToJsonElement(data).jsonObject))

    private fun shown(actions: List<AlertAction>) = actions.filterIsInstance<AlertAction.Show>().map { it.alert }
    private fun cancelled(actions: List<AlertAction>) = actions.filterIsInstance<AlertAction.Cancel>().map { it.key }

    private fun ask(id: String = "p1", session: String = "s1", command: String = "ls") =
        PermissionRequest(id = id, sessionID = session, action = "Bash", resources = listOf(command))

    private fun permissionEvent(metadata: String = """{"command":"ls"}""", resource: String = "ls"): Alert {
        // The same request is only alerted once, so a test can ask twice.
        event("permission.replied", """{"requestID":"p1"}""")
        return shown(event("permission.asked", """{"id":"p1","sessionID":"s1","action":"Bash","resources":["$resource"],"metadata":$metadata}""")).single()
    }

    @Test
    fun aPermissionRequestAlertsAndCanBeAllowed() {
        val alert = permissionEvent()
        assertEquals(AlertKind.PERMISSION, alert.kind)
        assertEquals("ask:p1", alert.key)
        assertEquals("s1", alert.sessionID)
        assertEquals("p1", alert.requestID)
        assertEquals("Bash: ls", alert.text)
        assertEquals(true, alert.canAllow)
    }

    @Test
    fun noAllowButtonWhenTheRequestIsTooLongToShow() {
        assertEquals(false, permissionEvent(resource = "x".repeat(400)).canAllow)
        assertEquals(false, permissionEvent(resource = "a\\nb\\nc\\nd\\ne\\nf\\ng").canAllow)
    }

    @Test
    fun noAllowButtonWhenTheAlertCannotShowWhatChanges() {
        assertEquals(false, permissionEvent("""{"file_path":"/a","content":"new text"}""", "/a").canAllow)
        assertEquals(false, permissionEvent("""{"file_path":"/a","old_string":"a","new_string":"b"}""", "/a").canAllow)
        // Older Claude Code relays cut text instead of the real input.
        assertEquals(false, permissionEvent("""{"input":"rm -rf /tmp/so"}""", "rm -rf /tmp/so").canAllow)
    }

    @Test
    fun noAllowButtonWhenSomethingOfTheRequestIsNotShown() {
        assertEquals(false, permissionEvent("""{"command":"ls","dangerouslyDisableSandbox":true}""").canAllow)
        assertEquals(false, permissionEvent("""{"path":"/a","recursive":true}""", "/a").canAllow)
        assertEquals(false, permissionEvent("""{"path":"/a","pattern":"secret"}""", "/a").canAllow)
        // Notes about the command change nothing about what it does.
        assertEquals(true, permissionEvent("""{"command":"ls","description":"List files","timeout":5000}""").canAllow)
    }

    @Test
    fun noAllowButtonWhenAPopUpWouldCutTheRequestOff() {
        assertEquals(false, permissionEvent(resource = "x".repeat(100), metadata = "null").canAllow)
        assertEquals(false, permissionEvent(resource = "ls\\nrm a", metadata = "null").canAllow)
    }

    @Test
    fun anAnswerElsewhereRemovesTheAlert() {
        permissionEvent()
        assertEquals(listOf("ask:p1"), cancelled(event("permission.replied", """{"requestID":"p1","sessionID":"s1"}""")))
    }

    @Test
    fun aQuestionAlertsAndDisappearsWhenAnswered() {
        val alert = shown(event("form.created", """{"form":{"id":"f1","sessionID":"s1","title":"Which database?"}}""")).single()
        assertEquals(AlertKind.QUESTION, alert.kind)
        assertEquals("Which database?", alert.text)
        assertEquals(listOf("ask:f1"), cancelled(event("form.cancelled", """{"id":"f1"}""")))
    }

    @Test
    fun aFinishedRunAlertsOnce() {
        event("session.execution.started", """{"sessionID":"s1"}""")
        val alert = shown(event("session.execution.succeeded", """{"sessionID":"s1"}""")).single()
        assertEquals(AlertKind.DONE, alert.kind)
        assertEquals("done:s1", alert.key)
        assertEquals(emptyList<Alert>(), shown(event("session.idle", """{"sessionID":"s1"}""")))
        assertEquals(emptyList<Alert>(), shown(event("session.status", """{"sessionID":"s1","status":{"type":"idle"}}""")))
    }

    @Test
    fun idleWithoutARunIsSilent() {
        assertEquals(emptyList<Alert>(), shown(event("session.idle", """{"sessionID":"s1"}""")))
    }

    @Test
    fun aNewRunRemovesTheFinishedAlert() {
        event("session.status", """{"sessionID":"s1","status":{"type":"busy"}}""")
        event("session.idle", """{"sessionID":"s1"}""")
        assertEquals(listOf("done:s1"), cancelled(event("session.execution.started", """{"sessionID":"s1"}""")))
    }

    @Test
    fun aFailedRunAlertsWithTheReason() {
        event("session.execution.started", """{"sessionID":"s1"}""")
        val alert = shown(event("session.execution.failed", """{"sessionID":"s1","error":{"message":"No credit"}}""")).single()
        assertEquals(AlertKind.FAILED, alert.kind)
        assertEquals("No credit", alert.text)
        assertEquals(emptyList<Alert>(), shown(event("session.idle", """{"sessionID":"s1"}""")))
    }

    @Test
    fun aRunYouStoppedIsSilent() {
        event("session.execution.started", """{"sessionID":"s1"}""")
        val actions = event("session.execution.interrupted", """{"sessionID":"s1"}""")
        assertEquals(emptyList<Alert>(), shown(actions))
        assertEquals(listOf("done:s1"), cancelled(actions))
    }

    @Test
    fun catchingUpShowsWhatWasMissedAndRemovesWhatWasAnswered() {
        permissionEvent()
        val actions = rules.snapshot(listOf(ask("p2")), emptyList<FormInfo>(), emptySet())
        assertEquals(listOf("ask:p2"), shown(actions).map { it.key })
        assertEquals(listOf("ask:p1"), cancelled(actions))
        assertEquals(emptyList<AlertAction>(), rules.snapshot(listOf(ask("p2")), emptyList(), emptySet()))
    }

    @Test
    fun aFailedCatchUpRemovesNothing() {
        permissionEvent()
        assertEquals(emptyList<AlertAction>(), rules.snapshot(null, null, null))
    }

    @Test
    fun theFirstCatchUpDoesNotReportOldRunsAsFinished() {
        assertEquals(emptyList<AlertAction>(), rules.snapshot(emptyList(), emptyList(), setOf("s1")))
        val alert = shown(rules.snapshot(emptyList(), emptyList(), emptySet())).single()
        assertEquals("done:s1", alert.key)
    }

    @Test
    fun catchUpAsksAboutRunningAndWaitingChats() {
        permissionEvent()
        assertEquals(setOf("s1", "s2"), rules.sessionsToCheck(setOf("s2")))
    }

    @Test
    fun subagentChatsDoNotReportFinishedButStillAskPermission() {
        val child = SessionInfo(id = "s1", parentID = "s0", title = "Child")
        event("session.execution.started", """{"sessionID":"s1"}""")
        val done = shown(event("session.execution.succeeded", """{"sessionID":"s1"}""")).single()
        assertNull(rules.describe(done, child))
        assertEquals("Child", rules.describe(permissionEvent(), child)?.title)
    }

    @Test
    fun theChatNameIsTheTitle() {
        assertEquals("Fix login", rules.describe(permissionEvent(), SessionInfo(id = "s1", title = "Fix login"))?.title)
        assertEquals("Chat", rules.describe(permissionEvent(), null)?.title)
    }
}
