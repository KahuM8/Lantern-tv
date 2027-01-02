package app.lantern.tv.desktop.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lantern.tv.desktop.LocalKeys
import app.lantern.tv.desktop.ui.Message
import app.lantern.tv.desktop.ui.Palette
import app.lantern.tv.desktop.ui.PrimaryButton
import app.lantern.tv.desktop.ui.SecondaryButton
import app.lantern.tv.domain.formatTime
import app.lantern.tv.player.MusicPlayRequest
import coil3.compose.AsyncImage

@Composable
fun MusicPlayerScreen(request: MusicPlayRequest, onBack: () -> Unit) {
    if (!Vlc.available) {
        val uri = LocalUriHandler.current
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Message("VLC is needed to play music", Vlc.MISSING_MESSAGE) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Get VLC", { uri.openUri(Vlc.DOWNLOAD_URL) })
                    SecondaryButton("Back", onBack)
                }
            }
        }
        return
    }

    val player = remember { MusicPlayer(request) }
    val state by player.state.collectAsState()
    val keys = LocalKeys.current

    DisposableEffect(player) {
        keys.handler = handler@{ event ->
            if (event.type != KeyEventType.KeyDown) return@handler false
            when (event.key) {
                Key.Spacebar, Key.MediaPlayPause -> player.togglePlay()
                Key.DirectionRight, Key.MediaNext -> player.skip(1)
                Key.DirectionLeft, Key.MediaPrevious -> player.skip(-1)
                Key.Escape -> onBack()
                else -> return@handler false
            }
            true
        }
        onDispose {
            keys.handler = null
            player.release()
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        TextButton(onClick = onBack) { Text("‹  Back", color = Palette.Text, style = MaterialTheme.typography.titleMedium) }

        state.error?.let {
            Message(state.heading, it)
            return@Column
        }

        val track = state.current
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp), modifier = Modifier.weight(1f)) {
            Column(Modifier.widthIn(max = 520.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(320.dp).clip(RoundedCornerShape(16.dp)).background(Palette.SurfaceRaised)) {
                    track?.show?.artworkUrl?.let {
                        AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } ?: Text("♪", style = MaterialTheme.typography.displayLarge, color = Palette.Accent, modifier = Modifier.align(Alignment.Center))
                }
                Text(state.heading, color = Palette.TextMuted)
                Text(
                    track?.title ?: "Nothing to play",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                track?.show?.let { show ->
                    Text(listOfNotNull(show.artist.takeIf { it.isNotBlank() }, show.where).joinToString("  ·  "), color = Palette.TextMuted)
                }
                Progress(state, player)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton("⏮", { player.skip(-1) })
                    PrimaryButton(if (state.isPlaying) "❚❚  Pause" else "▶  Play", player::togglePlay)
                    SecondaryButton("⏭", { player.skip(1) })
                    if (state.isBuffering && track != null) Text("Loading…", color = Palette.TextMuted)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(state.queue) { index, item ->
                        val current = index == state.index
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (current) Palette.SurfaceRaised else Palette.Background)
                                .clickable { player.jumpTo(index) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("${index + 1}", color = if (current) Palette.Accent else Palette.TextMuted)
                            Column {
                                Text(item.title, color = if (current) Palette.Accent else Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.show.title, color = Palette.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Progress(state: MusicPlayerState, player: MusicPlayer) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(formatTime(state.positionMs), color = Palette.TextMuted)
        Slider(
            value = dragging ?: fraction.coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let(player::seekToFraction)
                dragging = null
            },
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
            modifier = Modifier.weight(1f),
        )
        Text(if (state.durationMs > 0) formatTime(state.durationMs) else "--:--", color = Palette.TextMuted)
    }
}
