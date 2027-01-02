package app.lantern.tv.desktop.ui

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.TitleRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SearchState {
    data object Idle : SearchState
    data object Searching : SearchState
    data class Results(val items: List<CatalogItem>) : SearchState
    data class Failed(val message: String) : SearchState
}

class SearchViewModel(private val catalog: CatalogHub) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<SearchState>(SearchState.Idle)
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var job: Job? = null

    /** Searches as you type, after a short pause. */
    fun setQuery(value: String) {
        _query.value = value
        search(debounceMs = 450)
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
            _state.value = SearchState.Searching
            _state.value = try {
                SearchState.Results(catalog.search(text))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SearchState.Failed(e.userMessage())
            }
        }
    }
}

@Composable
fun SearchScreen(storeKey: String, catalog: CatalogHub, onOpen: (TitleRef) -> Unit) {
    val viewModel = lanternViewModel(storeKey) { SearchViewModel(catalog) }
    val query by viewModel.query.collectAsState()
    val state by viewModel.state.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.padding(horizontal = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Search", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("Films, series and anime") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.search() }),
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().focusRequester(focus),
            )
        }
        when (val s = state) {
            SearchState.Idle -> Unit
            SearchState.Searching -> Loading()
            is SearchState.Failed -> Message("Search didn't work", s.message) {
                SecondaryButton("Try again", { viewModel.search() })
            }
            is SearchState.Results -> if (s.items.isEmpty()) {
                Message("Nothing found", "Try a different spelling or a shorter title.")
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(start = 32.dp, end = 32.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(s.items) { item ->
                        Poster(
                            title = item.title,
                            imageUrl = item.posterUrl,
                            subtitle = item.year?.toString(),
                            onClick = { onOpen(item.ref) },
                        )
                    }
                }
            }
        }
    }
}
