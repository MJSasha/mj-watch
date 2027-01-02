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
    @Test fun episodeQueueStaysWithinProfileAndSeriesOrUncataloguedRelease() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), OfflineDatabase::class.java
        ).build()
        try {
            val dao = db.downloads()
            fun row(id: String, release: String, metadata: String?, profile: String = "alice") = OfflineRecord(
                OfflineDownload(id, release, "Остров", metadata, 1, "video.mp4", id, 3, 5, 100, 100,
                    OfflineState.READY, null), profile, "https://mj.example", "handle", 0
            )
            val title = "tmdb:tv:8112"
            dao.put(listOf(row("a", "one", title), row("b", "two", title), row("c", "one", "tmdb:tv:8100"),
                row("d", "one", title, "bob"), row("e", "one", null), row("f", "two", null),
                row("g", "one", title)))
            dao.update("g", OfflineState.PAUSED, 4)
            assertEquals(listOf("a", "b"), dao.readyEpisodes("alice", title, "one").map { it.item.id })
            assertEquals(listOf("e"), dao.readyEpisodes("alice", null, "one").map { it.item.id })
        } finally { db.close() }
    }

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

    @Test fun existingReadyFilesSurviveUpgradeFromVersionTwo() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val name = "offline-upgrade-test"
        val old = app.openOrCreateDatabase(name, 0, null)
        old.execSQL("""CREATE TABLE downloads (id TEXT NOT NULL PRIMARY KEY, releaseId TEXT NOT NULL,
            title TEXT NOT NULL, metadataId TEXT, fileId INTEGER NOT NULL, path TEXT NOT NULL,
            contentKey TEXT NOT NULL, season INTEGER, episode INTEGER, bytesDownloaded INTEGER NOT NULL,
            totalBytes INTEGER NOT NULL, state TEXT NOT NULL, error TEXT, profile TEXT NOT NULL,
            source TEXT NOT NULL, handle TEXT NOT NULL, createdAt INTEGER NOT NULL, posterPath TEXT, segments TEXT)""")
        old.execSQL("""INSERT INTO downloads VALUES ('local','old','Title',NULL,17,'file.mp4','key',
            NULL,NULL,200,200,'READY',NULL,'owner','https://example.test','token',1,NULL,NULL)""")
        old.version = 2
        old.close()
        val upgraded = androidx.room.Room.databaseBuilder(app, OfflineDatabase::class.java, name)
            .addMigrations(OfflineDatabase.MIGRATION_2_3, OfflineDatabase.MIGRATION_3_4, OfflineDatabase.MIGRATION_4_5).build()
        try {
            val row = upgraded.downloads().observe("owner").first().single().item
            assertEquals(OfflineState.READY, row.state)
            assertEquals(200L, row.bytesDownloaded)
            assertNull(row.quality)
        } finally { upgraded.close(); app.deleteDatabase(name) }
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

    @Test fun pauseSurvivesSchedulingAndCancelGroupDoesNotTouchReadyFiles() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val config = Config(managedUrl="https://pause.example", serverId="queue", userId="other")
        val store = OfflineDownloads(app) {}
        val release = Release("another", "Океан S04 1080p", "Tracker", "a".repeat(40))
        val files = listOf(2, 4, 7).map { TorrentFile(it, "Ocean.S04E0$it.mkv", 42) }
        val handle = TorrentHandle("token", files, release.hash)
        val ids = store.enqueueFiles(config, release, handle, files, season = 4)
        val folder = java.io.File(app.noBackupFilesDir, "offline-media").apply { mkdirs() }
        java.io.File(folder, "${ids[1]}.part").writeBytes(ByteArray(19))
        store.pause(config, ids[1])
        val paused = store.observe(config).first().single { it.id == ids[1] }
        assertEquals(OfflineState.PAUSED, paused.state)
        assertEquals(19L, paused.bytesDownloaded)
        store.retry(config, paused.id)
        assertEquals(19L, store.observe(config).first().single { it.id == paused.id }.bytesDownloaded)
        java.io.File(folder, "${ids[0]}.mkv").writeBytes(ByteArray(42))
        store.cancelPending(config, ids)
        val ready = store.observe(config).first().single()
        assertEquals(OfflineState.READY, ready.state)
        assertEquals(2, ready.episode)
        assertEquals("1080p", ready.quality)
        assertNotNull(store.localFile(config, ready.id))
        store.remove(config, ready.id)
    }

    @Test fun subsetUsesOnlyUniqueNumberedFilesInTheRequestedSeason() {
        val release = Release("new-id", "Other S08", "Provider")
        val files = listOf("S08E09", "S08E03", "S07E03", "S08E01", "sample.S08E02", "S08E09")
            .mapIndexed { i, name -> TorrentFile(15 + i, "$name.mp4", 700L + i) }
        assertEquals(listOf(18, 16), downloadCandidates(files, release, 8, null, listOf(1, 2, 3, 9)).map { it.serverFileId })
        assertTrue(downloadCandidates(files, release, 8, 9, null).isEmpty())
        assertTrue(downloadCandidates(files, release, 8, 2, null).isEmpty())
        assertEquals(16, downloadCandidates(files, release, 8, 3, null).single().serverFileId)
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
