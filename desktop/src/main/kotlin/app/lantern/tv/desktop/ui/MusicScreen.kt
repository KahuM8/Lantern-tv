package app.lantern.tv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lantern.tv.desktop.AppContainer
import app.lantern.tv.player.MusicPlayRequest
import app.lantern.tv.ui.music.MusicViewModel

@Composable
fun MusicScreen(container: AppContainer, onPlay: (MusicPlayRequest) -> Unit) {
    val viewModel = lanternViewModel("music") { MusicViewModel(container.addons, container.musicAddons) }
    val state by viewModel.state.collectAsState()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Column(Modifier.padding(horizontal = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Live music", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                state.busy?.let { Text(it, color = Palette.Accent) }
                state.message?.let { Text(it, color = Palette.Error) }
            }
        }
        when {
            state.loading -> item { Loading() }
            !state.hasMusicAddons -> item {
                Message(
                    "No music addons yet",
                    "Add an addon whose manifest includes the \"music\" type in Settings, and its shows appear here.",
                )
            }
            state.rows.isEmpty() -> item { Message("No shows found", "Your music addons didn't list any shows.") }
            else -> items(state.rows) { row ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.padding(horizontal = 32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SectionTitle(row.title)
                        SecondaryButton("Shuffle", { viewModel.shuffleRow(row, onPlay) }, enabled = state.busy == null)
                    }
                    ScrollRow {
                        items(row.shows) { show ->
                            Poster(
                                title = show.title,
                                imageUrl = show.artworkUrl,
                                subtitle = listOfNotNull(show.artist.takeIf { it.isNotBlank() }, show.where).joinToString("  ·  "),
                                onClick = { viewModel.playShow(show, onPlay) },
                                width = 180.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}
