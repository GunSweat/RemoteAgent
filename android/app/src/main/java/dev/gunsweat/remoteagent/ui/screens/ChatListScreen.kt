package dev.gunsweat.remoteagent.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gunsweat.remoteagent.platform.rememberAlertsSwitch
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.SessionInfo
import dev.gunsweat.remoteagent.data.ThemeMode
import dev.gunsweat.remoteagent.ui.components.AgentMark
import dev.gunsweat.remoteagent.ui.components.streamColor
import dev.gunsweat.remoteagent.ui.components.streamLabel
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.ChatGroups
import dev.gunsweat.remoteagent.util.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** All chats of all agents. What needs the user comes first, then what is running, then by day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    state: AppUiState,
    listState: LazyListState,
    actions: ChatActions,
    onOpen: (String) -> Unit,
    onNewChat: (projectId: String?) -> Unit,
    onRefresh: () -> Unit,
    onCycleTheme: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    var search by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var projectId by rememberSaveable { mutableStateOf<String?>(null) }
    var pickProject by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val projects = remember(state.projects) { state.projects.associateBy { it.id } }
    fun projectName(session: SessionInfo) =
        projects[session.projectID]?.label ?: Format.projectName(session.location?.directory.orEmpty())

    val sources = remember(state.sessions) { state.sessions.distinctBy { it.source }.map { it.source to it.sourceName }.sortedBy { it.second } }
    val asking = remember(state.permissions, state.forms) { (state.permissions.map { it.sessionID } + state.forms.map { it.sessionID }).toSet() }
    val groups = remember(state.sessions, state.activeSessionIds, asking, projects, search, source, projectId) {
        val query = search.trim().lowercase()
        val shown = state.sessions.filter {
            (source == null || it.source == source) && (projectId == null || it.projectID == projectId) &&
                (query.isEmpty() || query in it.title.orEmpty().lowercase() || query in projectName(it).lowercase())
        }
        ChatGroups.build(shown, asking, state.activeSessionIds)
    }

    // Another filter starts at the top, and new chats stay visible there.
    val filter = "$search|$source|$projectId"
    var lastFilter by rememberSaveable { mutableStateOf(filter) }
    LaunchedEffect(filter, groups.firstOrNull()?.chats?.firstOrNull()?.id) {
        if (filter != lastFilter || listState.firstVisibleItemIndex <= 2) listState.scrollToItem(0)
        lastFilter = filter
    }

    Box(modifier = modifier.fillMaxSize().background(scheme.background)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Chats", style = MaterialTheme.typography.headlineMedium, color = scheme.onBackground)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(streamColor(state.stream)))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "${state.active?.label ?: "Computer"} · ${streamLabel(state.stream).lowercase()}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                AppMenu(state.themeMode, onCycleTheme, onDisconnect)
            }
            SearchField(search, { search = it }, "Search chats", Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sources.size > 1) {
                    FilterChip(selected = source == null, onClick = { source = null }, label = { Text("All") })
                    sources.forEach { (id, name) ->
                        FilterChip(selected = source == id, onClick = { source = if (source == id) null else id }, label = { Text(name) })
                    }
                }
                FilterChip(
                    selected = projectId != null,
                    onClick = { if (projectId != null) projectId = null else pickProject = true },
                    label = { Text(projectId?.let { projects[it]?.label } ?: "Project") },
                    trailingIcon = {
                        Icon(
                            if (projectId != null) Icons.Default.Close else AppIcons.ChevronDown,
                            contentDescription = if (projectId != null) "Show all projects" else null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        onRefresh()
                        delay(900)
                        refreshing = false
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp)) {
                    if (groups.isEmpty()) item(key = "empty") {
                        val filtered = search.isNotBlank() || source != null || projectId != null
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 72.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(if (filtered) "No chats found" else "No chats yet", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                            Text(
                                if (filtered) "Try another word or filter." else "Start one here or on your computer. All of them show up in this list.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    groups.forEach { group ->
                        item(key = "title_${group.title}", contentType = "title") {
                            Text(
                                group.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (group.title == ChatGroups.ASKING) AppColors.extended.warning else scheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp),
                            )
                        }
                        items(group.chats, key = { it.id }, contentType = { "chat" }) { session ->
                            ChatRow(
                                session = session,
                                project = projectName(session),
                                asking = session.id in asking,
                                working = session.id in state.activeSessionIds,
                                selected = session.id == state.selectedSessionId,
                                onClick = { onOpen(session.id) },
                                onLongClick = { menuFor = session.id },
                            )
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { onNewChat(projectId) },
            icon = { Icon(Icons.Default.Add, contentDescription = "New chat") },
            text = { Text("New chat", style = MaterialTheme.typography.titleMedium) },
            containerColor = scheme.primary,
            contentColor = scheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
        )
    }

    if (pickProject) {
        val used = remember(state.sessions) { state.sessions.map { it.projectID }.toSet() }
        ProjectPicker(
            projects = state.projects.filter { it.id in used }.sortedByDescending { it.time.active.takeIf { time -> time > 0 } ?: it.time.updated },
            selected = projectId,
            allLabel = "All projects",
            onDismiss = { pickProject = false },
        ) {
            projectId = it?.id
            pickProject = false
        }
    }
    state.sessions.firstOrNull { it.id == menuFor }?.let { ChatMenu(it, actions, onDismiss = { menuFor = null }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    session: SessionInfo,
    project: String,
    asking: Boolean,
    working: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) scheme.primaryContainer else scheme.background)
            .combinedClickable(onClick = onClick, onLongClickLabel = "More actions", onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            })
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentMark(session.source, size = 42.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = session.title?.takeIf { it.isNotBlank() } ?: "New chat",
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val (status, color) = when {
                asking -> "Waiting for your answer" to AppColors.extended.warning
                working -> "Working" to scheme.primary
                session.terminal -> "Open on the computer" to scheme.onSurfaceVariant
                else -> null to scheme.onSurfaceVariant
            }
            Row {
                if (status != null) {
                    Text(status, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = if (asking || working) FontWeight.SemiBold else null, maxLines = 1)
                    Text("  ·  ", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
                Text(project, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(12.dp))
        if (working && !asking) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
        } else {
            Text(Format.relativeTime(session.time.updated), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AppMenu(theme: ThemeMode, onCycleTheme: () -> Unit, onDisconnect: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    // Outside the menu, so the answer to the permission question is not lost when it closes.
    val alerts = rememberAlertsSwitch()
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            val name = when (theme) {
                ThemeMode.SYSTEM -> "like the phone"
                ThemeMode.DARK -> "dark"
                ThemeMode.LIGHT -> "light"
            }
            DropdownMenuItem(text = { Text("Colours: $name") }, onClick = onCycleTheme)
            if (alerts != null) {
                DropdownMenuItem(text = { Text("Alerts: ${if (alerts.on) "on" else "off"}") }, onClick = alerts.toggle)
            }
            DropdownMenuItem(text = { Text("Switch computer") }, onClick = { open = false; onDisconnect() })
        }
    }
}
