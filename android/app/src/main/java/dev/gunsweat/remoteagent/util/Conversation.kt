package dev.gunsweat.remoteagent.util

import dev.gunsweat.remoteagent.data.ContentPartDto
import dev.gunsweat.remoteagent.data.MessageDto

/** One line of the chat. Agents answer in many small messages, which are brought together here. */
sealed interface ChatItem {
    val key: String

    /** Shown as it is: what the user wrote, notices, shell commands. */
    data class Message(override val key: String, val message: MessageDto) : ChatItem

    data class Words(override val key: String, val text: String) : ChatItem

    /** Everything an agent did between two texts. */
    data class Steps(override val key: String, val steps: List<Step>, val active: Boolean) : ChatItem

    /** An error or a retry. */
    data class Problem(override val key: String, val message: MessageDto) : ChatItem

    /** The agent works, but there is nothing to show yet. */
    data object Working : ChatItem {
        override val key = "working"
    }

    /** End of an answer. */
    data class End(override val key: String, val text: String, val time: Long, val cost: Double) : ChatItem
}

data class Step(val key: String, val part: ContentPartDto) {
    val running: Boolean get() = part.state?.status.let { it == "running" || it == "streaming" }
    val failed: Boolean get() = part.state?.status == "error"
    val thinking: Boolean get() = part.type == "reasoning"
}

object Conversation {
    /** @param messages oldest first */
    fun build(messages: List<MessageDto>, busy: Boolean): List<ChatItem> {
        val items = ArrayList<ChatItem>()
        val steps = ArrayList<Step>()
        var answer: MessageDto? = null
        var words = ""
        var cost = 0.0

        fun closeSteps(active: Boolean = false) {
            if (steps.isNotEmpty()) items += ChatItem.Steps("steps_${steps.first().key}", steps.toList(), active)
            steps.clear()
        }

        fun closeAnswer() {
            closeSteps()
            answer?.let { if (words.isNotEmpty()) items += ChatItem.End("end_${it.id}", words, it.time.completed ?: it.time.created, cost) }
            answer = null
            words = ""
            cost = 0.0
        }

        for (message in messages) {
            if (message.type != "assistant") {
                if (message.type == "idle" && message.outcome == "succeeded" && message.error == null) continue
                closeAnswer()
                items += ChatItem.Message(message.id, message)
                continue
            }
            answer = message
            cost += message.cost ?: 0.0
            message.content.forEachIndexed { index, part ->
                val key = "${message.id}_${part.id ?: index}"
                when (part.type) {
                    "text" -> part.text?.trim('\n')?.takeIf { it.isNotBlank() }?.let {
                        closeSteps()
                        words = it
                        items += ChatItem.Words(key, it)
                    }
                    "tool" -> steps += Step(key, part)
                    "reasoning" -> if (!part.text.isNullOrBlank()) steps += Step(key, part)
                }
            }
            if (message.error != null || message.retry != null) {
                closeSteps()
                items += ChatItem.Problem("problem_${message.id}", message)
            }
        }
        if (!busy) {
            closeAnswer()
        } else if (steps.isNotEmpty()) {
            closeSteps(active = true)
        } else {
            items += ChatItem.Working
        }
        return items
    }

    private enum class Kind(val one: String, val many: String) {
        RUN("ran a command", "ran %d commands"),
        READ("read a file", "read %d files"),
        EDIT("edited a file", "edited %d files"),
        SEARCH("searched once", "searched %d times"),
        WEB("looked something up online", "looked up %d things online"),
        OTHER("did one more step", "did %d more steps"),
    }

    private fun kind(step: Step): Kind = when (ToolFormat.displayName(step.part.name.orEmpty())) {
        "Shell" -> Kind.RUN
        "Read file" -> Kind.READ
        "Write file", "Edit file", "Apply patch" -> Kind.EDIT
        "Search", "Find files", "List" -> Kind.SEARCH
        "Web fetch", "Web search" -> Kind.WEB
        else -> Kind.OTHER
    }

    /** "Ran 3 commands, read a file" */
    fun summary(steps: List<Step>): String {
        val counts = steps.filterNot { it.thinking }.groupingBy(::kind).eachCount()
        if (counts.isEmpty()) return "Thought about it"
        return Kind.entries.mapNotNull { kind -> counts[kind]?.let { if (it == 1) kind.one else kind.many.format(it) } }
            .joinToString(", ")
            .replaceFirstChar { it.uppercase() }
    }
}
