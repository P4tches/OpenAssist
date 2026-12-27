@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.openassist.core.data.SettingsRepository

internal val GeminiGradient = Brush.linearGradient(
    listOf(
        Color(0xFF8AB4F8),
        Color(0xFFB58AF7),
        Color(0xFFF28BC2)
    )
)

private val DarkBackgroundGradient = Brush.verticalGradient(
    listOf(Color(0xFF0E1020), Color(0xFF07070C))
)

private val LightBackgroundGradient = Brush.verticalGradient(
    listOf(Color(0xFFF7F5FF), Color(0xFFEEF2FB))
)

internal val LocalOpenAssistDarkTheme = staticCompositionLocalOf { true }

private val OpenAssistDarkColors = darkColorScheme(
    primary = Color(0xFF9D8CFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2A2545),
    onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFF8AB4F8),
    onSecondary = Color(0xFF10233D),
    background = Color(0xFF0A0A10),
    onBackground = Color.White,
    surface = Color(0xFF121318),
    onSurface = Color(0xFFE9E9F0),
    surfaceVariant = Color(0xFF1B1C22),
    onSurfaceVariant = Color(0xFFA7A8B5),
    outline = Color(0xFF3B3D47),
    outlineVariant = Color(0xFF2A2C34),
    error = Color(0xFFFF8A8A),
    onError = Color(0xFF3A0A0A),
    surfaceContainer = Color(0xFF14151C),
    surfaceContainerHigh = Color(0xFF1B1C22),
    surfaceContainerHighest = Color(0xFF262934)
)

private val OpenAssistLightColors = lightColorScheme(
    primary = Color(0xFF6750D8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E0FF),
    onPrimaryContainer = Color(0xFF211545),
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    background = Color(0xFFF7F6FC),
    onBackground = Color(0xFF17161F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1A22),
    surfaceVariant = Color(0xFFECEAF4),
    onSurfaceVariant = Color(0xFF5B5868),
    outline = Color(0xFF8E8A9C),
    outlineVariant = Color(0xFFD8D4E4),
    error = Color(0xFFB3261E),
    onError = Color.White,
    surfaceContainer = Color(0xFFF0EEF7),
    surfaceContainerHigh = Color(0xFFEAE7F3),
    surfaceContainerHighest = Color(0xFFE4E0EF)
)

/** Material 3 Expressive shape scale with larger, softer corners. */
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    largeIncreased = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(34.dp),
    extraLargeIncreased = RoundedCornerShape(42.dp),
    extraExtraLarge = RoundedCornerShape(52.dp)
)

/** Use Material 3 Expressive emphasized styles for headings, titles, and labels. */
private val ExpressiveTypography: Typography = run {
    val base = Typography()
    base.copy(
        headlineLarge = base.headlineLargeEmphasized,
        headlineMedium = base.headlineMediumEmphasized,
        headlineSmall = base.headlineSmallEmphasized,
        titleLarge = base.titleLargeEmphasized,
        titleMedium = base.titleMediumEmphasized,
        titleSmall = base.titleSmallEmphasized,
        labelLarge = base.labelLargeEmphasized,
        labelMedium = base.labelMediumEmphasized,
        labelSmall = base.labelSmallEmphasized
    )
}

/** Shared Material 3 Expressive theme used by all app screens. */
@Composable
fun OpenAssistTheme(
    mode: String = SettingsRepository.THEME_MODE_AUTO,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val darkTheme = resolveDarkTheme(mode, isSystemInDarkTheme())
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme: ColorScheme = when {
        useDynamic && darkTheme -> dynamicDarkColorScheme(context)
        useDynamic -> dynamicLightColorScheme(context)
        darkTheme -> OpenAssistDarkColors
        else -> OpenAssistLightColors
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    CompositionLocalProvider(LocalOpenAssistDarkTheme provides darkTheme) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = ExpressiveShapes,
            typography = ExpressiveTypography,
            content = content
        )
    }
}

@Composable
internal fun openAssistBackgroundGradient(): Brush =
    if (LocalOpenAssistDarkTheme.current) DarkBackgroundGradient else LightBackgroundGradient

@Composable
internal fun openAssistSuccessColor(): Color =
    if (LocalOpenAssistDarkTheme.current) Color(0xFF7CE7A5) else Color(0xFF1B7F4B)
