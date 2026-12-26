@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RemoteNavigationUiTest {
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true,theme="light"));Settings(c).destination("home")
    }}
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    private fun shot(name:String) {
        compose.waitForIdle();compose.mainClock.advanceTimeBy(350);Thread.sleep(350)
        val i=InstrumentationRegistry.getInstrumentation();val dir=File(i.targetContext.getExternalFilesDir(null),"issues-8-12").apply {mkdirs()}
        Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"$name.png")))
    }
    private val remote get()=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun startAtHome():WatchModel {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {model.state.value.config.demo&&model.state.value.page=="home"}
        compose.waitUntil(5000) {compose.onAllNodes(hasText(DemoReleases.items.first().title) and isFocused()).fetchSemanticsNodes().isNotEmpty()}
        remote.pressBack()
        compose.onNode(hasText("Главная") and isFocused()).assertExists()
        return model
    }

    @Test fun arrowsPreviewRailAndSettingsWithoutExecutingActions() {
        val model=startAtHome()
        remote.pressDPadDown()
        compose.waitUntil(5000) {model.state.value.page=="search"}
        compose.onNode(hasText("Поиск") and isFocused()).assertExists()
        compose.onNodeWithTag("search-field").assertIsDisplayed()
        shot("tv-rail-search")
        for(destination in listOf("history","library","settings")) {
            remote.pressDPadDown()
            compose.waitUntil(5000) {model.state.value.page==destination}
        }
        compose.onNode(hasText("Настройки") and isFocused()).assertExists()
        remote.pressDPadRight()
        compose.onNode(hasText("Подключения") and isFocused()).assertIsSelected()
        remote.pressDPadDown()
        compose.onNode(hasText("Поиск и просмотр") and isFocused()).assertIsSelected()
        compose.onNodeWithText("Качество раздач").assertIsDisplayed()
        compose.onNodeWithText("Оценка фильма").assertDoesNotExist()
        compose.onNode(hasText("Подсветка видео") and hasClickAction()).assertExists()
        remote.pressDPadDown()
        compose.onNode(hasText("Оформление") and isFocused()).assertIsSelected()
        compose.onNodeWithText("Тема").assertIsDisplayed()
        shot("tv-settings-preview")
        remote.pressDPadRight()
        compose.onNode(hasText("Тема") and isFocused()).assertExists()
        remote.pressDPadCenter()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Светлая") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        remote.pressDPadLeft()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Тема") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        Assert.assertEquals("light",model.state.value.config.theme)
        remote.pressDPadLeft()
        compose.onNode(hasText("Оформление") and isFocused()).assertExists()
    }

    @Test fun qualityFocusFollowsSavedValueAfterCancelAndReopen() {
        val model = startAtHome()
        val prefs = compose.activity.getSharedPreferences("playback-preferences", 0)
        val previous = prefs.getString("quality", null)
        prefs.edit().putString("quality", "Все").apply()
        fun focused(label: String) {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText(label) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        }
        fun capture(name: String) {
            val proof = InstrumentationRegistry.getArguments().getString("menuProof") ?: return
            compose.waitForIdle()
            Thread.sleep(350)
            Assert.assertTrue(remote.takeScreenshot(File(compose.activity.filesDir, "$proof-$name.png")))
        }
        try {
            compose.runOnIdle { model.page("settings") }
            compose.onNodeWithText("Подключения").performSemanticsAction(SemanticsActions.RequestFocus)
            focused("Подключения")
            remote.pressDPadDown()
            focused("Поиск и просмотр")
            remote.pressDPadRight()
            focused("Поиск раздач")
            remote.pressDPadDown()
            focused("Качество раздач")
            capture("playback")
            remote.pressDPadCenter()
            focused("Любое")
            remote.pressDPadDown()
            remote.pressDPadDown()
            focused("1080p")
            remote.pressDPadCenter()
            compose.waitUntil(5000) { prefs.getString("quality", null) == "1080p" }
            repeat(2) {
                focused("Качество раздач")
                remote.pressDPadCenter()
                val selectedQuality = hasText("1080p") and isSelectable() and isFocused()
                compose.waitUntil(5000) { compose.onAllNodes(selectedQuality).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(selectedQuality).assertIsSelected()
                capture("quality")
                remote.pressDPadUp()
                focused("720p")
                remote.pressBack()
                compose.waitUntil(5000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
            }
            Assert.assertEquals("1080p", prefs.getString("quality", null))
        } finally {
            prefs.edit().putString("quality", previous).apply()
        }
    }

    @Test fun screenEntranceDrawsIntermediateFrameWithoutKeepingOldDestination() {
        val model=startAtHome()
        compose.mainClock.autoAdvance=false
        try {
            compose.runOnIdle {model.page("search")}
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithTag("home-categories").assertDoesNotExist()
            val newScreen=compose.onNodeWithTag("search-viewport").assertIsDisplayed()
            val entering=newScreen.captureToImage().asAndroidBitmap()
            compose.mainClock.advanceTimeBy(250)
            val settled=newScreen.captureToImage().asAndroidBitmap()
            Assert.assertEquals(!android.animation.ValueAnimator.areAnimatorsEnabled(),entering.sameAs(settled))
        } finally {
            compose.mainClock.autoAdvance=true
        }
    }

    private fun imeVisible() =
        compose.activity.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true

    private fun closeImeWithBack() {
        if(compose.runOnIdle {imeVisible()}) {
            remote.pressBack()
            compose.waitUntil(5000) {!imeVisible()}
        }
    }

    @Test fun backReturnsFromEveryTopPaneToItsOwnRailItem() {
        val model=startAtHome()
        for((page,label) in listOf("search" to "Поиск","history" to "История","library" to "Моё","settings" to "Настройки")) {
            remote.pressDPadDown()
            compose.waitUntil(5000) {model.state.value.page==page}
            remote.pressDPadRight()
            compose.onNode(hasText(label) and isSelected() and isFocused()).assertDoesNotExist()
            when(page) {
                "search" -> compose.onNodeWithTag("search-field").assertIsFocused()
                "settings" -> compose.onNode(hasText("Подключения") and isFocused()).assertExists()
                else -> compose.onNode(isFocused() and hasAnyAncestor(hasTestTag("tv-screen-content"))).assertExists()
            }
            closeImeWithBack()
            remote.pressBack()
            try {compose.onNode(hasText(label) and isSelected() and isFocused()).assertExists()} catch(e:AssertionError) {
                throw AssertionError("Page ${model.state.value.page}: "+compose.onAllNodes(isFocused()).printToString(),e)
            }
            Assert.assertEquals(page,model.state.value.page)
        }
        remote.pressBack()
        compose.onNode(hasText("Главная") and isSelected() and isFocused()).assertExists()
    }

    @Test fun remoteChangesSearchModeWithoutProviderCredentialsAndCanCancelLeaving() {
        val model=startAtHome()
        compose.runOnIdle {model.page("settings-search")}
        compose.onNodeWithText("Сбалансированный").assertIsFocused()
        remote.pressDPadDown()
        compose.onNodeWithText("Точный").assertIsFocused()
        remote.pressDPadCenter()
        compose.onNodeWithText("Адрес Prowlarr").assertDoesNotExist()
        compose.onNodeWithText("API-ключ (если требуется)").assertDoesNotExist()
        Assert.assertFalse(compose.runOnIdle {imeVisible()})
        Assert.assertEquals("settings-search",model.state.value.page)
        remote.pressBack()
        compose.onNodeWithText("Применить изменения?").assertIsDisplayed()
        compose.onNodeWithText("Продолжить выбор").assertIsFocused()
        remote.pressDPadCenter()
        compose.onNodeWithText("Применить изменения?").assertDoesNotExist()
        Assert.assertEquals("settings-search",model.state.value.page)
    }

    @Test fun backFromAlternateTvSignInReturnsToQrBeforeLeavingLogin() {
        val model=startAtHome()
        compose.runOnIdle {model.page("managed-login")}
        val alternate=compose.onNodeWithText("Другие способы входа")
        alternate.performSemanticsAction(SemanticsActions.RequestFocus)
        remote.pressDPadCenter()
        compose.onNodeWithText("Войти с паролем или приглашением").assertExists()
        remote.pressBack()
        alternate.assertIsDisplayed()
        Assert.assertEquals("managed-login",model.state.value.page)
    }

    @Test fun heldUpMovesAcrossRailBeforeOpeningHome() {
        val model=startAtHome()
        repeat(4) { remote.pressDPadDown() }
        compose.waitUntil(5000) { model.state.value.page=="settings" }
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val uptime=android.os.SystemClock.uptimeMillis()
        val up=android.view.KeyEvent.KEYCODE_DPAD_UP
        repeat(4) { repeatCount ->
            instrumentation.sendKeySync(android.view.KeyEvent(uptime,android.os.SystemClock.uptimeMillis(),
                android.view.KeyEvent.ACTION_DOWN,up,repeatCount))
            compose.waitForIdle()
            Assert.assertEquals("Passing over a destination must not open it while Up is held", "settings",model.state.value.page)
        }
        compose.onNode(hasText("Главная") and isFocused()).assertExists()
        instrumentation.sendKeySync(android.view.KeyEvent(uptime,android.os.SystemClock.uptimeMillis(),
            android.view.KeyEvent.ACTION_UP,up,0))
        compose.waitUntil(5000) { model.state.value.page=="home" }
        compose.onNode(hasText("Главная") and isFocused()).assertIsSelected()
    }

    @Test fun downFromFileSeasonFilterEntersEpisodeList() {
        val model=startAtHome()
        compose.runOnIdle { model.open(DemoReleases.items.last());model.prepare() }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("file-3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Сезон 1").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Сезон 1").assertIsFocused()
        remote.pressDPadDown()
        compose.onNodeWithTag("file-3").assertIsFocused()
        remote.pressDPadDown()
        compose.onNodeWithTag("file-17").assertIsFocused()
    }

    @Test fun searchAndEpisodeSelectionRestoreTheirOwnFocus() {
        val model=startAtHome()
        remote.pressDPadDown()
        compose.waitUntil(5000) {model.state.value.page=="search"}
        val field=compose.onNodeWithTag("search-field").assertIsDisplayed()
        remote.pressDPadRight()
        field.assertIsFocused()
        field.performTextReplacement("сериал")
        field.performImeAction()
        val result=compose.onNodeWithText(DemoReleases.items.last().title)
        compose.waitUntil(10000) {compose.onAllNodes(hasText(DemoReleases.items.last().title) and isFocused()).fetchSemanticsNodes().isNotEmpty()}
        shot("tv-search-result")
        remote.pressDPadCenter()
        compose.waitUntil(5000) {model.state.value.page=="detail"}
        compose.onNodeWithTag("detail-watch").assertIsFocused()
        compose.onNode(hasText("Сезон 1") and isSelectable()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(hasText("Сезон 1") and isFocused()).assertIsSelected()
        remote.pressDPadDown()
        val firstEpisode=compose.onNodeWithTag("episode-1").assertIsFocused()
        remote.pressDPadLeft()
        compose.onNode(isFocused()).assert(hasText("Поиск") and isSelected())
        remote.pressDPadDown()
        compose.onNode(hasText("История") and isFocused()).assertExists()
        compose.onNode(hasText("Поиск") and isSelected()).assertExists()
        remote.pressDPadRight()
        firstEpisode.assertIsFocused()
        remote.pressDPadRight()
        val episode=compose.onNodeWithTag("episode-2").assertIsFocused()
        shot("tv-episode-selection")
        remote.pressDPadCenter()
        compose.waitUntil(10000) {
            model.state.value.automaticFileId == 17 &&
                compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isNotEmpty()
        }
        Assert.assertEquals(2,model.state.value.releaseEpisode)
        remote.pressBack()
        compose.waitUntil(5000) {model.state.value.page=="detail"}
        episode.assertIsFocused()
        remote.pressBack()
        compose.waitUntil(5000) {model.state.value.page=="search"}
        Assert.assertEquals("сериал",model.state.value.query)
        compose.waitUntil(5000) {compose.onAllNodes(hasText(DemoReleases.items.last().title) and isFocused()).fetchSemanticsNodes().isNotEmpty()}
        result.assertIsFocused()
        remote.pressDPadCenter()
        compose.waitUntil(5000) {model.state.value.page=="detail"}
        compose.onNodeWithContentDescription("Назад").performSemanticsAction(SemanticsActions.RequestFocus)
        remote.pressDPadLeft()
        compose.onNode(hasText("Поиск") and isSelected()).assertIsFocused()
        remote.pressDPadUp()
        compose.onNode(hasText("Главная") and isFocused()).assertExists()
        remote.pressDPadCenter()
        compose.waitUntil(5000) {model.state.value.page=="home"}
    }

    @Test fun connectionScreensFocusTheirFirstUsefulControl() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000){model.state.value.config.demo}
        compose.runOnIdle {model.page("connection-choice")}
        compose.waitUntil(5000){runCatching{compose.onNodeWithText("Войти на сервер MJWatch").assertIsFocused();true}.getOrDefault(false)}
        remote.pressDPadDown()
        compose.onNodeWithText("Установить сервер").assertIsFocused()
        remote.pressDPadUp()
        compose.onNodeWithText("Войти на сервер MJWatch").assertIsFocused()
        remote.pressDPadCenter()
        compose.waitUntil(5000) { model.state.value.page == "managed-login" }
        compose.runOnIdle {model.page("settings-search")}
        compose.waitUntil(5000){runCatching{compose.onNodeWithText("Сбалансированный").assertIsFocused();true}.getOrDefault(false)}
        shot("tv-connection-focus")
        compose.runOnIdle {model.back()}
    }
    @Test fun repeatedOkPlaysAndTimelineArrowsLeaveWithoutSeeking() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000){model.state.value.config.demo}
        compose.onNodeWithText("История").assertIsDisplayed()
        compose.onNodeWithText("Моё").assertIsDisplayed()
        shot("tv-light-home")
        compose.runOnIdle {model.open(DemoReleases.items.first());model.prepare()}
        compose.waitUntil(10000){compose.onAllNodesWithTag("file-3").fetchSemanticsNodes().isNotEmpty()}
        val file=compose.onNodeWithTag("file-3")
        file.performSemanticsAction(SemanticsActions.RequestFocus)
        file.performKeyInput {pressKey(Key.DirectionCenter)}
        compose.onNodeWithText("OK — выбрать серию · повторный OK — смотреть").assertExists()
        file.performKeyInput {pressKey(Key.DirectionCenter)}
        compose.waitUntil(20000){compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isNotEmpty()}
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))),1000)?.click()
        // The controls may exist while the short fixture is still buffering on a cold TV.
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty()&&
                compose.onAllNodesWithTag("playback-status").fetchSemanticsNodes().isEmpty()
        }
        // A real D-pad event exits the touch mode entered by Android's fullscreen hint.
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressDPadDown()
        compose.waitForIdle()
        compose.onNodeWithTag("player-play").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("player-play").assertIsFocused()
        compose.onNodeWithContentDescription("Пауза").performKeyInput {pressKey(Key.DirectionCenter)}
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("Воспроизвести").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("player-play").performKeyInput {pressKey(Key.DirectionUp)}
        val timeline=compose.onNodeWithTag("player-timeline")
        timeline.assertIsFocused()
        // Media3 acknowledges pause on its playback thread. The icon can
        // change before the final timestamp reaches the next timeline poll.
        var pausedAt: Long? = null
        var stableSince = 0L
        compose.waitUntil("Paused timeline matches the media clock", 5_000) {
            val video = compose.runOnUiThread { PlaybackActivity.remoteVideo() }
            val current = video?.takeIf { it.status == "paused" }?.position
            val now = android.os.SystemClock.elapsedRealtime()
            if (pausedAt != current) {
                pausedAt = current
                stableSince = now
            }
            current != null && now - stableSince >= 300 &&
                timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current == current.toFloat()
        }
        val before=timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        timeline.performKeyInput {pressKey(Key.DirectionUp)}
        compose.waitUntil(5000){compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressDPadDown()
        compose.waitForIdle()
        compose.onNodeWithTag("player-play").assertIsFocused()
        val after=timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        Assert.assertEquals("Vertical navigation must not seek",before,after,250f)
        Assert.assertEquals(pausedAt, compose.runOnUiThread { PlaybackActivity.remoteVideo()?.position })
        compose.onNodeWithTag("player-play").performKeyInput {pressKey(Key.DirectionUp)}
        timeline.performKeyInput {pressKey(Key.DirectionRight)}
        compose.waitUntil(5000){timeline.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current>before+1000}
        shot("tv-timeline-focus")
        timeline.performKeyInput {pressKey(Key.DirectionDown)}
        compose.onNodeWithTag("player-audio").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("player-audio").performKeyInput {pressKey(Key.DirectionCenter)}
        Assert.assertNotNull(UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("Звук")),3000))
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
    }
}
