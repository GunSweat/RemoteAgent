package dev.gunsweat.remoteagent.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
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
    onCycleTheme: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = AppColors.extended
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { onConnect(it, null) }
    }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val passwordFocus = remember { FocusRequester() }
    var link by rememberSaveable { mutableStateOf(state.linkInput) }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.linkInput) {
        if (state.linkInput.isNotBlank() && link.isBlank()) link = state.linkInput
    }
    LaunchedEffect(state.needsPassword) {
        if (state.needsPassword) {
            runCatching { passwordFocus.requestFocus() }
        }
    }

    fun submit() {
        if (state.connecting || link.isBlank()) return
        focusManager.clearFocus()
        onConnect(link.trim(), password.takeIf { it.isNotBlank() })
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(ext.gradientStart, ext.gradientEnd))),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(scheme.primary.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.06f),
                    radius = size.width * 0.85f,
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.88f, size.height * 0.06f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(scheme.tertiary.copy(alpha = 0.08f), Color.Transparent),
                    center = Offset(size.width * 0.05f, size.height * 0.72f),
                    radius = size.width * 0.75f,
                ),
                radius = size.width * 0.75f,
                center = Offset(size.width * 0.05f, size.height * 0.72f),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .systemBarsPadding()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    LogoMark(size = 42.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("RemoteAgent", style = MaterialTheme.typography.titleLarge, color = scheme.onBackground)
                        Text(
                            "OpenCode and Claude Code",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onCycleTheme) {
                        Text(
                            text = "Theme · ${themeLabel(state.themeMode)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(34.dp))
                Text(
                    text = "All your agents,\none app.",
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 40.sp),
                    color = scheme.onBackground,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Run “remoteagent pair” on your computer and scan the code. Your OpenCode and Claude Code chats show up here.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(24.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = scheme.surface,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                    shadowElevation = 2.dp,
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel("Connect your computer")
                        OutlinedTextField(
                            value = link,
                            onValueChange = { link = it.trim() },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text("https://…/auth/connect/…", color = scheme.onSurfaceVariant.copy(alpha = 0.65f), fontSize = 14.sp)
                            },
                            leadingIcon = {
                                Icon(AppIcons.Cloud, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                TextButton(
                                    onClick = {
                                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                        if (pasted.isNotBlank()) {
                                            link = pasted
                                            val looksComplete = pasted.contains("/auth/connect/") || pasted.contains("#pair=") ||
                                                pasted.contains("password=") || pasted.contains("auth_token=") || pasted.contains("#token=")
                                            if (looksComplete) {
                                                focusManager.clearFocus()
                                                onConnect(pasted, password.takeIf { it.isNotBlank() })
                                            }
                                        }
                                    },
                                ) {
                                    Text("Paste", style = MaterialTheme.typography.labelLarge)
                                }
                            },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                            shape = RoundedCornerShape(14.dp),
                            minLines = 2,
                            maxLines = 4,
                            singleLine = false,
                            enabled = !state.connecting,
                        )

                        if (state.connectError != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = scheme.errorContainer,
                                border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.3f)),
                            ) {
                                Row(modifier = Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.Top) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = scheme.error, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = state.connectError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onErrorContainer,
                                    )
                                }
                            }
                        }

                        if (state.needsPassword) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus),
                                label = { Text("Password") },
                                placeholder = { Text("Password") },
                                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(19.dp)) },
                                trailingIcon = {
                                    TextButton(onClick = { showPassword = !showPassword }) {
                                        Text(if (showPassword) "Hide" else "Show", style = MaterialTheme.typography.labelMedium)
                                    }
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                textStyle = MaterialTheme.typography.bodyMedium,
                                enabled = !state.connecting,
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                scanner.launch(
                                    ScanOptions()
                                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                        .setPrompt("Scan the code from “remoteagent pair”")
                                        .setBeepEnabled(false)
                                        .setOrientationLocked(true),
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            enabled = !state.connecting,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Scan QR code", style = MaterialTheme.typography.labelLarge)
                        }

                        Button(
                            onClick = { submit() },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            enabled = !state.connecting && link.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            if (state.connecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = scheme.onPrimary,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(if (state.booting) "Reconnecting…" else "Connecting…", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text("Connect", style = MaterialTheme.typography.labelLarge)
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Default.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            text = "Each code works once and for 5 minutes. Remove a phone any time with “remoteagent remove”.",
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FeatureLine("Read along live while an agent works")
                    FeatureLine("Answer, stop and start chats from your phone")
                    FeatureLine("Approve or refuse what an agent wants to do")
                }

                if (state.recents.isNotEmpty()) {
                    Spacer(Modifier.height(28.dp))
                    SectionLabel("Your computers")
                    Spacer(Modifier.height(9.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.recents.forEach { recent ->
                            RecentRow(
                                recent = recent,
                                enabled = !state.connecting,
                                onClick = { onRecent(recent) },
                                onForget = { onForget(recent.baseUrl) },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(28.dp))
                Text(
                    text = "RemoteAgent ${BuildConfig.VERSION_NAME}",
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun FeatureLine(text: String) {
    val ext = AppColors.extended
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ext.success, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(9.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

private fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "Auto"
    ThemeMode.DARK -> "Dark"
    ThemeMode.LIGHT -> "Light"
}
