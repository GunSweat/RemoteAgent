package dev.gunsweat.remoteagent.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import dev.gunsweat.remoteagent.util.ScanArea
import dev.gunsweat.remoteagent.util.ScreenCode
import dev.gunsweat.remoteagent.util.ScreenShot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Cursor
import kotlin.math.exp
import kotlin.math.roundToInt

/** Set while the screen is being scanned. */
object ScreenScan {
    var onCode by mutableStateOf<((String) -> Unit)?>(null)
    var problem by mutableStateOf<String?>(null)
}

/** In the app's window this only starts the scan. The square is drawn over the screens by [ScreenScanner]. */
@Composable
fun ScannerScreen(onCode: (String) -> Unit, onClose: () -> Unit) {
    val done by rememberUpdatedState(onCode)
    val close by rememberUpdatedState(onClose)
    DisposableEffect(Unit) {
        ScreenScan.problem = null
        ScreenScan.onCode = { text ->
            ScreenScan.onCode = null
            if (text.isEmpty()) close() else done(text)
        }
        onDispose { ScreenScan.onCode = null }
    }
    BackHandler(onBack = onClose)
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(ScreenScan.problem ?: "Looking at your screen", textAlign = TextAlign.Center)
            Button(onClick = onClose) { Text("Back") }
        }
    }
}

/** Darkens every monitor, apart from a square that follows the mouse and reads the code inside it. */
@Composable
fun ScreenScanner() {
    var shots by remember { mutableStateOf<List<ScreenShot>>(emptyList()) }
    LaunchedEffect(Unit) {
        // Until the app's own window is gone from the screen.
        delay(350)
        runCatching { withContext(Dispatchers.IO) { ScreenShot.all() } }
            .onSuccess { shots = it }
            .onFailure {
                ScreenScan.problem = "The screen could not be read: ${it.message}"
                ScreenScan.onCode = null
            }
    }
    var side by remember { mutableStateOf(380f) }
    shots.forEach { shot -> Overlay(shot, side, onResize = { side = (side * it).coerceIn(160f, 800f) }) }
}

@Composable
private fun Overlay(shot: ScreenShot, side: Float, onResize: (Float) -> Unit) {
    val bounds = shot.bounds
    val state = rememberWindowState(
        placement = WindowPlacement.Fullscreen,
        position = WindowPosition(bounds.x.dp, bounds.y.dp),
        width = bounds.width.dp,
        height = bounds.height.dp,
    )
    Window(
        onCloseRequest = { ScreenScan.onCode?.invoke("") },
        state = state,
        title = "RemoteAgent scanner",
        undecorated = true,
        alwaysOnTop = true,
        resizable = false,
        onKeyEvent = {
            if (it.key == Key.Escape) ScreenScan.onCode?.invoke("")
            it.key == Key.Escape
        },
    ) {
        val picture = remember(shot) { shot.image.toComposeImageBitmap() }
        val density = LocalDensity.current.density
        var size by remember { mutableStateOf(IntSize.Zero) }
        var mouse by remember { mutableStateOf<Offset?>(null) }
        var middle by remember { mutableStateOf<Offset?>(null) }
        var wrong by remember { mutableStateOf(false) }
        val currentSide by rememberUpdatedState(side * density)

        // The square glides after the mouse.
        LaunchedEffect(Unit) {
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    val seconds = if (last == 0L) 0f else (now - last) / 1e9f
                    last = now
                    val target = mouse
                    val at = middle
                    middle = if (target == null || at == null) target else at + (target - at) * (1 - exp(-seconds / 0.07f))
                }
            }
        }
        LaunchedEffect(Unit) {
            while (true) {
                delay(120)
                val at = middle ?: continue
                if (size.width == 0) continue
                // From the window to the pixels of the picture.
                val sx = shot.image.width.toFloat() / size.width
                val sy = shot.image.height.toFloat() / size.height
                val edge = currentSide * sx
                val left = (at.x - currentSide / 2) * sx
                val top = (at.y - currentSide / 2) * sy
                // Looks a bit further than the square, to know how much of a code is inside.
                val code = withContext(Dispatchers.Default) {
                    ScreenCode.find(shot.image, (left - edge / 3).roundToInt(), (top - edge / 3).roundToInt(), (edge * 5 / 3).roundToInt(), (edge * 5 / 3).roundToInt())
                }
                wrong = false
                if (code == null || ScanArea.coverage(code.corners, left, top, edge) < ScanArea.NEEDED) continue
                if ("/auth/connect/" in code.text) {
                    ScreenScan.onCode?.invoke(code.text)
                    break
                }
                wrong = true
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR)))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Exit -> mouse = null
                                PointerEventType.Scroll -> onResize(if (event.changes.first().scrollDelta.y > 0) 0.9f else 1.1f)
                                PointerEventType.Press -> if (event.buttons.isSecondaryPressed) ScreenScan.onCode?.invoke("")
                                else -> mouse = event.changes.first().position
                            }
                        }
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(picture, dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()))
            }
            Canvas(modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                drawRect(Color.Black.copy(alpha = 0.55f))
                val at = middle ?: return@Canvas
                val edge = currentSide
                val start = Offset(at.x - edge / 2, at.y - edge / 2)
                val corner = CornerRadius(28.dp.toPx())
                drawRoundRect(Color.Transparent, start, Size(edge, edge), corner, blendMode = BlendMode.Clear)
                drawRoundRect(Color.White, start, Size(edge, edge), corner, style = Stroke(3.dp.toPx()))
            }
            // The picture shows through the clear square, because the dark layer is a layer of its own.
            Text(
                if (wrong) "That is not a RemoteAgent code" else "Move the square over the code. Scroll to resize, Esc to close.",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 48.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(16.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}
