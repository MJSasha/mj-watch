package dev.mjwatch.mobile

import android.app.AlertDialog
import android.content.Intent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import kotlinx.coroutines.runBlocking
import org.junit.*
import java.io.File

class MobilePlayerDesignTest {
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {
        override fun before()=runBlocking {
            val context=InstrumentationRegistry.getInstrumentation().targetContext
            context.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
            Settings(context).handleLegacyHistory();Settings(context).save(Config(demo=true));Settings(context).destination("home")
        }
    }
    @get:Rule(order=1) val ui=createEmptyComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private var activity:PlaybackActivity?=null
    @After fun closePlayer() {instrumentation.runOnMainSync {PlaybackActivity.stopActivePlayback()}}

    @Test fun nativePhoneChromeKeepsTouchActionsAndPlaybackWithoutActionLabels() {
        val context = instrumentation.targetContext
        val artwork = "android.resource://${context.packageName}/${dev.mjwatch.designsystem.R.drawable.demo_orbit}"
        val queue = listOf(
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E01.mp4", 1, title = "Первый свет", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E02.mp4", 2, title = "За проливом", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S02E01.mp4", 3),
        )
        instrumentation.targetContext.startActivity(Intent(instrumentation.targetContext,PlaybackActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mobile",true).putExtra("uri",queue[0].uri)
            .putExtra("title","Тихая орбита · Проверка мобильного плеера").putExtra("path",queue[0].path)
            .putExtra("fileId",1).putExtra("episodes",PlaybackEpisode.encode(queue)))
        ui.waitUntil(20000) {instrumentation.runOnMainSync {
            activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}
        };activity!=null}
        lateinit var player:Player
        instrumentation.runOnMainSync {
            player=PlaybackActivity::class.java.getDeclaredField("player").apply {isAccessible=true}.get(activity) as Player
            player.pause();player.seekTo(2000)
        }
        ui.waitUntil(5000) {ui.onAllNodesWithContentDescription("Воспроизвести").fetchSemanticsNodes().isNotEmpty()}
        val folder=File(instrumentation.targetContext.getExternalFilesDir(null),"mobile-player-design/"+
            InstrumentationRegistry.getArguments().getString("evidenceDir","phone")).apply {mkdirs()}
        val device=UiDevice.getInstance(instrumentation)
        val fullscreenHint = androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))
        device.wait(androidx.test.uiautomator.Until.findObject(fullscreenHint), 5_000)?.let {
            it.click()
            Assert.assertTrue(device.wait(androidx.test.uiautomator.Until.gone(fullscreenHint), 5_000))
        }
        fun capture(name:String) {
            ui.waitForIdle()
            if (name == "episode-panel" || name == "video-menu") device.waitForIdle()
            Assert.assertTrue(device.takeScreenshot(File(folder,"$name.png")))
        }
        capture("initial")
        ui.onNodeWithText("Сезон 1 · Серия 1").assertIsDisplayed()
        val timeline=ui.onNodeWithTag("player-timeline")
        val timelineBounds=timeline.fetchSemanticsNode().boundsInRoot
        fun text(label: String) = checkNotNull(device.wait(
            androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(label)), 5_000)
        ) { "Missing visible panel text: $label" }
        fun closePanel(label: String = "Закрыть") {
            device.waitForIdle()
            checkNotNull(device.wait(
                androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.desc(label)), 5_000)
            ) { "Missing panel close button" }.click()
        }
        val panelField=PlaybackActivity::class.java.getDeclaredField("panel").apply {isAccessible=true}
        fun currentDialog()=panelField.get(activity) as? AlertDialog
        val gridId = android.R.id.list
        ui.onNodeWithTag("player-episodes").performClick()
        text("Сезон 2")
        ui.waitUntil(5000) { ui.runOnUiThread {
            val grid = currentDialog()?.findViewById<android.widget.GridView>(gridId)
            grid?.count == 2 && grid.getChildAt(0)?.contentDescription?.contains("Сейчас") == true
        } }
        fun hasThumbnail(view: View): Boolean = when (view) {
            is android.widget.ImageView -> view.drawable != null && view.width > 0 && view.height > 0
            is android.view.ViewGroup -> (0 until view.childCount).any { hasThumbnail(view.getChildAt(it)) }
            else -> false
        }
        ui.waitUntil(5000) { ui.runOnUiThread {
            val grid = currentDialog()?.findViewById<android.widget.GridView>(gridId)
            grid?.childCount == 2 && (0 until 2).all { hasThumbnail(grid.getChildAt(it)) }
        } }
        android.os.SystemClock.sleep(300)
        capture("episode-panel")
        repeat(2) {
            text("Сезон 2").click()
            ui.waitUntil(5000) { ui.runOnUiThread {
                val grid = currentDialog()?.findViewById<android.widget.GridView>(gridId)
                val tab = currentDialog()?.window?.decorView?.let { decor ->
                    val views = ArrayList<View>()
                    decor.findViewsWithText(views, "Сезон 2", View.FIND_VIEWS_WITH_TEXT)
                    views.firstOrNull { it is android.widget.TextView && it.text == "Сезон 2" }
                }
                val values = ArrayList<View>()
                grid?.getChildAt(0)?.findViewsWithText(values, "Demo.S02E01.mp4", View.FIND_VIEWS_WITH_TEXT)
                tab?.isSelected == true && grid?.count == 1 &&
                    values.any { it is android.widget.TextView && it.text == "Demo.S02E01.mp4" }
            } }
            instrumentation.runOnMainSync { Assert.assertEquals(1, activity?.intent?.getIntExtra("fileId", 0)) }
            text("Сезон 1").click()
            ui.waitUntil(5000) { ui.runOnUiThread {
                val grid = currentDialog()?.findViewById<android.widget.GridView>(gridId)
                grid?.getChildAt(0)?.contentDescription?.contains("Сейчас") == true
            } }
        }
        closePanel()
        ui.waitUntil(5000) {runCatching {timeline.fetchSemanticsNode().boundsInRoot==timelineBounds}.getOrDefault(false)}
        for(label in listOf("Назад","Предыдущая серия","Назад на 10 секунд","Воспроизвести","Вперёд на 10 секунд","Следующая серия","Субтитры","Звук","Параметры видео","Картинка в картинке")) {
            try {ui.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)}
            catch(error:AssertionError) {throw AssertionError("Target: $label",error)}
            if (label !in listOf("Субтитры", "Звук")) {
                ui.onAllNodesWithText(label,useUnmergedTree=true).assertCountEquals(0)
            }
        }
        ui.onNodeWithContentDescription("Параметры видео").performSemanticsAction(SemanticsActions.OnClick)
        fun assertPanelHeight() {
            ui.waitUntil("Dialog content has been laid out",5000) {ui.runOnUiThread {
                currentDialog()?.findViewById<View>(android.R.id.content)?.let {
                    it.isLaidOut && !it.isLayoutRequested && it.height>0
                } == true
            }}
            ui.runOnUiThread {
                val player = requireNotNull(activity).findViewById<View>(android.R.id.content)
                val panel = requireNotNull(currentDialog()?.findViewById<View>(android.R.id.content))
                val playerLocation = IntArray(2).also(player::getLocationOnScreen)
                val panelLocation = IntArray(2).also(panel::getLocationOnScreen)
                Assert.assertEquals("Panel top", playerLocation[1], panelLocation[1])
                Assert.assertEquals("Panel height", player.height, panel.height)
            }
        }
        ui.waitUntil(5000) {ui.runOnUiThread {
            val dialog=currentDialog()
            val speedLabels=ArrayList<View>()
            dialog?.listView?.findViewsWithText(speedLabels,"Скорость",View.FIND_VIEWS_WITH_TEXT)
            dialog?.isShowing==true&&speedLabels.any {it.isShown}
        }}
        assertPanelHeight()
        capture("video-menu")
        text("Скорость").click()
        text("1×")
        assertPanelHeight()
        closePanel("Назад")
        text("Масштаб")
        closePanel()
        ui.waitUntil(5000) {ui.runOnUiThread {currentDialog()?.isShowing!=true}}
        Assert.assertEquals(timelineBounds,timeline.fetchSemanticsNode().boundsInRoot)
        ui.onNodeWithContentDescription("Параметры видео").performSemanticsAction(SemanticsActions.OnClick)
        text("Скорость").click()
        text("1×")
        assertPanelHeight()
        val outside = ui.runOnUiThread {
            val sheet = requireNotNull(currentDialog()?.findViewById<View>(dev.mjwatch.playback.R.id.playback_menu_sheet))
            val location = IntArray(2).also(sheet::getLocationOnScreen)
            Assert.assertTrue(location[0] > 0)
            (location[0] / 2) to (location[1] + sheet.height / 2)
        }
        Assert.assertTrue(device.click(outside.first, outside.second))
        ui.waitUntil(5000) {ui.runOnUiThread {currentDialog() == null}}
        instrumentation.runOnMainSync {Assert.assertFalse(player.playWhenReady)}
        // Start visual evidence in touch mode even if the previous test used a TV remote.
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {ui.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {runCatching {ui.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed();true}.getOrDefault(false)}
        capture("paused")
        ui.onNodeWithTag("player-gestures").performTouchInput {doubleClick(androidx.compose.ui.geometry.Offset(width*.2f,height*.45f))}
        ui.onNodeWithTag("seek-back-feedback").assertIsDisplayed()
        capture("seek-back")
        ui.onNodeWithContentDescription("Воспроизвести").performClick()
        ui.waitUntil(5000) {ui.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodesWithText("Пауза",useUnmergedTree=true).assertCountEquals(0)
        capture("playing")
        ui.onNodeWithContentDescription("Пауза").performClick()
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {ui.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        capture("hidden")
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {runCatching {ui.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed();true}.getOrDefault(false)}
    }
}
