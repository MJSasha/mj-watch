package dev.mjwatch.core

import androidx.room.Room
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class MovieRatingsTest {
    @Test fun localRatingsSupportEditingRemovalAndProfileIsolation() = runBlocking {
        val ratings = MovieRatings(RuntimeEnvironment.getApplication())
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
        assertEquals(first, ratings.observe(direct).first().first().movie)
        assertEquals(1, ratings.observeRating(managed, first.id).first()?.score)
        assertTrue(ratings.observe(direct.copy(demo = true)).first().isEmpty())
        ratings.setRating(direct, first, null)
        assertNull(ratings.observeRating(direct, first.id).first())
        assertEquals(listOf(7), ratings.observe(direct).first().map { it.score })
        assertTrue(runCatching { ratings.setRating(direct, second, 11) }.exceptionOrNull() is IllegalArgumentException)
        assertFalse(isRateableMovie("tmdb:tv:42"))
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
