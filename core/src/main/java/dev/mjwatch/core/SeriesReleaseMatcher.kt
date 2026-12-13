package dev.mjwatch.core

private val seriesMarker = Regex(
    """^(?:s\d{1,2}(?:e\d{1,4})*|e\d{1,4}|\d{1,2}x\d{1,4}|(?:seasons?|сезон(?:ы|а|ов)?|episodes?|эпизод(?:ы|а|ов)?|сери[яий]) \d{1,4}|\d{1,2}(?: \d{1,2})* (?:seasons?|сезон(?:ы|а|ов)?))(?: |$)"""
)
private val releaseGroupPrefix = Regex("""^(?:\[[^\]]+\]\s*)+""")
private val editionPrefix = Regex("""^(?:us|uk|au|ca) """)
private val releaseSegmentSeparator = Regex("""\s+[/|]\s+""")

private enum class SeriesMatch { Confirmed, Unconfirmed }

class SeriesReleaseMatcher(series: Metadata, private val strict: Boolean = false) {
    private val names = listOfNotNull(series.title, series.originalTitle).map { it.normalizedTitle() }.toSet() - ""
    private val premiere = series.year

    fun matches(release: Release): Boolean = match(release) != null

    fun rank(releases: List<Release>): List<Release> = releases.mapNotNull { release ->
        match(release)?.let { release to it }
    }.sortedWith(compareBy<Pair<Release, SeriesMatch>> { it.second }.thenByDescending { it.first.seeds ?: -1 })
        .map { it.first }.distinctBy { it.hash ?: it.id }

    private fun match(release: Release): SeriesMatch? {
        if (release.categories.any { it in 1000..1999 || it == 4050 }) return null
        val full = matchPart(release.title, allowBareName = true)
        val aliases = if ('/' in release.title) release.title.split('/')
            .mapNotNull { matchPart(it, allowBareName = false) } else emptyList()
        val separated = matchSeparatedSeason(release.title)
        return (listOfNotNull(full, separated) + aliases).minOrNull()?.takeUnless { strict && it == SeriesMatch.Unconfirmed }
    }

    private fun matchSeparatedSeason(title: String): SeriesMatch? {
        val parts = title.split(releaseSegmentSeparator)
        val seasonIndex = parts.indexOfFirst { seriesMarker.containsMatchIn(it.normalizedTitle()) }
        if (seasonIndex <= 0) return null
        val titles = parts.take(seasonIndex)
        if (titles.any { it.normalizedTitle() in names }) return SeriesMatch.Confirmed
        return SeriesMatch.Unconfirmed.takeIf {
            titles.any { ':' in it && it.substringBefore(':').normalizedTitle() in names }
        }
    }

    private fun matchPart(part: String, allowBareName: Boolean): SeriesMatch? {
        val title = part.trimStart()
        return matchTitle(title.normalizedTitle(), allowBareName) ?: if (title.startsWith('['))
            matchTitle(title.replaceFirst(releaseGroupPrefix, "").normalizedTitle(), allowBareName) else null
    }

    private fun matchTitle(title: String, allowBareName: Boolean): SeriesMatch? = names.mapNotNull { name ->
        if (title == name && allowBareName) return@mapNotNull SeriesMatch.Unconfirmed
        if (!title.startsWith("$name ")) return@mapNotNull null
        val suffix = title.substring(name.length + 1).replaceFirst(editionPrefix, "")
        val year = suffix.substringBefore(' ').toIntOrNull()?.takeIf { it in 1900..2099 }
        when {
            year != null && premiere != null && year < premiere -> null
            year != null && year == premiere -> SeriesMatch.Confirmed
            seriesMarker.containsMatchIn(if (year == null) suffix else suffix.substringAfter(' ', "")) -> SeriesMatch.Confirmed
            year == null && (videoLabel.matchAt(suffix, 0) != null || suffix.substringBefore(' ') == "complete") -> SeriesMatch.Unconfirmed
            else -> null
        }
    }.minOrNull()
}
