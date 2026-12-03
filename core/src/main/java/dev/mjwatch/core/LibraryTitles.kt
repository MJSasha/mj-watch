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

/** Retain release IDs for resume/deletion while presenting one title per film/series. */
fun libraryTitles(entries:List<LibraryEntry>,metadata:Map<String,Metadata>):List<LibraryTitle> =
    entries.groupBy {it.metadataId ?: it.id}.map {(id,records)->
        val latest=records.maxBy {it.openedAt}
        val item=metadata[id]
        val canonical=records.firstOrNull {it.id==id} ?: latest
        LibraryTitle(canonical.copy(title=item?.title ?: canonical.title,openedAt=latest.openedAt,
            bookmarked=records.any {it.bookmarked}),item,records)
    }.sortedByDescending {it.entry.openedAt}

/** A section editor cannot replace the current account with an old draft. */
fun Config.withSearchSettings(draft:Config): Config {
    val preferences = copy(releaseSearchMode=draft.releaseSearchMode,managedSearchProvider=draft.managedSearchProvider)
    return if (managed) preferences else preferences.copy(jackett=draft.jackett.trim().ifBlank {Config().jackett},
        indexers=draft.indexers,releaseApi=draft.releaseApi,torznabPaths=draft.torznabPaths,localHttp=draft.localHttp)
}

val Progress.canResume get() = positionMs > 0 && !completed

/** Episode identity comes from the saved file, including its season directory. */
fun Progress.episodeLabel():String? {
    val number=episodeNumber(path)
    return number.episode?.let {episode->number.season?.let {appTextOr(R.string.core_season_episode, "Сезон $it · Серия $episode", it, episode)} ?: appTextOr(R.string.core_episode, "Серия $episode", episode)}
}

/** Synced progress keeps the torrent identity even when a device has no private release URL. */
fun Progress.resumeRelease(title:String,source:String):Release? {
    val hash=key.substringBefore('|')
    val size=key.substringAfterLast('|').toLongOrNull() ?: return null
    if(!hash.matches(Regex("[a-fA-F0-9]{40}"))||size<0) return null
    if(runCatching {contentKey(hash,path,size)}.getOrNull()!=key) return null
    return Release(releaseId,title,source,hash,magnet="magnet:?xt=urn:btih:$hash")
}
