package app.lantern.tv.data.addon

import app.lantern.tv.data.net.LenientJson
import app.lantern.tv.domain.MUSIC_TYPE
import app.lantern.tv.domain.Quality
import app.lantern.tv.domain.StreamRequest
import app.lantern.tv.domain.StreamSource
import app.lantern.tv.domain.SubtitleSource
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class AddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    /** Null when the addon doesn't provide streams. */
    val streams: StreamRule?,
    /** Music catalogs this addon lists on the Music tab. Empty for film and series addons. */
    val musicCatalogs: List<MusicCatalog> = emptyList(),
) {
    data class MusicCatalog(val id: String, val name: String)

    /** True when the addon can answer `/stream/music/...`. */
    val providesMusic: Boolean
        get() = streams != null && (streams.types.isEmpty() || MUSIC_TYPE in streams.types)

    /** Empty lists mean "no restriction". */
    data class StreamRule(val types: List<String>, val idPrefixes: List<String>)

    /** The `{type}` and `{id}` to query, or null if this addon can't answer the request. */
    fun match(request: StreamRequest): Pair<String, String>? {
        val rule = streams ?: return null
        val type = request.types.firstOrNull { rule.types.isEmpty() || it in rule.types } ?: return null
        val id = request.ids.firstOrNull { candidate ->
            rule.idPrefixes.isEmpty() || rule.idPrefixes.any(candidate::startsWith)
        } ?: return null
        return type to id
    }
}

data class ParsedStreams(val streams: List<StreamSource>, val unsupported: Int)

/**
 * Reads addon JSON by hand rather than into fixed classes. Addons are written by many people:
 * `resources` mixes strings and objects, and one malformed stream shouldn't discard the others.
 */
object AddonProtocol {

    fun parseManifest(json: String): AddonManifest {
        val root = parseObject(json)
        val name = root.string("name")
        requireNotNull(name) { "That address isn't an addon: its manifest has no name." }
        return AddonManifest(
            id = root.string("id") ?: name,
            name = name,
            version = root.string("version") ?: "",
            description = root.string("description") ?: "",
            streams = streamRule(root),
            musicCatalogs = musicCatalogs(root),
        )
    }

    private fun musicCatalogs(root: JsonObject): List<AddonManifest.MusicCatalog> =
        (root["catalogs"] as? JsonArray).orEmpty().mapNotNull { element ->
            val catalog = element as? JsonObject ?: return@mapNotNull null
            if (catalog.string("type") != MUSIC_TYPE) return@mapNotNull null
            val id = catalog.string("id") ?: return@mapNotNull null
            AddonManifest.MusicCatalog(id, catalog.string("name") ?: id)
        }

    private fun streamRule(root: JsonObject): AddonManifest.StreamRule? {
        val types = root.strings("types")
        val prefixes = root.strings("idPrefixes")
        // A minimal addon may omit `resources`; the only thing we'd ask it for is streams.
        val resources = root["resources"] as? JsonArray
            ?: return AddonManifest.StreamRule(types, prefixes)
        for (resource in resources) {
            when (resource) {
                is JsonPrimitive ->
                    if (resource.contentOrNull == "stream") return AddonManifest.StreamRule(types, prefixes)
                is JsonObject ->
                    if (resource.string("name") == "stream") {
                        return AddonManifest.StreamRule(
                            types = if ("types" in resource) resource.strings("types") else types,
                            idPrefixes = if ("idPrefixes" in resource) resource.strings("idPrefixes") else prefixes,
                        )
                    }
                else -> Unit
            }
        }
        return null
    }

    fun parseStreams(json: String, provider: String): ParsedStreams {
        val entries = parseObject(json)["streams"] as? JsonArray ?: return ParsedStreams(emptyList(), 0)
        val streams = entries.mapNotNull { (it as? JsonObject)?.let { obj -> parseStream(obj, provider) } }
        return ParsedStreams(streams, unsupported = entries.size - streams.size)
    }

    /**
     * Returns null for anything that isn't a direct HTTP(S) stream. Torrents stay hidden here on
     * purpose: films and series only ever play direct links. Music uses [MusicProtocol] instead.
     */
    private fun parseStream(obj: JsonObject, provider: String): StreamSource? {
        val url = obj.string("url")?.takeIf(::isHttp) ?: return null
        val name = obj.string("name")
        val title = obj.string("title")
        val description = obj.string("description") ?: title
        val hints = obj["behaviorHints"] as? JsonObject
        val heading = name ?: title ?: provider
        return StreamSource(
            provider = provider,
            title = heading.oneLine(),
            detail = description?.oneLine()?.takeIf { it != heading.oneLine() },
            url = url,
            quality = Quality.detect(
                obj.string("quality"), obj.string("resolution"),
                name, title, description, hints?.string("filename"),
            ),
            subtitles = (obj["subtitles"] as? JsonArray).orEmpty().mapNotNull(::parseSubtitle),
            headers = requestHeaders(hints),
        )
    }

    /** Accepts `{url, lang, label}` objects and bare URL strings. */
    private fun parseSubtitle(element: JsonElement): SubtitleSource? = when (element) {
        is JsonPrimitive -> element.contentOrNull?.takeIf(::isHttp)?.let { SubtitleSource(it) }
        is JsonObject -> element.string("url")?.takeIf(::isHttp)?.let {
            SubtitleSource(
                url = it,
                language = element.string("lang") ?: element.string("language"),
                label = element.string("label"),
            )
        }
        else -> null
    }

    internal val blockedHeaders = setOf("host", "range", "content-length", "connection", "transfer-encoding")
    private val headerName = Regex("""[A-Za-z0-9!#$%&'*+.^_`|~-]+""")

    internal fun requestHeaders(hints: JsonObject?): Map<String, String> {
        val request = (hints?.get("proxyHeaders") as? JsonObject)?.get("request") as? JsonObject
            ?: return emptyMap()
        return request.keys.mapNotNull { key ->
            val value = request.string(key) ?: return@mapNotNull null
            // Malformed values would make the HTTP client throw mid-playback.
            val valid = headerName.matches(key) && key.lowercase() !in blockedHeaders &&
                value.all { it == '\t' || it in ' '..'~' }
            if (valid) key to value else null
        }.toMap()
    }

    internal fun isHttp(url: String) =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    internal fun parseObject(json: String): JsonObject =
        LenientJson.parseToJsonElement(json.removePrefix("\uFEFF")) as? JsonObject
            ?: throw SerializationException("Expected a JSON object")

    private fun String.oneLine() = lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ·  ")
}

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
