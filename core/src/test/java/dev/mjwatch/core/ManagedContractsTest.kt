package dev.mjwatch.core
import androidx.room.Room
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class ManagedContractsTest {
 @Test fun profileRegistrationSkipsOnlyAcknowledgedProfilesForTheSameDeviceAndServer()=runBlocking {
  val reporter=DeviceProfileReporter()
  val config=Config(managedUrl="https://profile.example",serverId="server",userId="viewer")
  val me=JSONObject().put("deviceId","device").put("serverEpoch","epoch")
  val phone=JSONObject().put("type","phone")
  val tablet=JSONObject().put("type","tablet")
  var sends=0
  suspend fun report(c:Config=config, profile:JSONObject=phone) {
   reporter.report(c,me,profile) { sends++ }
  }

  report()
  report()
  assertEquals(1,sends)

  val error=runCatching {
   reporter.report(config,me,tablet) { throw IOException("response lost") }
  }.exceptionOrNull()
  assertTrue(error is IOException)
  report()
  report(profile=tablet)
  assertEquals(3,sends)

  me.put("serverEpoch","restored")
  report(profile=tablet)
  me.put("deviceId","new-device")
  report(profile=tablet)
  report(config.copy(managedUrl="https://moved.example"),tablet)
  assertEquals(6,sends)

  me.remove("deviceId")
  report()
  report()
  assertEquals(8,sends)
 }

 @Test fun onlyExplicitRejectionOfRefreshRequiresSigningInAgain() {
  val rejectedBody="""{"code":"login_required"}"""
  val rejected=HttpFailure(401,responseBody=rejectedBody)
  assertTrue(rejected.isLoginRequired())
  assertEquals("Сессия закончилась. Войдите заново.",safeError(ManagedSessionExpired("scope","https://fixture.invalid",rejected)))
  assertFalse(HttpFailure(503,responseBody=rejectedBody).isLoginRequired())
  assertFalse(HttpFailure(401,responseBody="""{"code":"invalid_credentials"}""").isLoginRequired())
  assertFalse(HttpFailure(401,responseBody="<html>Unauthorized</html>").isLoginRequired())
 }

 @Test fun unavailableSecretReadDoesNotEraseStoredCredentials() {
  val context = RuntimeEnvironment.getApplication()
  val prefs = context.getSharedPreferences("credentials", android.content.Context.MODE_PRIVATE)
  val key = "access:example"
  prefs.edit().putString(key, "not-yet-readable").commit()
  assertEquals("", SecretStore(context).get(key))
  assertEquals("not-yet-readable", prefs.getString(key, null))
 }

 @Test fun incompleteSessionResponseLeavesExistingCredentialsAlone() {
  val context=RuntimeEnvironment.getApplication()
  val config=Config(managedUrl="https://session.example",serverId="server",userId="viewer")
  val prefs=context.getSharedPreferences("credentials",android.content.Context.MODE_PRIVATE)
  val key="refresh:${endpoint(config.managedUrl).origin()}:${config.scope}"
  prefs.edit().putString(key,"existing-encrypted-value").commit()
  val api=ManagedApi(config,SecretStore(context))
  val incomplete=JSONObject().put("refreshToken","replacement")

  val error=runCatching {api.saveTokens(incomplete)}.exceptionOrNull()

  assertTrue(error is IOException)
  assertEquals("Сервер вернул неполные данные сессии",error?.message)
  assertEquals("existing-encrypted-value",prefs.getString(key,null))
 }

 @Test fun incompleteProfilesHaveNoHistory() {
  assertFalse(decodeConfig("""{"schemaVersion":1,"torrServer":"http://192.168.1.2:8090"}""").historyEnabled)
  assertFalse(Config(managedUrl="https://server.example:8443",serverId="server").historyEnabled)
  assertFalse(Config(demo=true).historyEnabled)
 }
 @Test fun contentIdentityIncludesHashNormalizedPathAndSize(){
  val hash="0123456789abcdef0123456789abcdef01234567"
  assertEquals(contentKey(hash,"Season/episode.mkv",123),contentKey(hash.uppercase(),"Season\\episode.mkv",123))
  assertNotEquals(contentKey(hash,"a/episode.mkv",123),contentKey(hash,"b/episode.mkv",123));assertNotEquals(contentKey(hash,"a.mkv",123),contentKey(hash,"a.mkv",124));assertTrue(runCatching{contentKey(hash,"../movie.mp4",1)}.isFailure)
 }
 @Test fun scopedOutboxOrderNeverUsesDeviceClockAndPullCannotOverwritePending()=runBlocking {
  val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
  try {val dao=db.syncDao();dao.put(SyncCursor("A","epoch",1));dao.put(SyncCursor("B","epoch",1))
   val first=OutboxEntry("first","A","progress","key","{\"positionMs\":5000}",0,"put","epoch",1,created=9999)
   val second=first.copy(id="second",json="{\"positionMs\":2000}",baseRevision=1,created=1)
   dao.put(first);dao.put(second);assertEquals(listOf("first","second"),dao.pending("A").map{it.id});assertTrue(dao.pending("B").isEmpty())
   dao.put(SyncEntity("A","progress","key",second.json,0));dao.put(SyncEntity("B","progress","key","{\"positionMs\":8000}",2))
   dao.pull("A",listOf(SyncEntity("A","progress","key","{\"positionMs\":9000}",9)),SyncCursor("A","epoch",1,10))
   assertEquals(2000,JSONObject(dao.entity("A","progress","key")!!.json).getInt("positionMs"));assertEquals(8000,JSONObject(dao.entity("B","progress","key")!!.json).getInt("positionMs"));assertEquals(10L,dao.cursor("A")!!.cursor)
   dao.applySnapshot(SyncCursor("A","new-epoch",2,11));assertEquals(second.json,dao.entity("A","progress","key")!!.json);assertNotNull(dao.entity("B","progress","key"))
  }finally{db.close()}
 }
 @Test fun scopedMetadataDoesNotReuseAnotherProfilesImageOrigin()=runBlocking {
  val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
  try{val item=Metadata("tmdb:movie:1","Fixture","https://a.example/image.jpg",null);db.dao().cacheMetadata("A:home",listOf(item),1,"A");db.dao().cacheMetadata("B:home",listOf(item.copy(poster="https://b.example/image.jpg")),1,"B");assertEquals(item,db.dao().cachedMetadata("A:home").single());assertEquals("https://b.example/image.jpg",db.dao().cachedMetadata("B:home").single().poster)}finally{db.close()}
 }
 @Test fun deliberateNewViewingRestoresATombstoneAgainstCurrentEpoch()=runBlocking {
  val context=RuntimeEnvironment.getApplication()
  val db=Room.inMemoryDatabaseBuilder(context,WatchDatabase::class.java).build()
  try {
   val c=Config(managedUrl="https://fixture.invalid",serverId="server",userId="user");val dao=db.syncDao()
   dao.put(SyncCursor(c.scope,"epoch",7));dao.put(SyncEntity(c.scope,"progress","key","{}",5,true))
   SyncEngine(ManagedApi(c,SecretStore(context)),dao).enqueue("progress","key",JSONObject().put("positionMs",1000))
   val queued=dao.pending(c.scope).single();assertEquals("restore",queued.operation);assertEquals(5L,queued.baseRevision);assertEquals(7L,queued.historyEpoch)
  }finally{db.close()}
 }

 @Test fun nonAdvancingSyncPageIsRejectedBeforeItCanLoopOrChangeHistory() = runBlocking {
  val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), WatchDatabase::class.java).build()
  try {
   val dao = db.syncDao()
   val cursor = SyncCursor("stalled:viewer", "epoch", 1, 7)
   dao.put(cursor)
   val me = JSONObject("""{"serverEpoch":"epoch","historyEpoch":1}""")
   var requests = 0
   val engine = SyncEngine(cursor.scope, dao) { _, _, _ ->
    requests++
    // Cap the faulty fixture itself, even on a client that loops.
    JSONObject("""{"serverEpoch":"epoch","historyEpoch":1,"cursor":7,"entities":[{"kind":"progress","entityKey":"old","revision":2,"value":{}}]}""")
     .put("more", requests < 3)
   }
   val failure = runCatching { engine.sync(me) }.exceptionOrNull()
   assertEquals("Requests to a stalled cursor", 1, requests)
   assertTrue(failure is IllegalStateException)
   assertNull(dao.entity(cursor.scope, "progress", "old"))
   assertEquals(cursor, dao.cursor(cursor.scope))
   // A healthy idle page can legitimately keep its cursor and must still work after the error.
   SyncEngine(cursor.scope, dao) { _, _, _ ->
    JSONObject("""{"serverEpoch":"epoch","historyEpoch":1,"cursor":7,"more":false,"entities":[]}""")
   }.sync(me)
   assertEquals(cursor, dao.cursor(cursor.scope))
  } finally { db.close() }
 }

 @Test fun slowMutationDoesNotBlockLocalPlaybackWritesOrReplaceTheirPosition()=runBlocking {
  val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
  try {
   val dao=db.syncDao()
   val scope="slow-server:viewer"
   val cursor=SyncCursor(scope,"epoch",1)
   dao.put(cursor)
   val awaitingReceipt=CompletableDeferred<Unit>()
   val sendReceipt=CompletableDeferred<Unit>()
   val engine=SyncEngine(scope,dao) {path,_,body->
    if(path=="mutations") {
     val mutation=checkNotNull(body)
     if(mutation.getString("kind")=="progress") {
      awaitingReceipt.complete(Unit)
      sendReceipt.await()
     }
     JSONObject().put("entity",JSONObject()
      .put("kind",mutation.getString("kind")).put("entityKey",mutation.getString("entityKey"))
      .put("value",mutation.getJSONObject("value")).put("revision",1))
    } else {
     assertTrue(path.startsWith("sync?"))
     JSONObject("""{"serverEpoch":"epoch","historyEpoch":1,"cursor":2,"entities":[]}""")
    }
   }
   val opening=LibraryEntry("release","Сериал","fixture",openedAt=1)
   val progress=Progress("episode","release",1,"S02E06.mkv",20_000,90_000,2,false)
   engine.recordPlayback(opening,progress,"session",1)
   val syncing=async {engine.sync(JSONObject("""{"serverEpoch":"epoch","historyEpoch":1}"""))}
   try {
    withTimeout(5_000) {
     awaitingReceipt.await()
     val newer=progress.copy(positionMs=40_000,updatedAt=3)
     engine.recordPlayback(opening,newer,"session",2)
     assertEquals(newer,dao.resumeProgress(scope,opening.id,progress.key))
    }
   } finally {
    sendReceipt.complete(Unit)
   }
   syncing.await()
   assertEquals(40_000L,dao.resumeProgress(scope,opening.id,progress.key)?.positionMs)
   assertEquals(2L,dao.pending(scope).single().sequence)
   assertEquals(opening,dao.entity(scope,"opening",opening.id)?.libraryEntry())
  } finally {db.close()}
 }

 @Test fun playbackBeforeFirstSnapshotSurvivesAndOlderEpochRequiresResolution()=runBlocking {
  val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
  try {
   val dao=db.syncDao()
   val scope="offline-server:viewer"
   val engine=SyncEngine(scope,dao) {_,_,_->error("Recording must not use the network")}
   val opening=LibraryEntry("release","Сериал","fixture",openedAt=1)
   val progress=Progress("episode","release",1,"S02E06.mkv",20_000,90_000,2,false)
   val newer=progress.copy(positionMs=40_000,updatedAt=3)
   engine.recordPlayback(opening,progress,"session",1)
   engine.recordPlayback(opening,newer,"session",2)
   assertEquals(newer,dao.resumeProgress(scope,opening.id,progress.key))
   assertNull(dao.cursor(scope))
   assertEquals(3,dao.pending(scope).size)

   val older=SyncEntity(scope,"progress",progress.key,progress.syncJson().toString(),4)
   dao.stageSnapshot(listOf(SnapshotEntity(older)))
   dao.applySnapshot(SyncCursor(scope,"epoch",1,4))
   val queued=dao.pending(scope)
   val pendingProgress=queued.single {it.kind=="progress"}
   assertEquals(2,queued.size)
   assertEquals(4L,pendingProgress.baseRevision)
   assertEquals(2L,pendingProgress.sequence)
   assertEquals(newer,dao.resumeProgress(scope,opening.id,progress.key))

   val tombstone=older.copy(json="{}",revision=5,deleted=true)
   val cleared=SyncCursor(scope,"epoch",2,5)
   dao.stageSnapshot(listOf(SnapshotEntity(tombstone)))
   dao.applySnapshot(cleared)
   assertTrue(dao.pending(scope).all {it.conflict.isNotBlank()&&it.historyEpoch==1L})
   val other=SyncEntity(scope,"opening","other",opening.copy(id="other").syncJson().toString(),1)
   dao.stageSnapshot(listOf(tombstone,other).map(::SnapshotEntity))
   dao.resolveSnapshot(pendingProgress,cleared.copy(cursor=9),useLocal=false)
   assertNull(dao.resumeProgress(scope,opening.id,progress.key))
   assertEquals(other,dao.entity(scope,"opening","other"))
   assertEquals(9L,dao.cursor(scope)?.cursor)
  } finally {db.close()}
 }

 @Test fun watchLaterRecoversAdditionOrderWithoutReplayingHistory() = runBlocking {
  val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), WatchDatabase::class.java).build()
  try {
   val dao = db.syncDao()
   val scope = "watch-list:viewer"
   fun favorite(id: String, revision: Int, cursor: Long = 0) = JSONObject()
    .put("kind", "favorite").put("entityKey", id).put("revision", revision).put("cursor", cursor)
    .put("value", LibraryEntry(id, id, "fixture", bookmarked = true).syncJson())
   fun page(cursor: Long, vararg rows: JSONObject) = JSONObject()
    .put("serverEpoch", "epoch").put("historyEpoch", 1).put("cursor", cursor).put("entities", JSONArray(rows))
   var scans = 0
   var interrupted = false
   val engine = SyncEngine(scope, dao) { path, _, _ ->
    when (path) {
     "snapshot" -> page(30, favorite("a", 3), favorite("b", 1), favorite("z", 1))
     "sync?cursor=30&serverEpoch=epoch" -> page(40, favorite("c", 1, 40))
     "sync?cursor=0&serverEpoch=epoch" -> {
      scans++
      page(12, favorite("a", 1, 1), favorite("z", 1, 5), favorite("b", 1, 12)).put("more", true)
     }
     "sync?cursor=12&serverEpoch=epoch" -> {
      if (!interrupted) {
       interrupted = true
       throw IOException("Connection lost during order recovery")
      }
      page(40, favorite("a", 3, 30), favorite("c", 1, 40))
     }
     "sync?cursor=40&serverEpoch=epoch" -> page(40)
     else -> error(path)
    }
   }
   engine.sync()
   assertEquals(40L, dao.cursor(scope)!!.cursor)
   assertEquals(12L, dao.cursor(scope)!!.favoriteScan)
   assertEquals(0L, dao.entity(scope, "favorite", "a")!!.favoriteCursor)
   engine.sync(page(40))
   fun opening(id: String, time: Long) = SyncEntity(scope, "opening", id,
    LibraryEntry(id, id, "fixture", openedAt = time).syncJson().toString(), 1)
   dao.put(opening("a", 100))
   dao.put(opening("b", 200))
   dao.put(opening("not-saved", 300))
   suspend fun titles() = libraryTitles(managedLibraryEntries(dao.libraryEntities(scope).first()), emptyMap())
   assertEquals(listOf("not-saved", "b", "a"), titles().take(3).map { it.key })
   assertEquals(listOf("z", "b", "a", "c"), titles().watchLaterTitles().map { it.key })
   assertEquals(40L, dao.cursor(scope)!!.cursor)
   assertEquals(3L, dao.entity(scope, "favorite", "a")!!.revision)
   engine.sync(page(40))
   assertEquals(1, scans)
   dao.stageSnapshot(dao.libraryEntities(scope).first().map { SnapshotEntity(it.copy(favoriteCursor = 0)) })
   dao.applySnapshot(SyncCursor(scope, "epoch", 1, 40))
   assertFalse(dao.needsFavoriteOrder(scope))
   assertEquals(listOf("z", "b", "a", "c"), titles().watchLaterTitles().map { it.key })
   engine.enqueue("favorite", "z", favorite("z", 1).getJSONObject("value"), "delete")
   engine.enqueue("favorite", "new", favorite("new", 1).getJSONObject("value"))
   engine.enqueue("favorite", "z", favorite("z", 1).getJSONObject("value"))
   assertEquals(listOf("b", "a", "c", "new", "z"), titles().watchLaterTitles().map { it.key })
  } finally { db.close() }
 }

 @Test fun interruptedSnapshotLeavesLibraryCursorAndPendingChangesIntact()=runBlocking {
  val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
  try {
   val dao=db.syncDao()
   val scope="server:viewer"
   val old=SyncEntity(scope,"opening","old","{}",1)
   val local=SyncEntity(scope,"favorite","local","{}",0)
   val pending=OutboxEntry("pending",scope,"favorite","local","{}",0,"put","old",1)
   val cursor=SyncCursor(scope,"old",1,1)
   dao.put(old)
   dao.stage(listOf(pending),listOf(local))
   dao.put(cursor)
   val remoteCursor=JSONObject().put("serverEpoch","new").put("historyEpoch",1).put("cursor",90)
   fun page(first:Int,last:Int,more:Boolean)=JSONObject(remoteCursor.toString()).put("snapshotId","fixture")
    .put("more",more).put("nextOffset",last+1).put("entities",JSONArray().apply {
     for (n in first..last) put(JSONObject().put("kind","opening").put("entityKey","item-$n")
      .put("value",JSONObject()).put("revision",1).put("deleted",false))
    })
   var interrupted=true
   val engine=SyncEngine(scope,dao) {path,_,_->
    when(path) {
     "snapshot?fresh=1" -> page(0,31,true)
     "snapshot?snapshotId=fixture&offset=32" -> {
      assertNotNull(dao.snapshotEntity(scope,"opening","item-0"))
      assertNull(dao.entity(scope,"opening","item-0"))
      assertEquals(old,dao.entity(scope,"opening","old"))
      if(interrupted) throw IOException("Connection lost")
      page(32,39,false)
     }
     "sync?cursor=90&serverEpoch=new" -> JSONObject(remoteCursor.toString()).put("entities",JSONArray())
     else -> error("Unexpected request $path")
    }
   }
   assertTrue(runCatching {engine.sync(remoteCursor)}.exceptionOrNull() is IOException)
   assertEquals(cursor,dao.cursor(scope))
   assertEquals(old,dao.entity(scope,"opening","old"))
   assertEquals(listOf(pending),dao.pending(scope))
   assertNull(dao.snapshotEntity(scope,"opening","item-0"))
   interrupted=false
   engine.sync(remoteCursor)
   assertEquals(SyncCursor(scope,"new",1,90),dao.cursor(scope))
   assertEquals(41,dao.entities(scope).first().size)
   assertNull(dao.entity(scope,"opening","old"))
   assertEquals(local,dao.entity(scope,"favorite","local"))
   assertEquals("pending",dao.pending(scope).single().id)
   assertNull(dao.snapshotEntity(scope,"opening","item-0"))
  } finally {db.close()}
 }

 @Test fun backupTransferRejectsTruncatedAndOversizedStreams()=runBlocking {
  val out=ByteArrayOutputStream()
  copyBackup(byteArrayOf(1,2,3).inputStream(),out,3)
  assertArrayEquals(byteArrayOf(1,2,3),out.toByteArray())
  assertTrue(runCatching {copyBackup(byteArrayOf(1,2).inputStream(),ByteArrayOutputStream(),3)}.exceptionOrNull() is IOException)
  assertTrue(runCatching {copyBackup(byteArrayOf(1,2,3,4).inputStream(),ByteArrayOutputStream(),3)}.exceptionOrNull() is IOException)
 }

 @Test fun failedSyncBacksOffAndHealthySyncResetsImmediately(){
  assertEquals(listOf(30000L,60000L,120000L,240000L,300000L,300000L),(0..5).map(::syncPauseMillis))
  assertEquals(300000L,syncPauseMillis(Int.MAX_VALUE))
  assertEquals(30000L,syncPauseMillis(0))
 }

}
