package dev.gunsweat.remoteagent.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.BuildConfig
import dev.gunsweat.remoteagent.data.AppUiState
import dev.gunsweat.remoteagent.data.RecentConnection
import dev.gunsweat.remoteagent.data.ThemeMode
import dev.gunsweat.remoteagent.ui.components.LogoMark
import dev.gunsweat.remoteagent.ui.components.Pill
import dev.gunsweat.remoteagent.ui.components.SectionLabel
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons

@Composable
fun BootScreen() {
    val ext = AppColors.extended
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(ext.gradientStart, ext.gradientEnd)))
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(size = 64.dp)
            Spacer(Modifier.height(20.dp))
            Text("RemoteAgent", style = MaterialTheme.typography.titleLarge, color = scheme.onBackground)
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.4.dp, color = scheme.primary)
            Spacer(Modifier.height(10.dp))
            Text("Reconnecting to your computer…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ConnectScreen(
    state: AppUiState,
    onConnect: (String, String?) -> Unit,
    onRecent: (RecentConnection) -> Unit,
    onForget: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf(state.linkInput) }
    var password by rememberSaveable { mutableStateOf("") }

    if (scanning) {
        ScannerScreen(
            onCode = {
                scanning = false
                link = it
                onConnect(it, null)
            },
            onClose = { scanning = false },
        )
        return
    }

    fun submit() {
        if (state.connecting || link.isBlank()) return
        focusManager.clearFocus()
        onConnect(link.trim(), password.takeIf { it.isNotBlank() })
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(ext.gradientStart, ext.gradientEnd))),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(72.dp))
            LogoMark(size = 76.dp)
            Spacer(Modifier.height(24.dp))
            Text("Connect your computer", style = MaterialTheme.typography.headlineMedium, color = scheme.onBackground, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(
                "Run “remoteagent pair” in a terminal there, then scan the code it shows.",
                style = MaterialTheme.typography.bodyLarge,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = { scanning = true },
                enabled = !state.connecting,
                modifier = Modifier.fillMaxWidth().height(60.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                if (state.connecting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = scheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("Connecting", style = MaterialTheme.typography.titleMedium)
                } else {
                    Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Scan code", style = MaterialTheme.typography.titleMedium)
                }
            }
            TextButton(
                onClick = {
                    val copied = clipboard.getText()?.text?.trim().orEmpty()
                    if ("/auth/connect/" in copied) {
                        link = copied
                        onConnect(copied, null)
                    } else typing = true
                },
                enabled = !state.connecting,
                modifier = Modifier.padding(top = 6.dp).height(48.dp),
            ) { Text("Paste the link instead") }

            state.connectError?.let {
                Surface(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(18.dp), color = scheme.errorContainer) {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onErrorContainer, modifier = Modifier.padding(16.dp))
                }
            }
            AnimatedVisibility(visible = typing || state.needsPassword) {
                Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it.trim() },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Link from your computer") },
                        shape = RoundedCornerShape(18.dp),
                        maxLines = 4,
                        enabled = !state.connecting,
                    )
                    if (state.needsPassword) OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        enabled = !state.connecting,
                    )
                    Button(
                        onClick = { submit() },
                        enabled = !state.connecting && link.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) { Text("Connect") }
                }
            }

            if (state.recents.isNotEmpty()) {
                Spacer(Modifier.height(36.dp))
                Text("Your computers", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.recents.forEach { recent ->
                        RecentRow(recent, enabled = !state.connecting, onClick = { onRecent(recent) }, onForget = { onForget(recent.baseUrl) })
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
            Text(
                "Version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun RecentRow(
    recent: RecentConnection,
    enabled: Boolean,
    onClick: () -> Unit,
    onForget: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(scheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Cloud, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = recent.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = recent.baseUrl.removePrefix("https://").removePrefix("http://"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onForget, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Forget server", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
            }
        }
    }
}
