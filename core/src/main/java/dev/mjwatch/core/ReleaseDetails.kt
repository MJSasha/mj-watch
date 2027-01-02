package dev.mjwatch.core

/** Labels are inferred from source titles, never a guarantee about actual tracks. */
private val resolutionPattern=Regex("(?iu)(?<![0-9a-z])(4320p|2160p|1440p|1080[pi]|720p|576p|480p|360p|4k|uhd)(?![0-9a-z])")
private val numberPrefixes=Regex("(?iu)[se]")
private val numberSeparators=Regex("[,;+]\\s*")
private val rangeSeparator=Regex("\\s*[-–]\\s*")
private const val SEASON_NUMBERS="[0-9]{1,2}(?:\\s*(?:[-–,;+]\\s*S?\\s*)[0-9]{1,2})*"
private val seasonPatterns=listOf(
    Regex("(?iu)(?<![a-z0-9])S($SEASON_NUMBERS)(?=E[0-9]|[^a-z0-9]|$)"),
    Regex("(?iu)(?<![0-9])([0-9]{1,2})x[0-9]{1,3}(?![0-9])"))
private val seasonBeforeLabel=Regex("(?iu)(?<![\\p{L}\\p{N}])S?($SEASON_NUMBERS)\\s*$")
private val seasonAfterLabel=Regex("(?iu)^\\s*[: №]*S?($SEASON_NUMBERS)(?![0-9])")
private val seasonLabel=Regex("(?iu)(?<![\\p{L}\\p{N}])(?:сезон(?:ы|ов|а)?|seasons?)(?!\\p{L})")
private val episodeMarker=Regex("(?iu)(?:S[0-9]{1,2}\\s*E|(?<![a-z])E|(?<![0-9])[0-9]{1,2}x|серия\\s*[: №]*|эпизод\\s*[: №]*|episode\\s*[: №]*)([0-9]{1,4})(?![0-9])")
private val episodePrefix=Regex("^([0-9]{1,3})(?:[ ._-]|$)")
private val episodeAfterTitle = Regex("""(?i)\s+[-–]\s+(\d{1,3})(?:v\d+)?(?=\s*(?:\[|\(|$))""")
private val bracketedEpisode = Regex("""(?i)(?:^|[ ._-])\[(\d{1,3})(?:v\d+)?\](?=$|[ ._\[(-])""")
private val resolutionHeights = setOf(240, 360, 480, 540, 576, 720)
// Later parts can restart their numbering, so only the first part maps directly to season episodes.
private val firstTvPartEpisode = Regex("""(?i)(?<![\p{L}\p{N}])TV-(\d{1,2})\s+Part\s+0?1\s+(\d{1,3})(?=\s*(?:\[|\(|$))""")

fun releaseResolution(title:String):String {
    val value=resolutionPattern.find(title)?.value?.lowercase()
    return when(value) {"4k","uhd"->"2160p";null->"Не указано";else->value}
}

private fun numberList(raw:String,max:Int):Set<Int> = raw.replace(numberPrefixes,"").split(numberSeparators).flatMap {part->
    val range=part.trim().split(rangeSeparator)
    val first=range.firstOrNull()?.toIntOrNull()
    val last=range.lastOrNull()?.toIntOrNull()
    if(first==null||last==null||first !in 0..max||last !in first..max||last-first>500) emptyList() else (first..last).toList()
}.toSet()

fun seasonNumbers(title:String):Set<Int> {
    val labelled=seasonLabel.findAll(title).flatMap {marker->
        // In "1-3 сезоны: 1-24 серии", the numbers after the label describe episodes.
        val match=seasonBeforeLabel.find(title.substring(0,marker.range.first)) ?: seasonAfterLabel.find(title.substring(marker.range.last+1))
        match?.let {numberList(it.groupValues[1],99)} ?: emptySet()
    }
    return (seasonPatterns.flatMap {pattern->pattern.findAll(title).flatMap {numberList(it.groupValues[1],99)}}+labelled).toSet()
}

data class EpisodeNumber(val season:Int?,val episode:Int?)

private fun animeEpisodeInName(name: String): Int? {
    episodeAfterTitle.find(name)?.let { return it.groupValues[1].toInt() }
    // AniLibria uses Title_[04]_[Group]_[Quality]. A bare [720] can also be the resolution.
    return bracketedEpisode.find(name)?.groupValues?.get(1)?.toInt()
        ?.takeUnless { it in resolutionHeights }
}

internal fun animeEpisodeNumber(path: String): Int? =
    animeEpisodeInName(path.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.'))

private val markedReleaseEpisodes = Regex(
    """(?i)(?<![a-z0-9])(?:S(\d{1,2})[ ._-]*E|(\d{1,2})x)(\d{1,4})((?:[ ._]*E\d{1,4}|[ ._]*[-–][ ._]*E?\d{1,4})*)(?![a-z0-9])"""
)
private val listedReleaseEpisodes = Regex(
    """(?iu)(?<![\p{L}\p{N}])(\d{1,4}(?:\s*[-–]\s*\d{1,4})?)\s*(?:серия|серии|серий|эпизод(?:ы|ов)?|episodes?)(?!\p{L})"""
)
private val episodeRangeSuffix = Regex("""[ ._]*[-–][ ._]*[Ee]?(\d{1,4})""")
private val episodeListSuffix = Regex("""[Ee](\d{1,4})""")

/** Season packs without an episode range remain candidates for the file picker. */
fun releaseMayContainEpisode(title: String, episode: EpisodeNumber): Boolean {
    val seasons = seasonNumbers(title)
    if (seasons.isNotEmpty() && episode.season !in seasons) return false
    if (!markedReleaseEpisodes.containsMatchIn(title) &&
        (seasons.size != 1 || !listedReleaseEpisodes.containsMatchIn(title))) return true
    return releaseContainsEpisode(title, episode)
}

internal fun releaseContainsEpisode(title: String, episode: EpisodeNumber): Boolean {
    val number = episode.episode ?: return false
    if (markedReleaseEpisodes.findAll(title).any { match ->
            val (_, s, x, first, suffix) = match.groupValues
            val start = first.toInt()
            val end = episodeRangeSuffix.matchEntire(suffix)?.groupValues?.get(1)?.toInt()
            (s.ifEmpty { x }.toInt() == episode.season) &&
                (number == start || (end != null && end - start <= 500 && number in start..end) ||
                    (end == null && '-' !in suffix && '–' !in suffix &&
                        episodeListSuffix.findAll(suffix).any { it.groupValues[1].toInt() == number }))
        }) return true
    return seasonNumbers(title).singleOrNull() == episode.season &&
        listedReleaseEpisodes.findAll(title).any { number in numberList(it.groupValues[1], 9999) }
}

fun episodeNumber(path:String):EpisodeNumber {
    val normalized=path.replace('\\','/')
    val name=normalized.substringAfterLast('/').substringBeforeLast('.')
    val season=normalized.split('/').asReversed().firstNotNullOfOrNull {seasonNumbers(it).singleOrNull()}
    val marked=episodeMarker.find(name)?.groupValues?.get(1)?.toIntOrNull()
    val tvPart = firstTvPartEpisode.find(name)
    return EpisodeNumber(
        season ?: tvPart?.groupValues?.get(1)?.toIntOrNull(),
        marked ?: tvPart?.groupValues?.get(2)?.toIntOrNull()
            ?: episodePrefix.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: animeEpisodeInName(name),
    )
}

private val voicePatterns=listOf(
        "LostFilm" to "lost[ ._-]?film", "NewStudio" to "new[ ._-]?studio",
        "HDrezka" to "hdrezka(?:[ ._-]+studio)?", "Кубик в Кубе" to "кубик[ ._-]+в[ ._-]+кубе",
        "Кураж-Бамбей" to "кураж[ ._-]*бамбей", "Кинопоиск" to "кинопоиск",
        "AlexFilm" to "alex[ ._-]?film", "RuDub" to "rudub", "AniLibria" to "anilibria",
        "SoftBox" to "soft[ ._-]?box", "High Hopes" to "high[ ._-]?hopes",
        "Green Tea" to "green[ ._-]?tea", "DubLikTV" to "dublik[ ._-]?tv",
        "AniDub" to "anidub", "Дубляж" to "дубляж|дублированн[а-я]*|dub",
        "Многоголосая" to "многоголос[а-я]*|mvo", "Двухголосая" to "двухголос[а-я]*|dvo",
        "Одноголосая" to "одноголос[а-я]*|vo", "Оригинал" to "оригинал|original")
    .map {(label,pattern)->label to Regex("(?iu)(?<![a-zа-яё0-9])(?:$pattern)(?![a-zа-яё0-9])")}

fun releaseVoices(title:String):Set<String> = voicePatterns.mapNotNullTo(linkedSetOf()) {(label,pattern)->
    label.takeIf {pattern.containsMatchIn(title)}
}

/** Display filter values without changing keys used for matching or saved preferences. */
fun releaseFacetLabel(value: String): String {
    val label = when (value) {
        "Все" -> R.string.core_release_filter_all
        "Не указано" -> R.string.core_release_resolution_unknown
        "Дубляж" -> R.string.core_release_voice_dub
        "Многоголосая" -> R.string.core_release_voice_multiple
        "Двухголосая" -> R.string.core_release_voice_two
        "Одноголосая" -> R.string.core_release_voice_one
        "Оригинал" -> R.string.core_release_voice_original
        else -> return value
    }
    return appTextOr(label, value)
}

data class ReleaseFilter(val quality:String="Все",val season:Int?=null,val voice:String?=null) {
    fun matches(release:Release):Boolean = (quality=="Все"||release.resolution==quality)&&
        (season==null||season in seasonNumbers(release.title))&&(voice==null||voice in releaseVoices(release.title))
}

fun sortedVideoFiles(files:List<TorrentFile>):List<TorrentFile> = files
    .map {Triple(it,episodeNumber(it.path),it.path.lowercase())}
    .sortedWith(compareBy<Triple<TorrentFile,EpisodeNumber,String>> {it.second.season ?: Int.MAX_VALUE}
        .thenBy {it.second.episode ?: Int.MAX_VALUE}.thenBy {it.third})
    .map {it.first}

fun nextEpisodeFile(files: List<TorrentFile>, watchedPath: String): TorrentFile? {
    val watched = episodeNumber(watchedPath)
    val episode = watched.episode ?: return null
    val season = watched.season ?: 1
    return files.asSequence().filter { it.video && !it.sample }.mapNotNull { file ->
        val next = episodeNumber(file.path)
        val nextEpisode = next.episode ?: return@mapNotNull null
        val nextSeason = next.season ?: season
        Triple(file, nextSeason, nextEpisode).takeIf {
            nextSeason > season || nextSeason == season && nextEpisode > episode
        }
    }.minWithOrNull(compareBy({ it.second }, { it.third }, { it.first.path.lowercase() }))?.first
}

fun seasonDownloadFiles(files: List<TorrentFile>, releaseTitle: String, season: Int): List<TorrentFile> {
    val videos = files.filter { it.video && !it.sample && it.size > 0 && it.serverFileId > 0 }
    val indexed = videos.map { it to episodeNumber(it.path) }
    val namedSeasons = seasonNumbers(releaseTitle) + indexed.mapNotNull { it.second.season }
    val singleSeason = namedSeasons.singleOrNull()
    return indexed.filter { (_, number) ->
        number.season == season || (number.season == null && singleSeason == season && number.episode != null)
    }.map { it.first }
}

/** Only offer a numbered episode when its mapping to a downloadable file is unique. */
fun downloadCandidates(
    files: List<TorrentFile>, release: Release, season: Int?, episode: Int?, catalog: List<Int>?,
): List<TorrentFile> {
    val ids = files.groupingBy { it.serverFileId }.eachCount()
    AnimeSeason.parse(release.id)?.let { source ->
        if (source.movie != (season == null) || source.season != (season ?: 1)) return emptyList()
        return files.filter {
            val n = it.serverFileId
            it.external && n in 1..9999 && ids[n] == 1 && it.path == source.path(n) &&
                (!source.movie || n == 1) && (episode == null || episode == n) &&
                (episode != null || catalog == null || n in catalog)
        }.sortedBy { it.serverFileId }
    }
    val eligible = files.filter { !it.external && ids[it.serverFileId] == 1 }
    if (season == null) return listOfNotNull(automaticPlaybackFile(eligible, release, null, null, false))
    val matches = seasonDownloadFiles(eligible, release.title, season).ifEmpty {
        if (season == 1 && seasonNumbers(release.title).isEmpty() && eligible.none { episodeNumber(it.path).season != null })
            eligible.filter { it.video && !it.sample && it.size > 0 && it.serverFileId > 0 }
        else emptyList()
    }.groupBy { episodeNumber(it.path).episode }
    if (episode != null) {
        val numbered = matches[episode]
        return if (numbered != null) listOfNotNull(numbered.singleOrNull())
        else listOfNotNull(automaticPlaybackFile(eligible, release, season, episode, false))
    }
    return matches.keys.filterNotNull().filter { catalog == null || it in catalog }.sorted()
        .mapNotNull { matches[it]?.singleOrNull() }
}

fun automaticPlaybackFile(
    files: List<TorrentFile>, release: Release, season: Int?, episode: Int?, demo: Boolean,
): TorrentFile? {
    val videos = files.filter { it.video && !it.sample && it.size > 0 && it.serverFileId > 0 }
    if (season != null && episode != null) {
        val matchingSeason = seasonDownloadFiles(videos, release.title, season)
        val candidates = matchingSeason.ifEmpty {
            if (season == 1 && seasonNumbers(release.title).isEmpty() &&
                videos.none { episodeNumber(it.path).season != null }) videos else emptyList()
        }
        return candidates.filter { episodeNumber(it.path).episode == episode }.maxByOrNull { it.size }
            ?: videos.singleOrNull()?.takeIf { file ->
                val named = episodeNumber(release.title)
                val actual = episodeNumber(file.path)
                named.episode == episode && (named.season ?: 1) == season &&
                    actual.episode == null && (actual.season == null || actual.season == season)
            }
    }
    if (demo) return videos.firstOrNull()
    videos.singleOrNull()?.let { return it }
    if (videos.any { episodeNumber(it.path).episode != null }) return null
    val largest = videos.sortedByDescending { it.size }.take(2)
    return largest.firstOrNull()?.takeIf { largest.size == 2 && it.size / 2 >= largest.last().size }
}
