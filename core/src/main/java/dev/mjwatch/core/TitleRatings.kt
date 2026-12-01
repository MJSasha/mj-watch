package dev.mjwatch.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.movieRatingsStore by preferencesDataStore("movie-ratings")
private val promptKey = booleanPreferencesKey("prompt-after-playback")
private val movieId = Regex("tmdb:movie:[0-9]+")
private val seriesId = Regex("tmdb:tv:[0-9]+")

fun isRateableMovie(id: String) = id == "demo:orbit" || movieId.matches(id)
val Metadata.canBeRated get() = when (kind) {
    "movie" -> isRateableMovie(id)
    "tv" -> id == "demo:series" || seriesId.matches(id)
    else -> false
}
val Config.titleRatingScope get() = if (demo) "demo:$profileKey" else profileKey

data class TitleRating(val title: Metadata, val score: Int, val ratedAt: Long)

class TitleRatings(context: Context) {
    private val store = context.applicationContext.movieRatingsStore
    private fun prefix(config: Config) = "rating:${config.titleRatingScope}:"
    private fun key(config: Config, id: String) = stringPreferencesKey(prefix(config) + id)

    val promptEnabled = store.data.map { it[promptKey] ?: true }.distinctUntilChanged()

    suspend fun setPromptEnabled(enabled: Boolean) {
        store.edit { it[promptKey] = enabled }
    }

    fun observeRating(config: Config, id: String) = store.data.map { preferences ->
        preferences[key(config, id)]?.let(::decode)
    }.distinctUntilChanged()

    fun observe(config: Config) = store.data.map { preferences ->
        val prefix = prefix(config)
        preferences.asMap().mapNotNull { (key, value) ->
            (value as? String)?.takeIf { key.name.startsWith(prefix) }?.let(::decode)
        }.sortedWith(compareByDescending<TitleRating> { it.score }
            .thenByDescending { it.ratedAt }.thenBy { it.title.id })
    }.distinctUntilChanged()

    suspend fun setRating(config: Config, title: Metadata, score: Int?) {
        require(title.canBeRated)
        require(score == null || score in 1..10)
        store.edit { preferences ->
            val key = key(config, title.id)
            if (score == null) preferences.remove(key)
            // Keep the field name used by existing local ratings.
            else preferences[key] = JSONObject().put("movie", JSONObject(title.json()))
                .put("score", score).put("ratedAt", System.currentTimeMillis()).toString()
        }
    }

    private fun decode(raw: String): TitleRating {
        val json = JSONObject(raw)
        return TitleRating(metadataFromJson(json.getJSONObject("movie").toString()),
            json.getInt("score"), json.getLong("ratedAt"))
    }
}
