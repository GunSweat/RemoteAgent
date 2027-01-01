package dev.gunsweat.remoteagent.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.ChatItem
import dev.gunsweat.remoteagent.util.Conversation
import dev.gunsweat.remoteagent.util.Format
import dev.gunsweat.remoteagent.util.Step
import dev.gunsweat.remoteagent.util.ToolFormat
import kotlinx.coroutines.delay

@Composable
fun ChatItemView(item: ChatItem, modifier: Modifier = Modifier) {
    when (item) {
        is ChatItem.Message -> MessageItem(item.message, modifier)
        is ChatItem.Words -> MarkdownView(item.text, modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 16)
        is ChatItem.Steps -> StepsView(item, modifier)
        is ChatItem.Problem -> ProblemView(item.message, modifier)
        is ChatItem.End -> EndView(item, modifier)
        ChatItem.Working -> WorkingView(modifier)
    }
}

/** What the agent did, in one line. Tap it to see each step. */
@Composable
private fun StepsView(item: ChatItem.Steps, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val only = item.steps.singleOrNull()
    if (only != null) {
        StepRow(only, modifier.padding(horizontal = 12.dp))
        return
    }
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    val failed = item.steps.count { it.failed }
    val running = item.steps.lastOrNull { it.running }
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = if (expanded) "Hide the steps" else "Show the steps") { expanded = !expanded }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.active) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
            } else {
                Icon(Icons.Default.Check, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.steps.filterNot { it.running }.ifEmpty { null }?.let(Conversation::summary) ?: "Working",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (running != null && !expanded) {
                    Text(
                        text = title(running),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono),
                        color = scheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (failed > 0) {
                Text("$failed failed", style = MaterialTheme.typography.labelMedium, color = scheme.error, modifier = Modifier.padding(horizontal = 8.dp))
            }
            Chevron(expanded)
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(start = 12.dp)) {
                item.steps.forEach { StepRow(it) }
            }
        }
    }
}

@Composable
private fun StepRow(step: Step, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(step.key) { mutableStateOf(false) }
    val part = step.part
    val time = part.time
    val duration = if (time?.completed != null && time.created != null) time.completed!! - time.created!! else 0
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = if (expanded) "Hide details" else "Show details") { expanded = !expanded }
                .heightIn(min = 44.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                step.running -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
                step.failed -> Icon(Icons.Default.Warning, contentDescription = "Failed", tint = scheme.error, modifier = Modifier.size(18.dp))
                else -> Icon(icon(step), contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title(step),
                style = if (step.thinking) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono),
                color = if (step.failed) scheme.error else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (duration >= 1000) {
                Text(Format.duration(duration), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
            }
            Chevron(expanded)
        }
        AnimatedVisibility(visible = expanded) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 10.dp),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surfaceContainer,
            ) {
                val state = part.state
                if (step.thinking) {
                    SelectionContainer(modifier = Modifier.padding(14.dp)) {
                        Text(part.text.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                } else if (state != null) {
                    ToolDetails(part = part, state = state)
                }
            }
        }
    }
}

private fun title(step: Step): String {
    if (step.thinking) return "Thought"
    val name = ToolFormat.displayName(step.part.name.orEmpty())
    val summary = ToolFormat.summary(step.part).removePrefix("$ ")
    return when {
        summary.isBlank() -> name
        name == "Shell" -> summary
        else -> "$name  $summary"
    }
}

private fun icon(step: Step): ImageVector = when {
    step.thinking -> AppIcons.Lightbulb
    else -> when (ToolFormat.displayName(step.part.name.orEmpty())) {
        "Shell" -> AppIcons.Terminal
        "Read file" -> AppIcons.File
        "Write file", "Edit file", "Apply patch" -> Icons.Default.Edit
        "Search", "Find files", "List" -> Icons.Default.Search
        "Web fetch", "Web search" -> AppIcons.Globe
        else -> Icons.Default.Build
    }
}

@Composable
private fun Chevron(expanded: Boolean) {
    Icon(
        AppIcons.ChevronDown,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(start = 6.dp).size(18.dp).rotate(if (expanded) 180f else 0f),
    )
}

@Composable
private fun EndView(item: ChatItem.End, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Row(modifier = modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            clipboard.setText(AnnotatedString(item.text))
            copied = true
        }) {
            Icon(
                imageVector = if (copied) Icons.Default.Check else AppIcons.Copy,
                contentDescription = if (copied) "Copied" else "Copy answer",
                tint = if (copied) AppColors.extended.success else scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        val details = listOf(Format.relativeTime(item.time), Format.cost(item.cost)).filter { it.isNotEmpty() }
        Text(details.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun WorkingView(modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "working")
    Row(modifier = modifier.padding(horizontal = 20.dp, vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i ->
            val alpha by pulse.animateFloat(0.25f, 1f, infiniteRepeatable(tween(600, delayMillis = i * 180), RepeatMode.Reverse), label = "dot$i")
            Box(Modifier.size(8.dp).alpha(alpha).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
private fun ProblemView(message: MessageDto, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val error = message.error
    val color = if (error != null) scheme.errorContainer else AppColors.extended.warningContainer
    val text = error?.message?.ifBlank { "The answer failed" }
        ?: "Trying again (${message.retry?.attempt})" + (message.retry?.error?.message?.let { ": ${Format.firstLine(it, 120)}" } ?: "")
    Surface(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = color) {
        Row(modifier = Modifier.padding(14.dp)) {
            val tint = if (error != null) scheme.error else AppColors.extended.warning
            Icon(Icons.Default.Warning, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp), color = if (error != null) scheme.onErrorContainer else scheme.onSurface)
            }
        }
    }
}
