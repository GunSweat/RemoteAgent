package dev.gunsweat.remoteagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.components.AppSnackbarHost
import dev.gunsweat.remoteagent.ui.components.LogoMark
import dev.gunsweat.remoteagent.ui.screens.BootScreen
import dev.gunsweat.remoteagent.ui.screens.ChatScreen
import dev.gunsweat.remoteagent.ui.screens.ConnectScreen
import dev.gunsweat.remoteagent.ui.screens.SidebarContent
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.RemoteAgentTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            RemoteAgentTheme(state.themeMode) {
                AppRoot(state = state, viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setForeground(true)
    }

    override fun onStop() {
        viewModel.setForeground(false)
        super.onStop()
    }
}

@Composable
fun AppRoot(state: AppUiState, viewModel: AppViewModel) {
    val scheme = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.notice?.id) {
        val notice = state.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(notice.text)
        viewModel.clearNotice(notice.id)
    }
    Box(modifier = Modifier.fillMaxSize().background(scheme.background)) {
        when {
            state.booting && state.active == null -> BootScreen()
            state.active == null -> ConnectScreen(
                state = state,
                onConnect = { input, password -> viewModel.connect(input, password) },
                onRecent = { recent -> viewModel.connectRecent(recent) },
                onForget = { baseUrl -> viewModel.forgetRecent(baseUrl) },
                onCycleTheme = { viewModel.cycleTheme() },
            )
            else -> MainContent(state = state, viewModel = viewModel)
        }
        AppSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = if (state.active != null) 104.dp else 18.dp),
        )
    }
}

@Composable
private fun MainContent(state: AppUiState, viewModel: AppViewModel) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(scheme.background)) {
        val wide = maxWidth >= 840.dp
        if (wide) {
            Row(modifier = Modifier.fillMaxSize()) {
                Surface(color = scheme.surface, modifier = Modifier.width(336.dp).fillMaxHeight()) {
                    SidebarContent(
                        state = state,
                        onSelectSession = { id -> viewModel.openSession(id) },
                        onCreateSession = { directory, title, agent, done -> viewModel.createSession(directory, title, agent, done) },
                        onRename = { id, title -> viewModel.renameSession(id, title) },
                        onArchive = { id -> viewModel.archiveSession(id) },
                        onDelete = { id -> viewModel.deleteSession(id) },
                        onFork = { id -> viewModel.forkSession(id) },
                        onCompact = { id -> viewModel.compactSession(id) },
                        onRefresh = { viewModel.refreshNow() },
                        onCycleTheme = { viewModel.cycleTheme() },
                        onDisconnect = { viewModel.disconnect() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                VerticalDivider(color = scheme.outlineVariant)
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (state.selectedSessionId == null) {
                        WideEmptyState(state)
                    } else {
                        ChatScreen(
                            state = state,
                            viewModel = viewModel,
                            showMenuButton = false,
                            onOpenDrawer = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        } else {
            if (state.selectedSessionId == null) {
                SidebarContent(
                    state = state,
                    onSelectSession = { id -> viewModel.openSession(id) },
                    onCreateSession = { directory, title, agent, done -> viewModel.createSession(directory, title, agent, done) },
                    onRename = { id, title -> viewModel.renameSession(id, title) },
                    onArchive = { id -> viewModel.archiveSession(id) },
                    onDelete = { id -> viewModel.deleteSession(id) },
                    onFork = { id -> viewModel.forkSession(id) },
                    onCompact = { id -> viewModel.compactSession(id) },
                    onRefresh = { viewModel.refreshNow() },
                    onCycleTheme = { viewModel.cycleTheme() },
                    onDisconnect = { viewModel.disconnect() },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                BackHandler(enabled = drawerState.isClosed) { viewModel.closeSession() }
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerState = drawerState,
                            modifier = Modifier.width(334.dp),
                            drawerContainerColor = scheme.surface,
                            drawerContentColor = scheme.onSurface,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                        ) {
                            SidebarContent(
                                state = state,
                                onSelectSession = { id ->
                                    viewModel.openSession(id)
                                    scope.launch { drawerState.close() }
                                },
                                onCreateSession = { directory, title, agent, done ->
                                    viewModel.createSession(directory, title, agent) { ok ->
                                        done(ok)
                                        if (ok) scope.launch { drawerState.close() }
                                    }
                                },
                                onRename = { id, title -> viewModel.renameSession(id, title) },
                                onArchive = { id -> viewModel.archiveSession(id); scope.launch { drawerState.close() } },
                                onDelete = { id -> viewModel.deleteSession(id) },
                                onFork = { id -> viewModel.forkSession(id); scope.launch { drawerState.close() } },
                                onCompact = { id -> viewModel.compactSession(id) },
                                onRefresh = { viewModel.refreshNow() },
                                onCycleTheme = { viewModel.cycleTheme() },
                                onDisconnect = { viewModel.disconnect(); scope.launch { drawerState.close() } },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    },
                ) {
                    ChatScreen(
                        state = state,
                        viewModel = viewModel,
                        showMenuButton = true,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun WideEmptyState(state: AppUiState) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LogoMark(size = 64.dp)
        Spacer(Modifier.height(20.dp))
        Text("Pick a session to start", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Choose a conversation from the sidebar, or start a new one in any project on ${state.active?.label ?: "your server"}.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            InfoTile("Streaming", "Live tokens, tools & reasoning")
            InfoTile("Native", "Markdown, code & diffs")
            InfoTile("Remote", "${state.sessions.size} sessions synced")
        }
        if (state.sessions.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = ext.warningContainer, border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.3f))) {
                Text(
                    text = "No sessions yet. Use “New session” in the sidebar to create your first one.",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.warning,
                )
            }
        }
    }
}

@Composable
private fun InfoTile(title: String, subtitle: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.width(150.dp),
        shape = RoundedCornerShape(14.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}
