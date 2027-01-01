package dev.mjwatch.core

data class LibraryTitle(val entry:LibraryEntry,val metadata:Metadata?,val records:List<LibraryEntry>) {
    val key=entry.metadataId ?: entry.id
    val releaseIds=records.map {it.id}.toSet()
    fun progress(positions:Map<String,Progress>)=releaseIds.mapNotNull(positions::get).maxByOrNull {it.updatedAt}
    fun progress(positions:List<Progress>)=positions.filter {it.releaseId in releaseIds}.maxByOrNull {it.updatedAt}

    fun canContinue(positions: Map<String, Progress>): Boolean {
        val latest = progress(positions) ?: return false
        if (latest.canResume) return true
        if (!latest.completed) return false
        return when {
            metadata != null -> metadata.kind == "tv"
            entry.metadataId?.startsWith("tmdb:movie:") == true -> false
            entry.metadataId?.startsWith("tmdb:tv:") == true -> true
            else -> episodeNumber(latest.path).episode != null
        }
    }
}

/** Keep the order from SyncDao.libraryEntities even when an opening supplies the card. */
fun managedLibraryEntries(rows: List<SyncEntity>): List<LibraryEntry> {
    fun entries(kind: String) = rows.asSequence().filter { it.kind == kind }
        .mapNotNull { runCatching { it.libraryEntry() }.getOrNull() }
    val favorites = entries("favorite").filter { it.bookmarked }
        .mapIndexed { index, entry -> entry.copy(bookmarkOrder = index + 1L) }
        .associateByTo(linkedMapOf()) { it.id }
    val openings = entries("opening").map { entry ->
        val favorite = favorites.remove(entry.id)
        entry.copy(bookmarked = favorite != null, bookmarkOrder = favorite?.bookmarkOrder ?: 0)
    }.toList()
    return (openings + favorites.values).sortedByDescending { it.openedAt }
}

fun List<LibraryTitle>.watchLaterTitles() = filter { it.entry.bookmarked }
    .sortedWith(compareBy({ it.entry.bookmarkOrder }, { it.key }))

/** Retain release IDs for resume/deletion while presenting one title per film/series. */
fun libraryTitles(entries:List<LibraryEntry>,metadata:Map<String,Metadata>):List<LibraryTitle> =
    entries.groupBy {it.metadataId ?: it.id}.map {(id,records)->
        val latest=records.maxBy {it.openedAt}
        val item=metadata[id]
        val canonical=records.firstOrNull {it.id==id} ?: latest
        val firstBookmark = records.filter { it.bookmarked }.minOfOrNull { it.bookmarkOrder }
        LibraryTitle(canonical.copy(title=item?.title ?: canonical.title,openedAt=latest.openedAt,
            bookmarked=firstBookmark != null, bookmarkOrder=firstBookmark ?: 0),item,records)
    }.sortedByDescending {it.entry.openedAt}

/** A section editor cannot replace the current account with an old draft. */
fun Config.withSearchSettings(draft:Config) = copy(releaseSearchMode=draft.releaseSearchMode)

val Progress.canResume get() = positionMs > 0 && !completed

/** Episode identity comes from the saved file, including its season directory. */
fun Progress.episodeLabel():String? {
    val number=episodeNumber(path)
    return number.episode?.let {episode->number.season?.let {appTextOr(R.string.core_season_episode, "Сезон $it · Серия $episode", it, episode)} ?: appTextOr(R.string.core_episode, "Серия $episode", episode)}
}

fun Progress.animeSeason(): AnimeSeason? = AnimeSeason.parse(releaseId)?.takeIf {
    fileId in 1..9999 && (!it.movie || fileId == 1) && key == it.key(fileId) && path == it.path(fileId)
}

/** Synced progress keeps the torrent identity even when a device has no private release URL. */
fun Progress.resumeRelease(title:String,source:String):Release? {
    val hash=key.substringBefore('|')
    val size=key.substringAfterLast('|').toLongOrNull() ?: return null
    if(!hash.matches(Regex("[a-fA-F0-9]{40}"))||size<0) return null
    if(runCatching {contentKey(hash,path,size)}.getOrNull()!=key) return null
    return Release(releaseId,title,source,hash,magnet="magnet:?xt=urn:btih:$hash")
}
