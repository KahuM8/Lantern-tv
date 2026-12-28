package app.lantern.tv.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.PlaybackRequest
import app.lantern.tv.R
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.MediaKind
import app.lantern.tv.domain.TitleDetail
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.WatchRules
import app.lantern.tv.domain.formatTime
import app.lantern.tv.domain.videoKey
import app.lantern.tv.ui.browse.facts
import app.lantern.tv.ui.components.Artwork
import app.lantern.tv.ui.components.FocusTile
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.ProgressLine
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.DeviceLayout
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import coil3.compose.AsyncImage

@Composable
fun DetailScreen(ref: TitleRef, onPlay: (PlaybackRequest) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel = viewModel<DetailViewModel>(
        factory = viewModelFactory {
            initializer {
                DetailViewModel(ref, container.catalog, container.history, container.addons, container.resolver)
            }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val watched by viewModel.watched.collectAsStateWithLifecycle()
    val picker by viewModel.picker.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize()) {
        when (val current = state) {
            DetailState.Loading -> Text("Loading…", Modifier.align(Alignment.Center), color = Palette.TextMuted)
            is DetailState.Failed -> FailedContent(current.message, onRetry = viewModel::load)
            is DetailState.Ready -> ReadyContent(current, watched, viewModel)
        }
    }

    picker?.let { open ->
        StreamPicker(
            state = open,
            onDismiss = viewModel::closePicker,
            onPick = { stream ->
                val entry = watched.find { it.videoKey == open.target.videoKey }
                val start = if (open.startOver) 0L else WatchRules.resumePosition(entry)
                viewModel.closePicker()
                onPlay(PlaybackRequest(open.target, stream, start))
            },
        )
    }
}

@Composable
private fun FailedContent(message: String, onRetry: () -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestWhenReady { focused } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Message("This title didn't load", message) {
            TvButton(
                "Try again",
                onClick = onRetry,
                modifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
            )
        }
    }
}

@Composable
private fun ReadyContent(state: DetailState.Ready, watched: List<WatchEntry>, viewModel: DetailViewModel) {
    val item = state.detail.item
    val isSeries = item.ref.kind == MediaKind.SERIES
    val upNext = if (isSeries) WatchRules.nextUp(state.episodes, watched) else null
    val canPlay = !isSeries || upNext != null

    val playFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    // Series can't be played until episodes arrive, so focus waits for the button to be enabled.
    LaunchedEffect(canPlay) { if (canPlay) playFocus.requestWhenReady { hasFocus } }

    Backdrop(item.backdropUrl)
    val layout = LocalDeviceLayout.current
    if (!layout.isTv) {
        TouchContent(state, watched, viewModel) {
            PlayButtons(item.ref, upNext, state.episodesLoading, canPlay, watched, playFocus, viewModel)
        }
        return
    }
    Row(
        Modifier
            .fillMaxSize()
            .padding(start = layout.horizontal, end = layout.horizontal, top = layout.vertical)
            .onFocusChanged { hasFocus = it.hasFocus },
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        Column(
            Modifier.width(if (isSeries) 360.dp else 560.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!isSeries) Spacer(Modifier.height(40.dp))
            Text(
                item.title,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(state.detail.factLine(), style = MaterialTheme.typography.labelLarge, color = Palette.Accent)
            Text(
                item.overview.ifEmpty { "No description available." },
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextMuted,
                maxLines = 9,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            PlayButtons(item.ref, upNext, state.episodesLoading, canPlay, watched, playFocus, viewModel)
        }
        if (isSeries) {
            EpisodePanel(state, watched, viewModel, Modifier.weight(1f).fillMaxHeight())
        } else {
            Spacer(Modifier.weight(1f))
            Artwork(
                item.posterUrl,
                item.title,
                Modifier.padding(top = 40.dp).size(220.dp, 330.dp).clip(RoundedCornerShape(12.dp)),
            )
        }
    }
}

/** One scrolling column for phones and tablets. */
@Composable
private fun TouchContent(
    state: DetailState.Ready,
    watched: List<WatchEntry>,
    viewModel: DetailViewModel,
    playButtons: @Composable () -> Unit,
) {
    val item = state.detail.item
    val layout = LocalDeviceLayout.current
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = layout.horizontal, vertical = layout.vertical),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "about") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Artwork(
                            item.posterUrl,
                            item.title,
                            Modifier.size(112.dp, 168.dp).clip(RoundedCornerShape(10.dp)),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                state.detail.factLine(),
                                style = MaterialTheme.typography.labelLarge,
                                color = Palette.Accent,
                            )
                        }
                    }
                    playButtons()
                    Text(item.overview.ifEmpty { "No description available." }, color = Palette.TextMuted)
                }
            }
            if (item.ref.kind == MediaKind.SERIES) {
                if (state.detail.episodeGroups.size > 1) {
                    item(key = "groups") { GroupRow(state, viewModel) }
                }
                if (state.episodes.isEmpty()) {
                    // PlayButtons already says when episodes are loading.
                    if (!state.episodesLoading) item(key = "status") { EpisodeStatus(state, viewModel) }
                } else {
                    items(state.episodes, key = { "${it.season}-${it.number}" }) { episode ->
                        val key = videoKey(item.ref, episode.season, episode.number)
                        EpisodeRow(episode, watched.find { it.videoKey == key }) { viewModel.findStreams(episode) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(state: DetailState.Ready, viewModel: DetailViewModel) {
    LazyRow(
        Modifier.fillMaxWidth().focusRestorer(),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.detail.episodeGroups, key = { it.id }) { group ->
            TvButton(group.label, onClick = { viewModel.selectGroup(group) }, selected = group == state.group)
        }
    }
}

/** Explains an empty episode list: still loading, failed, or not published. */
@Composable
private fun EpisodeStatus(state: DetailState.Ready, viewModel: DetailViewModel) {
    val error = state.episodesError
    when {
        state.episodesLoading -> Text("Loading episodes…", color = Palette.TextMuted)
        error != null -> Message("Episodes didn't load", error) {
            TvButton("Try again", onClick = { state.group?.let(viewModel::selectGroup) })
        }
        else -> Message(
            "No episodes listed yet",
            "The catalog hasn't published an episode list for this title.",
        )
    }
}

@Composable
private fun PlayButtons(
    ref: TitleRef,
    upNext: Episode?,
    episodesLoading: Boolean,
    canPlay: Boolean,
    watched: List<WatchEntry>,
    playFocus: FocusRequester,
    viewModel: DetailViewModel,
) {
    val entry = watched.find { it.videoKey == videoKey(ref, upNext?.season, upNext?.number) }
    val resumeAt = WatchRules.resumePosition(entry)
    val suffix = upNext?.let { " ${it.code}" }.orEmpty()
    val label = when {
        resumeAt > 0 -> "Resume$suffix from ${formatTime(resumeAt)}"
        entry?.finished == true -> "Watch$suffix again"
        else -> "Play$suffix"
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (canPlay) {
            TvButton(
                label,
                onClick = { viewModel.findStreams(upNext) },
                modifier = Modifier.focusRequester(playFocus),
                icon = R.drawable.ic_play,
            )
            if (resumeAt > 0) {
                TvButton("Start from the beginning", onClick = { viewModel.findStreams(upNext, startOver = true) })
            }
        } else if (episodesLoading) {
            Text("Loading episodes…", color = Palette.TextMuted)
        }
    }
}

@Composable
private fun EpisodePanel(
    state: DetailState.Ready,
    watched: List<WatchEntry>,
    viewModel: DetailViewModel,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.detail.episodeGroups.size > 1) GroupRow(state, viewModel)
        if (state.episodes.isEmpty()) {
            EpisodeStatus(state, viewModel)
        } else {
            val upNext = WatchRules.nextUp(state.episodes, watched)
            val listState = rememberLazyListState()
            LaunchedEffect(state.group) {
                val index = state.episodes.indexOf(upNext)
                if (index > 0) listState.scrollToItem(index)
            }
            LazyColumn(
                Modifier.fillMaxSize().focusRestorer(),
                state = listState,
                contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 6.dp, bottom = DeviceLayout.Tv.vertical),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.episodes, key = { "${it.season}-${it.number}" }) { episode ->
                    val key = videoKey(state.detail.item.ref, episode.season, episode.number)
                    EpisodeRow(episode, watched.find { it.videoKey == key }) { viewModel.findStreams(episode) }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, entry: WatchEntry?, onClick: () -> Unit) {
    FocusTile(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(
            Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (episode.stillUrl != null) {
                AsyncImage(
                    model = episode.stillUrl,
                    contentDescription = null,
                    modifier = Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "${episode.number}. ${episode.title}",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val facts = listOfNotNull(
                    episode.airDate,
                    "Filler".takeIf { episode.isFiller },
                    "Watched".takeIf { entry?.finished == true },
                )
                if (facts.isNotEmpty()) {
                    Text(
                        facts.joinToString("  ·  "),
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.Accent,
                    )
                }
                if (episode.overview.isNotEmpty()) {
                    Text(
                        episode.overview,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (WatchRules.resumePosition(entry) > 0) {
                    ProgressLine(entry?.fraction ?: 0f, Modifier.padding(top = 4.dp), height = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun Backdrop(url: String?) {
    if (url != null) {
        AsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alpha = 0.45f,
        )
    }
    Box(
        Modifier.fillMaxSize().background(
            Brush.horizontalGradient(
                0f to Palette.Background,
                0.55f to Palette.Background.copy(alpha = 0.8f),
                1f to Palette.Background.copy(alpha = 0.35f),
            ),
        ),
    )
}

private fun TitleDetail.factLine(): String = listOfNotNull(
    item.facts().ifEmpty { null },
    runtimeMinutes?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "$it min" },
    status,
).joinToString("  ·  ")
