package dev.mjwatch.playback

import dev.mjwatch.core.segments
import dev.mjwatch.core.AnimeOptions
import dev.mjwatch.core.AnimeVoice
import dev.mjwatch.core.SegmentKind
import dev.mjwatch.core.SkipSegment
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class AnimeStreamTest {
    private val handle = "a".repeat(43)
    private val base = "https://watch.example/mj/"
    private val root = "${base}api/v1/playback/$handle/stream"
    private val view = "00000000-0000-0000-0000-000000000007"
    private val selection = AnimeSelection(15, 720)
    private val stream = AnimeStream(base.toHttpUrl(), handle)
    private val part = "aB_1-".repeat(4) + "Q1"

    @Test fun onlyTheCurrentEpisodeCanLoadManifestAndParts() {
        assertTrue(stream.allowsRoot("$root?file=7", 7))
        assertFalse(stream.allowsRoot("$root?file=7&part=$part", 7))
        val playlist = stream.bind(7, view, selection)
        val child = "$playlist&part=$part"
        assertTrue(stream.allows(playlist))
        assertTrue(stream.allows(child.toHttpUrl()))
        assertFalse(stream.allows(child.replace("file=7", "file=8").toHttpUrl()))
        assertFalse(stream.allows(child.replace("tid=15", "tid=16").toHttpUrl()))
        assertFalse(stream.allows(child.replace("quality=720", "quality=480").toHttpUrl()))
        assertFalse(stream.allows(child.replace(view, view.replace("7", "8")).toHttpUrl()))
        assertFalse(stream.allows("$child&file=7".toHttpUrl()))
        assertFalse(stream.allows("$child&part=$part".toHttpUrl()))
        assertFalse(stream.allows("$playlist&part=".toHttpUrl()))
        assertFalse(stream.allows("$playlist&part=expired%2Ftoken".toHttpUrl()))
        val next = stream.bind(8, view, null)
        assertFalse(stream.allows(child.toHttpUrl()))
        assertTrue(stream.allows("$next&part=$part".toHttpUrl()))
    }

    @Test fun manifestCannotAddressAnotherHostOrManagedEndpoint() {
        val requests = listOf(
            root.replace("https://", "http://"),
            root.replace("watch.example", "other.example"),
            root.replace("watch.example", "watch.example:8443"),
            root.replace("watch.example", "person:password@watch.example"),
            root.replace("/mj/", "/other/"),
            root.replace(handle, "b".repeat(43)),
            root.replace("/stream", "/options"),
        )
        val playlist = stream.bind(7, view, null)
        val query = playlist.encodedQuery
        requests.forEach { assertFalse(stream.allows("$it?$query".toHttpUrl())) }
        assertFalse(stream.allows("$playlist&extra=$part".toHttpUrl()))
        assertFalse(stream.allows("$playlist#fragment".toHttpUrl()))
    }

    @Test fun carriesOnlyAnExactlyVerifiedEpisodeSelection() {
        val options = AnimeOptions(listOf(AnimeVoice(15, "Studio", listOf(720, 480))), 15, 720)
        assertEquals(selection, selection.forEpisode(options))
        assertNull(selection.forEpisode(options.copy(tid = 16)))
        assertNull(selection.forEpisode(options.copy(voices = listOf(AnimeVoice(15, "Studio", listOf(480))))))
        assertNull(selection.forEpisode(null))
    }

    @Test fun skipMarkersComeFromTheSelectedVoiceAndRequireValidBounds() {
        val voice = AnimeVoice(15, "Studio", listOf(720), openingStartMs = 10_000,
            openingEndMs = 90_000, endingStartMs = 1_300_000, endingEndMs = 1_299_000)
        assertEquals(listOf(SkipSegment(SegmentKind.INTRO, 10_000, 90_000)), voice.segments())
        assertTrue(voice.copy(openingStartMs = -1).segments().isEmpty())
    }

    @Test fun preferenceIsScopedToProfileAndTitleAcrossSeasons() {
        val first = animeVoiceKey("viewer", "animetka:tmdb:tv:42:1")
        assertEquals(first, animeVoiceKey("viewer", "animetka:tmdb:tv:42:3"))
        assertFalse(first == animeVoiceKey("viewer", "animetka:tmdb:tv:43:1"))
        assertFalse(first == animeVoiceKey("viewer", "animetka:tmdb:movie:42:1"))
        assertFalse(first == animeVoiceKey("other", "animetka:tmdb:tv:42:1"))
        assertNull(animeVoiceKey("viewer", "torrent"))
    }

    @Test fun missingResolutionDoesNotChangeTheVoice() {
        val chosen = AnimeOptions(listOf(AnimeVoice(22, "Studio", listOf(480,360))), 22, 480)
        assertEquals(AnimeSelection(22,480),chosen.selection(720))
        assertEquals(AnimeSelection(22,360),chosen.selection(360))
    }

    @Test fun legacyServerRestoresOnlyAnAvailableLocalPreference() = runBlocking {
        val voices = listOf(AnimeVoice(11,"Default",listOf(720)), AnimeVoice(22,"Chosen",listOf(480)))
        val current = AnimeOptions(voices,11,720)
        val chosen = AnimeOptions(voices,22,480)
        assertEquals(chosen, current.withLocalVoice(22) { chosen })
        assertEquals(current, current.withLocalVoice(22) { null })
        assertEquals(current, current.withLocalVoice(99) { error("not in this episode") })
        val remote = current.copy(preferredTid = 55)
        assertEquals(remote, remote.withLocalVoice(22) { error("cannot replace a remote choice") })
    }
}
