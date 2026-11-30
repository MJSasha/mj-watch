package dev.mjwatch.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class TitleReleaseSearch private constructor(
    private val rank: (List<Release>) -> List<Release>,
    private val pending: List<Page>,
    val result: SearchResult,
) {
    private data class Page(val query: String, val offset: Int = 0, val cursor: String? = null) {
        fun next(result: SearchResult): Page? =
            if (result.more) copy(offset = offset + 1, cursor = result.nextCursor) else null
    }

    suspend fun loadMore(fetch: suspend (String, Int, String?) -> SearchResult): TitleReleaseSearch {
        val page = pending.firstOrNull() ?: return this
        val next = fetch(page.query, page.offset, page.cursor)
        val remaining = if (next.failures.isNotEmpty()) pending else listOfNotNull(page.next(next)) + pending.drop(1)
        return TitleReleaseSearch(rank, remaining, SearchResult(
            rank(result.releases + next.releases), next.failures,
            more = remaining.isNotEmpty(), nextCursor = remaining.firstOrNull()?.cursor))
    }

    companion object {
        suspend fun startMovie(movie: Metadata, fetch: suspend (String, Int, String?) -> SearchResult): TitleReleaseSearch {
            val matcher = MovieReleaseMatcher(movie)
            val broad = Page(movie.title)
            val focused = movie.year?.let { Page("${movie.title} $it") }
            val first = focused?.let { fetch(it.query, 0, null) }
            val ranked = matcher.rank(first?.releases.orEmpty())
            val fallback = if (ranked.count { matcher.match(it) == MovieReleaseMatch.Exact } < 3)
                fetch(broad.query, 0, null) else null
            val pending = listOfNotNull(fallback?.let(broad::next), focused?.let { page -> first?.let(page::next) })
            val releases = matcher.rank(ranked + fallback?.releases.orEmpty())
            val failures = (fallback ?: first)?.failures.orEmpty()
            return TitleReleaseSearch(matcher::rank, pending, SearchResult(releases, failures,
                more = pending.isNotEmpty(), nextCursor = pending.firstOrNull()?.cursor))
        }

        suspend fun startSeries(
            series: Metadata,
            fetch: suspend (String, Int, String?) -> SearchResult,
        ): TitleReleaseSearch = coroutineScope {
            val original = series.originalTitle?.trim()?.takeIf { it.isNotEmpty() }
            val pages = listOfNotNull(original, series.title.trim()).distinctBy { it.lowercase() }.map { Page(it) }
            val matcher = SeriesReleaseMatcher(series)
            val rank: (List<Release>) -> List<Release> = { releases ->
                releases.filter(matcher::matches).distinctBy { it.hash ?: it.id }
            }
            val broad = pages.map { first -> async {
                var page = first
                var result = fetch(page.query, page.offset, page.cursor)
                // ponytail: look ahead two cached pages per title, then let the release list continue paging.
                while (page.offset < 2 && result.nextCursor != null && result.failures.isEmpty() &&
                    result.releases.none(matcher::matches)) {
                    page = page.next(result) ?: break
                    result = fetch(page.query, page.offset, page.cursor)
                }
                page to result
            } }.awaitAll()
            val year = series.year
            val focused = if (year != null && broad.none { (_, result) ->
                    result.failures.isNotEmpty() || result.releases.any(matcher::matches)
                }) {
                pages.map { page -> async {
                    val dated = Page("${page.query} $year")
                    dated to fetch(dated.query, dated.offset, dated.cursor)
                } }.awaitAll()
            } else emptyList()
            val results = focused + broad
            val pending = results.mapNotNull { (page, result) ->
                if (page.offset > 0 && result.failures.isNotEmpty()) page else page.next(result)
            }
            TitleReleaseSearch(rank, pending, SearchResult(
                rank(results.flatMap { it.second.releases }), results.flatMap { it.second.failures }.distinct(),
                more = pending.isNotEmpty(), nextCursor = pending.firstOrNull()?.cursor,
            ))
        }
    }
}
