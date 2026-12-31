@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

private const val STREAM_IDLE_MS = 90_000L

internal class StreamPause : Player.Listener {
    val paused = MutableStateFlow(false)

    override fun onEvents(player: Player, events: Player.Events) {
        paused.value = !player.playWhenReady && player.playbackState == Player.STATE_READY && !player.isLoading
    }
}

/** Media3 and the pause reader share one HTTP response, including its exact byte offset. */
internal class ResumeHttpDataSource(
    private val upstream: DataSource,
    private val cacheDir: File,
    private val paused: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val reserveBytes: Long = 64L * 1024 * 1024,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) : DataSource by upstream {
    private var worker: Job? = null
    private var request: DataSpec? = null
    private var length = 0L
    private var reopenAt = 0L
    private var failure: IOException? = null

    // The unread interval [delivered, received) lives in a bounded circular file.
    // Only the loader advances delivered. Publish received after each complete write
    // so the loader can read cached bytes even while the next HTTP request blocks.
    private var reserve: FileChannel? = null
    @Volatile private var delivered = 0L
    @Volatile private var received = 0L

    override fun open(dataSpec: DataSpec): Long {
        length = upstream.open(dataSpec)
        val headers = upstream.responseHeaders
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
        val ranges = header("Accept-Ranges").equals("bytes", true) ||
            header("Content-Range")?.startsWith("bytes ", ignoreCase = true) == true
        if (dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET && length != 0L && ranges &&
            (header("Content-Encoding") ?: "identity").equals("identity", true)) {
            request = dataSpec
            reopenAt = elapsedMs() + STREAM_IDLE_MS
            worker = scope.launch(Dispatchers.IO) {
                paused.first { it }
                paused.collect { onPause ->
                    if (onPause) delay(5_000)
                    if (onPause == paused.value) runInterruptible { bufferStream(onPause) }
                }
            }
        }
        return length
    }

    private fun CoroutineScope.bufferStream(onPause: Boolean) {
        val chunk = if (onPause) ByteArray(64 * 1024) else null
        do {
            synchronized(upstream) {
                if (!isActive || request == null || failure != null) return
                try {
                    // On Play, warm the next range while Media3 consumes the reserve.
                    reconnectIfIdle()
                    if (chunk == null || !paused.value || !fill(chunk)) return
                } catch (e: IOException) {
                    failure = e
                    return
                }
            }
        } while (paused.value)
    }

    private fun reconnectIfIdle() {
        val spec = request ?: return
        if (elapsedMs() < reopenAt) return
        upstream.close()
        upstream.open(spec.subrange(received))
        reopenAt = elapsedMs() + STREAM_IDLE_MS
    }

    private fun openReserve(): FileChannel? {
        if (cacheDir.usableSpace < reserveBytes * 2) return null
        return try {
            val path = File.createTempFile("pause-", ".tmp", cacheDir)
            // Unlink now so even a killed process leaves no video behind.
            try { RandomAccessFile(path, "rw").channel } finally { path.delete() }
        } catch (_: IOException) {
            null // No storage available. Keep playing directly from the response.
        }
    }

    private fun fill(chunk: ByteArray): Boolean {
        val free = reserveBytes - (received - delivered)
        if (free == 0L) return false
        val file = reserve ?: openReserve()?.also { reserve = it } ?: return false
        val offset = received % reserveBytes
        val size = minOf(free, reserveBytes - offset, chunk.size.toLong()).toInt()
        try {
            val count = upstream.read(chunk, 0, size)
            if (count <= 0) {
                request = null
                return false
            }
            val bytes = ByteBuffer.wrap(chunk, 0, count)
            while (bytes.hasRemaining()) file.write(bytes, offset + bytes.position())
            received += count
        } catch (_: IOException) {
            // Retry this uncommitted chunk at its original offset on Play.
            reopenAt = 0L
            return false
        }
        reopenAt = elapsedMs() + STREAM_IDLE_MS
        if (received == length) request = null
        return request != null
    }

    private fun readCached(buffer: ByteArray, offset: Int, length: Int): Int? {
        val available = received - delivered
        if (available == 0L) return null
        val start = delivered % reserveBytes
        val size = minOf(available, reserveBytes - start, length.toLong()).toInt()
        val count = checkNotNull(reserve).read(ByteBuffer.wrap(buffer, offset, size), start)
        if (count <= 0) throw IOException("Missing buffered stream bytes")
        delivered += count
        return count
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        readCached(buffer, offset, length)?.let { return it }
        synchronized(upstream) {
            // The pause reader may have published one last chunk while we waited.
            readCached(buffer, offset, length)?.let { return it }
            reserve?.close()
            reserve = null
            failure?.let { throw it }
            reconnectIfIdle()
            val count = upstream.read(buffer, offset, length)
            if (count > 0) {
                delivered += count
                received += count
                reopenAt = elapsedMs() + STREAM_IDLE_MS
            }
            if (count == C.RESULT_END_OF_INPUT || received == this.length) request = null
            return count
        }
    }

    override fun close() {
        worker?.cancel()
        synchronized(upstream) {
            worker = null
            request = null
            failure = null
            delivered = 0L
            received = 0L
            try { reserve?.close() } finally {
                reserve = null
                upstream.close()
            }
        }
    }
}
