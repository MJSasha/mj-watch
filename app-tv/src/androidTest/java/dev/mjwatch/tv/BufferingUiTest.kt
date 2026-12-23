package dev.mjwatch.tv

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BufferingUiTest {
    private val server=MockWebServer()
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        server.dispatcher=object:okhttp3.mockwebserver.QueueDispatcher() {
            override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):MockResponse =
                request.accountResponse() ?: if (request.requestUrl?.encodedPath == fixtureStreamPath)
                    super.dispatch(request) else MockResponse().setResponseCode(404)
        }
        val config = server.startMjServer()
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(config);Settings(c).destination("home")
    };override fun after(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync { PlaybackActivity.stopActivePlayback() }
        server.shutdown()
    }}
    @get:Rule(order=1) val compose=createEmptyComposeRule()
    @Test fun startupSplashAndRetryRendersARealFirstFrame() {
        val i=InstrumentationRegistry.getInstrumentation();val context=i.targetContext
        server.enqueue(MockResponse().setHeadersDelay(8,TimeUnit.SECONDS).setBody("not a video"))
        context.startActivity(Intent(context,PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("uri",server.streamUrl(7)).putExtra("title","Проверка подгрузки").putExtra("mobile",false).putExtra("releaseId","buffering-fixture").putExtra("path","movie.mp4"))
        compose.waitUntil(10000){compose.onAllNodesWithTag("playback-status").fetchSemanticsNodes().isNotEmpty()}
        UiDevice.getInstance(i).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))),1000)?.click()
        Thread.sleep(500)
        val splash=compose.onNodeWithTag("playback-splash").fetchSemanticsNode().boundsInRoot
        val status=compose.onNodeWithTag("playback-status").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Status stays in the lower part of the splash",status.center.y>splash.center.y)
        for(tag in listOf("player-play","player-timeline","player-tracks"))compose.onNodeWithTag(tag).assertDoesNotExist()
        compose.onNodeWithText("Готовим видео").assertExists()
        compose.onNodeWithText("Буферизация… · Назад — отменить").assertDoesNotExist()
        val dir=File(context.getExternalFilesDir(null),"issues-6-7").apply {mkdirs()}
        UiDevice.getInstance(i).takeScreenshot(File(dir,"compact-buffering.png"))
        compose.waitUntil(20000){compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().isNotEmpty()}
        server.enqueue(MockResponse().setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(context.assets.open("demo.mp4").use {it.readBytes()})))
        compose.onNodeWithText("Повторить").performClick()
        var player:PlaybackActivity?=null
        compose.waitUntil(20000){i.runOnMainSync {player=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}};player!=null}
        compose.onNodeWithTag("playback-status").assertDoesNotExist()
        compose.onNodeWithTag("playback-splash").assertDoesNotExist()
        i.runOnMainSync {player!!.finish()}
    }
}
