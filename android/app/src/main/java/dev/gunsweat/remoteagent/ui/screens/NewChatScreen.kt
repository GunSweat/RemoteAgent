package dev.gunsweat.remoteagent.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gunsweat.remoteagent.data.agentSource
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.ModelRef
import dev.gunsweat.remoteagent.ui.components.AgentMark
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.Format

/** Write first, everything else is already filled in like in the last chat. */
@Composable
fun NewChatScreen(
    state: AppUiState,
    startProject: String?,
    onClose: () -> Unit,
    onStart: (directory: String, agent: String, model: ModelRef?, text: String, onDone: (Boolean) -> Unit) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val last = remember { state.sessions.maxByOrNull { it.time.updated } }
    val projects = remember(state.projects) {
        state.projects.filter { it.canonical.length > 1 }.sortedByDescending { it.time.active.takeIf { time -> time > 0 } ?: it.time.updated }
    }
    val modes = remember(state.agents) { state.agents.filter { !it.hidden && it.mode != "subagent" && it.id != "claude" } }
    val sources = buildList {
        if (state.agents.any { it.id == "claude" }) add("claude-code" to "Claude Code")
        if (state.agents.any { it.id == "codex" }) add("codex" to "Codex")
        if (modes.isNotEmpty()) add("opencode" to "OpenCode")
    }

    var text by rememberSaveable { mutableStateOf("") }
    var pickedSource by rememberSaveable { mutableStateOf(last?.source) }
    val source = pickedSource?.takeIf { it in sources.map { entry -> entry.first } } ?: sources.firstOrNull()?.first
    var mode by rememberSaveable { mutableStateOf<String?>(null) }
    val currentMode = mode ?: modes.firstOrNull { it.id == "build" }?.id ?: modes.firstOrNull()?.id
    val claudeModes = remember(state.agents) { state.agents.filter { it.id.startsWith("claude:") } }
    // Like the last Claude Code chat, except that skipping all checks has to be chosen each time.
    var claudeMode by rememberSaveable {
        mutableStateOf(state.sessions.filter { it.source == "claude-code" }.maxByOrNull { it.time.updated }?.agent?.takeIf { it != "claude:bypassPermissions" })
    }
    val codexModes = remember(state.agents) { state.agents.filter { it.id.startsWith("codex:") } }
    // The same for Codex and its mode without checks.
    var codexMode by rememberSaveable {
        mutableStateOf(state.sessions.filter { it.source == "codex" }.maxByOrNull { it.time.updated }?.agent?.takeIf { it != "codex:full" })
    }
    var projectId by rememberSaveable { mutableStateOf(startProject ?: last?.projectID) }
    val project = projects.firstOrNull { it.id == projectId } ?: projects.firstOrNull()
    var model by remember(source) { mutableStateOf<ModelRef?>(null) }
    var pickProject by remember { mutableStateOf(false) }
    var pickModel by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(enabled = !busy, onBack = onClose)

    val models = state.models.filter { agentSource(it.providerID) == source }
    Box(modifier = Modifier.fillMaxSize().background(scheme.background).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, enabled = !busy) { Icon(Icons.Default.Close, contentDescription = "Close") }
                Text("New chat", style = MaterialTheme.typography.titleLarge)
            }
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp, max = 300.dp).focusRequester(focus),
                    placeholder = { Text("What should the agent do?", style = MaterialTheme.typography.bodyLarge) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    shape = RoundedCornerShape(22.dp),
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = scheme.surfaceContainer,
                        unfocusedContainerColor = scheme.surfaceContainer,
                        disabledContainerColor = scheme.surfaceContainer,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
                if (sources.isNotEmpty()) {
                    Label("Agent")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        sources.forEach { (id, name) ->
                            val chosen = id == source
                            Surface(
                                onClick = { pickedSource = id },
                                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton; selected = chosen },
                                shape = RoundedCornerShape(18.dp),
                                color = if (chosen) scheme.primaryContainer else scheme.surfaceContainer,
                                border = if (chosen) BorderStroke(2.dp, scheme.primary) else null,
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AgentMark(id, size = 34.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(name, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (source == "opencode" && modes.size > 1) {
                    Row(modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        modes.forEach { FilterChip(selected = it.id == currentMode, onClick = { mode = it.id }, label = { Text(it.name.ifBlank { it.id }) }) }
                    }
                }
                if (source == "claude-code" && claudeModes.isNotEmpty()) {
                    Row(modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        claudeModes.forEach { FilterChip(selected = it.id == claudeMode, onClick = { claudeMode = it.id }, label = { Text(it.name) }) }
                    }
                }
                if (source == "codex" && codexModes.isNotEmpty()) {
                    Row(modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        codexModes.forEach { FilterChip(selected = it.id == codexMode, onClick = { codexMode = it.id }, label = { Text(it.name) }) }
                    }
                }
                Label("Project")
                Choice(
                    title = project?.label ?: "No project found",
                    detail = project?.canonical?.let { Format.shortenPath(it, 44) } ?: "Start an agent in a project on your computer once",
                    enabled = projects.isNotEmpty(),
                ) { pickProject = true }
                Label("Model")
                Choice(
                    title = model?.let { ref -> models.firstOrNull { it.id == ref.id && it.providerID == ref.providerID }?.name ?: ref.id } ?: "Standard",
                    detail = model?.variant ?: if (model == null) "As set up on your computer" else "",
                    enabled = models.isNotEmpty(),
                ) { pickModel = true }
                Spacer(Modifier.height(20.dp))
            }
            Button(
                onClick = {
                    val folder = project?.canonical ?: return@Button
                    busy = true
                    val agent = when (source) {
                        "claude-code" -> claudeMode ?: "claude"
                        "codex" -> codexMode ?: "codex"
                        else -> currentMode.orEmpty()
                    }
                    onStart(folder, agent, model, text.trim()) { started -> if (!started) busy = false }
                },
                enabled = !busy && project != null && source != null && text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (busy) "Starting" else "Start", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
    if (pickProject) ProjectPicker(projects, project?.id, onDismiss = { pickProject = false }) {
        projectId = it?.id
        pickProject = false
    }
    if (pickModel) ModelPicker(models, model, onDismiss = { pickModel = false }) {
        model = it
        pickModel = false
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun Choice(title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainer) {
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(AppIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
