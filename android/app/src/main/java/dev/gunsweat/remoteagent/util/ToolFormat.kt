package dev.gunsweat.remoteagent.util

import dev.gunsweat.remoteagent.data.ContentPartDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun JsonElement?.asStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull
}

fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray

fun JsonObject.firstString(vararg keys: String): String? {
    for (key in keys) {
        val value = this[key].asStringOrNull()
        if (!value.isNullOrBlank()) return value
    }
    return null
}

object ToolFormat {
    fun displayName(name: String): String = when (name.lowercase()) {
        "shell", "bash", "execute" -> "Shell"
        "read", "read_file", "readfile" -> "Read file"
        "write", "write_file", "writefile" -> "Write file"
        "edit", "edit_file", "str_replace", "replace" -> "Edit file"
        "apply_patch", "patch" -> "Apply patch"
        "glob", "find_files" -> "Find files"
        "grep", "search", "ripgrep" -> "Search"
        "webfetch", "fetch", "web_fetch" -> "Web fetch"
        "websearch", "web_search" -> "Web search"
        "task", "agent", "subagent" -> "Subagent"
        "todowrite", "todo_write", "todoread" -> "Tasks"
        "question", "ask" -> "Question"
        "skill" -> "Skill"
        "list", "ls" -> "List"
        "lsp", "diagnostics" -> "Diagnostics"
        else -> name.substringAfterLast("__").replace('_', ' ').replaceFirstChar { it.uppercase() }.ifEmpty { "Tool" }
    }

    fun summary(part: ContentPartDto): String {
        val state = part.state ?: return ""
        val input = state.input
        val streaming = input.asStringOrNull()
        if (streaming != null) return Format.firstLine(streaming, 88).ifEmpty { "Preparing call…" }
        val obj = input.asObjectOrNull() ?: return ""
        val name = part.name.orEmpty().lowercase()
        val command = obj.firstString("command", "cmd")
        if (command != null) return "$ " + Format.firstLine(command, 86)
        val path = obj.firstString("filePath", "file_path", "path")
        if (path != null) {
            val extra = obj.firstString("pattern")?.let { " · $it" }.orEmpty()
            return Format.shortenPath(path, 52) + extra
        }
        val pattern = obj.firstString("pattern", "query", "regex")
        if (pattern != null) return Format.firstLine(pattern, 84)
        val url = obj.firstString("url", "uri")
        if (url != null) return Format.firstLine(url, 84)
        val description = obj.firstString("description", "title", "prompt", "name")
        if (description != null) return Format.firstLine(description, 84)
        val first = obj.entries.firstOrNull { it.value.asStringOrNull()?.isNotBlank() == true }
        if (first != null) return "${first.key}: ${Format.firstLine(first.value.asStringOrNull(), 70)}"
        return if (name == "todowrite" && obj["todos"] is JsonArray) "${(obj["todos"] as JsonArray).size} items" else ""
    }

    fun primaryBody(part: ContentPartDto): Pair<String, String>? {
        val obj = part.state?.input.asObjectOrNull() ?: return null
        obj.firstString("command", "cmd")?.let { return "command" to it }
        obj.firstString("patchText", "patch")?.let { return "patch" to it }
        obj.firstString("newString", "new_string", "new_str")?.let { return "new" to it }
        obj.firstString("content")?.let { return "content" to it }
        obj.firstString("prompt")?.let { return "prompt" to it }
        return null
    }

    fun secondaryBody(part: ContentPartDto): Pair<String, String>? {
        val obj = part.state?.input.asObjectOrNull() ?: return null
        obj.firstString("oldString", "old_string", "old_str")?.let { return "old" to it }
        return null
    }

    fun outputText(part: ContentPartDto): String {
        val state = part.state ?: return ""
        val builder = StringBuilder()
        for (content in state.content) {
            val piece = when (content.type) {
                "text" -> content.text.orEmpty()
                "file" -> {
                    val label = content.name ?: content.uri.orEmpty()
                    if (content.mime.orEmpty().startsWith("image/")) "[image: $label]" else "[file: $label]"
                }
                else -> content.text.orEmpty()
            }
            if (piece.isNotEmpty()) {
                if (builder.isNotEmpty()) builder.append("\n")
                builder.append(piece)
            }
        }
        if (builder.isEmpty() && state.error != null) builder.append(state.error.message)
        return builder.toString()
    }
}
