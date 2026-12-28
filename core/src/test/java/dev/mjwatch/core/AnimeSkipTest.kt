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
    @Test fun blackCloverNineAcceptsOnlyTheRecapForThisCut() {
        val response = JSONObject("""{"found":true,"results":[
            {"skipType":"op","episodeLength":1432.12,"interval":{"startTime":152.62,"endTime":245.62}},
            {"skipType":"ed","episodeLength":1432.12,"interval":{"startTime":1299.789,"endTime":1432}},
            {"skipType":"recap","episodeLength":1433.766,"interval":{"startTime":4.92,"endTime":146}}
        ]}""")
        val recap = SkipSegment(SegmentKind.RECAP, 4_920, 146_000)
        assertEquals(listOf(recap), parseAnimeSkipSegments(response, 1_435_000))
        val intro = SkipSegment(SegmentKind.INTRO, 142_000, 232_000)
        assertEquals(listOf(recap.copy(endMs = intro.startMs), intro),
            trimOverlappingSegments(listOf(intro, recap)))
    }

    @Test fun blackCloverOvaCollisionIsLimitedToTheOriginalTvRun() {
        val ova = JSONObject("""{
            "mappings":{"mal_id":33950,"type":"OVA","imdb_id":"tt7441658","themoviedb_id":"73223"},
            "episodes":{"1":{"seasonNumber":0,"episodeNumber":1}}
        }""")
        for (episode in listOf(1, 6, 170)) {
            assertEquals(34572, animeSkipId(ova, "73223", "tt7441658", 1, episode))
        }
        assertNull(animeSkipId(ova, "73223", "tt7441658", 1, 171))
        assertNull(animeSkipId(ova, "73223", "tt7441658", 2, 6))
        assertNull(animeSkipId(ova, "73223", "tt7441659", 1, 6))
        ova.getJSONObject("mappings").put("mal_id", 33951)
        assertNull(animeSkipId(ova, "73223", "tt7441658", 1, 6))
    }

    @Test fun approximateMarkersKeepConfidenceAndDurationChecks() {
        val response = JSONObject("""{"segments":{
            "intro":{"start_ms":123900,"end_ms":213900,"match":"agnostic","confidence":0.75},
            "outro":{"start_ms":1298900,"end_ms":1388800,"match":"agnostic","confidence":0.75},
            "recap":{"start_ms":0,"end_ms":90000,"match":"agnostic","confidence":0.69},
            "preview":{"start_ms":1390000,"end_ms":1450000,"match":"agnostic","confidence":0.8}
        }}""")
        assertEquals(listOf(
            SkipSegment(SegmentKind.INTRO, 123_900, 213_900, approximate = true),
            SkipSegment(SegmentKind.OUTRO, 1_298_900, 1_388_800, approximate = true),
        ), parseSkipSegments(response, 1_435_000))
    }

    @Test fun approximatePreviewMakesTheTrimmedCreditsApproximate() {
        val response = JSONObject("""{"segments":{
            "outro":{"start_ms":1298900,"end_ms":1435000,"match":"exact","confidence":1},
            "preview":{"start_ms":1390000,"end_ms":1435000,"match":"agnostic","confidence":0.75}
        }}""")
        assertEquals(SkipSegment(SegmentKind.OUTRO, 1_298_900, 1_390_000, approximate = true),
            parseSkipSegments(response, 1_435_000).first())
    }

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
