package dev.gunsweat.remoteagent.platform

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.WindowCompat
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.notify.AlertService
import java.io.InputStream

/** A file chosen to be attached. [size] is -1 if unknown. */
class PickedFile(val name: String, val size: Long, val mime: String, val open: () -> InputStream?)

/** How the computer lists this device. */
fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

/** Returns what opens the file chooser. */
@Composable
fun rememberFilePicker(onPick: (PickedFile) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPick(context.describe(uri))
    }
    return { launcher.launch(arrayOf("*/*")) }
}

private fun Context.describe(uri: Uri): PickedFile {
    var name = "attachment"
    var size = -1L
    runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
    }
    return PickedFile(name, size, contentResolver.getType(uri) ?: "application/octet-stream") { contentResolver.openInputStream(uri) }
}

/** The switch for notifications. */
class AlertsSwitch(val on: Boolean, val toggle: () -> Unit)

/** Null where there are no alerts. */
@Composable
fun rememberAlertsSwitch(): AlertsSwitch? {
    val context = LocalContext.current.applicationContext
    val store = remember { SecureStore(context) }
    var on by remember { mutableStateOf(store.alertsEnabled()) }
    fun set(value: Boolean) {
        on = value
        store.setAlertsEnabled(value)
        AlertService.sync(context)
    }
    fun openSettings() = context.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) set(true) else openSettings()
    }
    return AlertsSwitch(on) {
        when {
            on -> set(false)
            NotificationManagerCompat.from(context).areNotificationsEnabled() -> set(true)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> openSettings()
        }
    }
}

/** Dark icons on a light app and the other way round. */
@Composable
fun SystemBars(dark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** On a phone the keyboard's Enter starts a new line. */
fun Modifier.sendOnEnter(send: () -> Unit): Modifier = this
