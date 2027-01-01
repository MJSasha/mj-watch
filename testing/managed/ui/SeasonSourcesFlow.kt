@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.core

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.designsystem.R as DesignR
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.rules.ExternalResource
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Synthetic HTTPS responses. The deliberately unavailable POST records exactly what the client chose. */
abstract class SeasonSourcesFlow<A : ComponentActivity>(activity: Class<A>, private val tv: Boolean) {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private val server = MockWebServer()
    private val launches = AtomicReference<String>()
    private val lists = AtomicInteger()
    private val base = "/api/v1/anime/tv/8844"
    private val one = """{"season":1,"episode":1,"episodeCount":28,"quality":1080,"qualities":[1080,720],"voices":4}"""
    private val two = """{"season":2,"episode":2,"episodeCount":9,"quality":720,"qualities":[720],"voices":3}"""

    @get:Rule(order = 0) val seed = object : ExternalResource() {
        private lateinit var config: Config
        override fun before() {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    request.accountResponse()?.let { return it }
                    val path = request.requestUrl!!.encodedPath
                    val out = MockResponse()
                    if (request.method == "POST" && path.startsWith(base)) {
                        launches.set(path)
                        return out.setResponseCode(404)
                    }
                    return when (path) {
                        "$base/1/1" -> out.setBody(one)
                        "$base/seasons" -> {
                            lists.incrementAndGet()
                            out.setBody("""{"sources":[$one,$two]}""")
                        }
                        "/api/v1/metadata/tv/8844" -> out.setBody("""{"seasons":[{"season_number":1},{"season_number":2}]}""")
                        "/api/v1/metadata/tv/8844/seasons/1" -> out.setBody("""{"episodes":[{"episode_number":1}]}""")
                        searchPath -> out.setBodyDelay(450, TimeUnit.MILLISECONDS).setBody(searchResults(
                            releaseResult("Тихая орбита S01 1080p WEB-DL", "1".repeat(40), 126),
                            releaseResult("Тихая орбита S02 720p BDRip", "2".repeat(40), 54)
                        ).toString())
                        else -> out.setResponseCode(404)
                    }
                }
            }
            config = server.startMjServer()
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            context.getSharedPreferences("playback-preferences", 0).edit().remove("quality").commit()
            runBlocking {
                Settings(context).let { it.handleLegacyHistory(); it.save(config); it.destination("home") }
            }
        }
        override fun after() {
            server.shutdown()
            ManagedApi(config, SecretStore(context)).clearSession()
            runBlocking { Settings(context).signOut(config) }
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule(activity)

    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("seasonShots") != "true") return
        ui.waitForIdle()
        Thread.sleep(400)
        val dir = File(context.getExternalFilesDir(null), "anime-review").apply { mkdirs() }
        check(UiDevice.getInstance(instrument).takeScreenshot(File(dir, "$name.png")))
    }

    @Test fun chooseSecondSeasonDespiteDelayedTorrents() {
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
        ui.waitUntil(12000) { model.state.value.config.historyEnabled && !model.state.value.initializing }
        ui.runOnIdle { model.metadata(Metadata("tmdb:tv:8844", "Тихая орбита", null, null, "tv", year = 2023,
            animation = true, originalLanguage = "ja"), cache = false) }
        fun waitFor(matcher: SemanticsMatcher) {
            ui.waitUntil(10000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        }
        waitFor(hasTestTag("detail-tab-releases"))
        ui.onNodeWithTag("detail-tab-releases").performClick()
        fun season(n: Int) = hasTestTag("external-source-animetka") and hasText(appText(DesignR.string.watch_anime_season, n))
        waitFor(hasTestTag("release-list"))
        val list = ui.onNodeWithTag("release-list")
        list.performScrollToIndex(1)
        waitFor(season(2))
        val second = ui.onNode(season(2))
        if (tv) {
            ui.onNode(season(1)).performSemanticsAction(SemanticsActions.RequestFocus)
                .assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            ui.waitUntil(5000) { runCatching { second.assertIsFocused() }.isSuccess }
        } else {
            second.performClick().assertIsSelected()
        }
        waitFor(hasText(appQuantityText(DesignR.plurals.source_count, 4, 4)))
        second.assertIsSelected()
        ui.onNode(season(1)).assertIsNotSelected()
        shot("season-list")
        if (tv) {
            second.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        } else {
            val action = ui.onNodeWithTag("source-continue")
            action.assertTextEquals(appText(DesignR.string.watch_play_season, 2))
            ui.onNodeWithTag("source-download").assertIsNotEnabled()
            ui.onNode(hasText("1080p") and hasClickAction() and hasAnyAncestor(hasTestTag("release-filter-controls"))).performClick()
            ui.onNode(season(2)).assertDoesNotExist()
            ui.onNode(hasText(releaseFacetLabel("Все")) and hasAnyAncestor(hasTestTag("release-filter-controls"))).performClick()
            second.assertIsSelected()
            list.performScrollToNode(hasText("Тихая орбита S02 720p BDRip"))
            ui.onNodeWithText("Тихая орбита S02 720p BDRip").performClick()
            ui.onNodeWithTag("source-download").assertIsEnabled()
            list.performScrollToNode(season(2))
            second.performClick()
            shot("season-torrents")
            action.performClick()
        }
        ui.waitUntil(10000) { launches.get() != null }
        Assert.assertEquals("$base/2/2", launches.get())
        Assert.assertEquals(1, lists.get())
    }
}
