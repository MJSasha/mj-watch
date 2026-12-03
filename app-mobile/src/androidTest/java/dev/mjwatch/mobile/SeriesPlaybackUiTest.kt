@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.mobile

import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import dev.mjwatch.playback.PlaybackQueue
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SeriesPlaybackUiTest {
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true));Settings(c).destination("home")
    }}
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private fun activity():PlaybackActivity?=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull()
    private fun field(a:PlaybackActivity,name:String):Any?=PlaybackActivity::class.java.getDeclaredField(name).apply {isAccessible=true}.get(a)
    private fun awaitEpisode(id:Int):PlaybackActivity {
        var result:PlaybackActivity?=null
        compose.waitUntil(20000){instrumentation.runOnMainSync {result=activity()?.takeIf {field(it,"fileId")==id&&it.firstFrameSeen}};result!=null}
        compose.waitUntil(5000){compose.onAllNodesWithTag("player-previous-episode").fetchSemanticsNodes().isNotEmpty()}
        return result!!
    }
    private fun screenAwake(expected:Boolean) {
        compose.waitUntil(5000){var awake=false;instrumentation.runOnMainSync {awake=(field(activity()!!,"view") as android.view.View).keepScreenOn};awake==expected}
    }
    @Test fun naturalEndAdvancesWithoutMarkersAndHonorsAutoNextSetting() {
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("playback-preferences", 0)
        val previous = preferences.all["auto-next"] as? Boolean
        preferences.edit().putBoolean("auto-next", true).commit()
        val queue = (1..3).map { PlaybackEpisode("asset:///demo.mp4", "Сезон 1/Серия $it.mp4", it) }
        try {
            instrumentation.runOnMainSync {
                compose.activity.startActivity(android.content.Intent(compose.activity, PlaybackActivity::class.java)
                    .putExtra("uri", queue.first().uri).putExtra("path", queue.first().path)
                    .putExtra("fileId", 1).putExtra("episodes", PlaybackEpisode.encode(queue)).putExtra("mobile", true))
            }
            val activity = awaitEpisode(1)
            fun seekNearEnd() = instrumentation.runOnMainSync {
                val player = field(activity, "player") as Player
                player.seekTo(player.duration - 800)
            }
            seekNearEnd()
            Assert.assertSame(activity, awaitEpisode(2))
            preferences.edit().putBoolean("auto-next", false).commit()
            seekNearEnd()
            compose.waitUntil(5000) {
                var ended = false
                instrumentation.runOnMainSync {
                    ended = (field(activity, "player") as Player).playbackState == Player.STATE_ENDED
                }
                ended
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { Assert.assertEquals(2, field(activity, "fileId")) }
        } finally {
            instrumentation.runOnMainSync { activity()?.finish() }
            preferences.edit().apply {
                if (previous == null) remove("auto-next") else putBoolean("auto-next", previous)
            }.commit()
        }
    }
    @Test fun episodesSwitchInNumericOrderWithoutSamplesAndScreenStaysAwakeOnlyDuringPlayback() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000){model.state.value.config.demo}
        // Low-level shared player regression. Phone catalogue launch gates are tested separately.
        val queueFixture=listOf(PlaybackEpisode("asset:///demo.mp4","Сезон 1/Серия 01.mp4",3),PlaybackEpisode("asset:///demo.mp4","Сезон 1/Серия 02.mp4",17))
        val queue=PlaybackQueue.create(instrumentation.targetContext.cacheDir).apply {write(queueFixture)}
        instrumentation.runOnMainSync {
            compose.activity.startActivity(android.content.Intent(compose.activity,PlaybackActivity::class.java)
                .putExtra("uri",queueFixture.first().uri).putExtra("path",queueFixture.first().path)
                .putExtra("fileId",3).putExtra(PlaybackQueue.EXTRA,queue.token).putExtra("mobile",true))
        }
        var a=awaitEpisode(3)
        UiDevice.getInstance(instrumentation).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))),1000)?.click()
        val savedQueue=PlaybackQueue.open(a.cacheDir,a.intent.getStringExtra(PlaybackQueue.EXTRA))
        Assert.assertEquals(listOf(3,17),savedQueue?.read()?.map {it.fileId})
        compose.onNodeWithTag("player-previous-episode").assertIsNotEnabled()
        compose.onNodeWithTag("player-next-episode").assertIsEnabled()
        screenAwake(true)
        instrumentation.runOnMainSync {(field(a,"player") as Player).pause()}
        screenAwake(false)
        compose.onNodeWithTag("player-next-episode").performClick()
        a=awaitEpisode(17)
        screenAwake(true)
        compose.onNodeWithTag("player-next-episode").assertIsNotEnabled()
        compose.onNodeWithTag("player-previous-episode").assertIsEnabled()
        // Recreating the Activity must retain both the selected episode and the queue.
        instrumentation.runOnMainSync {a.recreate()}
        a=awaitEpisode(17)
        compose.onNodeWithTag("player-next-episode").assertIsNotEnabled()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        a=awaitEpisode(3)
        compose.onNodeWithTag("player-previous-episode").assertIsNotEnabled()
        val dir=File(instrumentation.targetContext.getExternalFilesDir(null),"issue-13").apply {mkdirs()}
        UiDevice.getInstance(instrumentation).takeScreenshot(File(dir,"series-controls.png"))
        instrumentation.runOnMainSync {a.finish()}
    }
}
