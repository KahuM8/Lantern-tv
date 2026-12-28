package app.lantern.tv.data.addon

import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.get
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.StreamRequest
import app.lantern.tv.domain.StreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class InstalledAddon(val url: AddonUrl, val manifest: AddonManifest, val enabled: Boolean)

/** One provider's answer. [order] is the provider's position, for stable grouping in the UI. */
sealed interface AddonOutcome {
    val order: Int
    val provider: String

    data class Found(
        override val order: Int,
        override val provider: String,
        val streams: List<StreamSource>,
        val unsupported: Int,
        /** Streams hidden because they're tagged with an audio language you didn't ask for. */
        val otherLanguage: Int = 0,
    ) : AddonOutcome

    data class Failed(override val order: Int, override val provider: String, val message: String) : AddonOutcome
}

class AddonClient(private val http: HttpFetcher) {

    /** Downloads and validates a manifest. Throws with a user-readable message when unusable. */
    suspend fun fetchManifest(url: AddonUrl): Pair<AddonManifest, String> {
        val json = http.get(url.manifest)
        val manifest = AddonProtocol.parseManifest(json)
        require(manifest.streams != null) { "${manifest.name} doesn't provide streams, so there's nothing to add." }
        return manifest to json
    }

    suspend fun fetchStreams(addon: InstalledAddon, type: String, id: String): ParsedStreams =
        AddonProtocol.parseStreams(http.get(addon.url.stream(type, id)), addon.manifest.name)
}

/**
 * Asks every enabled addon at once and emits answers as they arrive, so one slow or broken addon
 * never holds up the rest.
 */
class StreamResolver(
    private val client: AddonClient,
    private val timeoutMs: Long = 15_000,
    private val builtIn: (StreamRequest) -> List<StreamSource> = { emptyList() },
) {
    fun resolve(request: StreamRequest, addons: List<InstalledAddon>): Flow<AddonOutcome> = channelFlow {
        val local = builtIn(request)
        if (local.isNotEmpty()) send(AddonOutcome.Found(-1, local.first().provider, local, 0))

        addons.filter { it.enabled }.forEachIndexed { order, addon ->
            val (type, id) = addon.manifest.match(request) ?: return@forEachIndexed
            launch { send(query(order, addon, type, id, request)) }
        }
    }

    private suspend fun query(
        order: Int,
        addon: InstalledAddon,
        type: String,
        id: String,
        request: StreamRequest,
    ): AddonOutcome {
        val name = addon.manifest.name
        return try {
            val parsed = withTimeoutOrNull(timeoutMs) { client.fetchStreams(addon, type, id) }
                ?: return AddonOutcome.Failed(order, name, "The addon took too long to respond.")
            val allowed = AudioLanguage.allowedFor(request)
            val (kept, hidden) = parsed.streams.partition { AudioLanguage.isAllowed(it, allowed, request.title) }
            // sortedBy is stable, so the addon's own ordering survives within each quality.
            AddonOutcome.Found(
                order, name, kept.sortedByDescending { it.quality.rank }, parsed.unsupported,
                otherLanguage = hidden.size,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AddonOutcome.Failed(order, name, e.userMessage())
        }
    }
}
