package app.lantern.tv.data.db

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * The desktop stand-in for the Android app's Room database. Same entities and queries, kept as two
 * small JSON files in the user's app-data folder. It holds progress and addon links only, never media.
 */

@Serializable
data class WatchEntity(
    val videoKey: String,
    val titleKey: String,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val positionMs: Long,
    val durationMs: Long,
    val finished: Boolean,
    val updatedAt: Long,
)

@Serializable
data class AddonEntity(
    val url: String,
    val manifestJson: String,
    val enabled: Boolean,
    val addedAt: Long,
)

interface WatchDao {
    suspend fun upsert(entity: WatchEntity)
    fun recent(limit: Int): Flow<List<WatchEntity>>
    fun forTitle(titleKey: String): Flow<List<WatchEntity>>
    suspend fun find(videoKey: String): WatchEntity?
    suspend fun clear()
}

interface AddonDao {
    suspend fun upsert(entity: AddonEntity)
    fun all(): Flow<List<AddonEntity>>
    suspend fun find(url: String): AddonEntity?
    suspend fun setEnabled(url: String, enabled: Boolean)
    suspend fun delete(url: String)
}

/** Where Lantern keeps its files: %APPDATA%\Lantern on Windows, ~/.lantern elsewhere. */
object AppDirs {
    val data: File by lazy {
        val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
        val dir = if (appData != null) File(appData, "Lantern") else File(System.getProperty("user.home"), ".lantern")
        dir.apply { mkdirs() }
    }
}

private val StoreJson = Json { ignoreUnknownKeys = true; prettyPrint = false }

/** A list kept in memory and written to disk after every change. Writes go through a temp file. */
internal class JsonListFile<T>(private val file: File, private val serializer: KSerializer<T>) {
    private val writeLock = Mutex()

    val items = MutableStateFlow(read())

    private fun read(): List<T> = runCatching {
        if (!file.exists()) emptyList() else StoreJson.decodeFromString(ListSerializer(serializer), file.readText())
    }.getOrElse {
        // A damaged file shouldn't stop the app from starting. Keep it aside in case it matters.
        runCatching { file.copyTo(File(file.path + ".broken"), overwrite = true) }
        emptyList()
    }

    /** Changes and writes happen under one lock, so the file always ends up with the latest list. */
    suspend fun change(block: (List<T>) -> List<T>): Unit = writeLock.withLock {
        items.update(block)
        val snapshot = items.value
        withContext(Dispatchers.IO) {
            val temp = File(file.path + ".tmp")
            temp.writeText(StoreJson.encodeToString(ListSerializer(serializer), snapshot))
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Unit
        }
    }
}

class DesktopDatabase(dir: File = AppDirs.data) {
    private val watch = JsonListFile(File(dir, "watch-history.json"), WatchEntity.serializer())
    private val addonList = JsonListFile(File(dir, "addons.json"), AddonEntity.serializer())

    fun watchDao(): WatchDao = object : WatchDao {
        override suspend fun upsert(entity: WatchEntity) =
            watch.change { rows -> rows.filterNot { it.videoKey == entity.videoKey } + entity }

        override fun recent(limit: Int): Flow<List<WatchEntity>> =
            watch.items.map { rows -> rows.sortedByDescending { it.updatedAt }.take(limit) }

        override fun forTitle(titleKey: String): Flow<List<WatchEntity>> =
            watch.items.map { rows -> rows.filter { it.titleKey == titleKey } }

        override suspend fun find(videoKey: String): WatchEntity? = watch.items.value.find { it.videoKey == videoKey }

        override suspend fun clear() = watch.change { emptyList() }
    }

    fun addonDao(): AddonDao = object : AddonDao {
        override suspend fun upsert(entity: AddonEntity) =
            addonList.change { rows ->
                val index = rows.indexOfFirst { it.url == entity.url }
                if (index < 0) rows + entity else rows.toMutableList().also { it[index] = entity }
            }

        override fun all(): Flow<List<AddonEntity>> = addonList.items.map { rows -> rows.sortedBy { it.addedAt } }

        override suspend fun find(url: String): AddonEntity? = addonList.items.value.find { it.url == url }

        override suspend fun setEnabled(url: String, enabled: Boolean) =
            addonList.change { rows -> rows.map { if (it.url == url) it.copy(enabled = enabled) else it } }

        override suspend fun delete(url: String) = addonList.change { rows -> rows.filterNot { it.url == url } }
    }
}

/** Desktop-only settings, such as the TMDB key, which the Android app compiles in instead. */
@Serializable
data class DesktopSettings(val tmdbApiKey: String = "")

class SettingsStore(dir: File = AppDirs.data) {
    private val file = JsonListFile(File(dir, "settings.json"), DesktopSettings.serializer())

    val settings: Flow<DesktopSettings> = file.items.map { it.firstOrNull() ?: DesktopSettings() }
    val current: DesktopSettings get() = file.items.value.firstOrNull() ?: DesktopSettings()

    suspend fun update(block: (DesktopSettings) -> DesktopSettings) =
        file.change { listOf(block(it.firstOrNull() ?: DesktopSettings())) }
}
