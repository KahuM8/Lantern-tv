package app.lantern.tv.data

import app.lantern.tv.domain.CatalogItem
import app.lantern.tv.domain.CatalogRepository
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.RowSpec
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Presents several metadata sources as one catalog. [browse] holds the sources shown to the user;
 * [bySource] can hold more, so history entries still open after the active sources change.
 */
class CatalogHub(
    private val browse: List<CatalogRepository>,
    private val bySource: Map<CatalogSource, CatalogRepository>,
) {
    fun rows(section: Section): List<RowSpec> = browse.flatMap { it.rows(section) }

    /** Returns whatever succeeded, and fails only if every source failed. */
    suspend fun search(query: String): List<CatalogItem> = coroutineScope {
        val results = browse.map { repository ->
            async {
                try {
                    Result.success(repository.search(query))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }.awaitAll()
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
        interleave(results.mapNotNull { it.getOrNull() }).distinctBy { it.ref.key }
    }

    fun repository(ref: TitleRef): CatalogRepository =
        requireNotNull(bySource[ref.source]) { "This title's source isn't set up. Add a TMDB key to open it." }

    /** Mixes sources fairly instead of listing one after the other. */
    private fun <T> interleave(lists: List<List<T>>): List<T> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { index -> lists.mapNotNull { it.getOrNull(index) } }
}
