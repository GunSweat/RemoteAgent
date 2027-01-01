package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/** Android's back button, which the shared screens use, is the Escape key here. */
object Back {
    internal val handlers = mutableListOf<() -> Unit>()

    fun press(): Boolean = handlers.lastOrNull()?.also { it() } != null
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current by rememberUpdatedState(onBack)
    DisposableEffect(enabled) {
        val handler = { current() }
        if (enabled) Back.handlers.add(handler)
        onDispose { Back.handlers.remove(handler) }
    }
}
