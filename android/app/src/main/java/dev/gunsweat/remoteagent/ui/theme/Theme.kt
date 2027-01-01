package dev.gunsweat.remoteagent.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.gunsweat.remoteagent.data.ThemeMode

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7CC4FF),
    onPrimary = Color(0xFF04223D),
    primaryContainer = Color(0xFF123252),
    onPrimaryContainer = Color(0xFFCFE7FF),
    secondary = Color(0xFF9CC7EE),
    onSecondary = Color(0xFF3B2800),
    secondaryContainer = Color(0xFF1B3A59),
    onSecondaryContainer = Color(0xFFD3E8FF),
    tertiary = Color(0xFF93C5FD),
    onTertiary = Color(0xFF0B2545),
    tertiaryContainer = Color(0xFF1B3252),
    onTertiaryContainer = Color(0xFFCFE4FF),
    background = Color(0xFF0C0F13),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF0C0F13),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF18212B),
    onSurfaceVariant = Color(0xFF9DAAB8),
    surfaceContainerLowest = Color(0xFF090D11),
    surfaceContainerLow = Color(0xFF0E141A),
    surfaceContainer = Color(0xFF121A22),
    surfaceContainerHigh = Color(0xFF17212B),
    surfaceContainerHighest = Color(0xFF1D2935),
    outline = Color(0xFF2C3B4A),
    outlineVariant = Color(0xFF1E2A35),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF3F1517),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFDDE5EC),
    inverseOnSurface = Color(0xFF18212A),
    scrim = Color(0xFF000000),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1565C0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6EAFF),
    onPrimaryContainer = Color(0xFF062B52),
    secondary = Color(0xFF3B6591),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD6EAFF),
    onSecondaryContainer = Color(0xFF062B52),
    tertiary = Color(0xFF1D4ED8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDBEAFE),
    onTertiaryContainer = Color(0xFF102A56),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9EEF4),
    onSurfaceVariant = Color(0xFF526071),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE9EFF5),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFFC5D0DB),
    outlineVariant = Color(0xFFDDE5EC),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    inverseSurface = Color(0xFF1E293B),
    inverseOnSurface = Color(0xFFF1F5F9),
    scrim = Color(0xFF000000),
)

@Immutable
data class ExtendedColors(
    val codeBackground: Color,
    val codeBorder: Color,
    val codeHeader: Color,
    val inlineCodeBackground: Color,
    val inlineCodeText: Color,
    val userBubble: Color,
    val userBubbleBorder: Color,
    val assistantAvatar: Color,
    val assistantAvatarText: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val reasoningBackground: Color,
    val toolBackground: Color,
    val toolHeader: Color,
    val diffAddBackground: Color,
    val diffAddText: Color,
    val diffDelBackground: Color,
    val diffDelText: Color,
    val diffHunkBackground: Color,
    val diffHunkText: Color,
    val syntaxKeyword: Color,
    val syntaxString: Color,
    val syntaxComment: Color,
    val syntaxNumber: Color,
    val syntaxType: Color,
    val syntaxFunction: Color,
    val syntaxAnnotation: Color,
    val syntaxMeta: Color,
    val codeText: Color,
    val gradientStart: Color,
    val gradientEnd: Color,
    val claude: Color,
    val openCode: Color,
)

private val DarkExtended = ExtendedColors(
    codeBackground = Color(0xFF080C11),
    codeBorder = Color(0xFF1F2B37),
    codeHeader = Color(0xFF0D131A),
    inlineCodeBackground = Color(0xFF1B2632),
    inlineCodeText = Color(0xFF9CD0FF),
    userBubble = Color(0xFF1A2C40),
    userBubbleBorder = Color(0xFF254867),
    assistantAvatar = Color(0xFF153250),
    assistantAvatarText = Color(0xFF8CCBFF),
    success = Color(0xFF4ADE80),
    successContainer = Color(0xFF112D1D),
    warning = Color(0xFFFBBF24),
    warningContainer = Color(0xFF32260D),
    reasoningBackground = Color(0xFF0E151C),
    toolBackground = Color(0xFF0E151D),
    toolHeader = Color(0xFF131C26),
    diffAddBackground = Color(0xFF0E2A1C),
    diffAddText = Color(0xFF86EFAC),
    diffDelBackground = Color(0xFF321518),
    diffDelText = Color(0xFFFCA5A5),
    diffHunkBackground = Color(0xFF122131),
    diffHunkText = Color(0xFF93C5FD),
    syntaxKeyword = Color(0xFFC4A5FF),
    syntaxString = Color(0xFF9BE7A8),
    syntaxComment = Color(0xFF6E8194),
    syntaxNumber = Color(0xFFF6B27A),
    syntaxType = Color(0xFF7DD3FC),
    syntaxFunction = Color(0xFFFDE68A),
    syntaxAnnotation = Color(0xFFF0ABFC),
    syntaxMeta = Color(0xFF93C5FD),
    codeText = Color(0xFFD7E3EE),
    gradientStart = Color(0xFF0B0F14),
    gradientEnd = Color(0xFF0F1B24),
    claude = Color(0xFFC8643F),
    openCode = Color(0xFF2F74C8),
)

private val LightExtended = ExtendedColors(
    codeBackground = Color(0xFFF8FAFC),
    codeBorder = Color(0xFFD7E0EA),
    codeHeader = Color(0xFFEEF3F8),
    inlineCodeBackground = Color(0xFFE8EEF5),
    inlineCodeText = Color(0xFF0F4C8A),
    userBubble = Color(0xFFE6F0FC),
    userBubbleBorder = Color(0xFFB3D6FA),
    assistantAvatar = Color(0xFFD5E8FC),
    assistantAvatarText = Color(0xFF1565C0),
    success = Color(0xFF15803D),
    successContainer = Color(0xFFDCFCE7),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFEF3C7),
    reasoningBackground = Color(0xFFF4F7FA),
    toolBackground = Color(0xFFF8FAFC),
    toolHeader = Color(0xFFEEF3F8),
    diffAddBackground = Color(0xFFDCFCE7),
    diffAddText = Color(0xFF166534),
    diffDelBackground = Color(0xFFFEE2E2),
    diffDelText = Color(0xFF991B1B),
    diffHunkBackground = Color(0xFFDBEAFE),
    diffHunkText = Color(0xFF1E40AF),
    syntaxKeyword = Color(0xFF7C3AED),
    syntaxString = Color(0xFF047857),
    syntaxComment = Color(0xFF6B7C8F),
    syntaxNumber = Color(0xFFC2410C),
    syntaxType = Color(0xFF0369A1),
    syntaxFunction = Color(0xFFA16207),
    syntaxAnnotation = Color(0xFFBE185D),
    syntaxMeta = Color(0xFF1D4ED8),
    codeText = Color(0xFF1E293B),
    gradientStart = Color(0xFFF4F6F9),
    gradientEnd = Color(0xFFE8F1FB),
    claude = Color(0xFFD2693F),
    openCode = Color(0xFF1565C0),
)

val LocalExtendedColors = staticCompositionLocalOf { DarkExtended }

object AppColors {
    val extended: ExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalExtendedColors.current

    val mono: FontFamily = FontFamily.Monospace
}

val AppTypography = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.2.sp),
)

@Composable
fun RemoteAgentTheme(themeMode: ThemeMode, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalExtendedColors provides if (dark) DarkExtended else LightExtended) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = AppTypography,
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
