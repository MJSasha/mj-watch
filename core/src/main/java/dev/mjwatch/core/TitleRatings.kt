package dev.mjwatch.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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
private val Config.syncTitleRatings get() = historyEnabled && !demo

data class TitleRating(val title: Metadata, val score: Int, val ratedAt: Long) {
    internal fun json() = JSONObject().put("movie", JSONObject(title.json())).put("score", score).put("ratedAt", ratedAt)
}

class TitleRatings(context: Context, private val syncDao: SyncDao? = null) {
    private val app = context.applicationContext
    private val store = app.movieRatingsStore
    private fun prefix(config: Config) = "rating:${config.titleRatingScope}:"
    private fun key(config: Config, id: String) = stringPreferencesKey(prefix(config) + id)

    val promptEnabled = store.data.map { it[promptKey] ?: true }.distinctUntilChanged()

    suspend fun setPromptEnabled(enabled: Boolean) {
        store.edit { it[promptKey] = enabled }
    }

    fun observeRating(config: Config, id: String) = store.data.map { it[key(config, id)]?.let(::decode) }
        .let { local ->
            val dao = syncDao
            if (config.syncTitleRatings && dao != null) local.combine(dao.rating(config.scope, id)) { legacy, row ->
                if (row == null) legacy else row.takeUnless { it.deleted }?.let { decode(it.json) }
            } else local
        }.distinctUntilChanged()

    private fun local(config: Config) = store.data.map { preferences ->
        val prefix = prefix(config)
        preferences.asMap().filterKeys { it.name.startsWith(prefix) }
    }

    fun observe(config: Config) = local(config).map { values ->
        values.values.mapNotNull { (it as? String)?.let(::decode) }.associateBy { it.title.id }
    }.let { local ->
        val dao = syncDao
        if (config.syncTitleRatings && dao != null) local.combine(dao.ratings(config.scope)) { legacy, rows ->
            val merged = legacy.toMutableMap()
            for (row in rows) {
                merged.remove(row.entityKey)
                if (!row.deleted) decode(row.json)?.let { merged[row.entityKey] = it }
            }
            merged
        } else local
    }.map { ratings ->
        ratings.values.sortedWith(compareByDescending<TitleRating> { it.score }
            .thenByDescending { it.ratedAt }.thenBy { it.title.id })
    }.distinctUntilChanged()

    suspend fun setRating(config: Config, title: Metadata, score: Int?) {
        require(title.canBeRated)
        require(score == null || score in 1..10)
        val rating = score?.let { TitleRating(title, it, System.currentTimeMillis()) }
        if (config.syncTitleRatings && syncDao != null) {
            val value = rating?.json() ?: JSONObject().put("score", JSONObject.NULL).put("ratedAt", System.currentTimeMillis())
            SyncEngine(ManagedApi(config, SecretStore(app)), syncDao).enqueue("rating", title.id, value)
            return
        }
        store.edit { preferences ->
            val key = key(config, title.id)
            if (score == null) preferences.remove(key)
            // Keep the field name used by existing local ratings.
            else preferences[key] = requireNotNull(rating).json().toString()
        }
    }

    suspend fun importLegacy(config: Config, sync: SyncEngine): Boolean {
        if (!config.syncTitleRatings) return false
        val legacy = local(config).first()
        if (legacy.isEmpty()) return false
        val imported = sync.importRatings(legacy.values.mapNotNull { (it as? String)?.let(::decode) })
        store.edit { preferences ->
            for ((key, value) in legacy) if (preferences.asMap()[key] == value) preferences.remove(key)
        }
        return imported
    }

    private fun decode(raw: String): TitleRating? = runCatching {
        val json = JSONObject(raw)
        TitleRating(metadataFromJson(json.getJSONObject("movie").toString()),
            json.getInt("score"), json.getLong("ratedAt"))
    }.getOrNull()
}
