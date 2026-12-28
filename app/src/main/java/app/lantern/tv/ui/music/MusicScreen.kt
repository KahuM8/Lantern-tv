package app.lantern.tv.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.R
import app.lantern.tv.player.MusicPlayRequest
import app.lantern.tv.ui.components.MediaCard
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette

@Composable
fun MusicScreen(onPlay: (MusicPlayRequest) -> Unit) {
    val container = LocalAppContainer.current
    val layout = LocalDeviceLayout.current
    val viewModel = viewModel<MusicViewModel>(
        factory = viewModelFactory { initializer { MusicViewModel(container.addons, container.musicAddons) } },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val edge = Modifier.padding(horizontal = layout.horizontal)

    when {
        !state.loading && !state.hasMusicAddons -> Message(
            title = "No music addons yet",
            detail = "Add a music addon in Settings and its shows appear here. " +
                "Try tools/sample-addon/server.py to see how one works.",
            modifier = edge.padding(top = layout.vertical),
        )
        !state.loading && state.rows.isEmpty() -> Message(
            title = "Nothing to play",
            detail = "Your music addons didn't list any shows. Check that they're running.",
            modifier = edge.padding(top = layout.vertical),
        )
        else -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = layout.vertical),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            val status = state.busy ?: state.message
            if (status != null) {
                item("status") {
                    Text(
                        status,
                        modifier = edge,
                        color = if (state.message != null) Palette.Error else Palette.TextMuted,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            items(state.rows, key = { "${it.addonKey}|${it.catalogId}" }) { row ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        edge.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            row.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TvButton(
                            label = "Shuffle",
                            icon = R.drawable.ic_audio,
                            enabled = state.busy == null,
                            onClick = { viewModel.shuffleRow(row, onPlay) },
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = layout.horizontal),
                        horizontalArrangement = Arrangement.spacedBy(layout.gutter),
                    ) {
                        items(row.shows, key = { it.id }) { show ->
                            MediaCard(
                                title = show.title,
                                subtitle = show.where,
                                imageUrl = show.artworkUrl,
                                aspectRatio = 1f, // album-style square art
                                width = 150.dp,
                                onClick = { viewModel.playShow(show, onPlay) },
                            )
                        }
                    }
                }
            }
        }
    }
}
