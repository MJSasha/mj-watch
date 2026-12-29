package dev.mjwatch.core

import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk=[35],manifest=org.robolectric.annotation.Config.NONE)
class IssueRegressionsTest {
    @Test fun seasonFilterDoesNotTreatEpisodeCountsAsMoreSeasons() {
        for(title in listOf("Сериал (1-3 сезоны: 1-24 серии из 24) 1080p", "Show [1–3 сезон: 1–10 серии]", "Show S01-S03 seasons: 1-24 episodes")) {
            assertEquals(title,setOf(1,2,3),seasonNumbers(title))
            assertFalse(title,ReleaseFilter(season=24).matches(Release("fixture",title,"fixture")))
        }
        assertEquals(setOf(2),seasonNumbers("Сериал (2 сезон: 1-16 серии из 16)"))
        assertEquals(setOf(1,2,3),seasonNumbers("Сезоны: 1-3, серии: 1-24"))
        assertEquals(setOf(1),seasonNumbers("Show 2026 Season 1: episodes 1-24"))
    }
    @Test fun releaseFiltersRecognizePacksVoicesAndQualityAliases() {
        val pack=Release("a","Сериал S01-S03 4K LostFilm, NewStudio MVO","fixture")
        assertEquals("2160p",pack.resolution)
        assertEquals(setOf(1,2,3),seasonNumbers(pack.title))
        assertEquals(setOf(1,2,3),seasonNumbers("Сезоны: 1-3 / Series"))
        assertEquals(setOf(2),seasonNumbers("2 сезон"))
        assertEquals(setOf(1,3),seasonNumbers("S01, S03"))
        assertEquals(setOf(2),seasonNumbers("Show 2x03"))
        assertTrue(ReleaseFilter("2160p",2,"LostFilm").matches(pack))
        assertFalse(ReleaseFilter("1080p",2,"LostFilm").matches(pack))
        assertFalse(ReleaseFilter(season=4).matches(pack))
        assertFalse(ReleaseFilter(voice="Дубляж").matches(pack))
        assertEquals(setOf("Дубляж","HDrezka"),releaseVoices("[DUB, HDRezka Studio]"))
        assertTrue(seasonNumbers("Film 2026 1920x1080").isEmpty())
        assertEquals("Не указано",Release("b","Film 2026","fixture").resolution)
        assertEquals("1080p",Release("c","Film 1080P","fixture").resolution)
        assertEquals("2160p",Release("d","Film UHD","fixture").resolution)
    }
    @Test fun episodesSortNumericallyAndKeepServerFileIds() {
        val files=listOf(TorrentFile(88,"Season 2/10.mkv",1),TorrentFile(17,"Season 2/2.mkv",1),
            TorrentFile(4,"Show.S01E09.mkv",1),TorrentFile(3,"Сезон 1/Серия 02.mp4",1))
        assertEquals(listOf(3,4,17,88),sortedVideoFiles(files).map {it.serverFileId})
        assertEquals(EpisodeNumber(1,2),episodeNumber(files.last().path))
        assertEquals(EpisodeNumber(2,3),episodeNumber("Show.2x03.mkv"))
        assertEquals(EpisodeNumber(null,null),episodeNumber("Movie.2026.mkv"))
        assertEquals(EpisodeNumber(2,10),episodeNumber("Show S01-S03/Season 2/10.mkv"))
        assertEquals(EpisodeNumber(1,10),episodeNumber("Show S01E01-E10/10.mkv"))
    }
    @Test fun animeEpisodeNumbersAfterTheTitleInheritTheReleaseSeason() {
        val files = listOf(2, 1).map { episode ->
            val number = episode.toString().padStart(2, '0')
            TorrentFile(episode, "Shangri-La Frontier/Shangri-La Frontier - $number [BDRip 1080p HEVC 10bits FLAC].mkv", 10)
        }
        val sorted = sortedVideoFiles(files)
        assertEquals(listOf(1, 2), sorted.map { episodeNumber(it.path).episode })
        assertEquals(sorted, seasonDownloadFiles(sorted, "Фронтир Шангри-ла (S1) [BDRip]", 1))
        assertEquals(sorted.last(), nextEpisodeFile(sorted, sorted.first().path))
        assertEquals(EpisodeNumber(null, 3), episodeNumber("Anime - 03v2 [1920x1080].mkv"))
        assertEquals(EpisodeNumber(null, null), episodeNumber("Movie - 2026 [1080p].mkv"))
    }
    @Test fun bracketedAnimeEpisodesAreSharedByTheQueueAndMarkerLookup() {
        fun file(number: String) = TorrentFile(number.toInt(),
            "Mashle - AniLibria.TV [WEBRip 1080p]/Mashle_[$number]_[AniLibria_TV]_[WEBRip_1080p].mkv", 10)
        val fourth = file("04")
        val fifth = file("05")
        assertEquals(EpisodeNumber(null, 4), episodeNumber(fourth.path))
        assertEquals(4, animeEpisodeNumber(fourth.path))
        assertEquals(fifth, nextEpisodeFile(listOf(fifth, fourth), fourth.path))
        assertEquals(EpisodeNumber(2, 103), episodeNumber("S02/Anime [103v2] [1080p].mkv"))
        assertEquals(EpisodeNumber(1, 3), episodeNumber("Anime_S01E03_[04].mkv"))
        for (name in listOf("Movie_[2026]", "Movie_[720]", "Movie_[1080p]", "Movie_[10bit]",
            "Anime_[01-12]", "Anime_[04]/Feature")) {
            assertEquals(name, EpisodeNumber(null, null), episodeNumber("$name.mkv"))
            assertNull(name, animeEpisodeNumber("$name.mkv"))
        }
    }
    @Test fun firstPartOfAnAnimeSeasonRecognizesTheEpisodeAfterThePartNumber() {
        val fifth = TorrentFile(12, "Sakamoto Days TV-1 Part 1 05.mkv", 10)
        val sixth = TorrentFile(30, "Sakamoto Days TV-1 Part 1 06.mkv", 10)
        assertEquals(EpisodeNumber(1, 6), episodeNumber(sixth.path))
        assertEquals(sixth, nextEpisodeFile(listOf(sixth, fifth), fifth.path))
        assertEquals(EpisodeNumber(null, null), episodeNumber("Sakamoto Days TV-1 Part 2 06.mkv"))
        assertEquals(EpisodeNumber(null, null), episodeNumber("Sakamoto Days TV-1 Part 1.mkv"))
    }
    @Test fun historyGroupsReleasesUnderFilmAndKeepsLatestProgress() {
        val film=Metadata("tmdb:movie:7","Фильм","poster","Описание")
        val records=listOf(LibraryEntry(film.id,film.title,"TMDB",1,metadataId=film.id),
            LibraryEntry("a","Film 1080p LostFilm","tracker",2,metadataId=film.id),
            LibraryEntry("b","Film UHD","tracker",3,true,metadataId=film.id))
        val title=libraryTitles(records,mapOf(film.id to film)).single()
        assertEquals(film,title.metadata);assertEquals("Фильм",title.entry.title)
        assertEquals(3L,title.entry.openedAt);assertTrue(title.entry.bookmarked)
        assertEquals(setOf(film.id,"a","b"),title.releaseIds)
        assertEquals("b",title.progress(listOf(Progress("a","a",17,"a",100,null,1,false),
            Progress("b","b",88,"b",200,null,2,false)))?.releaseId)
        assertEquals(1,libraryTitles(records,emptyMap()).size)
        assertEquals("Фильм",libraryTitles(records,emptyMap()).single().entry.title)
        assertEquals(2,libraryTitles(records+LibraryEntry("unknown","Без каталога","tracker",4),emptyMap()).size)
    }
    @Test fun watchLaterUsesTheFirstActiveBookmarkAcrossReleases() {
        val entries = listOf(
            LibraryEntry("film", "Film", "TMDB", 50, metadataId="film"),
            LibraryEntry("later", "Film UHD", "tracker", 100, true, metadataId="film", bookmarkOrder=3),
            LibraryEntry("other", "Other", "TMDB", 200, true, bookmarkOrder=2),
            LibraryEntry("first", "Film HD", "tracker", 10, true, metadataId="film", bookmarkOrder=1),
        )
        val titles = libraryTitles(entries, emptyMap())
        assertEquals(listOf("other", "film"), titles.map { it.key })
        assertEquals(listOf("film", "other"), titles.watchLaterTitles().map { it.key })
        assertEquals(listOf("other", "film"), libraryTitles(entries.dropLast(1), emptyMap()).watchLaterTitles().map { it.key })
    }
    @Test fun completedEpisodeRemainsInContinueWatchingBeforeNextEpisodeStarts() {
        val seriesId = "tmdb:tv:42"
        val seriesEntry = LibraryEntry("release", "Series", "tracker", 1, metadataId = seriesId)
        val completed = Progress("episode-2", "release", 2, "Show.S01E02.mkv", 1000, 1000, 2, true)
        val positions = mapOf(completed.releaseId to completed)
        val series = libraryTitles(listOf(seriesEntry), emptyMap()).single()
        val rawSeries = libraryTitles(listOf(seriesEntry.copy(metadataId = null)), emptyMap()).single()
        val movie = libraryTitles(listOf(seriesEntry.copy(metadataId = "tmdb:movie:42")), emptyMap()).single()

        assertTrue(series.canContinue(positions))
        assertTrue(rawSeries.canContinue(positions))
        assertFalse(movie.canContinue(positions))
        assertFalse(completed.canResume)
        assertTrue(movie.canContinue(mapOf(completed.releaseId to completed.copy(completed = false))))
    }
    @Test fun continuingAfterAnEpisodeSkipsSamplesAndDuplicateVersions() {
        val files = listOf(
            TorrentFile(1, "Show.S01E02.mkv", 10),
            TorrentFile(2, "Show.S01E02.alternate.mkv", 10),
            TorrentFile(3, "Show.S01E03.sample.mkv", 10),
            TorrentFile(4, "Show.S02E01.mkv", 10)
        )
        assertEquals(4, nextEpisodeFile(files, files.first().path)?.serverFileId)
        assertNull(nextEpisodeFile(files, files.last().path))
    }
    @Test fun syncedProgressReconstructsReleaseWithoutPrivateUrls() {
        val hash="08ada5a7a6183aae1e09d831df6748d566095a10"
        val path="Season 2/Show.S02E03.mkv"
        val saved=Progress(contentKey(hash,path,12345),"release",17,path,4000,12000,1,false)
        val release=saved.resumeRelease("Show","History")!!
        assertEquals(saved.releaseId,release.id)
        assertEquals("magnet:?xt=urn:btih:$hash",release.magnet)
        assertEquals(hash,release.hash)
        assertNull(saved.copy(key="release|$path").resumeRelease("Show","History"))
        assertNull(saved.copy(path="different.mkv").resumeRelease("Show","History"))
        assertNull(saved.copy(key="$hash|$path|-1").resumeRelease("Show","History"))
    }
    @Test fun historyEpisodeLabelUsesSavedFile() {
        fun label(path:String)=Progress("key","release",1,path,1000,2000,1,false).episodeLabel()
        assertEquals("Сезон 2 · Серия 3",label("Show.S02E03.mkv"))
        assertEquals("Сезон 2 · Серия 10",label("Season 2/10.mkv"))
        assertEquals("Серия 7",label("Серия 07.mp4"))
        assertNull(label("Movie.2026.mkv"))
    }
    @Test fun searchModeDraftCannotChangeServerOrAccount() {
        val current=Config(managedUrl="https://watch.example",serverId="server",userId="viewer")
        val draft=Config(demo=true,releaseSearchMode=ReleaseSearchMode.Raw)
        val saved=current.withSearchSettings(draft)
        assertEquals(current.copy(releaseSearchMode=ReleaseSearchMode.Raw),saved)
        assertEquals(saved,decodeConfig(encodeConfig(saved)))
    }
}
