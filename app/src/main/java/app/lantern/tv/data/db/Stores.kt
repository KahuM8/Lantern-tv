package app.lantern.tv.data.db

import app.lantern.tv.data.addon.AddonClient
import app.lantern.tv.data.addon.AddonManifest
import app.lantern.tv.data.addon.AddonProtocol
import app.lantern.tv.data.addon.AddonUrl
import app.lantern.tv.data.addon.InstalledAddon
import app.lantern.tv.domain.PlayTarget
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.WatchRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class WatchHistory(private val dao: WatchDao, private val clock: () -> Long = System::currentTimeMillis) {

    val continueWatching: Flow<List<WatchEntry>> =
        dao.recent(limit = 300).map { rows -> WatchRules.continueWatching(rows.mapNotNull { it.toEntry() }) }

    fun forTitle(ref: TitleRef): Flow<List<WatchEntry>> =
        dao.forTitle(ref.key).map { rows -> rows.mapNotNull { it.toEntry() } }

    suspend fun find(videoKey: String): WatchEntry? = dao.find(videoKey)?.toEntry()

    suspend fun save(target: PlayTarget, positionMs: Long, durationMs: Long) {
        dao.upsert(
            WatchEntity(
                videoKey = target.videoKey,
                titleKey = target.item.ref.key,
                title = target.item.title,
                posterUrl = target.item.posterUrl,
                backdropUrl = target.item.backdropUrl,
                season = target.episode?.season,
                episode = target.episode?.number,
                episodeTitle = target.episode?.title,
                positionMs = positionMs,
                durationMs = durationMs,
                finished = WatchRules.isFinished(positionMs, durationMs),
                updatedAt = clock(),
            ),
        )
    }

    suspend fun clear() = dao.clear()

    private fun WatchEntity.toEntry(): WatchEntry? {
        val ref = TitleRef.parse(titleKey) ?: return null
        return WatchEntry(
            videoKey, ref, title, posterUrl, backdropUrl, season, episode, episodeTitle,
            positionMs, durationMs, finished, updatedAt,
        )
    }
}

class AddonRepository(
    private val dao: AddonDao,
    private val client: AddonClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val addons: Flow<List<InstalledAddon>> = dao.all().map { rows ->
        rows.mapNotNull { row ->
            // An unreadable row should never take the whole list down with it.
            runCatching {
                InstalledAddon(AddonUrl.parse(row.url), AddonProtocol.parseManifest(row.manifestJson), row.enabled)
            }.getOrNull()
        }
    }

    /** Checks the address really is a usable addon before saving. Re-adding refreshes its manifest. */
    suspend fun add(input: String): AddonManifest {
        val url = AddonUrl.parse(input)
        val (manifest, json) = client.fetchManifest(url)
        val addedAt = dao.find(url.stored)?.addedAt ?: clock()
        dao.upsert(AddonEntity(url.stored, json, enabled = true, addedAt = addedAt))
        return manifest
    }

    suspend fun setEnabled(addon: InstalledAddon, enabled: Boolean) = dao.setEnabled(addon.url.stored, enabled)

    suspend fun remove(addon: InstalledAddon) = dao.delete(addon.url.stored)
}
