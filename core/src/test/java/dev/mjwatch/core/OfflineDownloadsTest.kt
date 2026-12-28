package dev.mjwatch.core

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class OfflineDownloadsTest {
    @Test fun seasonLookupsAreBoundedAndNeverReadAnotherProfile() = runBlocking {
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), OfflineDatabase::class.java
        ).setQueryCallback({ sql, _ ->
            if (sql.startsWith("SELECT", ignoreCase = true) && sql.contains("FROM downloads", ignoreCase = true))
                reads.incrementAndGet()
        }, java.util.concurrent.Executor { it.run() }).build()
        try {
            val dao = db.downloads()
            val row = OfflineDownload("1", "show", "Series", null, 1, "01.mp4", "key", 1, 1, 0, 100, OfflineState.QUEUED, null)
            dao.put(listOf(
                OfflineRecord(row, "alice", "https://mj.example", "handle", 0),
                OfflineRecord(row.copy(id = "2"), "bob", "https://mj.example", "handle", 0),
                OfflineRecord(row.copy(id = "1200"), "alice", "https://mj.example", "handle", 0)
            ))
            val ids = (1..1200).map(Int::toString)
            reads.set(0)
            val batch = dao.recordsById("alice", ids + ids)
            assertEquals(setOf("1", "1200"), batch.keys)
            assertEquals(2, reads.get())
            assertTrue(dao.recordsById("alice", emptyList()).isEmpty())
            assertEquals(2, reads.get())
        } finally { db.close() }
    }

    @Test fun managedPosterKeepsOnlyTheImagePathAfterServerMigration() {
        val config = Config(managedUrl = "https://new.example:8443",serverId="a",userId="b")
        assertEquals("w500/series.jpg", offlinePosterPath(config,
            "https://old.example/api/v1/metadata/images/w500/series.jpg"))
        assertNull(offlinePosterPath(config, "https://old.example/api/v1/metadata/tv/12"))
        assertNull(offlinePosterPath(config, "https://old.example/api/v1/metadata/images/w500/series.jpg?token=value"))
        assertNull(offlinePosterPath(Config(), "https://old.example/t/p/w500/series.jpg"))
    }

    @Test fun seasonQueuesOnlyItsVideosAndKeepsExistingItems() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val config = Config(managedUrl="https://server.example", serverId="server", userId="user")
        Settings(app).save(config)
        val store = OfflineDownloads.get(app)
        val hash = "2".repeat(40)
        val release = Release("season", "Сериал Season 2", "Тест", hash)
        val first = TorrentFile(1, "Сериал/01.mp4", 100)
        val second = TorrentFile(2, "Сериал/S02E02.mkv", 200)
        val handle = TorrentHandle(hash, listOf(first, second, TorrentFile(3, "Сериал/sample/S02E03.mp4", 20),
            TorrentFile(4, "Сериал/S02E03.srt", 20)), hash)
        val existing = store.enqueue(config, release, handle, first, season = 2)
        val ids = store.enqueueSeason(config, release, handle, 2)
        assertEquals(existing, ids.first())
        assertEquals(listOf(1, 2), store.observe(config).first().mapNotNull { it.episode }.sorted())
        assertTrue(store.observe(config, readyOnly = true).first().isEmpty())
        val mixed = handle.files + TorrentFile(5, "Сериал/S03E01.mp4", 100)
        assertEquals(listOf(second), seasonDownloadFiles(mixed, release.title, 2))
        ids.forEach { store.remove(config, it) }
    }

    @Test fun savedSkipTimelineKeepsSegmentsFromPreviousVersions() {
        val segments = listOf(
            SkipSegment(SegmentKind.INTRO, 5_000, 65_000, approximate = true),
            SkipSegment(SegmentKind.OUTRO, 95_000, 110_000),
            SkipSegment(SegmentKind.PREVIEW, 110_000, 130_000)
        )
        assertEquals(segments, decodeSegments(encodeSegments(segments)))
        assertEquals(listOf(segments[0]), decodeSegments(
            """[{"kind":"intro","startMs":5000,"endMs":65000,"manualOnly":true}]"""
        ))
        assertEquals(listOf(segments[1]), decodeSegments(
            """[{"kind":"outro","startMs":95000,"endMs":110000,"auto":false}]"""
        ))
        assertTrue(decodeSegments(null).isEmpty())
    }
}
