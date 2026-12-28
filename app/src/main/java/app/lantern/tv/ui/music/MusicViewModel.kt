package app.lantern.tv.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lantern.tv.data.addon.InstalledAddon
import app.lantern.tv.data.addon.MusicAddons
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.MusicQueue
import app.lantern.tv.domain.MusicRow
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import app.lantern.tv.player.MusicPlayRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MusicUiState(
    val loading: Boolean = true,
    val hasMusicAddons: Boolean = false,
    val rows: List<MusicRow> = emptyList(),
    /** Set while a show or mix is being looked up, so a second press is ignored. */
    val busy: String? = null,
    val message: String? = null,
)

class MusicViewModel(
    private val addonRepository: AddonRepository,
    private val music: MusicAddons,
) : ViewModel() {

    private val _state = MutableStateFlow(MusicUiState())
    val state: StateFlow<MusicUiState> = _state.asStateFlow()

    private var addons: List<InstalledAddon> = emptyList()

    init {
        viewModelScope.launch {
            // Reloads whenever an addon is added, removed or switched off in Settings.
            addonRepository.addons.distinctUntilChanged().collectLatest { installed ->
                addons = installed
                val musical = installed.filter { it.enabled && it.manifest.providesMusic }
                _state.update { it.copy(loading = true, hasMusicAddons = musical.isNotEmpty()) }
                val rows = music.rows(musical)
                _state.update { it.copy(loading = false, rows = rows) }
            }
        }
    }

    /** Looks up a show's sources and picks one: direct links start instantly, so they come first. */
    fun playShow(show: Show, onReady: (MusicPlayRequest) -> Unit) = work("Opening ${show.title}…") {
        val sources = music.sources(addonFor(show), show)
        val best = sources.firstOrNull { it is MusicSource.Tracks } ?: sources.firstOrNull()
            ?: throw IllegalArgumentException("That addon didn't return anything to play for this show.")
        onReady(MusicPlayRequest.FullShow(show, best))
    }

    /**
     * Party mix: pulls setlists from several random shows in the row and deals tracks out across
     * them. Only direct links are used, because opening several torrents at once would take minutes.
     */
    fun shuffleRow(row: MusicRow, onReady: (MusicPlayRequest) -> Unit) = work("Building a mix…") {
        val picks = row.shows.shuffled().take(MIX_SHOWS)
        val setlists = coroutineScope {
            picks.map { show ->
                async {
                    runCatching { music.sources(addonFor(show), show) }.getOrDefault(emptyList())
                        .filterIsInstance<MusicSource.Tracks>()
                        .firstOrNull()
                        ?.let { MusicQueue.setlist(show, it) }
                        .orEmpty()
                }
            }.awaitAll()
        }
        val mix = MusicQueue.shuffleAcross(setlists, MIX_LENGTH)
        require(mix.isNotEmpty()) { "None of these shows has direct links to shuffle. Play one show instead." }
        onReady(MusicPlayRequest.Mix("Shuffle · ${row.title.substringBefore("  ·  ")}", mix))
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private fun addonFor(show: Show): InstalledAddon =
        requireNotNull(addons.find { it.url.stored == show.addonKey && it.enabled }) {
            "The addon for this show was removed or switched off."
        }

    private fun work(label: String, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label, message = null) }
        viewModelScope.launch {
            val message = try {
                block()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.userMessage()
            }
            _state.update { it.copy(busy = null, message = message) }
        }
    }

    private companion object {
        const val MIX_SHOWS = 8
        const val MIX_LENGTH = 40
    }
}
