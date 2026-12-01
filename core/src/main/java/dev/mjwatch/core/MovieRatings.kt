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

fun isRateableMovie(id: String) = id == "demo:orbit" || movieId.matches(id)
val Config.movieRatingScope get() = if (demo) "demo:$profileKey" else profileKey

data class MovieRating(val movie: Metadata, val score: Int, val ratedAt: Long)

class MovieRatings(context: Context) {
    private val store = context.applicationContext.movieRatingsStore
    private fun prefix(config: Config) = "rating:${config.movieRatingScope}:"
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
        }.sortedWith(compareByDescending<MovieRating> { it.score }
            .thenByDescending { it.ratedAt }.thenBy { it.movie.id })
    }.distinctUntilChanged()

    suspend fun setRating(config: Config, movie: Metadata, score: Int?) {
        require(isRateableMovie(movie.id) && movie.kind == "movie")
        require(score == null || score in 1..10)
        store.edit { preferences ->
            val key = key(config, movie.id)
            if (score == null) preferences.remove(key)
            else preferences[key] = JSONObject().put("movie", JSONObject(movie.json()))
                .put("score", score).put("ratedAt", System.currentTimeMillis()).toString()
        }
    }

    private fun decode(raw: String): MovieRating {
        val json = JSONObject(raw)
        return MovieRating(metadataFromJson(json.getJSONObject("movie").toString()),
            json.getInt("score"), json.getLong("ratedAt"))
    }
}
