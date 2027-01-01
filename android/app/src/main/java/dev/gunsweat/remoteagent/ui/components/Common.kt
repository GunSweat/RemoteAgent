package dev.gunsweat.remoteagent.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.data.StreamStatus
import dev.gunsweat.remoteagent.ui.theme.AppColors

@Composable
fun LogoMark(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val shape = RoundedCornerShape(size * 0.28f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF1565C0), Color(0xFF42A5F5)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = ">_",
            color = Color(0xFFFFFFFF),
            fontFamily = AppColors.mono,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.34f).sp,
            letterSpacing = (-0.5).sp,
        )
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp, pulsing: Boolean = false) {
    val alpha = if (pulsing) 0.75f else 1f
    Box(
        modifier = Modifier
            .size(size + 6.dp)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color.copy(alpha = alpha)),
        )
    }
}

fun streamLabel(status: StreamStatus): String = when (status) {
    StreamStatus.LIVE -> "Live"
    StreamStatus.CONNECTING -> "Connecting"
    StreamStatus.RECONNECTING -> "Reconnecting"
    StreamStatus.PAUSED -> "Paused"
    StreamStatus.IDLE -> "Offline"
}

@Composable
fun streamColor(status: StreamStatus): Color = when (status) {
    StreamStatus.LIVE -> AppColors.extended.success
    StreamStatus.CONNECTING, StreamStatus.RECONNECTING -> AppColors.extended.warning
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun ConnectionBadge(status: StreamStatus, modifier: Modifier = Modifier, showLabel: Boolean = true) {
    val color by animateColorAsState(streamColor(status), label = "streamColor")
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = if (showLabel) 9.dp else 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color = color, size = 6.dp)
        if (showLabel) {
            Spacer(Modifier.width(3.dp))
            Text(
                text = streamLabel(status),
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    background: Color = MaterialTheme.colorScheme.surfaceVariant,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun AppSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            shape = RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            actionColor = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun DotSeparator(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text("·", color = color.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
}
