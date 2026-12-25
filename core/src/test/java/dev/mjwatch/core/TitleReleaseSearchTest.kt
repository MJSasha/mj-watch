package dev.mjwatch.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleReleaseSearchTest {
    private val bear = Metadata("tmdb:tv:136315", "Медведь", null, null, kind = "tv", year = 2022, originalTitle = "The Bear")

    @Test fun automaticSearchConsumesEveryPageAndKeepsResultsFromHealthyQueries() = runBlocking {
        val movie = Metadata("tmdb:movie:1", "Shrek", null, null, year = 2001)
        fun release(id: String, seeds: Int) = Release(id, "Shrek (2001) 1080p", "fixture", seeds = seeds)
        val fetch: suspend (String, Int, String?) -> SearchResult = { query, page, _ ->
            when (query to page) {
                "Shrek 2001" to 0 -> SearchResult(listOf(release("a", 1), release("b", 2), release("c", 3)), more = true)
                "Shrek" to 0 -> SearchResult(listOf(release("broad", 5)), more = true)
                "Shrek" to 1 -> SearchResult(listOf(release("best", 50)))
                "Shrek 2001" to 1 -> SearchResult(emptyList(), failures = listOf("Fixture unavailable"))
                else -> error("Unexpected request: $query/$page")
            }
        }
        var search = TitleReleaseSearch.start(movie, ReleaseSearchMode.Balanced, includeBroadMovieSearch = true, fetch = fetch)
        while (search.result.more) search = search.loadMore(fetch, continueAfterFailure = true)
        assertEquals(listOf("best", "broad", "c", "b", "a"), search.result.releases.map { it.id })
        assertEquals(listOf("Fixture unavailable"), search.result.failures)
    }

    @Test fun automaticEpisodeSelectionUsesTheRequestedSeasonAndEpisode() {
        val release = Release("pack", "The Bear S01-S02", "fixture")
        val wrongSeason = TorrentFile(8, "S02E01.mkv", 99)
        val wrongEpisode = TorrentFile(9, "S01E02.mkv", 80)
        val right = TorrentFile(5, "S01E01.mkv", 42)
        assertEquals(right, automaticPlaybackFile(listOf(wrongSeason, wrongEpisode, right), release, 1, 1, false))
        assertEquals(null, automaticPlaybackFile(listOf(wrongSeason, wrongEpisode), release, 1, 1, false))
    }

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
        val initial = TitleReleaseSearch.startSeries(bear, fetch = fetch)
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
        val result = TitleReleaseSearch.startSeries(bear, fetch = fetch).result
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

    @Test fun seriesConfidenceAcrossTrackerNamingConventions() {
        val balanced = SeriesReleaseMatcher(bear)
        val strict = SeriesReleaseMatcher(bear, strict = true)
        val confirmed = listOf(
            "The.Bear.S03E01.1080p", "[Group] The Bear US S03", "The Bear UK 3x01",
            "The Bear Season 2", "The Bear E01", "The Bear (2022) WEB-DL",
            "The Bear (2025) S04", "Медведь (2022)", "Медведь, сезон 2", "Медведь (1–4 сезоны)",
            "Медведь серия 7", "Медведь эпизод 4", "Медведь / The Bear [S01E01E02]",
        )
        val uncertain = listOf("Медведь", "The Bear", "Медведь 1080p", "The.Bear.WEB-DL", "The Bear Complete Series")
        val unrelated = listOf(
            "The.Bear.Family.S01", "Boonie Bears: The Hidden Protector", "Человек, который видел медведя",
            "Медведь / The Bear (1988) 1080p", "The Bear (1988) S01", "The Bear (2025) WEB-DL",
            "The Bear Completely Unrelated", "Polar Bear S01", "The Bear US Edition Story",
        )
        for (title in confirmed) {
            val release = Release(title, title, "fixture")
            assertTrue(title, balanced.matches(release))
            assertTrue(title, strict.matches(release))
        }
        for (title in uncertain) {
            val release = Release(title, title, "fixture")
            assertTrue(title, balanced.matches(release))
            assertFalse(title, strict.matches(release))
        }
        for (title in unrelated) {
            val release = Release(title, title, "fixture")
            assertFalse(title, balanced.matches(release))
            assertFalse(title, strict.matches(release))
        }
        assertFalse(strict.matches(Release("game", "The Bear S01", "fixture", categories = setOf(4050))))
        assertTrue(SeriesReleaseMatcher(bear.copy(title = "Nip/Tuck", originalTitle = null), strict = true)
            .matches(Release("slash", "Nip/Tuck S01", "fixture")))
    }

    @Test fun balancedSeriesSearchKeepsSeasonPacksWithSeparateTitleAndSeasonSegments() = runBlocking {
        val series = Metadata("alchemy", "Алхимия душ", null, null, kind = "tv", year = 2022, originalTitle = "환혼")
        val firstSeason = Release("first", "Алхимия душ / Hwanhon / Alchemy of Souls / S1E1-20 of 20 (2022) WEB-DL [H.264/1080p] SOFTBOX",
            "NoNaMe Club", seeds = 6, categories = setOf(5000, 100922))
        val secondSeason = Release("second", "Алхимия душ: Свет и тень / Alchemy of Souls: Light and Shadow / S2E1-10 of 10 (2022) WEB-DL [H.264/1080p] Softbox",
            "NoNaMe Club", seeds = 3, categories = setOf(5000, 100922))
        val unrelated = listOf(
            Release("soundtrack", "OST - Алхимия душ / Alchemy of Souls [2CD] (2022) MP3", "RuTor"),
            Release("other", "Алхимия душевной жизни / S01", "fixture"),
            Release("no-season", "Алхимия душ: Свет и тень / 1080p", "fixture"),
        )

        val result = TitleReleaseSearch.start(series, ReleaseSearchMode.Balanced) { query, _, _ ->
            SearchResult(if (query == series.title) unrelated + secondSeason + firstSeason else emptyList())
        }.result
        assertEquals(listOf(firstSeason, secondSeason), result.releases)
        assertEquals(listOf(firstSeason), SeriesReleaseMatcher(series, strict = true).rank(result.releases))
        assertEquals(result.releases, result.releases.filter(ReleaseFilter(voice = "SoftBox")::matches))
        assertEquals(setOf("High Hopes", "Green Tea", "DubLikTV"),
            releaseVoices("Алхимия душ / S1E1-20 WEB-DL High Hopes, Green Tea, DublikTV"))
    }

    @Test fun seriesSearchRecognizesSeasonAndEpisodeDetailsAcrossAnimeAliases() = runBlocking {
        val series = Metadata("anime", "Великая небесная стена", null, null, kind = "tv",
            year = 2023, originalTitle = "天国大魔境")
        val videos = listOf(
            Release("tv", "Иллюзия рая / Tengoku Daimakyou / Heavenly Delusion / Великая небесная стена [TV] E13 of 13 [RUS(int), JAP] [2023, WEBRip]",
                "RuTracker.org", seeds = 118, categories = setOf(5070, 101105)),
            Release("season", "Великая небесная стена / Иллюзия рая / Tengoku Daimakyou [S01] (2023) BDRip-HEVC 1080p | D, L",
                "RuTor", seeds = 14, categories = setOf(8000, 100003)),
            Release("pack", "Tengoku Daimakyou / Великая небесная стена (13 из 13) Complete [1080p]",
                "AnimeLayer", seeds = 13),
            Release("first", "Великая небесная стена | Иллюзия рая | Tengoku Daimakyou | Heavenly Delusion [2023, TV, 13 из 13] WEBRip 1080p",
                "NoNaMe Club", seeds = 6),
            Release("last", "Tengoku Daimakyou | Heavenly Delusion | Великая небесная стена [2023, TV, 13 эп.] WEBRip 720p",
                "NoNaMe Club", seeds = 3),
        )
        val audio = Release("audio", "Иллюзия рая / Tengoku Daimakyou / Heavenly Delusion / Великая небесная стена [TV] [13 из 13] [2023, AC3/DD]",
            "RuTracker.org", categories = setOf(3000, 100809))
        val result = TitleReleaseSearch.start(series, ReleaseSearchMode.Balanced) { query, _, _ ->
            when (query) {
                series.title -> SearchResult(videos.reversed() + audio)
                series.originalTitle -> SearchResult(emptyList())
                else -> error("Unexpected fallback: $query")
            }
        }.result
        assertEquals(videos.map { it.id }, result.releases.map { it.id })
        val strict = SeriesReleaseMatcher(series, strict = true)
        assertEquals(videos, strict.rank(videos + audio))
        assertTrue(strict.matches(audio.copy(categories = setOf(5070, 3000))))
    }

    @Test fun aliasMatchingRequiresAnExactTitleAndSeriesEvidence() {
        val matcher = SeriesReleaseMatcher(bear)
        listOf(
            "Медведь / Другой фильм [1988, TV, 13 из 13]",
            "Медведь / Another title [S01] (1988)",
            "The Bear [S01] (1988)",
            "Медведь / Другой фильм (2025) WEBRip 1080p",
            "Медведь в лесу / Forest Bear [S01] (2023)",
            "Белый медведь | Polar Bear [2023, TV, 13 эп.]",
            "Медведь / Another title [TV] OST",
            "Another title [S01] | Медведь | 1080p",
        ).forEach { title -> assertFalse(title, matcher.matches(Release(title, title, "fixture"))) }
    }

    @Test fun modesRankUnconfirmedSearchResultsOrPassThemThrough() = runBlocking {
        val uncertain = Release("uncertain", "Медведь 1080p", "fixture")
        val unrelated = Release("other", "Boonie Bears S01", "fixture")
        val confirmed = Release("confirmed", "The Bear US S03", "fixture", hash = "hash")
        val sameHash = confirmed.copy(id = "another-tracker")
        val provider = listOf(uncertain, unrelated, confirmed)
        val balanced = TitleReleaseSearch.start(bear, ReleaseSearchMode.Balanced) { _, _, _ -> SearchResult(provider) }
        assertEquals(listOf(confirmed, uncertain), balanced.result.releases)
        val strict = TitleReleaseSearch.start(bear, ReleaseSearchMode.Strict) { _, _, _ -> SearchResult(provider) }
        assertEquals(listOf(confirmed), strict.result.releases)
        val requests = mutableListOf<Triple<String, Int, String?>>()
        val fetch: suspend (String, Int, String?) -> SearchResult = { query, page, cursor ->
            requests += Triple(query, page, cursor)
            if (page == 0) SearchResult(provider, more = true, nextCursor = "next")
            else SearchResult(listOf(confirmed, sameHash))
        }
        val raw = TitleReleaseSearch.start(bear, ReleaseSearchMode.Raw, fetch = fetch)
        assertEquals(provider, raw.result.releases)
        assertEquals(provider + sameHash, raw.loadMore(fetch).result.releases)
        assertEquals(listOf(Triple("Медведь", 0, null), Triple("Медведь", 1, "next")), requests)
        assertEquals(provider, TitleReleaseSearch.start(bear.copy(kind = "movie"), ReleaseSearchMode.Raw) { query, _, _ ->
            assertEquals("Медведь", query)
            SearchResult(provider)
        }.result.releases)
    }

    @Test fun manualSearchUsesWordBoundariesAndRawModeKeepsIndexerOrder() {
        val wrong = Release("wrong", "Boonie Bears", "fixture")
        val exact = Release("exact", "The.Bear.S03", "fixture")
        val partial = Release("partial", "The.Bears", "fixture")
        val provider = listOf(wrong, exact, partial)
        assertEquals(provider, rankReleaseQuery("The Bear", ReleaseSearchMode.Raw, provider))
        assertEquals(listOf(exact, wrong, partial), rankReleaseQuery(" the BEAR ", ReleaseSearchMode.Balanced, provider))
        assertEquals(listOf(exact), rankReleaseQuery("The Bear", ReleaseSearchMode.Strict, provider))
    }

    @Test fun strictModeKeepsMatchingMovieYearAndRejectsCollections() = runBlocking {
        val movie = Metadata("film", "Фильм", null, null, year = 2022)
        val exact = Release("exact", "Фильм (2022) WEB-DL", "fixture")
        val yearless = Release("yearless", "Фильм 1080p", "fixture")
        val collection = Release("collection", "Фильм (2022–2025) WEB-DL", "fixture")
        val provider = listOf(yearless, collection, exact)
        val strict = TitleReleaseSearch.start(movie, ReleaseSearchMode.Strict) { _, _, _ -> SearchResult(provider) }
        val balanced = TitleReleaseSearch.start(movie, ReleaseSearchMode.Balanced) { _, _, _ -> SearchResult(provider) }
        assertEquals(listOf(exact), strict.result.releases)
        assertEquals(listOf(exact, yearless, collection), balanced.result.releases)
    }
}
