package dev.mjwatch.core

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.media.MediaMetadataRetriever
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class OfflineDownloads internal constructor(
    private val app: Context,
    private val schedule: OfflineDownloads.() -> Unit,
) {
    companion object {
        const val OPEN_DOWNLOADS = "dev.mjwatch.action.OPEN_DOWNLOADS"

        @Volatile private var instance: OfflineDownloads? = null

        fun get(context: Context): OfflineDownloads = instance ?: synchronized(this) {
            instance ?: OfflineDownloads(context.applicationContext) { scheduleWithAndroid() }.also { instance = it }
        }
    }

    private val supported get() = !app.packageName.endsWith(".tv") &&
        (app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) != Configuration.UI_MODE_TYPE_TELEVISION
    private val dao by lazy { Room.databaseBuilder(app, OfflineDatabase::class.java, "offline.db")
        .addMigrations(OfflineDatabase.MIGRATION_1_2, OfflineDatabase.MIGRATION_2_3,
            OfflineDatabase.MIGRATION_3_4, OfflineDatabase.MIGRATION_4_5).build().downloads() }
    private val secrets=SecretStore(app)
    private val directory get() = File(app.noBackupFilesDir, "offline-media")
    private val commands = Mutex()
    private val drainLock = Mutex()
    private val posterWrites = Mutex()
    private var active: Pair<String, Job>? = null

    // JobScheduler may still report a finished job until it processes jobFinished.
    private var finishedJob = false

    suspend fun availableBytes(): Long = withContext(Dispatchers.IO) {
        app.noBackupFilesDir.usableSpace
    }

    suspend fun storedBytes(): Long = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().sumOf { it.length() }
    }

    fun observe(config: Config, readyOnly: Boolean = false): Flow<List<OfflineDownload>> =
        if (!eligible(config)) flowOf(emptyList())
        else dao.observe(profile(config)).map { rows ->
            rows.map { it.item }.filter { !readyOnly || (it.state == OfflineState.READY && verifiedFile(it) != null) }
        }.flowOn(Dispatchers.IO)

    suspend fun resumePending() = withContext(Dispatchers.IO) {
        val config = Settings(app).config.first()
        commands.withLock {
            if (eligible(config) && active?.second?.isActive != true && dao.next(profile(config)) != null) {
                schedule()
            }
        }
    }

    private fun eligible(config: Config) = supported && config.historyEnabled

    suspend fun enqueue(
        config: Config, release: Release, handle: TorrentHandle, file: TorrentFile,
        metadata: Metadata? = null, season: Int? = null, episode: Int? = null
    ): String = enqueueFiles(config, release, handle, listOf(file), metadata, season, episode).single()

    suspend fun enqueueSeason(config: Config, release: Release, handle: TorrentHandle, season: Int,
        metadata: Metadata? = null
    ): List<String> = enqueueFiles(config, release, handle, seasonDownloadFiles(handle.files, release.title, season), metadata, season)

    suspend fun enqueueFiles(
        config: Config, release: Release, handle: TorrentHandle, files: List<TorrentFile>,
        metadata: Metadata? = null, season: Int? = null, episode: Int? = null, seasonCount: Int? = null,
        anime: AnimeDownload? = null,
    ): List<String> = withContext(Dispatchers.IO) {
        require(eligible(config)) { appTextOr(R.string.core_downloads_are_available_from_connected_sources_on, "Загрузка доступна для реального источника на мобильном устройстве") }
        val hash = requireNotNull(handle.contentHash)
        val external = AnimeSeason.parse(hash)
        if (external != null) {
            require(anime != null && release.id == hash && metadata?.id == external.metadataId && handleId.matches(handle.hash))
            val candidates = downloadCandidates(handle.files, release, season, episode, null).toSet()
            require(files.isNotEmpty() && files.all { it in candidates })
        } else {
            require(anime == null && handle.hash.matches(Regex("[a-zA-Z0-9_-]+")))
            val byId = handle.files.groupBy { it.serverFileId }
            require(files.isNotEmpty() && files.all { !it.external && it.video && it.size > 0 && it.serverFileId > 0 &&
                byId[it.serverFileId]?.singleOrNull() == it }) { appTextOr(R.string.core_choose_video_files_with_a_known_size, "Выберите видеофайлы с известным размером") }
        }
        val source = source(config)
        val profile = profile(config, source)
        val posterPath = metadata?.poster?.let { offlinePosterPath(config, it) }
        val createdAt = System.currentTimeMillis()
        val records = files.map { file ->
            val key = external?.key(file.serverFileId) ?: contentKey(hash, file.path, file.size)
            val variant = anime?.let { "|${it.voice.id}|${it.height}" }.orEmpty()
            val id = MessageDigest.getInstance("SHA-256").digest("$profile\u0000$key$variant".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val number = when {
                external == null -> episodeNumber(file.path)
                external.movie -> EpisodeNumber(null, null)
                else -> EpisodeNumber(external.season, file.serverFileId)
            }
            val item = OfflineDownload(id, release.id, metadata?.title ?: release.title, metadata?.id,
                file.serverFileId, file.path, key, number.season ?: season,
                number.episode ?: episode, 0, if (anime == null) file.size else 0, OfflineState.QUEUED, null,
                anime?.let { "${it.height}p · ${it.voice.name}" } ?: release.resolution.takeUnless { it == "Не указано" },
                metadata?.runtimeMinutes, seasonCount)
            OfflineRecord(item, profile, source, handle.hash, createdAt, posterPath,
                voiceId = anime?.voice?.id, videoHeight = anime?.height)
        }.distinctBy { it.item.id }
        commands.withLock {
            val existing = dao.recordsById(profile, records.map { it.item.id })
            val queue = records.filterNot { row ->
                val previous = existing[row.item.id]?.item
                previous != null && (previous.state in pending ||
                    previous.state == OfflineState.READY && verifiedFile(previous) != null)
            }.map { row -> row.copy(item = row.item.copy(bytesDownloaded = partial(row.item.id).length())) }
            if (queue.isNotEmpty()) {
                val needed = queue.sumOf { (it.item.totalBytes - it.item.bytesDownloaded).coerceAtLeast(0) }
                if (needed > availableBytes()) throw OfflineProblem(
                    appTextOr(R.string.core_insufficient_space_on_the_device, "Недостаточно места на устройстве"))
                dao.put(queue)
            }
            if (dao.next(profile) != null) schedule()
        }
        records.map { it.item.id }
    }

    suspend fun retry(config: Config, id: String) = withContext(Dispatchers.IO) {
        commands.withLock {
            val row = entry(config, id) ?: return@withLock
            if (row.item.state !in setOf(OfflineState.FAILED, OfflineState.CANCELLED, OfflineState.PAUSED)) return@withLock
            check(matches(config, row)) { appTextOr(R.string.core_reconnect_to_the_download_source, "Восстановите подключение к источнику загрузки") }
            dao.update(id, OfflineState.QUEUED, partial(id).length())
            schedule()
        }
    }

    suspend fun pause(config: Config, id: String) = withContext(Dispatchers.IO) {
        commands.withLock {
            val row = entry(config, id) ?: return@withLock
            if (row.item.state !in pending) return@withLock
            stopTransfer(id)
            if (!completedDuringStop(config, row)) dao.update(id, OfflineState.PAUSED, partial(id).length())
        }
    }

    // A transfer may finish its atomic rename before cancellation interrupts poster/segment retrieval.
    private suspend fun completedDuringStop(config: Config, row: OfflineRecord): Boolean {
        val latest = entry(config, row.item.id) ?: return false
        if (latest.item.state == OfflineState.READY) return true
        if (verifiedFile(latest.item) == null) return false
        dao.ready(latest.item.id, latest.segments)
        return true
    }

    suspend fun cancel(config: Config, id: String) = cancelPending(config, listOf(id), keepForRetry = true)

    /** Hold the same lock as drain() so the next item cannot start during a group cancellation. */
    suspend fun cancelPending(config: Config, ids: List<String>, keepForRetry: Boolean = false) =
        withContext(Dispatchers.IO) {
            commands.withLock {
                for (id in ids.distinct()) {
                    val row = entry(config, id) ?: continue
                    if (row.item.state !in pending && row.item.state != OfflineState.FAILED) continue
                    stopTransfer(id)
                    if (completedDuringStop(config, row)) continue
                    deleteFiles(row.item)
                    if (keepForRetry) dao.update(id, OfflineState.CANCELLED, 0) else dao.delete(id)
                }
            }
        }

    suspend fun remove(config: Config, id: String) = withContext(Dispatchers.IO) {
        commands.withLock {
            val row = entry(config, id) ?: return@withLock
            stopTransfer(id)
            deleteFiles(row.item)
            dao.delete(id)
        }
    }

    suspend fun localFile(config: Config, id: String): File? = withContext(Dispatchers.IO) {
        commands.withLock {
            val item = entry(config, id)?.item ?: return@withLock null
            if (item.state != OfflineState.READY) return@withLock null
            verifiedFile(item).also {
                if (it == null) dao.update(id, OfflineState.FAILED, 0, appTextOr(R.string.core_the_local_file_is_missing_or_corrupted, "Локальный файл отсутствует или повреждён"))
            }
        }
    }

    suspend fun localEpisodes(config: Config, id: String): List<LocalEpisode> = withContext(Dispatchers.IO) {
        val selected = entry(config, id)?.takeIf { it.item.episode != null && it.item.state == OfflineState.READY }
            ?: return@withContext emptyList()
        val item = selected.item
        val files = dao.readyEpisodes(selected.profile, item.metadataId, item.releaseId).mapNotNull { row ->
            val candidate = row.item
            if ((candidate.season == null || item.season == null) &&
                (candidate.season != item.season || candidate.releaseId != item.releaseId)) return@mapNotNull null
            verifiedFile(candidate)?.let { LocalEpisode(candidate, it) }
        }
        if (files.none { it.item.id == id }) return@withContext emptyList()
        val byId = files.associateBy { it.item.id }
        downloadedEpisodes(files.map { it.item }, item).map { byId.getValue(it.id) }
    }

    suspend fun localPoster(config: Config, ids: List<String>, allowNetwork: Boolean): File? = withContext(Dispatchers.IO) {
        if (!eligible(config) || ids.isEmpty()) return@withContext null
        val byId = dao.recordsById(profile(config), ids)
        val rows = ids.mapNotNull(byId::get)
        rows.firstNotNullOfOrNull { row -> existingPoster(row.item.id) }
            ?: if (allowNetwork) {
                val row = rows.firstOrNull { it.posterPath != null }
                    ?: rows.firstOrNull { it.item.metadataId != null }
                row?.let { optionalOfflineMetadata { savePoster(config, it) } }
            } else null
    }

    suspend fun localSegments(config: Config, id: String): List<SkipSegment> = withContext(Dispatchers.IO) {
        val row = entry(config, id)?.takeIf { it.item.state == OfflineState.READY }
        decodeSegments(row?.segments)
    }

    private fun poster(id: String) = File(directory, "$id.poster")
    private fun posterPart(id: String) = File(directory, "$id.poster.part")
    private fun existingPoster(id: String): File? {
        val file = poster(id).takeIf { it.isFile && it.length() > 0 } ?: return null
        val bounds = android.graphics.BitmapFactory.Options().also { it.inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        return file.takeIf { bounds.outWidth > 0 && bounds.outHeight > 0 }
    }
    private fun media(item: OfflineDownload): File {
        val extension = if (AnimeSeason.parse(item.releaseId) != null) "ts" else item.path.substringAfterLast('.').lowercase()
        return File(directory, "${item.id}.$extension")
    }
    private fun partial(id: String) = File(directory, "$id.part")
    private fun verifiedFile(item: OfflineDownload): File? {
        val file = media(item)
        if (item.totalBytes <= 0 || !file.isFile || file.length() != item.totalBytes) return null
        if (AnimeSeason.parse(item.releaseId) == null) return file
        return OfflineHls(directory, item.id).playlist.takeIf { it.isFile && it.length() > 0 }
    }
    private fun deleteFiles(item: OfflineDownload) {
        val hls = OfflineHls(directory, item.id)
        listOf(partial(item.id), media(item), poster(item.id), posterPart(item.id), hls.index, hls.playlist)
            .forEach(::deleteFile)
    }
    private fun deleteFile(file: File) {
        if (file.exists() && !file.delete()) throw OfflineProblem(appTextOr(R.string.core_the_local_file_could_not_be_deleted, "Не удалось удалить локальный файл"))
    }

    private val pending = setOf(OfflineState.QUEUED, OfflineState.DOWNLOADING, OfflineState.PAUSED)
    private fun source(config: Config):String {
        val url=endpoint(config.managedUrl)
        return secrets.get(downloadSourceKey(url,config.scope)).ifBlank {url.toString()}
    }
    private fun profile(config: Config, source: String = source(config)) = "${config.profileKey}@$source"
    private fun matches(config: Config, row: OfflineRecord) = eligible(config) && runCatching {
        val source = source(config)
        profile(config, source) == row.profile && source == row.source && endpoint(row.source).isHttps
    }.getOrDefault(false)
    private suspend fun entry(config: Config, id: String) =
        if (eligible(config)) dao.get(profile(config), id) else null

    private suspend fun stopTransfer(id: String) {
        active?.takeIf { it.first == id }?.second?.cancelAndJoin()
    }

    private fun scheduleWithAndroid() {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val scheduler = app.getSystemService(JobScheduler::class.java)
                val id = OfflineDownloadJob.ID
                if (!finishedJob && scheduler.getPendingJob(id) != null) return
                val job = JobInfo.Builder(id, ComponentName(app, OfflineDownloadJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setUserInitiated(true)
                    .build()
                if (scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) finishedJob = false
            } else {
                app.startForegroundService(Intent(app, OfflineDownloadService::class.java))
            }
        } catch (_: IllegalStateException) {
            // Keep the queue and partial files if the device temporarily disallows a start.
        }
    }

    internal suspend fun drain(onJobFinished: (suspend () -> Unit)? = null, notify: (OfflineDownload) -> Unit) =
        withContext(Dispatchers.IO) {
            drainLock.withLock {
                while (true) {
                    val task = commands.withLock {
                        val config = Settings(app).config.first()
                        val row = if (eligible(config)) dao.next(profile(config)) else null
                        if (row == null) {
                            if (onJobFinished != null) {
                                finishedJob = true
                                onJobFinished()
                            }
                            return@withLock null
                        }
                        launch { download(row, notify) }.also { active = row.item.id to it }
                    } ?: break
                    task.join()
                    commands.withLock { if (active?.second === task) active = null }
                }
            }
        }

    private class DownloadServerChanged:IOException()

    private suspend fun download(row: OfflineRecord, notify: (OfflineDownload) -> Unit) {
        val item = row.item
        val part = partial(item.id)
        val anime = AnimeSeason.parse(item.releaseId)
        var markers = row.segments
        try {
            if (!directory.isDirectory && !directory.mkdirs()) throw OfflineProblem(appTextOr(R.string.core_the_downloads_folder_could_not_be_created, "Не удалось создать папку загрузок"))
            // A process death can separate the atomic rename from the database commit.
            if (verifiedFile(item) == null) {
                // A stale payload must never become playable with a new local playlist.
                if (anime != null) deleteFile(media(item))
                dao.update(item.id, OfflineState.DOWNLOADING, part.length())
                notify(item.copy(state = OfflineState.DOWNLOADING, bytesDownloaded = part.length()))
                val configs = Settings(app).config
                val config = configs.first()
                if (!matches(config, row)) throw OfflineProblem(appTextOr(R.string.core_the_connection_changed_reconnect_to_the_source, "Изменилось подключение. Восстановите источник и повторите загрузку"))
                coroutineScope {
                    val monitor = launch {
                        val updated=configs.first { !matches(it,row)||it.managedUrl!=config.managedUrl }
                        if(matches(updated,row))throw DownloadServerChanged()
                        throw OfflineProblem(appTextOr(R.string.core_the_connection_changed_during_the_download, "Подключение изменилось во время загрузки"))
                    }
                    try {
                        retryOfflineTransfer(onRetry = {
                            notify(item.copy(bytesDownloaded = part.length(), state = OfflineState.DOWNLOADING,
                                error = appTextOr(R.string.core_reconnecting, "Восстанавливаем соединение")))
                        }) {
                            try {
                                if (anime != null) {
                                    val updated = fetchAnime(config, row, anime, part, notify)
                                    markers = updated.segments
                                    dao.put(updated)
                                } else fetch(config, row, part) { bytes ->
                                    dao.update(item.id, OfflineState.DOWNLOADING, bytes)
                                    notify(item.copy(bytesDownloaded = bytes, state = OfflineState.DOWNLOADING, error = null))
                                }
                            } catch(e:ServerMove) {
                                // The config observer cancels this attempt as soon as sync verifies the new origin.
                                delay(35_000)
                                throw OfflineProblem(appTextOr(R.string.core_the_server_moved_retry_the_download_after, "Сервер переехал. После синхронизации повторите загрузку"))
                            }
                        }
                    } finally { monitor.cancel() }
                }
                Files.move(part.toPath(), media(item).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
            if (anime != null) OfflineHls(directory, item.id).index.delete()
            val config = Settings(app).config.first()
            val segments = if (matches(config, row)) {
                optionalOfflineMetadata { savePoster(config, row) }
                val source = decodeSegments(markers)
                var primary = emptyList<SkipSegment>()
                val fallback = optionalOfflineMetadata {
                    downloadSegments(config, item) { primary = it }
                } ?: primary
                encodeSegments(source.withFallbackSegments(fallback))
            } else markers
            dao.ready(item.id, segments)
        } catch (_:DownloadServerChanged) {
            dao.update(item.id,OfflineState.QUEUED,part.length())
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                dao.update(item.id, OfflineState.QUEUED, part.length())
            }
            throw e
        } catch (e: Exception) {
            Diagnostics.get(app).failure(Diagnostics.Event.DOWNLOAD, e)
            val message = when (e) {
                is OfflineProblem, is HttpFailure, is NetworkPolicyFailure -> safeError(e)
                is javax.net.ssl.SSLException -> appTextOr(R.string.core_the_server_certificate_could_not_be_verified, "Не удалось проверить сертификат сервера")
                is IOException -> appTextOr(R.string.core_the_download_stopped_check_your_connection_and, "Загрузка прервана. Проверьте подключение и свободное место, затем повторите")
                else -> appTextOr(R.string.core_the_selected_file_could_not_be_saved, "Не удалось сохранить выбранный файл. Повторите загрузку")
            }
            val networkFailure = when (e) {
                is HttpFailure -> e.status >= 500 || e.status == 408
                is java.net.SocketException, is java.net.SocketTimeoutException, is java.net.UnknownHostException -> true
                else -> false
            }
            dao.update(item.id, OfflineState.FAILED, part.length(), message, networkFailure)
        }
    }

    private suspend fun savePoster(config: Config, row: OfflineRecord): File? = posterWrites.withLock {
        val id = row.item.id
        val target = poster(id)
        existingPoster(id)?.let { return@withLock it }
        val api = ManagedApi(config, secrets)
        val path = row.posterPath ?: run {
            val metadataId = row.item.metadataId?.takeIf { tmdbDownloadId.matches(it) } ?: return@withLock null
            val adapter = ManagedMetadata(api)
            adapter.details(metadataId)?.poster?.let { offlinePosterPath(config, it) } ?: return@withLock null
        }
        val bytes = api.poster(path)
        val image = android.graphics.BitmapFactory.Options().also { it.inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, image)
        if (image.outWidth <= 0 || image.outHeight <= 0) return@withLock null
        commands.withLock commit@ {
            val current = entry(config, id)?.item ?: return@commit null
            if (current.state == OfflineState.CANCELLED) return@commit null
            if (!directory.isDirectory && !directory.mkdirs()) return@commit null
            val part = posterPart(id)
            try {
                part.writeBytes(bytes)
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                target
            } finally {
                part.delete()
            }
        }
    }

    private suspend fun downloadSegments(
        config: Config, item: OfflineDownload, onPrimary: suspend (List<SkipSegment>) -> Unit,
    ): List<SkipSegment> {
        val metadataId = item.metadataId?.takeIf { it.startsWith("tmdb:tv:") } ?: return emptyList()
        val duration = if (AnimeSeason.parse(item.releaseId) != null) OfflineHls(directory, item.id).durationMs()
            else videoDurationMs(media(item)) ?: return emptyList()
        return loadSkipSegments(config, secrets, metadataId, item.path, duration, item.season, item.episode, onPrimary)
    }

    private fun videoDurationMs(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            retriever.release()
        }
    }

    private suspend fun fetchAnime(config: Config, row: OfflineRecord, season: AnimeSeason, part: File,
        notify: (OfflineDownload) -> Unit): OfflineRecord {
        val api = ManagedApi(config, secrets)
        val item = row.item
        val tid = requireNotNull(row.voiceId)
        val height = requireNotNull(row.videoHeight)
        var handle = row.handle
        val client = api.playbackClient().newBuilder().readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS).build()
        val hls = OfflineHls(directory, item.id)
        for (attempt in 0..1) {
            try {
                val options = api.animeOptions(handle, item.fileId, tid)
                val voice = options.voices.single { it.id == tid }
                if (height !in voice.qualities) break
                val root = api.base.child("api/v1/playback/$handle/stream").newBuilder()
                    .addQueryParameter("file", item.fileId.toString()).addQueryParameter("tid", tid.toString())
                    .addQueryParameter("quality", height.toString()).addQueryParameter("view", item.id).build()
                var last = 0L
                hls.transfer(client, root, part) { bytes, percent ->
                    val now = System.nanoTime()
                    if (now - last >= 750_000_000L || last == 0L) {
                        dao.hlsProgress(item.id, bytes, percent)
                        notify(item.copy(state = OfflineState.DOWNLOADING, bytesDownloaded = bytes, segmentPercent = percent))
                        last = now
                    }
                }
                return row.copy(handle = handle, segments = encodeSegments(voice.segments()),
                    item = item.copy(state = OfflineState.DOWNLOADING, totalBytes = part.length(),
                        bytesDownloaded = part.length(), segmentPercent = null, error = null, networkFailure = null))
            } catch (e: HttpFailure) {
                if (e.status != 404) throw e
                if (attempt > 0) break
                val fresh = api.authorized(season.route(item.fileId), "POST").animeHandle(season.releaseId)
                if (fresh.files.none { it.serverFileId == item.fileId }) break
                handle = fresh.hash
            }
        }
        throw OfflineProblem(appTextOr(R.string.core_hls_unavailable, "Эта озвучка или качество недоступны для выбранной серии"))
    }

    internal suspend fun fetch(config: Config, row: OfflineRecord, part: File, progress: suspend (Long) -> Unit) {
        val secrets = SecretStore(app)
        val api = ManagedApi(config, secrets)
        // Refresh credentials and verify the account before opening a managed stream.
        api.authorized("me")
        val client = api.client.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
        val gateway = ManagedGateway(api, ManagedReleases(api))
        val file = TorrentFile(row.item.fileId, row.item.path, row.item.totalBytes)
        val hash = row.item.contentKey.substringBefore('|')
        var handle = TorrentHandle(row.handle, listOf(file))
        var selected = file
        var reopened = false
        var refreshed = false
        val view = java.util.UUID.randomUUID().toString()
        while (true) {
            val stream = gateway.stream(handle, selected)
            val url = stream.uri.toHttpUrl().newBuilder()
                .setQueryParameter("view", view).setQueryParameter("download", "1")
                .setQueryParameter("title", row.item.title.take(160)).build().toString()
            val request = Request.Builder().url(url).build()
            try {
                transferOfflineFile(client, request, part, file.size, progress)
                return
            } catch (e: HttpFailure) {
                when {
                    e.status == 401 && !refreshed -> {
                        api.refresh()
                        refreshed = true
                    }
                    e.status == 404 && !reopened -> {
                        val saved = secrets.get("release:${config.scope}:${row.item.releaseId}")
                        val release = saved.takeIf { it.isNotBlank() }?.let(::releaseFromJson)
                            ?: Release(row.item.releaseId, row.item.title, "MJWatch")
                        val recovery = if (release.magnet == null && release.download == null)
                            release.copy(hash = hash, magnet = "magnet:?xt=urn:btih:$hash") else release.copy(hash = hash)
                        val recovered = reopenOfflineFile(gateway, recovery, row.handle, hash, file)
                        handle = recovered.first
                        selected = recovered.second
                        dao.put(row.copy(item = row.item.copy(fileId = selected.serverFileId,
                            state = OfflineState.DOWNLOADING, bytesDownloaded = part.length()), handle = handle.hash))
                        reopened = true
                    }
                    else -> throw e
                }
            }
        }
    }
}

// Keep existing download IDs and source isolation after a verified managed-server move.
private val tmdbDownloadId = Regex("tmdb:(movie|tv):[1-9][0-9]{0,9}")

internal fun offlinePosterPath(config: Config, raw: String): String? {
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!config.historyEnabled) return null
    return managedArtworkPath(url)?.removePrefix(MANAGED_IMAGE_PREFIX)
}

private suspend fun <T> optionalOfflineMetadata(load: suspend () -> T): T? = withTimeoutOrNull(8_000) {
    try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

internal fun encodeSegments(segments: List<SkipSegment>): String? =
    segments.takeIf { it.isNotEmpty() }?.let {
        JSONArray(it.map { segment ->
            JSONObject().put("kind", segment.kind.apiKey).put("startMs", segment.startMs)
                .put("endMs", segment.endMs).put("approximate", segment.approximate)
        }).toString()
    }

internal fun decodeSegments(encoded: String?): List<SkipSegment> = if (encoded == null) emptyList() else runCatching {
    val rows = JSONArray(encoded)
    (0 until rows.length()).mapNotNull { index ->
        val row = rows.getJSONObject(index)
        val kind = SegmentKind.entries.firstOrNull { it.apiKey == row.optString("kind") } ?: return@mapNotNull null
        SkipSegment(kind, row.getLong("startMs"), row.getLong("endMs"), row.optBoolean("approximate", row.optBoolean("manualOnly")))
    }
}.getOrDefault(emptyList())

internal fun downloadSourceKey(url:HttpUrl,scope:String)="download-source:$url:$scope"

/** A re-added torrent may assign different file IDs. Only resume the same torrent and file. */
internal suspend fun reopenOfflineFile(
    gateway: StreamGateway, release: Release, oldHandle: String, hash: String, file: TorrentFile
): Pair<TorrentHandle, TorrentFile> {
    return withTimeoutOrNull(60_000) {
        var handle = try {
            gateway.status(oldHandle)
        } catch (e: HttpFailure) {
            if (e.status != 404) throw e
            gateway.add(release)
        }
        while (handle.files.isEmpty()) {
            delay(1000)
            handle = gateway.status(handle.hash)
        }
        val selected = handle.files.singleOrNull { it.path == file.path && it.size == file.size }
        if (!(handle.contentHash ?: handle.hash).equals(hash, true) || selected == null)
            throw OfflineProblem(appTextOr(R.string.core_the_source_changed_select_the_file_again, "Источник изменился. Выберите файл заново"))
        handle to selected
    } ?: throw OfflineProblem(appTextOr(R.string.core_the_server_did_not_prepare_the_file, "Сервер не успел подготовить файл. Повторите загрузку"))
}
