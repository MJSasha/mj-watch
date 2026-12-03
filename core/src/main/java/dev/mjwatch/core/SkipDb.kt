package dev.mjwatch.core

import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

private data class CachedSkipResponse(val json: JSONObject, val expiresAt: Long)
private val skipCache = LruCache<String, CachedSkipResponse>(256)
private const val SKIP_DB = "https://api.skipdb.tv"
private val skipClient by lazy {
    guardedClient(Config(jackett = SKIP_DB, torrServer = "")).newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
}
private const val ANIME_MAPPINGS = "https://api.ani.zip"
private const val ANIME_SKIP = "https://api.aniskip.com"
private val animeSkipClient by lazy {
    guardedClient(Config(jackett = ANIME_MAPPINGS, torrServer = ANIME_SKIP)).newBuilder()
        .callTimeout(5, TimeUnit.SECONDS).build()
}
private val tmdbSeriesId = Regex("tmdb:tv:([1-9][0-9]{0,9})")
private val imdbSeriesId = Regex("tt[0-9]{7,12}")
private val animeEpisode = Regex("""\s[-–]\s([0-9]{1,3})(?:v[0-9]+)?(?:\s*[\[(]|\s*$)""", RegexOption.IGNORE_CASE)

private suspend fun cachedSkipResponse(key: String, read: suspend () -> JSONObject): JSONObject {
    val now = android.os.SystemClock.elapsedRealtime()
    skipCache.get(key)?.takeIf { it.expiresAt > now }?.let { return it.json }
    return read().also { skipCache.put(key, CachedSkipResponse(it, now + TimeUnit.HOURS.toMillis(12))) }
}

suspend fun loadSkipSegments(
    config: Config, secrets: SecretStore, metadataId: String?, path: String, durationMs: Long,
    seasonHint: Int?, episodeHint: Int?, onPrimary: suspend (List<SkipSegment>) -> Unit = {},
): List<SkipSegment> {
    val id = tmdbSeriesId.matchEntire(metadataId.orEmpty())?.groupValues?.get(1) ?: return emptyList()
    val number = episodeNumber(path)
    val episode = number.episode ?: episodeHint ?: animeEpisode.find(path.substringAfterLast('/').substringBeforeLast('.'))
        ?.groupValues?.get(1)?.toIntOrNull() ?: return emptyList()
    if (episode !in 1..9999 || durationMs < 1_000) return emptyList()
    if (!config.managed && config.metadataProvider != "tmdb") return emptyList()

    val series = cachedSkipResponse("series:$id") {
        if (config.managed) {
            ManagedApi(config, secrets).authorized("metadata/tv/$id?external=1")
        } else {
            val client = guardedClient(config.copy(jackett = "", torrServer = ""))
            val url = endpoint("https://api.themoviedb.org").child("3/tv/$id").newBuilder()
                .addQueryParameter("append_to_response", "external_ids").build()
            JSONObject(String(client.bytes(Request.Builder().url(url)
                .header("Authorization", "Bearer ${secrets.get("tmdb")}").build(), limit = 512 * 1024L)))
        }
    }
    val imdb = series.optJSONObject("external_ids")?.optString("imdb_id")
        ?.takeIf(imdbSeriesId::matches) ?: return emptyList()
    val season = number.season ?: seasonHint ?: 1.takeIf { series.optInt("number_of_seasons") == 1 }
        ?: return emptyList()
    if (season !in 1..999) return emptyList()
    val seconds = (durationMs + 500) / 1_000
    val response = cachedSkipResponse("skip:$imdb:$season:$episode:$seconds") {
        val url = endpoint(SKIP_DB).child("api/segments").newBuilder()
            .addQueryParameter("imdb_id", imdb)
            .addQueryParameter("season", season.toString())
            .addQueryParameter("episode", episode.toString())
            .addQueryParameter("duration", seconds.toString()).build()
        JSONObject(String(skipClient.bytes(Request.Builder().url(url).build(), limit = 16 * 1024L)))
    }
    val primary = parseSkipSegments(response, durationMs)
    val genres = series.optJSONArray("genres")
    val anime = series.optString("original_language") == "ja" && genres != null &&
        (0 until genres.length()).any { genres.optJSONObject(it)?.optInt("id") == 16 }
    if (!anime || (primary.any { it.kind == SegmentKind.INTRO } && primary.any { it.kind == SegmentKind.OUTRO })) return primary

    if (primary.isNotEmpty()) onPrimary(primary)
    val fallback = try {
        withTimeoutOrNull(8_000) { loadAnimeSkipSegments(id, imdb, season, episode, durationMs) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    return trimCreditsBeforePreview((primary + fallback).distinctBy { it.kind })
}

private suspend fun loadAnimeSkipSegments(
    tmdb: String, imdb: String, season: Int, episode: Int, durationMs: Long,
): List<SkipSegment> {
    val catalogue = cachedSkipResponse("anime:$imdb") {
        val url = endpoint(ANIME_MAPPINGS).child("mappings").newBuilder().addQueryParameter("imdb_id", imdb).build()
        JSONObject(String(animeSkipClient.bytes(Request.Builder().url(url).build(), limit = 512 * 1024L)))
    }
    val mal = animeSkipId(catalogue, tmdb, imdb, season, episode) ?: return emptyList()
    val response = cachedSkipResponse("aniskip:$mal:$episode:$durationMs") {
        val url = endpoint(ANIME_SKIP).child("v2/skip-times/$mal/$episode").newBuilder()
            .addQueryParameter("types[]", "op").addQueryParameter("types[]", "ed")
            .addQueryParameter("episodeLength", (durationMs / 1000.0).toString()).build()
        JSONObject(String(animeSkipClient.bytes(Request.Builder().url(url).build(), limit = 16 * 1024L)))
    }
    return parseAnimeSkipSegments(response, durationMs)
}

internal fun animeSkipId(catalogue: JSONObject, tmdb: String, imdb: String, season: Int, episode: Int): Int? {
    val mappings = catalogue.optJSONObject("mappings") ?: return null
    if (mappings.optString("themoviedb_id") != tmdb || mappings.optString("imdb_id") != imdb) return null
    val marker = catalogue.optJSONObject("episodes")?.optJSONObject(episode.toString()) ?: return null
    if (marker.optInt("seasonNumber") != season || marker.optInt("episodeNumber") != episode) return null
    return mappings.optInt("mal_id").takeIf { it > 0 }
}

internal fun parseAnimeSkipSegments(response: JSONObject, durationMs: Long): List<SkipSegment> {
    if (!response.optBoolean("found")) return emptyList()
    val results = response.optJSONArray("results") ?: return emptyList()
    return (0 until results.length()).mapNotNull { index ->
        val result = results.optJSONObject(index) ?: return@mapNotNull null
        val kind = when (result.optString("skipType")) {
            "op" -> SegmentKind.INTRO
            "ed" -> SegmentKind.OUTRO
            else -> return@mapNotNull null
        }
        val declaredMs = result.optDouble("episodeLength") * 1000
        if (!declaredMs.isFinite() || abs(declaredMs - durationMs) > 2_000) return@mapNotNull null
        val interval = result.optJSONObject("interval") ?: return@mapNotNull null
        val start = interval.optDouble("startTime") * 1000
        val end = interval.optDouble("endTime") * 1000
        if (!start.isFinite() || !end.isFinite() || start < 0 || end > durationMs + 2_000) return@mapNotNull null
        val endMs = end.roundToLong().coerceAtMost(durationMs)
        val startMs = start.roundToLong()
        if (endMs - startMs < 5_000) return@mapNotNull null
        SkipSegment(kind, startMs, endMs)
    }
}

fun parseSkipSegments(response: JSONObject, durationMs: Long): List<SkipSegment> {
    val segments = response.optJSONObject("segments") ?: return emptyList()
    val matches = SegmentKind.entries.mapNotNull { kind ->
        val marker = segments.optJSONObject(kind.apiKey) ?: return@mapNotNull null
        val start = marker.optLong("start_ms", -1)
        val end = marker.optLong("end_ms", -1)
        val match = marker.optString("match")
        val exact = match == "exact"
        val shifted = match == "shifted" && marker.optLong("offset_ms", Long.MAX_VALUE) in -15_000L..15_000L
        if ((!exact && !shifted) || !(marker.optDouble("confidence") >= 0.7) ||
            start !in 0 until durationMs || end <= start || end > durationMs + 2_000 ||
            minOf(end, durationMs) - start < 5_000) {
            return@mapNotNull null
        }
        SkipSegment(kind, start, end.coerceAtMost(durationMs))
    }
    return trimCreditsBeforePreview(matches)
}

private fun trimCreditsBeforePreview(matches: List<SkipSegment>): List<SkipSegment> {
    val preview = matches.firstOrNull { it.kind == SegmentKind.PREVIEW }
    return matches.mapNotNull { segment ->
        if (segment.kind != SegmentKind.OUTRO || preview == null || preview.startMs >= segment.endMs ||
            preview.endMs <= segment.startMs) segment
        else if (preview.startMs > segment.startMs) segment.copy(endMs = preview.startMs)
        else null
    }.sortedBy { it.startMs }
}

enum class SegmentKind(
    val apiKey: String,
    private val labelId: Int,
    private val actionId: Int,
    private val defaultLabel: String,
    private val defaultAction: String,
) {
    INTRO("intro", R.string.core_intro, R.string.core_skip_intro, "Опенинг", "Пропустить опенинг"),
    RECAP("recap", R.string.core_previously_on, R.string.core_skip_recap, "В предыдущих сериях", "Пропустить «В предыдущих сериях»"),
    OUTRO("outro", R.string.core_credits, R.string.core_skip_credits, "Титры", "Пропустить титры"),
    PREVIEW("preview", R.string.core_next_episode_preview, R.string.core_skip_preview, "Анонс следующей серии", "Пропустить анонс");

    val label get() = appTextOr(labelId, defaultLabel)
    val action get() = appTextOr(actionId, defaultAction)
}

data class SkipSegment(
    val kind: SegmentKind, val startMs: Long, val endMs: Long,
) {
    fun isValidFor(duration: Long) = startMs >= 0 && endMs > startMs && endMs <= duration

    fun contains(position: Long, duration: Long) = isValidFor(duration) && position in startMs until endMs
}
