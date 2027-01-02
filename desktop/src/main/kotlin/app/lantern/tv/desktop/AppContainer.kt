package app.lantern.tv.desktop

import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.addon.AddonClient
import app.lantern.tv.data.addon.MusicAddons
import app.lantern.tv.data.addon.StreamResolver
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.db.DesktopDatabase
import app.lantern.tv.data.db.SettingsStore
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.demo.DemoRepository
import app.lantern.tv.data.jikan.JikanApi
import app.lantern.tv.data.jikan.JikanRepository
import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.OkHttpFetcher
import app.lantern.tv.data.tmdb.TmdbRepository
import app.lantern.tv.domain.CatalogRepository
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.PlayTarget
import app.lantern.tv.domain.StreamSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/** The desktop's dependency graph, mirroring the Android AppContainer. */
class AppContainer {
    /** Outlives screens, so a final progress save isn't cancelled when the player closes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val http: HttpFetcher = OkHttpFetcher(okHttp)

    private val database = DesktopDatabase()
    private val addonClient = AddonClient(http)

    val settings = SettingsStore()
    val history = WatchHistory(database.watchDao())
    val addons = AddonRepository(database.addonDao(), addonClient)
    val resolver = StreamResolver(addonClient, builtIn = DemoRepository::streamsFor)
    val musicAddons = MusicAddons(http)

    private val demo = DemoRepository()
    private val anime = JikanRepository(JikanApi(http))

    // On Android the TMDB key is compiled in. Here it's typed into Settings, so the catalog is
    // rebuilt whenever it changes. Screens key themselves on it and reload.
    private val _catalog = MutableStateFlow(buildCatalog(settings.current.tmdbApiKey))
    val catalog: StateFlow<CatalogHub> = _catalog.asStateFlow()

    val hasTmdbKey: Boolean get() = settings.current.tmdbApiKey.isNotBlank()

    suspend fun setTmdbKey(key: String) {
        val trimmed = key.trim()
        settings.update { it.copy(tmdbApiKey = trimmed) }
        _catalog.value = buildCatalog(trimmed)
    }

    private fun buildCatalog(tmdbKey: String): CatalogHub {
        val filmAndTv: CatalogRepository = if (tmdbKey.isNotBlank()) TmdbRepository(http, tmdbKey) else demo
        return CatalogHub(
            browse = listOf(filmAndTv, anime),
            bySource = buildMap {
                put(CatalogSource.DEMO, demo)
                put(CatalogSource.JIKAN, anime)
                if (tmdbKey.isNotBlank()) put(CatalogSource.TMDB, filmAndTv)
            },
        )
    }
}

/** What the player needs. Kept in memory because stream URLs can carry access tokens. */
data class PlaybackRequest(val target: PlayTarget, val stream: StreamSource, val startPositionMs: Long)
