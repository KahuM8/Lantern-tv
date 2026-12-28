package app.lantern.tv.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.R
import app.lantern.tv.domain.formatTime
import app.lantern.tv.ui.components.Artwork
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.ProgressLine
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import coil3.compose.AsyncImage

/**
 * The party screen: big artwork, band, venue and date, readable from across a room. It keeps the
 * screen on while it's open, and music keeps going until you leave it.
 */
@Composable
fun NowPlayingScreen(onExit: () -> Unit) {
    val container = LocalAppContainer.current
    val request = remember { container.pendingMusic }
    if (request == null) {
        LaunchedEffect(Unit) { onExit() }
        return
    }
    val appContext = LocalContext.current.applicationContext
    val viewModel = viewModel<MusicPlayerViewModel>(
        factory = viewModelFactory {
            initializer { MusicPlayerViewModel(appContext, container.okHttp, request, container.torrents) }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layout = LocalDeviceLayout.current

    BackHandler(onBack = onExit)
    KeepScreenOn()

    val track = state.current
    Box(Modifier.fillMaxSize().background(Palette.Background)) {
        // A blurred copy of the artwork fills the room with colour behind everything else.
        track?.show?.artworkUrl?.let { art ->
            AsyncImage(
                model = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(60.dp),
                alpha = 0.35f,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Palette.Background.copy(alpha = 0.3f), Palette.Background)),
            ),
        )

        val content = Modifier.fillMaxSize().safeDrawingPadding()
            .padding(horizontal = layout.horizontal * 1.5f, vertical = layout.vertical * 1.5f)
        when {
            state.error != null -> Message(
                title = "The music stopped",
                detail = state.error.orEmpty(),
                modifier = content,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("Try again", onClick = viewModel::retry)
                    TvButton("Leave", onClick = onExit)
                }
            }
            track == null -> Message(
                title = state.preparing ?: "Getting the show ready…",
                detail = "Torrents can take up to a minute to find people sharing them.",
                modifier = content,
            )
            else -> BoxWithConstraints(content) {
                val wide = maxWidth > maxHeight
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        CoverArt(state, Modifier.fillMaxHeight(0.85f))
                        Details(state, viewModel, Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        CoverArt(state, Modifier.fillMaxWidth())
                        Details(state, viewModel, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverArt(state: MusicPlayerState, modifier: Modifier) {
    val show = state.current?.show ?: return
    Artwork(
        url = show.artworkUrl,
        title = show.artist,
        modifier = modifier.aspectRatio(1f).clip(RoundedCornerShape(16.dp)),
    )
}

@Composable
private fun Details(state: MusicPlayerState, viewModel: MusicPlayerViewModel, modifier: Modifier) {
    val track = state.current ?: return
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(state.heading, color = Palette.Accent, style = MaterialTheme.typography.labelLarge)
        Text(
            track.show.artist,
            fontSize = 56.sp,
            lineHeight = 60.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(track.show.title, style = MaterialTheme.typography.headlineSmall, color = Palette.Text)
        track.show.where?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = Palette.TextMuted) }

        Text(
            listOfNotNull(track.number?.let { "$it." }, track.title).joinToString(" "),
            modifier = Modifier.padding(top = 20.dp),
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val fraction = if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f
        ProgressLine(fraction, Modifier.fillMaxWidth(), height = 6.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(state.positionMs), color = Palette.TextMuted)
            Text(
                if (state.isBuffering) "Buffering…" else formatTime(state.durationMs),
                color = Palette.TextMuted,
            )
        }

        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Previous", onClick = viewModel::previous, icon = R.drawable.ic_rewind)
            TvButton(
                if (state.isPlaying) "Pause" else "Play",
                onClick = viewModel::togglePlay,
                icon = if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                modifier = Modifier.focusRequester(playFocus),
            )
            TvButton("Next", onClick = viewModel::next, icon = R.drawable.ic_forward)
            TvButton("Shuffle", onClick = viewModel::toggleShuffle, icon = R.drawable.ic_audio, selected = state.shuffle)
        }

        if (state.upNext.isNotEmpty() && !state.shuffle) {
            Text("Up next", modifier = Modifier.padding(top = 16.dp), color = Palette.TextMuted)
            state.upNext.forEach { next ->
                Text(
                    "${next.title}  ·  ${next.show.artist}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/** TVs dim and start screensavers after a few minutes; that ruins a party. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
