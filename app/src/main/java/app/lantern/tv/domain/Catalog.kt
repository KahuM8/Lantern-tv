package app.lantern.tv.domain

/** The two shapes a title can take. [path] is also the addon protocol's `{type}` segment. */
enum class MediaKind(val path: String) {
    MOVIE("movie"),
    SERIES("series"),
}

enum class CatalogSource { TMDB, JIKAN, DEMO }

/** Stable identity of a title across navigation, history and repositories. */
data class TitleRef(val source: CatalogSource, val kind: MediaKind, val id: String) {
    val key: String get() = "${source.name.lowercase()}:${kind.path}:$id"

    companion object {
        fun parse(key: String): TitleRef? {
            val parts = key.split(":", limit = 3)
            if (parts.size != 3 || parts[2].isEmpty()) return null
            val source = CatalogSource.entries.find { it.name.lowercase() == parts[0] } ?: return null
            val kind = MediaKind.entries.find { it.path == parts[1] } ?: return null
            return TitleRef(source, kind, parts[2])
        }
    }
}

data class CatalogItem(
    val ref: TitleRef,
    val title: String,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val overview: String = "",
    val genres: List<String> = emptyList(),
)

data class TitleDetail(
    val item: CatalogItem,
    val runtimeMinutes: Int? = null,
    val status: String? = null,
    /** Seasons, or fixed-size episode ranges for sources without seasons. Empty for movies. */
    val episodeGroups: List<EpisodeGroup> = emptyList(),
    /** Ids to offer addons, best first. For series these are the title-level ids. */
    val streamIds: List<String> = emptyList(),
    /** Total episodes, when the source knows it. */
    val episodeCount: Int? = null,
)

/** A selectable slice of a series. [range] is set when the slice is an episode range, not a season. */
data class EpisodeGroup(val id: Int, val label: String, val range: IntRange? = null)

fun List<EpisodeGroup>.containing(season: Int?, episode: Int): EpisodeGroup? =
    find { group -> group.range?.contains(episode) ?: (group.id == season) }

data class Episode(
    val number: Int,
    val season: Int? = null,
    val title: String,
    val overview: String = "",
    val stillUrl: String? = null,
    val airDate: String? = null,
    val isFiller: Boolean = false,
    val streamIds: List<String> = emptyList(),
) {
    val code: String get() = if (season != null) "S$season E$number" else "Episode $number"
}

enum class Section { HOME, MOVIES, SERIES, ANIME }

/** A carousel that knows how to load itself, so rows can load and fail independently. */
class RowSpec(val id: String, val title: String, val load: suspend () -> List<CatalogItem>)

interface CatalogRepository {
    fun rows(section: Section): List<RowSpec>
    suspend fun search(query: String): List<CatalogItem>
    suspend fun detail(ref: TitleRef): TitleDetail
    suspend fun episodes(detail: TitleDetail, group: EpisodeGroup): List<Episode>
}
