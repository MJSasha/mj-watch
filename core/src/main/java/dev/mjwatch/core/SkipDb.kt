package dev.mjwatch.core

import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

private data class CachedSkipResponse(val json: JSONObject, val expiresAt: Long)
private val skipCache = LruCache<String, CachedSkipResponse>(256)
private val tmdbSeriesId = Regex("tmdb:tv:([1-9][0-9]{0,9})")
private val imdbSeriesId = Regex("tt[0-9]{7,12}")
private val animeEpisode = Regex("""\s[-–]\s([0-9]{1,3})(?:v[0-9]+)?(?:\s*[\[(]|\s*$)""", RegexOption.IGNORE_CASE)

internal fun animeEpisodeNumber(path: String): Int? =
    animeEpisode.find(path.substringAfterLast('/').substringBeforeLast('.'))?.groupValues?.get(1)?.toIntOrNull()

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
    val absoluteEpisode = animeEpisodeNumber(path)
    val episode = number.episode ?: episodeHint ?: absoluteEpisode ?: return emptyList()
    if (episode !in 1..9999 || durationMs < 1_000) return emptyList()
    if (!config.historyEnabled) return emptyList()
    val api = ManagedApi(config, secrets)
    val series = cachedSkipResponse("${config.scope}:series:$id") {
        api.authorized("metadata/tv/$id?external=1")
    }
    val imdb = series.optJSONObject("external_ids")?.optString("imdb_id")
        ?.takeIf(imdbSeriesId::matches) ?: return emptyList()
    val genres = series.optJSONArray("genres")
    val anime = series.optString("original_language") == "ja" && genres != null &&
        (0 until genres.length()).any { genres.optJSONObject(it)?.optInt("id") == 16 }
    val knownSeason = number.season ?: seasonHint ?: 1.takeIf { series.optInt("number_of_seasons") == 1 }
    // A new season in TMDB must not invalidate older anime packs named "Title - 06".
    // Numbering can restart, so prefer the original markers when the season was inferred.
    val season = knownSeason ?: 1.takeIf {
        anime && absoluteEpisode == episode && series.hasFirstSeasonEpisode(episode)
    } ?: return emptyList()
    if (season !in 1..999) return emptyList()
    fun forSeason(segments: List<SkipSegment>) =
        if (knownSeason == null) segments.map { it.copy(approximate = true) } else segments

    val seconds = (durationMs + 500) / 1_000
    val response = cachedSkipResponse("${config.scope}:skip:$imdb:$season:$episode:$seconds") {
        api.authorized("metadata/segments/series/$imdb/$season/$episode/$seconds")
    }
    val primary = forSeason(parseSkipSegments(response, durationMs))
    fun hasBestMatch(kind: SegmentKind) =
        primary.any { it.kind == kind && (knownSeason == null || !it.approximate) }
    if (!anime || (hasBestMatch(SegmentKind.INTRO) && hasBestMatch(SegmentKind.OUTRO) &&
            hasBestMatch(SegmentKind.RECAP))) return primary

    if (primary.isNotEmpty()) onPrimary(primary)
    val fallback = try {
        withTimeoutOrNull(8_000) { loadAnimeSkipSegments(api, id, imdb, season, episode, durationMs) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    val best = (primary + forSeason(fallback)).sortedBy { it.approximate }.distinctBy { it.kind }
    return trimOverlappingSegments(best)
}

private fun JSONObject.hasFirstSeasonEpisode(episode: Int): Boolean {
    val seasons = optJSONArray("seasons") ?: return false
    return (0 until seasons.length()).any { index ->
        val season = seasons.optJSONObject(index) ?: return@any false
        season.optInt("season_number") == 1 && episode in 1..season.optInt("episode_count")
    }
}

private suspend fun loadAnimeSkipSegments(
    api: ManagedApi, tmdb: String, imdb: String, season: Int, episode: Int, durationMs: Long,
): List<SkipSegment> {
    val catalogue = cachedSkipResponse("${api.config.scope}:anime:$imdb") {
        api.authorized("metadata/segments/mappings/$imdb")
    }
    val mal = animeSkipId(catalogue, tmdb, imdb, season, episode) ?: return emptyList()
    val response = cachedSkipResponse("${api.config.scope}:aniskip:$mal:$episode:$durationMs") {
        api.authorized("metadata/segments/anime/$mal/$episode/$durationMs")
    }
    return parseAnimeSkipSegments(response, durationMs)
}

internal fun animeSkipId(catalogue: JSONObject, tmdb: String, imdb: String, season: Int, episode: Int): Int? {
    val mappings = catalogue.optJSONObject("mappings") ?: return null
    if (mappings.optString("themoviedb_id") != tmdb || mappings.optString("imdb_id") != imdb) return null
    // ani.zip gives the Black Clover Jump Festa OVA the TV show's IMDb and TMDB IDs.
    // Correct only this collision, within the verified episode range of the TV entry.
    if (tmdb == "73223" && imdb == "tt7441658" && mappings.optInt("mal_id") == 33950 &&
        mappings.optString("type") == "OVA" && season == 1 && episode in 1..170) return 34572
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
            "recap" -> SegmentKind.RECAP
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
        val shifted = match == "shifted" && marker.optLong("offset_ms", Long.MAX_VALUE) in -15_000L..15_000L
        val approximate = match == "agnostic"
        if ((match != "exact" && !shifted && !approximate) || !(marker.optDouble("confidence") >= 0.7) ||
            start !in 0 until durationMs || end <= start || end > durationMs + 2_000 ||
            minOf(end, durationMs) - start < 5_000) {
            return@mapNotNull null
        }
        SkipSegment(kind, start, end.coerceAtMost(durationMs), approximate)
    }
    return trimOverlappingSegments(matches)
}

internal fun trimOverlappingSegments(matches: List<SkipSegment>): List<SkipSegment> {
    return matches.mapNotNull { segment ->
        val nextKind = when (segment.kind) {
            SegmentKind.RECAP -> SegmentKind.INTRO
            SegmentKind.OUTRO -> SegmentKind.PREVIEW
            else -> return@mapNotNull segment
        }
        val next = matches.firstOrNull { it.kind == nextKind } ?: return@mapNotNull segment
        if (next.startMs >= segment.endMs || next.endMs <= segment.startMs) return@mapNotNull segment
        if (next.startMs - segment.startMs < 5_000) return@mapNotNull null
        segment.copy(endMs = next.startMs, approximate = segment.approximate || next.approximate)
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
    val approximate: Boolean = false,
) {
    fun isValidFor(duration: Long) = startMs >= 0 && endMs > startMs && endMs <= duration

    fun contains(position: Long, duration: Long) = isValidFor(duration) && position in startMs until endMs
}
