package dev.mjwatch.core

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk=[35],manifest=org.robolectric.annotation.Config.NONE)
class CatalogTest {
    @Test fun shelfReadsAndArtworkMergesUseBatchesWithoutReorderingCards() = runBlocking {
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            org.robolectric.RuntimeEnvironment.getApplication(), WatchDatabase::class.java
        ).setQueryCallback({ sql, _ ->
            if (sql.startsWith("SELECT", ignoreCase = true) && sql.contains("FROM metadataCache", ignoreCase = true))
                reads.incrementAndGet()
        }, java.util.concurrent.Executor { it.run() }).build()
        try {
            val dao = db.dao()
            val titles = (1..120).map { Metadata("tmdb:movie:$it", "Film $it", "/$it.jpg", null) }
            dao.cacheMetadata("home", titles, 10, "alice")
            dao.cacheMetadata("other", titles.map { it.copy(poster = "/private.jpg") }, 11, "bob")
            val shelf = titles.reversed() + titles.first()
            reads.set(0)
            dao.cacheMetadata("home", shelf.map { it.copy(poster = null) }, 12, "alice")
            val mergeReads = reads.getAndSet(0)
            assertEquals(shelf, dao.cachedMetadata("home"))
            val shelfReads = reads.get()
            println("shelf=121 distinct=120 merge_selects=$mergeReads read_selects=$shelfReads")
            assertTrue("merge=$mergeReads read=$shelfReads", mergeReads <= 1 && shelfReads <= 2)
            assertTrue(dao.cachedMetadata("other").all { it.poster == "/private.jpg" })
            dao.cacheMetadata("empty", emptyList(), 13, "alice")
            assertTrue(dao.cachedMetadata("empty").isEmpty())
        } finally { db.close() }
    }

    @Test fun largeShelvesKeepOrderAndSkipOnlyMissingEntries() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            org.robolectric.RuntimeEnvironment.getApplication(), WatchDatabase::class.java
        ).build()
        try {
            val dao = db.dao()
            val titles = (1..1005).map { Metadata("tmdb:movie:$it", "Film $it", null, null) }
            dao.cacheMetadata("large", titles, 1, "alice")
            assertEquals(titles, dao.cachedMetadata("large"))
            val index = org.json.JSONArray(listOf("alice:tmdb:movie:1005", "alice:missing", "alice:tmdb:movie:1"))
            dao.put(CachedMetadata("query:sparse", index.toString(), 2))
            assertEquals(listOf(titles.last(), titles.first()), dao.cachedMetadata("sparse"))
        } finally { db.close() }
    }

    @Test fun cachedManagedArtworkUsesTheNewServerAfterMoving() {
        val config = Config(managedUrl = "https://new.example:8443",
            serverId = "server", userId = "user")
        val secrets = SecretStore(org.robolectric.RuntimeEnvironment.getApplication())
        val requests = mutableListOf<Request>()
        val client = managedImageClient(config, secrets).newBuilder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("".toResponseBody()).build()
        }.build()
        for (image in listOf("w500/poster.jpg", "w1280/banner.webp")) {
            val request = Request.Builder().url("https://old.example/api/v1/metadata/images/$image")
                .header("Authorization", "Bearer old-token").build()
            client.newCall(request).execute().use { assertTrue(it.isSuccessful) }
            assertEquals("https://new.example:8443/api/v1/metadata/images/$image", requests.last().url.toString())
            assertNull(requests.last().header("Authorization"))
        }
        val control = Request.Builder().url("https://old.example/api/v1/me").build()
        assertTrue(runCatching { client.newCall(control).execute().close() }.exceptionOrNull() is NetworkPolicyFailure)
        assertEquals(2, requests.size)
    }

    @Test fun historyRepairsMissingArtworkAndSparseUpdatesKeepIt() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            org.robolectric.RuntimeEnvironment.getApplication(), WatchDatabase::class.java
        ).build()
        try {
            val dao = db.dao()
            val title = Metadata("tmdb:tv:42", "Series", null, null, kind = "tv", tmdbRating = 8.3)
            val artwork = title.copy(poster = "https://image.tmdb.org/t/p/w500/poster.jpg",
                backdrop = "https://image.tmdb.org/t/p/w1280/backdrop.jpg")
            val key = "account:${title.id}"
            val now = System.currentTimeMillis()
            dao.put(CachedMetadata(key, title.json(), now))
            var requests = 0
            val adapter = object : MetadataAdapter {
                override suspend fun search(query: String) = listOf(title)
                override suspend fun details(id: String) = artwork.also { requests++ }
            }
            val repository = MetadataRepository(adapter, dao, "account")
            assertEquals(artwork, repository.details(title.id, refreshIncomplete = true))
            assertEquals(artwork, repository.details(title.id, refreshIncomplete = true))
            assertEquals(1, requests)
            assertEquals(artwork, dao.cacheTitle(key, title, now))
            repository.search("fixture")
            assertEquals(artwork, repository.search("fixture").items.single())
            assertEquals(artwork, repository.details(title.id))
        } finally {
            db.close()
        }
    }

    @Test fun categoryCachesDoNotOverwriteEachOtherAndWorkOffline()=runBlocking {
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val db=androidx.room.Room.inMemoryDatabaseBuilder(context,WatchDatabase::class.java).allowMainThreadQueries().build()
        var offline=false;var calls=0
        val adapter=object:MetadataAdapter {
            override suspend fun search(query:String)=emptyList<Metadata>()
            override suspend fun browse(section:CatalogSection):List<Metadata> {calls++;check(!offline);return listOf(Metadata(section.key,section.label,null,null))}
        }
        try {
            val repo=MetadataRepository(adapter,db.dao(),"account")
            assertEquals("series",repo.home(section=CatalogSection.SERIES).items.single().id)
            assertEquals("anime",repo.home(section=CatalogSection.ANIME).items.single().id)
            offline=true
            val cached=repo.home(force=true,section=CatalogSection.SERIES)
            assertTrue(cached.cached);assertEquals("series",cached.items.single().id)
            assertEquals("anime",repo.home(section=CatalogSection.ANIME).items.single().id)
            assertEquals(3,calls)
        }finally {db.close()}
    }
}
