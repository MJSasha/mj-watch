package dev.mjwatch.core

private val seriesMarker = Regex(
    """^(?:s\d{1,2}(?:e\d{1,4})*|\d{1,2}x\d{1,4}|(?:seasons?|сезон(?:ы|а|ов)?) \d{1,2}|\d{1,2}(?: \d{1,2})* (?:seasons?|сезон(?:ы|а|ов)?)|complete(?: series)?)(?: |$)"""
)
private val releaseGroupPrefix = Regex("""^(?:\[[^\]]+\]\s*)+""")

class SeriesReleaseMatcher(series: Metadata) {
    private val names = listOfNotNull(series.title, series.originalTitle).map { it.normalizedTitle() }.toSet() - ""
    private val premiere = series.year

    fun matches(release: Release): Boolean = matchesPart(release.title, allowBareName = true) ||
        ('/' in release.title && release.title.split('/').any { matchesPart(it, allowBareName = false) })

    private fun matchesPart(part: String, allowBareName: Boolean): Boolean {
        val title = part.trimStart()
        return matchesTitle(title.normalizedTitle(), allowBareName) || (title.startsWith('[') &&
            matchesTitle(title.replaceFirst(releaseGroupPrefix, "").normalizedTitle(), allowBareName))
    }

    private fun matchesTitle(title: String, allowBareName: Boolean): Boolean = names.any { name ->
        if (title == name) return@any allowBareName
        if (!title.startsWith("$name ")) return@any false
        val suffix = title.substring(name.length + 1)
        val year = suffix.substringBefore(' ').toIntOrNull()?.takeIf { it in 1900..2099 }
        if (year == null) return@any seriesMarker.containsMatchIn(suffix) || videoLabel.matchAt(suffix, 0) != null
        year == premiere || (premiere == null || year > premiere) &&
            seriesMarker.containsMatchIn(suffix.substringAfter(' ', ""))
    }
}
