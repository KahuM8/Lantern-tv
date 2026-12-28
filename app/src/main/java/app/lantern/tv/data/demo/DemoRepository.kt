package app.lantern.tv.data.demo

import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.CatalogRepository
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.EpisodeGroup
import app.lantern.tv.domain.MediaKind
import app.lantern.tv.domain.Quality
import app.lantern.tv.domain.RowSpec
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.StreamRequest
import app.lantern.tv.domain.StreamSource
import app.lantern.tv.domain.TitleDetail
import app.lantern.tv.domain.TitleRef

/**
 * Bundled fallback used when no TMDB key is configured, so every screen (including playback) works
 * on first launch. The films are Creative Commons releases from the Blender Foundation, served from
 * public player-test hosts.
 */
class DemoRepository : CatalogRepository {

    private val bunny = CatalogItem(
        ref = TitleRef(CatalogSource.DEMO, MediaKind.MOVIE, "big-buck-bunny"),
        title = "Big Buck Bunny",
        year = 2008,
        overview = "A gentle giant of a rabbit runs out of patience with three small bullies and plans " +
            "an elaborate revenge. Blender Foundation open film.",
        genres = listOf("Animation", "Comedy"),
    )

    private val steel = CatalogItem(
        ref = TitleRef(CatalogSource.DEMO, MediaKind.MOVIE, "tears-of-steel"),
        title = "Tears of Steel",
        year = 2012,
        overview = "In a ruined Amsterdam, a group of fighters and scientists restage a painful moment " +
            "from the past to stop a robot uprising. Blender Foundation open film.",
        genres = listOf("Science fiction"),
    )

    private val shorts = CatalogItem(
        ref = TitleRef(CatalogSource.DEMO, MediaKind.SERIES, "open-film-night"),
        title = "Open Film Night",
        year = 2012,
        overview = "A sample series that presents the bundled open films as episodes, for trying out " +
            "seasons, resume and next-up.",
        genres = listOf("Sample"),
    )

    private val all = listOf(bunny, steel, shorts)

    override fun rows(section: Section): List<RowSpec> {
        val movies = RowSpec("demo-movies", "Open films") { listOf(bunny, steel) }
        val series = RowSpec("demo-series", "Sample series") { listOf(shorts) }
        return when (section) {
            Section.HOME -> listOf(movies, series)
            Section.MOVIES -> listOf(movies)
            Section.SERIES -> listOf(series)
            Section.ANIME -> emptyList()
        }
    }

    override suspend fun search(query: String): List<CatalogItem> =
        all.filter { it.title.contains(query, ignoreCase = true) }

    override suspend fun detail(ref: TitleRef): TitleDetail {
        val item = requireNotNull(all.find { it.ref == ref }) { "This sample title no longer exists." }
        val isSeries = ref.kind == MediaKind.SERIES
        return TitleDetail(
            item = item,
            runtimeMinutes = when (item) {
                bunny -> 10
                steel -> 12
                else -> null
            },
            episodeGroups = if (isSeries) listOf(EpisodeGroup(1, "Season 1")) else emptyList(),
            streamIds = listOf("demo:${ref.id}"),
        )
    }

    override suspend fun episodes(detail: TitleDetail, group: EpisodeGroup): List<Episode> =
        listOf(bunny, steel).mapIndexed { index, film ->
            Episode(
                number = index + 1,
                season = 1,
                title = film.title,
                overview = film.overview,
                streamIds = listOf("demo:${film.ref.id}"),
            )
        }

    companion object {
        private const val PROVIDER = "Bundled samples"

        /** Built-in streams for demo ids. Any other id gets nothing. */
        fun streamsFor(request: StreamRequest): List<StreamSource> = when {
            "demo:big-buck-bunny" in request.ids -> listOf(
                StreamSource(
                    PROVIDER, "DASH", "Adaptive up to 2160p",
                    "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd", Quality.UHD,
                ),
                StreamSource(
                    PROVIDER, "HLS", "Adaptive",
                    "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", Quality.FHD,
                ),
            )
            "demo:tears-of-steel" in request.ids -> listOf(
                StreamSource(
                    PROVIDER, "HLS", "Adaptive",
                    "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
                    Quality.UNKNOWN,
                ),
            )
            else -> emptyList()
        }
    }
}
