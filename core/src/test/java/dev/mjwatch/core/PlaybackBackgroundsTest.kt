package dev.mjwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackBackgroundsTest {
    private val base = "https://example.org/watch/api/v1/metadata/images"
    private val backdrop = "$base/w1280/scene.jpg"
    private val original = "$base/original/scene.jpg"
    private val season = "$base/w500/season.jpg"
    private val poster = "$base/w500/poster.jpg"

    @Test fun fullScreenPrefersTitleArtAndKeepsSmallerFilesForRetries() {
        assertEquals(
            listOf(original, backdrop, "$base/original/season.jpg", season, "$base/original/poster.jpg", poster),
            playbackBackgrounds(backdrop, season, poster, 1920, 1080)
        )
    }

    @Test fun portraitNeedsMoreHeightButHdCanReuseTheCardImage() {
        assertEquals(listOf(original, backdrop), playbackBackgrounds(backdrop, null, null, 1080, 1920))
        assertEquals(listOf(backdrop), playbackBackgrounds(backdrop, null, null, 1280, 720))
    }

    @Test fun missingBackdropUsesSeasonThenTitleWithoutDuplicateRequests() {
        assertEquals(listOf(season, poster), playbackBackgrounds(" ", season, poster, 480, 720))
        assertEquals(listOf(original), playbackBackgrounds(original, null, original, 1920, 1080))
        assertEquals(emptyList<String>(), playbackBackgrounds(null, null, null, 1920, 1080))
    }

    @Test fun leavesOtherImageUrlsIntact() {
        val external = "https://example.org/images/w500/scene.jpg"
        val signed = "$poster?size=500"
        assertEquals(listOf(external, signed), playbackBackgrounds(external, null, signed, 1920, 1080))
    }
}
