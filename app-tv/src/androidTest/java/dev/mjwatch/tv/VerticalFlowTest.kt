@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.tv
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.playback.PlaybackActivity
import org.junit.*
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class VerticalFlowTest {
 @get:Rule(order=0) val reset=object: org.junit.rules.ExternalResource() { override fun before() { kotlinx.coroutines.runBlocking { dev.mjwatch.core.Settings(InstrumentationRegistry.getInstrumentation().targetContext).save(dev.mjwatch.core.Config()) } } }
 @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
 @Test fun localVideoFirstFrameWithoutHistory() {
    fun remoteClick(text:String) {
      val node=compose.onNodeWithText(text,substring=text=="Смотреть")
      node.performSemanticsAction(SemanticsActions.RequestFocus)
      node.performKeyInput {pressKey(Key.DirectionCenter)}
    }
    fun capture(label:String) {
      compose.waitForIdle();InstrumentationRegistry.getInstrumentation().waitForIdleSync()
      val context=InstrumentationRegistry.getInstrumentation().targetContext
      val dir=java.io.File(context.getExternalFilesDir(null),"screenshots").apply {mkdirs()}
      UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(java.io.File(dir,"tv-$label.png"))
    }
    compose.waitForIdle()
    compose.waitUntil(10000){compose.onAllNodesWithText("Демонстрация, импорт и экспорт").fetchSemanticsNodes().isNotEmpty()}
    remoteClick("Демонстрация, импорт и экспорт")
    compose.waitUntil(10000){compose.onAllNodesWithTag("settings-list").fetchSemanticsNodes().isNotEmpty()}
    val demoSwitch=hasText("Демонстрация с локальным видео") and isToggleable()
    compose.onNodeWithTag("settings-list").performScrollToNode(demoSwitch)
    compose.onNode(demoSwitch).performSemanticsAction(SemanticsActions.RequestFocus)
    compose.onNode(demoSwitch).performKeyInput {pressKey(Key.DirectionCenter)}
    compose.onNodeWithTag("settings-list").performScrollToNode(hasText("Сохранить и продолжить"))
    remoteClick("Сохранить и продолжить")
    compose.waitUntil(15000) {compose.onAllNodesWithTag("home-list").fetchSemanticsNodes().isNotEmpty()}
    val filmCard=hasText("Тестовый сериал S01 • 1080p") and hasClickAction()
    compose.waitUntil(5000) {compose.onAllNodes(filmCard).fetchSemanticsNodes().size==1}
    val homeFilm=compose.onNode(filmCard)
    homeFilm.performSemanticsAction(SemanticsActions.RequestFocus)
    homeFilm.assertIsFocused()
    compose.onNodeWithText("Для вас").assertIsDisplayed()
    capture("home")
    homeFilm.performKeyInput {pressKey(Key.DirectionCenter)}
    val watch = compose.onNodeWithTag("detail-watch").assertIsDisplayed().assertIsFocused()
    watch.assertTextEquals("Смотреть первую серию")
    capture("detail")
    watch.performKeyInput { pressKey(Key.DirectionCenter) }
    val instrumentation=InstrumentationRegistry.getInstrumentation()
    compose.waitUntil("Media3 first-frame callback", 20000) {
      var seen = false
      instrumentation.runOnMainSync {
        seen = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
          .filterIsInstance<PlaybackActivity>().any { it.firstFrameSeen }
      }
      seen
    }
    instrumentation.runOnMainSync {
      val player = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<PlaybackActivity>().single()
      Assert.assertEquals(3, player.intent.getIntExtra("fileId", -1))
    }
    UiDevice.getInstance(instrumentation).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))),1500)?.click()
    capture("player")
    Thread.sleep(6000)
    UiDevice.getInstance(instrumentation).pressBack()
    compose.waitForIdle()
    compose.runOnIdle {val model=androidx.lifecycle.ViewModelProvider(compose.activity)[dev.mjwatch.designsystem.WatchModel::class.java];Assert.assertTrue("Direct does not expose saved positions",model.progress.value.isEmpty());Assert.assertTrue(model.library.value.all {it.openedAt==0L})}
    compose.onNodeWithTag("detail-resume").assertDoesNotExist()
    capture("direct-no-history")

 }
}
