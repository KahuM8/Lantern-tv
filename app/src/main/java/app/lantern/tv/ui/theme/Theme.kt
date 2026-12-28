package app.lantern.tv.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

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

/**
 * Spacing for the kind of device we're on. TVs get wide margins because some crop the picture's
 * edges; phones and tablets get compact ones and touch controls.
 */
data class DeviceLayout(val isTv: Boolean, val horizontal: Dp, val vertical: Dp, val gutter: Dp) {
    companion object {
        val Tv = DeviceLayout(isTv = true, horizontal = 48.dp, vertical = 27.dp, gutter = 24.dp)
        val Touch = DeviceLayout(isTv = false, horizontal = 16.dp, vertical = 16.dp, gutter = 16.dp)
    }
}

val LocalDeviceLayout = staticCompositionLocalOf { DeviceLayout.Tv }

@Composable
fun LanternTheme(layout: DeviceLayout, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Palette.OnAccent,
            secondaryContainer = Palette.SurfaceRaised,
            onSecondaryContainer = Palette.Accent,
            background = Palette.Background,
            onBackground = Palette.Text,
            surface = Palette.Background,
            onSurface = Palette.Text,
            surfaceVariant = Palette.Surface,
            onSurfaceVariant = Palette.TextMuted,
            inverseSurface = Palette.Text,
            inverseOnSurface = Palette.Background,
            error = Palette.Error,
        ),
    ) {
        CompositionLocalProvider(LocalContentColor provides Palette.Text, LocalDeviceLayout provides layout) {
            Box(Modifier.fillMaxSize().background(Palette.Background)) { content() }
        }
    }
}
