package dev.gunsweat.remoteagent.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.data.ContentPartDto
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.data.ModelRef
import dev.gunsweat.remoteagent.data.ToolStateDto
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.CodeHighlighter
import dev.gunsweat.remoteagent.util.Format
import dev.gunsweat.remoteagent.util.ToolFormat
import dev.gunsweat.remoteagent.util.asObjectOrNull
import dev.gunsweat.remoteagent.util.asStringOrNull
import dev.gunsweat.remoteagent.util.firstString
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A message that is shown on its own. Answers of agents are drawn in ChatItems.kt. */
@Composable
fun MessageItem(message: MessageDto, modifier: Modifier = Modifier) {
    when (message.type) {
        "user" -> UserMessage(message, modifier)
        "shell" -> ShellMessage(message, modifier)
        "system", "synthetic", "skill" -> NoticeMessage(message, modifier)
        "compaction" -> CompactionMessage(message, modifier)
        "idle" -> IdleMessage(message, modifier)
        "agent-switched", "model-switched", "location-switched" -> SwitchNotice(message, modifier)
        else -> Unit
    }
}

@Composable
private fun UserMessage(message: MessageDto, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(message.id) { mutableStateOf(false) }
    var long by remember(message.id) { mutableStateOf(false) }
    Column(
        modifier = modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            color = AppColors.extended.userBubble,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                message.files.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Attach, contentDescription = null, modifier = Modifier.size(15.dp), tint = scheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = file.name ?: "Attachment",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!message.text.isNullOrBlank()) {
                    SelectionContainer {
                        Text(
                            text = message.text.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurface,
                            maxLines = if (expanded) Int.MAX_VALUE else 12,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (it.hasVisualOverflow) long = true },
                        )
                    }
                }
                if (long) {
                    Text(
                        text = if (expanded) "Show less" else "Show more",
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.primary,
                        modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolDetails(part: ContentPartDto, state: ToolStateDto) {
    val ext = AppColors.extended
    val scheme = MaterialTheme.colorScheme
    val input = state.input
    val inputObject = input.asObjectOrNull()
    val streamingInput = input.asStringOrNull()
    val languageByPath = remember(inputObject) {
        val path = inputObject?.firstString("filePath", "file_path", "path")
        path?.let { CodeHighlighter.languageForFilename(it) }.orEmpty()
    }
    val primary = remember(inputObject) { ToolFormat.primaryBody(part) }
    val secondary = remember(inputObject) { ToolFormat.secondaryBody(part) }

    Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (streamingInput != null && inputObject == null) {
            if (streamingInput.isNotBlank()) {
                CodeBlockView(code = streamingInput, language = "json", showHeader = false)
            } else {
                Text("Waiting for tool input…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (inputObject != null) {
            val consumed = HashSet<String>()
            inputObject.firstString("filePath", "file_path", "path")?.let { path ->
                consumed += listOf("filePath", "file_path", "path")
                ToolField("Path", path, mono = true)
            }
            inputObject.firstString("pattern", "query", "regex")?.let { value ->
                consumed += listOf("pattern", "query", "regex")
                if (primary == null) ToolField("Query", value, mono = true)
            }
            inputObject.firstString("url", "uri")?.let { value ->
                consumed += listOf("url", "uri")
                if (primary == null) ToolField("URL", value, mono = true)
            }
            if (primary != null) {
                consumed += when (primary.first) {
                    "command" -> listOf("command", "cmd", "description")
                    "patch" -> listOf("patchText", "patch")
                    "new", "old" -> listOf("newString", "new_string", "new_str", "oldString", "old_string", "old_str")
                    "content" -> listOf("content")
                    "prompt" -> listOf("prompt", "description")
                    else -> emptyList()
                }
                when (primary.first) {
                    "command" -> CodeBlockView(code = primary.second, language = "bash", showHeader = false)
                    "patch" -> CodeBlockView(code = primary.second, language = "diff", showHeader = false)
                    else -> CodeBlockView(
                        code = primary.second,
                        language = if (languageByPath.isNotBlank() && primary.first == "new") languageByPath else "text",
                        showHeader = false,
                    )
                }
            }
            if (secondary != null && secondary.second.isNotBlank()) {
                Text("Replaced", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                CodeBlockView(code = secondary.second, language = "diff", showHeader = false)
            }
            // Remaining scalar fields (offset, limit, description, etc.)
            val remaining = inputObject.entries.filter { (key, value) ->
                key !in consumed && key !in setOf("timeout", "workdir", "cwd") && value !is JsonObject && value !is kotlinx.serialization.json.JsonArray &&
                    value !is JsonNull && !(value is JsonPrimitive && value.isString && value.content.length > 200)
            }
            if (remaining.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    remaining.take(8).forEach { (key, value) ->
                        val rendered = (value as? JsonPrimitive)?.content ?: value.toString()
                        Row {
                            Text("$key", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
                            Text(
                                text = rendered.take(160),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono, fontSize = 11.5.sp),
                                color = scheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        val output = remember(state.content, state.error, state.status) { ToolFormat.outputText(part) }
        if (output.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SectionLabel("Output")
                ExpandableOutput(output)
            }
        }
        state.error?.let { error ->
            Surface(shape = RoundedCornerShape(9.dp), color = scheme.errorContainer) {
                SelectionContainer {
                    Text(
                        text = error.message.ifBlank { "Tool failed" },
                        modifier = Modifier.padding(9.dp).fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onErrorContainer,
                    )
                }
            }
        }
        if (output.isBlank() && state.error == null && state.status == "running") {
            Text("No output yet.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ToolField(label: String, value: String, mono: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.8.sp)
        SelectionContainer {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = if (mono) AppColors.mono else FontFamily.Default,
                    fontSize = if (mono) 12.sp else 13.sp,
                    lineHeight = 18.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun ExpandableOutput(text: String, modifier: Modifier = Modifier, limit: Int = 1800) {
    val ext = AppColors.extended
    var showAll by remember(text) { mutableStateOf(false) }
    val collapsed = text.length > limit && !showAll
    val shown = if (collapsed) text.take(limit).trimEnd() + "\n…" else text
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = ext.codeBackground,
        border = BorderStroke(1.dp, ext.codeBorder),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            SelectionContainer {
                Text(
                    text = shown,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = AppColors.mono,
                        fontSize = 11.8.sp,
                        lineHeight = 17.5.sp,
                    ),
                    color = ext.codeText,
                )
            }
            if (text.length > limit) {
                TextButton(
                    onClick = { showAll = !showAll },
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = if (showAll) "Show less" else "Show full output (${Format.number(text.length.toLong())} chars)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShellMessage(message: MessageDto, modifier: Modifier = Modifier) {
    val ext = AppColors.extended
    val scheme = MaterialTheme.colorScheme
    val running = message.status == "running"
    val failed = message.status == "timeout" || message.status == "killed" || (message.exit.asStringOrNull()?.toIntOrNull() ?: 0) != 0
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(13.dp),
        color = ext.toolBackground,
        border = BorderStroke(1.dp, if (failed) scheme.error.copy(alpha = 0.4f) else scheme.outlineVariant),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().background(ext.toolHeader).padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Terminal, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text("Shell", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                when {
                    running -> CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = scheme.primary)
                    failed -> Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.error, modifier = Modifier.size(15.dp))
                    else -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ext.success, modifier = Modifier.size(15.dp))
                }
                if (!running && !failed && message.exit.asStringOrNull()?.toIntOrNull() == 0) {
                    Spacer(Modifier.width(5.dp))
                    Text("exit 0", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
            Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer {
                    Text(
                        text = "$ " + message.command.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono, fontSize = 12.5.sp, lineHeight = 18.sp),
                        color = scheme.onSurface,
                    )
                }
                val out = message.output?.output.orEmpty()
                if (out.isNotBlank()) ExpandableOutput(out)
            }
        }
    }
}

@Composable
private fun NoticeMessage(message: MessageDto, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(message.id) { mutableStateOf(false) }
    val label = when (message.type) {
        "system" -> "System"
        "synthetic" -> "System update"
        "skill" -> "Skill activated" + (message.name?.let { " · $it" } ?: "")
        else -> "Notice"
    }
    val text = message.text.orEmpty()
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(11.dp),
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(modifier = Modifier.clickable { expanded = !expanded }.padding(horizontal = 11.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Info, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(7.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (text.isNotBlank()) {
                    Icon(
                        AppIcons.ChevronDown,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp).rotate(if (expanded) 180f else 0f),
                    )
                }
            }
            if (text.isNotBlank()) {
                if (expanded) {
                    Spacer(Modifier.size(7.dp))
                    MarkdownView(text = text, fontSize = 13, textColor = scheme.onSurfaceVariant)
                } else {
                    Spacer(Modifier.size(3.dp))
                    Text(
                        text = Format.firstLine(message.description ?: text, 150),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactionMessage(message: MessageDto, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val running = message.status == "running"
    val failed = message.status == "failed"
    var expanded by remember(message.id) { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (failed) scheme.errorContainer else scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (failed) scheme.error.copy(alpha = 0.35f) else scheme.outlineVariant),
    ) {
        Column(modifier = Modifier.clickable(enabled = !message.summary.isNullOrBlank()) { expanded = !expanded }.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = scheme.primary)
                } else {
                    Icon(AppIcons.Compress, contentDescription = null, tint = if (failed) scheme.error else ext.success, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        running -> "Compacting conversation…"
                        failed -> "Compaction failed"
                        else -> "Conversation compacted"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = if (failed) scheme.onErrorContainer else scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                message.tokens?.let { tokens ->
                    Pill(text = Format.compactTokens(tokens.input + tokens.output) + " tok")
                }
            }
            val summary = message.summary.orEmpty()
            if (failed) {
                message.error?.message?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.size(5.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onErrorContainer)
                }
            } else if (summary.isNotBlank() && expanded) {
                Spacer(Modifier.size(8.dp))
                MarkdownView(text = summary, fontSize = 13, textColor = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun IdleMessage(message: MessageDto, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val failed = message.outcome == "failed" || message.error != null
    val interrupted = message.outcome == "interrupted"
    if (!failed && !interrupted) return
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = if (failed) scheme.errorContainer else scheme.surfaceContainerLow,
            border = BorderStroke(1.dp, if (failed) scheme.error.copy(alpha = 0.3f) else scheme.outlineVariant),
        ) {
            Row(modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (failed) Icons.Default.Warning else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (failed) scheme.error else scheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (failed) "Run failed" + (message.error?.message?.let { ": ${Format.firstLine(it, 100)}" } ?: "") else "Run interrupted",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) scheme.onErrorContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SwitchNotice(message: MessageDto, modifier: Modifier = Modifier) {
    val text = when (message.type) {
        "agent-switched" -> "Agent switched to ${message.text?.ifBlank { null } ?: agentFromMessage(message) ?: "another agent"}"
        "model-switched" -> "Model switched to ${message.model?.id ?: "another model"}"
        "location-switched" -> "Working directory changed"
        else -> null
    } ?: return
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "—  $text  —",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
        )
    }
}

private fun agentFromMessage(message: MessageDto): String? {
    // agent-switched messages store the agent id in the `name`/`text`-like payload; MessageDto's
    // `text` covers variants, `name` is a graceful fallback.
    return message.name?.takeIf { it.isNotBlank() } ?: message.agent?.takeIf { it.isNotBlank() }
}
