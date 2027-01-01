package dev.gunsweat.remoteagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.ui.AppRoot
import dev.gunsweat.remoteagent.ui.AppViewModel
import dev.gunsweat.remoteagent.ui.theme.RemoteAgentTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels { viewModelFactory { initializer { AppViewModel(SecureStore(applicationContext)) } } }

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
