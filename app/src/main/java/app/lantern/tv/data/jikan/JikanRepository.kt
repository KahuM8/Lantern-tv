package app.lantern.tv.data.jikan

import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.HttpStatusException
import app.lantern.tv.data.net.LenientJson
import app.lantern.tv.data.net.RateLimiter
import app.lantern.tv.data.net.TtlCache
import app.lantern.tv.data.net.get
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
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The public Jikan API closed on 1 October 2026. Tenrai, one of the replacements Jikan's maintainers
// list, serves the same v4 format and MyAnimeList ids, so the names here still say Jikan.

// --- Wire format (https://api.tenrai.org/documentation) ---

@Serializable
data class JikanList<T>(val data: List<T> = emptyList(), val pagination: JikanPagination? = null)

@Serializable
data class JikanSingle<T>(val data: T)

@Serializable
data class JikanPagination(@SerialName("last_visible_page") val lastVisiblePage: Int = 1)

@Serializable
data class JikanAnime(
    @SerialName("mal_id") val malId: Int,
    val title: String = "",
    @SerialName("title_english") val titleEnglish: String? = null,
    val images: JikanImages? = null,
    val trailer: JikanTrailer? = null,
    val synopsis: String? = null,
    val type: String? = null,
    val episodes: Int? = null,
    val status: String? = null,
    val duration: String? = null,
    val rating: String? = null,
    val score: Double? = null,
    val year: Int? = null,
    val aired: JikanAired? = null,
    val genres: List<JikanNamed> = emptyList(),
)

@Serializable
data class JikanImages(val jpg: JikanImage? = null)

@Serializable
data class JikanImage(
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("large_image_url") val largeImageUrl: String? = null,
)

@Serializable
data class JikanTrailer(val images: JikanTrailerImages? = null)

@Serializable
data class JikanTrailerImages(@SerialName("maximum_image_url") val maximumImageUrl: String? = null)

@Serializable
data class JikanAired(val from: String? = null)

@Serializable
data class JikanNamed(val name: String = "")

@Serializable
data class JikanEpisode(
    /** In this endpoint `mal_id` is the episode number, not a global id. */
    @SerialName("mal_id") val number: Int,
    val title: String? = null,
    val aired: String? = null,
    val filler: Boolean = false,
)

// --- Mapping ---

private val hiddenTypes = setOf("Music", "CM", "PV")

fun JikanAnime.toItem(): CatalogItem = CatalogItem(
    ref = TitleRef(
        CatalogSource.JIKAN,
        if (type == "Movie") MediaKind.MOVIE else MediaKind.SERIES,
        malId.toString(),
    ),
    title = titleEnglish?.takeIf { it.isNotBlank() } ?: title,
    posterUrl = images?.jpg?.let { it.largeImageUrl ?: it.imageUrl },
    backdropUrl = trailer?.images?.maximumImageUrl,
    year = year ?: aired?.from?.take(4)?.toIntOrNull(),
    rating = score?.takeIf { it > 0 },
    overview = synopsis.orEmpty().removeSuffix("[Written by MAL Rewrite]").trim(),
    genres = genres.map { it.name }.filter { it.isNotBlank() },
)

/** Seasonal pages sometimes repeat a title, and duplicate keys crash lazy lists. */
fun List<JikanAnime>.toItems(): List<CatalogItem> =
    filter { it.type !in hiddenTypes && it.rating?.startsWith("Rx") != true }
        .distinctBy { it.malId }
        .map { it.toItem() }

/** Parses Jikan's "24 min per ep" and "1 hr 52 min". */
fun parseDuration(text: String?): Int? {
    if (text == null) return null
    val hours = Regex("""(\d+)\s*hr""").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    val minutes = Regex("""(\d+)\s*min""").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    return (hours * 60 + minutes).takeIf { it > 0 }
}

const val JIKAN_PAGE_SIZE = 100

/** The API serves episodes 100 at a time, so long shows are split into ranges of that size. */
fun episodeRanges(episodeCount: Int?, lastPage: Int): List<EpisodeGroup> {
    val pages = maxOf(lastPage, 1, ((episodeCount ?: 0) + JIKAN_PAGE_SIZE - 1) / JIKAN_PAGE_SIZE)
    return (1..pages).map { page ->
        val first = (page - 1) * JIKAN_PAGE_SIZE + 1
        val fullLast = page * JIKAN_PAGE_SIZE
        val last = if (page == pages && episodeCount != null && episodeCount >= first) episodeCount else fullLast
        val label = if (pages == 1) "Episodes" else "$first–$last"
        EpisodeGroup(id = page, label = label, range = first..maxOf(last, fullLast))
    }
}

/** New shows often have a known episode count before MyAnimeList lists titles for them. */
fun mergeEpisodes(listed: List<JikanEpisode>, group: EpisodeGroup, count: Int?, malId: String): List<Episode> {
    val byNumber = listed.associateBy { it.number }
    val range = group.range ?: IntRange.EMPTY
    val expected = if (count == null) emptyList() else range.filter { it <= count }
    return (byNumber.keys + expected).sorted().map { number ->
        val source = byNumber[number]
        Episode(
            number = number,
            title = source?.title?.takeIf { it.isNotBlank() } ?: "Episode $number",
            airDate = source?.aired?.take(10),
            isFiller = source?.filler == true,
            streamIds = listOf("mal:$malId:$number"),
        )
    }
}

// --- Client and repository ---

class JikanApi(
    private val http: HttpFetcher,
    private val baseUrl: String = "https://api.tenrai.org/v1",
    // Tenrai allows 120 requests a minute. Staying well below that is kind to a free service.
    private val limiter: RateLimiter = RateLimiter(minSpacingMs = 400, maxPerWindow = 55),
    private val retryDelayMs: Long = 1_200,
) {
    private val cache = TtlCache<String, String>(ttlMs = 15 * 60_000, maxEntries = 60)

    suspend fun body(path: String): String = cache.getOrLoad(path) {
        var attempt = 0
        while (true) {
            limiter.acquire()
            try {
                return@getOrLoad http.get("$baseUrl/$path")
            } catch (e: HttpStatusException) {
                val retryable = e.code == 429 || e.code in 500..599
                if (!retryable || ++attempt >= 3) throw e
                delay(retryDelayMs * attempt)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    suspend fun animeList(path: String): List<JikanAnime> =
        LenientJson.decodeFromString<JikanList<JikanAnime>>(body(path)).data

    suspend fun anime(id: String): JikanAnime =
        LenientJson.decodeFromString<JikanSingle<JikanAnime>>(body("anime/${urlEncode(id)}")).data

    suspend fun episodes(id: String, page: Int): JikanList<JikanEpisode> =
        LenientJson.decodeFromString(body("anime/${urlEncode(id)}/episodes?page=$page"))
}

class JikanRepository(private val api: JikanApi) : CatalogRepository {

    private fun row(id: String, title: String, path: String) =
        RowSpec("jikan-$id", title) { api.animeList(path).toItems() }

    private val season = row("season", "Anime this season", "seasons/now?sfw=true&limit=25")
    private val airing = row("airing", "Top airing anime", "top/anime?filter=airing&sfw=true&limit=25")

    override fun rows(section: Section): List<RowSpec> = when (section) {
        Section.HOME -> listOf(season, airing)
        Section.ANIME -> listOf(
            season,
            airing,
            row("popular", "Most popular anime", "top/anime?filter=bypopularity&sfw=true&limit=25"),
            row("movies", "Top anime films", "top/anime?type=movie&sfw=true&limit=25"),
            row("upcoming", "Coming soon", "seasons/upcoming?sfw=true&limit=25"),
        )
        Section.MOVIES, Section.SERIES -> emptyList()
    }

    override suspend fun search(query: String): List<CatalogItem> =
        api.animeList("anime?q=${urlEncode(query)}&sfw=true&limit=24").toItems()

    override suspend fun detail(ref: TitleRef): TitleDetail {
        val anime = api.anime(ref.id)
        val groups = if (ref.kind == MediaKind.MOVIE) {
            emptyList()
        } else {
            val lastPage = api.episodes(ref.id, 1).pagination?.lastVisiblePage ?: 1
            episodeRanges(anime.episodes, lastPage)
        }
        return TitleDetail(
            item = anime.toItem(),
            runtimeMinutes = parseDuration(anime.duration),
            status = anime.status,
            episodeGroups = groups,
            streamIds = listOf("mal:${ref.id}"),
            episodeCount = anime.episodes,
        )
    }

    override suspend fun episodes(detail: TitleDetail, group: EpisodeGroup): List<Episode> {
        val id = detail.item.ref.id
        return mergeEpisodes(api.episodes(id, group.id).data, group, detail.episodeCount, id)
    }
}
