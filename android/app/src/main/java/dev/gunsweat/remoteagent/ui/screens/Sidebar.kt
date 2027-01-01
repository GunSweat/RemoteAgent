package dev.gunsweat.remoteagent.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollState as rememberHorizontalScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.gunsweat.remoteagent.data.AgentInfo
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.ModelInfo
import dev.gunsweat.remoteagent.data.ModelRef
import dev.gunsweat.remoteagent.data.Project
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.ui.components.ConnectionBadge
import dev.gunsweat.remoteagent.ui.components.LogoMark
import dev.gunsweat.remoteagent.ui.components.Pill
import dev.gunsweat.remoteagent.ui.components.SectionLabel
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.Format
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SidebarContent(
    state: AppUiState,
    onSelectSession: (String) -> Unit,
    onCreateSession: (directory: String, title: String?, agent: String?, onDone: (Boolean) -> Unit) -> Unit,
    onRename: (String, String) -> Unit,
    onArchive: (String) -> Unit,
    onDelete: (String) -> Unit,
    onFork: (String) -> Unit,
    onCompact: (String) -> Unit,
    onRefresh: () -> Unit,
    onCycleTheme: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    var search by rememberSaveable { mutableStateOf("") }
    var showNewSession by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SessionInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionInfo?>(null) }

    val active = state.active
    val filtered = remember(state.sessions, state.projects, search, state.permissions) {
        val query = search.trim().lowercase()
        if (query.isEmpty()) state.sessions
        else state.sessions.filter { session ->
            val project = state.projects.firstOrNull { it.id == session.projectID }
            session.title.orEmpty().lowercase().contains(query) ||
                session.sourceName.lowercase().contains(query) ||
                project?.canonical.orEmpty().lowercase().contains(query) ||
                project?.name.orEmpty().lowercase().contains(query)
        }
    }
    val grouped = remember(filtered, state.projects) {
        val groups = LinkedHashMap<String, MutableList<SessionInfo>>()
        filtered.forEach { session -> groups.getOrPut(session.projectID) { ArrayList() }.add(session) }
        groups.map { (projectId, sessions) ->
            val project = state.projects.firstOrNull { it.id == projectId }
            val fallbackDirectory = sessions.firstOrNull()?.location?.directory.orEmpty()
            val path = project?.canonical?.takeIf { it.isNotBlank() } ?: fallbackDirectory
            SidebarGroup(
                projectId = projectId,
                name = project?.name?.takeIf { it.isNotBlank() }
                    ?: Format.projectName(path).takeIf { it.isNotBlank() && it != "/" }
                    ?: "Server workspace",
                path = path,
                sessions = sessions,
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Brand header
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoMark(size = 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("RemoteAgent", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = active?.let { "${it.label} · v${it.serverInfo.version}" } ?: "Not connected",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ConnectionBadge(state.stream)
        }
        HorizontalDivider(color = scheme.outlineVariant)

        // Search + new session
        Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search sessions", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant.copy(alpha = 0.7f)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear search", modifier = Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    onRefresh()
                    showNewSession = true
                },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New session", style = MaterialTheme.typography.labelLarge)
            }
        }

        // Session groups
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (grouped.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Terminal, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (search.isNotBlank()) "No matching sessions" else "No sessions yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (search.isNotBlank()) "Try a different title or project path."
                        else "Start a new session in one of your server's projects.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 10.dp),
                ) {
                    grouped.forEach { group ->
                        item(key = "group_${group.projectId}") {
                            ProjectHeader(group.name, group.path)
                        }
                        items(group.sessions, key = { it.id }) { session ->
                            SessionRow(
                                session = session,
                                selected = session.id == state.selectedSessionId,
                                running = session.id in state.activeSessionIds,
                                hasPermission = state.permissions.any { it.sessionID == session.id },
                                onClick = { onSelectSession(session.id) },
                                onRename = { renameTarget = session },
                                onArchive = { onArchive(session.id) },
                                onDelete = { deleteTarget = session },
                                onFork = { onFork(session.id) },
                                onCompact = { onCompact(session.id) },
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = scheme.outlineVariant)
        // Footer
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(scheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Cloud, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = active?.baseUrl?.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}${if (it.port != 80 && it.port != 443) ":${it.port}" else ""}" } ?: "",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = active?.serverInfo?.hostname?.takeIf { it.isNotBlank() } ?: "Computer",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                TextButton(
                    onClick = onCycleTheme,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 32.dp),
                ) {
                    Text(themeShort(state.themeMode), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                }
            }
            TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth().height(34.dp)) {
                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Disconnect", style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    if (showNewSession) {
        NewSessionDialog(
            state = state,
            onDismiss = { showNewSession = false },
            onCreate = onCreateSession,
        )
    }
    renameTarget?.let { target ->
        RenameSessionDialog(
            initial = target.title.orEmpty(),
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle ->
                onRename(target.id, newTitle)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = scheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete session?") },
            text = {
                Text(
                    text = "\"${target.title ?: "New session"}\" and its messages will be permanently removed from the server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(target.id)
                    deleteTarget = null
                }) {
                    Text("Delete", color = scheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }
}

private data class SidebarGroup(val projectId: String, val name: String, val path: String, val sessions: List<SessionInfo>)

@Composable
private fun ProjectHeader(name: String, path: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (path.isNotBlank() && path != name) {
                Text(
                    text = Format.shortenPath(path, 48),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SessionRow(
    session: SessionInfo,
    selected: Boolean,
    running: Boolean,
    hasPermission: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onFork: () -> Unit,
    onCompact: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) scheme.primary.copy(alpha = 0.11f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 0.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            when {
                running -> CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.9.dp, color = scheme.primary)
                hasPermission -> Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(ext.warning))
                selected -> Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(scheme.primary))
            }
        }
        Spacer(Modifier.width(7.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = session.title?.takeIf { it.isNotBlank() } ?: "New session",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = if (selected) scheme.primary else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    session.sourceName,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (session.isOpenCode) scheme.primary else scheme.secondary,
                )
                if (session.time.updated > 0) {
                    Text("· " + Format.relativeTime(session.time.updated), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
                if (session.cost > 0) {
                    Text("· ${Format.cost(session.cost)}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
                if (session.terminal && !running) {
                    Text("· in terminal", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
                }
                if (running) {
                    Text("· working", style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "Session actions", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = scheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp),
            ) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp)) },
                    onClick = { menuOpen = false; onRename() },
                )
                if (session.isOpenCode) DropdownMenuItem(
                    text = { Text("Fork session") },
                    leadingIcon = { Icon(AppIcons.Fork, contentDescription = null, modifier = Modifier.size(17.dp)) },
                    onClick = { menuOpen = false; onFork() },
                )
                if (session.isOpenCode) DropdownMenuItem(
                    text = { Text("Compact context") },
                    leadingIcon = { Icon(AppIcons.Compress, contentDescription = null, modifier = Modifier.size(17.dp)) },
                    onClick = { menuOpen = false; onCompact() },
                )
                DropdownMenuItem(
                    text = { Text("Archive") },
                    leadingIcon = { Icon(AppIcons.Archive, contentDescription = null, modifier = Modifier.size(17.dp)) },
                    onClick = { menuOpen = false; onArchive() },
                )
                if (session.isOpenCode) DropdownMenuItem(
                    text = { Text("Delete", color = scheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error, modifier = Modifier.size(17.dp)) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Dialogs
// ------------------------------------------------------------------------------------------------

@Composable
private fun RenameSessionDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Rename session") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Session title") },
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (value.isNotBlank()) onConfirm(value) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NewSessionDialog(
    state: AppUiState,
    onDismiss: () -> Unit,
    onCreate: (directory: String, title: String?, agent: String?, onDone: (Boolean) -> Unit) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val projects = remember(state.projects) {
        state.projects.sortedByDescending { it.time.active.takeIf { active -> active > 0 } ?: it.time.updated }
    }
    val agents = remember(state.agents) {
        state.agents.filter { !it.hidden && it.mode != "subagent" }.ifEmpty { state.agents.filter { !it.hidden } }
    }
    var selectedProjectId by remember(projects) { mutableStateOf(projects.firstOrNull()?.id) }
    var selectedAgentId by remember(agents) {
        mutableStateOf(agents.firstOrNull { it.id == "build" }?.id ?: agents.firstOrNull()?.id)
    }
    var title by rememberSaveable { mutableStateOf("") }
    var projectMenu by remember { mutableStateOf(false) }
    var agentMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val selectedProject = projects.firstOrNull { it.id == selectedProjectId }
    val selectedAgent = agents.firstOrNull { it.id == selectedAgentId }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).widthIn(max = 480.dp),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            tonalElevation = 2.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Start a new session", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                        Spacer(Modifier.height(2.dp))
                        Text("Pick a project and an agent. The model can be changed from the composer.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = scheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))

                if (projects.isEmpty()) {
                    Surface(shape = RoundedCornerShape(14.dp), color = scheme.surfaceContainerLow, border = BorderStroke(1.dp, scheme.outlineVariant)) {
                        Text(
                            text = "No projects yet. Start an agent in a project on your computer once, then try again.",
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                } else {
                    SectionLabel("Project")
                    Spacer(Modifier.height(6.dp))
                    Box {
                        OutlinedButton(
                            onClick = { projectMenu = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selectedProject?.name?.takeIf { it.isNotBlank() } ?: Format.projectName(selectedProject?.canonical.orEmpty()),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = scheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = Format.shortenPath(selectedProject?.canonical.orEmpty(), 48),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = scheme.onSurfaceVariant)
                        }
                        DropdownMenu(
                            expanded = projectMenu,
                            onDismissRequest = { projectMenu = false },
                            modifier = Modifier.heightIn(max = 320.dp).widthIn(min = 280.dp),
                            containerColor = scheme.surfaceContainerHigh,
                        ) {
                            projects.forEach { project ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                project.name?.takeIf { it.isNotBlank() } ?: Format.projectName(project.canonical),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                project.canonical,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        if (project.id == selectedProjectId) Icon(Icons.Default.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(17.dp))
                                    },
                                    onClick = { selectedProjectId = project.id; projectMenu = false },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    SectionLabel("Agent")
                    Spacer(Modifier.height(6.dp))
                    Box {
                        OutlinedButton(
                            onClick = { agentMenu = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                            shape = RoundedCornerShape(13.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selectedAgent?.name?.ifBlank { selectedAgent.id } ?: "Default agent",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = scheme.onSurface,
                                )
                                Text(
                                    text = Format.firstLine(selectedAgent?.description, 80).ifBlank { "Server default" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = scheme.onSurfaceVariant)
                        }
                        DropdownMenu(
                            expanded = agentMenu,
                            onDismissRequest = { agentMenu = false },
                            modifier = Modifier.heightIn(max = 300.dp).widthIn(min = 280.dp),
                            containerColor = scheme.surfaceContainerHigh,
                        ) {
                            agents.forEach { agent ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(agent.name.ifBlank { agent.id }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Format.firstLine(agent.description, 90).takeIf { it.isNotBlank() }?.let {
                                                Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    },
                                    trailingIcon = {
                                        if (agent.id == selectedAgentId) Icon(Icons.Default.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(17.dp))
                                    },
                                    onClick = { selectedAgentId = agent.id; agentMenu = false },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    SectionLabel("Title (optional)")
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("What are we working on?") },
                        singleLine = true,
                        shape = RoundedCornerShape(13.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (!busy && selectedProject != null) {
                                busy = true
                                localError = null
                                onCreate(selectedProject.canonical, title.takeIf { it.isNotBlank() }, selectedAgentId) { ok ->
                                    busy = false
                                    if (ok) onDismiss() else localError = "Couldn't create the session. Check your connection and try again."
                                }
                            }
                        }),
                    )
                }

                if (localError != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(localError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.error)
                }

                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(13.dp),
                    ) { Text("Cancel") }
                    Button(
                        onClick = {
                            val project = selectedProject ?: return@Button
                            busy = true
                            localError = null
                            onCreate(project.canonical, title.takeIf { it.isNotBlank() }, selectedAgentId) { ok ->
                                busy = false
                                if (ok) onDismiss() else localError = "Couldn't create the session. Check your connection and try again."
                            }
                        },
                        enabled = !busy && selectedProject != null,
                        modifier = Modifier.weight(1.2f).height(48.dp),
                        shape = RoundedCornerShape(13.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (busy) "Creating…" else "Create session")
                    }
                }
            }
        }
    }
}

@Composable
fun ModelPickerDialog(
    models: List<ModelInfo>,
    current: ModelRef?,
    onDismiss: () -> Unit,
    onPick: (ModelRef) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim().lowercase()
        models.asSequence()
            .filter { it.enabled && (it.type.isBlank() || it.type == "chat") }
            .distinctBy { "${it.providerID}/${it.id}" }
            .filter {
                q.isEmpty() || it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
                    it.providerID.lowercase().contains(q) || it.family.orEmpty().lowercase().contains(q)
            }
            .sortedWith(
                compareBy<ModelInfo> { !(it.id == current?.id && it.providerID == current?.providerID) }
                    .thenBy { it.providerID }
                    .thenBy { it.name.lowercase() },
            )
            .toList()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 28.dp).widthIn(max = 560.dp).fillMaxHeight(0.92f),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(top = 16.dp)) {
                Row(modifier = Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Choose model", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                        Text(
                            text = current?.let { "${it.providerID} / ${it.id}" + (it.variant?.let { v -> " · $v" } ?: "") } ?: "Server default",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close", tint = scheme.onSurfaceVariant) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    placeholder = { Text("Search models or providers") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(13.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = scheme.outlineVariant)
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (models.isEmpty()) "Models are still loading…" else "No models match \"$query\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
                        items(filtered, key = { "${it.providerID}/${it.id}" }) { model ->
                            ModelRow(model = model, current = current, onPick = onPick)
                            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(model: ModelInfo, current: ModelRef?, onPick: (ModelRef) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val sameModel = current?.id == model.id && current.providerID == model.providerID
    val variants = model.variants.map { it.id }.filter { it.isNotBlank() }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(model.ref()) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = model.name.ifBlank { model.id },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (sameModel) scheme.primary else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (model.status == "beta" || model.status == "alpha") {
                        Pill(text = model.status, color = scheme.secondary, background = scheme.secondaryContainer)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${model.providerID} / ${model.id}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    model.limit?.context?.takeIf { it > 0 }?.let { context ->
                        Text("· ${Format.compactTokens(context)} ctx", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
            if (sameModel && current?.variant == null) {
                Icon(Icons.Default.Check, contentDescription = "Current model", tint = scheme.primary, modifier = Modifier.size(18.dp))
            }
        }
        if (variants.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberHorizontalScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VariantChip(
                    label = "default",
                    selected = sameModel && current?.variant == null,
                ) { onPick(model.ref(null)) }
                variants.forEach { variant ->
                    VariantChip(
                        label = variant,
                        selected = sameModel && current?.variant == variant,
                    ) { onPick(model.ref(variant)) }
                }
            }
        }
    }
}

@Composable
private fun VariantChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (selected) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        )
    }
}

@Composable
fun AgentPickerDialog(
    agents: List<AgentInfo>,
    currentAgentId: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val choices = remember(agents) { agents.filter { !it.hidden && it.mode != "subagent" }.ifEmpty { agents.filter { !it.hidden } } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).widthIn(max = 480.dp).heightIn(max = 620.dp),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Row(modifier = Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Choose agent", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                        Text("Controls how the agent approaches the task", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close", tint = scheme.onSurfaceVariant) }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = scheme.outlineVariant)
                LazyColumn(modifier = Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 10.dp)) {
                    items(choices, key = { it.id }) { agent ->
                        val selected = agent.id == currentAgentId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(agent.id); onDismiss() }
                                .background(if (selected) scheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = Format.initial(agent.name.ifBlank { agent.id }),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(agent.name.ifBlank { agent.id }, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                                    if (agent.mode == "all") Pill(text = "all")
                                }
                                Format.firstLine(agent.description, 120).takeIf { it.isNotBlank() }?.let {
                                    Spacer(Modifier.height(2.dp))
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (selected) Icon(Icons.Default.Check, contentDescription = "Selected", tint = scheme.primary, modifier = Modifier.size(18.dp))
                        }
                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

private fun themeShort(mode: dev.gunsweat.remoteagent.data.ThemeMode): String = when (mode) {
    dev.gunsweat.remoteagent.data.ThemeMode.SYSTEM -> "Auto"
    dev.gunsweat.remoteagent.data.ThemeMode.DARK -> "Dark"
    dev.gunsweat.remoteagent.data.ThemeMode.LIGHT -> "Light"
}
