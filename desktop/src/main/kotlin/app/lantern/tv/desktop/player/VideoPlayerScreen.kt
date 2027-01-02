package app.lantern.tv.desktop.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.lantern.tv.desktop.AppContainer
import app.lantern.tv.desktop.LocalKeys
import app.lantern.tv.desktop.LocalWindowControls
import app.lantern.tv.desktop.PlaybackRequest
import app.lantern.tv.desktop.ui.Message
import app.lantern.tv.desktop.ui.Palette
import app.lantern.tv.desktop.ui.PrimaryButton
import app.lantern.tv.desktop.ui.SecondaryButton
import app.lantern.tv.domain.formatTime
import kotlinx.coroutines.delay

private const val HIDE_CONTROLS_AFTER_MS = 3_000L

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VideoPlayerScreen(request: PlaybackRequest, container: AppContainer, onBack: () -> Unit) {
    if (!Vlc.available) {
        val uri = LocalUriHandler.current
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Message("VLC is needed to play video", Vlc.MISSING_MESSAGE) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Get VLC", { uri.openUri(Vlc.DOWNLOAD_URL) })
                    SecondaryButton("Back", onBack)
                }
            }
        }
        return
    }

    val window = LocalWindowControls.current
    val keys = LocalKeys.current
    var lastActivity by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var controlsVisible by remember { mutableStateOf(true) }
    val wake = {
        lastActivity = System.currentTimeMillis()
        controlsVisible = true
    }

    val player = remember {
        val holder = arrayOfNulls<VideoPlayer>(1)
        VideoPlayer(
            request = request,
            history = container.history,
            http = container.http,
            appScope = container.appScope,
            onVideoClick = { holder[0]?.togglePlay(); wake() },
            onVideoDoubleClick = { window.toggleFullscreen() },
            onMouseMoved = { wake() },
        ).also { holder[0] = it }
    }
    val state by player.state.collectAsState()

    DisposableEffect(player) {
        keys.handler = handler@{ event ->
            if (event.type != KeyEventType.KeyDown) return@handler false
            wake()
            when (event.key) {
                Key.Spacebar, Key.K, Key.MediaPlayPause -> player.togglePlay()
                Key.DirectionLeft, Key.J -> player.seekBy(-SEEK_STEP_MS)
                Key.DirectionRight, Key.L -> player.seekBy(SEEK_STEP_MS)
                Key.DirectionUp -> player.setVolume(player.state.value.volume + 5)
                Key.DirectionDown -> player.setVolume(player.state.value.volume - 5)
                Key.M -> player.toggleMute()
                Key.F -> window.toggleFullscreen()
                Key.Escape -> if (window.isFullscreen()) window.setFullscreen(false) else onBack()
                else -> return@handler false
            }
            true
        }
        onDispose {
            keys.handler = null
            if (window.isFullscreen()) window.setFullscreen(false)
            player.release()
        }
    }

    // VLC can only draw into a window that's on screen, so wait for the panel before starting.
    LaunchedEffect(player) {
        while (!player.component.videoSurfaceComponent().isDisplayable) delay(50)
        player.start()
    }

    // In full screen the controls get out of the way once the mouse stops moving.
    val fullscreen = window.isFullscreen()
    LaunchedEffect(lastActivity, fullscreen, state.isPlaying) {
        if (!fullscreen || !state.isPlaying) {
            controlsVisible = true
            return@LaunchedEffect
        }
        delay(HIDE_CONTROLS_AFTER_MS)
        controlsVisible = false
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).onPointerEvent(PointerEventType.Move) { wake() },
    ) {
        AnimatedVisibility(!fullscreen || controlsVisible) {
            Row(
                Modifier.fillMaxWidth().background(Palette.Background).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) { Text("‹  Back", color = Palette.Text) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(state.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    state.subtitle?.let {
                        Text(it, color = Palette.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
                Text(
                    request.stream.title,
                    color = Palette.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(360.dp).padding(end = 12.dp),
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            SwingPanel(background = Color.Black, factory = { player.component }, modifier = Modifier.fillMaxSize())
        }

        AnimatedVisibility(!fullscreen || controlsVisible || state.error != null) {
            Controls(player, state, fullscreen, onFullscreen = { window.toggleFullscreen() })
        }
    }
}

@Composable
private fun Controls(player: VideoPlayer, state: PlayerUiState, fullscreen: Boolean, onFullscreen: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showSubtitleDialog by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().background(Palette.Background).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val status = when {
            state.error != null -> state.error
            state.ended -> "Finished."
            state.isBuffering -> "Loading…"
            else -> null
        }
        if (status != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(status, color = if (state.error != null) Palette.Error else Palette.TextMuted, modifier = Modifier.weight(1f, fill = false))
                if (state.error != null) PrimaryButton("Try again", player::retry)
            }
        }

        val fraction = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(formatTime(dragging?.let { (it * state.durationMs).toLong() } ?: state.positionMs), color = Palette.TextMuted)
            Slider(
                value = dragging ?: fraction.coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let(player::seekToFraction)
                    dragging = null
                },
                enabled = state.canSeek,
                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                modifier = Modifier.weight(1f),
            )
            Text(if (state.durationMs > 0) formatTime(state.durationMs) else "--:--", color = Palette.TextMuted)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ControlButton("⟲ 10", enabled = state.canSeek) { player.seekBy(-SEEK_STEP_MS) }
            ControlButton(if (state.isPlaying) "❚❚  Pause" else "▶  Play") { player.togglePlay() }
            ControlButton("10 ⟳", enabled = state.canSeek) { player.seekBy(SEEK_STEP_MS) }

            Box(Modifier.weight(1f))

            TrackMenu(
                label = "Audio",
                options = state.audio,
                footer = null,
                onSelect = player::selectAudio,
            )
            TrackMenu(
                label = "Subtitles",
                options = state.subtitles,
                footer = "Load from a link…" to { showSubtitleDialog = true },
                onSelect = player::selectSubtitle,
            )
            ControlButton(if (state.muted) "🔇" else "🔊") { player.toggleMute() }
            Slider(
                value = if (state.muted) 0f else state.volume.coerceIn(0, 150) / 150f,
                onValueChange = { player.setVolume((it * 150).toInt()) },
                colors = SliderDefaults.colors(thumbColor = Palette.Text, activeTrackColor = Palette.Text),
                modifier = Modifier.width(120.dp),
            )
            ControlButton(if (fullscreen) "Exit full screen" else "Full screen", onClick = onFullscreen)
        }
        Text(
            "Space: play/pause   ←/→: 10 seconds   ↑/↓: volume   M: mute   F or double-click: full screen   Esc: back",
            color = Palette.TextMuted.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (showSubtitleDialog) {
        SubtitleDialog(
            status = state.subtitleStatus,
            onLoad = player::loadSubtitle,
            onDismiss = { showSubtitleDialog = false },
        )
    }
}

@Composable
private fun ControlButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(text, color = if (enabled) Palette.Text else Palette.TextMuted.copy(alpha = 0.5f))
    }
}

@Composable
private fun TrackMenu(
    label: String,
    options: List<TrackOption>,
    footer: Pair<String, () -> Unit>?,
    onSelect: (TrackOption) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ControlButton(label, enabled = options.isNotEmpty() || footer != null) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            (if (option.selected) "✓  " else "     ") + option.label,
                            color = if (option.selected) Palette.Accent else Palette.Text,
                        )
                    },
                    onClick = {
                        onSelect(option)
                        open = false
                    },
                )
            }
            if (footer != null) {
                DropdownMenuItem(
                    text = { Text(footer.first, color = Palette.Text) },
                    onClick = {
                        footer.second()
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
private fun SubtitleDialog(status: String?, onLoad: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Palette.Surface).padding(24.dp).width(520.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Load subtitles", style = MaterialTheme.typography.titleLarge)
            Text("Paste a link to an SRT or VTT file.", color = Palette.TextMuted)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                placeholder = { Text("https://…/subtitles.srt") },
                modifier = Modifier.fillMaxWidth(),
            )
            status?.let { Text(it, color = Palette.TextMuted) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Load", { onLoad(url) }, enabled = url.isNotBlank())
                SecondaryButton("Close", onDismiss)
            }
        }
    }
}
