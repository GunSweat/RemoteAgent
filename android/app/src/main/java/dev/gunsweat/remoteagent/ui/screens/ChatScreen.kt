package dev.gunsweat.remoteagent.ui.screens

import dev.gunsweat.remoteagent.platform.rememberFilePicker
import dev.gunsweat.remoteagent.platform.sendOnEnter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gunsweat.remoteagent.data.agentSource
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.CommandInfo
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.data.PermissionRequest
import dev.gunsweat.remoteagent.data.PromptAttachment
import dev.gunsweat.remoteagent.data.StreamStatus
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.components.AgentMark
import dev.gunsweat.remoteagent.ui.components.ChatItemView
import dev.gunsweat.remoteagent.ui.components.streamLabel
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.ChatItem
import dev.gunsweat.remoteagent.util.Conversation
import dev.gunsweat.remoteagent.util.Format
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    actions: ChatActions,
    showBack: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val sessionId = state.selectedSessionId ?: return
    val session = state.selectedSession
    val project = remember(session?.projectID, state.projects) { state.projects.firstOrNull { it.id == session?.projectID } }
    val directory = session?.location?.directory?.takeIf { it.isNotBlank() } ?: project?.canonical ?: "/"
    val projectName = project?.label ?: Format.projectName(directory)
    val busy = sessionId in state.activeSessionIds || state.retryMessage != null
    val openCode = session?.isOpenCode != false

    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val composerFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()

    var composerText by rememberSaveable(sessionId) { mutableStateOf("") }
    var attachments by remember(sessionId) { mutableStateOf<List<PromptAttachment>>(emptyList()) }
    var showFiles by remember(sessionId) { mutableStateOf(false) }
    var showDiff by remember(sessionId) { mutableStateOf(false) }
    var showAgentPicker by remember(sessionId) { mutableStateOf(false) }
    var showModelPicker by remember(sessionId) { mutableStateOf(false) }
    var showMenu by remember(sessionId) { mutableStateOf(false) }
    var answeringForm by remember(sessionId) { mutableStateOf<FormInfo?>(null) }
    var formSubmitting by remember { mutableStateOf(false) }

    val pendingPermissions = remember(state.permissions, sessionId) { state.permissions.filter { it.sessionID == sessionId } }
    val pendingForms = remember(state.forms, sessionId) { state.forms.filter { it.sessionID == sessionId } }
    val waiting = pendingPermissions.isNotEmpty() || pendingForms.isNotEmpty()
    // Newest first, because the list is laid out from the bottom.
    val items = remember(state.messages, state.liveMessages, busy, waiting) {
        Conversation.build(state.displayMessages, busy).filterNot { waiting && it == ChatItem.Working }.asReversed()
    }

    val currentModel = state.currentModel ?: state.defaultModel?.takeIf { openCode }?.ref()
    val modelName = currentModel?.let { ref ->
        state.models.firstOrNull { it.id == ref.id && it.providerID == ref.providerID }?.name?.ifBlank { null } ?: ref.id
    } ?: "Standard model"
    val modes = state.agents.filter {
        if (openCode) {
            !it.hidden && it.mode != "subagent" && it.id != "claude"
        } else {
            // Their modes are named "claude:auto", "codex:auto" and so on.
            it.source == session?.source && ':' in it.id
        }
    }
    val modeName = state.currentAgentId?.let { id -> state.agents.firstOrNull { it.id == id }?.name?.ifBlank { null } ?: id } ?: "Mode"

    val pickFile = rememberFilePicker { file ->
        viewModel.readAttachment(file) { result ->
            result.onSuccess { attachments = attachments + it }
                .onFailure { viewModel.showNotice(it.message ?: "That file could not be attached") }
        }
    }

    LaunchedEffect(sessionId) { runCatching { listState.scrollToItem(0) } }

    LaunchedEffect(state.draft) {
        state.draft?.let {
            if (composerText.isBlank()) composerText = it
            viewModel.clearDraft()
        }
    }

    // A new question opens once. When it is closed, the card stays.
    LaunchedEffect(pendingForms.firstOrNull()?.id) {
        if (answeringForm == null) answeringForm = pendingForms.firstOrNull()
    }

    LaunchedEffect(listState, state.olderCursor, state.messages.size) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount > 0 && lastVisible >= layout.totalItemsCount - 3
        }.distinctUntilChanged().collect { nearEnd -> if (nearEnd) viewModel.loadOlder() }
    }

    // Follow the conversation, unless the user is reading further up.
    val newest = items.firstOrNull()
    val newestUser = state.messages.lastOrNull()?.takeIf { it.type == "user" }?.id
    LaunchedEffect(newest?.key) {
        if (listState.firstVisibleItemIndex <= 2) runCatching { listState.animateScrollToItem(0) }
    }
    LaunchedEffect(newestUser) { if (newestUser != null) runCatching { listState.animateScrollToItem(0) } }

    val showJump by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 2 || listState.firstVisibleItemScrollOffset > 900 }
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

    Column(modifier = modifier.fillMaxSize().background(scheme.background).navigationBarsPadding().imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(start = if (showBack) 4.dp else 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBack) IconButton(onClick = { viewModel.closeSession() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to all chats")
            }
            AgentMark(session?.source ?: "opencode", size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session?.title?.takeIf { it.isNotBlank() } ?: "New chat",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val offline = state.stream != StreamStatus.LIVE
                Text(
                    text = if (offline) streamLabel(state.stream) else projectName,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (offline) ext.warning else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { showMenu = true }, enabled = session != null) { Icon(Icons.Default.MoreVert, contentDescription = "Chat menu") }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when {
                state.loadingSession -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                items.isEmpty() -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AgentMark(session?.source ?: "opencode", size = 60.dp)
                    Spacer(Modifier.height(18.dp))
                    Text("What should ${session?.sourceName ?: "the agent"} do?", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text("It works in $projectName", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                else -> LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
                ) {
                    items(items, key = { it.key }, contentType = { it::class }) { item ->
                        ChatItemView(item, Modifier.animateItem(placementSpec = null))
                    }
                    if (state.loadingOlder) item(key = "older") {
                        Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = showJump && !state.loadingSession,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
            ) {
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    shape = CircleShape,
                    containerColor = scheme.surfaceContainerHighest,
                    contentColor = scheme.onSurface,
                ) { Icon(AppIcons.ArrowDown, contentDescription = "To the newest message", modifier = Modifier.size(20.dp)) }
            }
        }

        Column(
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 760.dp).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.retryMessage?.let {
                Text(
                    "Trying again: ${Format.firstLine(it, 110)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.warning,
                    modifier = Modifier.padding(horizontal = 10.dp),
                )
            }
            pendingPermissions.firstOrNull()?.let { request ->
                PermissionCard(request, session?.sourceName ?: "The agent", more = pendingPermissions.size - 1) { viewModel.replyPermission(request, it) }
            }
            pendingForms.firstOrNull()?.let { form -> QuestionCard(form) { answeringForm = form } }
            AnimatedVisibility(visible = slashSuggestions.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(20.dp), color = scheme.surfaceContainerHigh) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        slashSuggestions.forEach { command ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        composerText = "/${command.name} "
                                        runCatching { composerFocus.requestFocus() }
                                    }
                                    .heightIn(min = 44.dp)
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("/${command.name}", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                                Text(
                                    command.description.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (session?.writable == false) {
                Surface(shape = RoundedCornerShape(22.dp), color = scheme.surfaceContainer) {
                    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Terminal, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Open in a terminal, read only", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Close it there to write here. With “remoteagent addon install” you can write into terminals.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Surface(shape = RoundedCornerShape(26.dp), color = scheme.surfaceContainer) {
                    Column(modifier = Modifier.fillMaxWidth().padding(6.dp)) {
                        if (attachments.isNotEmpty()) Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            attachments.forEachIndexed { index, attachment ->
                                Surface(shape = RoundedCornerShape(14.dp), color = scheme.surfaceContainerHighest) {
                                    Row(modifier = Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            attachment.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 180.dp),
                                        )
                                        IconButton(onClick = { attachments = attachments.filterIndexed { i, _ -> i != index } }) {
                                            Icon(Icons.Default.Close, contentDescription = "Remove ${attachment.name}", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        BasicTextField(
                            value = composerText,
                            onValueChange = { composerText = it },
                            modifier = Modifier.fillMaxWidth().focusRequester(composerFocus).sendOnEnter(::send).padding(horizontal = 14.dp, vertical = 12.dp),
                            enabled = !state.loadingSession,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            maxLines = 7,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            decorationBox = { field ->
                                Box {
                                    if (composerText.isEmpty()) Text(
                                        if (busy) "Add something while it works" else "Message ${session?.sourceName ?: "the agent"}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    field()
                                }
                            },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { pickFile() }, enabled = !state.loadingSession) {
                                Icon(AppIcons.Attach, contentDescription = "Attach a file", tint = scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                            }
                            Row(modifier = Modifier.weight(1f)) {
                                // A chat that runs in a terminal gets its mode there.
                                if (modes.isNotEmpty() && (openCode || session?.terminal != true)) Picker(modeName, "Mode") { showAgentPicker = true }
                                Picker(modelName + (currentModel?.variant?.let { " $it" } ?: ""), "Model", Modifier.weight(1f, fill = false)) { showModelPicker = true }
                            }
                            Spacer(Modifier.width(6.dp))
                            val empty = composerText.isBlank() && attachments.isEmpty()
                            if (busy && empty && session?.terminal != true) {
                                IconButton(
                                    onClick = { viewModel.stopSession() },
                                    modifier = Modifier.size(48.dp).clip(CircleShape).background(scheme.errorContainer),
                                ) { Icon(AppIcons.Stop, contentDescription = "Stop", tint = scheme.error, modifier = Modifier.size(22.dp)) }
                            } else {
                                val canSend = !empty && !state.loadingSession
                                IconButton(
                                    onClick = { send() },
                                    enabled = canSend,
                                    modifier = Modifier.size(48.dp).clip(CircleShape).background(if (canSend) scheme.primary else scheme.surfaceContainerHighest),
                                ) {
                                    Icon(
                                        AppIcons.ArrowUp,
                                        contentDescription = "Send",
                                        tint = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMenu && session != null) ChatMenu(session, actions, onDismiss = { showMenu = false }) {
        MenuRow(AppIcons.Difference, "Changed files") { showMenu = false; showDiff = true }
        MenuRow(AppIcons.Folder, "All files") { showMenu = false; showFiles = true }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = scheme.outlineVariant)
    }
    if (showFiles) FilesBrowserSheet(
        directory = directory,
        projectName = projectName,
        onDismiss = { showFiles = false },
        listFiles = { path -> viewModel.listFiles(path) },
        readFile = { path -> viewModel.readFile(path) },
    )
    if (showDiff) DiffSheet(onDismiss = { showDiff = false }, loadDiff = { viewModel.loadDiff() })
    if (showAgentPicker) AgentPicker(
        agents = modes,
        selected = state.currentAgentId,
        onDismiss = { showAgentPicker = false },
    ) {
        viewModel.switchAgent(it)
        showAgentPicker = false
    }
    if (showModelPicker) ModelPicker(
        models = state.models.filter { agentSource(it.providerID) == (session?.source ?: "opencode") },
        current = currentModel,
        onDismiss = { showModelPicker = false },
    ) {
        viewModel.switchModel(it)
        showModelPicker = false
    }
    answeringForm?.takeIf { active -> pendingForms.any { it.id == active.id } }?.let { form ->
        FormDialog(
            form = form,
            submitting = formSubmitting,
            onDismiss = { if (!formSubmitting) answeringForm = null },
            onSubmit = { answer ->
                formSubmitting = true
                viewModel.replyForm(form, answer) { ok ->
                    formSubmitting = false
                    if (ok) answeringForm = null
                }
            },
        )
    }
}

@Composable
private fun Picker(text: String, what: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier.clip(CircleShape).clickable(onClickLabel = "Change ${what.lowercase()}", onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(AppIcons.ChevronDown, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PermissionCard(request: PermissionRequest, who: String, more: Int, onReply: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = scheme.primaryContainer) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$who wants to use ${request.action}", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            if (request.resources.isNotEmpty()) Surface(shape = RoundedCornerShape(14.dp), color = scheme.background, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    request.resources.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = AppColors.mono), color = scheme.onSurface)
                    }
                }
            }
            request.message?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = { onReply("reject") },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = scheme.background, contentColor = scheme.onSurface),
                ) { Text("Refuse") }
                Button(onClick = { onReply("once") }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Allow") }
            }
            if (request.save.isNotEmpty()) TextButton(onClick = { onReply("always") }, modifier = Modifier.fillMaxWidth()) { Text("Always allow this") }
            if (more > 0) Text("$more more after this", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuestionCard(form: FormInfo, onAnswer: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onAnswer, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = scheme.primaryContainer) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Question for you", style = MaterialTheme.typography.labelLarge, color = scheme.onPrimaryContainer)
                Text(form.title.ifBlank { "Tap to answer" }, style = MaterialTheme.typography.titleMedium, color = scheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = onAnswer) { Text("Answer") }
        }
    }
}
