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
            val results = pages.map { page -> async { fetch(page.query, page.offset, page.cursor) } }.awaitAll()
            val pending = pages.zip(results).mapNotNull { (page, result) -> page.next(result) }
            val releases = deduplicate(results.flatMap { it.releases })
            val failures = results.flatMap { it.failures }.distinct()
            TitleReleaseSearch(::deduplicate, pending, SearchResult(
                releases, failures, more = pending.isNotEmpty(), nextCursor = pending.firstOrNull()?.cursor,
            ))
        }

        private fun deduplicate(releases: List<Release>) = releases.distinctBy { it.hash ?: it.id }
    }
}
