package dev.mjwatch.core

import java.io.File

data class LocalEpisode(val item: OfflineDownload, val file: File)

/** One title, newest copies first. Keep the chosen copy and prefer its release and voice for neighbours. */
fun downloadedEpisodes(downloads: List<OfflineDownload>, selected: OfflineDownload? = null): List<OfflineDownload> =
    downloads.filter { it.state == OfflineState.READY && it.episode != null }
        .sortedWith(compareBy<OfflineDownload> { it.season ?: Int.MAX_VALUE }.thenBy { it.episode }
            .thenByDescending { it.id == selected?.id }
            .thenByDescending { it.releaseId == selected?.releaseId }
            .thenByDescending { selected != null && it.quality == selected.quality })
        .distinctBy { EpisodeNumber(it.season, it.episode) }

/** Keep online resume available when the current episode or its immediate successor is missing. */
fun List<OfflineDownload>.episodeToPlay(latest: Progress?): OfflineDownload? {
    if (latest == null) return firstOrNull()
    val current = firstOrNull { it.contentKey == latest.key }
    if (!latest.completed) return current
    val number = current?.let { EpisodeNumber(it.season, it.episode) } ?: episodeNumber(latest.path)
    val episode = number.episode ?: return null
    return firstOrNull { it.season == number.season && it.episode == episode + 1 &&
        (number.season != null || it.releaseId == latest.releaseId) }
}
