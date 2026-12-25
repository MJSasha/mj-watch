package dev.mjwatch.core

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SavedAccountTest {
    private val first = Config(managedUrl = "https://a.test", serverId = "one", userId = "me")
    private val other = first.copy(managedUrl = "https://b.test", serverId = "two")

    @Test fun existingAccountAndMatchingNamesOnDifferentServersStayDistinct() {
        val original = decodeAccounts(null).withActive(first)
        assertEquals("me", original.single().name)
        val saved = original.withActive(first, "Анна").withActive(other, "Анна")
        val restored = decodeAccounts(encodeAccounts(saved))
        assertEquals(listOf(other.scope, first.scope), restored.map { it.scope })
        val moved = first.copy(managedUrl = "https://new.test")
        val updated = restored.withActive(moved, "Анна 2")
        assertEquals(listOf(moved.account("Анна 2"), other.account("Анна")), updated)
        val device = Config(demo = true, theme = "dark", releaseSearchMode = ReleaseSearchMode.Strict)
        assertEquals(moved.copy(theme = "dark", releaseSearchMode = ReleaseSearchMode.Strict), updated.first().applyTo(device))
    }

    @Test fun signedOutDemoAndInvalidEntriesNeverBecomeAccounts() {
        assertTrue(decodeAccounts("bad").withActive(Config()).withActive(first.copy(demo = true)).isEmpty())
        val raw = encodeAccounts(listOf(first.account("Анна"), other.account("Михаил")))
        assertEquals(listOf(first.account("Анна")), decodeAccounts(raw.replace("b.test", "name:password@b.test")))
    }
}
