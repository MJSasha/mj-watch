package dev.mjwatch.core

import org.json.JSONObject

/** Only used for the selected title or episode. The server verifies the edition. */
fun Metadata.canCheckAnimetka(): Boolean = when (kind) {
    "tv" -> id.startsWith("tmdb:tv:") && (!animation || originalLanguage == "ja")
    "movie" -> id.startsWith("tmdb:movie:") && animation && originalLanguage == "ja"
    else -> false
}

data class AnimeSource(val season: Int, val episode: Int, val voices: Int, val quality: Int, val qualities: List<Int>)
data class AnimeVoice(
    val id: Int, val name: String, val qualities: List<Int>,
    val openingStartMs: Long? = null, val openingEndMs: Long? = null,
    val endingStartMs: Long? = null, val endingEndMs: Long? = null,
)
data class AnimeOptions(
    val voices: List<AnimeVoice>, val tid: Int, val quality: Int,
    // Absent on older servers. Zero means no voice has been selected yet.
    val preferredTid: Int? = null,
)

private val animeId = Regex("animetka:(tmdb:(tv|movie):[1-9][0-9]{0,9}):([1-9][0-9]{0,2})")
private val handleId = Regex("[A-Za-z0-9_-]{43}")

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
    val qualities = result.qualities()
    require(result.getInt("season") == season.season && result.getInt("episode") == episode)
    return AnimeSource(season.season, episode, result.getInt("voices"), result.getInt("quality"), qualities)
        .also { require(it.voices > 0 && it.quality in qualities) }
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
    return AnimeOptions(tracks, result.getInt("tid"), result.getInt("quality"), saved).also { selected ->
        require(selected.tid > 0 && (tid == 0 || tid == selected.tid))
        require(!remember || selected.preferredTid == tid)
        require(selected.quality in tracks.single { it.id == selected.tid }.qualities)
    }
}
