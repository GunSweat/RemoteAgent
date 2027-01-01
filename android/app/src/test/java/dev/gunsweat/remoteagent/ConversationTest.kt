package dev.gunsweat.remoteagent

import dev.gunsweat.remoteagent.data.ContentPartDto
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.data.SessionTime
import dev.gunsweat.remoteagent.data.ToolStateDto
import dev.gunsweat.remoteagent.util.ChatGroups
import dev.gunsweat.remoteagent.util.ChatItem
import dev.gunsweat.remoteagent.util.Conversation
import dev.gunsweat.remoteagent.util.ToolFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ConversationTest {
    private fun tool(id: String, name: String, status: String = "completed") = ContentPartDto(type = "tool", id = id, name = name, state = ToolStateDto(status = status))
    private fun text(words: String) = ContentPartDto(type = "text", text = words)
    private fun agent(id: String, vararg parts: ContentPartDto) = MessageDto(id = id, type = "assistant", content = parts.toList())
    private val question = MessageDto(id = "u", type = "user", text = "hi")

    @Test
    fun `steps of several messages become one line`() {
        val items = Conversation.build(
            listOf(question, agent("a", text("Looking"), tool("1", "Bash")), agent("b", tool("2", "Bash")), agent("c", tool("3", "Read")), agent("d", text("Done"))),
            busy = false,
        )
        assertEquals(listOf("Message", "Words", "Steps", "Words", "End"), items.map { it::class.simpleName })
        val steps = items[2] as ChatItem.Steps
        assertEquals("Ran 2 commands, read a file", Conversation.summary(steps.steps))
        assertEquals("Done", (items.last() as ChatItem.End).text)
    }

    @Test
    fun `a busy agent is always visible`() {
        assertEquals(ChatItem.Working, Conversation.build(listOf(question), busy = true).last())
        val items = Conversation.build(listOf(question, agent("a", tool("1", "Bash", "running"))), busy = true)
        assertTrue((items.last() as ChatItem.Steps).active)
    }

    @Test
    fun `keys stay unique`() {
        val items = Conversation.build(listOf(question, agent("a", text("x"), tool("1", "Edit"), text("y"), tool("2", "Edit")), question.copy(id = "u2")), busy = true)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test
    fun `plugin tools have a readable name`() {
        assertEquals("Report progress", ToolFormat.displayName("mcp__some-server__report_progress"))
    }

    @Test
    fun `chats that need the user come first`() {
        val day = 86_400_000L
        val today = LocalDate.of(2026, 5, 20)
        val noon = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fun chat(id: String, at: Long) = SessionInfo(id = id, time = SessionTime(updated = at))
        val groups = ChatGroups.build(
            listOf(chat("old", noon - 30 * day), chat("new", noon), chat("ask", noon - 3 * day), chat("run", noon), chat("yesterday", noon - day), chat("week", noon - 4 * day)),
            asking = setOf("ask"), working = setOf("run", "ask"), zone = ZoneOffset.UTC, today = today,
        )
        assertEquals(listOf("Needs you", "Working", "Today", "Yesterday", "This week", "Older"), groups.map { it.title })
        assertEquals(listOf("ask", "run", "new", "yesterday", "week", "old"), groups.flatMap { it.chats }.map { it.id })
    }
}
