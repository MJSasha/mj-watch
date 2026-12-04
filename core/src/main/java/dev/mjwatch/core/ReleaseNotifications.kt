package dev.mjwatch.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReleaseNotifications : JobService() {
    private var scan: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        scan = CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8 * 60_000L) { checkLibrary() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("ReleaseNotifications", "Library check failed: ${error.javaClass.simpleName}")
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scan?.cancel()
        scan = null
        return false
    }

    private suspend fun checkLibrary() {
        val settings = Settings(this)
        val config = settings.config.first()
        val prefs = preferences(this)
        val enabledAt = prefs.getLong(config.profileKey, 0)
        if (enabledAt == 0L || config.demo || config.metadataProvider != "tmdb" || !allowed(this)) return
        val secrets = SecretStore(this)
        val api = if (config.historyEnabled) ManagedApi(config, secrets) else null
        if (config.managed && api == null) return
        val client = if (api != null && runCatching { endpoint(config.jackett).origin() == api.base.origin() }.getOrDefault(false))
            api.client else guardedClient(config)
        val tmdb = TmdbAdapter(secrets.get("tmdb"), guardedClient(config))
        val repository = TorznabRepository(config, secrets.get("jackett:${config.jackett}"), client, api)
        val db = Room.databaseBuilder(this, WatchDatabase::class.java, "watch.db")
            .addMigrations(*WatchDatabase.MIGRATIONS).enableMultiInstanceInvalidation().build()
        val library = try {
            if (api == null) {
                db.dao().library().first().filter { it.bookmarked } to emptyList()
            } else {
                SyncEngine(api, db.syncDao()).sync()
                val rows = db.syncDao().entities(config.scope).first()
                val entries = rows.filter { it.kind == "opening" || it.kind == "favorite" }
                    .mapNotNull { runCatching { it.libraryEntry() }.getOrNull() }
                val progress = rows.filter { it.kind == "progress" }
                    .mapNotNull { runCatching { it.progress() }.getOrNull() }
                entries to progress
            }
        } finally {
            db.close()
        }
        val progress = library.second.filter { it.positionMs > 0 || it.completed }.groupBy { it.releaseId }
        val titles = libraryTitles(library.first.filter { titleId.matches(it.metadataId ?: it.id) }, emptyMap())
        val since = Instant.ofEpochMilli(enabledAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        val trackingKey = "${config.profileKey}:tracking"
        val previous = prefs.getStringSet(trackingKey, emptySet()).orEmpty()
        val trackedSeries = titles.filter { title ->
            title.key.startsWith("tmdb:tv:") && (title.entry.bookmarked || title.releaseIds.any(progress::containsKey))
        }.mapTo(HashSet()) { "${config.profileKey}:${it.key}" }
        val alreadyTracking = prefs.getLong("$trackingKey:enabled", 0) == enabledAt
        prefs.edit().apply {
            (previous - trackedSeries).forEach { remove("$it:tracked-since") }
            (trackedSeries - previous).forEach {
                putLong("$it:tracked-since", (if (alreadyTracking) today else since).toEpochDay())
            }
            putStringSet(trackingKey, trackedSeries)
            putLong("$trackingKey:enabled", enabledAt)
        }.apply()
        for (title in titles.sortedBy { prefs.getLong("${config.profileKey}:${it.key}:checked", 0) }) {
            if (settings.config.first() != config || prefs.getLong(config.profileKey, 0) != enabledAt || !allowed(this)) break
            val (_, kind, id) = title.key.split(':')
            val positions = title.releaseIds.flatMap { progress[it].orEmpty() }
            val movie = kind == "movie"
            if (movie && (!title.entry.bookmarked || positions.any { it.completed })) continue
            if (!movie && !title.entry.bookmarked && positions.isEmpty()) continue
            val key = "${config.profileKey}:${title.key}"
            val movieState = prefs.getString(key, null)
            if (movie && movieState == "seen") continue
            val sent = prefs.getStringSet(key + ":episodes", emptySet()).orEmpty().toMutableSet()
            prefs.edit().putLong("$key:checked", System.currentTimeMillis()).apply()
            try {
                withTimeoutOrNull(45_000) {
                    val info = api?.authorized("metadata/$kind/$id") ?: tmdb.titleJson("$kind/$id")
                    val item = info.releaseTitle(title.key, kind, title.entry.title)
                    val watched = positions.mapTo(HashSet()) { position ->
                        val number = episodeNumber(position.path)
                        val source = title.records.firstOrNull { it.id == position.releaseId }
                        EpisodeNumber(number.season ?: source?.title?.let(::seasonNumbers)?.singleOrNull() ?: 1, number.episode)
                    }
                    val trackedSince = LocalDate.ofEpochDay(prefs.getLong("$key:tracked-since", since.toEpochDay()))
                    val episodes = if (movie) emptyList() else airedEpisodes(info, maxOf(since, trackedSince), today) { season ->
                        api?.authorized("metadata/tv/$id/seasons/$season") ?: tmdb.titleJson("tv/$id/season/$season")
                    }.filter { it !in watched && episodeKey(it) !in sent }
                    if (!movie && episodes.isEmpty()) return@withTimeoutOrNull
                    val matches = TitleReleaseSearch.start(item, ReleaseSearchMode.Strict) { query, page, cursor ->
                        repository.searchPage(query, page, cursor = cursor)
                    }.result
                    val playable = matches.releases.filter { it.seeds != 0 && (it.magnet != null || it.download != null) }
                    if (settings.config.first() != config || prefs.getLong(config.profileKey, 0) != enabledAt) return@withTimeoutOrNull
                    if (movie) {
                        val available = playable.any { digitalRelease.containsMatchIn(it.title) }
                        // A successful first lookup is the baseline for movies already available.
                        if (movieState != enabledAt.toString()) {
                            if (available || matches.failures.isEmpty()) {
                                prefs.edit().putString(key, if (available) "seen" else enabledAt.toString()).apply()
                            }
                        } else if (available && post(config, item, null)) {
                            prefs.edit().putString(key, "seen").apply()
                        }
                    } else {
                        for (episode in episodes) {
                            if (playable.any { releaseContainsEpisode(it.title, episode) } && post(config, item, episode)) {
                                sent.add(episodeKey(episode))
                                prefs.edit().putStringSet("$key:episodes", sent.toSet()).apply()
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("ReleaseNotifications", "Title check failed: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun post(config: Config, item: Metadata, episode: EpisodeNumber?): Boolean {
        if (!allowed(this)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, appText(R.string.core_release_notifications), NotificationManager.IMPORTANCE_DEFAULT))
        val tag = "${config.profileKey}:${item.id}:${episode?.let(::episodeKey).orEmpty()}"
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launch.setAction(OPEN_RELEASE).setData(Uri.fromParts("mjwatch-release", tag, null))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("profile", config.profileKey).putExtra("titleId", item.id).putExtra("title", item.title)
            .putExtra("season", episode?.season ?: 0).putExtra("episode", episode?.episode ?: 0)
        val destination = PendingIntent.getActivity(this, ID, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message = if (episode == null) appText(R.string.core_movie_release_available)
            else appText(R.string.core_episode_release_available, episode.season ?: 0, episode.episode ?: 0)
        manager.notify(tag, ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(item.title).setContentText(message).setContentIntent(destination)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setAutoCancel(true).build())
        return true
    }

    companion object {
        const val CHANNEL = "title-releases"
        const val OPEN_RELEASE = "dev.mjwatch.action.OPEN_RELEASE"
        private const val ID = 6645
        private fun preferences(context: Context) = context.getSharedPreferences("release-notifications", Context.MODE_PRIVATE)
        fun enabled(context: Context, config: Config) = preferences(context).getLong(config.profileKey, 0) != 0L
        fun allowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun setEnabled(context: Context, config: Config, enabled: Boolean) {
            val edit = preferences(context).edit()
            if (enabled) edit.putLong(config.profileKey, System.currentTimeMillis()) else edit.remove(config.profileKey)
            edit.apply()
            schedule(context, config)
            if (!enabled) {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.activeNotifications.filter { it.id == ID && it.tag?.startsWith("${config.profileKey}:") == true }
                    .forEach { manager.cancel(it.tag, ID) }
            }
        }

        fun schedule(context: Context, config: Config) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!enabled(context, config) || config.demo || config.metadataProvider != "tmdb") scheduler.cancel(ID)
            else if (scheduler.getPendingJob(ID) == null) {
                scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, ReleaseNotifications::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(6 * 60 * 60_000L).setPersisted(true).build())
            }
        }
    }
}

private val titleId = Regex("tmdb:(movie|tv):[0-9]+")
private val digitalRelease = Regex("""(?i)(?<![a-z0-9])(?:WEB[ ._-]?(?:DL|RIP)|Blu[ ._-]?Ray|[BH]D[ ._-]*Rip|BDRemux|Remux|DVD(?:[ ._-]?(?:Rip|Remux|5|9))?)(?![a-z0-9])""")

private fun JSONObject.releaseTitle(id: String, kind: String, fallback: String): Metadata {
    val movie = kind == "movie"
    val original = optString(if (movie) "original_title" else "original_name").takeUnless { it.isBlank() || it == "null" }
    val title = optString(if (movie) "title" else "name").takeUnless { it.isBlank() || it == "null" } ?: original ?: fallback
    return Metadata(id, title, null, null, kind, optString(if (movie) "release_date" else "first_air_date").take(4).toIntOrNull(),
        originalTitle = original)
}

private fun episodeKey(episode: EpisodeNumber) = "${episode.season}:${episode.episode}"

internal suspend fun airedEpisodes(info: JSONObject, since: LocalDate, today: LocalDate, load: suspend (Int) -> JSONObject): List<EpisodeNumber> {
    fun JSONObject.date() = runCatching { LocalDate.parse(optString("air_date")) }.getOrNull()
    fun JSONObject.rows(key: String): List<JSONObject> {
        val rows = optJSONArray(key) ?: return emptyList()
        return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
    }
    val latest = info.optJSONObject("last_episode_to_air")
    if (latest?.date()?.isBefore(since) == true) return emptyList()
    val seasons = info.rows("seasons").mapNotNull { row ->
        val number = row.optInt("season_number").takeIf { it > 0 } ?: return@mapNotNull null
        number to row.date()
    }.sortedBy { it.first }
    return seasons.flatMapIndexed { index, (number, start) ->
        val next = seasons.getOrNull(index + 1)?.second
        if (start?.isAfter(today) == true || next?.isBefore(since) == true) emptyList()
        else load(number).rows("episodes").mapNotNull { episode ->
            if (episode.date()?.let { it in since..today } != true) return@mapNotNull null
            episode.optInt("episode_number").takeIf { it > 0 }?.let { EpisodeNumber(number, it) }
        }
    }.distinct()
}
