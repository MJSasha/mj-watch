package dev.mjwatch.core

import org.junit.Assert.*
import org.junit.Test

class AnimeHistoryTest {
    @Test fun selectedSeriesShareDiscoveryWhileOrdinaryMoviesStayOut() {
        val series = Metadata("tmdb:tv:67842", "Кошмарный учитель", null, null, "tv", originalLanguage = "ko")
        assertTrue(series.canCheckAnimetka())
        assertTrue(series.copy(originalLanguage = "tr").canCheckAnimetka())
        assertTrue(series.copy(originalLanguage = "ja").canCheckAnimetka())
        assertTrue(series.copy(originalLanguage = "ja", animation = true).canCheckAnimetka())
        assertFalse(series.copy(animation = true).canCheckAnimetka())
        assertFalse(series.copy(id = "local:tv:67842").canCheckAnimetka())
        val movie = series.copy(id = "tmdb:movie:372058", kind = "movie", originalLanguage = "ja")
        assertFalse(movie.canCheckAnimetka())
        assertTrue(movie.copy(animation = true).canCheckAnimetka())
    }

    @Test fun sharedCardKeepsSeasonAndEpisodeButNotDeliveryDetails() {
        val title = "tmdb:tv:123"
        val one = AnimeSeason(title, 1)
        val two = AnimeSeason(title, 2)
        val progress = Progress(two.key(3), two.releaseId, 3, two.path(3), 51_000, 600_000, 10, false)
        assertEquals(two, progress.animeSeason())
        assertEquals(EpisodeNumber(2, 3), episodeNumber(progress.path))
        assertNotEquals(one.key(3), progress.key)
        assertNotEquals(two.key(4), progress.key)
        assertNull(progress.copy(path = one.path(3)).animeSeason())
        assertNull(progress.copy(fileId = 2).animeSeason())
        assertNull(progress.resumeRelease("Example", "Animetka"))
        val entries = listOf(title, one.releaseId, "torrent", two.releaseId).map {
            LibraryEntry(it, "Example", "fixture", metadataId = title, bookmarked = it == title)
        }
        val card = libraryTitles(entries, emptyMap()).single()
        assertTrue(card.entry.bookmarked)
        assertEquals(progress, card.progress(listOf(progress)))
        assertTrue(card.canContinue(mapOf(two.releaseId to progress)))
        assertEquals("anime/tv/123/2/3", two.route(3))
    }

    @Test fun movieIsNotAnEpisodeOrAnOfflineTorrent() {
        val film = AnimeSeason("tmdb:movie:73", 1)
        assertNull(episodeNumber(film.path(1)).episode)
        assertEquals("anime/movie/73/1/1", film.route(1))
        assertNull(AnimeSeason.parse("animetka:tmdb:movie:73:2"))
        assertNull(AnimeSeason.parse("animetka:tmdb:tv:73:1?tid=10"))
        assertFalse(TorrentFile(1, film.path(1), 123).video)
        assertTrue(TorrentFile(1, film.path(1), 0, external = true).video)
    }
}
