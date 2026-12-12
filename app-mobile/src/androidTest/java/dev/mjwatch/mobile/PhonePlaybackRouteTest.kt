package dev.mjwatch.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.*

/** Simulated receiver availability; real catalogue, file selection and local Media3 player. */
class PhonePlaybackRouteTest {
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {
        override fun before()=runBlocking {
            val c=InstrumentationRegistry.getInstrumentation().targetContext
            c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
            c.getSharedPreferences("playback-preferences",0).edit().clear().commit()
            Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true));Settings(c).destination("home")
        }
    }
    @get:Rule(order=1) val ui=createAndroidComposeRule<MainActivity>()
    @Suppress("UNCHECKED_CAST")
    private val remote get()=RemotePlaybackService::class.java.getDeclaredField("mutable").apply {isAccessible=true}.get(null) as MutableStateFlow<RemotePlaybackState>
    @After fun clearRemote(){remote.value=RemotePlaybackState()}
    private fun selectRelease(connected:Boolean) {
        lateinit var model:WatchModel
        ui.runOnIdle {model=ViewModelProvider(ui.activity)[WatchModel::class.java]}
        ui.waitUntil(10000) {model.state.value.config.demo}
        ui.runOnIdle {
            remote.value=RemotePlaybackState(target=RemoteTarget("test-tv","Тестовый ТВ","instance",RemoteVideo()),connected=connected,profileKey=model.state.value.config.profileKey,observedAt=System.nanoTime())
            model.open(DemoReleases.items.first());model.page("releases")
        }
        ui.waitUntil(5000) {ui.onAllNodesWithTag("source-continue").fetchSemanticsNodes().isNotEmpty()}
    }
    private fun chooseFirstDemoEpisode() {
        ui.waitUntil("The demo episodes have been indexed",10000) {
            ui.onAllNodesWithText("Выберите серию").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-3"))
        ui.onNodeWithTag("file-3").performClick()
        ui.onNodeWithTag("file-continue").performClick()
    }
    @Test fun watchPlaysOnPhoneEvenWithConnectedTelevision() {
        selectRelease(true)
        val watch = ui.onNodeWithTag("source-continue").assertIsDisplayed().getUnclippedBoundsInRoot()
        val tv = ui.onNodeWithTag("source-continue-tv")
            .assertContentDescriptionEquals("Смотреть на ТВ · Тестовый ТВ").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        val download = ui.onNodeWithTag("source-download").assertContentDescriptionEquals("Скачать")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        Assert.assertTrue(watch.right - watch.left > tv.right - tv.left)
        Assert.assertTrue(watch.right - watch.left > download.right - download.left)
        Assert.assertTrue(watch.right < tv.left && tv.right < download.left)
        Assert.assertEquals((watch.top + watch.bottom).value, (tv.top + tv.bottom).value, 1f)
        Assert.assertEquals((tv.top + tv.bottom).value, (download.top + download.bottom).value, 1f)
        val i=InstrumentationRegistry.getInstrumentation()
        if (InstrumentationRegistry.getArguments().getString("captureReleaseActions") == "true") {
            Assert.assertTrue(androidx.test.uiautomator.UiDevice.getInstance(i).takeScreenshot(
                java.io.File(i.targetContext.getExternalFilesDir(null), "release-actions-row.png"),
            ))
        }
        ui.onNodeWithTag("source-continue").assertIsDisplayed().performClick()
        chooseFirstDemoEpisode()
        var player:PlaybackActivity?=null
        ui.waitUntil(15000) {
            i.runOnMainSync {player=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}}
            player!=null
        }
        i.runOnMainSync {Assert.assertTrue(player!!.intent.getBooleanExtra("mobile",false));player!!.finish()}
    }
    @Test fun watchOnConnectedTelevisionIsAnIndependentAction() {
        selectRelease(true)
        ui.onNodeWithTag("source-continue").assertIsDisplayed()
        ui.onNodeWithTag("source-continue-tv").assertIsDisplayed().performClick()
        lateinit var model:WatchModel
        ui.runOnIdle {model=ViewModelProvider(ui.activity)[WatchModel::class.java]}
        ui.waitUntil(10000) {model.state.value.page=="files"}
        Assert.assertTrue(model.state.value.remotePlayback)
        chooseFirstDemoEpisode()
        ui.waitUntil(5000) {model.state.value.page=="detail"}
        Assert.assertFalse("TV launch must not fall back to a phone player",PlaybackActivity.hasActivePlayback())
    }
}
