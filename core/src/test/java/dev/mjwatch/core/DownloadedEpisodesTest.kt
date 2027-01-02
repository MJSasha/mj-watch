package dev.mjwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadedEpisodesTest {
    private val selected = OfflineDownload("a", "pack", "Высота", "tmdb:tv:97351", 3, "track.mp4",
        "key", 2, 9, 200, 200, OfflineState.READY, null, "720p · Север")

    @Test fun oneReadyCopyPerEpisodePreservesTheSelectedVariantAcrossSeasonsAndGaps() {
        val next = selected.copy(id = "b", episode = 11)
        val previous = selected.copy(id = "c", releaseId = "other", season = 1)
        val rows = listOf(next.copy(id = "d", quality = "720p · Юг"), next,
            selected.copy(id = "e"), selected.copy(id = "f", episode = 10, state = OfflineState.DOWNLOADING),
            selected, previous, selected.copy(id = "g", episode = null))
        assertEquals(listOf(previous, selected, next), downloadedEpisodes(rows, selected))
    }

    @Test fun voiceMarkersWinAndMissingKindsComeFromTheCatalogue() {
        val intro = SkipSegment(SegmentKind.INTRO, 100, 7100)
        val credits = SkipSegment(SegmentKind.OUTRO, 12000, 19000)
        assertEquals(listOf(intro, credits),
            listOf(intro).withFallbackSegments(listOf(intro.copy(startMs = 300), credits)))
    }

    @Test fun titleStartsTheFirstDownloadOrResumesWithoutSkippingMissingEpisodes() {
        val first = selected.copy(id = "earlier", episode = 3, contentKey = "earlier")
        val next = selected.copy(id = "next", episode = 10, contentKey = "next")
        val progress = Progress(selected.contentKey, selected.releaseId, selected.fileId, selected.path, 100, 200, 1, false)
        val episodes = downloadedEpisodes(listOf(next, selected, first))
        assertEquals(first, episodes.episodeToPlay(null))
        assertEquals(selected, episodes.episodeToPlay(progress))
        assertEquals(next, episodes.episodeToPlay(progress.copy(completed = true)))
        assertNull(episodes.episodeToPlay(progress.copy(key = "earlier", completed = true)))
        assertNull(episodes.episodeToPlay(progress.copy(key = "stream")))
    }
}
