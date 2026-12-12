package dev.mjwatch.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

fun rankReleaseQuery(query: String, mode: ReleaseSearchMode, releases: List<Release>): List<Release> {
    if (mode == ReleaseSearchMode.Raw) return releases
    val phrase = query.normalizedTitle()
    if (phrase.isEmpty()) return releases
    val (literal, alternatives) = releases.sortedByDescending { it.seeds ?: -1 }
        .partition { " $phrase " in " ${it.title.normalizedTitle()} " }
    return if (mode == ReleaseSearchMode.Strict) literal else literal + alternatives
}

class TitleReleaseSearch private constructor(
    private val rank: (List<Release>) -> List<Release>,
    private val pending: List<Page>,
    val result: SearchResult,
) {
    private data class Page(val query: String, val offset: Int = 0, val cursor: String? = null) {
        fun next(result: SearchResult): Page? =
            if (result.more && (result.nextCursor == null || result.nextCursor != cursor))
                copy(offset = offset + 1, cursor = result.nextCursor) else null
    }

    suspend fun loadMore(fetch: suspend (String, Int, String?) -> SearchResult, continueAfterFailure: Boolean = false): TitleReleaseSearch {
        val page = pending.firstOrNull() ?: return this
        val next = fetch(page.query, page.offset, page.cursor)
        val remaining = when {
            next.failures.isEmpty() -> listOfNotNull(page.next(next)) + pending.drop(1)
            continueAfterFailure -> listOfNotNull(page.next(next)?.takeIf { next.releases.isNotEmpty() }) + pending.drop(1)
            else -> pending
        }
        return TitleReleaseSearch(rank, remaining, SearchResult(
            rank(result.releases + next.releases),
            if (continueAfterFailure) (result.failures + next.failures).distinct() else next.failures,
            more = remaining.isNotEmpty(), nextCursor = remaining.firstOrNull()?.cursor))
    }

    companion object {
        suspend fun start(item: Metadata, mode: ReleaseSearchMode, includeBroadMovieSearch: Boolean = false,
            fetch: suspend (String, Int, String?) -> SearchResult): TitleReleaseSearch {
            if (mode == ReleaseSearchMode.Raw) {
                val page = Page(item.title)
                val result = fetch(page.query, page.offset, page.cursor)
                return TitleReleaseSearch({ it.distinctBy(Release::id) }, listOfNotNull(page.next(result)), result)
            }
            val strict = mode == ReleaseSearchMode.Strict
            return if (item.kind == "tv") startSeries(item, strict, fetch) else startMovie(item, strict, includeBroadMovieSearch, fetch)
        }

        suspend fun startMovie(movie: Metadata, strict: Boolean = false, includeBroadSearch: Boolean = false,
            fetch: suspend (String, Int, String?) -> SearchResult): TitleReleaseSearch {
            val matcher = MovieReleaseMatcher(movie, strict)
            val broad = Page(movie.title)
            val focused = movie.year?.let { Page("${movie.title} $it") }
            val first = focused?.let { fetch(it.query, 0, null) }
            val ranked = matcher.rank(first?.releases.orEmpty())
            val fallback = if (includeBroadSearch || ranked.count { matcher.match(it) == MovieReleaseMatch.Exact } < 3)
                fetch(broad.query, 0, null) else null
            val pending = listOfNotNull(fallback?.let(broad::next), focused?.let { page -> first?.let(page::next) })
            val releases = matcher.rank(ranked + fallback?.releases.orEmpty())
            val failures = (fallback ?: first)?.failures.orEmpty()
            return TitleReleaseSearch(matcher::rank, pending, SearchResult(releases, failures,
                more = pending.isNotEmpty(), nextCursor = pending.firstOrNull()?.cursor))
        }

        suspend fun startSeries(
            series: Metadata,
            strict: Boolean = false,
            fetch: suspend (String, Int, String?) -> SearchResult,
        ): TitleReleaseSearch = coroutineScope {
            val original = series.originalTitle?.trim()?.takeIf { it.isNotEmpty() }
            val pages = listOfNotNull(original, series.title.trim()).distinctBy { it.lowercase() }.map { Page(it) }
            val matcher = SeriesReleaseMatcher(series, strict)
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
            TitleReleaseSearch(matcher::rank, pending, SearchResult(
                matcher.rank(results.flatMap { it.second.releases }), results.flatMap { it.second.failures }.distinct(),
                more = pending.isNotEmpty(), nextCursor = pending.firstOrNull()?.cursor,
            ))
        }
    }
}
