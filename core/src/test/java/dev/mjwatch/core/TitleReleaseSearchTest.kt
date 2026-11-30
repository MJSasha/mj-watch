package dev.mjwatch.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TitleReleaseSearchTest {
    @Test fun searchesBothNamesOfASeriesAndKeepsTheirPagesSeparate() = runBlocking {
        val series = Metadata("tmdb:tv:136315", "Медведь", null, null, kind = "tv", year = 2022, originalTitle = "The Bear")
        val original = Release("original", "The.Bear.S03.1080p.WEB-DL", "fixture", hash = "shared")
        val localized = Release("localized", "Медведь (4 сезон) WEB-DL 1080p", "fixture")
        val fetch: suspend (String, Int, String?) -> SearchResult = { query, page, cursor ->
            when (Triple(query, page, cursor)) {
                Triple("The Bear", 0, null) -> SearchResult(listOf(original), more = true, nextCursor = "original-page")
                Triple("Медведь", 0, null) -> SearchResult(
                    listOf(original.copy(id = "duplicate"), localized), more = true, nextCursor = "localized-page")
                Triple("The Bear", 1, "original-page") -> SearchResult(
                    listOf(Release("original-next", "The.Bear.S02.1080p.WEB-DL", "fixture")))
                Triple("Медведь", 1, "localized-page") -> SearchResult(
                    listOf(Release("localized-next", "Медведь (1 сезон) WEB-DL 1080p", "fixture")))
                else -> error("Unexpected request: $query, $page, $cursor")
            }
        }
        val initial = TitleReleaseSearch.startSeries(series, fetch)
        assertEquals(listOf("original", "localized"), initial.result.releases.map { it.id })
        assertEquals("original-page", initial.result.nextCursor)
        val next = initial.loadMore(fetch)
        assertEquals("localized-page", next.result.nextCursor)
        val last = next.loadMore(fetch).result
        assertEquals(listOf("original", "localized", "original-next", "localized-next"), last.releases.map { it.id })
        assertFalse(last.more)
    }
}
