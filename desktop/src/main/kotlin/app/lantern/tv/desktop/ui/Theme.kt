package app.lantern.tv.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The Android app's palette, so both apps look alike. */
object Palette {
    val Background = Color(0xFF11100E)
    val Surface = Color(0xFF1E1C19)
    val SurfaceRaised = Color(0xFF2B2824)
    val Text = Color(0xFFF3EEE6)
    val TextMuted = Color(0xFFB3AA9D)
    val Accent = Color(0xFFF2B35E)
    val OnAccent = Color(0xFF2A1B05)
    val Error = Color(0xFFFF9C8A)
}

@Composable
fun LanternTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Palette.OnAccent,
            secondary = Palette.Accent,
            onSecondary = Palette.OnAccent,
            secondaryContainer = Palette.SurfaceRaised,
            onSecondaryContainer = Palette.Accent,
            background = Palette.Background,
            onBackground = Palette.Text,
            surface = Palette.Background,
            onSurface = Palette.Text,
            surfaceVariant = Palette.Surface,
            onSurfaceVariant = Palette.TextMuted,
            surfaceContainer = Palette.Surface,
            surfaceContainerHigh = Palette.SurfaceRaised,
            surfaceContainerHighest = Palette.SurfaceRaised,
            outline = Palette.TextMuted,
            error = Palette.Error,
        ),
        typography = Typography(),
        content = content,
    )
}
