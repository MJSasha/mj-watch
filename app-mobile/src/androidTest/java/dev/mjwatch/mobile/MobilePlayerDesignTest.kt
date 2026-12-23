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
            context.getSharedPreferences("playback-preferences",0).edit().clear().commit()
            Settings(context).handleLegacyHistory();Settings(context).save(Config(demo=true));Settings(context).destination("home")
        }
    }
    @get:Rule(order=1) val ui=createEmptyComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private var activity:PlaybackActivity?=null
    @After fun closePlayer() {instrumentation.runOnMainSync {PlaybackActivity.stopActivePlayback()}}

    private fun launch(queue: List<PlaybackEpisode>): Player {
        instrumentation.targetContext.startActivity(Intent(instrumentation.targetContext,PlaybackActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mobile",true).putExtra("uri",queue[0].uri)
            .putExtra("title","Тихая орбита").putExtra("path",queue[0].path)
            .putExtra("fileId",1).putExtra("episodes",PlaybackEpisode.encode(queue)))
        ui.waitUntil(20000) {instrumentation.runOnMainSync {
            activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}
        };activity!=null}
        lateinit var player:Player
        instrumentation.runOnMainSync {
            player=PlaybackActivity::class.java.getDeclaredField("player").apply {isAccessible=true}.get(activity) as Player
        }
        return player
    }

    @Test fun skipWithCountdownAboveTransport() = checkSkip(timed = true)

    @Test fun manualSkipWhileControlsAreHidden() = checkSkip(timed = false)

    private fun checkSkip(timed: Boolean) {
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("playback-preferences", 0)
        prefs.edit().putString("auto-skip-start", if (timed) "AT_MARKER" else "OFF")
            .putInt("auto-skip-seconds", 15).commit()
        val player = launch(listOf(
            PlaybackEpisode("asset:///demo.mp4", "Clip.S01E01.mp4", 1, openingStartMs = 0L, openingEndMs = 8_000L),
            PlaybackEpisode("asset:///demo.mp4", "Clip.S01E02.mp4", 2),
        ))
        fun tick() = ui.mainClock.advanceTimeBy(220)
        fun prompt() = ui.onNodeWithTag("player-skip")
        fun cancel() = ui.onNodeWithTag("player-skip-cancel")
        fun awaitPrompt() = ui.waitUntil(5000) {
            tick()
            ui.onAllNodesWithTag("player-skip").fetchSemanticsNodes().isNotEmpty()
        }
        fun capture(name: String) {
            ui.waitForIdle()
            android.os.SystemClock.sleep(160)
            val folder = File(context.getExternalFilesDir(null), "mobile-player-design/phone").apply { mkdirs() }
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(folder, "$name.png").outputStream().use {
                Assert.assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
        }
        instrumentation.runOnMainSync { player.pause(); player.seekTo(1000) }
        awaitPrompt()
        if (timed) {
            prompt().assertWidthIsAtLeast(76.dp).assert(hasText("15 с"))
            capture("skip-double")
            prefs.edit().putInt("auto-skip-seconds", 5).commit()
        } else {
            ui.onNodeWithTag("player-gestures").performTouchInput { click(center) }
            ui.waitUntil(5000) { ui.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty() }
            ui.onAllNodesWithText("15 с").assertCountEquals(0)
        }
        // Exercise both targets at a fixed position. A slow screenshot must not exhaust the clip.
        val beforeCancel = ui.runOnIdle { player.currentPosition }
        Assert.assertTrue("Expected to be inside the intro at $beforeCancel", beforeCancel in 0L until 8_000L)
        cancel().performTouchInput { click(center) }
        tick()
        prompt().assertDoesNotExist()
        instrumentation.runOnMainSync {
            Assert.assertEquals(beforeCancel, player.currentPosition)
            player.seekTo(9_000)
        }
        tick()
        instrumentation.runOnMainSync { player.seekTo(1000) }
        awaitPrompt()
        prompt().performTouchInput { click(center) }
        instrumentation.runOnMainSync { Assert.assertEquals(8_000L, player.currentPosition) }
        tick()
        prompt().assertDoesNotExist()

        if (timed) {
            instrumentation.runOnMainSync { player.seekTo(0); player.play() }
            ui.waitUntil(6500) {
                android.os.SystemClock.sleep(180)
                tick()
                ui.onAllNodesWithText("3 с").fetchSemanticsNodes().isNotEmpty()
            }
        } else {
            instrumentation.runOnMainSync { player.seekTo(1000) }
            awaitPrompt()
        }
        val view = ui.onNodeWithTag("player-gestures").getUnclippedBoundsInRoot()
        val action = prompt().assertIsDisplayed().assertContentDescriptionEquals(SegmentKind.INTRO.action)
            .getUnclippedBoundsInRoot()
        val close = cancel().assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
        fun distance(expected: Int, actual: androidx.compose.ui.unit.Dp) =
            Assert.assertEquals(expected.toFloat(), actual.value, 0.6f)
        distance(if (timed) 76 else 48, action.right - action.left)
        distance(48, action.bottom - action.top)
        distance(48, close.right - close.left)
        distance(48, close.bottom - close.top)
        distance(6, close.left - action.right)
        distance(20, view.right - close.right)
        if (timed) {
            Assert.assertTrue(action.bottom <= ui.onNodeWithTag("player-timeline").getUnclippedBoundsInRoot().top)
        } else distance(16, view.bottom - close.bottom)
        capture(if (timed) "skip-timed" else "skip-manual")
    }

    @Test fun nativePhoneChromeKeepsTouchActionsAndPlaybackWithoutActionLabels() {
        val context = instrumentation.targetContext
        val artwork = "android.resource://${context.packageName}/${dev.mjwatch.designsystem.R.drawable.demo_orbit}"
        val queue = listOf(
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E01.mp4", 1, title = "Первый свет", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E02.mp4", 2, title = "За проливом", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S02E01.mp4", 3),
        )
        val player = launch(queue)
        instrumentation.runOnMainSync {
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
            android.os.SystemClock.sleep(180)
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
            ui.onAllNodesWithText(label,useUnmergedTree=true).assertCountEquals(0)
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
        fun panel(name: String, expected: String) {
            ui.waitForIdle()
            text(expected)
            android.os.SystemClock.sleep(250)
            capture(name)
        }
        fun nested(label: String, name: String, expected: String) {
            text(label).click()
            panel(name, expected)
            closePanel("Назад")
            text(label)
        }
        val prefs = context.getSharedPreferences("playback-preferences", 0)
        val videoDialog = ui.runOnUiThread { currentDialog() }
        text("Автопереход").click()
        ui.waitUntil(5000) { !prefs.getBoolean("auto-next", true) }
        Assert.assertSame(videoDialog, ui.runOnUiThread { currentDialog() })
        capture("auto-off")
        text("Автопереход").click()
        ui.waitUntil(5000) { prefs.getBoolean("auto-next", false) }
        nested("Масштаб", "scale", "Растянуть")
        nested("Буфер", "buffer", "16 МиБ")
        text("Пропуск фрагментов").click()
        panel("skip", "Опенинг")
        nested("Начало автопропуска", "start", "Отключить")
        nested("Время отсчёта", "countdown", "15 с")
        closePanel("Назад")
        text("Скорость").click()
        panel("speed", "0.5×")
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
        ui.onNodeWithTag("player-audio").performClick()
        panel("audio", "Звук")
        closePanel()
        ui.waitUntil(5000) { ui.runOnUiThread { currentDialog() == null } }
        ui.onNodeWithTag("player-tracks").performClick()
        panel("subtitles", "Оформление")
        text("Оформление").click()
        panel("appearance", "Стиль")
        nested("Стиль", "style", "Выразительные")
        nested("Размер", "size", "Маленький")
        nested("Положение", "position", "Выше")
        closePanel("Назад")
        text("Оформление")
        closePanel()
        ui.waitUntil(5000) { ui.runOnUiThread { currentDialog() == null } }
        // Start visual evidence in touch mode even if the previous test used a TV remote.
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {ui.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {runCatching {ui.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed();true}.getOrDefault(false)}
        capture("paused")
        ui.onNodeWithTag("player-gestures").performTouchInput {doubleClick(androidx.compose.ui.geometry.Offset(width*.2f,height*.45f))}
        ui.onNodeWithTag("seek-back-feedback").assertIsDisplayed()
        capture("seek-back")
        instrumentation.runOnMainSync { player.seekTo(2000) }
        ui.mainClock.advanceTimeBy(1000)
        ui.waitUntil(5000) { ui.runOnUiThread { player.playbackState == Player.STATE_READY } }
        ui.onNodeWithTag("player-play").performSemanticsAction(SemanticsActions.OnClick)
        instrumentation.runOnMainSync { Assert.assertTrue(player.playWhenReady) }
        ui.mainClock.advanceTimeBy(300)
        ui.waitUntil(5000) {ui.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodesWithText("Пауза",useUnmergedTree=true).assertCountEquals(0)
        capture("playing")
        ui.onNodeWithTag("player-play").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {ui.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        capture("hidden")
        ui.onNodeWithTag("player-gestures").performTouchInput {click(center)}
        ui.waitUntil(5000) {runCatching {ui.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed();true}.getOrDefault(false)}
    }
}
