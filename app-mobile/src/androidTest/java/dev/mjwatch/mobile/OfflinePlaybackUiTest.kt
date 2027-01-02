@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.mobile

import android.app.Notification
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** Run the two phases in separate instrumentation invocations, with an ADB force-stop and no network between them. */
@RunWith(AndroidJUnit4::class)
class OfflinePlaybackUiTest {
    @get:Rule val ui=createEmptyComposeRule()

    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val device get()=UiDevice.getInstance(instrumentation)
    private val film=Movie("Тихая орбита","1".repeat(40),listOf(17 to "Тихая орбита.mp4"))
    private val series=Movie("Северный сигнал","2".repeat(40),listOf(24 to "Северный сигнал S01E01.mp4",31 to "Северный сигнал S01E02.mp4"))
    private val video by lazy {context.assets.open("demo.mp4").use {it.readBytes()}}
    private val fileIds get()=(film.files+series.files).map {it.first}
    private val viewport get()=InstrumentationRegistry.getArguments().getString("offlineViewport","phone")
    private val playerField=PlaybackActivity::class.java.getDeclaredField("player").apply {isAccessible=true}

    private data class Movie(val title:String,val hash:String,val files:List<Pair<Int,String>>)

    @Before fun isolatedEmulatorOnly() {
        assumeTrue("Requires a disposable emulator and the two-phase ADB procedure",
            InstrumentationRegistry.getArguments().getString("isolatedOffline")=="true")
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Controlled HTTPS source. Only runs with the isolatedOffline instrumentation flag. */
    @Test fun downloadDecisionsAndQueue() {
        val show = "Дальний берег"
        val movie = "Тихая орбита"
        val high = "3".repeat(40)
        val low = "4".repeat(40)
        val seriesHash = "5".repeat(40)
        val missing = java.util.concurrent.atomic.AtomicBoolean(true)
        val noMovie = java.util.concurrent.atomic.AtomicBoolean(true)
        val tooLarge = java.util.concurrent.atomic.AtomicBoolean(true)
        val fail = java.util.concurrent.atomic.AtomicBoolean(true)
        val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val payload = video
        val artwork = java.io.ByteArrayOutputStream().use { output ->
            val image = android.graphics.BitmapFactory.decodeResource(context.resources, dev.mjwatch.designsystem.R.drawable.demo_orbit,
                android.graphics.BitmapFactory.Options().apply { inScaled = false })
            image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, output)
            image.recycle()
            output.toByteArray()
        }
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    request.accountResponse()?.let { return it }
                    val url = request.requestUrl!!
                    val path = url.encodedPath
                    val out = MockResponse()
                    when {
                        path.contains("/metadata/images/") -> return out.setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(artwork))
                        path.endsWith("/tv/951") -> return out.setBody("""{"seasons":[{"season_number":1}]}""")
                        path.endsWith("/tv/951/seasons/1") -> return out.setBody(JSONObject().put("episodes",
                            JSONArray((1..12).map { JSONObject().put("episode_number", it) })).toString())
                        path == searchPath -> {
                            val query = url.queryParameter("query").orEmpty()
                            val results = when {
                                query.contains(show, true) -> searchResults(
                                    releaseResult("$show S01 1080p WEB-DL", seriesHash, 31).put("size", payload.size * 12))
                                query.contains(movie, true) && !noMovie.get() -> searchResults(
                                    releaseResult("$movie 1080p WEB-DL", high, 100).put("size", payload.size * 2),
                                    releaseResult("$movie 720p BDRip", low, 4).put("size", payload.size))
                                else -> searchResults()
                            }
                            return out.setBody(results.toString())
                        }
                        path == playbackPath -> {
                            val body = request.body.readUtf8()
                            val hash = listOf(high, low, seriesHash).first { it in body }
                            val ids = if (hash == seriesHash) (1..12).filterNot { missing.get() && it == 2 } else listOf(if (hash == low) 40 else 50)
                            val files = JSONArray(ids.map { id ->
                                val size = when {
                                    id == 50 && tooLarge.get() -> context.noBackupFilesDir.usableSpace + 2_000_000_000L
                                    id == 50 -> payload.size.toLong() * 2
                                    else -> payload.size.toLong()
                                }
                                val name = if (id >= 40) "$movie.mp4" else "$show S01E${id.toString().padStart(2,'0')}.mp4"
                                JSONObject().put("id", id).put("path", name).put("length", size)
                            })
                            return playbackResponse(hash, files.toString(), hash + "abc").setBodyDelay(900, TimeUnit.MILLISECONDS)
                        }
                        path.endsWith("/stream") -> {
                            val id = url.queryParameter("file")!!.toInt()
                            if (url.queryParameter("download") != "1") return out.setResponseCode(404)
                            started.add(id)
                            if (id == 40 && fail.get()) return out.setResponseCode(502)
                            val offset = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                            if (offset > 0) {
                                resumed.set(true)
                                out.setResponseCode(206).setHeader("Content-Range", "bytes $offset-${payload.lastIndex}/${payload.size}")
                            }
                            if (id != 1) out.throttleBody(128 * 1024, 500, TimeUnit.MILLISECONDS)
                            return out.setHeader("Content-Type", "video/mp4").setBody(Buffer().write(payload, offset, payload.size - offset))
                        }
                        else -> return out.setResponseCode(404)
                    }
                }
            }
            val config = server.startMjServer()
            val poster = server.url("/api/v1/metadata/images/w500/fixture.jpg").toString()
            val film = Metadata("tmdb:movie:932", movie, poster, "Исследовательская экспедиция.", runtimeMinutes = 108, backdrop = poster)
            val title = Metadata("tmdb:tv:951", show, poster, null, kind = "tv", year = 2025, backdrop = poster)
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            context.getSharedPreferences("playback-preferences", 0).edit().remove("quality").commit()
            runBlocking { Settings(context).let { it.handleLegacyHistory(); it.save(config); it.destination("home") } }
            val store = OfflineDownloads.get(context)
            fun waitFor(id: Int, state: OfflineState, bytes: Boolean = false) = runBlocking {
                withTimeout(35000) {
                    store.observe(config).first { rows -> rows.any { it.fileId == id && it.state == state && (!bytes || it.bytesDownloaded > 0) } }
                        .single { it.fileId == id }
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitTag("app-content")
                lateinit var model: WatchModel
                scenario.onActivity { model = ViewModelProvider(it)[WatchModel::class.java] }
                fun tap(tag: String) {
                    awaitTag(tag)
                    ui.onNodeWithTag(tag).assertIsEnabled().performClick()
                }
                fun shot(name: String) = capture("$viewport-$name")
                fun text(value: String) {
                    ui.waitUntil(15000) { ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
                }
                fun movieMenu() {
                    scenario.onActivity { model.metadata(film, cache = false) }
                    tap("detail-more")
                    shot("movie-menu")
                    tap("detail-download-movie")
                }
                fun seasonMenu() {
                    scenario.onActivity { model.metadata(title, cache = false) }
                    ui.waitUntil(10000) { ui.onAllNodesWithTag("detail-episode-grid").fetchSemanticsNodes().isNotEmpty() }
                    val grid = ui.onNodeWithTag("detail-episode-grid")
                    ui.waitUntil(10000) { runCatching { grid.performScrollToNode(hasTestTag("episode-menu-1")) }.isSuccess }
                    grid.performScrollToIndex(0)
                    tap("detail-more")
                    shot("series-menu")
                    tap("detail-download-series")
                    awaitTag("source-pick")
                }
                fun queued() {
                    text("В очереди")
                    if (model.state.value.selectedMetadata?.kind == "movie") shot("queued") else shot("series-queued")
                    ui.onNode(hasText("Загрузки") and hasClickAction()).performClick()
                    awaitTag("offline-list")
                }
                try {
                    movieMenu()
                    awaitTag("download-manual")
                    shot("not-found")
                    noMovie.set(false)
                    tap("download-retry")
                    awaitTag("download-switch")
                    shot("space")
                    tooLarge.set(false)
                    tap("download-switch")
                    awaitTag("confirm-movie-download")
                    shot("space-alternative")
                    tap("download-change")
                    awaitTag("source-continue")
                    shot("qualities")
                    tap("quality-1080p")
                    ui.waitUntil(5000) { ui.onAllNodes(hasTestTag("source-continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                    shot("quality-filtered")
                    tap("source-continue")
                    awaitTag("confirm-movie-download")
                    shot("movie-confirm")
                    tap("download-change")
                    tap("quality-720p")
                    ui.waitUntil(5000) { ui.onAllNodes(hasTestTag("source-continue") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                    tap("source-continue")
                    awaitTag("confirm-movie-download")
                    shot("movie-small")
                    tap("confirm-movie-download")
                    queued()
                    waitFor(40, OfflineState.FAILED)
                    awaitTag("offline-retry")
                    shot("network")
                    fail.set(false)
                    tap("offline-retry")
                    waitFor(40, OfflineState.DOWNLOADING, true)
                    Thread.sleep(2400)
                    shot("movie-progress")
                    tap("offline-pause")
                    val paused = waitFor(40, OfflineState.PAUSED, true)
                    shot("paused")
                    assertEquals(paused.bytesDownloaded, waitFor(40, OfflineState.PAUSED).bytesDownloaded)
                    tap("offline-retry")
                    waitFor(40, OfflineState.DOWNLOADING, true)
                    ui.waitUntil(5000) { resumed.get() }
                    tap("offline-cancel")
                    waitFor(40, OfflineState.CANCELLED)
                    shot("cancelled")
                    tap("offline-retry")
                    waitFor(40, OfflineState.READY)
                    shot("movie-ready")
                    tap("offline-remove")
                    tap("offline-confirm-delete")
                    text("Загрузок пока нет")
                    scenario.onActivity { model.metadata(title, cache = false) }
                    awaitTag("detail-episode-grid")
                    ui.waitUntil(10000) { runCatching {
                        ui.onNodeWithTag("detail-episode-grid").performScrollToNode(hasTestTag("episode-menu-2"))
                    }.isSuccess }
                    tap("episode-menu-2")
                    shot("episode-menu")
                    tap("episode-download")
                    awaitTag("source-continue")
                    shot("episode-source")
                    tap("source-continue")
                    awaitTag("download-checking")
                    shot("checking")
                    awaitTag("download-switch")
                    shot("episode-missing")
                    missing.set(false)
                    tap("download-switch")
                    ui.onNodeWithTag("source-pick").assertDoesNotExist()
                    assertEquals(2, model.state.value.releaseEpisode)
                    tap("source-continue")
                    awaitTag("confirm-episode-download")
                    shot("episode-confirm")
                    tap("confirm-episode-download")
                    queued()
                    waitFor(2, OfflineState.DOWNLOADING)
                    tap("offline-cancel")
                    waitFor(2, OfflineState.CANCELLED)
                    shot("one-cancelled")
                    tap("offline-remove")
                    tap("offline-confirm-delete")
                    text("Загрузок пока нет")
                    seasonMenu()
                    shot("season-source")
                    tap("source-pick")
                    awaitTag("download-next")
                    ui.onNodeWithTag("download-next").assertIsNotEnabled()
                    shot("pick-empty")
                    tap("download-first")
                    shot("pick-three")
                    tap("download-all")
                    shot("pick-all")
                    val list = ui.onNodeWithTag("download-episodes")
                    list.performScrollToNode(hasTestTag("download-episode-12"))
                    tap("download-episode-12")
                    ui.onNodeWithTag("download-episode-12").assertIsOff()
                    shot("pick-last")
                    list.performScrollToIndex(0)
                    tap("download-all")
                    tap("download-all")
                    ui.onNodeWithTag("download-next").assertIsNotEnabled()
                    tap("download-episode-1")
                    shot("pick-one")
                    tap("download-episode-1")
                    ui.onNodeWithTag("download-next").assertIsNotEnabled()
                    ui.onNodeWithTag("download-episode-2").assertHeightIsAtLeast(48.dp)
                        .performTouchInput { click() }.assertIsOn()
                    list.performScrollToNode(hasTestTag("download-episode-4"))
                    tap("download-episode-4")
                    shot("pick-24")
                    tap("download-next")
                    awaitTag("confirm-selection-download")
                    ui.onNode(hasText("2") and hasAnyAncestor(isDialog())).assertExists()
                    ui.onNode(hasText("4") and hasAnyAncestor(isDialog())).assertExists()
                    ui.onNodeWithTag("confirm-selection-download").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                    shot("confirm-24")
                    tap("download-change")
                    list.performScrollToNode(hasTestTag("download-episode-2"))
                    ui.onNodeWithTag("download-episode-2").assertIsOn()
                    list.performScrollToNode(hasTestTag("download-episode-4"))
                    ui.onNodeWithTag("download-episode-4").assertIsOn()
                    tap("download-next")
                    started.clear()
                    tap("confirm-selection-download")
                    queued()
                    val second = waitFor(2, OfflineState.DOWNLOADING, true)
                    shot("queue-24")
                    tap("offline-cancel-${second.id}")
                    waitFor(4, OfflineState.DOWNLOADING, true)
                    shot("queue-4")
                    assertEquals(listOf(2, 4), started.toList())
                    tap("offline-cancel")
                    waitFor(4, OfflineState.CANCELLED)
                    tap("offline-remove")
                    tap("offline-confirm-delete")
                    text("Загрузок пока нет")
                    seasonMenu()
                    tap("source-pick")
                    awaitTag("download-next")
                    tap("download-episode-2")
                    list.performScrollToNode(hasTestTag("download-episode-4"))
                    tap("download-episode-4")
                    tap("download-next")
                    tap("confirm-selection-download")
                    queued()
                    waitFor(2, OfflineState.DOWNLOADING)
                    tap("offline-cancel-group")
                    tap("offline-confirm-cancel")
                    text("Скачивание отменено")
                    shot("queue-empty")
                    assertTrue(runBlocking { store.observe(config).first().isEmpty() })
                    seasonMenu()
                    tap("source-continue")
                    awaitTag("confirm-season-download")
                    shot("season-confirm")
                    tap("download-change")
                    awaitTag("download-next")
                    ui.onNodeWithTag("download-episode-1").assertIsOn()
                    ui.onNodeWithTag("download-next").assertIsEnabled()
                    device.pressBack()
                    tap("source-continue")
                    tap("confirm-season-download")
                    queued()
                    val saved = waitFor(1, OfflineState.READY)
                    waitFor(2, OfflineState.DOWNLOADING, true)
                    shot("season-queue")
                    val queue = ui.onNodeWithTag("offline-list")
                    queue.performScrollToNode(hasTestTag("offline-cancel-group"))
                    tap("offline-cancel-group")
                    awaitTag("offline-confirm-cancel")
                    shot("queue-confirm")
                    device.pressBack()
                    tap("offline-cancel-group")
                    tap("offline-confirm-cancel")
                    runBlocking { withTimeout(5000) { store.observe(config).first { it.size == 1 && it.single().id == saved.id } } }
                    assertNotNull(runBlocking { store.localFile(config, saved.id) })
                    shot("queue-kept")
                    scenario.onActivity { model.page("library") }
                    awaitTag("open-library-downloads")
                    shot("mine")
                    tap("open-library-downloads")
                    awaitTag("offline-list")
                    shot("library")
                } catch (error: Throwable) {
                    shot("failure")
                    throw error
                }
            }
        }
    }


    @Test fun externalEpisodePlaysWithServerStopped() {
        val title = Metadata("tmdb:tv:62718", "Полярная ночь", null, null, kind = "tv",
            animation = true, originalLanguage = "ja")
        val season = AnimeSeason(title.id, 3)
        val episode = 7
        // Three seconds of silent H.264, generated from a solid colour.
        val ts = instrumentation.context.assets.open("offline-segment.mpegts").use { it.readBytes() }
        val store = OfflineDownloads.get(context)
        val parts = java.util.concurrent.atomic.AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                request.accountResponse()?.let { return it }
                val url = requireNotNull(request.requestUrl)
                val response = MockResponse()
                return when (url.encodedPath) {
                    searchPath -> response.setBody(searchResults().toString())
                    "/api/v1/metadata/tv/62718" -> response.setBody("""{"external_ids":{"imdb_id":"tt9182541"}}""")
                    "/api/v1/metadata/segments/series/tt9182541/3/7/6" -> response.setBody(
                        """{"segments":{"outro":{"start_ms":1000,"end_ms":6000,"match":"exact","confidence":1}}}""")
                    "/api/v1/${season.route(episode)}" -> response.setBody(if (request.method == "POST")
                        """{"hash":"${season.releaseId}","id":"$fixtureHandle","episodes":[4,7,8]}"""
                        else """{"season":3,"episode":7,"voices":2,"quality":720,"qualities":[720,360]}""")
                    "$playbackPath/$fixtureHandle/options" -> {
                        val tid = url.queryParameter("tid") ?: "42"
                        response.setBody("""{"tid":$tid,"quality":720,"downloads":true,"voices":[
                            {"id":42,"name":"Луна","qualities":[720]},
                            {"id":73,"name":"Заря","qualities":[720,360],"openingEndMs":1000}]}""")
                    }
                    fixtureStreamPath -> {
                        if (url.queryParameter("download") != "1" || url.queryParameter("file") != "7" ||
                            url.queryParameter("tid") != "73" || url.queryParameter("quality") != "360" ||
                            request.getHeader("Authorization") != "Bearer fixture-access") return response.setResponseCode(400)
                        val link = "$fixtureStreamPath?file=7&tid=73&quality=360&view=${url.queryParameter("view")}&part="
                        if (url.queryParameter("part") == null) response.setBody(
                            "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:3,\n$link${"a".repeat(22)}\n" +
                                "#EXT-X-DISCONTINUITY\n#EXTINF:3,\n$link${"b".repeat(22)}\n#EXT-X-ENDLIST\n")
                        else {
                            parts.incrementAndGet()
                            response.setBody(Buffer().write(ts))
                        }
                    }
                    else -> response.setResponseCode(404)
                }
            }
        }
        val config = server.startMjServer()
        runBlocking {
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            context.getSharedPreferences("playback-preferences", 0).edit().remove("quality").commit()
            Settings(context).let { it.handleLegacyHistory(); it.save(config); it.destination("home") }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitTag("app-content")
                scenario.onActivity {
                    val model = ViewModelProvider(it)[WatchModel::class.java]
                    model.metadata(title, cache = false)
                    model.findSeriesReleases(title, 3, episode, download = true)
                }
                fun tap(tag: String) {
                    awaitTag(tag)
                    ui.onNodeWithTag(tag).assertIsEnabled().performClick()
                }
                tap("external-source-animetka")
                tap("source-continue")
                tap("download-voice-73")
                tap("download-quality-360")
                tap("confirm-episode-download")
                val item = runBlocking { withTimeout(30_000) {
                    store.observe(config).first { rows ->
                        rows.any { it.state == OfflineState.READY || it.state == OfflineState.FAILED }
                    }.single()
                } }
                assertEquals(item.error, OfflineState.READY, item.state)
                assertEquals(season.key(episode), item.contentKey)
                assertEquals("360p · Заря", item.quality)
                assertEquals(2, parts.get())
                assertEquals(ts.size * 2L, item.totalBytes)
                val file = runBlocking { requireNotNull(store.localFile(config, item.id)) }
                assertFalse(file.readText().contains("part="))
                server.shutdown()
                assertEquals(listOf(SkipSegment(SegmentKind.INTRO, 0, 1000), SkipSegment(SegmentKind.OUTRO, 1000, 6000)),
                    runBlocking { store.localSegments(config, item.id) })
                scenario.onActivity { ViewModelProvider(it)[WatchModel::class.java].openDownloads() }
                tap("offline-play-${item.id}")
                awaitPlaying(episode, file)
                leavePlayer()
                awaitTag("offline-list")
                runBlocking { store.remove(config, item.id) }
                assertFalse(file.exists())
                assertFalse(File(file.parentFile, "${item.id}.ts").exists())
            }
        } finally { server.shutdown() }
    }

    @Test fun downloadMovieAndSeason() {
        val selectSubset=viewport=="phone"
        val unselectedEpisode=42 to "Северный сигнал S01E03.mp4"
        val bytes=(fileIds+unselectedEpisode.first).associateWith {id ->
            // A valid trailing MP4 free box distinguishes the server responses.
            video+Buffer().writeInt(12).writeUtf8("free").writeInt(id).readByteArray()
        }
        MockWebServer().use {server ->
            val streamed=java.util.concurrent.ConcurrentLinkedQueue<Int>()
            server.dispatcher=object : Dispatcher() {
                override fun dispatch(request:RecordedRequest):MockResponse {
                    request.accountResponse()?.let { return it }
                    val url=request.requestUrl ?: return MockResponse().setResponseCode(400)
                    return when {
                        url.encodedPath.endsWith("/metadata/tv/24") -> MockResponse().setBody(
                            """{"id":24,"name":"${series.title}","external_ids":{"imdb_id":"tt6810923"},"seasons":[{"season_number":1}]}""")
                        url.encodedPath.endsWith("/metadata/tv/24/seasons/1") -> MockResponse().setBody(
                            """{"episodes":[{"episode_number":1},{"episode_number":2},{"episode_number":3}]}""")
                        url.encodedPath.endsWith("/segments/series/tt6810923/1/1/10") -> MockResponse().setBody(
                            """{"segments":{"intro":{"start_ms":0,"end_ms":8000,"match":"exact","confidence":1}}}""")
                        url.encodedPath.endsWith("/segments/series/tt6810923/1/2/10") -> MockResponse().setBody(
                            """{"segments":{"recap":{"start_ms":0,"end_ms":7000,"match":"exact","confidence":1}}}""")
                        url.encodedPath==searchPath -> {
                            val query = url.queryParameter("query").orEmpty()
                            val media = listOf(film, series).firstOrNull { query.contains(it.title, ignoreCase = true) }
                            val releases = if (media == null) searchResults() else
                                searchResults(releaseResult("${media.title} 720p", media.hash))
                            MockResponse().setBody(releases.toString())
                        }
                        url.encodedPath==playbackPath -> {
                            val raw=request.body.readUtf8()
                            val media=listOf(film,series).singleOrNull {it.hash in raw}
                                ?: return MockResponse().setResponseCode(404)
                            val available=if(media===series&&selectSubset)media.files+unselectedEpisode else media.files
                            val files=JSONArray().apply {available.forEach {(id,path) ->
                                put(JSONObject().put("id",id).put("path",path).put("length",bytes.getValue(id).size))
                            }}
                            playbackResponse(media.hash, files.toString(), media.hash+"abc")
                        }
                        url.encodedPath.endsWith("/stream") -> {
                            val id=url.queryParameter("file")?.toIntOrNull() ?: return MockResponse().setResponseCode(400)
                            val payload=bytes.getValue(id)
                            // Speed checks request a bounded prefix. Offline downloads request the whole file or an open-ended resume range.
                            val probeEnd=request.getHeader("Range")?.takeIf {it.startsWith("bytes=0-")}
                                ?.removePrefix("bytes=0-")?.toIntOrNull()
                            if(probeEnd!=null && probeEnd in payload.indices) return MockResponse().setResponseCode(206)
                                .setHeader("Content-Range","bytes 0-$probeEnd/${payload.size}")
                                .setBody(Buffer().write(payload,0,probeEnd+1))
                            if(request.method=="GET")streamed.add(id)
                            MockResponse().setHeader("Content-Type","video/mp4")
                                .setBody(Buffer().write(payload)).apply {
                                    if(id==17 || id==31) throttleBody(128*1024,if(id==31)1200 else 850,TimeUnit.MILLISECONDS)
                                }
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val config=server.startMjServer()
            runBlocking {
                context.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
                context.getSharedPreferences("playback-preferences",0).edit().remove("quality").commit()
                val settings=Settings(context)
                settings.handleLegacyHistory()
                settings.save(config)
                settings.destination("home")
                val store=OfflineDownloads.get(context)
                for(item in store.observe(config).first())store.remove(config,item.id)
            }
            ActivityScenario.launch(MainActivity::class.java).use {scenario ->
                awaitTag("app-content")
                for(media in listOf(film,series)) {
                    val useMovieMenu=media===film&&selectSubset
                    val fixtureRelease = runBlocking {
                        ManagedReleases(ManagedApi(config, SecretStore(context))).search(media.title).releases.single()
                    }
                    val fixtureTitle = if (useMovieMenu) null else Metadata(
                        "tmdb:${if (media === film) "movie" else "tv"}:${media.files.first().first}", media.title, null, null,
                        kind = if (media === film) "movie" else "tv",
                    )
                    scenario.onActivity { activity ->
                        val model=ViewModelProvider(activity)[WatchModel::class.java]
                        model.open(fixtureRelease, metadata = fixtureTitle)
                    }
                    val release=hasText("${media.title} 720p") and hasClickAction()
                    if (useMovieMenu) {
                        val rateableFilm = Metadata("tmdb:movie:17", media.title, null, null)
                        scenario.onActivity { activity ->
                            ViewModelProvider(activity)[WatchModel::class.java].open(fixtureRelease, metadata = rateableFilm)
                        }
                        ui.onNodeWithTag("detail-more").performClick()
                        ui.onNodeWithTag("detail-download-movie").assertIsDisplayed()
                        ui.onNodeWithTag("detail-rate").assertIsDisplayed()
                        capture("$viewport-film-title-actions")
                        ui.onNodeWithTag("detail-rate").performClick()
                        awaitTag("rating-save")
                        ui.onNode(hasText("Отмена") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick()
                        ui.waitUntil(5_000) { ui.onAllNodesWithTag("rating-save").fetchSemanticsNodes().isEmpty() }
                        scenario.onActivity { activity ->
                            ViewModelProvider(activity)[WatchModel::class.java].open(fixtureRelease, metadata = null)
                        }
                        ui.onNodeWithTag("detail-more").performClick()
                        capture("$viewport-film-download-menu")
                        ui.onNodeWithTag("detail-download-movie").performClick()
                        awaitTag("confirm-movie-download")
                        capture("$viewport-film-download-confirmation")
                        ui.onNodeWithTag("confirm-movie-download").performClick()
                        awaitTag("detail-title")
                        scenario.onActivity { ViewModelProvider(it)[WatchModel::class.java].openDownloads() }
                    } else if (media === series && selectSubset) {
                        for ((index, file) in media.files.withIndex()) {
                            scenario.onActivity {
                                val model = ViewModelProvider(it)[WatchModel::class.java]
                                val title = checkNotNull(fixtureTitle)
                                model.open(fixtureRelease, metadata = title)
                                model.findSeriesReleases(title, 1, index + 1, download = true)
                            }
                            awaitTag("release-list")
                            ui.onNodeWithTag("release-list").performScrollToNode(release)
                            ui.onNode(release).performClick()
                            ui.onNodeWithTag("source-continue").performClick()
                            awaitTag("confirm-episode-download")
                            if (index == 1) {
                                capture("$viewport-requested-episode-selected")
                                device.pressBack()
                                awaitTag("source-continue")
                                ui.onNodeWithTag("source-continue").performClick()
                                awaitTag("confirm-episode-download")
                            }
                            ui.onNodeWithTag("confirm-episode-download").performClick()
                            awaitTag("detail-title")
                        }
                        scenario.onActivity { ViewModelProvider(it)[WatchModel::class.java].openDownloads() }
                    } else if (media === series) {
                        scenario.onActivity {
                            val model = ViewModelProvider(it)[WatchModel::class.java]
                            model.findSeriesReleases(checkNotNull(fixtureTitle), 1, episode = null, download = true)
                        }
                        awaitTag("release-list")
                        ui.onNodeWithTag("release-list").performScrollToNode(release)
                        ui.onNode(release).performClick()
                        ui.onNodeWithTag("source-continue").performClick()
                        awaitTag("confirm-season-download")
                        ui.onNodeWithTag("confirm-season-download").performClick()
                        awaitTag("detail-title")
                        scenario.onActivity { ViewModelProvider(it)[WatchModel::class.java].openDownloads() }
                    } else {
                        scenario.onActivity { ViewModelProvider(it)[WatchModel::class.java].findReleases() }
                        awaitTag("source-download")
                        ui.onNodeWithTag("release-list").performScrollToNode(release)
                        ui.onNode(release).performClick()
                        ui.onNodeWithTag("source-download").assertIsEnabled().performTouchInput { click() }
                        awaitTag("file-list")
                        val id = media.files.single().first
                        ui.waitUntil(5000) {
                            runCatching { ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-$id")) }.isSuccess
                        }
                        ui.onNodeWithTag("file-$id").assertIsOn()
                        ui.onNodeWithTag("file-download").performClick()
                    }
                    awaitTag("offline-list")
                    val store = OfflineDownloads.get(context)
                    for ((id, _) in media.files) {
                        if(id==17 || id==31) {
                            runBlocking {withTimeout(12000) {
                                store.observe(config).first {list -> list.any {
                                    it.fileId==id&&it.state==OfflineState.DOWNLOADING&&it.bytesDownloaded>it.totalBytes/4
                                }}
                            }}
                            awaitTag("download-estimate", useUnmergedTree = true)
                            ui.onNodeWithTag("offline-list", useUnmergedTree = true).performScrollToNode(hasTestTag("download-estimate"))
                            capture(if(id==17) "$viewport-movie-download-estimate" else "$viewport-downloading")
                        }
                        if(id==31) {
                            device.pressHome()
                            ui.waitUntil(5000) {
                                var background = false
                                instrumentation.runOnMainSync {
                                    background = ActivityLifecycleMonitorRegistry.getInstance()
                                        .getActivitiesInStage(Stage.RESUMED).none { it is MainActivity }
                                }
                                background
                            }
                            val manager = context.getSystemService(NotificationManager::class.java)
                            val ongoing = manager.activeNotifications.single {
                                it.notification.channelId == "offline-downloads"
                            }.notification
                            assertTrue(ongoing.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains("Серия 2"))
                            assertTrue(ongoing.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("%"))
                            if (android.os.Build.VERSION.SDK_INT >= 36) {
                                assertEquals("android.app.Notification\$ProgressStyle", ongoing.extras.getString(Notification.EXTRA_TEMPLATE))
                            }
                            if (device.openNotification()) {
                                capture("$viewport-download-notification")
                                device.pressBack()
                            }
                        }
                        val item=runBlocking {withTimeout(30000) {
                            store.observe(config).first {list -> list.any {it.fileId==id&&it.state in setOf(OfflineState.READY,OfflineState.FAILED)}}
                                .single {it.fileId==id}
                        }}
                        assertEquals(item.error,OfflineState.READY,item.state)
                        assertFalse("Downloading must not start the player",PlaybackActivity.hasActivePlayback())
                        val local=runBlocking {store.localFile(config,item.id)} ?: error("Download is not readable")
                        assertArrayEquals("Downloaded bytes for #$id",bytes.getValue(id),local.readBytes())
                        if (id == 17) {
                            val card = "offline-movie-${item.id}"
                            ui.onNodeWithTag("offline-list").performScrollToNode(hasTestTag(card))
                            ui.onNode(hasText(item.title) and hasAnyAncestor(hasTestTag(card)), useUnmergedTree = true)
                                .performTouchInput { click() }
                            awaitTag("detail-offline")
                            assertFalse(PlaybackActivity.hasActivePlayback())
                            capture("$viewport-film-from-downloads")
                            ui.onNodeWithContentDescription("Назад").performSemanticsAction(SemanticsActions.OnClick)
                            awaitTag("offline-list")
                        }
                        if(id==24) File(context.noBackupFilesDir,"offline-media/${item.id}.poster").writeText("invalid artwork")
                        if(id==31 || id==17) {
                            // A valid cover on a later episode is available even if the first image failed.
                            val bitmap = android.graphics.BitmapFactory.decodeResource(context.resources,
                                dev.mjwatch.designsystem.R.drawable.demo_orbit, android.graphics.BitmapFactory.Options().apply { inScaled = false })
                            try {
                                File(context.noBackupFilesDir,"offline-media/${item.id}.poster").outputStream().use {
                                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it))
                                }
                            } finally {bitmap.recycle()}
                        }
                    }
                }
            }
            val store = OfflineDownloads.get(context)
            val episodes = runBlocking { store.observe(config, readyOnly = true).first() }.filter { it.episode != null }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitTag("app-content")
                scenario.onActivity {
                    ViewModelProvider(it)[WatchModel::class.java].metadata(
                        Metadata("tmdb:tv:24", series.title, null, null, kind = "tv"), cache = false)
                }
                awaitTag("detail-offline")
                capture("$viewport-downloaded-series")
                ui.onNodeWithTag("detail-offline").performClick()
                awaitDownload(config, episodes.single { it.episode == 1 })
                leavePlayer()
                awaitTag("detail-episode-grid")
                val grid = ui.onNodeWithTag("detail-episode-grid")
                grid.performScrollToNode(hasTestTag("episode-menu-2"))
                ui.onNodeWithTag("episode-menu-2").performClick()
                awaitTag("episode-offline")
                device.pressBack()
                ui.onNodeWithTag("episode-2").performClick()
                awaitDownload(config, episodes.single { it.episode == 2 })
                leavePlayer()
            }
            assertEquals(fileIds.toSet(),streamed.toSet())
            assertEquals("Only the selected files were requested once",fileIds.size,streamed.size)
        }
    }

    @Test fun playEachDownloadAfterColdStartWithoutNetwork() {
        val connectivity=context.getSystemService(ConnectivityManager::class.java)
        assertNull("Disable Wi-Fi and cellular before the second instrumentation invocation",connectivity.activeNetwork)
        val config=runBlocking {Settings(context).config.first()}
        val store=OfflineDownloads.get(context)
        val downloads=runBlocking {store.observe(config).first()}
        assertEquals(fileIds.toSet(),downloads.map {it.fileId}.toSet())
        assertTrue(downloads.all {it.state==OfflineState.READY})
        assertEquals(listOf(1,2),downloads.filter {it.title==series.title}.mapNotNull {it.episode}.sorted())
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitTag("offline-list")
            ui.onNodeWithTag("offline-home").assertIsDisplayed()
            ui.onNodeWithText("Без сети").assertIsDisplayed()
            ui.onNodeWithTag("bottom-navigation").assertDoesNotExist()
            ui.waitUntil(8000) {ui.onAllNodesWithText(series.title).fetchSemanticsNodes().isNotEmpty()}
            val seriesEpisodes=downloads.filter { it.title==series.title }.sortedBy { it.episode }
            val poster=runBlocking {store.localPoster(config,seriesEpisodes.map {it.id},allowNetwork=false)}
            assertEquals("${seriesEpisodes[1].id}.poster",poster?.name)
            val list=ui.onNodeWithTag("offline-list")
            list.performScrollToNode(hasTestTag("offline-season"))
            ui.onNode(hasTestTag("offline-poster") and hasAnyAncestor(hasTestTag("offline-season")),
                useUnmergedTree=true).assertIsDisplayed()
            list.performScrollToIndex(0)
            capture("$viewport-ready")
            val header = ui.onNodeWithTag("offline-expand")
            val card = ui.onNodeWithTag("offline-season")
            fun pressHeader(state: String) {
                val bounds = card.getUnclippedBoundsInRoot()
                header.assertWidthIsEqualTo(bounds.right - bounds.left)
                header.performTouchInput { down(centerLeft + androidx.compose.ui.geometry.Offset(8.dp.toPx(), 0f)) }
                capture("$viewport-header-$state")
                header.performTouchInput { up() }
            }
            pressHeader("collapsed")
            capture("$viewport-ready-expanded")
            pressHeader("expanded")
            ui.onNodeWithTag("offline-episodes").assertDoesNotExist()
            header.performClick()
            list.performScrollToNode(hasTestTag("offline-remove-group"))
            ui.onNodeWithTag("offline-remove-group").performClick()
            capture("$viewport-mixed-series")
            ui.onNodeWithTag("offline-dismiss-delete").performClick()
            list.performScrollToNode(hasTestTag("offline-remove"))
            ui.onNodeWithTag("offline-remove").performClick()
            capture("$viewport-mixed-movie")
            ui.onNodeWithTag("offline-dismiss-delete").performClick()
            for(id in fileIds) {
                val download=downloads.single {item->item.fileId==id}
                val file=runBlocking {store.localFile(config,download.id)} ?: error("Missing local file #$id after cold start")
                val button="offline-play-${download.id}"
                if (id != 17 && ui.onAllNodesWithTag(button).fetchSemanticsNodes().isEmpty()) {
                    list.performScrollToNode(hasTestTag("offline-expand"))
                    ui.onNodeWithTag("offline-expand").performClick()
                }
                val target = if (id == 17) "offline-movie-${download.id}" else button
                ui.onNodeWithTag("offline-list").performScrollToNode(hasTestTag(target))
                if (id == 17) {
                    ui.onNode(hasText(download.title) and hasAnyAncestor(hasTestTag(target)), useUnmergedTree = true)
                        .performTouchInput { click() }
                    awaitTag("detail-offline")
                    ui.onNodeWithTag("detail-offline").performClick()
                } else ui.onNodeWithTag(button).performClick()
                awaitPlaying(id,file)
                assertNull(connectivity.activeNetwork)
                if (id == seriesEpisodes.first().fileId) {
                    ui.onNodeWithTag("player-episodes").assertIsDisplayed()
                    ui.onNodeWithTag("player-previous-episode").assertIsNotEnabled()
                    assertSkip(SegmentKind.INTRO)
                    ui.onNodeWithTag("player-next-episode").performClick()
                    awaitDownload(config, seriesEpisodes.last())
                    ui.onNodeWithTag("player-next-episode").assertIsNotEnabled()
                    assertSkip(SegmentKind.RECAP)
                    capture("$viewport-downloaded-switch")
                    ui.onNodeWithTag("player-previous-episode").performClick()
                    awaitDownload(config, seriesEpisodes.first())
                    assertSkip(SegmentKind.INTRO)
                    assertNull(connectivity.activeNetwork)
                }
                if (id == 17) {
                    // A fresh Android emulator may display the system immersive-mode tutorial.
                    device.findObject(androidx.test.uiautomator.By.text("Got it"))?.click()
                    capture("$viewport-player")
                }
                leavePlayer()
                if (id == 17) {
                    awaitTag("detail-offline")
                    ui.onNodeWithContentDescription("Назад").performSemanticsAction(SemanticsActions.OnClick)
                }
                awaitTag("offline-list")
            }
            ui.onNodeWithTag("offline-select").performClick()
            list.performScrollToNode(hasTestTag("offline-select-season"))
            ui.onNodeWithTag("offline-delete-selected").assertIsNotEnabled()
            capture("$viewport-delete-empty")
            val first = seriesEpisodes.first()
            val remaining = seriesEpisodes.last()
            ui.onNodeWithTag("offline-select-${first.id}").performClick().assertIsOn()
            capture("$viewport-delete-pick")
            ui.onNodeWithTag("offline-delete-selected").performClick()
            capture("$viewport-delete-confirm")
            ui.onNodeWithTag("offline-dismiss-delete").performClick()
            ui.onNodeWithTag("offline-select-${first.id}").assertIsOn()
            ui.onNodeWithTag("offline-delete-selected").performClick()
            ui.onNodeWithTag("offline-confirm-delete").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithTag("offline-select-${first.id}").fetchSemanticsNodes().isEmpty() }
            val button = "offline-play-${remaining.id}"
            list.performScrollToNode(hasTestTag(button))
            capture("$viewport-partial")
            ui.onNodeWithTag(button).performClick()
            awaitPlaying(remaining.fileId, checkNotNull(runBlocking { store.localFile(config, remaining.id) }))
            assertNull(connectivity.activeNetwork)
            capture("$viewport-episode-player")
            leavePlayer()
            awaitTag("offline-list")
            ui.onNodeWithTag("offline-select").performClick()
            list.performScrollToNode(hasTestTag("offline-select-season"))
            ui.onNodeWithTag("offline-select-season").performClick().assertIsOn()
            ui.onNodeWithTag("offline-delete-selected").performClick()
            ui.onNodeWithTag("offline-confirm-delete").performClick()
            runBlocking {withTimeout(5000) {store.observe(config).first { rows -> rows.map {it.fileId}==listOf(17) }}}
            ui.waitUntil(5000) { ui.onAllNodesWithTag("offline-season").fetchSemanticsNodes().isEmpty() }
            capture("$viewport-movie-only")
            ui.onNodeWithTag("offline-remove").performClick()
            capture("$viewport-movie-delete")
            ui.onNodeWithTag("offline-dismiss-delete").performClick()
        }

        // The managed player has an expired token and no usable server listener.
        // Loopback still works in airplane mode, so any refresh attempt reaches this socket.
        val download=downloads.single {it.fileId==17}
        val file=runBlocking {store.localFile(config,download.id)} ?: error("Missing local movie")
        verifyNoManagedSession(config,download,file)
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitTag("offline-remove")
            ui.onNodeWithTag("offline-remove").performClick()
            ui.onNodeWithTag("offline-confirm-delete").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText("Загрузок пока нет").fetchSemanticsNodes().isNotEmpty() }
            capture("$viewport-empty")
        }
    }

    private fun verifyNoManagedSession(previous:Config,download:OfflineDownload,file:File) {
        ServerSocket(0,5,InetAddress.getByName("127.0.0.1")).use {listener ->
            val config=Config(managedUrl="https://127.0.0.1:${listener.localPort}",
                serverId="offline-test",userId="offline-test")
            val secrets=SecretStore(context)
            val expiry="expires:${endpoint(config.managedUrl).origin()}:${config.scope}"
            secrets.put(expiry,"0")
            try {
                runBlocking {Settings(context).save(config)}
                val episode=PlaybackEpisode(Uri.fromFile(file).toString(),download.path,download.fileId)
                ActivityScenario.launch<PlaybackActivity>(PlaybackActivity.offlineIntent(
                    context,episode,download.title,download.releaseId,mobile=true)).use {
                    awaitPlaying(download.fileId,file)
                }
                listener.soTimeout=750
                assertThrows("Local playback must not attempt a managed connection",SocketTimeoutException::class.java) {
                    listener.accept().close()
                }
            } finally {
                secrets.put(expiry,"")
                runBlocking {Settings(context).save(previous)}
            }
        }
    }

    private fun awaitDownload(config: Config, item: OfflineDownload) {
        val file = runBlocking { requireNotNull(OfflineDownloads.get(context).localFile(config, item.id)) }
        awaitPlaying(item.fileId, file)
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<PlaybackActivity>().single()
            assertEquals(item.id, activity.intent.getStringExtra("offlineDownloadId"))
            assertEquals(item.contentKey, activity.intent.getStringExtra("contentKey"))
            assertEquals(item.releaseId, activity.intent.getStringExtra("releaseId"))
            assertEquals(item.episode, activity.intent.getIntExtra("segmentEpisode", -1))
        }
    }

    private fun assertSkip(kind: SegmentKind) {
        awaitTag("player-skip")
        ui.onNodeWithTag("player-skip").assertIsDisplayed()
        ui.onNodeWithTag("player-timeline").assert(hasContentDescription(kind.label, substring = true))
    }

    private fun leavePlayer() {
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<PlaybackActivity>().single()
            activity.onBackPressedDispatcher.onBackPressed()
        }
    }

    private fun awaitPlaying(id:Int,file:File) {
        var started=false
        ui.waitUntil(25000) {
            instrumentation.runOnMainSync {
                val activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<PlaybackActivity>().singleOrNull()
                if(activity?.firstFrameSeen==true) {
                    val player=playerField.get(activity) as Player
                    assertEquals(id,activity.intent.getIntExtra("fileId",-1))
                    assertEquals(file,File(player.currentMediaItem!!.localConfiguration!!.uri.path!!))
                    assertFalse(activity.intent.hasExtra("torrentHandle"))
                    assertFalse(activity.intent.hasExtra("remoteSession"))
                    started=player.duration>0&&player.isPlaying&&player.currentPosition>400
                }
            }
            started
        }
    }

    private fun awaitTag(tag:String, useUnmergedTree: Boolean = false) = ui.waitUntil(15000) {
        ui.onAllNodesWithTag(tag, useUnmergedTree).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }

    private fun capture(name:String) {
        ui.waitForIdle()
        Thread.sleep(350)
        val dir=File(context.getExternalFilesDir(null),"offline-0.10.0").apply {mkdirs()}
        assertTrue("Screenshot $name",device.takeScreenshot(File(dir,"$name.png")))
    }
}
