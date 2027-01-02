package app.lantern.tv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.desktop.AppContainer
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.ui.browse.BrowseViewModel
import app.lantern.tv.ui.browse.RowState

@Composable
fun BrowseScreen(
    section: Section,
    storeKey: String,
    container: AppContainer,
    catalog: CatalogHub,
    onOpen: (TitleRef) -> Unit,
    onResume: (WatchEntry) -> Unit,
) {
    val viewModel = lanternViewModel(storeKey) { BrowseViewModel(section, catalog, container.history) }
    val rows by viewModel.rows.collectAsState()
    val continueWatching by viewModel.continueWatching.collectAsState()

    LazyColumn(
        state = rememberLazyListState(),
        contentPadding = PaddingValues(vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Column(Modifier.padding(horizontal = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    section.heading(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (!container.hasTmdbKey && section != Section.ANIME) {
                    Text(
                        "Films and series are showing sample titles. Add a free TMDB key in Settings to browse everything.",
                        color = Palette.TextMuted,
                    )
                }
            }
        }
        val resume = continueWatching.orEmpty()
        if (resume.isNotEmpty()) {
            item(key = "continue") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle("Continue watching", Modifier.padding(horizontal = 32.dp))
                    ScrollRow {
                        items(resume) { entry ->
                            Poster(
                                title = entry.title,
                                imageUrl = entry.backdropUrl ?: entry.posterUrl,
                                subtitle = entry.episode?.let { "S${entry.season ?: 1} E$it" + (entry.episodeTitle?.let { t -> " · $t" } ?: "") },
                                progress = entry.fraction,
                                wide = true,
                                width = 260.dp,
                                onClick = { onResume(entry) },
                            )
                        }
                    }
                }
            }
        }
        items(rows, key = { it.id }) { row -> CatalogRow(row, onOpen, onRetry = { viewModel.load(row.id) }) }
    }
}

@Composable
private fun CatalogRow(row: RowState, onOpen: (TitleRef) -> Unit, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(row.title, Modifier.padding(horizontal = 32.dp))
        when (val content = row.content) {
            RowState.Content.Loading -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.CenterStart) {
                Loading()
            }
            is RowState.Content.Failed -> Row(
                Modifier.padding(horizontal = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(content.message, color = Palette.Error)
                SecondaryButton("Try again", onRetry)
            }
            is RowState.Content.Ready -> if (content.items.isEmpty()) {
                Text("Nothing here right now.", color = Palette.TextMuted, modifier = Modifier.padding(horizontal = 32.dp))
            } else {
                ScrollRow {
                    items(content.items) { item ->
                        Poster(
                            title = item.title,
                            imageUrl = item.posterUrl,
                            subtitle = listOfNotNull(item.year?.toString(), item.rating?.let { "★ %.1f".format(it) })
                                .joinToString("  ·  ").ifEmpty { null },
                            onClick = { onOpen(item.ref) },
                        )
                    }
                }
            }
        }
    }
}

private fun Section.heading(): String = when (this) {
    Section.HOME -> "Home"
    Section.MOVIES -> "Movies"
    Section.SERIES -> "Series"
    Section.ANIME -> "Anime"
}
