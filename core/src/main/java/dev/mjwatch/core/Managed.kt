package dev.mjwatch.core

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.*
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.UUID
import javax.net.ssl.*
import java.security.KeyStore
import java.security.cert.CertificateFactory

@Entity(tableName="syncEntity",primaryKeys=["scope","kind","entityKey"])
data class SyncEntity(val scope:String,val kind:String,val entityKey:String,val json:String,val revision:Long,val deleted:Boolean=false,
 @ColumnInfo(defaultValue = "0") val favoriteCursor: Long = 0)
@Entity(tableName="snapshotEntity",primaryKeys=["scope","kind","entityKey"])
data class SnapshotEntity(@Embedded val value:SyncEntity)
@Entity(tableName="outbox")
data class OutboxEntry(@PrimaryKey val id:String,val scope:String,val kind:String,val entityKey:String,val json:String,val baseRevision:Long,val operation:String,val serverEpoch:String,val historyEpoch:Long,val playSession:String="",val sequence:Long=0,val created:Long=System.currentTimeMillis(),val conflict:String="")
@Entity(tableName="syncCursor")
data class SyncCursor(@PrimaryKey val scope:String,val serverEpoch:String,val historyEpoch:Long,val cursor:Long=0,
 @ColumnInfo(defaultValue = "0") val favoriteScan: Long = 0)
@Dao interface SyncDao {
 @Query("SELECT * FROM syncEntity WHERE scope=:scope AND deleted=0") fun entities(scope:String):Flow<List<SyncEntity>>
 // Pending favorites follow confirmed additions in the same order they will be sent.
 @Query("""SELECT s.* FROM syncEntity s LEFT JOIN (
     SELECT entityKey, MAX(rowid) AS queued FROM outbox
     WHERE scope=:scope AND kind='favorite' GROUP BY entityKey
   ) p ON s.kind='favorite' AND p.entityKey=s.entityKey
   WHERE s.scope=:scope AND s.deleted=0 AND s.kind IN ('favorite','opening','progress')
   ORDER BY p.queued, s.favoriteCursor, s.rowid""")
 fun libraryEntities(scope:String): Flow<List<SyncEntity>>
 @Query("""SELECT EXISTS(SELECT 1 FROM syncEntity WHERE scope=:scope AND kind='favorite'
   AND deleted=0 AND revision>0 AND favoriteCursor=0
   AND entityKey NOT IN (SELECT entityKey FROM outbox WHERE scope=:scope AND kind='favorite'))""")
 suspend fun needsFavoriteOrder(scope: String): Boolean
 @Query("""UPDATE syncEntity SET favoriteCursor=:position WHERE scope=:scope AND kind='favorite'
   AND entityKey=:key AND revision=:revision AND deleted=0 AND favoriteCursor=0""")
 suspend fun setFavoriteOrder(scope: String, key: String, revision: Long, position: Long)
 @Transaction suspend fun saveFavoriteOrder(cursor: SyncCursor, changes: List<SyncEntity>) {
  for (change in changes) {
   setFavoriteOrder(cursor.scope, change.entityKey, change.revision, change.favoriteCursor)
  }
  put(cursor)
 }
 @Query("SELECT * FROM syncEntity WHERE scope=:scope AND kind='rating'") fun ratings(scope:String):Flow<List<SyncEntity>>
 @Query("SELECT * FROM syncEntity WHERE scope=:scope AND kind='rating' AND entityKey=:id") fun rating(scope:String,id:String):Flow<SyncEntity?>
 @Query("SELECT * FROM syncEntity WHERE scope=:scope AND kind='progress' AND deleted=0") suspend fun activeProgress(scope:String):List<SyncEntity>
 @Query("SELECT * FROM syncEntity WHERE scope=:scope AND kind=:kind AND entityKey=:key") suspend fun entity(scope:String,kind:String,key:String):SyncEntity?
 @Query("SELECT * FROM outbox WHERE scope=:scope ORDER BY rowid") suspend fun pending(scope:String):List<OutboxEntry>
 @Query("SELECT * FROM outbox WHERE scope=:scope ORDER BY rowid") fun observePending(scope:String):Flow<List<OutboxEntry>>
 @Query("SELECT * FROM syncCursor WHERE scope=:scope") suspend fun cursor(scope:String):SyncCursor?
 @Upsert suspend fun put(v:SyncEntity)
 @Upsert suspend fun put(v:OutboxEntry)
 @Upsert suspend fun put(v:SyncCursor)
 @Query("DELETE FROM outbox WHERE id=:id") suspend fun acknowledge(id:String)
 @Query("DELETE FROM syncEntity WHERE scope=:scope") suspend fun clearEntities(scope:String)
 @Query("DELETE FROM syncCursor WHERE scope=:scope") suspend fun clearCursor(scope:String)
 @Query("DELETE FROM outbox WHERE scope=:scope") suspend fun clearOutbox(scope:String)
 @Query("DELETE FROM outbox WHERE scope=:scope AND kind IN ('opening','progress')") suspend fun clearHistoryOutbox(scope:String)
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun stageSnapshot(rows:List<SnapshotEntity>)
 @Query("SELECT * FROM snapshotEntity WHERE scope=:scope AND kind=:kind AND entityKey=:key")
 suspend fun snapshotEntity(scope:String,kind:String,key:String):SyncEntity?
 @Query("DELETE FROM snapshotEntity WHERE scope=:scope") suspend fun clearSnapshot(scope:String)
 @Query("""UPDATE snapshotEntity SET favoriteCursor=COALESCE((
   SELECT favoriteCursor FROM syncEntity s WHERE s.scope=:scope AND s.kind='favorite'
     AND s.entityKey=snapshotEntity.entityKey AND s.revision=snapshotEntity.revision
   ),0) WHERE scope=:scope AND kind='favorite' AND deleted=0 AND favoriteCursor=0""")
 suspend fun retainFavoriteOrder(scope: String)
 @Query("INSERT INTO syncEntity (scope,kind,entityKey,json,revision,deleted,favoriteCursor) SELECT scope,kind,entityKey,json,revision,deleted,favoriteCursor FROM snapshotEntity WHERE scope=:scope")
 suspend fun copySnapshot(scope:String)
 @Transaction suspend fun clearProfile(scope:String) {
  clearEntities(scope)
  clearSnapshot(scope)
  clearOutbox(scope)
  clearCursor(scope)
 }
 @Transaction suspend fun pull(scope:String,entities:List<SyncEntity>,cursor:SyncCursor) {
  val pending=pending(scope).associateBy {it.kind to it.entityKey}
  entities.forEach {e->if(e.kind to e.entityKey !in pending) put(e)}
  put(cursor)
 }
 @Transaction suspend fun applySnapshot(cursor:SyncCursor) {
  val scope=cursor.scope
  for ((key,events) in pending(scope).groupBy {it.kind to it.entityKey}) {
   val newest=events.last()
   val remote=snapshotEntity(scope,key.first,key.second)
   when {
    // Changes made before the first snapshot belong to this account, but have no known revision.
    newest.serverEpoch.isEmpty() -> {
     events.forEach {acknowledge(it.id)}
     if(newest.operation=="delete"&&(remote==null||remote.deleted)) continue
     if(remote?.let {remoteMutationIsNewer(it,newest)}==true) continue
     put(newest.copy(baseRevision=remote?.revision ?: 0,serverEpoch=cursor.serverEpoch,historyEpoch=cursor.historyEpoch,
      conflict=if(remote?.deleted==true&&newest.operation!="restore") resyncConflict(remote) else ""))
    }
    newest.serverEpoch!=cursor.serverEpoch||newest.historyEpoch!=cursor.historyEpoch -> {
     if(newest.serverEpoch==cursor.serverEpoch&&newest.kind !in setOf("opening","progress")) {
      events.forEach {put(it.copy(historyEpoch=cursor.historyEpoch))}
     } else {
      events.dropLast(1).forEach {acknowledge(it.id)}
      put(newest.copy(conflict=resyncConflict(remote)))
     }
    }
   }
  }
  val retained=pending(scope).associateBy {it.kind to it.entityKey}.values.map {p->
   entity(scope,p.kind,p.entityKey) ?: SyncEntity(scope,p.kind,p.entityKey,p.json,p.baseRevision,p.operation=="delete")
  }
  if (this.cursor(scope)?.serverEpoch == cursor.serverEpoch) retainFavoriteOrder(scope)
  clearEntities(scope)
  copySnapshot(scope)
  retained.forEach {put(it)}
  put(cursor)
  clearSnapshot(scope)
 }
 @Transaction suspend fun stage(events:List<OutboxEntry>,entities:List<SyncEntity>) {
  events.forEach {put(it)}
  entities.forEach {put(it)}
 }
 @Transaction suspend fun resumeProgress(scope:String,releaseId:String,key:String):Progress? {
  // The opening may still be deleted if playback starts before the library has reopened it.
  return if(entity(scope,"opening",releaseId)?.deleted==true) null
  else entity(scope,"progress",key)?.takeUnless {it.deleted}?.progress()
 }

 @Transaction suspend fun acknowledged(event:OutboxEntry,server:SyncEntity) {
  acknowledge(event.id)
  val newest=pending(server.scope).lastOrNull {it.kind==server.kind && it.entityKey==server.entityKey}
  put(if(newest==null) server else server.copy(json=newest.json,deleted=newest.operation=="delete"))
 }

 @Transaction suspend fun resolveConflict(events:List<OutboxEntry>,body:String):OutboxEntry? {
  val latest=events.last()
  val server=latest.timestampedConflictServer(body)
  events.dropLast(1).forEach {acknowledge(it.id)}
  if(server==null) {
   put(latest.copy(conflict=body))
   return null
  }
  acknowledge(latest.id)
  if(remoteMutationIsNewer(server,latest)) {
   put(server)
   return null
  }
  val retry=latest.copy(id=UUID.randomUUID().toString(),baseRevision=server.revision,conflict="")
  put(retry)
  put(server.copy(json=latest.json))
  return retry
 }

 @Transaction suspend fun resolveSnapshot(request:OutboxEntry,cursor:SyncCursor,useLocal:Boolean) {
  val related=pending(cursor.scope).filter {it.kind==request.kind&&it.entityKey==request.entityKey}
  if(request.scope!=cursor.scope||related.none {it.id==request.id}) return
  val latest=related.last()
  val remote=snapshotEntity(cursor.scope,latest.kind,latest.entityKey)
  related.forEach {acknowledge(it.id)}
  val restore=useLocal&&(latest.operation!="delete"||remote?.deleted==false)
  if(restore) {
   val operation=if(remote?.deleted==true) "restore" else latest.operation
   val revision=remote?.revision ?: 0
   put(latest.copy(id=UUID.randomUUID().toString(),baseRevision=revision,serverEpoch=cursor.serverEpoch,
    historyEpoch=cursor.historyEpoch,operation=operation,conflict=""))
   put(SyncEntity(cursor.scope,latest.kind,latest.entityKey,latest.json,revision,latest.operation=="delete"))
  }
  applySnapshot(cursor)
  if(!restore&&remote==null) put(SyncEntity(cursor.scope,latest.kind,latest.entityKey,"{}",0,true))
 }
}

private fun resyncConflict(server:SyncEntity?)=JSONObject().put("code","resync_required").apply {
 if(server!=null) put("entity",JSONObject().put("value",JSONObject(server.json)))
}.toString()

private fun remoteMutationIsNewer(server:SyncEntity,local:OutboxEntry):Boolean {
 val field=mutationTimestampField(local.kind)
 if(field.isEmpty()||server.deleted||local.operation!="put") return false
 val localTime=JSONObject(local.json).optLong(field)
 return localTime>0&&JSONObject(server.json).optLong(field)>localTime
}

private fun mutationTimestampField(kind:String)=when(kind) {
 "opening" -> "openedAt"
 "progress" -> "updatedAt"
 "rating" -> "ratedAt"
 else -> ""
}

private fun OutboxEntry.timestampedConflictServer(body:String):SyncEntity? = runCatching {
 val timestamp=mutationTimestampField(kind)
 if(timestamp.isEmpty()||operation!="put"||JSONObject(json).optLong(timestamp)<=0) return null
 val conflict=JSONObject(body)
 if(conflict.optString("code")!="conflict") return null
 val server=conflict.getJSONObject("entity").syncEntity(scope)
 server.takeIf {
  it.kind==kind&&it.entityKey==entityKey&&!it.deleted&&it.revision>0&&JSONObject(it.json).optLong(timestamp)>0
 }
}.getOrNull()

private fun JSONObject.syncEntity(scope:String)=SyncEntity(scope,getString("kind"),getString("entityKey"),
 getJSONObject("value").toString(),getLong("revision"),optBoolean("deleted"),
 favoriteCursor = if (getString("kind") == "favorite") optLong("cursor") else 0)

/** Private CA trust is scoped to the selected MJWatch origin. */
fun managedClient(c:Config,secrets:SecretStore,caOverride:String?=null):OkHttpClient {
 require(!c.demo&&endpoint(c.managedUrl).scheme=="https") {appTextOr(R.string.core_mjwatch_requires_https, "MJWatch требует HTTPS")}
 val origin=endpoint(c.managedUrl).origin()
 val builder=guardedClient(c).newBuilder()
 val ca=caOverride ?: secrets.get("ca:$origin")
 if(ca.isNotBlank()) {
  val cert=CertificateFactory.getInstance("X.509").generateCertificate(ca.byteInputStream())
  val store=KeyStore.getInstance(KeyStore.getDefaultType()).apply {load(null);setCertificateEntry("mjwatch",cert)}
  val factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {init(store)}
  val manager=factory.trustManagers.filterIsInstance<X509TrustManager>().single()
  val ssl=SSLContext.getInstance("TLS").apply {init(null,arrayOf(manager),null)}
  builder.sslSocketFactory(ssl.socketFactory,manager)
 }
 return builder.addInterceptor { chain ->
  val request = chain.request()
  if (c.scope.isBlank() || request.header("Authorization") != null || request.url.origin() != origin) {
   return@addInterceptor chain.proceed(request)
  }
  val token = secrets.get("access:$origin:${c.scope}")
  chain.proceed(if (token.isBlank()) request else request.newBuilder().header("Authorization", "Bearer $token").build())
 }.build()
}

internal const val MANAGED_IMAGE_PREFIX = "/api/v1/metadata/images/"
private val managedImagePath = Regex("${MANAGED_IMAGE_PREFIX}(?:w92|w154|w185|w342|w500|w780|w1280|original)/[A-Za-z0-9_-]{1,128}\\.(?:jpg|png|webp)$")
internal fun managedArtworkPath(url:HttpUrl):String? =
    if(url.isHttps&&url.encodedQuery==null)managedImagePath.find(url.encodedPath)?.value else null

fun playbackBackgrounds(backdrop: String?, seasonPoster: String?, poster: String?, width: Int, height: Int): List<String> {
    val images = mutableListOf<String>()
    fun addImage(source: String?, landscape: Boolean) {
        if (source.isNullOrBlank()) return
        val url = source.toHttpUrlOrNull()
        if (url != null && managedArtworkPath(url) != null) {
            val sizeIndex = url.pathSize - 2
            val imageWidth = url.pathSegments[sizeIndex].removePrefix("w").toIntOrNull()
            // Crop must cover both axes. Catalogue backdrops are 16:9 and posters are 2:3.
            if (imageWidth != null) {
                val imageHeight = if (landscape) imageWidth * 9 / 16 else imageWidth * 3 / 2
                if (width > imageWidth || height > imageHeight) {
                    images += url.newBuilder().setPathSegment(sizeIndex, "original").build().toString()
                }
            }
        }
        images += source
    }
    addImage(backdrop, landscape = true)
    addImage(seasonPoster, landscape = false)
    addImage(poster, landscape = false)
    return images.distinct()
}

fun managedImageClient(config: Config, secrets: SecretStore): OkHttpClient {
    if (!config.historyEnabled) return guardedClient(Config())
    val base = endpoint(config.managedUrl)
    val builder = managedClient(config, secrets).newBuilder()
    // Cached artwork stores absolute URLs. Rebase recognized image paths before the origin check.
    builder.interceptors().add(0, Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        val path = if (request.method == "GET" && url.origin() != base.origin()) {
            managedArtworkPath(url)
        } else null
        if (path == null) chain.proceed(request)
        else chain.proceed(request.newBuilder().url(base.child(path)).removeHeader("Authorization").build())
    })
    return builder.build()
}

class ManagedSessionExpired(val scope:String,val url:String,cause:HttpFailure) :
 IOException(appTextOr(R.string.core_your_session_has_expired_sign_in_again, "Сессия закончилась. Войдите заново."),cause)

internal fun HttpFailure.isLoginRequired():Boolean =
 status==401 && runCatching {JSONObject(responseBody.orEmpty()).optString("code")}.getOrNull()=="login_required"

class ManagedApi(val config:Config,val secrets:SecretStore,caOverride:String?=null) {
 companion object {
  private val refreshMutex = Mutex()
  // Login and sign-out must not wait for a pending refresh response.
  private val sessionWrites = Any()
 }
 val client by lazy { managedClient(config,secrets,caOverride) }
 private val longRequestClient by lazy {
  client.newBuilder().readTimeout(35, java.util.concurrent.TimeUnit.SECONDS)
   .callTimeout(38, java.util.concurrent.TimeUnit.SECONDS).build()
 }
 val base=endpoint(config.managedUrl)
 fun playbackClient(): OkHttpClient {
  val streamPrefix = base.child("api/v1/playback/").encodedPath
  return client.newBuilder().authenticator { _, response ->
   val request = response.request
   val url = request.url
   val previous = request.header("Authorization").orEmpty().substringAfter("Bearer ", "")
   if (url.origin() != base.origin() || !url.encodedPath.startsWith(streamPrefix) ||
       !url.encodedPath.endsWith("/stream") || response.priorResponse?.code == 401 || previous.isBlank()) {
    return@authenticator null
   }
   try {
    runBlocking { refreshIfCurrent(previous) }
   } catch (_: IOException) {
    return@authenticator null
   } catch (e: InterruptedException) {
    throw InterruptedIOException().apply { initCause(e) }
   }
   val token = access()
   if (token.isBlank() || token == previous) null
   else request.newBuilder().header("Authorization", "Bearer $token").build()
  }.build()
 }
 suspend fun request(path:String,method:String="GET",body:JSONObject?=null,revision:String?=null,headers:Map<String,String> = emptyMap()):JSONObject {
  require(!path.startsWith('/')&&!path.contains(".."))
  val url=base.newBuilder().addPathSegments("api/v1/"+path.substringBefore('?')).apply {path.substringAfter('?',"").takeIf {it.isNotEmpty()}?.let {encodedQuery(it)}}.build()
  val builder=Request.Builder().url(url);if(revision!=null) builder.header("If-Match",revision);headers.forEach {builder.header(it.key,it.value)}
  builder.method(method,if(method in setOf("GET","HEAD")) null else (body ?: JSONObject()).toString().toRequestBody("application/json".toMediaType()))
  val requestClient=if((method=="GET"&&path.substringBefore('?')=="search/releases") || path.startsWith("admin/host/prowlarr/tracker")) longRequestClient else client
  return try {JSONObject(String(requestClient.bytes(builder.build(),4L*1024*1024))).also {response->if(path=="me"){require(response.optInt("apiVersion",1)==1&&response.optInt("minClientApiVersion",1)<=1){appTextOr(R.string.core_update_the_app_to_use_this_server, "Обновите приложение для этой версии сервера")};if(config.scope.isNotBlank())require(response.getString("serverId")==config.serverId&&response.getString("userId")==config.userId){appTextOr(R.string.core_the_account_has_changed_sign_in_again, "Аккаунт изменился. Выполните вход заново.")}}}} catch(e:HttpFailure) {
   throw serverMove(config,e) ?: e
  }
 }
 suspend fun followMove(move:ServerMove,settings:Settings):Boolean {
  val next=config.copy(managedUrl=move.baseUrl)
  val probe=ManagedApi(next.copy(userId=""),secrets,move.ca)
  move.verify(probe.request("server/identity"))
  return refreshMutex.withLock {
   settings.moveServer(config,move.baseUrl) {
    val oldKey="${base.origin()}:${config.scope}"
    val newKey="${probe.base.origin()}:${config.scope}"
    secrets.putAll(mapOf(
     "ca:${probe.base.origin()}" to move.ca,
     "refresh:$newKey" to secrets.get("refresh:$oldKey"),
     "access:$newKey" to secrets.get("access:$oldKey"),
     "expires:$newKey" to secrets.get("expires:$oldKey"),
     downloadSourceKey(probe.base,config.scope) to secrets.get(downloadSourceKey(base,config.scope)).ifBlank {base.toString()},
     "ssh:${config.scope}" to "",
     "sshPassword:${config.scope}" to "",
     "serverUpdate:${config.scope}" to "",
    ),removePrefix="maintenance:${config.scope}:")
   }
  }
 }
 suspend fun downloadBackup(id:String,password:String,expectedSize:Long,out:OutputStream)=coroutineScope {
  require(id.matches(Regex("[A-Za-z0-9_-]+\\.mjwb")))
  if(expectedSize !in 1L..(2L*1024*1024*1024)) throw IOException(appTextOr(R.string.core_invalid_backup_size, "Недопустимый размер резервной копии"))
  authorized("me")
  val request=Request.Builder().url(base.child("api/v1/admin/backups/$id/download"))
   .header("Accept-Encoding","identity")
   .post(JSONObject().put("password",password).toString().toRequestBody("application/json".toMediaType())).build()
  val call=client.newBuilder().callTimeout(0,java.util.concurrent.TimeUnit.SECONDS).build().newCall(request)
  val cancelCall=launch(start=CoroutineStart.UNDISPATCHED) {
   try {awaitCancellation()} finally {call.cancel()}
  }
  try {
   call.execute().use {response->
    if(!response.isSuccessful) throw response.toHttpFailure()
    val body=response.body ?: throw IOException(appTextOr(R.string.core_empty_archive, "Пустой архив"))
    if(body.contentLength()>=0&&body.contentLength()!=expectedSize) throw IOException(appTextOr(R.string.core_the_backup_size_changed_refresh_the_list, "Размер резервной копии изменился. Обновите список"))
    body.byteStream().use {copyBackup(it,out,expectedSize)}
   }
  } finally {cancelCall.cancel()}
 }
 private val sessionKey = "${base.origin()}:${config.scope}"
 private fun access() = secrets.get("access:$sessionKey")
 private fun expiring() = secrets.get("expires:$sessionKey").toLongOrNull()
  ?.let { System.currentTimeMillis() + 60_000 >= it } == true

 private suspend fun refreshIfCurrent(previous: String, onlyIfExpiring: Boolean = false) = refreshMutex.withLock {
  val refreshToken = synchronized(sessionWrites) {
   if (access() != previous || (onlyIfExpiring && !expiring())) return@withLock
   secrets.get("refresh:$sessionKey")
  }
  val result=try {
   request("auth/refresh","POST",JSONObject().put("refreshToken", refreshToken))
  } catch(e:HttpFailure) {
   if(e.isLoginRequired()) {
    if(access()!=previous) return@withLock
    throw ManagedSessionExpired(config.scope,config.managedUrl,e)
   }
   throw e
  }
  synchronized(sessionWrites) {
   if (access() == previous && secrets.get("refresh:$sessionKey") == refreshToken) persistTokens(result)
  }
 }
 suspend fun refresh() = refreshIfCurrent(access())
 fun clearSession() = synchronized(sessionWrites) {
  secrets.putAll(mapOf("refresh:$sessionKey" to "", "access:$sessionKey" to "", "expires:$sessionKey" to ""))
 }
 fun saveTokens(result: JSONObject) = synchronized(sessionWrites) { persistTokens(result) }
 private fun persistTokens(result:JSONObject) {
  val refresh=result.opt("refreshToken") as? String
  val access=result.opt("accessToken") as? String
  if(refresh.isNullOrBlank()||access.isNullOrBlank()) throw IOException(appTextOr(R.string.core_the_server_returned_incomplete_session_data, "Сервер вернул неполные данные сессии"))
  val key = sessionKey
  val expires=System.currentTimeMillis()+result.optLong("expiresIn",900)*1000
  secrets.putAll(mapOf("refresh:$key" to refresh,"access:$key" to access,"expires:$key" to expires.toString()))
 }
 /** Preserve rotated credentials when handing a verified bootstrap session to the account scope. */
 fun sessionTokens():JSONObject = synchronized(sessionWrites) {
  val key = sessionKey
  val remaining=((secrets.get("expires:$key").toLongOrNull() ?: 0)-System.currentTimeMillis())/1000
  JSONObject().put("accessToken",access()).put("refreshToken",secrets.get("refresh:$key")).put("expiresIn",remaining.coerceAtLeast(0))
 }
 suspend fun authorized(path:String,method:String="GET",body:JSONObject?=null,revision:String?=null):JSONObject =
  withAuthorization {token->request(path,method,body,revision,headers=mapOf("Authorization" to "Bearer $token"))}

 internal suspend fun progressiveReleaseSearch(path: String, publish: suspend (JSONObject) -> Unit): JSONObject =
  withAuthorization { token -> coroutineScope {
   val url = base.child("api/v1/search/releases").newBuilder().encodedQuery(path.substringAfter('?')).build()
   val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
    .header("Accept", "text/event-stream, application/json").build()
   val call = longRequestClient.newCall(request)
   val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
   try {
    withContext(Dispatchers.IO) {
     call.execute().use { response ->
      if (!response.isSuccessful) {
       val failure = response.toHttpFailure()
       throw serverMove(config, failure) ?: failure
      }
      val body = response.body ?: throw IOException("Empty search response")
      val source = body.source()
      val limit = 4L * 1024 * 1024
      if (body.contentType()?.subtype != "event-stream") {
       if (source.request(limit + 1)) throw IOException("Search response is too large")
       return@withContext JSONObject(source.readUtf8())
      }
      var complete: JSONObject? = null
      while (complete == null && !source.exhausted()) {
       currentCoroutineContext().ensureActive()
       val line = source.readUtf8LineStrict(limit)
       if (!line.startsWith("data: ")) continue
       val frame = JSONObject(line.removePrefix("data: "))
       if (frame.optBoolean("partial")) publish(frame) else complete = frame
      }
      complete ?: throw IOException("Incomplete search response")
     }
    }
   } finally {
    cancelCall.cancel()
   }
  } }

 internal suspend fun poster(path:String):ByteArray {
  val image=MANAGED_IMAGE_PREFIX+path
  require(managedImagePath.matches(image))
  return withAuthorization {token->
   client.bytes(Request.Builder().url(base.child(image)).header("Authorization","Bearer $token").build(),2L*1024*1024)
  }
 }

 internal suspend fun prowlarrTorrent(token:String):ByteArray {
  require(token.length<=8192&&token.matches(Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))) {appTextOr(R.string.core_invalid_release_link, "Некорректная ссылка на раздачу")}
  val url=base.child("api/v1/search/prowlarr-download").newBuilder().addQueryParameter("token",token).build()
  return withAuthorization {access->
   client.bytes(Request.Builder().url(url).header("Authorization","Bearer $access").build())
  }
 }

 private suspend fun <T> withAuthorization(send:suspend (String)->T):T {
  if (expiring()) refreshIfCurrent(access(), onlyIfExpiring = true)
  val previous=access()
  return try {send(previous)} catch(e:HttpFailure) {if(e.status!=401)throw e;refreshIfCurrent(previous);send(access())}
 }

}
internal suspend fun copyBackup(input:InputStream,out:OutputStream,expectedSize:Long) {
 val buffer=ByteArray(32768)
 var remaining=expectedSize
 while(true) {
  currentCoroutineContext().ensureActive()
  val count=input.read(buffer)
  if(count<0) break
  if(count>remaining) throw IOException(appTextOr(R.string.core_the_backup_size_does_not_match_the, "Размер резервной копии не совпадает с ожидаемым"))
  out.write(buffer,0,count)
  remaining-=count
 }
 if(remaining!=0L) throw IOException(appTextOr(R.string.core_the_backup_download_is_incomplete, "Резервная копия скачана не полностью"))
}
class ManagedGateway(private val api:ManagedApi,private val releases:ManagedReleases):StreamGateway {
 override suspend fun check():String {api.authorized("me");return appTextOr(R.string.core_mjwatch_connection_verified, "MJWatch: подключение проверено")}
 private fun parse(j:JSONObject):TorrentHandle {val torrent=j.getJSONObject("torrent");val files=torrent.optJSONArray("file_stats") ?: JSONArray();return TorrentHandle(j.getString("id"),(0 until files.length()).map {val f=files.getJSONObject(it);TorrentFile(f.getInt("id"),f.getString("path"),f.optLong("length"))},j.getString("hash"))}
 override suspend fun add(release:Release):TorrentHandle {val input=release.magnet?.let {validateMagnet(it);TorrentInput.Magnet(it)} ?: releases.resolve(release);val json=when(input){is TorrentInput.Magnet->JSONObject().put("magnet",input.link);is TorrentInput.File->JSONObject().put("torrent",android.util.Base64.encodeToString(input.bytes,android.util.Base64.NO_WRAP))};val bytes=when(input){is TorrentInput.Magnet->input.link.toByteArray();is TorrentInput.File->input.bytes};val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};val key="playbackRequest:${api.config.scope}:${release.id}:$digest";val id=api.secrets.get(key).ifBlank {java.util.UUID.randomUUID().toString().also {api.secrets.put(key,it)}};json.put("requestId",id);val response=try {api.authorized("playback","POST",json)}catch(e:HttpFailure){if(e.status!=404)throw e;val next=UUID.randomUUID().toString();api.secrets.put(key,next);api.authorized("playback","POST",json.put("requestId",next))};return parse(response).also {api.secrets.put("playbackHandle:${api.config.scope}:${it.hash}",key)}}
 override suspend fun status(hash:String):TorrentHandle=try {parse(api.authorized("playback/$hash"))}catch(e:HttpFailure){if(e.status==404){val release=api.secrets.get("playbackHandle:${api.config.scope}:$hash");if(release.startsWith("playbackRequest:${api.config.scope}:"))api.secrets.put(release,"")};throw e}
 override fun stream(handle:TorrentHandle,file:TorrentFile)=StreamRequest(api.base.child("api/v1/playback/${handle.hash}/stream").newBuilder().addQueryParameter("file",file.serverFileId.toString()).build().toString())
}
class ManagedMetadata(private val api:ManagedApi):MetadataAdapter {
 private fun parse(j: JSONObject): List<Metadata> = parseItems(j.optJSONArray("results") ?: JSONArray())
 private fun parseItems(a:JSONArray):List<Metadata> {return (0 until a.length()).mapNotNull {index->val v=a.getJSONObject(index);val kind=v.optString("media_type");if(kind !in setOf("movie","tv")) null else {
  fun image(path: String) = path.takeIf { it.startsWith("/api/v1/metadata/images/") }
      ?.let { api.base.child(it.removePrefix("/")).toString() }
  val genres=v.optJSONArray("genre_ids") ?: JSONArray()
  val details = v.optJSONArray("genres")
  val animation = (0 until genres.length()).any { genres.optInt(it) == 16 } ||
      (details != null && (0 until details.length()).any { details.optJSONObject(it)?.optInt("id") == 16 })
  Metadata("tmdb:$kind:${v.getInt("id")}",v.optString(if(kind=="movie") "title" else "name"),
      image(v.optString("poster_path")),v.optString("overview"),kind,
      v.optString(if(kind=="movie") "release_date" else "first_air_date").take(4).toIntOrNull(),
      image(v.optString("backdrop_path")),animation,v.optString("original_language"),v.primaryGenre(),
      v.runtimeMinutes(),tmdbLogo(v, ::image),
      v.optString(if(kind=="movie") "original_title" else "original_name").takeIf {it.isNotBlank()},
      v.tmdbRating(),v.seasonPosters(::image))
 }}}
 override suspend fun cast(id: String): List<CastMember> =
  parseCast(api.authorized("metadata/${titleCreditsPath(id)}")) { path ->
   val prefix = "/api/v1/metadata/images/w500"
   path.takeIf { it.startsWith("$prefix/") && tmdbProfilePath.matches(it.removePrefix(prefix)) }
    ?.let { api.base.child(it).toString() }
  }
 override suspend fun actorFilmography(personId: Long): List<Metadata> =
  parseItems(filmographyResults(api.authorized("metadata/${personCreditsPath(personId)}")))
 override suspend fun search(query:String)=parse(api.authorized("metadata/search?query="+java.net.URLEncoder.encode(query,"UTF-8")))
 override suspend fun home()=parse(api.authorized("metadata/home"))
 override suspend fun browse(section:CatalogSection):List<Metadata> {
  val response=api.authorized("metadata/home?category=${section.key}")
  check(section==CatalogSection.FOR_YOU||response.optString("category")==section.key){appTextOr(R.string.core_update_mjwatch_server_under_server_management_to, "Для разделов каталога обновите сервер MJWatch в разделе «Управление сервером».")}
  return parse(response)
 }
 override suspend fun details(id:String)=details(id,withArtwork=false)
 override suspend fun artworkDetails(id:String)=details(id,withArtwork=true)
 private suspend fun details(id:String,withArtwork:Boolean):Metadata? {
  require(id.matches(Regex("tmdb:(movie|tv):[0-9]+")))
  val (_,kind,number)=id.split(':')
  val path="metadata/$kind/$number"
  val item=if(!withArtwork) api.authorized(path) else try {
   api.authorized("$path?artwork=logos")
  } catch(e:HttpFailure) {
   if(e.status!=400&&e.status!=404) throw e
   api.authorized(path)
  }
  item.put("media_type",kind)
  return parse(JSONObject().put("results",JSONArray().put(item))).singleOrNull()
 }
}
class SyncEngine internal constructor(
 private val scope:String,private val dao:SyncDao,
 private val request:suspend (String,String,JSONObject?)->JSONObject,
) {
 constructor(api:ManagedApi,dao:SyncDao):this(api.config.scope,dao,{path,method,body->api.authorized(path,method,body)})
 companion object {
  val mutex=Mutex()
  private val networkMutex=Mutex()
  private val lastPush=mutableMapOf<String,Long>()
 }
 private suspend fun authorized(path:String,method:String="GET",body:JSONObject?=null)=request(path,method,body)
 suspend fun enqueue(kind:String,key:String,json:JSONObject,operation:String="put",playSession:String="",sequence:Long=0)=mutex.withLock {
  val old=dao.entity(scope,kind,key)
  val row=SyncEntity(scope,kind,key,json.toString(),old?.revision ?: 0)
  // Older clients deleted the opening alone. Remove any remaining positions before reopening it.
  val orphaned=if(kind=="opening"&&operation=="put"&&old?.deleted==true) progressFor(setOf(key)) else emptyList()
  stage(orphaned.map {it.copy(deleted=true)}+row.copy(deleted=operation=="delete"),operation,playSession,sequence)
 }

 suspend fun recordPlayback(opening:LibraryEntry,progress:Progress,playSession:String,sequence:Long)=mutex.withLock {
  val rows=buildList {
   if(opening.id.isNotBlank()&&dao.entity(scope,"opening",opening.id)==null) {
    add(SyncEntity(scope,"opening",opening.id,opening.syncJson().toString(),0))
   }
   add(SyncEntity(scope,"progress",progress.key,progress.syncJson().toString(),0))
  }
  stage(rows,"put",playSession,sequence)
 }

 internal suspend fun importRatings(ratings:List<TitleRating>):Boolean=mutex.withLock {
  val rows=ratings.mapNotNull {rating->
   val id=rating.title.id
   if(dao.entity(scope,"rating",id)!=null) null else SyncEntity(scope,"rating",id,rating.json().toString(),0)
  }
  if(rows.isNotEmpty()) stage(rows,"put")
  rows.isNotEmpty()
 }

 suspend fun removeHistory(releaseIds:Set<String>):List<SyncEntity> = mutex.withLock {
  val openings=releaseIds.mapNotNull {dao.entity(scope,"opening",it)?.takeUnless {row->row.deleted}}
  val removed=openings+progressFor(releaseIds)
  stage(removed.map {it.copy(deleted=true)},"delete")
  removed
 }

 suspend fun restoreHistory(removed:List<SyncEntity>)=mutex.withLock {
  val restore=removed.filter {it.scope==scope&&dao.entity(scope,it.kind,it.entityKey)?.deleted==true}
  stage(restore,"restore")
 }

 private suspend fun progressFor(releaseIds:Set<String>)=dao.activeProgress(scope).filter {
  runCatching {it.progress().releaseId in releaseIds}.getOrDefault(false)
 }

 private suspend fun stage(rows:List<SyncEntity>,operation:String,playSession:String="",sequence:Long=0) {
  require(scope.isNotBlank())
  val cursor=dao.cursor(scope) ?: SyncCursor(scope,"",0)
  val pending=dao.pending(scope).associateBy {it.kind to it.entityKey}
  val local=rows.map {row->
   val old=dao.entity(scope,row.kind,row.entityKey)
   row.copy(revision=old?.revision ?: 0, json=if(row.deleted) "{}" else row.json) to old
  }
  val events=local.map {(row,old)->
   val base=pending[row.kind to row.entityKey]?.baseRevision?.plus(1) ?: row.revision
   val effectiveOperation=when {
    row.deleted -> "delete"
    operation=="put"&&old?.deleted==true -> "restore"
    else -> operation
   }
   OutboxEntry(UUID.randomUUID().toString(),scope,row.kind,row.entityKey,row.json,base,effectiveOperation,cursor.serverEpoch,cursor.historyEpoch,playSession,sequence)
  }
  dao.stage(events,local.map {it.first})
 }
 suspend fun sync(knownMe:JSONObject?=null)=networkMutex.withLock {
  require(scope.isNotBlank())
  val cursor=dao.cursor(scope)
  val me=knownMe ?: if(cursor!=null) authorized("me") else null
  if(cursor==null) snapshot()
  else {
   checkNotNull(me)
   if(cursor.serverEpoch!=me.getString("serverEpoch")||cursor.historyEpoch!=me.getLong("historyEpoch")) snapshot(fresh=true)
  }
  val canPush=android.os.SystemClock.elapsedRealtime()-(lastPush[scope] ?: -15000)>=15000
  val conflicted=mutableSetOf<Pair<String,String>>()
  for(p in if(canPush)dao.pending(scope) else emptyList()) {
   if(p.kind=="rating"&&me?.optBoolean("titleRatings")!=true) continue
   val key=p.kind to p.entityKey
   if(key in conflicted) continue
   if(p.conflict.isNotBlank()&&p.timestampedConflictServer(p.conflict)==null) continue
   val rejection=pushRejection(p) ?: continue
   if(rejection.requiresSnapshot()) {
    snapshot(fresh=true)
    return@withLock
   }
   conflicted.add(key)
   val retry=resolveRejection(p,rejection)
   if(retry!=null) {
    val next=pushRejection(retry) ?: continue
    if(next.requiresSnapshot()) {
     snapshot(fresh=true)
     return@withLock
    }
    resolveRejection(retry,next)
   }
  }
  var current=dao.cursor(scope)!!
  do {
   val result=try {
    authorized("sync?cursor=${current.cursor}&serverEpoch=${current.serverEpoch}")
   } catch(e:HttpFailure) {
    if(e.status!=409||e.responseCode()!="resync_required") throw e
    snapshot(fresh=true)
    return@withLock
   }
   val next=result.syncCursor().copy(favoriteScan=current.favoriteScan)
   if(current.serverEpoch!=next.serverEpoch||current.historyEpoch!=next.historyEpoch||next.cursor<current.cursor) {
    snapshot(fresh=true)
    return@withLock
   }
   // A final empty page may repeat the cursor. A continuation must advance it.
   check(!result.optBoolean("more") || next.cursor > current.cursor) {
    appTextOr(R.string.core_invalid_history_page, "Некорректная страница истории")
   }
   current=next
   val rows=parse(result)
   mutex.withLock {dao.pull(scope,rows,current)}
  } while(result.optBoolean("more"))
  recoverFavoriteOrder(current)
 }

 // Snapshots and pre-0.13.35 caches lack per-favorite cursors. Read a bounded
 // portion of the change log without replaying values or moving the live cursor.
 private suspend fun recoverFavoriteOrder(current: SyncCursor) {
  var scan = current.favoriteScan
  repeat(4) {
   if (scan >= current.cursor || !dao.needsFavoriteOrder(scope)) return
   val page = try {
    authorized("sync?cursor=$scan&serverEpoch=${current.serverEpoch}")
   } catch (error: IOException) {
    currentCoroutineContext().ensureActive()
    if (error is ManagedSessionExpired || error is ServerMove) throw error
    return // The live sync succeeded. Resume at the last saved page on the next sync.
   }
   val next = page.syncCursor()
   if (next.serverEpoch != current.serverEpoch || next.historyEpoch != current.historyEpoch || next.cursor <= scan) return
   scan = minOf(next.cursor, current.cursor)
   val entities = page.getJSONArray("entities")
   val favorites = (0 until entities.length()).mapNotNull { index ->
    val row = entities.getJSONObject(index)
    if (row.optString("kind") == "favorite" && !row.optBoolean("deleted") && row.optLong("cursor") in 1..scan)
     row.syncEntity(scope) else null
   }
   mutex.withLock { dao.saveFavoriteOrder(current.copy(favoriteScan = scan), favorites) }
  }
 }
 private suspend fun pushRejection(event:OutboxEntry):HttpFailure? = try {
  push(event)
  null
 } catch(e:HttpFailure) {
  if(e.status!=409&&e.responseCode() !in setOf("invalid_mutation","invalid_entity","entity_missing")) throw e
  e
 }
 private suspend fun resolveRejection(event:OutboxEntry,rejection:HttpFailure)=mutex.withLock {
  val related=dao.pending(scope).filter {it.kind==event.kind&&it.entityKey==event.entityKey}
  dao.resolveConflict(related,rejection.responseBody ?: "{}")
 }
 private suspend fun push(p:OutboxEntry) {
  val json=JSONObject().put("mutationId",p.id).put("kind",p.kind).put("entityKey",p.entityKey).put("baseRevision",p.baseRevision).put("operation",p.operation).put("value",JSONObject(p.json)).put("serverEpoch",p.serverEpoch).put("historyEpoch",p.historyEpoch).put("playSession",p.playSession).put("sequence",p.sequence)
  val result=authorized("mutations","POST",json)
  val entity=result.getJSONObject("entity").syncEntity(scope)
  mutex.withLock {dao.acknowledged(p,entity)}
  lastPush[scope]=android.os.SystemClock.elapsedRealtime()
 }
 private fun parse(j:JSONObject):List<SyncEntity> {val a=j.getJSONArray("entities");return (0 until a.length()).map {a.getJSONObject(it).syncEntity(scope)}}
 suspend fun connect()=sync()
 suspend fun clearCache()=networkMutex.withLock {mutex.withLock {dao.clearProfile(scope)}}
 suspend fun clearHistory():JSONObject=networkMutex.withLock {
  val result=authorized("history","DELETE")
  mutex.withLock {dao.clearHistoryOutbox(scope)}
  snapshot()
  result
 }
 private fun JSONObject.syncCursor()=SyncCursor(scope,getString("serverEpoch"),getLong("historyEpoch"),getLong("cursor"))
 private suspend fun withSnapshot(fresh:Boolean,apply:suspend (SyncCursor)->Unit) {
  dao.clearSnapshot(scope)
  try {
   var page=authorized(if(fresh)"snapshot?fresh=1" else "snapshot")
   val cursor=page.syncCursor()
   val id=page.optString("snapshotId")
   var offset=0
   while(true) {
    check(page.syncCursor()==cursor&&page.optString("snapshotId")==id) {appTextOr(R.string.core_the_history_snapshot_changed_sync_again, "Снимок истории изменился. Повторите синхронизацию")}
    val rows=parse(page)
    dao.stageSnapshot(rows.map(::SnapshotEntity))
    if(!page.optBoolean("more")) break
    val next=page.getInt("nextOffset")
    check(id.isNotBlank()&&next>offset&&next-offset==rows.size) {appTextOr(R.string.core_invalid_history_page, "Некорректная страница истории")}
    offset=next
    page=authorized("snapshot?snapshotId=$id&offset=$offset")
   }
   mutex.withLock {apply(cursor)}
  } finally {
   withContext(NonCancellable) {dao.clearSnapshot(scope)}
  }
 }
 private suspend fun snapshot(fresh:Boolean=false)=withSnapshot(fresh,dao::applySnapshot)
 suspend fun resolve(p:OutboxEntry,useLocal:Boolean)=networkMutex.withLock {
  withSnapshot(true) {dao.resolveSnapshot(p,it,useLocal)}
 }
}
private fun HttpFailure.responseCode()=runCatching {JSONObject(responseBody ?: "{}").optString("code")}.getOrDefault("")
private fun HttpFailure.requiresSnapshot()=status==409&&responseCode() in setOf("history_epoch_changed","resync_required")
fun LibraryEntry.syncJson()=JSONObject().put("id",id).put("title",title).put("source",source).put("openedAt",openedAt).put("bookmarked",bookmarked).put("metadataId",metadataId)
fun Progress.syncJson()=JSONObject().put("key",key).put("releaseId",releaseId).put("fileId",fileId).put("path",path).put("positionMs",positionMs).put("durationMs",durationMs).put("updatedAt",updatedAt).put("completed",completed)
fun SyncEntity.libraryEntry():LibraryEntry {val j=JSONObject(json);return LibraryEntry(j.getString("id"),j.getString("title"),j.getString("source"),j.optLong("openedAt"),j.optBoolean("bookmarked"),metadataId=j.optString("metadataId").takeIf {it!="null"&&it.isNotBlank()})}
fun SyncEntity.progress():Progress {val j=JSONObject(json);return Progress(j.getString("key"),j.getString("releaseId"),j.getInt("fileId"),j.getString("path"),j.getLong("positionMs"),if(j.isNull("durationMs")) null else j.getLong("durationMs"),j.optLong("updatedAt"),j.optBoolean("completed"))}

/** Healthy polling stays at 30s; repeated failures back off to five minutes. */
fun syncPauseMillis(failures:Int):Long=if(failures<=0)30000L else (30000L shl failures.coerceAtMost(4)).coerceAtMost(300000L)
