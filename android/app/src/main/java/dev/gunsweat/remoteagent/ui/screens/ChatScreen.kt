package dev.gunsweat.remoteagent.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.CommandInfo
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.data.PermissionRequest
import dev.gunsweat.remoteagent.data.PromptAttachment
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.components.ConnectionBadge
import dev.gunsweat.remoteagent.ui.components.DotSeparator
import dev.gunsweat.remoteagent.ui.components.LogoMark
import dev.gunsweat.remoteagent.ui.components.MessageItem
import dev.gunsweat.remoteagent.ui.components.Pill
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    showMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val sessionId = state.selectedSessionId ?: return
    val session = state.selectedSession
    val project = remember(session?.projectID, state.projects) { state.projects.firstOrNull { it.id == session?.projectID } }
    val directory = session?.location?.directory?.takeIf { it.isNotBlank() } ?: project?.canonical ?: "/"
    val projectName = project?.name?.takeIf { it.isNotBlank() }
        ?: Format.projectName(directory).takeIf { it.isNotBlank() && it != "/" }
        ?: "Workspace"
    val busy = sessionId in state.activeSessionIds || state.retryMessage != null

    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val composerFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()

    var composerText by rememberSaveable(sessionId) { mutableStateOf("") }
    var attachments by remember(sessionId) { mutableStateOf<List<PromptAttachment>>(emptyList()) }
    var showFiles by remember { mutableStateOf(false) }
    var showDiff by remember { mutableStateOf(false) }
    var showAgentPicker by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var answeringForm by remember { mutableStateOf<FormInfo?>(null) }
    var formSubmitting by remember { mutableStateOf(false) }

    val modelNames = remember(state.models) {
        state.models.associate { "${it.providerID}/${it.id}" to it.name.ifBlank { it.id }.ifBlank { "${it.providerID}/${it.id}" } }
    }
    val agentNames = remember(state.agents) {
        state.agents.associate { it.id to it.name.ifBlank { it.id } }
    }
    val displayMessages = remember(state.messages, state.liveMessages) {
        state.displayMessages.filter { message ->
            when (message.type) {
                "idle" -> message.outcome != "succeeded" || message.error != null
                else -> true
            }
        }
    }
    val reversedMessages = remember(displayMessages) { displayMessages.asReversed() }
    val liveIds = remember(state.liveMessages) { state.liveMessages.keys }
    val pendingPermissions = remember(state.permissions, sessionId) { state.permissions.filter { it.sessionID == sessionId } }
    val pendingForms = remember(state.forms, sessionId) { state.forms.filter { it.sessionID == sessionId } }

    val currentModelName = state.currentModel?.let { ref ->
        modelNames["${ref.providerID}/${ref.id}"] ?: ref.id
    } ?: state.defaultModel?.takeIf { session?.isOpenCode != false }?.let { "${it.providerID}/${it.id}" }?.let { modelNames[it] ?: it } ?: "Default model"
    val currentVariant = state.currentModel?.variant
    val currentAgentName = state.currentAgentId?.let { id -> agentNames[id] ?: id.replaceFirstChar { it.uppercase() } } ?: "Agent"

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.readAttachment(uri) { result ->
                result.onSuccess { attachment ->
                    attachments = attachments + attachment
                }.onFailure { error ->
                    viewModel.showNotice(error.message ?: "Couldn't attach that file")
                }
            }
        }
    }

    LaunchedEffect(sessionId) {
        composerText = ""
        attachments = emptyList()
        showFiles = false
        showDiff = false
        showMenu = false
        showRename = false
        confirmDelete = false
        answeringForm = null
        runCatching { listState.scrollToItem(0) }
    }

    // Auto-open a freshly arrived form once; dismissing it leaves the inline card available.
    LaunchedEffect(pendingForms.firstOrNull()?.id) {
        val form = pendingForms.firstOrNull()
        if (form != null && answeringForm == null) answeringForm = form
    }

    // Load older pages when the user scrolls toward the top of the conversation.
    LaunchedEffect(listState, state.olderCursor, reversedMessages.size) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount > 0 && lastVisible >= layout.totalItemsCount - 3
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd) viewModel.loadOlder()
        }
    }

    // Follow the conversation, unless the user is reading further up.
    LaunchedEffect(reversedMessages.firstOrNull()?.id) {
        if (reversedMessages.firstOrNull()?.type == "user" || listState.firstVisibleItemIndex <= 2) {
            runCatching { listState.animateScrollToItem(0) }
        }
    }

    val showJumpToLatest by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 2 || (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 700)
        }
    }

    fun send() {
        val text = composerText.trim()
        val pending = attachments
        if (text.isEmpty() && pending.isEmpty()) return

        // Slash commands
        if (session?.isOpenCode != false && text.startsWith("/") && pending.isEmpty()) {
            val name = text.removePrefix("/").substringBefore(' ').trim()
            val command = state.commands.firstOrNull { it.name == name }
            if (command != null) {
                val args = text.removePrefix("/$name").trim()
                composerText = ""
                focusManager.clearFocus()
                viewModel.sendCommand(name, args) { composerText = text }
                return
            }
        }
        // Session shell command
        if (session?.isOpenCode != false && text.startsWith("!") && pending.isEmpty()) {
            val command = text.removePrefix("!").trim()
            if (command.isNotEmpty()) {
                composerText = ""
                focusManager.clearFocus()
                viewModel.sendShell(command) { composerText = text }
                return
            }
        }

        val outgoing = text.ifEmpty { "Please look at the attached file." }
        composerText = ""
        attachments = emptyList()
        focusManager.clearFocus()
        scope.launch { listState.animateScrollToItem(0) }
        viewModel.sendPrompt(outgoing, pending) {
            composerText = text
            attachments = pending
        }
    }

    val trimmed = composerText.trim()
    val slashQuery = if (composerText.startsWith("/") && !composerText.contains(' ') && !composerText.contains('\n')) {
        composerText.removePrefix("/").lowercase()
    } else null
    val slashSuggestions: List<CommandInfo> = if (slashQuery != null) {
        state.commands.filter { session?.isOpenCode != false && it.name.lowercase().startsWith(slashQuery) }.take(6)
    } else emptyList()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.surface)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar (background region uses canvas color)
        Surface(color = scheme.surface, tonalElevation = 0.dp) {
            Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showMenuButton) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Default.Menu, contentDescription = "Open sessions", tint = scheme.onSurface, modifier = Modifier.size(23.dp))
                        }
                    } else {
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(modifier = Modifier.weight(1f).padding(start = if (showMenuButton) 2.dp else 4.dp)) {
                        Text(
                            text = session?.title?.takeIf { it.isNotBlank() } ?: "New session",
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (busy) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = scheme.primary)
                                Text("Working", style = MaterialTheme.typography.labelSmall, color = scheme.primary, fontWeight = FontWeight.SemiBold)
                            } else {
                                Text(projectName, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
                            }
                            DotSeparator()
                            Text(
                                text = if (busy) currentModelName else "${currentModelName}${currentVariant?.let { " · $it" } ?: ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (state.stream != dev.gunsweat.remoteagent.data.StreamStatus.LIVE) {
                                ConnectionBadge(state.stream)
                            }
                        }
                    }
                    IconButton(onClick = { showFiles = true }) {
                        Icon(AppIcons.Folder, contentDescription = "Browse files", tint = scheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                    }
                    IconButton(onClick = { showDiff = true }) {
                        Icon(AppIcons.Difference, contentDescription = "View changes", tint = scheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Session menu", tint = scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            containerColor = scheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            DropdownMenuItem(
                                text = { Text("Refresh") },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; viewModel.refreshNow() },
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; showRename = true },
                            )
                            if (session?.isOpenCode != false) DropdownMenuItem(
                                text = { Text("Fork session") },
                                leadingIcon = { Icon(AppIcons.Fork, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; viewModel.forkSession(sessionId) },
                            )
                            if (session?.isOpenCode != false) DropdownMenuItem(
                                text = { Text("Compact context") },
                                leadingIcon = { Icon(AppIcons.Compress, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; viewModel.compactSession(sessionId) },
                            )
                            DropdownMenuItem(
                                text = { Text("Archive") },
                                leadingIcon = { Icon(AppIcons.Archive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; viewModel.archiveSession(sessionId) },
                            )
                            if (session?.isOpenCode != false) DropdownMenuItem(
                                text = { Text("Delete", color = scheme.error) },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; confirmDelete = true },
                            )
                            HorizontalDivider(color = scheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
                            DropdownMenuItem(
                                text = { Text("Disconnect", color = scheme.error) },
                                leadingIcon = { Icon(Icons.Default.Close, contentDescription = null, tint = scheme.error, modifier = Modifier.size(18.dp)) },
                                onClick = { showMenu = false; viewModel.disconnect() },
                            )
                        }
                    }
                }
                HorizontalDivider(color = scheme.outlineVariant)
            }
        }

        // Conversation canvas
        Box(modifier = Modifier.weight(1f).fillMaxWidth().background(scheme.background)) {
            when {
                state.loadingSession -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.4.dp, color = scheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text("Loading conversation…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                displayMessages.isEmpty() -> EmptyConversation(
                    projectName = projectName,
                    directory = directory,
                    onSuggestion = { suggestion ->
                        composerText = suggestion
                        runCatching { composerFocus.requestFocus() }
                    },
                )
                else -> {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 16.dp, bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = reversedMessages,
                            key = { it.id },
                            contentType = { message: MessageDto -> message.type },
                        ) { message ->
                            MessageItem(
                                message = message,
                                modelNames = modelNames,
                                agentNames = agentNames,
                                isStreaming = message.id in liveIds,
                            )
                        }
                        if (state.loadingOlder) {
                            item(key = "loading_older") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = scheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Loading older messages…", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if (showJumpToLatest) {
                        Surface(
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp),
                            shape = CircleShape,
                            color = scheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, scheme.outline),
                            shadowElevation = 4.dp,
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(AppIcons.ArrowDown, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Latest", style = MaterialTheme.typography.labelMedium, color = scheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        // Pending interaction + composer
        Column(modifier = Modifier.fillMaxWidth().background(scheme.surface)) {
            HorizontalDivider(color = scheme.outlineVariant)
            if (state.retryMessage != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(ext.warningContainer).padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.7.dp, color = ext.warning)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Retrying: ${Format.firstLine(state.retryMessage, 110)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = ext.warning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pendingPermissions.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pendingPermissions.take(2).forEach { request ->
                        PermissionCard(request = request, onReply = { decision -> viewModel.replyPermission(request, decision) })
                    }
                }
            }
            if (pendingForms.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pendingForms.take(2).forEach { form ->
                        FormPromptCard(form = form, onAnswer = { answeringForm = form })
                    }
                }
            }

            if (slashSuggestions.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        slashSuggestions.forEach { command ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        composerText = "/${command.name} "
                                        runCatching { composerFocus.requestFocus() }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "/${command.name}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = AppColors.mono),
                                    color = scheme.primary,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = command.description.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Agent + model selector row
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SelectorChip(
                    label = currentAgentName,
                    prefix = "Agent",
                    onClick = { if (session?.isOpenCode != false) showAgentPicker = true },
                    modifier = Modifier,
                )
                SelectorChip(
                    label = currentModelName + (currentVariant?.let { " · $it" } ?: ""),
                    prefix = "Model",
                    onClick = { showModelPicker = true },
                    modifier = Modifier.weight(1f),
                )
            }

            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    attachments.forEachIndexed { index, attachment ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = scheme.primaryContainer,
                            border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.3f)),
                        ) {
                            Row(modifier = Modifier.padding(start = 9.dp, end = 2.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(AppIcons.Attach, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = attachment.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 170.dp),
                                )
                                IconButton(
                                    onClick = { attachments = attachments.filterIndexed { i, _ -> i != index } },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove attachment", tint = scheme.onPrimaryContainer, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Input row
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IconButton(
                    onClick = { attachmentPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.size(42.dp),
                    enabled = !state.loadingSession,
                ) {
                    Icon(AppIcons.Attach, contentDescription = "Attach a file", tint = scheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                }
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(22.dp),
                    color = scheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    BasicTextField(
                        value = composerText,
                        onValueChange = { composerText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(composerFocus)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        enabled = !state.loadingSession && session?.writable != false,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface, lineHeight = 21.sp),
                        cursorBrush = SolidColor(scheme.primary),
                        maxLines = 7,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Default,
                        ),
                        decorationBox = { innerTextField ->
                            Box {
                                if (composerText.isEmpty()) {
                                    Text(
                                        text = when {
                                            session?.writable == false -> "Open in a terminal, read only"
                                            busy -> "Steer the run or queue a follow-up…"
                                            else -> "Message ${session?.sourceName ?: "the agent"}…"
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                }
                Spacer(Modifier.width(6.dp))
                val showStop = busy && session?.terminal != true && composerText.isBlank() && attachments.isEmpty()
                if (showStop) {
                    IconButton(
                        onClick = { viewModel.stopSession() },
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(scheme.errorContainer)
                            .border(1.dp, scheme.error.copy(alpha = 0.4f), CircleShape),
                    ) {
                        Icon(AppIcons.Stop, contentDescription = "Stop run", tint = scheme.error, modifier = Modifier.size(20.dp))
                    }
                } else {
                    val canSend = (composerText.isNotBlank() || attachments.isNotEmpty()) && !state.loadingSession
                    IconButton(
                        onClick = { send() },
                        enabled = canSend,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (canSend) scheme.primary else scheme.surfaceContainerHighest),
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowUp,
                            contentDescription = "Send message",
                            tint = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
    }

    if (showFiles) {
        FilesBrowserSheet(
            directory = directory,
            projectName = projectName,
            onDismiss = { showFiles = false },
            listFiles = { path -> viewModel.listFiles(path) },
            readFile = { path -> viewModel.readFile(path) },
        )
    }
    if (showDiff) {
        DiffSheet(
            onDismiss = { showDiff = false },
            loadDiff = { viewModel.loadDiff() },
        )
    }
    if (showAgentPicker) {
        AgentPickerDialog(
            agents = state.agents.filter { it.id != "claude" },
            currentAgentId = state.currentAgentId,
            onDismiss = { showAgentPicker = false },
            onPick = { viewModel.switchAgent(it) },
        )
    }
    if (showModelPicker) {
        ModelPickerDialog(
            models = state.models.filter { (it.providerID == "claude-code") == (session?.isOpenCode == false) },
            current = state.currentModel,
            onDismiss = { showModelPicker = false },
            onPick = {
                viewModel.switchModel(it)
                showModelPicker = false
            },
        )
    }
    if (showRename) {
        var title by remember(session?.title) { mutableStateOf(session?.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            containerColor = scheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Rename session") },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Session title") },
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (title.isNotBlank()) {
                            viewModel.renameSession(sessionId, title)
                            showRename = false
                        }
                    }),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.renameSession(sessionId, title); showRename = false },
                    enabled = title.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = scheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete session?") },
            text = {
                Text(
                    text = "\"${session?.title ?: "New session"}\" and its messages will be permanently removed from the server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.deleteSession(sessionId) }) {
                    Text("Delete", color = scheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    val formToShow = answeringForm?.takeIf { active -> pendingForms.any { it.id == active.id } }
    if (formToShow != null) {
        FormDialog(
            form = formToShow,
            submitting = formSubmitting,
            onDismiss = { if (!formSubmitting) answeringForm = null },
            onSubmit = { answer ->
                formSubmitting = true
                viewModel.replyForm(formToShow, answer) { ok ->
                    formSubmitting = false
                    if (ok) answeringForm = null
                }
            },
        )
    }
}

@Composable
private fun SelectorChip(
    label: String,
    prefix: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(prefix, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(2.dp))
            Icon(AppIcons.ChevronDown, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun EmptyConversation(
    projectName: String,
    directory: String,
    onSuggestion: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val suggestions = listOf(
        "Explain this project" to "Give me a high-level tour of this codebase and where I should start.",
        "Find and fix a bug" to "Look for the most likely bug in the current changes and fix it.",
        "Review uncommitted changes" to "Review my uncommitted changes and call out any issues.",
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LogoMark(size = 54.dp)
        Spacer(Modifier.height(16.dp))
        Text("What are we building?", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Folder, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = "$projectName · ${Format.shortenPath(directory, 44)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = AppColors.mono),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(24.dp))
        Column(modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { (title, prompt) ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onSuggestion(prompt) },
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    Row(modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(scheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.ArrowUp, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            Text(prompt, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(AppIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionCard(request: PermissionRequest, onReply: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = ext.warningContainer,
        border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.38f)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = ext.warning, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text("Permission required", style = MaterialTheme.typography.titleSmall, color = ext.warning, modifier = Modifier.weight(1f))
                Pill(text = request.action, color = ext.warning, background = ext.warning.copy(alpha = 0.14f))
            }
            if (request.resources.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                request.resources.take(4).forEach { resource ->
                    Text(
                        text = Format.firstLine(resource, 160),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono, fontSize = 11.5.sp, lineHeight = 17.sp),
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (request.resources.size > 4) {
                    Text("+${request.resources.size - 4} more", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
            request.message?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onReply("reject") },
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.5f)),
                ) {
                    Text("Reject", color = scheme.error, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                Button(
                    onClick = { onReply("once") },
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("Allow once", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                if (request.save.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { onReply("always") },
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        border = BorderStroke(1.dp, scheme.outline),
                    ) {
                        Text("Always", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun FormPromptCard(form: FormInfo, onAnswer: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.35f)),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(scheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Lightbulb, contentDescription = null, tint = scheme.secondary, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("The agent has a question", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                Text(
                    text = form.title.ifBlank { "Tap to answer" },
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(onClick = onAnswer, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                Text("Answer", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
