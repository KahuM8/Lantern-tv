package app.lantern.tv.ui.browse

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.formatTime
import app.lantern.tv.ui.components.MediaCard
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

private const val CONTINUE_ROW = "continue"

/** What the billboard above the rows describes. */
private data class Billboard(val title: String, val facts: String, val overview: String, val imageUrl: String?)

@Composable
fun BrowseScreen(section: Section, onOpenTitle: (TitleRef) -> Unit) {
    val container = LocalAppContainer.current
    val layout = LocalDeviceLayout.current
    val viewModel = viewModel<BrowseViewModel>(
        key = "browse-${section.name}",
        factory = viewModelFactory {
            initializer { BrowseViewModel(section, container.catalog, container.history) }
        },
    )
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val resume by viewModel.continueWatching.collectAsStateWithLifecycle()

    // Card keys are "rowId|titleKey", because one title can appear in several rows.
    var lastFocused by rememberSaveable { mutableStateOf<String?>(null) }
    var entryKey by remember { mutableStateOf<String?>(null) }
    val entryFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }

    var focusedBillboard by remember { mutableStateOf<Billboard?>(null) }
    var shownBillboard by remember { mutableStateOf<Billboard?>(null) }

    // Decide once where focus lands: the card the user left from, otherwise the first available.
    LaunchedEffect(rows, resume) {
        val watching = resume
        if (entryKey != null || watching == null) return@LaunchedEffect
        // Rows finish loading in any order. Without a remembered card, wait for the rows above, so
        // focus doesn't jump to the middle of the page.
        entryKey = lastFocused?.takeIf { it in focusableKeys(watching, rows) }
            ?: focusableKeys(watching, rows.takeWhile { it.content != RowState.Content.Loading }).firstOrNull()
    }
    LaunchedEffect(entryKey) {
        if (entryKey != null) entryFocus.requestWhenReady { hasFocus }
    }
    // Wait for the user to settle before swapping artwork, so fast scrolling stays smooth.
    LaunchedEffect(focusedBillboard) {
        if (shownBillboard != null) delay(220)
        focusedBillboard?.let { shownBillboard = it }
    }

    fun cardModifier(key: String, billboard: Billboard?): Modifier {
        val base = if (key == entryKey) Modifier.focusRequester(entryFocus) else Modifier
        return base.onFocusChanged {
            if (it.isFocused) {
                lastFocused = key
                if (billboard != null) focusedBillboard = billboard
            }
        }
    }

    Column(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
        // On TV the header stays put and follows focus. Touch has no focus to follow, so there it
        // features the first title and scrolls away with the rows.
        if (layout.isTv) BillboardHeader(shownBillboard)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = layout.vertical),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val featured = if (layout.isTv) null else rows.firstNotNullOfOrNull { row ->
                (row.content as? RowState.Content.Ready)?.items?.firstOrNull()
            }
            if (featured != null) {
                item(key = "featured") {
                    BillboardHeader(featured.billboard(), Modifier.clickable { onOpenTitle(featured.ref) })
                }
            }
            val watching = resume.orEmpty()
            if (watching.isNotEmpty()) {
                item(key = CONTINUE_ROW) {
                    CarouselRow("Continue watching") {
                        items(watching, key = { it.ref.key }) { entry ->
                            MediaCard(
                                title = entry.title,
                                imageUrl = entry.backdropUrl ?: entry.posterUrl,
                                onClick = { onOpenTitle(entry.ref) },
                                modifier = cardModifier("$CONTINUE_ROW|${entry.ref.key}", entry.billboard()),
                                width = 200.dp,
                                aspectRatio = 16f / 9f,
                                subtitle = entry.subtitle(),
                                progress = entry.fraction,
                            )
                        }
                    }
                }
            }
            items(rows, key = { it.id }) { row ->
                when (val content = row.content) {
                    RowState.Content.Loading -> CarouselRow(row.title) {
                        items(7) {
                            Box(Modifier.size(112.dp, 168.dp).background(Palette.Surface, RoundedCornerShape(10.dp)))
                        }
                    }
                    is RowState.Content.Failed -> Column(
                        Modifier.padding(start = layout.gutter, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RowTitle(row.title)
                        Text(content.message, color = Palette.TextMuted)
                        TvButton(
                            "Try again",
                            onClick = {
                                // This button is about to disappear, so choose a new focus target.
                                lastFocused = null
                                entryKey = null
                                viewModel.load(row.id)
                            },
                            modifier = cardModifier("${row.id}|retry", null),
                        )
                    }
                    is RowState.Content.Ready -> if (content.items.isNotEmpty()) {
                        CarouselRow(row.title) {
                            items(content.items, key = { it.ref.key }) { item ->
                                MediaCard(
                                    title = item.title,
                                    imageUrl = item.posterUrl,
                                    onClick = { onOpenTitle(item.ref) },
                                    modifier = cardModifier("${row.id}|${item.ref.key}", item.billboard()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun focusableKeys(watching: List<WatchEntry>, rows: List<RowState>): List<String> =
    watching.map { "$CONTINUE_ROW|${it.ref.key}" } + rows.flatMap { row ->
        when (val content = row.content) {
            RowState.Content.Loading -> emptyList()
            is RowState.Content.Failed -> listOf("${row.id}|retry")
            is RowState.Content.Ready -> content.items.map { "${row.id}|${it.ref.key}" }
        }
    }

private fun CatalogItem.billboard() = Billboard(title, facts(), overview, backdropUrl ?: posterUrl)

private fun WatchEntry.billboard() =
    Billboard(title, subtitle(), "Picks up at ${formatTime(positionMs)}.", backdropUrl ?: posterUrl)

private fun WatchEntry.subtitle(): String {
    val left = "${((durationMs - positionMs) / 60_000).coerceAtLeast(1)} min left"
    val number = episode ?: return left
    return (if (season != null) "S$season E$number" else "Episode $number") + "  ·  " + left
}

fun CatalogItem.facts(): String = listOfNotNull(
    year?.toString(),
    rating?.let { "★ " + (Math.round(it * 10) / 10.0) },
    genres.take(3).joinToString(", ").ifEmpty { null },
).joinToString("  ·  ")

@Composable
private fun CarouselRow(title: String, content: LazyListScope.() -> Unit) {
    val layout = LocalDeviceLayout.current
    Column {
        RowTitle(title, Modifier.padding(start = layout.gutter))
        LazyRow(
            // Coming back to a row returns to the card the user left, not the nearest one.
            modifier = Modifier.fillMaxWidth().focusRestorer(),
            contentPadding = PaddingValues(
                start = layout.gutter, end = layout.horizontal, top = 10.dp, bottom = 10.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun RowTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun BillboardHeader(billboard: Billboard?, modifier: Modifier = Modifier) {
    val layout = LocalDeviceLayout.current
    Box(modifier.fillMaxWidth().height(224.dp)) {
        Crossfade(billboard?.imageUrl, label = "billboard") { url ->
            if (url != null) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(start = if (layout.isTv) 260.dp else 0.dp),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        // Two fades blend the artwork into the background on the left and bottom edges.
        Box(
            Modifier.fillMaxSize().background(
                if (layout.isTv) {
                    Brush.horizontalGradient(0.3f to Palette.Background, 0.75f to Color.Transparent)
                } else {
                    // Artwork fills the width here, so darken all of it to keep the text readable.
                    Brush.horizontalGradient(
                        0f to Palette.Background.copy(alpha = 0.9f), 1f to Palette.Background.copy(alpha = 0.3f),
                    )
                },
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.5f to Color.Transparent, 1f to Palette.Background),
            ),
        )
        if (billboard != null) {
            Column(
                Modifier.padding(horizontal = layout.gutter).padding(top = layout.vertical).widthIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    billboard.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (billboard.facts.isNotEmpty()) {
                    Text(billboard.facts, style = MaterialTheme.typography.labelLarge, color = Palette.Accent)
                }
                Text(
                    billboard.overview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextMuted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
