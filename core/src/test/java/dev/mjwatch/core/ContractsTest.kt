package dev.mjwatch.core

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE)
class ContractsTest {
    @Test fun legacySettingsDiscardAllProviderAddressesAndNeverReviveAnAccount() {
        val legacy = decodeConfig("""{"schemaVersion":2,"connectionMode":"direct","serverId":"old","userId":"other",
            "jackett":{"baseUrl":"https://legacy.invalid","indexers":[{"id":"1"}]},
            "torrServer":{"baseUrl":"http://legacy.invalid"},"metadata":{"provider":"tmdb"},
            "network":{"localHttpOptIn":true},"releaseSearch":{"mode":"raw"},"appearance":{"theme":"dark"}}""")
        assertEquals(dev.mjwatch.core.Config(theme="dark",releaseSearchMode=ReleaseSearchMode.Raw), legacy)
        val raw = encodeConfig(legacy)
        assertTrue(listOf("legacy.invalid","jackett","torrServer","metadata","network","connectionMode").none(raw::contains))
        assertEquals(legacy,decodeConfig(raw))
        assertTrue(decodeConfig("""{"schemaVersion":1,"demo":true,"torrServer":"http://local"}""").demo)
    }

    @Test fun legacyServerAccountSurvivesEvenWithMalformedUnusedProviders() {
        val c = decodeConfig("""{"schemaVersion":2,"connectionMode":"managed","managedUrl":"https://watch.example/base",
            "serverId":"server","userId":"viewer","jackett":{"api":"obsolete","indexers":[{}]}}""")
        assertEquals("managed:server:viewer",c.profileKey)
        assertEquals(c,decodeConfig(encodeConfig(c)))
        assertFalse(c.copy(demo=true).historyEnabled)
        assertTrue(runCatching { encodeConfig(c.copy(managedUrl="http://127.0.0.1")) }.isFailure)
        assertTrue(runCatching { decodeConfig("""{"schemaVersion":4}""") }.isFailure)
    }

    @Test fun onlyTheConfiguredHttpsOriginCanReceiveRequests() {
        val config = dev.mjwatch.core.Config(managedUrl="https://watch.example")
        val client = guardedClient(config)
        assertFalse(client.followRedirects)
        for (url in listOf("https://other.example", "http://watch.example", "https://watch.example:8443")) {
            val request = okhttp3.Request.Builder().url(url).build()
            assertTrue(runCatching {client.newCall(request).execute().close()}.exceptionOrNull() is NetworkPolicyFailure)
        }
    }

    @Test fun searchPreferencesPreserveLegacyDefaultsAndRoundTripEveryMode() {
        val legacy = decodeConfig("{}")
        assertEquals(ReleaseSearchMode.Balanced, legacy.releaseSearchMode)
        for (mode in ReleaseSearchMode.entries) {
            val config = legacy.copy(releaseSearchMode = mode)
            assertEquals(config, decodeConfig(encodeConfig(config)))
        }
        assertEquals(legacy, decodeConfig("""{"releaseSearch":{"mode":"future","managedProvider":"future"}}"""))
    }
    @Test fun baseUrlValidation() {
        listOf("file:///tmp/a","http://user:password@host","https://host/?apikey=secret","https://host/#fragment","javascript:alert(1)").forEach { assertTrue(runCatching {endpoint(it)}.isFailure) }
        assertEquals("/proxy/torrents",endpoint("https://host/proxy").child("torrents").encodedPath)
    }
    @Test fun openingDoesNotOverwriteBookmarkOrProgress()=runBlocking {
        val db=androidx.room.Room.inMemoryDatabaseBuilder(org.robolectric.RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
        try {
            val dao=db.dao();val e=LibraryEntry("test","Тест","fixture",openedAt=1)
            dao.opened(e);dao.toggleBookmark(e)
            dao.toggleBookmark(LibraryEntry("second","Второй","fixture"))
            dao.put(Progress("key","test",17,"file.mp4",12345,90000,5,false))
            dao.opened(e.copy(openedAt=100))
            assertTrue(dao.entry("test")!!.bookmarked);assertEquals(100L,dao.entry("test")!!.openedAt)
            assertEquals(12345L,dao.progress().first().single().positionMs)
            suspend fun order() = libraryTitles(dao.library().first(), emptyMap()).watchLaterTitles().map { it.key }
            assertEquals(listOf("test", "second"), order())
            dao.toggleBookmark(e)
            assertEquals(listOf("second"), order())
            dao.toggleBookmark(e)
            assertEquals(listOf("second", "test"), order())
        } finally {db.close()}
    }
    @Test fun historyRemovalDeletesAllPositionsAndCanBeUndone()=runBlocking {
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val config=dev.mjwatch.core.Config(managedUrl="https://server.example",
            serverId="server",userId="viewer")
        val db=androidx.room.Room.inMemoryDatabaseBuilder(context,WatchDatabase::class.java).build()
        try {
            val dao=db.syncDao()
            val scope=config.scope
            val engine=SyncEngine(ManagedApi(config,SecretStore(context)),dao)
            val opening=LibraryEntry("release","Film","fixture",openedAt=1).syncJson().toString()
            val progress=Progress("episode-1","release",1,"episode-1.mkv",12345,90000,5,false)
            val positions=listOf(progress,progress.copy(key="episode-2",fileId=2),progress.copy(key="other",releaseId="other"))
            dao.put(SyncCursor(scope,"epoch",1))
            dao.put(SyncEntity(scope,"opening","release",opening,2))
            dao.put(SyncEntity(scope,"favorite","release",opening,3))
            positions.forEach {dao.put(SyncEntity(scope,"progress",it.key,it.syncJson().toString(),4))}

            val removed=engine.removeHistory(setOf("release"))
            assertEquals(setOf("release","episode-1","episode-2"),removed.map {it.entityKey}.toSet())
            assertNull(dao.resumeProgress(scope,"release","episode-1"))
            assertNull(dao.resumeProgress(scope,"release","episode-2"))
            assertEquals(12345L,dao.resumeProgress(scope,"other","other")!!.positionMs)
            assertFalse(dao.entity(scope,"favorite","release")!!.deleted)
            assertTrue(dao.pending(scope).all {it.operation=="delete"&&it.json=="{}"})

            engine.restoreHistory(removed)
            assertEquals(12345L,dao.resumeProgress(scope,"release","episode-1")!!.positionMs)
            assertTrue(dao.pending(scope).takeLast(3).all {it.operation=="restore"})

            // An older client deleted only the opening. Reopening must not bring back its positions.
            dao.put(SyncEntity(scope,"opening","release","{}",3,deleted=true))
            assertNull(dao.resumeProgress(scope,"release","episode-1"))
            engine.enqueue("opening","release",org.json.JSONObject(opening))
            assertFalse(dao.entity(scope,"opening","release")!!.deleted)
            assertNull(dao.resumeProgress(scope,"release","episode-1"))
        } finally {db.close()}
    }
    @Test fun historyConflictsKeepTheMostRecentlySavedPosition()=runBlocking {
        val db=androidx.room.Room.inMemoryDatabaseBuilder(org.robolectric.RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
        try {
            val dao=db.syncDao()
            val position=Progress("episode","release",1,"Season 2/S02E03.mkv",40000,90000,20,false)
            val first=OutboxEntry("first","scope","progress",position.key,position.syncJson().toString(),1,"put","epoch",1)
            val newest=first.copy(id="newest",baseRevision=2,sequence=2,
                json=position.copy(updatedAt=30,positionMs=10000).syncJson().toString())
            fun conflict(updatedAt:Long,deleted:Boolean=false)=org.json.JSONObject("""{"code":"conflict","entity":{"kind":"progress","entityKey":"episode","revision":5}}""")
                .apply {getJSONObject("entity").put("deleted",deleted).put("value",position.copy(updatedAt=updatedAt).syncJson())}
                .toString()

            listOf(first,newest).forEach {dao.put(it)}
            val retry=dao.resolveConflict(listOf(first,newest),conflict(25))!!
            assertEquals(5L,retry.baseRevision)
            assertEquals(newest.sequence,retry.sequence)
            assertEquals(listOf(retry),dao.pending(first.scope))
            assertEquals(10000L,dao.resumeProgress(first.scope,position.releaseId,position.key)!!.positionMs)

            val tied=dao.resolveConflict(listOf(retry),conflict(30))!!
            assertEquals(newest.json,tied.json)
            assertNull(dao.resolveConflict(listOf(tied),conflict(31)))
            assertTrue(dao.pending(first.scope).isEmpty())
            assertEquals(position.copy(updatedAt=31),dao.resumeProgress(first.scope,position.releaseId,position.key))

            dao.put(first)
            val deletion=conflict(31,deleted=true)
            assertNull(dao.resolveConflict(listOf(first),deletion))
            assertEquals(deletion,dao.pending(first.scope).single().conflict)
        } finally {db.close()}
    }
    @Test fun metadataOfflineCache()=runBlocking {
        val items = listOf(Metadata("tmdb:movie:1","Fixture",null,null))
        val db=androidx.room.Room.inMemoryDatabaseBuilder(org.robolectric.RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
        try {
            var calls=0;var offline=false
            val adapter=object:MetadataAdapter {override suspend fun search(query:String):List<Metadata> {calls++;if(offline) throw java.io.IOException("offline");return items}}
            val repo=MetadataRepository(adapter,db.dao());assertFalse(repo.search("fixture").cached)
            assertTrue(repo.search("fixture").cached);assertEquals(1,calls)
            val row=db.dao().metadata("query:search:fixture")!!;db.dao().put(row.copy(updatedAt=0));offline=true
            val cached=repo.search("fixture");assertTrue(cached.cached);assertEquals(items,cached.items);assertEquals(2,calls)
        } finally {db.close()}
    }
    @Test fun pruningCatalogEvictsOldestEntriesWithoutTouchingFavorites() = runBlocking {
        val db=androidx.room.Room.inMemoryDatabaseBuilder(org.robolectric.RuntimeEnvironment.getApplication(),WatchDatabase::class.java).build()
        try {
            val dao=db.dao()
            dao.put(LibraryEntry("favorite","Favorite","fixture",0,true))
            dao.upsertMetadata((1..4_000).map { CachedMetadata("title:$it","{}",it.toLong()) })
            dao.put(CachedMetadata("latest","{}",4_001))
            assertNull(dao.metadata("title:1"))
            assertNotNull(dao.metadata("title:2"))
            assertNotNull(dao.metadata("latest"))
            assertTrue(dao.entry("favorite")!!.bookmarked)
        } finally { db.close() }
    }
    @Test fun schemaMigrationPreservesHistoryAndProgress()=runBlocking {
        val context=org.robolectric.RuntimeEnvironment.getApplication();val name="migration-contract.db";context.deleteDatabase(name)
        val old=context.openOrCreateDatabase(name,0,null)
        old.execSQL("CREATE TABLE library (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, source TEXT NOT NULL, openedAt INTEGER NOT NULL, bookmarked INTEGER NOT NULL, releaseJson TEXT NOT NULL)")
        old.execSQL("CREATE TABLE progress (`key` TEXT NOT NULL PRIMARY KEY, releaseId TEXT NOT NULL, fileId INTEGER NOT NULL, path TEXT NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER, updatedAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
        old.execSQL("INSERT INTO library VALUES ('old','Old title','fixture',123,1,'')")
        old.execSQL("INSERT INTO progress VALUES ('old|file','old',17,'file',12345,90000,456,0)")
        old.version=1;old.close()
        val db=androidx.room.Room.databaseBuilder(context,WatchDatabase::class.java,name).addMigrations(*WatchDatabase.MIGRATIONS).build()
        try {assertTrue(db.dao().entry("old")!!.bookmarked);assertEquals(12345L,db.dao().progress().first().single().positionMs);assertNull(db.dao().entry("old")!!.metadataId)
            assertEquals(1L, db.dao().entry("old")!!.bookmarkOrder)
            db.dao().put(CachedMetadata("fixture","{}",1));assertNotNull(db.dao().metadata("fixture"))
        } finally {db.close();context.deleteDatabase(name)}
    }
    @Test fun magnetParameterOrder() {
        validateMagnet("magnet:?dn=Test&xt=urn:btih:08ada5a7a6183aae1e09d831df6748d566095a10")
        assertTrue(runCatching {validateMagnet("https://host/?xt=urn:btih:invalid")}.isFailure)
    }
    @Test fun bencodeValidation() {
        validateTorrent("d4:infod4:name4:teste e".replace(" ","").toByteArray())
        listOf("de","d4:infoi1ee","<html>error</html>","d5:test", "d4:test99999999999999:xe").forEach {assertTrue(runCatching {validateTorrent(it.toByteArray())}.isFailure)}
    }
}
