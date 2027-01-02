package dev.mjwatch.core

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.ceil
import kotlin.math.roundToLong

private const val MAX_PLAYLIST = 4L * 1024 * 1024
private const val MAX_SEGMENT = 128L * 1024 * 1024
private val partId = Regex("[A-Za-z0-9_-]{22}")

private fun invalidHls(): Nothing = throw OfflineProblem(appTextOr(
    R.string.core_hls_unsupported, "Этот поток нельзя скачать. Выберите другую озвучку или качество."))

private data class Segment(val url: HttpUrl, val duration: Double, val discontinuity: Boolean)

// The proxy rewrites each URI to the same route. Only take the opaque part ID,
// never make an authenticated request to a target supplied by the playlist.
private fun HttpUrl.part(line: String): HttpUrl {
    val url = resolve(line) ?: invalidHls()
    val id = url.queryParameterValues("part").singleOrNull()?.takeIf(partId::matches) ?: invalidHls()
    if (url.origin() != origin() || url.encodedPath != encodedPath || url.username.isNotEmpty() ||
        url.password.isNotEmpty() || url.fragment != null || url.querySize != querySize + 1 ||
        queryParameterNames.any { url.queryParameterValues(it) != queryParameterValues(it) }) invalidHls()
    return newBuilder().addQueryParameter("part", id).build()
}

private suspend fun <T> OkHttpClient.readHls(url: HttpUrl, read: suspend (ResponseBody) -> T): T = coroutineScope {
    val request = Request.Builder().url(url.newBuilder().addQueryParameter("download", "1").build())
        .header("Accept-Encoding", "identity").build()
    val call = newCall(request)
    val stop = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        call.execute().use {
            if (it.code != 200) throw it.toHttpFailure()
            read(it.body ?: invalidHls())
        }
    } finally { stop.cancel() }
}

// Only complete MPEG-TS VOD is supported. Rebuild a local playlist from typed
// fields so that no remote URL, key, tag or arbitrary path ends up on disk.
private suspend fun OkHttpClient.playlist(root: HttpUrl, url: HttpUrl = root, depth: Int = 0): List<Segment> {
    if (depth > 3) invalidHls()
    val lines = readHls(url) { body ->
        if (body.contentLength() > MAX_PLAYLIST || body.source().request(MAX_PLAYLIST + 1)) invalidHls()
        body.string().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    }
    if (lines.firstOrNull() != "#EXTM3U") invalidHls()
    val variants = mutableListOf<Pair<String, HttpUrl>>()
    val segments = mutableListOf<Segment>()
    var variant: String? = null
    var duration: Double? = null
    var discontinuity = false
    for (line in lines.drop(1)) {
        when {
            line.startsWith("#EXT-X-STREAM-INF:") -> {
                if (variant != null || duration != null) invalidHls()
                variant = line
            }
            line.startsWith("#EXTINF:") -> {
                if (duration != null || variant != null) invalidHls()
                duration = line.substringAfter(':').substringBefore(',').toDoubleOrNull()
                    ?.takeIf { it > 0 && it <= 3600 } ?: invalidHls()
            }
            line == "#EXT-X-DISCONTINUITY" -> discontinuity = true
            line == "#EXT-X-KEY:METHOD=NONE" -> Unit
            line.startsWith("#EXT-X-") -> if (line.substringBefore(':') !in allowedTags) invalidHls()
            line.startsWith('#') -> Unit
            variant != null -> {
                variants += variant to root.part(line)
                variant = null
            }
            else -> {
                if (segments.size >= 20000) invalidHls()
                segments += Segment(root.part(line), duration ?: invalidHls(), discontinuity)
                duration = null
                discontinuity = false
            }
        }
    }
    if (duration != null || variant != null || discontinuity) invalidHls()
    if (variants.isNotEmpty() && segments.isEmpty()) {
        val quality = root.queryParameter("quality")
        val selected = variants.singleOrNull { (attrs, _) ->
            Regex("""RESOLUTION=\d+x(\d+)""").find(attrs)?.groupValues?.get(1) == quality
        } ?: variants.singleOrNull()?.takeUnless { "RESOLUTION=" in it.first } ?: invalidHls()
        return playlist(root, selected.second, depth + 1)
    }
    if (segments.isEmpty() || variants.isNotEmpty() || lines.last() != "#EXT-X-ENDLIST" ||
        lines.count { it == "#EXT-X-ENDLIST" } != 1) invalidHls()
    return segments
}

private val allowedTags = setOf("#EXT-X-VERSION", "#EXT-X-MEDIA-SEQUENCE", "#EXT-X-TARGETDURATION",
    "#EXT-X-PLAYLIST-TYPE", "#EXT-X-ALLOW-CACHE", "#EXT-X-INDEPENDENT-SEGMENTS", "#EXT-X-ENDLIST",
    "#EXT-X-DISCONTINUITY-SEQUENCE", "#EXT-X-PROGRAM-DATE-TIME")

private suspend fun ResponseBody.appendSegment(file: RandomAccessFile, directory: File, buffer: ByteArray) {
    val expected = contentLength()
    if (expected > MAX_SEGMENT || expected == 0L) invalidHls()
    if (directory.usableSpace < expected.coerceAtLeast(1L))
        throw OfflineProblem(appTextOr(R.string.core_insufficient_space_on_the_device, "Недостаточно места на устройстве"))
    val input = byteStream()
    var bytes = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        if (bytes + count > MAX_SEGMENT) invalidHls()
        var offset = ((188 - bytes % 188) % 188).toInt()
        while (offset < count) {
            if (buffer[offset] != 0x47.toByte()) invalidHls()
            offset += 188
        }
        file.write(buffer, 0, count)
        bytes += count
    }
    if (expected > 0 && expected != bytes) throw EOFException()
    if (bytes < 188 * 3 || bytes % 188 != 0L) invalidHls()
}

internal class OfflineHls(private val directory: File, private val id: String) {
    val playlist = File(directory, "$id.m3u8")
    val index = File(directory, "$id.idx")

    // The transport stream can restart its timestamps at every discontinuity.
    fun durationMs(): Long = playlist.useLines { lines ->
        (lines.filter { it.startsWith("#EXTINF:") }
            .sumOf { it.substringAfter(':').substringBefore(',').toDouble() } * 1000).roundToLong()
    }

    suspend fun transfer(client: OkHttpClient, root: HttpUrl, partial: File, progress: suspend (Long, Int) -> Unit) {
        val parts = client.newBuilder().cache(null).followRedirects(false).followSslRedirects(false).build()
        val segments = parts.playlist(root)
        // Part IDs are tied to the proxy session and media sequence. Discard
        // an old prefix if the session or playlist changed since the pause.
        val signature = MessageDigest.getInstance("SHA-256").run {
            segments.forEach { update("${it.url.queryParameter("part")}:${it.duration}:${it.discontinuity}\n".toByteArray()) }
            digest()
        }
        val ends = mutableListOf(0L)
        val buffer = ByteArray(64 * 1024)
        RandomAccessFile(partial, "rw").use { out ->
            RandomAccessFile(index, "rw").use { journal ->
                val header = ByteArray(signature.size)
                if (journal.read(header) == header.size && header.contentEquals(signature)) {
                    while (ends.size <= segments.size && journal.filePointer + 8 <= journal.length()) {
                        val end = journal.readLong()
                        if (end <= ends.last() || end > out.length() || end % 188 != 0L) break
                        ends += end
                    }
                } else {
                    journal.seek(0)
                    journal.write(signature)
                }
                journal.setLength(signature.size + (ends.size - 1) * 8L)
                journal.seek(journal.length())
                out.setLength(ends.last())
                out.seek(ends.last())
                for (i in ends.lastIndex until segments.size) {
                    currentCoroutineContext().ensureActive()
                    try {
                        parts.readHls(segments[i].url) { it.appendSegment(out, directory, buffer) }
                    } catch (e: Exception) {
                        out.setLength(ends.last())
                        throw e
                    }
                    journal.writeLong(out.length())
                    ends += out.length()
                    progress(ends.last(), ((i + 1) * 100 / segments.size).coerceAtMost(99))
                }
                out.fd.sync()
            }
        }
        // One local file with explicit ranges retains HLS seeking and discontinuities.
        playlist.bufferedWriter().use { writer ->
            writer.write("#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n")
            writer.write("#EXT-X-TARGETDURATION:${ceil(segments.maxOf { it.duration }).toInt()}\n")
            segments.forEachIndexed { i, segment ->
                if (segment.discontinuity) writer.write("#EXT-X-DISCONTINUITY\n")
                writer.write("#EXTINF:${segment.duration},\n")
                writer.write("#EXT-X-BYTERANGE:${ends[i+1] - ends[i]}@${ends[i]}\n$id.ts\n")
            }
            writer.write("#EXT-X-ENDLIST\n")
        }
    }
}
