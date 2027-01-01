package dev.gunsweat.remoteagent.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gunsweat.remoteagent.ui.theme.AppColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The sign of an agent: the same colour and shape everywhere, so chats are easy to tell apart. */
@Composable
fun AgentMark(source: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val ext = AppColors.extended
    val claude = source == "claude-code"
    val color = if (claude) ext.claude else ext.openCode
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(size * 0.27f)) {
            val line = this.size.width * 0.15f
            if (claude) {
                val middle = Offset(this.size.width / 2, this.size.height / 2)
                repeat(4) { i ->
                    val angle = PI * i / 4
                    val arm = Offset((cos(angle) * this.size.width / 2).toFloat(), (sin(angle) * this.size.width / 2).toFloat())
                    drawLine(Color.White, middle - arm, middle + arm, line, StrokeCap.Round)
                }
            } else {
                drawRoundRect(
                    Color.White,
                    topLeft = Offset(line, 0f),
                    size = Size(this.size.width - 2 * line, this.size.height),
                    cornerRadius = CornerRadius(line),
                    style = Stroke(line * 1.3f),
                )
            }
        }
    }
}
