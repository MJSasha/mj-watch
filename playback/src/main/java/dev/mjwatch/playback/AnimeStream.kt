package dev.mjwatch.playback

import dev.mjwatch.core.AnimeOptions
import dev.mjwatch.core.AnimeSeason
import dev.mjwatch.core.AnimeVoice
import dev.mjwatch.core.SegmentKind
import dev.mjwatch.core.SkipSegment
import dev.mjwatch.core.child
import dev.mjwatch.core.origin
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only the selected episode's MJ playback endpoint may receive Media3 requests. */
internal class AnimeStream(private val base: HttpUrl, val handle: String) {
    private val path = base.child("api/v1/playback/$handle/stream").encodedPath

    @Volatile private var activePlaylist: HttpUrl? = null

    fun allowsRoot(uri: String, episode: Int): Boolean = uri.toHttpUrlOrNull()?.let {
        episode > 0 && matchesAddress(it) && it.querySize == 1 && it.queryParameter("file") == episode.toString()
    } == true

    fun bind(episode: Int, view: String, selection: AnimeSelection?): HttpUrl = base.newBuilder()
        .encodedPath(path).addQueryParameter("file", episode.toString()).addQueryParameter("view", view)
        .apply {
            selection?.let {
                addQueryParameter("tid", it.tid.toString())
                addQueryParameter("quality", it.quality.toString())
            }
        }.build().also { activePlaylist = it }

    fun allows(url: HttpUrl): Boolean {
        val active = activePlaylist ?: return false
        if (!matchesAddress(url)) return false
        val parts = url.queryParameterValues("part")
        if (parts.isNotEmpty() && parts.singleOrNull()?.matches(playbackPart) != true) return false
        return url.querySize == active.querySize + parts.size && active.queryParameterNames.all {
            url.queryParameterValues(it) == active.queryParameterValues(it)
        }
    }

    private fun matchesAddress(url: HttpUrl): Boolean = handle.matches(playbackHandle) && url.isHttps &&
        url.origin() == base.origin() && url.username.isEmpty() && url.password.isEmpty() &&
        url.fragment == null && url.encodedPath == path

    companion object {
        private val playbackHandle = Regex("[A-Za-z0-9_-]{43}")
        private val playbackPart = Regex("[A-Za-z0-9_-]{22}")
    }
}

internal data class AnimeSelection(val tid: Int, val quality: Int) {
    fun forEpisode(options: AnimeOptions?): AnimeSelection? = options?.takeIf { it.tid == tid }?.voices
        ?.firstOrNull { it.id == tid && quality in it.qualities }?.let { this }
}

internal fun animeVoiceKey(profile: String, release: String): String? =
    AnimeSeason.parse(release)?.let { "anime-voice:$profile:${it.metadataId}" }

internal fun AnimeOptions.selection(previousQuality: Int? = null): AnimeSelection {
    val available = voices.firstOrNull { it.id == tid }?.qualities.orEmpty()
    return AnimeSelection(tid, previousQuality?.takeIf { it in available } ?: quality)
}

// A server preference wins even when unavailable on this episode. Only
// consult a device preference on old servers or before the first sync.
internal suspend fun AnimeOptions.withLocalVoice(localTid: Int, load: suspend (Int) -> AnimeOptions?): AnimeOptions {
    if ((preferredTid ?: 0) > 0 || localTid <= 0 || localTid == tid || voices.none { it.id == localTid }) return this
    return load(localTid)?.takeIf { it.tid == localTid } ?: this
}

internal fun AnimeVoice.segments(): List<SkipSegment> = buildList {
    val openingStart = openingStartMs
    val openingEnd = openingEndMs
    if (openingStart != null && openingEnd != null && openingStart >= 0 && openingEnd > openingStart)
        add(SkipSegment(SegmentKind.INTRO, openingStart, openingEnd))
    val endingStart = endingStartMs
    val endingEnd = endingEndMs
    if (endingStart != null && endingEnd != null && endingStart >= 0 && endingEnd > endingStart)
        add(SkipSegment(SegmentKind.OUTRO, endingStart, endingEnd))
}
