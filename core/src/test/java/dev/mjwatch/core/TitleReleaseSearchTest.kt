package dev.mjwatch.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TitleReleaseSearchTest {
    private val bear = Metadata("tmdb:tv:136315", "Медведь", null, null, kind = "tv", year = 2022, originalTitle = "The Bear")

    @Test fun searchesBothNamesOfASeriesAndKeepsTheirPagesSeparate() = runBlocking {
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
        val initial = TitleReleaseSearch.startSeries(bear, fetch)
        assertEquals(listOf("original", "localized"), initial.result.releases.map { it.id })
        assertEquals("original-page", initial.result.nextCursor)
        val next = initial.loadMore(fetch)
        assertEquals("localized-page", next.result.nextCursor)
        val last = next.loadMore(fetch).result
        assertEquals(listOf("original", "localized", "original-next", "localized-next"), last.releases.map { it.id })
        assertFalse(last.more)
    }

    @Test fun skipsUnrelatedIndexerHitsAndLooksPastTheFirstPage() = runBlocking {
        val unrelated = listOf(
            Release("boonie", "Побег из волшебного измерения / Boonie Bears: The Hidden Protector (2026) WEBRip", "fixture"),
            Release("gummi", "Приключения мишек Гамми / Adventures Of The Gummi Bears (1985-1991) DVDRip", "fixture"),
            Release("man", "Человек, который видел медведя / L'homme qui a vu l'ours (2025) WEB-DL", "fixture"),
            Release("film", "Медведь / The Bear (1988) 1080p", "fixture"),
            Release("another", "The Bear Family S01 1080p", "fixture"),
        )
        val original = Release("episode", "[Group] The.Bear.S03E01.1080p.WEB-DL", "fixture")
        val localized = Release("season", "Медведь / The Bear (2022) (1-3 сезон) WEB-DL", "fixture")
        val fetch: suspend (String, Int, String?) -> SearchResult = { query, page, cursor ->
            when (Triple(query, page, cursor)) {
                Triple("The Bear", 0, null) -> SearchResult(unrelated, more = true, nextCursor = "next")
                Triple("The Bear", 1, "next") -> SearchResult(unrelated + original)
                Triple("Медведь", 0, null) -> SearchResult(unrelated + localized)
                else -> error("Unexpected request: $query, $page, $cursor")
            }
        }
        val result = TitleReleaseSearch.startSeries(bear, fetch).result
        assertEquals(listOf(original, localized), result.releases)
        assertFalse(result.more)
    }

    @Test fun triesThePremiereYearWhenTheTitleQueriesHaveNoMatches() = runBlocking {
        val release = Release("episode", "The Bear (2022) Season 1 WEB-DL", "fixture")
        val result = TitleReleaseSearch.startSeries(bear) { query, _, _ ->
            when (query) {
                "The Bear", "Медведь", "Медведь 2022" -> SearchResult(emptyList())
                "The Bear 2022" -> SearchResult(listOf(release))
                else -> error("Unexpected request: $query")
            }
        }.result
        assertEquals(listOf(release), result.releases)
    }
}
