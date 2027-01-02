package dev.gunsweat.remoteagent

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.notify.AlertService
import dev.gunsweat.remoteagent.notify.ReplyReceiver
import dev.gunsweat.remoteagent.ui.AppRoot
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.theme.RemoteAgentTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels { viewModelFactory { initializer { AppViewModel(SecureStore(applicationContext)) } } }

    private var connected: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Not again when the screen is only rebuilt.
        if (savedInstanceState == null) openFromAlert(intent)
        followConnection()
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            RemoteAgentTheme(state.themeMode) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                    AppRoot(state = state, viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromAlert(intent)
    }

    /** Alerts come from the computer the app is connected to. */
    private fun followConnection() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.map { it.active?.baseUrl }.distinctUntilChanged().collect { url ->
                    // Nothing connected yet is not the same as disconnected.
                    if (url == null && connected == null) return@collect
                    connected = url
                    SecureStore(applicationContext).setAlertsTarget(url)
                    AlertService.sync(applicationContext)
                }
            }
        }
    }

    private fun openFromAlert(intent: Intent) {
        val session = intent.getStringExtra(ReplyReceiver.SESSION)?.takeIf { it.isNotBlank() } ?: return
        val url = intent.getStringExtra(ReplyReceiver.BASE_URL) ?: return
        viewModel.openWhenConnected(url, session)
    }

    override fun onStart() {
        super.onStart()
        AlertService.appOnScreen = true
        viewModel.setForeground(true)
    }

    override fun onStop() {
        AlertService.appOnScreen = false
        viewModel.setForeground(false)
        super.onStop()
    }
}
