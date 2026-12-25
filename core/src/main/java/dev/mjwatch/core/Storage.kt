package dev.mjwatch.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.*
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Entity(tableName = "library")
data class LibraryEntry(@PrimaryKey val id: String, val title: String, val source: String,
    val openedAt: Long = 0, val bookmarked: Boolean = false, val releaseJson: String = "", val metadataId:String?=null,
    @ColumnInfo(defaultValue = "0") val bookmarkOrder: Long = 0)
@Entity(tableName = "progress")
data class Progress(@PrimaryKey val key: String, val releaseId: String, val fileId: Int, val path: String,
    val positionMs: Long, val durationMs: Long?, val updatedAt: Long, val completed: Boolean)
@Entity(tableName="metadataCache")
data class CachedMetadata(@PrimaryKey val id:String,val json:String,val updatedAt:Long)
@Dao interface WatchDao {
    @Query("SELECT * FROM metadataCache WHERE id IN (:ids)")
    suspend fun metadataRows(ids: List<String>): List<CachedMetadata>

    // Stay below the bind parameter limit of SQLite on older TVs.
    suspend fun metadataById(ids: List<String>): Map<String, CachedMetadata> =
        ids.distinct().chunked(900).flatMap { metadataRows(it) }.associateBy { it.id }

    @Query("SELECT * FROM metadataCache WHERE id=:id") suspend fun metadata(id:String):CachedMetadata?
    @Upsert suspend fun upsertMetadata(entries:List<CachedMetadata>)
    @Query("""
        DELETE FROM metadataCache WHERE rowid IN (
            SELECT rowid FROM metadataCache ORDER BY updatedAt DESC, id DESC LIMIT -1 OFFSET :keep
        )
    """)
    suspend fun pruneMetadata(keep:Int=4_000)
    @Transaction suspend fun put(entry:CachedMetadata) {
        upsertMetadata(listOf(entry))
        pruneMetadata()
    }
    @Transaction suspend fun cacheTitle(key: String, item: Metadata, now: Long, artworkChecked: Boolean = false): Metadata {
        val merged = if (item.poster != null && item.backdrop != null) item else preserveArtwork(item, metadata(key))
        val json = JSONObject(merged.json()).put("artworkChecked", artworkChecked)
        put(CachedMetadata(key, json.toString(), now))
        return merged
    }
    private fun preserveArtwork(item: Metadata, row: CachedMetadata?): Metadata {
        val previous = row?.let { metadataFromJson(it.json) } ?: return item
        return item.copy(poster = item.poster ?: previous.poster, backdrop = item.backdrop ?: previous.backdrop)
    }
    @Transaction suspend fun cacheMetadata(query:String,items:List<Metadata>,now:Long,namespace:String="") {
        fun key(item: Metadata) = if (namespace.isBlank()) item.id else "$namespace:${item.id}"
        val missing = items.filter { it.poster == null || it.backdrop == null }.map(::key)
        val stored = metadataById(missing)
        val entries = items.map { item ->
            val id = key(item)
            val merged = if (item.poster != null && item.backdrop != null) item else preserveArtwork(item, stored[id])
            CachedMetadata(id, merged.json(), now)
        }
        val index=CachedMetadata("query:$query",org.json.JSONArray(entries.map {it.id}).toString(),now)
        upsertMetadata(entries+index)
        pruneMetadata()
    }
    @Transaction suspend fun cachedMetadata(query:String):List<Metadata> {
        val row=metadata("query:$query") ?: return emptyList()
        val index = org.json.JSONArray(row.json)
        val ids = List(index.length()) { index.getString(it) }
        val stored = metadataById(ids)
        // SQL IN does not preserve shelf order or duplicates.
        return ids.mapNotNull { id -> stored[id]?.let { metadataFromJson(it.json) } }
    }
    @Query("SELECT * FROM library ORDER BY openedAt DESC") fun library(): Flow<List<LibraryEntry>>
    @Query("SELECT * FROM progress ORDER BY updatedAt DESC") fun progress(): Flow<List<Progress>>
    @Query("SELECT * FROM library WHERE id=:id") suspend fun entry(id: String): LibraryEntry?
    @Transaction suspend fun opened(value:LibraryEntry) {
        val old = entry(value.id)
        put(value.copy(bookmarked = old?.bookmarked ?: false, bookmarkOrder = old?.bookmarkOrder ?: 0,
            metadataId = value.metadataId ?: old?.metadataId))
    }
    @Query("SELECT COALESCE(MAX(bookmarkOrder), 0) + 1 FROM library") suspend fun nextBookmarkOrder(): Long
    @Transaction suspend fun toggleBookmark(value:LibraryEntry) {
        val old = entry(value.id) ?: value
        put(old.copy(bookmarked = !old.bookmarked, bookmarkOrder = if (old.bookmarked) 0 else nextBookmarkOrder()))
    }
    @Upsert suspend fun put(entry: LibraryEntry)
    @Upsert suspend fun put(progress: Progress)
    @Query("DELETE FROM progress") suspend fun clearLegacyProgress()
    @Query("UPDATE library SET openedAt=0 WHERE bookmarked=1") suspend fun preserveLegacyFavorites()
    @Query("DELETE FROM library WHERE bookmarked=0") suspend fun clearLegacyOpenings()
    @Transaction suspend fun clearLegacyHistory() {clearLegacyProgress();preserveLegacyFavorites();clearLegacyOpenings()}
    @Query("DELETE FROM library WHERE id=:id") suspend fun delete(id: String)
}
@Database(entities = [LibraryEntry::class, Progress::class,CachedMetadata::class,SyncEntity::class,OutboxEntry::class,SyncCursor::class,SnapshotEntity::class], version = 5, exportSchema = false)
abstract class WatchDatabase : RoomDatabase() {
    abstract fun dao(): WatchDao
    abstract fun syncDao(): SyncDao
    companion object {
        @Volatile private var instance: WatchDatabase? = null

        fun get(context: Context): WatchDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, WatchDatabase::class.java, "watch.db")
                .addMigrations(*MIGRATIONS)
                .enableMultiInstanceInvalidation()
                .build()
                .also { instance = it }
        }

        val MIGRATION_2_3=object:androidx.room.migration.Migration(2,3) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS syncEntity (scope TEXT NOT NULL, kind TEXT NOT NULL, entityKey TEXT NOT NULL, json TEXT NOT NULL, revision INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(scope,kind,entityKey))")
                db.execSQL("CREATE TABLE IF NOT EXISTS outbox (id TEXT NOT NULL PRIMARY KEY, scope TEXT NOT NULL, kind TEXT NOT NULL, entityKey TEXT NOT NULL, json TEXT NOT NULL, baseRevision INTEGER NOT NULL, operation TEXT NOT NULL, serverEpoch TEXT NOT NULL, historyEpoch INTEGER NOT NULL, playSession TEXT NOT NULL, sequence INTEGER NOT NULL, created INTEGER NOT NULL, conflict TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS syncCursor (scope TEXT NOT NULL PRIMARY KEY, serverEpoch TEXT NOT NULL, historyEpoch INTEGER NOT NULL, cursor INTEGER NOT NULL)")
            }
        }
        val MIGRATION_1_2=object:androidx.room.migration.Migration(1,2) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library ADD COLUMN metadataId TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS metadataCache (id TEXT NOT NULL, json TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
            }
        }
        private val MIGRATION_3_4=object:androidx.room.migration.Migration(3,4) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS snapshotEntity (scope TEXT NOT NULL, kind TEXT NOT NULL, entityKey TEXT NOT NULL, json TEXT NOT NULL, revision INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(scope,kind,entityKey))")
            }
        }
        private val MIGRATION_4_5=object:androidx.room.migration.Migration(4,5) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library ADD COLUMN bookmarkOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE library SET bookmarkOrder=rowid WHERE bookmarked=1")
                db.execSQL("ALTER TABLE syncEntity ADD COLUMN favoriteCursor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE snapshotEntity ADD COLUMN favoriteCursor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE syncCursor ADD COLUMN favoriteScan INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATIONS get() = arrayOf(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4,MIGRATION_4_5)
    }
}
private val accountsKey = stringPreferencesKey("accounts")
private val configKey = stringPreferencesKey("json")
private val Context.configStore by preferencesDataStore(
    name = "config",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { context -> listOf(ServerProfileMigration(context)) },
)

internal class ServerProfileMigration(private val context: Context) : androidx.datastore.core.DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) =
        currentData[configKey]?.let { JSONObject(it).optInt("schemaVersion", 1) < 3 } == true
    override suspend fun migrate(currentData: Preferences): Preferences {
        val migrated = encodeConfig(decodeConfig(requireNotNull(currentData[configKey])))
        // Only discard credentials of retired providers. Account tokens, trust and downloads stay intact.
        val prefs = context.getSharedPreferences("credentials", Context.MODE_PRIVATE)
        val obsolete = listOf("jackett:", "torrAuth:", "torrUser:", "torrPassword:", "torrApply:")
        val editor = prefs.edit()
        prefs.all.keys.filter { key -> key == "tmdb" ||
            (key.startsWith("release::") && !key.startsWith("release::demo:")) ||
            obsolete.any(key::startsWith) }.forEach(editor::remove)
        val pending = "install.pending:direct"
        prefs.getString(pending, null)?.let { encrypted ->
            if (!prefs.contains("install.pending:setup")) editor.putString("install.pending:setup", encrypted)
            editor.remove(pending)
        }
        check(editor.commit())
        return currentData.toMutablePreferences().apply { this[configKey] = migrated }
    }
    override suspend fun cleanUp() = Unit
}
private val diagnosticsUploadKey = stringPreferencesKey("diagnostics-upload-scope")
class Settings(private val context: Context) {
    internal val diagnosticsUploadScope = context.configStore.data.map { it[diagnosticsUploadKey] }.distinctUntilChanged()

    internal suspend fun setDiagnosticsUpload(scope: String, enabled: Boolean) {
        context.configStore.edit {
            if (enabled) it[diagnosticsUploadKey] = scope
            else if (it[diagnosticsUploadKey] == scope) it.remove(diagnosticsUploadKey)
        }
    }
    val legacyHistoryHandled=context.configStore.data.map {it[booleanPreferencesKey("legacy-history-handled")] ?: false}
    suspend fun handleLegacyHistory(){context.configStore.edit {it[booleanPreferencesKey("legacy-history-handled")]=true}}
    val destination = context.configStore.data.map {it[stringPreferencesKey("destination")] ?: "home"}.distinctUntilChanged()
    suspend fun destination(value:String) {require(value in setOf("home","search","library","history","settings"));context.configStore.edit {it[stringPreferencesKey("destination")]=value}}
    val config = context.configStore.data.map { decodeConfig(it[configKey] ?: "{}") }.distinctUntilChanged()
    // Include the account from an older installation even before its first successful sync.
    private fun Preferences.accounts() = decodeAccounts(this[accountsKey])
        .withActive(decodeConfig(this[configKey] ?: "{}"))

    val accounts = context.configStore.data.map { it.accounts() }.distinctUntilChanged()

    suspend fun rememberAccount(current: Config, name: String) {
        if (name.isBlank()) return
        context.configStore.edit { prefs ->
            if (decodeConfig(prefs[configKey] ?: "{}").connectionKey == current.connectionKey) {
                prefs[accountsKey] = encodeAccounts(prefs.accounts().withActive(current, name))
            }
        }
    }

    suspend fun activateAccount(previous: Config, next: Config, name: String) {
        require(next.historyEnabled)
        context.configStore.edit { prefs ->
            val current = decodeConfig(prefs[configKey] ?: "{}")
            if (current.connectionKey != previous.connectionKey) throw kotlinx.coroutines.CancellationException("Account changed")
            prefs[accountsKey] = encodeAccounts(prefs.accounts().withActive(next, name))
            prefs[configKey] = encodeConfig(current.copy(demo = false, managedUrl = next.managedUrl,
                serverId = next.serverId, userId = next.userId))
            prefs[stringPreferencesKey("destination")] = "home"
        }
    }

    suspend fun signOut(account: Config) {
        context.configStore.edit { prefs ->
            val current = decodeConfig(prefs[configKey] ?: "{}")
            if (current.connectionKey != account.connectionKey) throw kotlinx.coroutines.CancellationException("Account changed")
            prefs[accountsKey] = encodeAccounts(prefs.accounts().filterNot { it.scope == account.scope })
            prefs[configKey] = encodeConfig(current.copy(serverId = "", userId = ""))
            prefs[stringPreferencesKey("destination")] = "home"
        }
    }

    suspend fun save(config:Config,preserveManagedAddress:Boolean=false) {
        context.configStore.edit { prefs->
            val current=if(preserveManagedAddress)decodeConfig(prefs[configKey] ?: "{}") else null
            prefs[configKey]=encodeConfig(if(current!=null&&config.historyEnabled&&current.scope==config.scope)
                config.copy(managedUrl=current.managedUrl) else config)
        }
    }
    suspend fun moveServer(source:Config,baseUrl:String,saveCredentials:()->Unit):Boolean {
        var moved=false
        context.configStore.edit { prefs->
            val current=decodeConfig(prefs[configKey] ?: "{}")
            if(current.scope==source.scope&&current.managedUrl==source.managedUrl) {
                val updated=encodeConfig(current.copy(managedUrl=baseUrl))
                saveCredentials()
                prefs[configKey]=updated
                moved=true
            }
        }
        return moved
    }
}
fun encodeConfig(c: Config): String {
    if (c.managedUrl.isNotBlank()) require(endpoint(c.managedUrl).isHttps) {
        appTextOr(R.string.core_mjwatch_requires_https, "MJWatch требует HTTPS")
    }
    return JSONObject().put("schemaVersion", 3).put("demo", c.demo)
        .put("managedUrl", c.managedUrl).put("serverId", c.serverId).put("userId", c.userId)
        .put("releaseSearch", JSONObject().put("mode", c.releaseSearchMode.id))
        .put("appearance", JSONObject().put("theme", c.theme)).toString()
}

fun decodeConfig(raw: String): Config {
    val j = JSONObject(raw)
    val version = j.optInt("schemaVersion", 1)
    require(version in 1..3) { appTextOr(R.string.core_unknown_configuration_version, "Неизвестная версия конфигурации") }
    val demo = j.optBoolean("demo")
    // An old direct profile may contain a stale server address. Never reactivate that account.
    val account = !demo && (version == 3 || j.optString("connectionMode") == "managed")
    val url = j.optString("managedUrl").takeIf { runCatching { endpoint(it).isHttps }.getOrDefault(false) }.orEmpty()
    val mode = j.optJSONObject("releaseSearch")?.optString("mode")
    return Config(
        demo = demo, managedUrl = url,
        serverId = if (account) j.optString("serverId") else "",
        userId = if (account) j.optString("userId") else "",
        theme = j.optJSONObject("appearance")?.optString("theme", "system") ?: j.optString("theme", "system"),
        releaseSearchMode = ReleaseSearchMode.entries.firstOrNull { it.id == mode } ?: ReleaseSearchMode.Balanced,
    )
}

fun Release.json(): String = JSONObject().put("id", id).put("title", title).put("source", source)
    .put("hash", hash).put("magnet", magnet).put("download", download).put("size", size).put("seeds", seeds)
    .put("categories", categories.takeIf {it.isNotEmpty()}?.let {org.json.JSONArray(it)}).toString()
fun releaseFromJson(raw: String): Release { val j=JSONObject(raw)
    fun optional(k: String) = if (j.isNull(k)) null else j.optString(k).takeIf { it.isNotBlank() }
    return Release(j.getString("id"), j.getString("title"), j.getString("source"), optional("hash"), optional("magnet"), optional("download"),
        if(j.isNull("size")) null else j.getLong("size"), if(j.isNull("seeds")) null else j.getInt("seeds"),
        releaseCategories(j.opt("categories")))
}
/** All sensitive URLs (including tracker passkeys) stay encrypted; backups are disabled in both APKs. */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("credentials", Context.MODE_PRIVATE)
    private companion object { val keyCreationLock = Any() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("mjwatch", null) as? SecretKey)?.let { return it }
        // Two independent clients can be the first to write after a clean install.
        return synchronized(keyCreationLock) {
            (ks.getKey("mjwatch", null) as? SecretKey) ?: createKey()
        }
    }
    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("mjwatch", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()

    fun put(name: String, value: String) = putAll(mapOf(name to value))
    internal fun putAll(values:Map<String,String>,removePrefix:String?=null) {
        val editor=prefs.edit()
        if(removePrefix!=null)prefs.all.keys.filter {it.startsWith(removePrefix)}.forEach {editor.remove(it)}
        val secret=key()
        for((name,value) in values) {
            val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,secret)
            editor.putString(name,Base64.encodeToString(c.iv+c.doFinal(value.toByteArray()),Base64.NO_WRAP))
        }
        check(editor.commit()) {appTextOr(R.string.core_the_secret_could_not_be_saved, "Не удалось сохранить секрет")}
    }
    fun get(name: String): String = runCatching {prefs.getString(name, null)?.let {
        val bytes=Base64.decode(it, Base64.NO_WRAP); val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0,12)))
        String(c.doFinal(bytes.copyOfRange(12, bytes.size)))
    } ?: ""}.getOrDefault("") // A failed read must never delete a newer value or a temporarily unavailable key.
}
