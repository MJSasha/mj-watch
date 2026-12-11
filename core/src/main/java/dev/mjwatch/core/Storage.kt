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
    val openedAt: Long = 0, val bookmarked: Boolean = false, val releaseJson: String = "", val metadataId:String?=null)
@Entity(tableName = "progress")
data class Progress(@PrimaryKey val key: String, val releaseId: String, val fileId: Int, val path: String,
    val positionMs: Long, val durationMs: Long?, val updatedAt: Long, val completed: Boolean)
@Entity(tableName="metadataCache")
data class CachedMetadata(@PrimaryKey val id:String,val json:String,val updatedAt:Long)
@Dao interface WatchDao {
    @Query("SELECT * FROM metadataCache") fun metadataEntries():Flow<List<CachedMetadata>>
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
        val merged = preserveArtwork(key, item)
        val json = JSONObject(merged.json()).put("artworkChecked", artworkChecked)
        put(CachedMetadata(key, json.toString(), now))
        return merged
    }
    private suspend fun preserveArtwork(key: String, item: Metadata): Metadata {
        if (item.poster != null && item.backdrop != null) return item
        val previous = metadata(key)?.let { metadataFromJson(it.json) } ?: return item
        return item.copy(poster = item.poster ?: previous.poster, backdrop = item.backdrop ?: previous.backdrop)
    }
    @Transaction suspend fun cacheMetadata(query:String,items:List<Metadata>,now:Long,namespace:String="") {
        val entries = items.map { item ->
            val key = if (namespace.isBlank()) item.id else "$namespace:${item.id}"
            CachedMetadata(key, preserveArtwork(key, item).json(), now)
        }
        val index=CachedMetadata("query:$query",org.json.JSONArray(entries.map {it.id}).toString(),now)
        upsertMetadata(entries+index)
        pruneMetadata()
    }
    @Transaction suspend fun cachedMetadata(query:String):List<Metadata> {
        val row=metadata("query:$query") ?: return emptyList()
        val ids=org.json.JSONArray(row.json)
        return (0 until ids.length()).mapNotNull {metadata(ids.getString(it))?.let {metadataFromJson(it.json)}}
    }
    @Query("SELECT * FROM library ORDER BY openedAt DESC") fun library(): Flow<List<LibraryEntry>>
    @Query("SELECT * FROM progress ORDER BY updatedAt DESC") fun progress(): Flow<List<Progress>>
    @Query("SELECT * FROM library WHERE id=:id") suspend fun entry(id: String): LibraryEntry?
    @Transaction suspend fun opened(value:LibraryEntry) {val old=entry(value.id);put(value.copy(bookmarked=old?.bookmarked ?: false,metadataId=value.metadataId ?: old?.metadataId))}
    @Transaction suspend fun toggleBookmark(value:LibraryEntry) {val old=entry(value.id) ?: value;put(old.copy(bookmarked=!old.bookmarked))}
    @Upsert suspend fun put(entry: LibraryEntry)
    @Upsert suspend fun put(progress: Progress)
    @Query("DELETE FROM progress") suspend fun clearLegacyProgress()
    @Query("UPDATE library SET openedAt=0 WHERE bookmarked=1") suspend fun preserveLegacyFavorites()
    @Query("DELETE FROM library WHERE bookmarked=0") suspend fun clearLegacyOpenings()
    @Transaction suspend fun clearLegacyHistory() {clearLegacyProgress();preserveLegacyFavorites();clearLegacyOpenings()}
    @Query("DELETE FROM library WHERE id=:id") suspend fun delete(id: String)
}
@Database(entities = [LibraryEntry::class, Progress::class,CachedMetadata::class,SyncEntity::class,OutboxEntry::class,SyncCursor::class,SnapshotEntity::class], version = 4, exportSchema = false)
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
        val MIGRATIONS get() = arrayOf(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4)
    }
}
private val Context.configStore by preferencesDataStore("config", corruptionHandler=androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {emptyPreferences()})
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
    val config = context.configStore.data.map { decodeConfig(it[stringPreferencesKey("json")] ?: "{}") }.distinctUntilChanged()
    suspend fun save(config:Config,preserveManagedAddress:Boolean=false) {
        context.configStore.edit { prefs->
            val key=stringPreferencesKey("json")
            val current=if(preserveManagedAddress)decodeConfig(prefs[key] ?: "{}") else null
            prefs[key]=encodeConfig(if(current!=null&&config.historyEnabled&&current.scope==config.scope)
                config.copy(managedUrl=current.managedUrl) else config)
        }
    }
    suspend fun moveServer(source:Config,baseUrl:String,saveCredentials:()->Unit):Boolean {
        var moved=false
        context.configStore.edit { prefs->
            val key=stringPreferencesKey("json")
            val current=decodeConfig(prefs[key] ?: "{}")
            if(current.scope==source.scope&&current.managedUrl==source.managedUrl) {
                val updated=encodeConfig(current.copy(managedUrl=baseUrl))
                saveCredentials()
                prefs[key]=updated
                moved=true
            }
        }
        return moved
    }
}
fun encodeConfig(c: Config,includeAccount:Boolean=true): String {
    require(c.releaseApi in setOf("auto","torznab","prowlarr")) {appTextOr(R.string.core_unknown_search_api, "Неизвестный API поиска")}
    require(c.managed||c.indexers.isBlank()||c.hasSearchIndexerIds()) {appTextOr(R.string.core_enter_numeric_prowlarr_indexer_ids, "Укажите числовые ID индексаторов Prowlarr")}
    listOf(c.jackett,c.torrServer).filter {it.isNotBlank()}.forEach {endpoint(it)}
    val indexers=org.json.JSONArray()
    c.indexers.split(',').map {it.trim()}.filter {it.isNotBlank()}.forEach {id ->
        val path=c.torznabPaths[id] ?: defaultTorznabPath(c.releaseApi,id)
        validateTorznabPath(path)
        indexers.put(JSONObject().put("id",id).put("torznabPath",path).put("enabled",true))
    }
    require(c.connectionMode in setOf("direct","managed"))
    if(c.managedUrl.isNotBlank()) require(endpoint(c.managedUrl).scheme=="https") {appTextOr(R.string.core_mjwatch_requires_https, "MJWatch требует HTTPS")}
    return JSONObject().put("schemaVersion",2).put("connectionMode",c.connectionMode).put("managedUrl",c.managedUrl).put("serverId",if(includeAccount)c.serverId else "").put("userId",if(includeAccount)c.userId else "").put("demo",c.demo)
        .put("jackett",JSONObject().put("baseUrl",c.jackett).put("api",c.releaseApi).put("credentialRef","jackett-api-key").put("indexers",indexers))
        .put("releaseSearch",JSONObject().put("mode",c.releaseSearchMode.id))
        .put("torrServer",JSONObject().put("baseUrl",c.torrServer).put("credentialRef","torrserver-auth").put("saveToDatabase",false))
        .put("metadata",JSONObject().put("provider",c.metadataProvider).put("language","ru-RU").put("credentialRef","metadata-api-token"))
        .put("network",JSONObject().put("localHttpOptIn",c.localHttp).put("allowedLocalHttpOrigins",org.json.JSONArray(listOf(c.jackett,c.torrServer).filter {it.startsWith("http://")}.map {endpoint(it).origin()})))
        .put("appearance",JSONObject().put("theme",c.theme).put("motion","system")).toString(2)
}
fun decodeConfig(raw: String): Config {
    val j=JSONObject(raw);require(j.optInt("schemaVersion",1) in 1..2) {appTextOr(R.string.core_unknown_configuration_version, "Неизвестная версия конфигурации")}
    val jackett=j.optJSONObject("jackett");val server=j.optJSONObject("torrServer")
    val savedApi=jackett?.optString("api","auto") ?: j.optString("releaseApi","auto")
    val address=jackett?.optString("baseUrl") ?: j.optString("jackett")
    val retiredSource=savedApi=="jacred" || runCatching {endpoint(address).host in setOf("jac.red","www.jac.red")}.getOrDefault(false)
    val api=if(retiredSource||address.isBlank()) "prowlarr" else savedApi
    require(api in setOf("auto","torznab","prowlarr")) {appTextOr(R.string.core_unknown_search_api, "Неизвестный API поиска")}
    val search=j.optJSONObject("releaseSearch")
    val sources=jackett?.optJSONArray("indexers") ?: org.json.JSONArray();val paths=mutableMapOf<String,String>()
    for(i in 0 until if(retiredSource) 0 else sources.length()) {val source=sources.getJSONObject(i);if(source.optBoolean("enabled",true)) {
        val id=source.getString("id");val path=source.optString("torznabPath",defaultTorznabPath(api,id))
        require(Regex("[A-Za-z0-9_-]+").matches(id));validateTorznabPath(path);paths[id]=path
    }}
    // Read the early local flat schema too; all new exports follow the handoff's nested schema.
    return Config(schemaVersion=1,jackett=if(retiredSource) "" else address,
        indexers=if(retiredSource) "" else if(jackett!=null) paths.keys.joinToString(",") else j.optString("indexers"),
        torrServer=server?.optString("baseUrl") ?: j.optString("torrServer"),
        localHttp=j.optJSONObject("network")?.optBoolean("localHttpOptIn") ?: j.optBoolean("localHttp"),
        demo=j.optBoolean("demo"),theme=j.optJSONObject("appearance")?.optString("theme","system") ?: j.optString("theme","system"),
        metadataProvider=j.optJSONObject("metadata")?.optString("provider","none") ?: j.optString("metadataProvider","none"),torznabPaths=paths,releaseApi=api,connectionMode=j.optString("connectionMode","direct").also {require(it in setOf("direct","managed"))},managedUrl=j.optString("managedUrl"),serverId=j.optString("serverId"),userId=j.optString("userId"),
        releaseSearchMode=ReleaseSearchMode.entries.firstOrNull {it.id==search?.optString("mode")} ?: ReleaseSearchMode.Balanced)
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
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (ks.getKey("mjwatch", null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("mjwatch", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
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
    } ?: ""}.getOrElse {prefs.edit().remove(name).apply();""}
}
