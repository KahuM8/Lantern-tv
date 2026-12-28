package app.lantern.tv.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.Text
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.ui.components.MediaCard
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.TvTextField
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Results(val query: String, val items: List<CatalogItem>) : SearchState
    data class Failed(val message: String) : SearchState
}

class SearchViewModel(private val catalog: CatalogHub) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<SearchState>(SearchState.Idle)
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var job: Job? = null

    fun setQuery(text: String) {
        _query.value = text
        // On-screen keyboards are slow; searching each keystroke would burn through rate limits.
        search(debounceMs = 700)
    }

    fun search(debounceMs: Long = 0) {
        job?.cancel()
        val text = _query.value.trim()
        if (text.length < 2) {
            _state.value = SearchState.Idle
            return
        }
        job = viewModelScope.launch {
            delay(debounceMs)
            _state.value = SearchState.Loading
            _state.value = try {
                SearchState.Results(text, catalog.search(text))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SearchState.Failed(e.userMessage())
            }
        }
    }
}

@Composable
fun SearchScreen(onOpenTitle: (TitleRef) -> Unit) {
    val container = LocalAppContainer.current
    val layout = LocalDeviceLayout.current
    val viewModel = viewModel<SearchViewModel>(
        factory = viewModelFactory { initializer { SearchViewModel(container.catalog) } },
    )
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val fieldFocus = remember { FocusRequester() }
    val cardFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // Returning from a title puts focus back on its card; otherwise start at the search field.
        val shown = (state as? SearchState.Results)?.items.orEmpty()
        val target = if (shown.any { it.ref.key == lastOpened }) cardFocus else fieldFocus
        target.requestWhenReady { hasFocus }
    }

    Column(
        Modifier.fillMaxSize().padding(start = layout.gutter, top = layout.vertical).onFocusChanged { hasFocus = it.hasFocus },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        TvTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            placeholder = "Search films, series and anime",
            onSubmit = { viewModel.search() },
            modifier = Modifier.padding(end = layout.gutter).widthIn(max = 520.dp).fillMaxWidth(),
            tileFocus = fieldFocus,
            imeAction = ImeAction.Search,
        )
        when (val current = state) {
            SearchState.Idle -> Text(
                if (layout.isTv) "Press OK on the search box to start typing." else "Search by title.",
                color = Palette.TextMuted,
            )
            SearchState.Loading -> Text("Searching…", color = Palette.TextMuted)
            is SearchState.Failed -> Message("Search didn't work", current.message) {
                TvButton("Try again", onClick = { viewModel.search() })
            }
            is SearchState.Results -> if (current.items.isEmpty()) {
                Message("No matches for “${current.query}”", "Check the spelling or try a shorter title.")
            } else {
                // Sized so the narrowest phones still fit three across.
                val cardWidth = if (layout.isTv) 112.dp else 100.dp
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(cardWidth),
                    contentPadding = PaddingValues(
                        start = if (layout.isTv) 8.dp else 0.dp, top = 8.dp, end = layout.horizontal, bottom = layout.vertical,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(if (layout.isTv) 16.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(current.items, key = { it.ref.key }) { item ->
                        MediaCard(
                            title = item.title,
                            imageUrl = item.posterUrl,
                            width = cardWidth,
                            subtitle = item.year?.toString(),
                            onClick = {
                                lastOpened = item.ref.key
                                onOpenTitle(item.ref)
                            },
                            modifier = if (item.ref.key == lastOpened) Modifier.focusRequester(cardFocus) else Modifier,
                        )
                    }
                }
            }
        }
    }
}
