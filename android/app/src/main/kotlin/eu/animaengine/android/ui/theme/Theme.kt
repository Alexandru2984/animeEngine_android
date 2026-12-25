package eu.animaengine.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The desktop design system's tokens (docs/design-system.md), so both
// editions look like one product. Two are darker here, for WCAG 2.2 AA
// (ThemeContrastTest): the light accent, from #5163E8, so that text in it
// reads at 4.5:1 on panels too; and the outline of fields and other
// controls, from #9CA3AF light and #6B7280 dark, to stand out at 3:1.
private val Dark = darkColorScheme(
    primary = Color(0xFF7C8EFF),
    onPrimary = Color(0xFF15181E),
    primaryContainer = Color(0xFF2C3466),
    onPrimaryContainer = Color(0xFFE0E4FF),
    secondary = Color(0xFFA68EFF),
    onSecondary = Color(0xFF15181E),
    background = Color(0xFF15181E),
    onBackground = Color(0xFFE8EAEF),
    surface = Color(0xFF15181E),
    onSurface = Color(0xFFE8EAEF),
    surfaceVariant = Color(0xFF1E222B),
    onSurfaceVariant = Color(0xFFA8ADB7),
    surfaceContainer = Color(0xFF1E222B),
    surfaceContainerHigh = Color(0xFF262B36),
    outline = Color(0xFF7D8491),
    error = Color(0xFFF26565),
    onError = Color(0xFF15181E),
)

private val Light = lightColorScheme(
    primary = Color(0xFF4D5FE4),
    onPrimary = Color(0xFFFBFBFC),
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF1A1D4F),
    secondary = Color(0xFF5A44D6),
    onSecondary = Color(0xFFFBFBFC),
    background = Color(0xFFFBFBFC),
    onBackground = Color(0xFF1A1D23),
    surface = Color(0xFFFBFBFC),
    onSurface = Color(0xFF1A1D23),
    surfaceVariant = Color(0xFFF2F3F6),
    onSurfaceVariant = Color(0xFF5A6070),
    surfaceContainer = Color(0xFFF2F3F6),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    outline = Color(0xFF7D8491),
    error = Color(0xFFC7322F),
    onError = Color(0xFFFBFBFC),
)

fun animaColors(dark: Boolean): ColorScheme = if (dark) Dark else Light

@Composable
fun AnimaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = animaColors(dark), content = content)
}
