package app.lantern.tv.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.WatchEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RowState(val id: String, val title: String, val content: Content) {
    sealed interface Content {
        data object Loading : Content
        data class Ready(val items: List<CatalogItem>) : Content
        data class Failed(val message: String) : Content
    }
}

class BrowseViewModel(section: Section, catalog: CatalogHub, history: WatchHistory) : ViewModel() {
    private val specs = catalog.rows(section)

    private val _rows = MutableStateFlow(specs.map { RowState(it.id, it.title, RowState.Content.Loading) })
    val rows: StateFlow<List<RowState>> = _rows.asStateFlow()

    /** Null until the database has answered, so the screen can wait before placing focus. */
    val continueWatching: StateFlow<List<WatchEntry>?> =
        (if (section == Section.HOME) history.continueWatching else flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        specs.forEach { load(it.id) }
    }

    /** Rows load side by side and fail independently. */
    fun load(rowId: String) {
        val spec = specs.find { it.id == rowId } ?: return
        setContent(rowId, RowState.Content.Loading)
        viewModelScope.launch {
            val content = try {
                RowState.Content.Ready(spec.load())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RowState.Content.Failed(e.userMessage())
            }
            setContent(rowId, content)
        }
    }

    private fun setContent(rowId: String, content: RowState.Content) {
        _rows.update { rows -> rows.map { if (it.id == rowId) it.copy(content = content) else it } }
    }
}
