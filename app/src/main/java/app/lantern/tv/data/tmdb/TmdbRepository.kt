package app.lantern.tv.data.tmdb

import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.LenientJson
import app.lantern.tv.data.net.TtlCache
import app.lantern.tv.data.net.urlEncode
import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.CatalogRepository
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.EpisodeGroup
import app.lantern.tv.domain.MediaKind
import app.lantern.tv.domain.RowSpec
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleDetail
import app.lantern.tv.domain.TitleRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// --- Wire format (https://developer.themoviedb.org) ---

@Serializable
data class TmdbPage(val results: List<TmdbTitle> = emptyList())

/** Movies use `title`/`release_date`, shows use `name`/`first_air_date`. */
@Serializable
data class TmdbTitle(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    val adult: Boolean = false,
    // Present on detail responses only.
    val genres: List<TmdbNamed> = emptyList(),
    val runtime: Int? = null,
    val status: String? = null,
    val seasons: List<TmdbSeasonSummary> = emptyList(),
    @SerialName("external_ids") val externalIds: TmdbExternalIds? = null,
)

@Serializable
data class TmdbNamed(val name: String = "")

@Serializable
data class TmdbExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

@Serializable
data class TmdbSeasonSummary(
    @SerialName("season_number") val number: Int,
    @SerialName("episode_count") val episodeCount: Int = 0,
)

@Serializable
data class TmdbSeason(val episodes: List<TmdbEpisode> = emptyList())

@Serializable
data class TmdbEpisode(
    @SerialName("episode_number") val number: Int,
    @SerialName("season_number") val season: Int,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("still_path") val stillPath: String? = null,
    @SerialName("air_date") val airDate: String? = null,
)

// --- Mapping ---

private const val IMAGES = "https://image.tmdb.org/t/p"

fun TmdbTitle.toItem(kind: MediaKind): CatalogItem = CatalogItem(
    ref = TitleRef(CatalogSource.TMDB, kind, id.toString()),
    title = title ?: name ?: "Untitled",
    posterUrl = posterPath?.let { "$IMAGES/w342$it" },
    backdropUrl = backdropPath?.let { "$IMAGES/w1280$it" },
    year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
    rating = voteAverage?.takeIf { it > 0 },
    overview = overview.orEmpty(),
    genres = genres.map { it.name }.filter { it.isNotBlank() },
)

/** IMDb ids first because most addons index by them; the TMDB id is the fallback. */
fun TmdbTitle.streamIds(): List<String> =
    listOfNotNull(externalIds?.imdbId?.takeIf { it.isNotBlank() }, "tmdb:$id")

fun TmdbTitle.toDetail(kind: MediaKind): TitleDetail = TitleDetail(
    item = toItem(kind),
    runtimeMinutes = runtime?.takeIf { it > 0 },
    status = status,
    episodeGroups = seasons.filter { it.episodeCount > 0 }
        .sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }
        .map { EpisodeGroup(it.number, if (it.number == 0) "Specials" else "Season ${it.number}") },
    streamIds = streamIds(),
)

fun TmdbEpisode.toEpisode(titleIds: List<String>): Episode = Episode(
    number = number,
    season = season,
    title = name?.takeIf { it.isNotBlank() } ?: "Episode $number",
    overview = overview.orEmpty(),
    stillUrl = stillPath?.let { "$IMAGES/w300$it" },
    airDate = airDate,
    streamIds = titleIds.map { "$it:$season:$number" },
)

// --- Repository ---

class TmdbRepository(
    private val http: HttpFetcher,
    private val apiKey: String,
    private val baseUrl: String = "https://api.themoviedb.org/3",
) : CatalogRepository {
    private val cache = TtlCache<String, String>(ttlMs = 15 * 60_000, maxEntries = 60)

    private suspend fun body(path: String): String = cache.getOrLoad(path) {
        // v4 read tokens are JWTs and go in a header; v3 keys go in the query string.
        if (apiKey.startsWith("eyJ")) {
            http.get("$baseUrl/$path", mapOf("Authorization" to "Bearer $apiKey"))
        } else {
            val separator = if ('?' in path) '&' else '?'
            http.get("$baseUrl/$path${separator}api_key=${urlEncode(apiKey)}", emptyMap())
        }
    }

    private suspend fun titles(path: String): List<TmdbTitle> =
        LenientJson.decodeFromString<TmdbPage>(body(path)).results

    private fun row(id: String, title: String, kind: MediaKind, path: String) =
        RowSpec("tmdb-$id", title) {
            titles(path).filterNot { it.adult }.map { it.toItem(kind) }.distinctBy { it.ref.key }
        }

    private val trendingMovies = row("trending-movies", "Trending films", MediaKind.MOVIE, "trending/movie/week")
    private val trendingShows = row("trending-shows", "Trending series", MediaKind.SERIES, "trending/tv/week")

    override fun rows(section: Section): List<RowSpec> = when (section) {
        Section.HOME -> listOf(trendingMovies, trendingShows)
        Section.MOVIES -> listOf(
            trendingMovies,
            row("now-playing", "In cinemas", MediaKind.MOVIE, "movie/now_playing"),
            row("popular-movies", "Popular films", MediaKind.MOVIE, "movie/popular"),
            row("top-movies", "Top rated films", MediaKind.MOVIE, "movie/top_rated"),
        )
        Section.SERIES -> listOf(
            trendingShows,
            row("on-air", "On the air", MediaKind.SERIES, "tv/on_the_air"),
            row("popular-shows", "Popular series", MediaKind.SERIES, "tv/popular"),
            row("top-shows", "Top rated series", MediaKind.SERIES, "tv/top_rated"),
        )
        Section.ANIME -> emptyList()
    }

    override suspend fun search(query: String): List<CatalogItem> =
        titles("search/multi?include_adult=false&query=${urlEncode(query)}").mapNotNull {
            when (it.mediaType) {
                "movie" -> it.toItem(MediaKind.MOVIE)
                "tv" -> it.toItem(MediaKind.SERIES)
                else -> null // people
            }
        }.distinctBy { it.ref.key }

    override suspend fun detail(ref: TitleRef): TitleDetail {
        val type = if (ref.kind == MediaKind.MOVIE) "movie" else "tv"
        val json = body("$type/${urlEncode(ref.id)}?append_to_response=external_ids")
        return LenientJson.decodeFromString<TmdbTitle>(json).toDetail(ref.kind)
    }

    override suspend fun episodes(detail: TitleDetail, group: EpisodeGroup): List<Episode> =
        LenientJson.decodeFromString<TmdbSeason>(body("tv/${detail.item.ref.id}/season/${group.id}"))
            .episodes.map { it.toEpisode(detail.streamIds) }
}
