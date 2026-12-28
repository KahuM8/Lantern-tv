package app.lantern.tv.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Holds progress and metadata links only. No media is ever stored. */
@Entity(tableName = "watch_history", indices = [Index("titleKey"), Index("updatedAt")])
data class WatchEntity(
    @PrimaryKey val videoKey: String,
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

@Entity(tableName = "addons")
data class AddonEntity(
    @PrimaryKey val url: String,
    val manifestJson: String,
    val enabled: Boolean,
    val addedAt: Long,
)

@Dao
interface WatchDao {
    @Upsert
    suspend fun upsert(entity: WatchEntity)

    @Query("SELECT * FROM watch_history ORDER BY updatedAt DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<WatchEntity>>

    @Query("SELECT * FROM watch_history WHERE titleKey = :titleKey")
    fun forTitle(titleKey: String): Flow<List<WatchEntity>>

    @Query("SELECT * FROM watch_history WHERE videoKey = :videoKey")
    suspend fun find(videoKey: String): WatchEntity?

    @Query("DELETE FROM watch_history")
    suspend fun clear()
}

@Dao
interface AddonDao {
    @Upsert
    suspend fun upsert(entity: AddonEntity)

    @Query("SELECT * FROM addons ORDER BY addedAt")
    fun all(): Flow<List<AddonEntity>>

    @Query("SELECT * FROM addons WHERE url = :url")
    suspend fun find(url: String): AddonEntity?

    @Query("UPDATE addons SET enabled = :enabled WHERE url = :url")
    suspend fun setEnabled(url: String, enabled: Boolean)

    @Query("DELETE FROM addons WHERE url = :url")
    suspend fun delete(url: String)
}

@Database(entities = [WatchEntity::class, AddonEntity::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun watchDao(): WatchDao
    abstract fun addonDao(): AddonDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "lantern.db").build()
    }
}
