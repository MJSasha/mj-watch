package dev.mjwatch.core

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReleaseNotificationsTest {
    @Test fun checksOnlyAiredEpisodesFromTheTrackingWindow() = runBlocking {
        val info = JSONObject("""{"seasons":[
            {"season_number":1,"air_date":"2024-01-01"},
            {"season_number":2,"air_date":"2026-10-01"},
            {"season_number":3,"air_date":"2027-01-01"}
        ]}""")
        val loaded = mutableListOf<Int>()
        val episodes = airedEpisodes(info, LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-04")) {
            loaded += it
            JSONObject("""{"episodes":[
                {"episode_number":1,"air_date":"2026-11-24"},
                {"episode_number":2,"air_date":"2026-12-01"},
                {"episode_number":3,"air_date":"2026-12-04"},
                {"episode_number":4,"air_date":"2026-12-05"},
                {"episode_number":5,"air_date":null}
            ]}""")
        }
        assertEquals(listOf(2), loaded)
        assertEquals(listOf(EpisodeNumber(2, 2), EpisodeNumber(2, 3)), episodes)
    }

    @Test fun availableEpisodeRequiresAnExplicitNumberInTheRightSeason() {
        val episode = EpisodeNumber(2, 3)
        assertTrue(releaseContainsEpisode("Show.S02E03.1080p", episode))
        assertTrue(releaseContainsEpisode("Show S02E01-E04", episode))
        assertTrue(releaseContainsEpisode("Show S02E02E03", episode))
        assertTrue(releaseContainsEpisode("Show 2x03 WEB-DL", episode))
        assertTrue(releaseContainsEpisode("Сериал 2 сезон: 1-4 серии", episode))
        assertFalse(releaseContainsEpisode("Show S02E01E04", episode))
        assertFalse(releaseContainsEpisode("Show S01E03, S02E04", episode))
        assertFalse(releaseContainsEpisode("Show S02 Complete", episode))
        assertFalse(releaseContainsEpisode("Show S02E30", episode))
    }
}
