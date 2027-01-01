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

    @Test fun playbackArtworkKeepsTheSeasonPostersWhenCached() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            val adapter = ManagedMetadata(ManagedApi(config, SecretStore(app)))
            server.enqueue(MockResponse().setBody("""{
                "id":73223,"name":"Чёрный клевер","original_language":"ja","genres":[{"id":16}],
                "poster_path":"/api/v1/metadata/images/w500/series.jpg","seasons":[
                    {"season_number":0,"poster_path":"https://unrelated.invalid/special.jpg"},
                    {"season_number":1,"episode_count":170,"poster_path":"/api/v1/metadata/images/w500/first.jpg"},
                    {"season_number":2,"episode_count":26,"poster_path":"/api/v1/metadata/images/w500/second.jpg"}
                ]}"""))
            val item = metadataFromJson(requireNotNull(adapter.artworkDetails("tmdb:tv:73223")).json())
            val path = "[SubsPlease] Black Clover - 06 [WEBRip 1920x1080 x264 AACx2].mkv"
            assertEquals(server.url("/api/v1/metadata/images/w500/first.jpg").toString(), item.seasonPoster(path, null))
            val second = server.url("/api/v1/metadata/images/w500/second.jpg").toString()
            assertEquals(second, item.seasonPoster(path, 2))
            assertEquals(second, item.seasonPoster("Series/S02E06.mkv", null))
            assertNull(item.seasonPoster(path, 0))
            assertNull(item.seasonPoster("Black Clover - 171.mkv", null))
            assertNull(item.copy(animation = false).seasonPoster(path, null))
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

    @Test fun bracketedAniLibriaEpisodeLoadsIntroAndCreditsWithoutHints() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            server.enqueue(MockResponse().setBody("""{
                "external_ids":{"imdb_id":"tt21209804"},"original_language":"ja","genres":[{"id":16}],
                "number_of_seasons":1
            }"""))
            server.enqueue(MockResponse().setBody("""{"segments":{
                "intro":{"start_ms":33000,"end_ms":123000,"match":"agnostic","confidence":0.75},
                "outro":{"start_ms":1326000,"end_ms":1416000,"match":"agnostic","confidence":0.75}
            }}"""))
            server.enqueue(MockResponse().setBody("""{
                "mappings":{"mal_id":52211,"imdb_id":"tt21209804","themoviedb_id":"204832"},
                "episodes":{"4":{"seasonNumber":1,"episodeNumber":4}}
            }"""))
            server.enqueue(MockResponse().setBody("""{"found":true,"results":[
                {"skipType":"op","episodeLength":1420.055,"interval":{"startTime":32.331,"endTime":122.331}},
                {"skipType":"ed","episodeLength":1420,"interval":{"startTime":1325,"endTime":1415}}
            ]}"""))
            val markers = loadSkipSegments(config, SecretStore(app), "tmdb:tv:204832",
                "Mashle - AniLibria.TV [WEBRip 1080p]/Mashle_[04]_[AniLibria_TV]_[WEBRip_1080p].mkv",
                1_420_138, null, null)
            assertEquals(listOf(
                SkipSegment(SegmentKind.INTRO, 32_331, 122_331),
                SkipSegment(SegmentKind.OUTRO, 1_325_000, 1_415_000),
            ), markers)
            assertEquals(4, server.requestCount)
            for (route in listOf("tv/204832?external=1", "segments/series/tt21209804/1/4/1420",
                "segments/mappings/tt21209804", "segments/anime/52211/4/1420138")) {
                assertEquals("/api/v1/metadata/$route", server.takeRequest().path)
            }
        }
    }

    @Test fun unlabelledAnimeEpisodesAddRecapsToSeasonOneMarkers() = runBlocking {
        MockWebServer().use { server ->
            val config = server.startMjServer()
            val secrets = SecretStore(app)
            suspend fun markers(number: String, season: Int? = null) = loadSkipSegments(
                config, secrets, "tmdb:tv:73223",
                "[SubsPlease] Black Clover - $number [WEBRip 1920x1080 x264 AACx2].mkv",
                1_435_000, season, null,
            )
            server.enqueue(MockResponse().setBody("""{
                "external_ids":{"imdb_id":"tt7441658"},"original_language":"ja","genres":[{"id":16}],
                "number_of_seasons":2,"seasons":[{"season_number":0,"episode_count":2},
                {"season_number":1,"episode_count":170},{"season_number":2,"episode_count":26}]
            }"""))
            server.enqueue(MockResponse().setBody("""{"segments":{
                "intro":{"start_ms":123900,"end_ms":213900,"match":"agnostic","confidence":0.75},
                "outro":{"start_ms":1298900,"end_ms":1388800,"match":"exact","confidence":1}
            }}"""))
            server.enqueue(MockResponse().setBody("""{"mappings":{
                "mal_id":34572,"type":"TV","imdb_id":"tt7441658","themoviedb_id":"73223"
            },"episodes":{"6":{"seasonNumber":1,"episodeNumber":6}}}"""))
            server.enqueue(MockResponse().setBody("""{"found":true,"results":[
                {"skipType":"recap","episodeLength":1433.766,"interval":{"startTime":5.097,"endTime":123}},
                {"skipType":"op","episodeLength":1435,"interval":{"startTime":124,"endTime":214}}
            ]}"""))
            assertEquals(listOf(
                SkipSegment(SegmentKind.RECAP, 5_097, 123_000, approximate = true),
                SkipSegment(SegmentKind.INTRO, 123_900, 213_900, approximate = true),
                SkipSegment(SegmentKind.OUTRO, 1_298_900, 1_388_800, approximate = true),
            ), markers("06"))
            assertTrue(markers("171").isEmpty())
            assertEquals(listOf(
                SkipSegment(SegmentKind.RECAP, 5_097, 123_000),
                SkipSegment(SegmentKind.INTRO, 124_000, 214_000),
                SkipSegment(SegmentKind.OUTRO, 1_298_900, 1_388_800),
            ), markers("06", season = 1))
            assertEquals(4, server.requestCount)
            for (route in listOf("tv/73223?external=1", "segments/series/tt7441658/1/6/1435",
                "segments/mappings/tt7441658", "segments/anime/34572/6/1435000")) {
                assertEquals("/api/v1/metadata/$route", server.takeRequest().path)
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
