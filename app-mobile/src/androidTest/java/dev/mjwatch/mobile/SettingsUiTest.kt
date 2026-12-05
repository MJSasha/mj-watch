package dev.mjwatch.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.VideoBackdropPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SettingsUiTest {
 @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
    val c=InstrumentationRegistry.getInstrumentation().targetContext
    c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
    Settings(c).save(Config(demo=true,theme="dark",torrServer="http://127.0.0.1:8090",localHttp=true));Settings(c).destination("settings")
    SecretStore(c).put("torrPassword:http://127.0.0.1:8090","fixture-password")
 }}
 @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
 private fun screenshot(name:String) {
    compose.waitForIdle();Thread.sleep(350);compose.mainClock.advanceTimeBy(500);compose.waitForIdle();val i=InstrumentationRegistry.getInstrumentation();i.waitForIdleSync()
    val dir=File(i.targetContext.getExternalFilesDir(null),"settings-fixes").apply {mkdirs()}
    Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"$name.png")))
 }
 private fun openSettingsRow(label:String) {
    val list=compose.onNodeWithTag("settings-list")
    val row=compose.onNodeWithText(label)
    list.performScrollToNode(hasText(label))
    if(compose.onAllNodesWithTag("bottom-navigation").fetchSemanticsNodes().isNotEmpty()) {
        val navigation=compose.onNodeWithTag("bottom-navigation")
        val overlap=row.getUnclippedBoundsInRoot().bottom+8.dp-navigation.getUnclippedBoundsInRoot().top
        if(overlap>0.dp) {
            val pixels=overlap.value*compose.activity.resources.displayMetrics.density
            list.performSemanticsAction(SemanticsActions.ScrollBy) {scroll->scroll(0f,pixels)}
            compose.waitUntil(5000) {
                row.getUnclippedBoundsInRoot().bottom<=navigation.getUnclippedBoundsInRoot().top
            }
        }
    }
    row.performTouchInput {click()}
 }
 @Test fun independentConnectionPagesAndConsistentPreferenceRows() {
    lateinit var model:WatchModel
    compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    screenshot("settings")
    compose.onNodeWithText("Поиск раздач").performClick()
    compose.onNodeWithText("Сбалансированный").assertIsSelected()
    screenshot("release-search-modes")
    compose.onNodeWithText("Без обработки").performClick()
    compose.onNodeWithText("Без обработки").assertIsSelected()
    val searchSettings=compose.onNodeWithTag("settings-list")
    searchSettings.performScrollToNode(hasText("Поисковик"))
    compose.onNodeWithText("Поисковик").performClick()
    searchSettings.performScrollToNode(hasText("JacRed"))
    compose.onNodeWithText("JacRed").performClick()
    searchSettings.performScrollToNode(hasText("Адрес поисковика"))
    compose.onNodeWithText("Адрес поисковика").assertExists()
    compose.onNodeWithText("Адрес TorrServer").assertDoesNotExist()
    compose.onNodeWithTag("settings-list").performScrollToNode(hasText("Сохранить"))
    compose.onNodeWithText("Сохранить").performClick()
    compose.waitUntil(10000) {model.state.value.page=="settings"&&model.state.value.config.releaseSearchMode==ReleaseSearchMode.Raw}
    Assert.assertEquals("jacred",model.state.value.config.releaseApi)
    Assert.assertEquals("fixture-password",model.secrets.get("torrPassword:http://127.0.0.1:8090"))
    compose.onNodeWithText("TorrServer").performClick()
    compose.onNodeWithText("Адрес TorrServer").assertExists()
    compose.onNodeWithText("Адрес поисковика").assertDoesNotExist()
    screenshot("torrserver")
    compose.onNodeWithText("Адрес TorrServer").performTextReplacement("http://127.0.0.1:8091")
    compose.onNodeWithContentDescription("Назад").performClick()
    compose.onNodeWithText("Сохранить изменения?").assertExists()
    compose.onNodeWithText("Не сохранять").performClick()
    compose.waitUntil(5000) {model.state.value.page=="settings"}
    Assert.assertEquals("http://127.0.0.1:8090",model.state.value.config.torrServer)
    compose.onNodeWithText("Каталог").performClick()
    compose.onNode(hasText("Каталог TMDB") and isToggleable()).assertExists()
    compose.onNodeWithText("Адрес TorrServer").assertDoesNotExist()
    screenshot("catalog")
    compose.onNodeWithContentDescription("Назад").performClick()
    compose.waitUntil(5000) {model.state.value.page=="settings"}
    openSettingsRow("Субтитры")
    compose.onNode(hasText("Выключены") and isSelectable()).performClick()
    val prefs=InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("playback-preferences",0)
    Assert.assertTrue(prefs.getBoolean("subtitles-off",false))
    compose.onNodeWithText("Оценка фильма").assertDoesNotExist()
    compose.onNodeWithText("Общие").assertDoesNotExist()
    screenshot("playback-settings")
    openSettingsRow("Обновления")
    compose.onNodeWithText("Обновление MJWatch").assertExists()
    compose.onNodeWithText("Проверить сейчас").assertExists()
    screenshot("updates")
 }
 @Test fun videoBackdropSettingsApplyAndPersist() {
    val captureEvidence=InstrumentationRegistry.getArguments().getString("captureBackdropEvidence")=="true"
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    val prefs=VideoBackdropPreferences(context)
    val initialBrightness=prefs.brightness
    val initialTransition=prefs.transitionMs
    val initialEnabled=prefs.enabled
    try {
        val list=compose.onNodeWithTag("settings-list")
        list.performScrollToNode(hasText("Подсветка видео"))
        compose.onNodeWithText("Дорожки можно менять", substring=true).assertDoesNotExist()
        val toggle=compose.onNode(hasText("Подсвечивать полосы") and isToggleable())
        toggle.assertDoesNotExist()
        if(captureEvidence) screenshot("playback-backdrop-entry")
        openSettingsRow("Подсветка видео")
        compose.onNodeWithContentDescription("Назад").assertIsDisplayed()
        val preview=compose.onNodeWithTag("video-backdrop-preview").assertIsDisplayed()
        fun previewBarColor():Color {
            val bounds=preview.fetchSemanticsNode().boundsInWindow
            val screenshot=checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            return try {
                Color(screenshot.getPixel(bounds.center.x.toInt(),(bounds.top+bounds.height/16f).toInt()))
            } finally {screenshot.recycle()}
        }
        toggle.assertExists()
        if (!initialEnabled) toggle.performClick()
        list.performScrollToNode(hasText("Плавность перехода"))
        if(captureEvidence) screenshot("video-backdrop-settings")
        val brightness=compose.onNodeWithContentDescription("Яркость")
        brightness.assertIsDisplayed().performTouchInput {click(Offset(width*.25f, height*.5f))}
        Assert.assertEquals(50, prefs.brightness)
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            compose.mainClock.autoAdvance=false
            try {
                brightness.performSemanticsAction(SemanticsActions.SetProgress) {it(4f)}
                compose.mainClock.advanceTimeBy(96)
                val position=brightness.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
                Assert.assertTrue("Slider animates between the 50% and 100% stops", position>1f&&position<4f)
                compose.mainClock.advanceTimeBy(200)
            } finally {
                compose.mainClock.autoAdvance=true
            }
        } else {
            brightness.performSemanticsAction(SemanticsActions.SetProgress) {it(4f)}
        }
        Assert.assertEquals(100, prefs.brightness)
        if(captureEvidence) Assert.assertNotEquals(Color.Black, previewBarColor())
        openSettingsRow("Плавность перехода")
        compose.onNode(hasText("Очень плавно") and isSelectable()).performClick()
        Assert.assertEquals(1500, prefs.transitionMs)
        toggle.performClick()
        toggle.assertIsOff()
        compose.onNodeWithText("Яркость").assertDoesNotExist()
        Assert.assertFalse(prefs.enabled)
        if(captureEvidence) Assert.assertEquals(Color.Black, previewBarColor())
        toggle.performClick()
        compose.onNodeWithText("100%").assertExists()
        compose.onNodeWithText("Очень плавно").assertExists()
        compose.onNodeWithContentDescription("Назад").performClick()
        toggle.assertDoesNotExist()
        openSettingsRow("Подсветка видео")
        compose.onNodeWithText("100%").assertExists()
        compose.onNodeWithText("Очень плавно").assertExists()
    } finally {
        prefs.enabled=initialEnabled
        prefs.brightness=initialBrightness
        prefs.transitionMs=initialTransition
    }
 }
 @Test fun advancedSearchValuesSurviveCollapseAndSave(){
    lateinit var model:WatchModel
    compose.runOnIdle{model=ViewModelProvider(compose.activity)[WatchModel::class.java];model.page("settings-search")}
    val list=compose.onNodeWithTag("settings-list")
    val advanced="Дополнительные параметры"
    list.performScrollToNode(hasText(advanced));compose.onNodeWithText(advanced).performClick()
    list.performScrollToNode(hasText("Индексаторы (необязательно)"))
    compose.onNodeWithText("Индексаторы (необязательно)").performTextReplacement("fixture-source")
    list.performScrollToNode(hasText(advanced));compose.onNodeWithText(advanced).performClick()
    compose.onNodeWithText("Индексаторы (необязательно)").assertDoesNotExist()
    compose.onNodeWithText(advanced).performClick()
    list.performScrollToNode(hasText("Индексаторы (необязательно)"))
    compose.onNodeWithText("Индексаторы (необязательно)").assertTextContains("fixture-source")
    list.performScrollToNode(hasText("Поисковик"));compose.onNodeWithText("Поисковик").performClick()
    list.performScrollToNode(hasText("JacRed"));compose.onNodeWithText("JacRed").performClick()
    list.performScrollToNode(hasText("Сохранить"));compose.onNodeWithText("Сохранить").performClick()
    compose.waitUntil(10000){model.state.value.page=="settings"}
    Assert.assertEquals("fixture-source",model.state.value.config.indexers)
    Assert.assertEquals("jacred",model.state.value.config.releaseApi)
    Assert.assertEquals("fixture-password",model.secrets.get("torrPassword:http://127.0.0.1:8090"))
 }
 @Test fun managedSearchSourceCanBeChosenWithoutEditingServerCredentials(){
    lateinit var model:WatchModel
    compose.runOnIdle{model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    runBlocking {Settings(context).save(Config(connectionMode="managed",managedUrl="https://127.0.0.1:1",
        serverId="source-tabs",userId="owner",theme="dark"))}
    compose.waitUntil(10000){model.state.value.config.managed}
    val before=model.state.value.config
    compose.runOnIdle{model.page("settings-search")}
    val list=compose.onNodeWithTag("settings-list")
    val managedHint="Доступные поисковики настраивает администратор сервера MJWatch."
    list.performScrollToNode(hasText(managedHint))
    compose.onNodeWithText(managedHint).assertExists()
    compose.onNodeWithText("Проверить поиск").assertExists()
    compose.onNodeWithText("Внешний источник").assertDoesNotExist()
    compose.onNodeWithText("Адрес поисковика").assertDoesNotExist()
    list.performScrollToNode(hasText("Поисковик"))
    compose.onNodeWithText("Поисковик").performClick()
    list.performScrollToNode(hasText("Prowlarr"))
    compose.onNodeWithText("Prowlarr").performClick().assertIsSelected()
    list.performScrollToNode(hasText("Сохранить"))
    compose.onNodeWithText("Сохранить").performClick()
    compose.waitUntil(10000) {model.state.value.config.managedSearchProvider==ManagedSearchProvider.Prowlarr}
    Assert.assertEquals(before.copy(managedSearchProvider=ManagedSearchProvider.Prowlarr),model.state.value.config)
 }
 @Test fun jacredHeadingStaysInPlaceDuringRefresh(){
    lateinit var model:WatchModel
    compose.runOnIdle{model=ViewModelProvider(compose.activity)[WatchModel::class.java];model.page("server-jacred")}
    val heading=compose.onNodeWithText("Поиск раздач")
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
