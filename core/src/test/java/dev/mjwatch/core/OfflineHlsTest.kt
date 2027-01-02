package dev.mjwatch.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineHlsTest {
    @get:Rule val directory = TemporaryFolder()
    private val route = "/root/api/v1/playback/${"X".repeat(43)}/stream?file=11&tid=96&quality=480&view=v"
    private val first = "$route&part=${"a".repeat(22)}"
    private val second = "$route&part=${"b".repeat(22)}"
    private val vod = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:5.1,\n$first\n#EXTINF:4,\n$second\n#EXT-X-ENDLIST\n"
    private val packets = ByteArray(188 * 4) { if (it % 188 == 0) 0x47 else 0 }
    private val client = OkHttpClient()
    private fun segment() = MockResponse().setBody(Buffer().write(packets))

    @Test fun keepsOnlyCompleteSegmentsAndRebuildsLocalVodWithoutUrls() = runBlocking {
        MockWebServer().use { server ->
            val hls = OfflineHls(directory.root, "episode")
            val file = directory.newFile()
            server.enqueue(MockResponse().setBody(vod))
            server.enqueue(segment())
            val stopped = runCatching {
                hls.transfer(client, server.url(route), file) { _, _ -> throw CancellationException() }
            }
            assertTrue(stopped.exceptionOrNull() is CancellationException)
            assertFalse(hls.playlist.exists())
            file.appendBytes(packets.copyOf(170))
            server.enqueue(MockResponse().setBody(vod))
            server.enqueue(segment())
            hls.transfer(client, server.url(route), file) { _, _ -> }
            assertEquals(listOf(route, first, route, second).map { "$it&download=1" },
                List(server.requestCount) { server.takeRequest().path })
            assertArrayEquals(packets + packets, file.readBytes())
            val playlist = hls.playlist.readText()
            assertEquals(9100L, hls.durationMs())
            assertFalse("part=" in playlist || "playback" in playlist)
            assertTrue("#EXT-X-BYTERANGE:752@752\nepisode.ts" in playlist)
            assertTrue(playlist.endsWith("#EXT-X-ENDLIST\n"))
        }
    }

    @Test fun changedPlaylistInvalidatesPartialData() = runBlocking {
        MockWebServer().use { server ->
            val hls = OfflineHls(directory.root, "episode")
            val file = directory.newFile()
            server.enqueue(MockResponse().setBody(vod))
            server.enqueue(segment())
            server.enqueue(MockResponse().setBody("not video"))
            assertTrue(runCatching { hls.transfer(client, server.url(route), file) { _, _ -> } }.isFailure)
            assertEquals(packets.size.toLong(), file.length())
            assertFalse(hls.playlist.exists())
            server.enqueue(MockResponse().setBody(vod.replace(first, first.replace("a".repeat(22), "c".repeat(22)))))
            server.enqueue(segment())
            server.enqueue(segment())
            hls.transfer(client, server.url(route), file) { _, _ -> }
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun rejectsRedirectsForeignPartsOtherEpisodesEncryptionAndLivePlaylists() = runBlocking {
        MockWebServer().use { server ->
            for (bad in listOf(
                vod.replace(first, "https://example.org$first"), vod.replace("file=11", "file=12"),
                vod.replace(first, "$first&file=11"), vod.replace(first, "$first#ref"),
                vod.replace("#EXTM3U", "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\""),
                vod.replace("#EXT-X-ENDLIST", ""), vod.replace("5.1", "NaN")
            )) {
                val before = server.requestCount
                server.enqueue(MockResponse().setBody(bad))
                val failure = runCatching {
                    OfflineHls(directory.root, "video").transfer(client, server.url(route), directory.newFile()) { _, _ -> }
                }
                assertTrue(failure.exceptionOrNull() is OfflineProblem)
                assertEquals(before + 1, server.requestCount)
            }
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
            val count = server.requestCount
            assertTrue(runCatching {
                OfflineHls(directory.root, "video").transfer(client, server.url(route), directory.newFile()) { _, _ -> }
            }.isFailure)
            assertEquals(count + 1, server.requestCount)
        }
    }

    @Test fun externalDownloadUsesOnlyVerifiedNumbersForUnrelatedSeriesAndMovie() {
        val source = AnimeSeason("tmdb:tv:517491", 6)
        val release = Release(source.releaseId, "Белый маяк", "Animetka")
        fun episode(n: Int) = TorrentFile(n, source.path(n), 0, external = true)
        val files = listOf(episode(21), episode(22), episode(22), episode(25), episode(26).copy(path = source.path(27)))
        assertEquals(listOf(episode(21), episode(25)), downloadCandidates(files, release, 6, null, null))
        assertEquals(listOf(episode(25)), downloadCandidates(files, release, 6, null, listOf(23, 24, 25)))
        assertTrue(downloadCandidates(files, release, 5, 21, null).isEmpty())
        assertTrue(downloadCandidates(files, release, 6, 22, null).isEmpty())
        assertTrue(downloadCandidates(files, release.copy(id = "other"), 6, null, null).isEmpty())
        val movie = AnimeSeason("tmdb:movie:54239", 1)
        val film = TorrentFile(1, movie.path(1), 0, external = true)
        assertEquals(listOf(film), downloadCandidates(listOf(film), Release(movie.releaseId, "Гранит", "Animetka"),
            null, null, null))
    }
}
