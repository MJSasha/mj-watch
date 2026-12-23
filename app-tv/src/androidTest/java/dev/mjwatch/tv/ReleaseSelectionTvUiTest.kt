@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.*
import java.io.File

class ReleaseSelectionTvUiTest {
    @get:Rule(order=0)val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        c.getSharedPreferences("playback-preferences",0).edit().clear().commit()
        Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true,theme="dark"));Settings(c).destination("home")
    }}
    @get:Rule(order=1)val ui=createAndroidComposeRule<MainActivity>()
    // UiDevice key injection can return before the dialog receives window focus.
    private fun SemanticsNodeInteraction.awaitFocus(): SemanticsNodeInteraction {
        ui.waitUntil(5_000) { runCatching { assertIsFocused() }.isSuccess }
        return assertIsFocused()
    }
    private fun SemanticsNodeInteraction.remoteClick():SemanticsNodeInteraction {
        performSemanticsAction(SemanticsActions.RequestFocus)
        awaitFocus()
        performKeyInput{pressKey(Key.DirectionCenter)}
        return this
    }
    private fun shot(name:String){
        if(InstrumentationRegistry.getArguments().getString("releaseReview")==null)return
        ui.waitForIdle();Thread.sleep(350)
        val i=InstrumentationRegistry.getInstrumentation();val dir=File(i.targetContext.getExternalFilesDir(null),"release-review").apply{mkdirs()}
        Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"tv-$name.png")))
    }
    @Test fun remoteFiltersResetAndSeriesSelectionRemainReachable(){
        lateinit var model:WatchModel
        ui.runOnIdle{model=ViewModelProvider(ui.activity)[WatchModel::class.java];model.search("тест")}
        ui.waitUntil(10000){!model.state.value.busy&&model.state.value.results.size==2}
        ui.runOnIdle{model.page("releases")}
        ui.onNodeWithText(DemoReleases.items.first().title).awaitFocus()
        val remote=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val filters=ui.onNodeWithText("Фильтры")
        filters.performSemanticsAction(SemanticsActions.RequestFocus)
        filters.awaitFocus()
        remote.pressDPadCenter()
        ui.waitUntil(5000) {ui.onAllNodesWithTag("release-filters-ready").fetchSemanticsNodes().isNotEmpty()}
        val filterContent=hasAnyAncestor(hasTestTag("release-filters"))
        ui.onNode(hasText("Все") and filterContent).awaitFocus()
        remote.pressDPadRight()
        ui.onNode(hasText("1080p") and filterContent).awaitFocus()
        remote.pressDPadRight()
        val quality=ui.onNode(hasText("720p") and filterContent).awaitFocus()
        remote.pressDPadCenter()
        quality.awaitFocus().assertIsSelected()
        remote.pressBack()
        ui.waitUntil(5000) {ui.activity.hasWindowFocus()}
        ui.onNodeWithText("Фильтры · 1").awaitFocus()
        remote.pressDPadCenter()
        ui.waitUntil(5000) {ui.onAllNodesWithTag("release-filters-ready").fetchSemanticsNodes().isNotEmpty()}
        quality.awaitFocus()
        remote.pressDPadLeft()
        ui.onNode(hasText("1080p") and filterContent).awaitFocus()
        remote.pressDPadLeft()
        ui.onNode(hasText("Все") and filterContent).awaitFocus()
        remote.pressDPadCenter()
        shot("filters")
        ui.onNodeWithTag("release-filters").performScrollToNode(hasText("Есть сиды"))
        ui.onNode(hasText("Есть сиды") and hasAnyAncestor(hasTestTag("release-filters"))).remoteClick()
        ui.waitUntil(5000) {ui.onAllNodesWithText("Показать результаты (1)").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("Показать результаты (1)").remoteClick()
        ui.waitUntil(5000) {
            ui.activity.hasWindowFocus() && ui.onAllNodesWithTag("release-filters").fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithText("Фильтры · 1").awaitFocus()
        ui.onNodeWithText(DemoReleases.items.first().title).assertIsDisplayed()
        ui.onNodeWithText(DemoReleases.items.last().title).assertDoesNotExist()
        ui.onNodeWithText("Сбросить всё").remoteClick()
        ui.waitUntil(5000) {ui.onAllNodesWithText(DemoReleases.items.first().title).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(DemoReleases.items.first().title).assertIsDisplayed()
        ui.runOnIdle{model.playRelease(DemoReleases.items.first(),null)}
        ui.waitUntil(10000){ui.onAllNodesWithTag("file-3").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("file-3").remoteClick().assertIsSelected();shot("episodes")
        ui.onNodeWithTag("file-continue").assertIsDisplayed()
        ui.onNodeWithText("Другие файлы").remoteClick()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-17"))
        ui.onNodeWithTag("file-17").remoteClick().assertIsSelected()
        shot("episode-selected")
        remote.executeShellCommand("input keyevent --longpress 23")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Файл серии").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Файл серии").assertIsDisplayed()
        remote.pressBack()
        ui.onNodeWithTag("file-17").assertIsSelected()
    }

    @Test fun remoteMovesVerticallyBetweenCardsAndRightToSpeedometer() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl?.queryParameter("t") == "caps") return MockResponse().setBody("<caps/>")
                    if (request.path == "/torrents") return MockResponse().setResponseCode(404)
                    val items = (1..3).joinToString("") { n ->
                        val hash = n.toString().repeat(40)
                        "<item><title>Sintel 1080p $n</title><link>magnet:?xt=urn:btih:$hash</link></item>"
                    }
                    return MockResponse().setBody("<rss><channel>$items</channel></rss>")
                }
            }
            val url = server.url("/").toString().trimEnd('/')
            runBlocking {
                Settings(ui.activity).save(Config(jackett = url, torrServer = url, indexers = "2", localHttp = true, theme = "dark"))
            }
            val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
            ui.waitUntil(10_000) { model.state.value.config.jackett == url }
            ui.runOnIdle { model.search("Sintel") }
            ui.waitUntil(10_000) { !model.state.value.busy && model.state.value.results.size == 3 }
            val releases = model.state.value.results
            ui.runOnIdle { model.page("releases") }
            val first = ui.onNodeWithTag("release-card-${releases[0].id}")
            val second = ui.onNodeWithTag("release-card-${releases[1].id}")
            val speed = ui.onNodeWithTag("release-speed-${releases[0].id}")
            ui.waitUntil(5_000) { ui.onAllNodes(isFocused() and hasTestTag("release-card-${releases[0].id}")).fetchSemanticsNodes().isNotEmpty() }
            val remote = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            remote.pressDPadDown()
            second.assertIsFocused()
            remote.pressDPadUp()
            first.assertIsFocused()
            remote.pressDPadRight()
            speed.assertIsFocused()
            val cardBounds = first.getUnclippedBoundsInRoot()
            val speedBounds = speed.getUnclippedBoundsInRoot()
            Assert.assertTrue(speedBounds.left > (cardBounds.left + cardBounds.right) / 2)
            Assert.assertTrue(speedBounds.right <= cardBounds.right)
            shot("speed-focus")
            remote.pressDPadLeft()
            first.assertIsFocused()
            remote.pressDPadRight()
            remote.pressDPadCenter()
            ui.waitUntil(5_000) { ui.onAllNodesWithContentDescription("Не удалось измерить скорость. Повторить").fetchSemanticsNodes().isNotEmpty() }
            speed.assertIsFocused()
            remote.pressDPadDown()
            second.assertIsFocused()
        }
    }
}
