package dev.mjwatch.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class AnimeSeasonSourcesTest {
    private val one = """{"season":1,"episode":9,"episodeCount":170,"voices":3,"quality":720,"qualities":[720,480]}"""
    private val two = """{"season":2,"episode":1,"episodeCount":10,"voices":4,"quality":1080,"qualities":[1080]}"""

    @Test fun confirmedRowsAreIndependentAndCannotCollide() {
        val rows = JSONObject("""{"sources":[$two,$one]}""").animeSeasonSources()
        assertEquals(listOf(1, 2), rows.map { it.season })
        assertEquals(170, rows.first().episodeCount)
        assertEquals(9, rows.single { it.matches(1, "480p") }.episode)
        assertEquals(2, rows.single { it.matches(null, "1080p") }.season)
        assertTrue(rows.none { it.matches(2, "720p") })
        for (bad in listOf("$one,$one", one.replace("170", "0"), two.replace("1080]", "720]"))) {
            assertThrows(IllegalArgumentException::class.java) {
                JSONObject("""{"sources":[$bad]}""").animeSeasonSources()
            }
        }
    }

    @Test fun continueEachSeasonOnlyWhileUnfinished() {
        fun progress(season: Int, episode: Int, time: Long, done: Boolean = false): Progress {
            val id = AnimeSeason("tmdb:tv:123", season)
            return Progress(id.key(episode), id.releaseId, episode, id.path(episode), 34_000, 600_000, time, done)
        }
        val rows = listOf(progress(1,9,10), progress(2,4,20), progress(1,8,2), progress(3,5,6), progress(3,6,7,true))
        val resume = seasonResumes(rows)
        assertEquals(listOf(2,1), resume.keys.toList())
        assertEquals("anime/tv/123/seasons?resume=1.9,2.4", animeSeasonsRoute("tmdb:tv:123", resume))
        assertEquals("anime/tv/123/seasons", animeSeasonsRoute("tmdb:tv:123", emptyMap()))
    }

    @Test fun mashleHasOneQueueAndOneHistoryCardAcrossBothParts() {
        val season = AnimeSeason("tmdb:tv:204832", 1)
        val json = JSONObject("""{"id":"${"A".repeat(43)}","hash":"animetka:tmdb:tv:204832:1","episodes":[1,12,13,24]}""")
        val handle = json.animeHandle(season.releaseId)
        assertEquals(listOf("S01E01.m3u8","S01E12.m3u8","S01E13.m3u8","S01E24.m3u8"), handle.files.map { it.path })
        assertEquals(13, nextEpisodeFile(handle.files, "S01E12.m3u8")?.serverFileId)
        assertNull(nextEpisodeFile(handle.files, "S01E24.m3u8"))
        val entries = listOf(season.releaseId, "torrent").map { LibraryEntry(it, "Mashle", "fixture", metadataId = season.metadataId) }
        assertEquals("tmdb:tv:204832", libraryTitles(entries, emptyMap()).single().key)
        assertEquals("animetka:tmdb:tv:204832:1|13", season.key(13))
    }

    @Test fun episodeSearchKeepsPacksAndRejectsExplicitlyDifferentEpisodes() {
        val requested = EpisodeNumber(1, 13)
        assertTrue(releaseMayContainEpisode("Mashle S01 720p", requested))
        assertTrue(releaseMayContainEpisode("Mashle S01E13 720p", requested))
        assertTrue(releaseMayContainEpisode("Mashle S01E01-E24", requested))
        assertFalse(releaseMayContainEpisode("Mashle S02 720p", requested))
        assertFalse(releaseMayContainEpisode("Mashle S01E01-E12", requested))
    }
}
