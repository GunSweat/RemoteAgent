package dev.gunsweat.remoteagent.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.ScanArea
import kotlinx.coroutines.delay
import zxingcpp.BarcodeReader
import java.util.concurrent.Executors

/** Full-screen camera that looks for the code of `remoteagent pair`. Tap to focus, pinch to zoom. */
@Composable
fun ScannerScreen(onCode: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(allowed()) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        refused = !it
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    // The permission can also be given in the system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = allowed() }
    BackHandler(onBack = onClose)
    val view = LocalView.current
    DisposableEffect(view) {
        val bars = (context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { if (before != null) bars.isAppearanceLightStatusBars = before }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        when {
            granted -> Camera(onCode = onCode, onClose = onClose)
            refused -> Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("RemoteAgent needs the camera to scan the code", color = Color.White, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text("You can also paste the link instead.", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Button(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text("Open settings") }
                TextButton(onClick = onClose) { Text("Back", color = Color.White) }
            }
        }
    }
}

@Composable
private fun Camera(onCode: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val currentOnCode by rememberUpdatedState(onCode)
    var wrong by remember { mutableStateOf(0) }
    var torch by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }

    val controller = remember {
        LifecycleCameraController(context).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            // Codes on a screen are often small in the picture, so look closely.
            // Preview and reader get pictures of the same shape, so that they show the same.
            previewResolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(android.util.Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
        }
    }
    val preview = remember { PreviewView(context) }
    DisposableEffect(controller, lifecycle) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val reader = BarcodeReader().apply {
            options.formats = setOf(BarcodeReader.Format.QR_CODE)
            options.tryInvert = true
            options.tryRotate = true
            options.tryHarder = true
            options.tryDownscale = true
        }
        var found = false
        controller.setImageAnalysisAnalyzer(worker) { image ->
            val seen = image.use {
                val code = runCatching { reader.read(it) }.getOrNull()?.firstOrNull { result -> result.text != null }
                    ?: return@use null
                val at = code.position
                val corners = floatArrayOf(
                    at.topLeft.x.toFloat(), at.topLeft.y.toFloat(), at.topRight.x.toFloat(), at.topRight.y.toFloat(),
                    at.bottomRight.x.toFloat(), at.bottomRight.y.toFloat(), at.bottomLeft.x.toFloat(), at.bottomLeft.y.toFloat(),
                )
                val crop = it.cropRect
                val points = ScanArea.toBuffer(corners, it.imageInfo.rotationDegrees, crop.left, crop.top, crop.width(), crop.height())
                Triple(code.text.orEmpty(), points, Matrix(it.imageInfo.sensorToBufferTransformMatrix))
            } ?: return@setImageAnalysisAnalyzer
            main.execute {
                if (found) return@execute
                val (text, points, sensorToBuffer) = seen
                // From the camera's picture to the screen, to compare with the square drawn there.
                val toScreen = Matrix()
                val sensorToView = preview.sensorToViewTransform ?: return@execute
                if (!sensorToBuffer.invert(toScreen)) return@execute
                toScreen.postConcat(sensorToView)
                toScreen.mapPoints(points)
                val square = frame(preview.width.toFloat(), preview.height.toFloat(), preview.resources.displayMetrics.density)
                if (ScanArea.coverage(points, square.left, square.top, square.width) < ScanArea.NEEDED) return@execute
                if ("/auth/connect/" in text) {
                    found = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnCode(text)
                } else wrong++
            }
        }
        runCatching { controller.bindToLifecycle(lifecycle) }.onFailure { problem = true }
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            worker.shutdown()
        }
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }
    var showWrong by remember { mutableStateOf(false) }
    LaunchedEffect(wrong) {
        if (wrong > 0) {
            showWrong = true
            delay(2500)
            showWrong = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                preview.apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        // Only a code inside this square counts.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val square = frame(size.width, size.height, density)
            val side = square.width
            val corner = CornerRadius(28.dp.toPx())
            val start = square.topLeft
            drawRect(Color.Black.copy(alpha = 0.5f))
            drawRoundRect(Color.Transparent, start, Size(side, side), corner, blendMode = BlendMode.Clear)
            drawRoundRect(Color.White, start, Size(side, side), corner, style = Stroke(3.dp.toPx()))
        }
        Column(modifier = Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                RoundButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White) }
                RoundButton(onClick = { torch = !torch }, active = torch) {
                    Icon(AppIcons.Torch, contentDescription = if (torch) "Light off" else "Light on", tint = if (torch) Color.Black else Color.White)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Scan the code on your computer",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    problem -> "The camera could not be opened. Paste the link instead."
                    showWrong -> "That is not a RemoteAgent code"
                    else -> "Run “remoteagent pair” in a terminal to show it"
                },
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 28.dp),
            )
        }
    }
}

/** The square in the middle, in pixels of the screen. */
private fun frame(width: Float, height: Float, density: Float): Rect {
    val side = minOf(width * 0.76f, height * 0.5f)
    return Rect(Offset((width - side) / 2, (height - side) / 2 - 24 * density), Size(side, side))
}

@Composable
private fun RoundButton(onClick: () -> Unit, active: Boolean = false, content: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).clip(CircleShape).background(if (active) Color.White else Color.Black.copy(alpha = 0.45f)),
        content = content,
    )
}
