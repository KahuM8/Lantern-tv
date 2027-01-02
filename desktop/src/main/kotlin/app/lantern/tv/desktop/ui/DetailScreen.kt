package app.lantern.tv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.addon.AddonOutcome
import app.lantern.tv.desktop.AppContainer
import app.lantern.tv.desktop.PlaybackRequest
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.MediaKind
import app.lantern.tv.domain.StreamSource
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.WatchRules
import app.lantern.tv.domain.videoKey
import app.lantern.tv.ui.detail.DetailState
import app.lantern.tv.ui.detail.DetailViewModel
import app.lantern.tv.ui.detail.PickerState
import coil3.compose.AsyncImage

@Composable
fun DetailScreen(
    ref: TitleRef,
    storeKey: String,
    container: AppContainer,
    catalog: CatalogHub,
    onBack: () -> Unit,
    onPlay: (PlaybackRequest) -> Unit,
) {
    val viewModel = lanternViewModel(storeKey) {
        DetailViewModel(ref, catalog, container.history, container.addons, container.resolver)
    }
    val state by viewModel.state.collectAsState()
    val watched by viewModel.watched.collectAsState()
    val picker by viewModel.picker.collectAsState()

    Box(Modifier.fillMaxSize()) {
        when (val s = state) {
            DetailState.Loading -> Loading(Modifier.fillMaxSize())
            is DetailState.Failed -> Message("Couldn't open this title", s.message) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Try again", viewModel::load)
                    SecondaryButton("Back", onBack)
                }
            }
            is DetailState.Ready -> ReadyDetail(
                state = s,
                watched = watched,
                onFind = viewModel::findStreams,
                onGroup = viewModel::selectGroup,
                onRetryEpisodes = { s.group?.let(viewModel::selectGroup) },
            )
        }
        TextButton(onClick = onBack, modifier = Modifier.padding(16.dp)) {
            Text("‹  Back", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        }
        picker?.let { p ->
            StreamPicker(
                state = p,
                onDismiss = viewModel::closePicker,
                onPick = { stream ->
                    val entry = watched.find { it.videoKey == p.target.videoKey }
                    val start = if (p.startOver) 0L else WatchRules.resumePosition(entry)
                    viewModel.closePicker()
                    onPlay(PlaybackRequest(p.target, stream, start))
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadyDetail(
    state: DetailState.Ready,
    watched: List<WatchEntry>,
    onFind: (Episode?, Boolean) -> Unit,
    onGroup: (app.lantern.tv.domain.EpisodeGroup) -> Unit,
    onRetryEpisodes: () -> Unit,
) {
    val detail = state.detail
    val item = detail.item
    val isSeries = item.ref.kind == MediaKind.SERIES

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Box(Modifier.fillMaxWidth().heightIn(min = 420.dp)) {
                val art = item.backdropUrl ?: item.posterUrl
                if (art != null) {
                    AsyncImage(
                        model = art,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(listOf(Palette.Background.copy(alpha = 0.35f), Palette.Background)),
                    ),
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.horizontalGradient(listOf(Palette.Background.copy(alpha = 0.9f), Color.Transparent)),
                    ),
                )
                Column(
                    Modifier.align(Alignment.BottomStart).padding(start = 40.dp, end = 40.dp, top = 80.dp, bottom = 24.dp)
                        .widthIn(max = 760.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(item.title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item.year?.let { Pill(it.toString()) }
                        detail.runtimeMinutes?.let { Pill("${it / 60}h ${it % 60}m".removePrefix("0h ")) }
                        item.rating?.let { Pill("★ %.1f".format(it)) }
                        detail.episodeCount?.let { Pill("$it episodes") }
                        detail.status?.let { Pill(it) }
                        item.genres.take(4).forEach { Pill(it) }
                    }
                    if (item.overview.isNotBlank()) {
                        Text(item.overview, color = Palette.TextMuted, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                    PlayButtons(state, watched, isSeries, onFind)
                }
            }
        }

        if (isSeries && detail.episodeGroups.isNotEmpty()) {
            item {
                FlowRow(
                    Modifier.padding(horizontal = 40.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    detail.episodeGroups.forEach { group ->
                        Chip(group.label, selected = group == state.group, onClick = { onGroup(group) })
                    }
                }
            }
            when {
                state.episodesLoading -> item { Loading() }
                state.episodesError != null -> item {
                    Message("Couldn't load episodes", state.episodesError) { SecondaryButton("Try again", onRetryEpisodes) }
                }
                state.episodes.isEmpty() -> item {
                    Text("No episodes listed yet.", color = Palette.TextMuted, modifier = Modifier.padding(horizontal = 40.dp))
                }
                else -> items(state.episodes) { episode ->
                    val entry = watched.find { it.videoKey == videoKey(item.ref, episode.season, episode.number) }
                    EpisodeRow(episode, entry, onClick = { onFind(episode, false) })
                }
            }
        }
    }
}

@Composable
private fun PlayButtons(
    state: DetailState.Ready,
    watched: List<WatchEntry>,
    isSeries: Boolean,
    onFind: (Episode?, Boolean) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!isSeries) {
            val entry = watched.find { it.videoKey == state.detail.item.ref.key }
            val resume = WatchRules.resumePosition(entry)
            if (resume > 0) {
                PrimaryButton("▶  Resume from ${app.lantern.tv.domain.formatTime(resume)}", { onFind(null, false) })
                SecondaryButton("Start over", { onFind(null, true) })
            } else {
                PrimaryButton("▶  Play", { onFind(null, false) })
            }
        } else {
            val next = WatchRules.nextUp(state.episodes, watched)
            if (next != null) {
                val entry = watched.find { it.videoKey == videoKey(state.detail.item.ref, next.season, next.number) }
                val resume = WatchRules.resumePosition(entry)
                PrimaryButton(
                    (if (resume > 0) "▶  Resume " else "▶  Play ") + next.code,
                    { onFind(next, false) },
                )
                if (resume > 0) SecondaryButton("Start over", { onFind(next, true) })
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, entry: WatchEntry?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.width(220.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Palette.SurfaceRaised)) {
            if (episode.stillUrl != null) {
                AsyncImage(
                    model = episode.stillUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(episode.number.toString(), style = MaterialTheme.typography.headlineMedium, color = Palette.TextMuted,
                    modifier = Modifier.align(Alignment.Center))
            }
            if (entry != null && entry.fraction > 0f) {
                LinearProgressIndicator(
                    progress = { if (entry.finished) 1f else entry.fraction },
                    color = Palette.Accent,
                    trackColor = Color.Black.copy(alpha = 0.5f),
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(episode.code, color = Palette.Accent, style = MaterialTheme.typography.labelLarge)
                if (episode.isFiller) Pill("Filler")
                if (entry?.finished == true) Pill("Watched")
            }
            Text(episode.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            episode.airDate?.let { Text(it, color = Palette.TextMuted, style = MaterialTheme.typography.bodySmall) }
            if (episode.overview.isNotBlank()) {
                Text(episode.overview, color = Palette.TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Drawn over the detail screen rather than in a separate dialog window, so its size always comes
 * from the app window and the list inside it can never be measured without a height limit.
 */
@Composable
private fun StreamPicker(state: PickerState, onDismiss: () -> Unit, onPick: (StreamSource) -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 820.dp)
                .fillMaxWidth()
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Surface)
                // Clicks inside the panel shouldn't fall through and close it.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pick a stream", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        state.target.item.title + (state.target.episode?.let { "  ·  ${it.code}" } ?: ""),
                        color = Palette.TextMuted,
                    )
                }
                TextButton(onClick = onDismiss) { Text("Close", color = Palette.Text) }
            }

            val found = state.outcomes.filterIsInstance<AddonOutcome.Found>()
            val failed = state.outcomes.filterIsInstance<AddonOutcome.Failed>()
            val streams = found.flatMap { it.streams }
            // English, Japanese and Korean first, then untagged, then the rest, as on the TV.
            val sections = streams.groupBy { it.audio }.toSortedMap(compareBy { it.ordinal })
            val hidden = found.sumOf { it.unsupported }

            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!state.hasAddons && streams.isEmpty() && !state.searching) {
                    item {
                        Message(
                            "No addons installed",
                            "Add an addon in Settings to find streams. The sample titles play without one.",
                        )
                    }
                }
                sections.forEach { (group, list) ->
                    item {
                        Text(
                            "${group.label}  ·  ${list.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = Palette.Accent,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                        )
                    }
                    items(list) { stream -> StreamRow(stream, onClick = { onPick(stream) }) }
                }
                if (state.searching) item { Loading() }
                if (!state.searching && streams.isEmpty() && state.hasAddons) {
                    item { Message("No streams found", "None of your addons had a playable link for this.") }
                }
                if (hidden > 0) {
                    item {
                        Text(
                            "$hidden link${if (hidden == 1) "" else "s"} hidden because Lantern only plays direct links.",
                            color = Palette.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                items(failed) { outcome ->
                    Text(
                        "${outcome.provider}: ${outcome.message}",
                        color = Palette.Error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun StreamRow(stream: StreamSource, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(64.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Background).padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stream.quality.label, color = Palette.Accent, fontWeight = FontWeight.SemiBold) }
        Column(Modifier.weight(1f)) {
            Text(stream.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val info = listOfNotNull(stream.provider, stream.detail?.takeIf { it.isNotBlank() }).joinToString("  ·  ")
            Text(info, color = Palette.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
