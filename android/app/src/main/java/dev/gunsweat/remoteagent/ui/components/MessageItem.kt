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

@Composable
fun MessageItem(
    message: MessageDto,
    modelNames: Map<String, String>,
    agentNames: Map<String, String>,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
) {
    when (message.type) {
        "user" -> UserMessage(message, modifier)
        "assistant" -> AssistantMessage(message, modelNames, agentNames, isStreaming, modifier)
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
    val ext = AppColors.extended
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(start = 44.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            color = ext.userBubble,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp),
            border = BorderStroke(1.dp, ext.userBubbleBorder),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (message.files.isNotEmpty()) {
                    message.files.forEach { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Attach, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = file.name ?: file.uri?.take(48) ?: "Attachment",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (!message.text.isNullOrBlank()) {
                    SelectionContainer {
                        Text(
                            text = message.text.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, end = 2.dp)) {
            if (message.time.created > 0) {
                Text(
                    text = Format.relativeTime(message.time.created),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
                Spacer(Modifier.width(4.dp))
            }
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(message.text.orEmpty()))
                    copied = true
                },
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Default.Check else AppIcons.Copy,
                    contentDescription = "Copy message",
                    tint = if (copied) ext.success else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    message: MessageDto,
    modelNames: Map<String, String>,
    agentNames: Map<String, String>,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
) {
    val ext = AppColors.extended
    val agentLabel = message.agent?.let { agentNames[it] ?: it.replaceFirstChar { ch -> ch.uppercase() } } ?: "Assistant"
    val modelLabel = message.model?.let { ref -> modelNames["${ref.providerID}/${ref.id}"] ?: ref.id } ?: ""
    Column(modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ext.assistantAvatar),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ">_",
                    color = ext.assistantAvatarText,
                    fontFamily = AppColors.mono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = agentLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    if (modelLabel.isNotBlank()) {
                        Text(
                            text = "  $modelLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (isStreaming) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.7.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
            }
            val meta = buildList {
                if (!message.cost.isNullOrZero()) add(Format.cost(message.cost ?: 0.0))
                if (message.time.created > 0) add(Format.relativeTime(message.time.completed ?: message.time.created))
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(text = meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
            }
        }
        Column(modifier = Modifier.padding(start = 34.dp, top = 8.dp)) {
            if (message.content.isEmpty() && message.error == null && message.retry == null) {
                if (isStreaming) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.7.dp, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Thinking…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            message.content.forEachIndexed { index, part ->
                when (part.type) {
                    "reasoning" -> ReasoningBlock(part, message, index)
                    "text" -> if (!part.text.isNullOrBlank()) {
                        MarkdownView(text = part.text.orEmpty().trim('\n'))
                    }
                    "tool" -> ToolCard(part, message, index)
                }
                if (index != message.content.lastIndex) Spacer(Modifier.size(8.dp))
            }
            message.retry?.let { retry ->
                Spacer(Modifier.size(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ext.warningContainer,
                    border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.35f)),
                ) {
                    Row(modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.7.dp, color = ext.warning)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Retrying (attempt ${retry.attempt})" + (retry.error?.message?.let { " · ${Format.firstLine(it, 100)}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.warning,
                        )
                    }
                }
            }
            message.error?.let { error ->
                Spacer(Modifier.size(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                ) {
                    Row(modifier = Modifier.padding(11.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Response failed", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            if (error.message.isNotBlank()) {
                                Spacer(Modifier.size(2.dp))
                                SelectionContainer {
                                    Text(error.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                            }
                        }
                    }
                }
            }
            if (message.finish == "length") {
                Spacer(Modifier.size(6.dp))
                Text("Response hit the output limit.", style = MaterialTheme.typography.labelSmall, color = ext.warning)
            }
        }
    }
}

private fun Double?.isNullOrZero(): Boolean = this == null || this == 0.0

@Composable
private fun ReasoningBlock(part: ContentPartDto, message: MessageDto, index: Int) {
    val ext = AppColors.extended
    val completed = part.time?.completed
    val live = completed == null
    var expanded by remember(message.id, index) { mutableStateOf(live) }
    val durationMs = if (completed != null && part.time?.created != null) completed - part.time.created!! else null
    val title = when {
        live -> "Thinking…"
        durationMs != null && durationMs > 0 -> "Thought for ${Format.duration(durationMs)}"
        else -> "Thought"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ext.reasoningBackground,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.clickable { expanded = !expanded }.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Lightbulb, contentDescription = null, tint = ext.warning, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (live) {
                    CircularProgressIndicator(modifier = Modifier.size(11.dp), strokeWidth = 1.6.dp, color = ext.warning)
                    Spacer(Modifier.width(8.dp))
                }
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = if (expanded) "Collapse thinking" else "Expand thinking",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp).rotate(if (expanded) 180f else 0f),
                )
            }
            if (expanded && !part.text.isNullOrBlank()) {
                Spacer(Modifier.size(8.dp))
                SelectionContainer {
                    Text(
                        text = part.text.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            lineHeight = 20.5.sp,
                            fontStyle = FontStyle.Italic,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun toolBorderColor(status: String, ext: dev.gunsweat.remoteagent.ui.theme.ExtendedColors, scheme: androidx.compose.material3.ColorScheme): Color = when (status) {
    "error" -> scheme.error.copy(alpha = 0.45f)
    "running", "streaming" -> scheme.primary.copy(alpha = 0.35f)
    else -> scheme.outlineVariant
}

private fun toolStatusLabel(status: String): String = when (status) {
    "streaming" -> "Preparing"
    "running" -> "Running"
    "completed" -> "Done"
    "error" -> "Failed"
    else -> status.replaceFirstChar { it.uppercase() }
}

@Composable
private fun ToolCard(part: ContentPartDto, message: MessageDto, index: Int) {
    val ext = AppColors.extended
    val scheme = MaterialTheme.colorScheme
    val state = part.state
    val status = state?.status ?: "running"
    val key = part.id ?: "idx_$index"
    var expanded by remember(message.id, key) { mutableStateOf(false) }
    val summary = remember(part.state?.input, part.state?.status, part.name) { ToolFormat.summary(part) }
    val displayName = remember(part.name) { ToolFormat.displayName(part.name.orEmpty()) }
    val duration = if (part.time?.completed != null && part.time.created != null) part.time.completed!! - part.time.created!! else null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = ext.toolBackground,
        border = BorderStroke(1.dp, toolBorderColor(status, ext, scheme)),
    ) {
        Column(modifier = Modifier.clickable { expanded = !expanded }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ext.toolHeader)
                    .padding(start = 11.dp, end = 7.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (status) {
                    "streaming", "running" -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 1.9.dp, color = scheme.primary)
                    "error" -> Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.error, modifier = Modifier.size(17.dp))
                    else -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ext.success, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = displayName, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = toolStatusLabel(status) + (duration?.let { " · ${Format.duration(it)}" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = when (status) {
                                "error" -> scheme.error
                                "streaming", "running" -> scheme.primary
                                else -> scheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                    if (summary.isNotBlank() && expanded.not()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono, fontSize = 11.5.sp, lineHeight = 16.sp),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = if (expanded) "Collapse tool details" else "Expand tool details",
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),
                )
            }
            if (expanded && state != null) {
                HorizontalDivider(color = scheme.outlineVariant)
                ToolDetails(part = part, state = state)
            }
        }
    }
}

@Composable
private fun ToolDetails(part: ContentPartDto, state: ToolStateDto) {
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
        modifier = modifier.fillMaxWidth().padding(horizontal = 46.dp, vertical = 6.dp),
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
    var expanded by remember(message.id) { mutableStateOf(!running) }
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
