package dev.mjwatch.core

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class OfflineState { QUEUED, DOWNLOADING, PAUSED, READY, FAILED, CANCELLED }

data class OfflineDownload(
    val id: String,
    val releaseId: String,
    val title: String,
    val metadataId: String?,
    val fileId: Int,
    val path: String,
    val contentKey: String,
    val season: Int?,
    val episode: Int?,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val state: OfflineState,
    val error: String?,
    val quality: String? = null,
    val runtimeMinutes: Int? = null,
    val seasonCount: Int? = null,
    val networkFailure: Boolean? = null,
    val segmentPercent: Int? = null,
) {
    val percent get() = if (totalBytes > 0) (bytesDownloaded * 100.0 / totalBytes).toInt().coerceIn(0, 100)
        else if (bytesDownloaded > 0) segmentPercent ?: 0 else 0
}

// Keep the source coordinates, never a stream URL, release magnet or authorization header.
@Entity(tableName = "downloads", primaryKeys = ["id"])
internal data class OfflineRecord(
    @Embedded val item: OfflineDownload,
    val profile: String,
    val source: String,
    val handle: String,
    val createdAt: Long,
    val posterPath: String? = null,
    val segments: String? = null,
    val voiceId: Int? = null,
    val videoHeight: Int? = null,
)

@Dao
internal interface OfflineDao {
    @Query("SELECT * FROM downloads WHERE profile = :profile ORDER BY createdAt DESC, id")
    fun observe(profile: String): Flow<List<OfflineRecord>>

    @Query("SELECT * FROM downloads WHERE profile = :profile AND id = :id")
    suspend fun get(profile: String, id: String): OfflineRecord?

    @Query("""SELECT * FROM downloads WHERE profile = :profile AND state = 'READY' AND episode IS NOT NULL
        AND (metadataId = :metadataId OR (:metadataId IS NULL AND metadataId IS NULL AND releaseId = :releaseId))
        ORDER BY createdAt DESC, id""")
    suspend fun readyEpisodes(profile: String, metadataId: String?, releaseId: String): List<OfflineRecord>

    @Query("SELECT * FROM downloads WHERE profile = :profile AND id IN (:ids)")
    suspend fun records(profile: String, ids: List<String>): List<OfflineRecord>

    suspend fun recordsById(profile: String, ids: List<String>): Map<String, OfflineRecord> =
        ids.distinct().chunked(900).flatMap { records(profile, it) }.associateBy { it.item.id }

    @Query("SELECT * FROM downloads WHERE profile = :profile AND state IN ('QUEUED', 'DOWNLOADING') ORDER BY createdAt, season, episode, path, id LIMIT 1")
    suspend fun next(profile: String): OfflineRecord?

    @Upsert suspend fun put(record: OfflineRecord)

    @Upsert suspend fun put(records: List<OfflineRecord>)

    @Query("UPDATE downloads SET state = 'READY', bytesDownloaded = totalBytes, error = NULL, segments = :segments WHERE id = :id")
    suspend fun ready(id: String, segments: String?)

    @Query("UPDATE downloads SET bytesDownloaded = :bytes, segmentPercent = :percent WHERE id = :id")
    suspend fun hlsProgress(id: String, bytes: Long, percent: Int)

    @Query("UPDATE downloads SET state = :state, bytesDownloaded = :bytes, error = :error, networkFailure = :networkFailure WHERE id = :id")
    suspend fun update(id: String, state: OfflineState, bytes: Long, error: String? = null, networkFailure: Boolean? = null)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [OfflineRecord::class], version = 5, exportSchema = false)
internal abstract class OfflineDatabase : RoomDatabase() {
    abstract fun downloads(): OfflineDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN voiceId INTEGER")
                db.execSQL("ALTER TABLE downloads ADD COLUMN videoHeight INTEGER")
                db.execSQL("ALTER TABLE downloads ADD COLUMN segmentPercent INTEGER")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN quality TEXT")
                db.execSQL("ALTER TABLE downloads ADD COLUMN runtimeMinutes INTEGER")
                db.execSQL("ALTER TABLE downloads ADD COLUMN seasonCount INTEGER")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN networkFailure INTEGER")
            }
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN posterPath TEXT")
                db.execSQL("ALTER TABLE downloads ADD COLUMN segments TEXT")
            }
        }
    }
}
