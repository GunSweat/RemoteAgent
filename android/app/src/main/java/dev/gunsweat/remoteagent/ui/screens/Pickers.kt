package dev.gunsweat.remoteagent.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gunsweat.remoteagent.data.agentSource
import dev.gunsweat.remoteagent.data.AgentInfo
import dev.gunsweat.remoteagent.data.ModelInfo
import dev.gunsweat.remoteagent.data.ModelRef
import dev.gunsweat.remoteagent.data.Project
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.Format

val Project.label: String get() = name?.takeIf { it.isNotBlank() } ?: Format.projectName(canonical)

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Clear, contentDescription = "Clear") }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHigh,
            unfocusedContainerColor = scheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** A list in a sheet from the bottom, with a search field when it is long. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> PickerSheet(
    title: String,
    entries: List<T>,
    key: (T) -> String,
    matches: (T, String) -> Boolean,
    onDismiss: () -> Unit,
    empty: String,
    row: @Composable (T) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(entries, query) { entries.filter { query.isBlank() || matches(it, query.trim().lowercase()) } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.size(12.dp))
        if (entries.size > 8) {
            SearchField(query, { query = it }, "Search", Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.size(8.dp))
        }
        LazyColumn(modifier = Modifier.heightIn(max = 520.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (shown.isEmpty()) item {
                Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
            }
            items(shown, key = key) { row(it) }
        }
    }
}

@Composable
private fun PickerRow(title: String, detail: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (selected) scheme.primary else scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (selected) scheme.primary else scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Default.Check, contentDescription = "Selected", tint = scheme.primary, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun ProjectPicker(projects: List<Project>, selected: String?, allLabel: String? = null, onDismiss: () -> Unit, onPick: (Project?) -> Unit) {
    val entries: List<Project?> = if (allLabel != null) listOf<Project?>(null) + projects else projects
    PickerSheet(
        title = "Project",
        entries = entries,
        key = { it?.id ?: "all" },
        matches = { project, query -> project != null && (query in project.label.lowercase() || query in project.canonical.lowercase()) },
        onDismiss = onDismiss,
        empty = "No project found",
    ) { project ->
        PickerRow(
            title = project?.label ?: allLabel.orEmpty(),
            detail = project?.canonical?.let { Format.shortenPath(it, 46) }.orEmpty(),
            selected = project?.id == selected,
            icon = AppIcons.Folder,
        ) { onPick(project) }
    }
}

@Composable
fun AgentPicker(agents: List<AgentInfo>, selected: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    PickerSheet(
        title = "Mode",
        entries = agents,
        key = { it.id },
        matches = { agent, query -> query in agent.name.lowercase() },
        onDismiss = onDismiss,
        empty = "Nothing found",
    ) { agent ->
        PickerRow(agent.name.ifBlank { agent.id }, Format.firstLine(agent.description, 90), agent.id == selected) { onPick(agent.id) }
    }
}

@Composable
fun ModelPicker(models: List<ModelInfo>, current: ModelRef?, onDismiss: () -> Unit, onPick: (ModelRef) -> Unit) {
    val entries = remember(models) {
        models.filter { it.enabled && (it.type.isBlank() || it.type == "chat") }
            .distinctBy { "${it.providerID}/${it.id}" }
            .sortedWith(compareBy({ !(it.id == current?.id && it.providerID == current.providerID) }, { it.providerID }, { it.name.lowercase() }))
    }
    PickerSheet(
        title = "Model",
        entries = entries,
        key = { "${it.providerID}/${it.id}" },
        matches = { model, query -> query in model.name.lowercase() || query in model.id.lowercase() || query in model.providerID.lowercase() },
        onDismiss = onDismiss,
        empty = if (models.isEmpty()) "The models are still loading" else "No model found",
    ) { model ->
        val same = model.id == current?.id && model.providerID == current.providerID
        PickerRow(model.name.ifBlank { model.id }, if (agentSource(model.providerID) != "opencode") "" else model.providerID, same) { onPick(model.ref()) }
        val variants = model.variants.map { it.id }.filter { it.isNotBlank() }
        if (variants.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                variants.forEach { variant ->
                    FilterChip(selected = same && current.variant == variant, onClick = { onPick(model.ref(variant)) }, label = { Text(variant) })
                }
            }
        }
    }
}

/** What can be done with a chat. The same everywhere. */
class ChatActions(
    val rename: (String, String) -> Unit,
    val archive: (String) -> Unit,
    val delete: (String) -> Unit,
    val fork: (String) -> Unit,
    val compact: (String) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMenu(session: SessionInfo, actions: ChatActions, onDismiss: () -> Unit, extra: @Composable () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val title = session.title?.takeIf { it.isNotBlank() } ?: "New chat"
    when {
        renaming -> {
            var name by remember { mutableStateOf(title) }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Rename chat") },
                text = { OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
                confirmButton = {
                    TextButton(onClick = { actions.rename(session.id, name); onDismiss() }, enabled = name.isNotBlank()) { Text("Rename") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }
        deleting -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete this chat?") },
            text = { Text("“$title” is deleted on your computer too. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { actions.delete(session.id); onDismiss() }) { Text("Delete", color = scheme.error) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        else -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = scheme.surfaceContainerLow,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
            Spacer(Modifier.size(8.dp))
            extra()
            MenuRow(Icons.Default.Edit, "Rename") { renaming = true }
            if (session.isOpenCode) {
                MenuRow(AppIcons.Fork, "Make a copy") { actions.fork(session.id); onDismiss() }
                MenuRow(AppIcons.Compress, "Summarize to free up space") { actions.compact(session.id); onDismiss() }
            }
            MenuRow(AppIcons.Archive, if (session.isOpenCode) "Archive" else "Remove from this list") { actions.archive(session.id); onDismiss() }
            if (session.isOpenCode) MenuRow(Icons.Default.Delete, "Delete", scheme.error) { deleting = true }
            Spacer(Modifier.navigationBarsPadding().size(12.dp))
        }
    }
}

@Composable
fun MenuRow(icon: ImageVector, text: String, color: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 54.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}
