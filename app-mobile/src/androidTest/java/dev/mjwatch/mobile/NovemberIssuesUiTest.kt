@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.mobile

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.mjwatch.designsystem.ServerStatusOverview
import dev.mjwatch.designsystem.WatchTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class NovemberIssuesUiTest {
    private val config=Config(connectionMode="managed",managedUrl="https://127.0.0.1:1",serverId="november-issues",userId="fixture",demo=true,theme="dark")
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(config);Settings(c).destination("history")
        val db=Room.databaseBuilder(c,WatchDatabase::class.java,"watch.db").addMigrations(*WatchDatabase.MIGRATIONS).build()
        try {
            db.syncDao().clearEntities(config.scope);db.syncDao().clearOutbox(config.scope)
            db.syncDao().put(SyncCursor(config.scope,"fixture",1))
            val entry=LibraryEntry("fixture:series","Тест истории","fixture",1)
            db.syncDao().put(SyncEntity(config.scope,"opening",entry.id,entry.syncJson().toString(),1))
            val progress=Progress("fixture:progress",entry.id,7,"Show.S02E03.mkv",60000,300000,1,false)
            db.syncDao().put(SyncEntity(config.scope,"progress",progress.key,progress.syncJson().toString(),1))
        } finally {db.close()}
    }}
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    private fun model():WatchModel {
        lateinit var m:WatchModel
        compose.runOnIdle {m=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {m.scopedLibrary.value.entries.size==1&&m.scopedLibrary.value.positions.size==1}
        return m
    }
    private fun capture(name:String) {
        compose.waitForIdle()
        val i=InstrumentationRegistry.getInstrumentation()
        val dir=File(i.targetContext.getExternalFilesDir(null),"november-issues").apply {mkdirs()}
        Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"$name.png")))
    }
    @Test fun episodeAndHistoryDeletion() {
        val m=model()
        compose.onNodeWithContentDescription("Сезон 2 · Серия 3",substring=true).assertIsDisplayed()
        capture("history-episode")
        compose.onNodeWithContentDescription("Действия с «Тест истории»").performClick()
        compose.onNodeWithText("Удалить").assertIsDisplayed()
        capture("history-actions")
        compose.onNodeWithText("Удалить").performClick()
        compose.waitUntil(10000) {m.scopedLibrary.value.entries.isEmpty()}
        compose.onNodeWithText("Пока пусто").assertExists()
    }
    @Test fun searchSpinnerCoversSlowReleaseRequests() {
        val m=model()
        val server=okhttp3.mockwebserver.MockWebServer()
        val responses=List(2){CountDownLatch(1)}
        val requestIndex=AtomicInteger()
        server.start()
        try {
            val body="""<rss><channel><item><title>Sintel 720p</title><link>magnet:?xt=urn:btih:08ada5a7a6183aae1e09d831df6748d566095a10</link></item></channel></rss>"""
            server.dispatcher=object:okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):okhttp3.mockwebserver.MockResponse {
                    if(request.requestUrl?.queryParameter("t")=="caps") return okhttp3.mockwebserver.MockResponse().setBody("<caps/>")
                    val ready=responses.getOrNull(requestIndex.getAndIncrement())?.await(20,TimeUnit.SECONDS)==true
                    return if(ready) okhttp3.mockwebserver.MockResponse().setBody(body)
                    else okhttp3.mockwebserver.MockResponse().setResponseCode(503)
                }
            }
            val url=server.url("/parser").toString()
            runBlocking {Settings(compose.activity).save(config.copy(connectionMode="direct",demo=false,jackett=url,releaseApi="prowlarr",indexers="2",localHttp=true))}
            compose.waitUntil(10000) {m.state.value.config.jackett==url}
            compose.runOnIdle {m.search("Sintel")}
            Assert.assertNotNull("Connected to Prowlarr",server.takeRequest(10,TimeUnit.SECONDS))
            Assert.assertNotNull("Search request reached Prowlarr",server.takeRequest(10,TimeUnit.SECONDS))
            compose.onNodeWithContentDescription("Поиск…").assertIsDisplayed()
            capture("search-loading")
            responses[0].countDown()
            compose.waitUntil(15000) {!m.state.value.busy}
            compose.onNodeWithContentDescription("Поиск…").assertDoesNotExist()
            compose.onNodeWithText("Sintel 720p").assertExists()
            compose.runOnIdle {m.metadata(Metadata("tmdb:movie:1","Sintel",null,null));m.findReleases()}
            Assert.assertNotNull("Release request reached Prowlarr",server.takeRequest(10,TimeUnit.SECONDS))
            compose.onNodeWithContentDescription("Ищем раздачи…").assertIsDisplayed()
            capture("releases-loading")
            responses[1].countDown()
            compose.waitUntil(15000) {!m.state.value.busy}
            compose.onNodeWithContentDescription("Ищем раздачи…").assertDoesNotExist()
            compose.onNodeWithText("Sintel 720p").assertExists()
        } finally {
            responses.forEach {it.countDown()}
            server.shutdown()
        }
    }
    @Test fun slowTrackerStillShowsPartialResultsDuringManualSpeedCheck() {
        val m = model()
        val allowSlow = CountDownLatch(1)
        val first = "Sintel 1080p First"
        val better = "Sintel 1080p Better"
        val fastHash = "1".repeat(40)
        val slowHash = "2".repeat(40)
        val fastAdds = AtomicInteger()
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val response = okhttp3.mockwebserver.MockResponse()
                    if (request.path?.startsWith("/stream/") == true) return response.setResponseCode(206).setBody("video")
                    if (request.path == "/torrents") {
                        val body = org.json.JSONObject(request.body.readUtf8())
                        val hash = body.optString("hash").ifEmpty { body.getString("link").substringAfter("urn:btih:") }
                        if (hash == fastHash && body.getString("action") == "add") fastAdds.incrementAndGet()
                        val speed = if (hash == slowHash) 2_000_000 else 250_000
                        return response.setBody("""{"hash":"$hash","download_speed":$speed,"file_stats":[{"id":1,"path":"Sintel.mkv","length":67108864}]}""")
                    }
                    if (request.requestUrl?.queryParameter("t") == "caps") return response.setBody("<caps/>")
                    val slow = request.path?.startsWith("/2/") == true
                    if (slow && !allowSlow.await(16, TimeUnit.SECONDS)) return response.setResponseCode(503)
                    val title = if (slow) better else first
                    val seeds = if (slow) 30 else 2
                    val hash = if (slow) slowHash else fastHash
                    return response.setBody("""<rss><channel><item><title>$title</title><guid>$title</guid><link>magnet:?xt=urn:btih:$hash</link><attr name="seeders" value="$seeds"/></item></channel></rss>""")
                }
            }
            val url = server.url("/").toString().trimEnd('/')
            runBlocking { Settings(compose.activity).save(config.copy(connectionMode = "direct", demo = false,
                jackett = url, torrServer = url, releaseApi = "prowlarr", indexers = "1,2", localHttp = true)) }
            compose.waitUntil(10_000) { m.state.value.config.jackett == url }
            compose.runOnIdle { m.metadata(Metadata("tmdb:movie:1", "Sintel", null, null)); m.findReleases() }
            val list = compose.onNodeWithTag("release-list")
            val firstSpeed = hasContentDescription("Мбит/с, низкая скорость", substring = true)
            try {
                compose.waitUntil(10_000) { m.state.value.results.any { it.title == first } }
                val release = m.state.value.results.first { it.title == first }
                val button = "release-speed-${release.id}"
                list.performScrollToNode(hasTestTag(button))
                Assert.assertEquals(0, fastAdds.get())
                compose.onNodeWithTag(button).performClick()
                compose.waitUntil(12_000) { compose.onAllNodes(firstSpeed).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(first).assertIsDisplayed()
                list.performScrollToNode(hasContentDescription("Ищем раздачи…"))
                compose.onNodeWithContentDescription("Ищем раздачи…").assertIsDisplayed()
                capture("release-search-partial")
            } finally { allowSlow.countDown() }
            compose.waitUntil(10_000) { !m.state.value.busy && m.state.value.results.size == 2 }
            list.performScrollToNode(hasText(better))
            compose.onNodeWithText(better).assertIsDisplayed()
            Assert.assertEquals(1, fastAdds.get())
            compose.onNodeWithContentDescription("Ищем раздачи…").assertDoesNotExist()
            capture("release-search-loaded")
        }
    }

    @Test fun speedCheckRunsOnlyOnClickAndKeepsReleaseOrder() {
        val m = model()
        val names = listOf("Sintel 1080p A", "Sintel 1080p B", "Sintel 1080p C")
        val hashes = names.indices.map { (it + 1).toString().repeat(40) }
        val probed = java.util.concurrent.LinkedBlockingQueue<String>()
        val allowProbe = CountDownLatch(1)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val response = okhttp3.mockwebserver.MockResponse()
                    return when {
                        request.requestUrl?.queryParameter("t") == "caps" -> response.setBody("<caps/>")
                        request.path?.startsWith("/stream/") == true -> response.setResponseCode(206).setBody("video")
                        request.path == "/torrents" -> {
                            val body = org.json.JSONObject(request.body.readUtf8())
                            val hash = body.optString("hash").ifEmpty { body.getString("link").substringAfter("urn:btih:") }
                            if (body.optString("action") == "add") {
                                probed.add(hash)
                                if (!allowProbe.await(10, TimeUnit.SECONDS)) return response.setResponseCode(503)
                            }
                            response.setBody("""{"hash":"$hash","download_speed":2000000,"file_stats":[{"id":1,"path":"Sintel.mkv","length":67108864}]}""")
                        }
                        else -> response.setBody(names.zip(hashes).joinToString("", "<rss><channel>", "</channel></rss>") { (name, hash) ->
                            "<item><title>$name</title><link>magnet:?xt=urn:btih:$hash</link></item>"
                        })
                    }
                }
            }
            val url = server.url("/").toString().trimEnd('/')
            runBlocking { Settings(compose.activity).save(config.copy(connectionMode = "direct", demo = false, jackett = url, torrServer = url,
                releaseApi = "prowlarr", indexers = "2", localHttp = true)) }
            compose.waitUntil(10_000) { m.state.value.config.torrServer == url }
            compose.runOnIdle { m.metadata(Metadata("tmdb:movie:1", "Sintel", null, null)); m.findReleases() }
            compose.waitUntil(10_000) { !m.state.value.busy && m.state.value.results.size == 3 }

            val list = compose.onNodeWithTag("release-list")
            val first = m.state.value.results.first()
            val target = m.state.value.results.last()
            val speedButton = "release-speed-${target.id}"
            list.performScrollToIndex(0)
            val firstCard = compose.onNodeWithText(first.title)
            val initialTop = firstCard.fetchSemanticsNode().boundsInRoot.top
            try {
                list.performScrollToNode(hasTestTag(speedButton))
                compose.onNodeWithTag(speedButton).assertIsDisplayed()
                compose.onNodeWithContentDescription("Проверяем скорость").assertDoesNotExist()
                Assert.assertNull(probed.poll(1, TimeUnit.SECONDS))
                compose.onNodeWithTag(speedButton).performClick()
                compose.waitUntil(10_000) { probed.isNotEmpty() }
                Assert.assertEquals(target.magnet!!.substringAfterLast(':'), probed.remove())
                compose.onNodeWithContentDescription("Проверяем скорость").assertIsDisplayed()
                capture("release-speed-checking")
            } finally {
                allowProbe.countDown()
            }
            val goodSpeed = hasContentDescription("Мбит/с, хорошая скорость", substring = true)
            compose.waitUntil(15_000) { compose.onAllNodes(goodSpeed).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(goodSpeed).assertIsDisplayed()
            capture("release-speed-measured")
            list.performScrollToIndex(0)
            Assert.assertEquals(initialTop, firstCard.fetchSemanticsNode().boundsInRoot.top, 1f)
            Assert.assertNull(probed.poll(1, TimeUnit.SECONDS))
        }
    }

    @Test fun watchWaitsForAllSourcesAndPlaysTheBestMatch() {
        val m = model()
        val video = InstrumentationRegistry.getInstrumentation().targetContext.assets.open("demo.mp4").use { it.readBytes() }
        val slow = CountDownLatch(1)
        val prepare = CountDownLatch(1)
        val added = java.util.concurrent.LinkedBlockingQueue<String>()
        val bestHash = "2".repeat(40)
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val response = okhttp3.mockwebserver.MockResponse()
                    val query = request.requestUrl?.queryParameter("q")
                    return when {
                        request.requestUrl?.queryParameter("t") == "caps" -> response.setBody("<caps/>")
                        request.path?.startsWith("/stream/") == true -> response.setBody(okio.Buffer().write(video))
                        request.path == "/torrents" -> {
                            val input = org.json.JSONObject(request.body.readUtf8())
                            val hash = input.optString("link").substringAfterLast(':')
                            added.add(hash)
                            if (!prepare.await(10, TimeUnit.SECONDS)) return response.setResponseCode(503)
                            response.setBody("""{"hash":"$hash","file_stats":[{"id":17,"path":"Sintel.mp4","length":${video.size}}]}""")
                        }
                        else -> {
                            val broad = query == "Sintel"
                            if (broad && !slow.await(10, TimeUnit.SECONDS)) return response.setResponseCode(503)
                            val hash = if (broad) bestHash else "1".repeat(40)
                            val seeds = if (broad) 50 else 2
                            response.setBody("""<rss><channel><item><title>Sintel (2010) 1080p</title><link>magnet:?xt=urn:btih:$hash</link><attr name="seeders" value="$seeds"/></item></channel></rss>""")
                        }
                    }
                }
            }
            val url = server.url("/").toString().trimEnd('/')
            runBlocking { Settings(compose.activity).save(config.copy(connectionMode = "direct", demo = false, jackett = url,
                torrServer = url, releaseApi = "prowlarr", indexers = "2", localHttp = true)) }
            compose.waitUntil(10_000) { m.state.value.config.torrServer == url }
            compose.runOnIdle { m.metadata(Metadata("tmdb:movie:1", "Sintel", null, null, year = 2010)) }
            try {
                compose.onNodeWithTag("detail-watch").performClick()
                compose.onNodeWithText("Ищем видео").assertIsDisplayed()
                capture("auto-play-finding")
                Assert.assertTrue("No torrent may be added during search", added.isEmpty())
                slow.countDown()
                compose.waitUntil(10_000) { added.isNotEmpty() }
                Assert.assertEquals(bestHash, added.remove())
                compose.onNodeWithText("Готовим видео").assertIsDisplayed()
                capture("auto-play-connecting")
            } finally {
                slow.countDown()
                prepare.countDown()
            }
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            var player: dev.mjwatch.playback.PlaybackActivity? = null
            compose.waitUntil(20_000) {
                instrumentation.runOnMainSync {
                    player = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                        .filterIsInstance<dev.mjwatch.playback.PlaybackActivity>()
                        .firstOrNull { it.firstFrameSeen }
                }
                player != null
            }
            instrumentation.runOnMainSync {
                Assert.assertEquals(17, player!!.intent.getIntExtra("fileId", -1))
                player!!.finish()
            }
        }
    }

    @Test fun serverOverviewAdaptsToBothThemes() {
        val m=model()
        for(theme in listOf("dark","light")) {
            runBlocking {Settings(compose.activity).save(config.copy(theme=theme))}
            compose.waitUntil(10000) {m.state.value.config.theme==theme}
            compose.runOnIdle {m.page("server-overview")}
            compose.onNodeWithText("База данных").assertIsDisplayed()
            compose.onNodeWithText("Потоки").assertIsDisplayed()
            capture("server-status-$theme")
        }
    }

    @Test fun compactTelemetryShowsHealthStreamsAndRefresh() {
        var theme by mutableStateOf("dark")
        var initialLoading by mutableStateOf(true)
        var refreshes=0
        val data=org.json.JSONObject().put("databaseHealthy",true).put("torrserverHealthy",true).put("activeStreams",2).put("version","0.1.3")
        compose.runOnUiThread {compose.activity.setContent {
            WatchTheme(theme) {Surface(Modifier.fillMaxSize()) {Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text("Мой сервер",style=MaterialTheme.typography.headlineLarge)
                Box(Modifier.testTag("server-telemetry")) {
                    ServerStatusOverview("https://watch.example:8443", "admin", data.takeUnless { initialLoading },
                        initialLoading, false, System.currentTimeMillis(), false) { refreshes++ }
                }
            }}}
        }}
        compose.onNodeWithTag("content-skeleton").assertIsDisplayed()
        compose.onNodeWithText("База данных").assertIsDisplayed()
        capture("server-telemetry-loading")
        compose.runOnIdle { initialLoading = false }
        compose.onNodeWithTag("content-skeleton").assertDoesNotExist()
        for(value in listOf("dark","light")) {
            compose.runOnIdle {theme=value}
            compose.onNodeWithText("Сервер доступен").assertIsDisplayed()
            compose.onNodeWithText("Работает").assertIsDisplayed()
            compose.onNodeWithText("В норме").assertIsDisplayed()
            compose.onNodeWithText("2").assertIsDisplayed()
            compose.onNodeWithContentDescription("Обновить статус").performClick()
            capture("server-telemetry-$value")
            val bitmap=compose.onNodeWithTag("server-telemetry").captureToImage().asAndroidBitmap()
            val file=File(compose.activity.getExternalFilesDir(null),"november-issues/server-strip-$value.png")
            file.outputStream().use {bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
        }
        compose.runOnIdle {Assert.assertEquals(2,refreshes)}
    }

}
