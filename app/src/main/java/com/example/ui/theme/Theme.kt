package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class AppThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

@Immutable
data class JCodeSemanticColors(
    val added: Color,
    val addedContainer: Color,
    val modified: Color,
    val modifiedContainer: Color,
    val deleted: Color,
    val deletedContainer: Color,
    val editorBackground: Color,
    val statusBarBackground: Color
)

private val DarkSemanticColors = JCodeSemanticColors(
    added = MintEmerald,
    addedContainer = MintEmeraldContainer,
    modified = AmberModified,
    modifiedContainer = AmberContainer,
    deleted = CoralError,
    deletedContainer = CoralErrorContainer,
    editorBackground = SlateBackground,
    statusBarBackground = SlateSurface
)

private val LightSemanticColors = JCodeSemanticColors(
    added = EmeraldLight,
    addedContainer = Color(0xFFDAFBE1),
    modified = AmberLight,
    modifiedContainer = Color(0xFFFFF8C5),
    deleted = CrimsonLight,
    deletedContainer = Color(0xFFFFEBE9),
    editorBackground = LightSurface,
    statusBarBackground = LightSurfaceVariant
)

val LocalJCodeColors = staticCompositionLocalOf { DarkSemanticColors }

private val DarkSlateColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OnElectricCyan,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = SlateTextPrimary,
    secondary = MintEmerald,
    onSecondary = Color(0xFF04210B),
    secondaryContainer = MintEmeraldContainer,
    onSecondaryContainer = SlateTextPrimary,
    tertiary = AmberModified,
    onTertiary = Color(0xFF281C00),
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = SlateTextPrimary,
    background = SlateBackground,
    onBackground = SlateTextPrimary,
    surface = SlateSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainer = SlateSurfaceVariant,
    surfaceContainerHigh = SlateSurfaceContainerHigh,
    surfaceContainerLow = SlateSurface,
    outline = SlateOutline,
    outlineVariant = SlateOutlineVariant,
    error = CoralError,
    onError = Color(0xFF330606),
    errorContainer = CoralErrorContainer,
    onErrorContainer = SlateTextPrimary
)

private val LightIdeColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = LightTextPrimary,
    secondary = EmeraldLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAFBE1),
    onSecondaryContainer = LightTextPrimary,
    tertiary = AmberLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF8C5),
    onTertiaryContainer = LightTextPrimary,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerLow = LightSurface,
    outline = LightOutline,
    outlineVariant = LightSurfaceVariant,
    error = CrimsonLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFEBE9),
    onErrorContainer = LightTextPrimary
)

private val JCodeShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun JCodeTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colorScheme = when {
        useDynamicColor -> if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        isDark -> DarkSlateColorScheme
        else -> LightIdeColorScheme
    }
    val semanticColors = if (isDark) DarkSemanticColors else LightSemanticColors

    androidx.compose.runtime.CompositionLocalProvider(LocalJCodeColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JCodeTypography,
            shapes = JCodeShapes,
            content = content
        )
    }
}
