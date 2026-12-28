package app.lantern.tv.data.addon

import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.get
import app.lantern.tv.domain.MUSIC_TYPE
import app.lantern.tv.domain.MusicRow
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * The music half of the addon protocol. It reuses the same manifest and URL scheme as films, so a
 * music addon is installed in Settings exactly like any other addon.
 *
 * `GET /catalog/music/{catalogId}.json` → `{"metas": [show, ...]}`
 * `GET /stream/music/{showId}.json`     → `{"streams": [source, ...]}`
 */
object MusicProtocol {

    fun parseCatalog(json: String, addonKey: String): List<Show> {
        val metas = AddonProtocol.parseObject(json)["metas"] as? JsonArray ?: return emptyList()
        return metas.mapNotNull { element ->
            val meta = element as? JsonObject ?: return@mapNotNull null
            val id = meta.string("id") ?: return@mapNotNull null
            val title = meta.string("name") ?: return@mapNotNull null
            Show(
                id = id,
                artist = meta.string("artist") ?: meta.strings("cast").firstOrNull() ?: title,
                title = title,
                venue = meta.string("venue"),
                date = meta.string("date") ?: meta.string("releaseInfo"),
                artworkUrl = (meta.string("poster") ?: meta.string("background"))?.takeIf(AddonProtocol::isHttp),
                description = meta.string("description").orEmpty(),
                addonKey = addonKey,
            )
        }
    }

    /**
     * Accepts three shapes, so simple addons stay simple:
     * - `{"title", "tracks": [{"title", "url"}]}` – a whole setlist of direct links
     * - `{"title", "url"}` – a single direct track
     * - `{"title", "infoHash", "fileIdx"?, "sources"?}` – a torrent; without fileIdx, every audio file
     */
    fun parseSources(json: String, provider: String): List<MusicSource> {
        val entries = AddonProtocol.parseObject(json)["streams"] as? JsonArray ?: return emptyList()
        return entries.mapNotNull { (it as? JsonObject)?.let { obj -> parseSource(obj, provider) } }
    }

    private fun parseSource(obj: JsonObject, provider: String): MusicSource? {
        val label = obj.string("name") ?: obj.string("title") ?: provider
        val headers = AddonProtocol.requestHeaders(obj["behaviorHints"] as? JsonObject)

        (obj["tracks"] as? JsonArray)?.let { array ->
            val tracks = array.mapIndexedNotNull { index, element ->
                val track = element as? JsonObject ?: return@mapIndexedNotNull null
                val url = track.string("url")?.takeIf(AddonProtocol::isHttp) ?: return@mapIndexedNotNull null
                MusicSource.DirectTrack(track.string("title") ?: "Track ${index + 1}", url, headers)
            }
            return if (tracks.isEmpty()) null else MusicSource.Tracks(label, tracks)
        }

        obj.string("url")?.takeIf(AddonProtocol::isHttp)?.let { url ->
            val title = obj.string("title") ?: label
            return MusicSource.Tracks(label, listOf(MusicSource.DirectTrack(title, url, headers)))
        }

        val infoHash = obj.string("infoHash")?.lowercase()?.takeIf(::isInfoHash) ?: return null
        return MusicSource.Torrent(
            label = label,
            infoHash = infoHash,
            // Stremio-style addons list trackers as "tracker:udp://…"; DHT entries need no address.
            trackers = obj.strings("sources").mapNotNull { it.removePrefix("tracker:").takeIf(::isTracker) },
            fileIndex = (obj["fileIdx"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 },
        )
    }

    /** 40 hex characters (v1) or 32 base32 characters, which is how magnet links carry them. */
    internal fun isInfoHash(value: String): Boolean =
        Regex("""[0-9a-f]{40}|[a-z2-7]{32}""").matches(value)

    private fun isTracker(value: String): Boolean =
        listOf("udp://", "http://", "https://", "wss://").any { value.startsWith(it, ignoreCase = true) }
}

/** Fetches music catalogs and sources from installed addons. */
class MusicAddons(private val http: HttpFetcher, private val timeoutMs: Long = 15_000) {

    /** One row per music catalog across all enabled addons. A failing addon is left out, not fatal. */
    suspend fun rows(addons: List<InstalledAddon>): List<MusicRow> = coroutineScope {
        addons.filter { it.enabled && it.manifest.providesMusic }
            .flatMap { addon -> addon.manifest.musicCatalogs.map { addon to it } }
            .map { (addon, catalog) ->
                async {
                    val shows = attempt { fetchCatalog(addon, catalog.id) }.orEmpty()
                    MusicRow(addon.url.stored, catalog.id, "${catalog.name}  ·  ${addon.manifest.name}", shows)
                }
            }
            .awaitAll()
            .filter { it.shows.isNotEmpty() }
    }

    suspend fun sources(addon: InstalledAddon, show: Show): List<MusicSource> =
        withTimeoutOrNull(timeoutMs) {
            MusicProtocol.parseSources(http.get(addon.url.stream(MUSIC_TYPE, show.id)), addon.manifest.name)
        } ?: throw java.io.IOException("${addon.manifest.name} took too long to respond.")

    private suspend fun fetchCatalog(addon: InstalledAddon, catalogId: String): List<Show> =
        withTimeoutOrNull(timeoutMs) {
            MusicProtocol.parseCatalog(http.get(addon.url.catalog(MUSIC_TYPE, catalogId)), addon.url.stored)
        }.orEmpty()

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
