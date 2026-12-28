package app.lantern.tv.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.addon.AddonOutcome
import app.lantern.tv.data.addon.StreamResolver
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.EpisodeGroup
import app.lantern.tv.domain.PlayTarget
import app.lantern.tv.domain.TitleDetail
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.containing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface DetailState {
    data object Loading : DetailState
    data class Failed(val message: String) : DetailState
    data class Ready(
        val detail: TitleDetail,
        val group: EpisodeGroup? = null,
        val episodes: List<Episode> = emptyList(),
        val episodesLoading: Boolean = false,
        val episodesError: String? = null,
    ) : DetailState
}

data class PickerState(
    val target: PlayTarget,
    val startOver: Boolean,
    val outcomes: List<AddonOutcome> = emptyList(),
    val searching: Boolean = true,
    val hasAddons: Boolean = true,
)

class DetailViewModel(
    private val ref: TitleRef,
    private val catalog: CatalogHub,
    private val history: WatchHistory,
    private val addons: AddonRepository,
    private val resolver: StreamResolver,
) : ViewModel() {
    private val _state = MutableStateFlow<DetailState>(DetailState.Loading)
    val state: StateFlow<DetailState> = _state.asStateFlow()

    val watched: StateFlow<List<WatchEntry>> =
        history.forTitle(ref).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _picker = MutableStateFlow<PickerState?>(null)
    val picker: StateFlow<PickerState?> = _picker.asStateFlow()

    private var episodesJob: Job? = null
    private var resolveJob: Job? = null

    init {
        load()
    }

    fun load() {
        _state.value = DetailState.Loading
        viewModelScope.launch {
            try {
                val detail = catalog.repository(ref).detail(ref)
                _state.value = DetailState.Ready(detail)
                // Open on the season or range the user was last watching.
                val last = history.forTitle(ref).first().filter { it.episode != null }.maxByOrNull { it.updatedAt }
                val group = last?.episode?.let { detail.episodeGroups.containing(last.season, it) }
                    ?: detail.episodeGroups.firstOrNull()
                if (group != null) selectGroup(group)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = DetailState.Failed(e.userMessage())
            }
        }
    }

    fun selectGroup(group: EpisodeGroup) {
        val ready = _state.value as? DetailState.Ready ?: return
        if (ready.group == group && ready.episodesError == null) return
        episodesJob?.cancel()
        _state.value = ready.copy(group = group, episodes = emptyList(), episodesLoading = true, episodesError = null)
        episodesJob = viewModelScope.launch {
            val result = try {
                val episodes = catalog.repository(ref).episodes(ready.detail, group)
                ready.copy(group = group, episodes = episodes, episodesLoading = false, episodesError = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ready.copy(
                    group = group, episodes = emptyList(), episodesLoading = false, episodesError = e.userMessage(),
                )
            }
            _state.value = result
        }
    }

    /** Opens the stream picker and starts asking addons. */
    fun findStreams(episode: Episode?, startOver: Boolean = false) {
        val detail = (_state.value as? DetailState.Ready)?.detail ?: return
        val target = PlayTarget(detail.item, episode, episode?.streamIds ?: detail.streamIds)
        resolveJob?.cancel()
        _picker.value = PickerState(target, startOver)
        resolveJob = viewModelScope.launch {
            val enabled = addons.addons.first().filter { it.enabled }
            _picker.update { it?.copy(hasAddons = enabled.isNotEmpty()) }
            resolver.resolve(target.request, enabled).collect { outcome ->
                _picker.update { it?.copy(outcomes = (it.outcomes + outcome).sortedBy(AddonOutcome::order)) }
            }
            _picker.update { it?.copy(searching = false) }
        }
    }

    fun closePicker() {
        resolveJob?.cancel()
        _picker.value = null
    }
}
