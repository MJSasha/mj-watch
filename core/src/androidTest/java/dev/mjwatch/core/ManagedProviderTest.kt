package dev.mjwatch.core

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ManagedProviderTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun everyCategoryUsesAuthenticatedServerRoute() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            val adapter = ManagedMetadata(ManagedApi(config, SecretStore(app)))
            for (section in CatalogSection.entries) {
                server.enqueue(MockResponse().setBody("""{"category":"${section.key}","results":[]}"""))
                assertTrue(adapter.browse(section).isEmpty())
                val request = server.takeRequest()
                assertEquals("/api/v1/metadata/home?category=${section.key}", request.path)
                assertEquals("Bearer fixture-access", request.getHeader("Authorization"))
            }
        }
    }

    @Test fun metadataParser()=runBlocking {
        val server = MockWebServer()
        val config = server.startMjServer()
        server.enqueue(MockResponse().setBody("""{"results":[{"id":999999999,"media_type":"movie","title":"Fixture","release_date":"2026-01-01","genre_ids":[16],"genres":[{"name":"Фантастика"}],"runtime":108,"original_language":"ja","overview":"Fixture description","backdrop_path":"/fixture.jpg"},{"id":7,"media_type":"person","name":"Ignored"}]}"""))
        val items = server.use { ManagedMetadata(ManagedApi(config, SecretStore(app))).search("Fixture") }
        assertEquals(1,items.size);assertEquals(2026,items.single().year);assertTrue(items.single().animation);assertNull(items.single().poster)
        assertEquals("Фантастика", items.single().genre)
        assertEquals(108, items.single().runtimeMinutes)
        assertEquals(items.single(),metadataFromJson(items.single().json()))
        val legacy = metadataFromJson("""{"id":"old","title":"Old"}""")
        assertNull(legacy.genre)
        assertNull(legacy.runtimeMinutes)
    }
    @Test fun titleCastAndActorCreditsUseServerRoutes() = runBlocking {
        MockWebServer().use { server ->
        val config = server.startMjServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
            val body = when (request.requestUrl!!.encodedPath) {
                "/api/v1/metadata/movie/42/credits", "/api/v1/metadata/tv/42/credits" -> """
                    {"cast":[
                      {"id":7,"name":"Actor","character":"Hero","profile_path":"/api/v1/metadata/images/w500/actor.jpg"},
                      {"id":8,"name":null,"original_name":"Guest","character":null,"profile_path":"/../unexpected.jpg"},
                      {"id":7,"name":"Actor","character":"Another role"}
                    ]}
                """.trimIndent()
                "/api/v1/metadata/person/7/combined_credits" -> """
                    {"cast":[
                      {"id":42,"media_type":"movie","title":"Film","poster_path":"/api/v1/metadata/images/w500/film.jpg","release_date":"2020-01-01"},
                      {"id":42,"media_type":"movie","title":"Film"},
                      {"id":42,"media_type":"tv","name":"Series","first_air_date":"2021-01-01"},
                      {"id":16,"media_type":"movie","title":"Adult title","adult":true}
                    ],"crew":[{"id":13,"media_type":"movie","title":"Crew title"}]}
                """.trimIndent()
                else -> error("Unexpected path ${request.path}")
            }
            return MockResponse().setBody(body)
            }
        }
        val adapter = ManagedMetadata(ManagedApi(config, SecretStore(app)))
        val cast = adapter.cast("tmdb:movie:42")
        assertEquals(listOf(
            CastMember(7, "Actor", "Hero", "${config.managedUrl}api/v1/metadata/images/w500/actor.jpg"),
            CastMember(8, "Guest", "", null)
        ), cast)
        assertEquals(cast, adapter.cast("tmdb:tv:42"))
        val filmography = adapter.actorFilmography(cast.first().id)
        assertEquals(listOf("tmdb:movie:42", "tmdb:tv:42"), filmography.map(Metadata::id))
        assertEquals(listOf(2020, 2021), filmography.map(Metadata::year))
        assertEquals("${config.managedUrl}api/v1/metadata/images/w500/film.jpg", filmography.first().poster)
        repeat(3) { assertEquals("Bearer fixture-access",server.takeRequest().getHeader("Authorization")) }
        }
    }

    @Test fun skipMarkersOnlyUseAuthenticatedServerRoutes() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            val secrets = SecretStore(app)
            suspend fun markers(profile: Config) = loadSkipSegments(
                profile, secrets, "tmdb:tv:91", "Show.S01E02.mp4", 1_500_000, null, null,
            )
            assertTrue(markers(config.copy(demo = true)).isEmpty())
            assertTrue(markers(Config()).isEmpty())
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"external_ids":{"imdb_id":"tt1234567"}}"""))
            server.enqueue(MockResponse().setBody("""{"segments":{"intro":{"start_ms":20000,"end_ms":110000,"match":"exact","confidence":1}}}"""))
            assertEquals(SegmentKind.INTRO, markers(config).single().kind)
            assertEquals(SegmentKind.INTRO, markers(config).single().kind)
            assertEquals(2, server.requestCount)
            for (route in listOf("tv/91?external=1", "segments/series/tt1234567/1/2/1500")) {
                val request = server.takeRequest()
                assertEquals("/api/v1/metadata/$route", request.path)
                assertEquals("Bearer fixture-access", request.getHeader("Authorization"))
            }
        }
    }

    @Test fun cancelActiveStreamRetryRemoveAndRejectMissingMedia() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            Settings(app).save(config)
            val store = OfflineDownloads(app) {} // Run drain explicitly to control cancellation.
            val hash = "1".repeat(40)
            val bytes = ByteArray(10000) { (it % 251).toByte() }
            val file = TorrentFile(41, "TV/S01E02.mp4", bytes.size.toLong())
            val release = Release("series", "Сериал", "Тест", hash)
            val handle = TorrentHandle(fixtureHandle, listOf(file.copy(serverFileId = 4, path = "TV/S01E01.mp4"), file), hash)
            val id = store.enqueue(config, release, handle, file)
            assertEquals(id, store.enqueue(config, release, handle, file))
            val other = config.copy(managedUrl = "https://example.invalid", serverId = "other", userId = "u")
            assertTrue(store.observe(other).first().isEmpty())
            store.remove(other, id)
            server.dispatcher = object : QueueDispatcher() {
                override fun dispatch(request: RecordedRequest) = request.accountResponse() ?: super.dispatch(request)
            }
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val worker = launch(Dispatchers.IO) { store.drain {} }
            server.takeRequest(10, TimeUnit.SECONDS) // account check
            val first = withContext(Dispatchers.IO) { server.takeRequest(10, TimeUnit.SECONDS) }
            assertEquals("41", first!!.requestUrl!!.queryParameter("file"))
            withTimeout(5000) { store.cancel(config, id); worker.join() }
            assertEquals(OfflineState.CANCELLED, store.observe(config).first().single().state)
            assertNull(store.localFile(config, id))
            store.retry(config, id)
            server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody(Buffer().write(bytes)))
            store.drain {}
            val download = store.observe(config).first().single()
            assertEquals(download.error, OfflineState.READY, download.state)
            assertEquals(2, download.episode)
            assertEquals(file.size, download.bytesDownloaded)
            assertNull(store.localFile(other, id))
            val saved = store.localFile(config, id)!!
            assertArrayEquals(bytes, saved.readBytes())
            saved.writeBytes(byteArrayOf(0))
            assertNull(store.localFile(config, id))
            assertEquals(OfflineState.FAILED, store.observe(config).first().single().state)
            store.remove(config, id)
            assertFalse(saved.exists())
            assertTrue(store.observe(config).first().isEmpty())
        }
    }
}
