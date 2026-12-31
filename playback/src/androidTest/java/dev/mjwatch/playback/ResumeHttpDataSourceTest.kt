@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class ResumeHttpDataSourceTest {
    private val bytes = ByteArray(64) { it.toByte() }
    private val elapsed = AtomicLong()
    private val paused = MutableStateFlow(false)
    private val scope = MainScope()
    private val transferred = AtomicLong()
    @After fun cleanup() = scope.cancel()

    private val requests = mutableListOf<DataSpec>()
    private val events = mutableListOf<String>()
    private val spec = DataSpec.Builder().setUri("https://example.test/stream?view=1")
        .setHttpRequestHeaders(mapOf("X-Test" to "value")).setPosition(5).setLength(25).build()

    private fun wrap(upstream: DataSource) = ResumeHttpDataSource(
        upstream, InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        paused, scope, reserveBytes = 8,
    ) { elapsed.get() }

    private fun source(headers: Map<String, String> = mapOf("Accept-Ranges" to "bytes")): DataSource {
        val input = ByteArrayDataSource(bytes)
        val upstream = object : DataSource by input {
            override fun getResponseHeaders() = headers.mapValues { listOf(it.value) }
            override fun open(dataSpec: DataSpec): Long {
                events += "open"
                requests += dataSpec
                return input.open(dataSpec)
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                input.read(buffer, offset, length).also { if (it > 0) transferred.addAndGet(it.toLong()) }
            override fun close() {
                events += "close"
                input.close()
            }
        }
        return wrap(upstream)
    }

    @Test fun resumesExactlyOncePerLongPauseWithoutDroppingOrRepeatingBytes() {
        val source = source()
        assertEquals(25L, source.open(spec))
        val result = ByteArray(25)
        assertEquals(7, source.read(result, 0, 7))
        elapsed.addAndGet(90_000)
        assertEquals(0, source.read(result, 7, 0))
        assertEquals(1, requests.size)
        assertEquals(5, source.read(result, 7, 5))
        assertEquals(4, source.read(result, 12, 4))
        elapsed.addAndGet(90_000)
        assertEquals(9, source.read(result, 16, 9))
        elapsed.addAndGet(90_000)
        assertEquals(C.RESULT_END_OF_INPUT, source.read(result, 0, 1))
        source.close()
        assertArrayEquals(bytes.copyOfRange(5, 30), result)
        assertEquals(listOf(5L, 12L, 21L), requests.map { it.position })
        assertEquals(listOf(25L, 18L, 9L), requests.map { it.length })
        for (request in requests) {
            assertEquals(spec.uri, request.uri)
            assertEquals(spec.httpRequestHeaders, request.httpRequestHeaders)
        }
        assertEquals(listOf("open", "close", "open", "close", "open", "close"), events)
    }

    @Test fun shortPauseAndFreshRequestAfterSeekUseExistingResponse() {
        val source = source()
        val buffer = ByteArray(8)
        source.open(spec)
        assertEquals(8, source.read(buffer, 0, 8))
        elapsed.set(89_999)
        assertEquals(8, source.read(buffer, 0, 8))
        elapsed.addAndGet(1)
        assertEquals(1, source.read(buffer, 0, 1))
        elapsed.addAndGet(90_000)
        source.close()
        source.open(spec.subrange(3))
        assertEquals(8, source.read(buffer, 0, 8))
        source.close()
        assertEquals(listOf(5L, 8L), requests.map { it.position })
    }

    @Test fun contentRangeAlsoIdentifiesASeekableStreamWithNoExplicitRequestLength() {
        val source = source(mapOf("content-range" to "bytes 5-63/64"))
        source.open(spec.buildUpon().setLength(C.LENGTH_UNSET.toLong()).build())
        val buffer = ByteArray(9)
        assertEquals(9, source.read(buffer, 0, 9))
        elapsed.addAndGet(90_000)
        assertEquals(9, source.read(buffer, 0, 9))
        source.close()
        assertEquals(listOf(5L, 14L), requests.map { it.position })
        assertEquals(C.LENGTH_UNSET.toLong(), requests.last().length)
        assertArrayEquals(bytes.copyOfRange(14, 23), buffer)
    }

    @Test fun failedRangeReturnsToMedia3WithoutReadingFromTheClosedResponse() {
        val input = ByteArrayDataSource(bytes)
        val failure = IOException("range unavailable")
        val upstream = object : DataSource by input {
            override fun getResponseHeaders() = mapOf("Accept-Ranges" to listOf("bytes"))
            override fun open(dataSpec: DataSpec): Long {
                if (dataSpec.position != spec.position) throw failure
                return input.open(dataSpec)
            }
        }
        val source = wrap(upstream)
        source.open(spec)
        source.read(ByteArray(3), 0, 3)
        elapsed.addAndGet(90_000)
        try {
            source.read(ByteArray(3), 0, 3)
            fail("The original stream error must reach the playback error policy")
        } catch (e: IOException) {
            assertSame(failure, e)
        } finally {
            source.close()
        }
    }

    @Test fun cannotRestartAnUnseekableOrCompressedResponseAtADecodedByteOffset() {
        for (headers in listOf(emptyMap(), mapOf("Accept-Ranges" to "none"),
            mapOf("Accept-Ranges" to "bytes", "Content-Encoding" to "gzip"))) {
            val source = source(headers)
            source.open(spec)
            val result = ByteArray(10)
            source.read(result, 0, 6)
            elapsed.addAndGet(90_000)
            source.read(result, 6, 4)
            source.close()
            assertArrayEquals(bytes.copyOfRange(5, 15), result)
        }
        assertEquals(3, requests.size)
    }

    @Test fun repeatedPausesWrapTheReserveAndSeekDropsUnreadBytes() {
        val stream = source()
        val result = ByteArray(25)
        fun pauseUntil(total: Long) {
            paused.value = true
            val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
            while (transferred.get() < total && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(20)
            }
            paused.value = false
            assertEquals(total, transferred.get())
        }
        try {
            stream.open(spec)
            assertEquals(3, stream.read(result, 0, 3))
            pauseUntil(11)
            assertEquals(5, stream.read(result, 3, 5))
            Thread.sleep(200)
            pauseUntil(16)
            var position = 8
            while (position < 13) {
                val count = stream.read(result, position, 13 - position)
                assertTrue(count > 0)
                position += count
            }
            assertArrayEquals(bytes.copyOfRange(5, 18), result.copyOf(13))
            stream.close()
            stream.open(spec.subrange(18))
            assertEquals(7, stream.read(result, 0, 7))
            assertArrayEquals(bytes.copyOfRange(23, 30), result.copyOf(7))
            assertEquals(listOf(5L, 23L), requests.map { it.position })
        } finally {
            stream.close()
        }
    }
}
