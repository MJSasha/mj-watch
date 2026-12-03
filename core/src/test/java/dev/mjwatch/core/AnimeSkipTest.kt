package dev.mjwatch.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class AnimeSkipTest {
    @Test fun mappingMustMatchBothTitleIdsAndEpisodeNumbers() {
        val catalogue = JSONObject("""{
            "mappings":{"mal_id":51553,"imdb_id":"tt32550889","themoviedb_id":"196950"},
            "episodes":{"2":{"seasonNumber":1,"episodeNumber":2}}
        }""")
        assertEquals(51553, animeSkipId(catalogue, "196950", "tt32550889", 1, 2))
        assertNull(animeSkipId(catalogue, "196950", "tt32550889", 2, 2))
        assertNull(animeSkipId(catalogue, "196950", "tt32550889", 1, 3))
        assertNull(animeSkipId(catalogue, "196951", "tt32550889", 1, 2))
    }

    @Test fun acceptsMatchingCutAndRejectsDifferentDurationOrInvalidIntervals() {
        val response = JSONObject("""{
            "found":true,
            "results":[
                {"skipType":"op","episodeLength":1420.076,"interval":{"startTime":58,"endTime":147}},
                {"skipType":"ed","episodeLength":1420,"interval":{"startTime":1325,"endTime":1415}},
                {"skipType":"ed","episodeLength":1420,"interval":{"startTime":1325,"endTime":1430}},
                {"skipType":"op","episodeLength":0,"interval":{"startTime":58,"endTime":147}}
            ]
        }""")
        assertEquals(listOf(
            SkipSegment(SegmentKind.INTRO, 58_000, 147_000),
            SkipSegment(SegmentKind.OUTRO, 1_325_000, 1_415_000),
        ), parseAnimeSkipSegments(response, 1_421_000))
        assertEquals(emptyList<SkipSegment>(), parseAnimeSkipSegments(response, 1_425_000))
    }
}
