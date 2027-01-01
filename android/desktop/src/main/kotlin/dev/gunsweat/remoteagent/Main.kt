package dev.gunsweat.remoteagent

import androidx.activity.compose.Back
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.ui.AppRoot
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.screens.ScreenScan
import dev.gunsweat.remoteagent.ui.screens.ScreenScanner
import dev.gunsweat.remoteagent.ui.theme.RemoteAgentTheme

fun main() = application {
    val viewModel = remember { AppViewModel(SecureStore()) }
    val state by viewModel.state.collectAsState()
    Window(
        onCloseRequest = ::exitApplication,
        title = "RemoteAgent",
        icon = painterResource("icon.png"),
        state = rememberWindowState(size = DpSize(1100.dp, 780.dp)),
        // The app gets out of the way while the screen is scanned.
        visible = ScreenScan.onCode == null,
        onKeyEvent = { it.type == KeyEventType.KeyDown && it.key == Key.Escape && Back.press() },
    ) {
        RemoteAgentTheme(state.themeMode) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                AppRoot(state = state, viewModel = viewModel)
            }
        }
    }
    if (ScreenScan.onCode != null) ScreenScanner()
}
