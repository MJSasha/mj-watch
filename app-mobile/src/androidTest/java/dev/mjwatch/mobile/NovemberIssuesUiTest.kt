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
    @Test fun slowTrackerCanMoveAReleaseAboveTheFirstResults() {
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
            val betterSpeed = hasContentDescription("Мбит/с, хорошая скорость", substring = true)
            try {
                compose.waitUntil(12_000) { compose.onAllNodes(firstSpeed).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(first).assertIsDisplayed()
                list.performScrollToNode(hasContentDescription("Ищем раздачи…"))
                compose.onNodeWithContentDescription("Ищем раздачи…").assertIsDisplayed()
                capture("release-search-partial")
            } finally { allowSlow.countDown() }
            compose.waitUntil(10_000) { !m.state.value.busy && m.state.value.results.size == 2 }
            compose.waitUntil(10_000) { compose.onAllNodes(betterSpeed).fetchSemanticsNodes().isNotEmpty() }
            list.performScrollToNode(hasText(better))
            val top = compose.onNodeWithText(better).fetchSemanticsNode().boundsInRoot.top
            assertThatReleaseIsBelow(list, first, top)
            compose.onNode(firstSpeed).assertIsDisplayed()
            Assert.assertEquals(1, fastAdds.get())
            compose.onNodeWithContentDescription("Ищем раздачи…").assertDoesNotExist()
            capture("release-search-ranked")
        }
    }

    @Test fun speedCheckStartsAutomaticallyAndRanksWithoutABadge() {
        val m = model()
        val names = listOf("Sintel 1080p A", "Sintel 1080p B", "Sintel 1080p C")
        val speeds = listOf(250_000, 1_250_000, 2_000_000)
        val hashes = names.indices.map { (it + 1).toString().repeat(40) }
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
                            if (body.optString("action") == "add" && !allowProbe.await(10, TimeUnit.SECONDS)) {
                                return response.setResponseCode(503)
                            }
                            val hash = body.optString("hash").ifEmpty { body.getString("link").substringAfter("urn:btih:") }
                            val speed = speeds[hashes.indexOf(hash)]
                            response.setBody("""{"hash":"$hash","download_speed":$speed,"file_stats":[{"id":1,"path":"Sintel.mkv","length":67108864}]}""")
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
            try {
                val checking = hasContentDescription("Проверяем скорость")
                list.performScrollToNode(checking)
                compose.onAllNodes(checking).onFirst().assertIsDisplayed()
                compose.onNodeWithText("Проверить скорость").assertDoesNotExist()
                capture("release-speed-checking")
            } finally {
                allowProbe.countDown()
            }
            val goodSpeed = hasContentDescription("Мбит/с, хорошая скорость", substring = true)
            compose.waitUntil(15_000) {
                compose.onAllNodes(goodSpeed).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription("Проверяем скорость").fetchSemanticsNodes().isEmpty()
            }
            list.performScrollToNode(hasText(names.last()))
            val top = compose.onNodeWithText(names.last()).fetchSemanticsNode().boundsInRoot.top
            assertThatReleaseIsBelow(list, names.first(), top)
            list.performScrollToNode(goodSpeed)
            compose.onNode(goodSpeed).assertIsDisplayed()
            compose.onNodeWithText("Рекомендуем").assertDoesNotExist()
            capture("release-speed-ranked")
            for (rating in listOf("средняя", "низкая")) {
                val speed = hasContentDescription("Мбит/с, $rating скорость", substring = true)
                list.performScrollToNode(speed)
                compose.onNode(speed).assertIsDisplayed()
            }
            compose.onNodeWithContentDescription("Проверяем скорость").assertDoesNotExist()
        }
    }

    private fun assertThatReleaseIsBelow(list: SemanticsNodeInteraction, title: String, top: Float) {
        list.performScrollToNode(hasText(title))
        Assert.assertTrue(compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top > top)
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
        var refreshes=0
        val data=org.json.JSONObject().put("databaseHealthy",true).put("torrserverHealthy",true).put("activeStreams",2).put("version","0.1.3")
        compose.runOnUiThread {compose.activity.setContent {
            WatchTheme(theme) {Surface(Modifier.fillMaxSize()) {Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text("Мой сервер",style=MaterialTheme.typography.headlineLarge)
                Box(Modifier.testTag("server-telemetry")) {ServerStatusOverview("https://watch.example:8443","admin",data,false,false,System.currentTimeMillis(),false){refreshes++}}
            }}}
        }}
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
