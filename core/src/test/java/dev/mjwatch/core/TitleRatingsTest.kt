package dev.mjwatch.core

import androidx.room.Room
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class TitleRatingsTest {
    @Test fun localRatingsSupportEditingRemovalAndProfileIsolation() = runBlocking {
        val ratings = TitleRatings(RuntimeEnvironment.getApplication())
        val direct = Config()
        val managed = Config(connectionMode = "managed", serverId = "server", userId = "user")
        val first = Metadata("tmdb:movie:42", "Film", null, null, year = 2026)
        val second = Metadata("tmdb:movie:43", "Another film", null, null)

        assertTrue(ratings.promptEnabled.first())
        ratings.setPromptEnabled(false)
        assertFalse(ratings.promptEnabled.first())
        ratings.setRating(direct, first, 2)
        ratings.setRating(direct, second, 7)
        ratings.setRating(direct, first, 10)
        ratings.setRating(managed, first, 1)
        assertEquals(listOf(10, 7), ratings.observe(direct).first().map { it.score })
        assertEquals(first, ratings.observe(direct).first().first().title)
        assertEquals(1, ratings.observeRating(managed, first.id).first()?.score)
        assertTrue(ratings.observe(direct.copy(demo = true)).first().isEmpty())
        ratings.setRating(direct, first, null)
        assertNull(ratings.observeRating(direct, first.id).first())
        assertEquals(listOf(7), ratings.observe(direct).first().map { it.score })
        assertTrue(runCatching { ratings.setRating(direct, second, 11) }.exceptionOrNull() is IllegalArgumentException)
        assertFalse(isRateableMovie("tmdb:tv:42"))
    }

    @Test fun aSeriesHasOneEditableRatingInTheSameTopAsMovies() = runBlocking {
        val ratings = TitleRatings(RuntimeEnvironment.getApplication())
        val config = Config(connectionMode = "managed", serverId = "ratings-test", userId = "viewer")
        val series = Metadata("tmdb:tv:42", "Series", null, null, kind = "tv")
        val movie = Metadata("tmdb:movie:42", "Film", null, null)
        ratings.setRating(config, series, 7)
        ratings.setRating(config, movie, 8)
        ratings.setRating(config, series.copy(year = 2020), 9)

        assertEquals(listOf(series.id, movie.id), ratings.observe(config).first().map { it.title.id })
        assertEquals(9, ratings.observeRating(config, series.id).first()?.score)
        assertEquals(8, ratings.observeRating(config, movie.id).first()?.score)
        assertFalse(isRateableMovie(series.id))
        assertFalse(series.copy(id = movie.id).canBeRated)

        ratings.setRating(config, series, null)
        assertNull(ratings.observeRating(config, series.id).first())
        assertEquals(listOf(movie.id), ratings.observe(config).first().map { it.title.id })
    }

    @Test fun externalRatingIsOptionalAndSurvivesCacheRoundTrip() {
        val valid = JSONObject("""{"vote_average":7.6,"vote_count":10}""")
        val movie = Metadata("tmdb:movie:42", "Film", null, null, tmdbRating = valid.tmdbRating())
        assertEquals(7.6, metadataFromJson(movie.json()).tmdbRating)
        assertNull(metadataFromJson(movie.copy(tmdbRating = null).json()).tmdbRating)
        assertNull(valid.put("vote_count", 0).tmdbRating())
        assertNull(valid.put("vote_count", 1).put("vote_average", "unavailable").tmdbRating())
        assertNull(valid.put("vote_average", 11).tmdbRating())
    }

    @Test fun legacyAccountRatingUploadsAndAppearsOnAnotherDevice() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val config = Config(connectionMode = "managed", managedUrl = "https://ratings.example",
            serverId = "ratings-server", userId = "viewer")
        val movie = Metadata("tmdb:movie:58", "Film", null, null)
        val legacy = TitleRatings(context)
        legacy.setRating(config, movie, 9)
        val phoneDb = Room.inMemoryDatabaseBuilder(context, WatchDatabase::class.java).build()
        val tvDb = Room.inMemoryDatabaseBuilder(context, WatchDatabase::class.java).build()
        try {
            val me = JSONObject().put("serverEpoch", "epoch").put("historyEpoch", 1)
            var entity: JSONObject? = null
            fun engine(db: WatchDatabase) = SyncEngine(config.scope, db.syncDao()) { path, _, body ->
                if (path == "mutations") {
                    val mutation = requireNotNull(body)
                    assertEquals("rating", mutation.getString("kind"))
                    entity = JSONObject().put("kind", "rating").put("entityKey", mutation.getString("entityKey"))
                        .put("value", mutation.getJSONObject("value")).put("revision", 1)
                    JSONObject().put("entity", entity)
                } else {
                    assertTrue(path == "snapshot" || path.startsWith("sync?"))
                    JSONObject(me.toString()).put("cursor", if (entity == null) 0 else 1)
                        .put("entities", JSONArray(listOfNotNull(entity)))
                }
            }
            val phone = TitleRatings(context, phoneDb.syncDao())
            val uploader = engine(phoneDb)
            uploader.sync(me)
            assertEquals(9, phone.observeRating(config, movie.id).first()?.score)
            assertTrue(phone.importLegacy(config, uploader))
            assertFalse(phone.importLegacy(config, uploader))
            uploader.sync(me)
            assertNull(entity)
            assertEquals(1, phoneDb.syncDao().pending(config.scope).size)

            me.put("titleRatings", true)
            uploader.sync(me)
            engine(tvDb).sync(me)
            val tv = TitleRatings(context, tvDb.syncDao())
            assertEquals(movie, tv.observe(config).first().single().title)
            assertEquals(9, tv.observeRating(config, movie.id).first()?.score)
            assertTrue(tv.observe(config.copy(userId = "other")).first().isEmpty())

            phone.setRating(config, movie, null)
            assertNull(phone.observeRating(config, movie.id).first())
            assertTrue(JSONObject(phoneDb.syncDao().pending(config.scope).single().json).isNull("score"))
        } finally {
            tvDb.close()
            phoneDb.close()
        }
    }

    @Test fun libraryRefreshesLegacySeriesMetadataAndCachesUnratedTitles() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), WatchDatabase::class.java).build()
        try {
            val series = Metadata("tmdb:tv:42", "Series", null, null, kind = "tv", tmdbRating = 8.3)
            val unrated = series.copy(id = "tmdb:tv:43", tmdbRating = null)
            val legacy = JSONObject(series.json()).apply { remove("tmdbRating") }.toString()
            db.dao().put(CachedMetadata("direct:${series.id}", legacy, System.currentTimeMillis()))
            var requests = 0
            val adapter = object : MetadataAdapter {
                override suspend fun search(query: String) = emptyList<Metadata>()
                override suspend fun details(id: String): Metadata {
                    requests++
                    return if (id == series.id) series else unrated
                }
            }
            val repository = MetadataRepository(adapter, db.dao(), "direct")
            assertNull(repository.details(series.id)?.tmdbRating)
            assertEquals(series, repository.details(series.id, refreshMissingRating = true))
            assertEquals(series, repository.details(series.id, refreshMissingRating = true))
            assertEquals(unrated, repository.details(unrated.id, refreshMissingRating = true))
            assertEquals(unrated, repository.details(unrated.id, refreshMissingRating = true))
            assertEquals(2, requests)
        } finally {
            db.close()
        }
    }

    @Test fun failedProviderKeepsLastRatingWhenAvailable() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), WatchDatabase::class.java).build()
        try {
            val movie = Metadata("tmdb:movie:42", "Film", null, null, tmdbRating = 7.6)
            db.dao().put(CachedMetadata("direct:artwork:${movie.id}", movie.json(), 0))
            val unavailable = object : MetadataAdapter {
                override suspend fun search(query: String) = emptyList<Metadata>()
                override suspend fun details(id: String): Metadata? = throw IOException("provider unavailable")
            }
            val repository = MetadataRepository(unavailable, db.dao(), "direct")
            assertEquals(movie, repository.titleFacts(movie.id, withArtwork = true))
            assertNull(repository.titleFacts("tmdb:movie:43", withArtwork = true))
        } finally {
            db.close()
        }
    }
}
