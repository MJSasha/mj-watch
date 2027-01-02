package dev.mjwatch.playback

import dev.mjwatch.core.appText
import dev.mjwatch.core.OfflineDownload
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Local playback queue; server file IDs and progress identities stay attached to each file. */
data class PlaybackEpisode(
    val uri: String,
    val path: String,
    val fileId: Int,
    val contentKey: String = "",
    val openingStartMs: Long? = null,
    val openingEndMs: Long? = null,
    val endingStartMs: Long? = null,
    val endingEndMs: Long? = null,
    val title: String? = null,
    val still: String? = null,
    // Download queues are rebuilt from the active profile on launch, never serialized into stream queues.
    val download: OfflineDownload? = null,
) {
    companion object {
        fun encode(episodes: List<PlaybackEpisode>): String = JSONArray().apply {
            episodes.forEach { episode ->
                put(JSONObject()
                    .put("uri", episode.uri).put("path", episode.path).put("fileId", episode.fileId)
                    .put("contentKey", episode.contentKey)
                    .put("openingStartMs", episode.openingStartMs).put("openingEndMs", episode.openingEndMs)
                    .put("endingStartMs", episode.endingStartMs).put("endingEndMs", episode.endingEndMs)
                    .put("title", episode.title).put("still", episode.still))
            }
        }.toString()

        fun decode(value: String?): List<PlaybackEpisode> = runCatching {
            val array = JSONArray(value ?: "[]")
            (0 until array.length()).map { index ->
                val entry = array.getJSONObject(index)
                PlaybackEpisode(
                    entry.getString("uri"), entry.getString("path"), entry.getInt("fileId"),
                    entry.optString("contentKey"), entry.marker("openingStartMs"), entry.marker("openingEndMs"),
                    entry.marker("endingStartMs"), entry.marker("endingEndMs"),
                    entry.optString("title").takeIf { !entry.isNull("title") && it.isNotBlank() },
                    entry.optString("still").takeIf { !entry.isNull("still") && it.isNotBlank() },
                )
            }
        }.getOrDefault(emptyList())
    }
}

private fun JSONObject.marker(key:String):Long? = if(isNull(key)) null else optLong(key,-1).takeIf {it>=0}

/** Keep the queue out of the Activity's Binder transaction, including during recreation. */
class PlaybackQueue private constructor(private val file:AtomicFile,val token:String) {
    fun read():List<PlaybackEpisode> = PlaybackEpisode.decode(file.readFully().decodeToString())

    fun write(episodes:List<PlaybackEpisode>) {
        val payload=PlaybackEpisode.encode(episodes).encodeToByteArray()
        val output=file.startWrite()
        try {
            output.write(payload)
            file.finishWrite(output)
        } catch(e:Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun delete() = file.delete()

    companion object {
        const val EXTRA="playbackQueue"

        fun create(cacheDir:File):PlaybackQueue = open(cacheDir,UUID.randomUUID().toString())!!

        fun open(cacheDir:File,token:String?):PlaybackQueue? {
            if(token==null||!runCatching {UUID.fromString(token).toString()==token}.getOrDefault(false))return null
            return PlaybackQueue(AtomicFile(File(cacheDir,"playback-$token.json")),token)
        }
    }
}

internal fun playbackEpisodeLabel(season: Int?, episode: Int?): String =
    listOfNotNull(season?.let { appText(R.string.player_season, it) }, episode?.let { appText(R.string.player_episode, it) }).joinToString(" · ")

internal fun PlaybackEpisode.episodeDisplayName(episode: Int?): String =
    episode?.let { appText(R.string.player_episode, it) } ?: path.replace('\\', '/').substringAfterLast('/')
        .filterNot(Char::isISOControl).trim().ifBlank { appText(R.string.player_video) }
