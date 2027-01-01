package dev.gunsweat.remoteagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.components.AppSnackbarHost
import dev.gunsweat.remoteagent.ui.screens.BootScreen
import dev.gunsweat.remoteagent.ui.screens.ChatActions
import dev.gunsweat.remoteagent.ui.screens.ChatListScreen
import dev.gunsweat.remoteagent.ui.screens.ChatScreen
import dev.gunsweat.remoteagent.ui.screens.ConnectScreen
import dev.gunsweat.remoteagent.ui.screens.NewChatScreen
import dev.gunsweat.remoteagent.ui.theme.RemoteAgentTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            RemoteAgentTheme(state.themeMode) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                    AppRoot(state = state, viewModel = viewModel)
                }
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
    val listState = rememberLazyListState()
    val saved = rememberSaveableStateHolder()
    var creating by rememberSaveable { mutableStateOf(false) }
    var startProject by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = remember(viewModel) {
        ChatActions(
            rename = viewModel::renameSession,
            archive = viewModel::archiveSession,
            delete = viewModel::deleteSession,
            fork = viewModel::forkSession,
            compact = viewModel::compactSession,
        )
    }

    @Composable
    fun ChatList(shown: AppUiState) = ChatListScreen(
        state = shown,
        listState = listState,
        actions = actions,
        onOpen = viewModel::openSession,
        onNewChat = { startProject = it; creating = true },
        onRefresh = viewModel::refreshNow,
        onCycleTheme = viewModel::cycleTheme,
        onDisconnect = viewModel::disconnect,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(scheme.background)) {
        if (maxWidth >= 840.dp) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.width(380.dp).fillMaxHeight()) { ChatList(state) }
                VerticalDivider(color = scheme.outlineVariant)
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (state.selectedSessionId == null) {
                        Text("Pick a chat", style = MaterialTheme.typography.titleLarge, color = scheme.onSurfaceVariant)
                    } else {
                        ChatScreen(state, viewModel, actions, showBack = false)
                    }
                }
            }
        } else {
            BackHandler(enabled = state.selectedSessionId != null) { viewModel.closeSession() }
            // The screen that leaves keeps its last state until the animation is over.
            AnimatedContent(
                targetState = state,
                contentKey = { it.selectedSessionId != null },
                transitionSpec = {
                    val forward = targetState.selectedSessionId != null
                    (slideInHorizontally { if (forward) it / 4 else -it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { if (forward) -it / 4 else it / 4 } + fadeOut())
                },
                label = "screen",
            ) { shown ->
                val chat = shown.selectedSessionId != null
                saved.SaveableStateProvider(if (chat) "chat" else "list") {
                    if (chat) ChatScreen(shown, viewModel, actions, showBack = true) else ChatList(shown)
                }
            }
        }
        AnimatedVisibility(visible = creating, enter = slideInVertically { it / 3 } + fadeIn(), exit = slideOutVertically { it / 3 } + fadeOut()) {
            NewChatScreen(
                state = state,
                startProject = startProject,
                onClose = { creating = false },
                onStart = { directory, agent, model, text, done ->
                    viewModel.startChat(directory, agent, model, text) { ok ->
                        if (ok) creating = false
                        done(ok)
                    }
                },
            )
        }
    }
}
