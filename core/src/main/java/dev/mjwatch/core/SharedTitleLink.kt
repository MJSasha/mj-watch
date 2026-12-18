package dev.mjwatch.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

private const val SHARED_TITLE_PATH = "/mj-watch/title/"
private const val MAX_SHARED_TITLE_LENGTH = 256
private const val MAX_SHARED_LINK_LENGTH = 8192

data class SharedTitle(val title: String, val id: String? = null, val year: Int? = null) {
    val kind: String? get() = id?.let(::sharedTitleKind)
}

private fun sharedTitleKind(id: String): String? = when (id) {
    "demo:orbit" -> "movie"
    "demo:series" -> "tv"
    else -> tmdbTitleIdPattern.matchEntire(id)?.destructured?.let { (kind, number) ->
        kind.takeIf { (number.toLongOrNull() ?: 0) > 0 }
    }
}

fun sharedTitleLink(title: String, id: String?, year: Int?): String {
    val text = title.filterNot(Char::isISOControl).trim().take(MAX_SHARED_TITLE_LENGTH)
    val fields = listOfNotNull(
        "v" to "1",
        "t" to text,
        id?.takeIf { sharedTitleKind(it) != null }?.let { "id" to it },
        year?.takeIf { it in 1..9999 }?.let { "y" to it.toString() },
    )
    val fragment = fields.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
    return "https://$INVITATION_HOST$SHARED_TITLE_PATH#$fragment"
}

fun isSharedTitleLink(raw: String): Boolean =
    runCatching { URI(raw).isSharedTitleRoute() }.getOrDefault(false)

fun decodeSharedTitleLink(raw: String): SharedTitle? = runCatching {
    require(raw.length <= MAX_SHARED_LINK_LENGTH)
    val uri = URI(raw)
    require(uri.isSharedTitleRoute() && uri.rawQuery == null && uri.port == -1 && uri.rawUserInfo == null)
    val fields = mutableMapOf<String, String>()
    for (part in requireNotNull(uri.rawFragment).split('&')) {
        val key = part.substringBefore('=')
        require(key in setOf("v", "t", "id", "y") && '=' in part && key !in fields)
        fields[key] = URLDecoder.decode(part.substringAfter('='), "UTF-8")
    }
    require(fields["v"] == "1")
    val title = requireNotNull(fields["t"]).trim()
    require(title.length in 1..MAX_SHARED_TITLE_LENGTH && title.none(Char::isISOControl))
    val id = fields["id"]?.also { require(sharedTitleKind(it) != null) }
    val year = fields["y"]?.let { requireNotNull(it.toIntOrNull()).also { value -> require(value in 1..9999) } }
    SharedTitle(title, id, year)
}.getOrNull()

private fun URI.isSharedTitleRoute(): Boolean =
    (scheme == "https" && host == INVITATION_HOST && rawPath == SHARED_TITLE_PATH) ||
        (scheme == "mjwatch" && host == "title" && rawPath == "/")
