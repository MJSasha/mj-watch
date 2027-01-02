package dev.mjwatch.core

import org.json.JSONObject

/** Only used for the selected title or episode. The server verifies the edition. */
fun Metadata.canCheckAnimetka(): Boolean = when (kind) {
    "tv" -> id.startsWith("tmdb:tv:") && (!animation || originalLanguage == "ja")
    "movie" -> id.startsWith("tmdb:movie:") && animation && originalLanguage == "ja"
    else -> false
}

data class AnimeSource(
    val season: Int, val episode: Int, val voices: Int, val quality: Int, val qualities: List<Int>,
    val episodeCount: Int? = null,
) {
    fun matches(seasonFilter: Int?, qualityFilter: String) =
        (seasonFilter == null || seasonFilter == season) &&
            (qualityFilter == "Все" || qualities.any { "${it}p" == qualityFilter })
}

/** The last action in each season decides whether it can be resumed. */
fun seasonResumes(progress: List<Progress>): Map<Int, Progress> = progress.asSequence()
    .filter { it.completed || it.positionMs > 0 }
    .mapNotNull { row ->
        val number = episodeNumber(row.path)
        val season = number.season ?: return@mapNotNull null
        if (season !in 1..99 || (number.episode ?: 0) !in 1..9999) return@mapNotNull null
        season to row
    }.sortedByDescending { it.second.updatedAt }.distinctBy { it.first }
    .filter { it.second.canResume }.toMap()

fun animeSeasonsRoute(id: String, resumes: Map<Int, Progress>): String {
    require(id.matches(Regex("tmdb:tv:[1-9][0-9]{0,9}")))
    val query = resumes.toSortedMap().entries.joinToString(",") { (season, row) ->
        "$season.${requireNotNull(episodeNumber(row.path).episode)}"
    }
    return "anime/tv/${id.substringAfterLast(':')}/seasons" + if (query.isEmpty()) "" else "?resume=$query"
}
data class AnimeVoice(
    val id: Int, val name: String, val qualities: List<Int>,
    val openingStartMs: Long? = null, val openingEndMs: Long? = null,
    val endingStartMs: Long? = null, val endingEndMs: Long? = null,
)
data class AnimeOptions(
    val voices: List<AnimeVoice>, val tid: Int, val quality: Int,
    // Absent on older servers. Zero means no voice has been selected yet.
    val preferredTid: Int? = null,
    val downloads: Boolean = false,
)

private val animeId = Regex("animetka:(tmdb:(tv|movie):[1-9][0-9]{0,9}):([1-9][0-9]{0,2})")
internal val handleId = Regex("[A-Za-z0-9_-]{43}")

/** The season is the release. The progress key also includes the TMDB episode,
 * never a provider material, track, transport handle or signed URL. */
data class AnimeSeason(val metadataId: String, val season: Int) {
    val releaseId get() = "animetka:$metadataId:$season"
    val movie get() = metadataId.startsWith("tmdb:movie:")
    fun key(episode: Int) = "$releaseId|$episode"
    fun path(episode: Int) = if (movie) "Animetka.m3u8"
        else "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}.m3u8"

    fun route(episode: Int): String {
        require(parse(releaseId) == this && episode in 1..9999 && (!movie || episode == 1))
        return "anime/${metadataId.removePrefix("tmdb:").replace(':','/')}/$season/$episode"
    }

    companion object {
        fun parse(id: String?): AnimeSeason? {
            val match = animeId.matchEntire(id ?: return null) ?: return null
            return AnimeSeason(match.groupValues[1], match.groupValues[3].toInt())
                .takeUnless { it.movie && it.season != 1 }
        }
    }
}

fun JSONObject.animeHandle(expectedId: String): TorrentHandle {
    val season = requireNotNull(AnimeSeason.parse(expectedId))
    require(getString("hash") == expectedId)
    val handle = getString("id").also { require(handleId.matches(it)) }
    val rows = getJSONArray("episodes")
    require(rows.length() in 1..9999)
    var last = 0
    val files = List(rows.length()) {
        val episode = rows.getInt(it)
        require(episode in (last + 1)..9999 && (!season.movie || episode == 1))
        last = episode
        TorrentFile(episode, season.path(episode), 0, external = true)
    }
    return TorrentHandle(handle, files, expectedId)
}

private fun JSONObject.qualities(): List<Int> {
    val values = getJSONArray("qualities")
    return List(values.length()) { values.getInt(it) }.filter { it in 100..4320 }.distinct().sortedDescending()
}

suspend fun ManagedApi.animeSource(season: AnimeSeason, episode: Int): AnimeSource {
    val result = authorized(season.route(episode))
    return result.animeSourceRow().also { require(it.season == season.season && it.episode == episode) }
}

private fun JSONObject.animeSourceRow(): AnimeSource {
    val count = if (has("episodeCount")) getInt("episodeCount").also { require(it in 1..9999) } else null
    return AnimeSource(getInt("season"), getInt("episode"), getInt("voices"), getInt("quality"), qualities(), count)
        .also { require(it.season in 1..99 && it.episode in 1..9999 && it.voices > 0 && it.quality in it.qualities) }
}

fun JSONObject.animeSeasonSources(): List<AnimeSource> {
    val rows = getJSONArray("sources")
    require(rows.length() <= 99)
    return List(rows.length()) { rows.getJSONObject(it).animeSourceRow() }
        .also { list -> require(list.all { it.episodeCount != null } && list.distinctBy { it.season }.size == list.size) }
        .sortedBy { it.season }
}

suspend fun ManagedApi.animeOptions(
    handle: String, fileId: Int, tid: Int = 0, preferred: Boolean = false, remember: Boolean = false,
): AnimeOptions {
    require(handleId.matches(handle) && fileId in 1..9999 && tid >= 0)
    require((!preferred || tid == 0) && (!remember || tid > 0))
    val selector = when {
        tid > 0 -> "&tid=$tid"
        preferred -> "&preferred=1"
        else -> ""
    }
    val result = authorized("playback/$handle/options?file=$fileId$selector", if (remember) "PUT" else "GET")
    val voices = result.getJSONArray("voices")
    fun JSONObject.marker(key: String) = optLong(key, -1).takeIf { it >= 0 }
    val tracks = List(voices.length()) { i ->
        with(voices.getJSONObject(i)) {
            AnimeVoice(getInt("id"), getString("name"), qualities(),
                marker("openingStartMs") ?: 0L.takeIf { has("openingEndMs") }, marker("openingEndMs"),
                marker("endingStartMs") ?: 0L.takeIf { has("endingEndMs") }, marker("endingEndMs"))
        }
    }
    val saved = result.optInt("preferredTid", -1).takeIf { it >= 0 }
    return AnimeOptions(tracks, result.getInt("tid"), result.getInt("quality"), saved, result.optBoolean("downloads")).also { selected ->
        require(selected.tid > 0 && (tid == 0 || tid == selected.tid))
        require(!remember || selected.preferredTid == tid)
        require(selected.quality in tracks.single { it.id == selected.tid }.qualities)
    }
}

data class AnimeDownload(val voice: AnimeVoice, val height: Int) {
    init { require(voice.id > 0 && height in voice.qualities && height in 100..4320) }
}

fun AnimeVoice.segments(): List<SkipSegment> = buildList {
    val openingStart = openingStartMs
    val openingEnd = openingEndMs
    if (openingStart != null && openingEnd != null && openingStart >= 0 && openingEnd > openingStart)
        add(SkipSegment(SegmentKind.INTRO, openingStart, openingEnd))
    val endingStart = endingStartMs
    val endingEnd = endingEndMs
    if (endingStart != null && endingEnd != null && endingStart >= 0 && endingEnd > endingStart)
        add(SkipSegment(SegmentKind.OUTRO, endingStart, endingEnd))
}
