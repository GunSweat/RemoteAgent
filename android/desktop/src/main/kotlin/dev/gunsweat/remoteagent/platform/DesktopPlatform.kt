package dev.gunsweat.remoteagent.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.nio.file.Files

/** A file chosen to be attached. [size] is -1 if unknown. */
class PickedFile(val name: String, val size: Long, val mime: String, val open: () -> InputStream?)

/** How the computer lists this device. */
fun deviceName(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("PC") + " (PC app)"

/** Returns what opens the file chooser. */
@Composable
fun rememberFilePicker(onPick: (PickedFile) -> Unit): () -> Unit = {
    val dialog = FileDialog(null as Frame?, "Attach a file", FileDialog.LOAD)
    dialog.isVisible = true
    val name = dialog.file
    if (name != null) {
        val file = File(dialog.directory, name)
        val mime = runCatching { Files.probeContentType(file.toPath()) }.getOrNull() ?: "application/octet-stream"
        onPick(PickedFile(file.name, file.length(), mime) { file.inputStream() })
    }
}

class AlertsSwitch(val on: Boolean, val toggle: () -> Unit)

/** The PC app has no alerts. */
@Composable
fun rememberAlertsSwitch(): AlertsSwitch? = null

/** There are no system bars to colour. */
@Composable
fun SystemBars(dark: Boolean) = Unit

/** Enter sends, Shift+Enter starts a new line. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.sendOnEnter(send: () -> Unit): Modifier = onPreviewKeyEvent {
    val enter = (it.key == Key.Enter || it.key == Key.NumPadEnter) && !it.isShiftPressed
    if (enter && it.type == KeyEventType.KeyDown) send()
    enter
}
