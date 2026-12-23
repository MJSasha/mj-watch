@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.util.concurrent.atomic.AtomicLong

/** Reopen only the unread part of an idle HTTP response, on Media3's loader thread. */
internal class ResumeHttpDataSource(
    private val upstream: DataSource,
    private val resumeGeneration: AtomicLong,
) : DataSource by upstream {
    private var generation = 0L
    private var request: DataSpec? = null
    private var openedLength = 0L
    private var consumed = 0L

    override fun open(dataSpec: DataSpec): Long {
        generation = resumeGeneration.get()
        consumed = 0L
        request = null
        openedLength = upstream.open(dataSpec)
        val headers = upstream.responseHeaders
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
        val ranges = header("Accept-Ranges").equals("bytes", true) ||
            header("Content-Range")?.startsWith("bytes ", ignoreCase = true) == true
        if (dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET && openedLength != 0L && ranges &&
            (header("Content-Encoding") ?: "identity").equals("identity", true)) {
            request = dataSpec
        }
        return openedLength
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val spec = request
        if (spec != null && generation != resumeGeneration.get()) {
            // Media3 can have several seconds of decoded and queued samples. Seeking
            // to the presentation time would discard those and duplicate bytes.
            val next = spec.subrange(consumed)
            close()
            open(next)
        }
        val count = upstream.read(buffer, offset, length)
        if (count > 0) consumed += count
        if (count == C.RESULT_END_OF_INPUT || consumed == openedLength) request = null
        return count
    }

    override fun close() {
        request = null
        upstream.close()
    }
}
