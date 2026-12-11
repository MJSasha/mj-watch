package dev.mjwatch.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume

data class ReleaseSpeed(val bytesPerSecond: Double, val targetBytesPerSecond: Double) {
    val headroom get() = bytesPerSecond / targetBytesPerSecond
}

/** Open a short, bounded file range so TorrServer actually requests torrent pieces. */
class ReleaseSpeedProbe(config: Config, secrets: SecretStore, private val gateway: StreamGateway) {
    private val managed = config.managed
    private val client = if (managed) ManagedApi(config, secrets).client else guardedClient(config)
    private val stats = TorrentPlaybackStatsSource(config, secrets)

    suspend fun measure(release: Release, runtimeMinutes: Int?, season: Int?, episode: Int?): ReleaseSpeed? {
        val handle = withTimeoutOrNull(12_000) {
            var current = gateway.add(release)
            while (current.files.isEmpty()) {
                delay(1_000)
                current = gateway.status(current.hash)
            }
            current
        } ?: return null
        val videos = handle.files.filter { it.video && !it.sample && it.size > 0 && it.serverFileId > 0 }
        val seasonFiles = season?.let { seasonDownloadFiles(videos, release.title, it) }.orEmpty()
        val file = if (episode != null) {
            (seasonFiles.ifEmpty { videos }).firstOrNull {
                val number = episodeNumber(it.path)
                number.episode == episode && (number.season == null || season == null || number.season == season)
            } ?: videos.singleOrNull()?.takeIf {
                val number = episodeNumber(it.path)
                number.episode == null && (number.season == null || season == null || number.season == season)
            }
        } else seasonFiles.ifEmpty { videos }.maxByOrNull { it.size }
        file ?: return null

        val stream = gateway.stream(handle, file)
        val url = stream.uri.toHttpUrl().newBuilder().apply {
            if (managed) addQueryParameter("view", UUID.randomUUID().toString())
        }.build()
        val limit = minOf(file.size, 16L * 1024 * 1024)
        val request = Request.Builder().url(url).header("Range", "bytes=0-${limit - 1}").apply {
            stream.headers.forEach { (name, value) -> header(name, value) }
        }.build()

        val samples = coroutineScope {
            val reader = async { client.readProbeRange(request, limit) }
            try {
                val readings = mutableListOf<Double>()
                repeat(6) {
                    delay(1_000)
                    if (reader.isCompleted && !reader.await()) return@coroutineScope emptyList()
                    val rate = try {
                        withTimeoutOrNull(900) { stats.read(handle.hash, file.serverFileId)?.downloadBytesPerSecond }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        null
                    }
                    if (rate != null) readings += rate
                    if (reader.isCompleted && readings.any { it > 0 }) return@coroutineScope readings
                }
                readings
            } finally {
                reader.cancel()
            }
        }.dropWhile { it <= 0 }
        val rate = samples.takeIf { it.isNotEmpty() }?.average() ?: return null
        val target = runtimeMinutes?.takeIf { it > 0 }?.let { file.size / (it * 60.0) }
            ?: estimatedVideoRate(release.resolution)
        return ReleaseSpeed(rate, target)
    }
}

// ponytail: estimate from resolution when the video duration is unavailable.
private fun estimatedVideoRate(resolution: String): Double = when (resolution) {
    "4320p" -> 60
    "2160p" -> 25
    "1440p" -> 12
    "1080p" -> 8
    "720p" -> 4
    "480p" -> 2
    else -> 8
} * 1_000_000.0 / 8

private suspend fun OkHttpClient.readProbeRange(request: Request, limit: Long): Boolean =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(false)
            }

            override fun onResponse(call: Call, response: Response) {
                val read = try {
                    response.use {
                        val input = it.body?.byteStream()
                        if (!it.isSuccessful || input == null) return@use false
                        val buffer = ByteArray(32 * 1024)
                        var remaining = limit
                        while (remaining > 0) {
                            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                            if (count < 0) break
                            remaining -= count
                        }
                        remaining < limit
                    }
                } catch (_: IOException) {
                    false
                }
                continuation.resume(read)
            }
        })
    }
