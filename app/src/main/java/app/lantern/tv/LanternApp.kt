package app.lantern.tv

import android.app.Application
import android.content.Context
import app.lantern.tv.data.CatalogHub
import app.lantern.tv.data.addon.AddonClient
import app.lantern.tv.data.addon.MusicAddons
import app.lantern.tv.data.addon.StreamResolver
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.db.AppDatabase
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.demo.DemoRepository
import app.lantern.tv.data.jikan.JikanApi
import app.lantern.tv.data.jikan.JikanRepository
import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.OkHttpFetcher
import app.lantern.tv.data.tmdb.TmdbRepository
import app.lantern.tv.data.torrent.TorrentEngine
import app.lantern.tv.domain.CatalogRepository
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.PlayTarget
import app.lantern.tv.domain.StreamSource
import app.lantern.tv.player.MusicPlayRequest
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.crossfade
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

class LanternApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    /** Artwork is cached in memory only, keeping device storage free of downloaded content. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttp })) }
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(true)
            .build()
}

/** Hand-written dependency graph. Small enough that a DI framework would only add build time. */
class AppContainer(context: Context) {
    /** Outlives screens, so a final progress save isn't cancelled when the player closes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val http: HttpFetcher = OkHttpFetcher(okHttp)

    private val database = AppDatabase.create(context)
    private val addonClient = AddonClient(http)

    val history = WatchHistory(database.watchDao())
    val addons = AddonRepository(database.addonDao(), addonClient)
    val resolver = StreamResolver(addonClient, builtIn = DemoRepository::streamsFor)

    /** Live music: catalogs and sources from the same installed addons. */
    val musicAddons = MusicAddons(http)

    /** Only the music player uses this, and only for audio files. Starts on first use. */
    val torrents = TorrentEngine(context.applicationContext)

    val hasTmdbKey: Boolean = BuildConfig.TMDB_API_KEY.isNotBlank()

    val catalog: CatalogHub = run {
        val demo = DemoRepository()
        val anime = JikanRepository(JikanApi(http))
        val filmAndTv: CatalogRepository = if (hasTmdbKey) TmdbRepository(http, BuildConfig.TMDB_API_KEY) else demo
        CatalogHub(
            browse = listOf(filmAndTv, anime),
            bySource = buildMap {
                put(CatalogSource.DEMO, demo)
                put(CatalogSource.JIKAN, anime)
                if (hasTmdbKey) put(CatalogSource.TMDB, filmAndTv)
            },
        )
    }

    /**
     * Hands the chosen stream to the player. Kept in memory rather than in the navigation route
     * because stream URLs can carry access tokens, which shouldn't end up in saved state.
     */
    var pendingPlayback: PlaybackRequest? = null

    /** The same hand-off for the music player. */
    var pendingMusic: MusicPlayRequest? = null
}

data class PlaybackRequest(val target: PlayTarget, val stream: StreamSource, val startPositionMs: Long)
