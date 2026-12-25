package dev.mjwatch.core

private val seriesMarker = Regex(
    """^(?:tv )?(?:s\d{1,2}(?:e\d{1,4})*|e\d{1,4}|\d{1,2}x\d{1,4}""" +
        """|(?:seasons?|сезон(?:ы|а|ов)?|episodes?|эпизод(?:ы|а|ов)?|сери[яий]) \d{1,4}""" +
        """|\d{1,2}(?: \d{1,2})* (?:seasons?|сезон(?:ы|а|ов)?)""" +
        """|\d{1,4} (?:(?:из|of) \d{1,4}|эп|эпизодов|серий|episodes))(?: |$)"""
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
        val categories = release.categories
        if (categories.any { it in 1000..1999 || it == 4050 }) return null
        // Standalone dub tracks can have the same title and episode count as the video.
        if (categories.any { it in 3000..3999 } && categories.none { it in 2000..2999 || it in 5000..5999 }) return null
        val full = matchPart(release.title, allowBareName = true)
        if (full == SeriesMatch.Confirmed) return full
        val aliases = if ('/' in release.title || '|' in release.title) release.title.split('/', '|')
            .mapNotNull { matchPart(it, allowBareName = false) } else emptyList()
        val separated = matchSeparatedSeason(release.title)
        return (listOfNotNull(full, separated) + aliases).minOrNull()?.takeUnless { strict && it == SeriesMatch.Unconfirmed }
    }

    private fun matchSeparatedSeason(title: String): SeriesMatch? {
        val parts = title.replaceFirst(releaseGroupPrefix, "").split(releaseSegmentSeparator)
        if (parts.size < 2) return null
        var match: SeriesMatch? = null
        for (part in parts) {
            val name = part.normalizedTitle()
            // The season can stand alone or follow the last alias: "A / B / S01" or "A / B [S01]".
            if (seriesMarker.containsMatchIn(name)) return match?.takeIf { matchesSeriesDetails(name) }
            val details = part.indexOfAny(charArrayOf('[', '('))
            if (details >= 0) {
                val suffix = part.substring(details).normalizedTitle()
                return match?.takeIf { matchesSeriesDetails(suffix) }
            }
            if (name in names) match = SeriesMatch.Confirmed
            else if (match == null && ':' in part && part.substringBefore(':').normalizedTitle() in names)
                match = SeriesMatch.Unconfirmed
        }
        return null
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
        val year = suffix.leadingYear()
        when {
            year != null && year == premiere -> SeriesMatch.Confirmed
            matchesSeriesDetails(suffix, year) -> SeriesMatch.Confirmed
            year == null && (videoLabel.matchAt(suffix, 0) != null || suffix.substringBefore(' ') == "complete") -> SeriesMatch.Unconfirmed
            else -> null
        }
    }.minOrNull()

    private fun matchesSeriesDetails(suffix: String, year: Int? = suffix.leadingYear()): Boolean {
        val details = if (year == null) suffix else suffix.substringAfter(' ', "")
        val marker = seriesMarker.matchAt(details, 0) ?: return false
        // Trackers use both "[2023, TV, 13 эп.]" and "[S01] (2023)".
        val releaseYear = year ?: details.substring(marker.range.last + 1).leadingYear()
        return premiere == null || releaseYear == null || releaseYear >= premiere
    }

    private fun String.leadingYear() = substringBefore(' ').toIntOrNull()?.takeIf { it in 1900..2099 }
}
