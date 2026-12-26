package dev.mjwatch.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

/** A visible setting must be fully reachable above the bottom navigation. */
internal fun ComposeTestRule.scrollToSettingsRow(matcher: SemanticsMatcher): SemanticsNodeInteraction {
    val list = onNodeWithTag("settings-list")
    list.performScrollToNode(matcher)
    val row = onNode(matcher)
    if (onAllNodesWithTag("bottom-navigation").fetchSemanticsNodes().isNotEmpty()) {
        val navigation = onNodeWithTag("bottom-navigation")
        val overlap = row.getUnclippedBoundsInRoot().bottom + 8.dp - navigation.getUnclippedBoundsInRoot().top
        if (overlap > 0.dp) {
            val pixels = with(density) { overlap.toPx() }
            list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, pixels) }
        }
        waitUntil("Settings row clears the floating navigation", 5000) {
            row.getUnclippedBoundsInRoot().bottom <= navigation.getUnclippedBoundsInRoot().top
        }
    }
    return row.assertIsDisplayed()
}

@RunWith(AndroidJUnit4::class)
class SettingsUiTest {
 @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
    val c=InstrumentationRegistry.getInstrumentation().targetContext
    c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).remove("manifest").commit()
    Settings(c).save(Config(demo=true,theme="dark"));Settings(c).destination("settings")
 }}
 @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
 private fun screenshot(name:String) {
    compose.waitForIdle();Thread.sleep(350);compose.mainClock.advanceTimeBy(500);compose.waitForIdle();val i=InstrumentationRegistry.getInstrumentation();i.waitForIdleSync()
    val dir=File(i.targetContext.getExternalFilesDir(null),"settings-fixes").apply {mkdirs()}
    Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"$name.png")))
 }
 private fun openSettingsRow(label:String) {
    compose.scrollToSettingsRow(hasText(label)).performTouchInput { click() }
 }
 @Test fun demoSearchPreferencesHaveNoProviderEditors() {
    lateinit var model:WatchModel
    compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    screenshot("settings")
    compose.onNodeWithText("Поиск раздач").performClick()
    compose.onNodeWithText("Сбалансированный").assertIsSelected()
    compose.onNodeWithText("Применить").assertDoesNotExist()
    screenshot("release-search-modes")
    compose.onNodeWithText("Точный").performClick()
    compose.onNodeWithText("Применить").assertExists()
    compose.onNodeWithText("Сбалансированный").performClick()
    compose.onNodeWithText("Применить").assertDoesNotExist()
    compose.onNodeWithText("Без обработки").performClick()
    compose.onNodeWithText("Без обработки").assertIsSelected()
    compose.onNodeWithText("Адрес Prowlarr").assertDoesNotExist()
    compose.onNodeWithText("Адрес TorrServer").assertDoesNotExist()
    compose.onNodeWithTag("settings-list").performScrollToNode(hasText("Применить"))
    compose.onNodeWithText("Применить").performClick()
    compose.waitUntil(10000) {model.state.value.page=="settings"&&model.state.value.config.releaseSearchMode==ReleaseSearchMode.Raw}
    compose.onNodeWithText("TorrServer").assertDoesNotExist()
    compose.onNodeWithText("Поиск раздач").performClick()
    compose.onNodeWithText("Без обработки").assertIsSelected()
    compose.onNodeWithText("Сбалансированный").performClick()
    compose.onNodeWithContentDescription("Назад").performClick()
    compose.onNodeWithText("Применить изменения?").assertExists()
    compose.onNodeWithText("Выйти без изменений").performClick()
    compose.waitUntil(5000) {model.state.value.page=="settings"}
    Assert.assertEquals(ReleaseSearchMode.Raw, model.state.value.config.releaseSearchMode)
    compose.onNodeWithText("Каталог TMDB").assertDoesNotExist()
    openSettingsRow("Субтитры")
    compose.onNode(hasText("Выкл.") and isSelectable()).performClick()
    val prefs=InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("playback-preferences",0)
    Assert.assertTrue(prefs.getBoolean("subtitles-off",false))
    compose.onNodeWithText("Оценка фильма").assertDoesNotExist()
    compose.onNodeWithText("Общие").assertDoesNotExist()
    screenshot("playback-settings")
    openSettingsRow("Обновления")
    compose.onNodeWithText("Установленная версия").assertIsDisplayed()
    compose.onNodeWithText("Проверить обновления").assertIsDisplayed()
    compose.onNodeWithText("Обновить").assertDoesNotExist()
    screenshot("updates")
 }
 @Test fun managedSearchConfigurationBelongsToServerOwner(){
    lateinit var model:WatchModel
    compose.runOnIdle{model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    runBlocking {Settings(context).save(Config(managedUrl="https://127.0.0.1:1",
        serverId="source-tabs",userId="owner",theme="dark"))}
    compose.waitUntil(10000){model.state.value.config.historyEnabled}
    compose.runOnIdle{model.page("settings-search")}
    val list=compose.onNodeWithTag("settings-list")
    val managedHint="Проверка покажет, доступны ли источники"
    list.performScrollToNode(hasText(managedHint,substring=true))
    compose.onNodeWithText(managedHint,substring=true).assertExists()
    compose.onNodeWithText("Проверить источники").assertExists()
    compose.onNodeWithText("Внешний источник").assertDoesNotExist()
    compose.onNodeWithText("Адрес Prowlarr").assertDoesNotExist()

 }
 @Test fun prowlarrHeadingStaysInPlaceDuringRefresh(){
    lateinit var model:WatchModel
    compose.runOnIdle{model=ViewModelProvider(compose.activity)[WatchModel::class.java];model.page("server-prowlarr")}
    val heading=compose.onNodeWithText("Prowlarr")
    val before=heading.fetchSemanticsNode().boundsInRoot
    val finish=CompletableDeferred<Unit>()
    try {
        compose.runOnIdle{model.managed.run{finish.await()}}
        compose.waitUntil(5000){model.managed.state.value.busy}
        Assert.assertEquals(before,heading.fetchSemanticsNode().boundsInRoot)
        finish.complete(Unit)
        compose.waitUntil(5000){!model.managed.state.value.busy}
        Assert.assertEquals(before,heading.fetchSemanticsNode().boundsInRoot)
    } finally {
        finish.complete(Unit)
    }
 }
 @Test fun longRawTitleNeverOverlapsBackOrBottomAction() {
    lateinit var model:WatchModel
    compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    compose.waitUntil(10000) {model.state.value.config.demo&&model.state.value.configured}
    compose.runOnIdle {model.open(Release("fixture:long-title",("Очень длинное название / Long title [2026, приключения, семейный] ").repeat(12),"Локальный fixture"))}
    val toolbar=compose.onNodeWithTag("detail-toolbar").fetchSemanticsNode().boundsInRoot
    val title=compose.onNodeWithTag("detail-title").fetchSemanticsNode().boundsInRoot
    Assert.assertTrue("Header controls precede title",toolbar.bottom<=title.top)
    compose.onNodeWithContentDescription("Назад").assertIsDisplayed()
    compose.onNodeWithTag("detail-cast").assertIsDisplayed()
    compose.onNodeWithTag("watch-on-tv").assertDoesNotExist()
    screenshot("long-title")
    compose.onNodeWithContentDescription("Назад").performClick()
    compose.waitUntil(5000) {model.state.value.page=="home"}
 }
}
