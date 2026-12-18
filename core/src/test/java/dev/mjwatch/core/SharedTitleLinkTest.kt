package dev.mjwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedTitleLinkTest {
    @Test fun catalogTitleRoundTripsThroughBothRoutes() {
        val shared = SharedTitle("Три & два #1 🎬", "tmdb:tv:123", 2025)
        val link = sharedTitleLink(shared.title, shared.id, shared.year)
        assertTrue(isSharedTitleLink(link))
        assertEquals(shared, decodeSharedTitleLink(link))
        assertEquals("tv", decodeSharedTitleLink(link)?.kind)
        assertEquals(shared, decodeSharedTitleLink("mjwatch://title/#${link.substringAfter('#')}"))
    }

    @Test fun releaseLinksShareOnlyTheSearchTitle() {
        val link = sharedTitleLink("Тихая орбита", "https://server.example/private.torrent?token=value", null)
        assertFalse(link.contains("server"))
        assertEquals(SharedTitle("Тихая орбита"), decodeSharedTitleLink(link))
    }

    @Test fun rejectsDuplicateFieldsAndForeignRoutes() {
        val page = "https://$INVITATION_HOST/mj-watch/title/"
        assertNull(decodeSharedTitleLink("$page#v=1&t=a&t=b"))
        assertNull(decodeSharedTitleLink("$page#v=1&t=title&id=tmdb:tv:0"))
        assertNull(decodeSharedTitleLink("$page#v=1&t=title&y=10000"))
        assertNull(decodeSharedTitleLink("$page#v=1&t=one%0Atwo"))
        assertFalse(isSharedTitleLink("https://example.org/mj-watch/title/#v=1&t=title"))
        assertFalse(isSharedTitleLink("https://$INVITATION_HOST/mj-watch/join/#v=1&t=title"))
    }
}
