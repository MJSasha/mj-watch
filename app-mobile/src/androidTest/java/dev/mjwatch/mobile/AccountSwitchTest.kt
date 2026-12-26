package dev.mjwatch.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import java.io.File

class AccountSwitchTest {
    @get:Rule(order = 0) val server = AccountServerFixture()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun automaticSubtitlesSurviveProfileSwitch() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(15000) { model.managed.state.value.syncedAt > 0 }
        val settings = Settings(compose.activity)
        val account = runBlocking { settings.config.first() }
        val prefs = compose.activity.getSharedPreferences("playback-preferences", 0)
        fun activate(config: Config) {
            runBlocking { settings.save(config) }
            compose.waitUntil(5000) { model.managed.state.value.scope == config.scope }
        }

        prefs.edit().putBoolean("subtitles-off", false).remove("subtitle-language").apply()
        activate(Config(demo = true))
        prefs.edit().putBoolean("subtitles-off", true).apply()
        activate(account)
        Assert.assertFalse(prefs.getBoolean("subtitles-off", true))
        Assert.assertNull(prefs.getString("subtitle-language", null))
        activate(Config(demo = true))
        Assert.assertTrue(prefs.getBoolean("subtitles-off", false))
        activate(account)
    }

    @Test fun settingsKeepSelectionAndCancelLocalDeletion() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(15000) { model.managed.state.value.syncedAt > 0 }
        compose.runOnIdle { model.page("settings") }
        val prefs = compose.activity.getSharedPreferences("playback-preferences", 0)
        val originalQuality = prefs.getString("quality", null)
        val proof = InstrumentationRegistry.getArguments().getString("menuProof")
        fun capture(name: String) {
            if (proof == null) return
            compose.waitForIdle()
            Thread.sleep(350)
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            Assert.assertTrue(device.takeScreenshot(File(compose.activity.filesDir, "$proof-$name.png")))
        }
        val playback = hasText("Поиск и просмотр") and hasClickAction()
        val split = compose.onAllNodes(playback).fetchSemanticsNodes().isNotEmpty()
        capture("main")
        if (split) compose.onNode(playback).performClick()
        else compose.scrollToSettingsRow(hasText("Качество раздач"))
        capture("playback")
        compose.onNodeWithText("Качество раздач").performClick()
        compose.onNode(hasText("1080p") and isSelectable()).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Качество раздач").assertTextContains("1080p")
        val screen = compose.activity.resources.configuration
        if (!split && screen.screenWidthDp >= 380 && screen.fontScale <= 1f) {
            fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val mode = bounds("Сбалансированный")
            Assert.assertTrue(mode.left > bounds("Поиск раздач").right)
            Assert.assertEquals(bounds("1080p").right, mode.right)
        }
        compose.onNodeWithText("Качество раздач").performClick()
        compose.onNode(hasText("1080p") and isSelectable()).assertIsSelected()
        capture("quality")
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(5000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        prefs.edit().putString("quality", originalQuality).apply()
        if (split) compose.onNode(hasText("Аккаунт") and hasClickAction()).performClick()
        else compose.scrollToSettingsRow(hasText("Устройства и синхронизация"))
        compose.onNodeWithText("Устройства и синхронизация").performClick()
        compose.onNodeWithText("Мои устройства").assertExists()
        capture("devices")
        compose.onNodeWithText("Выйти из аккаунта").performScrollTo().performClick()
        compose.onNodeWithText("Удалить с устройства").performScrollTo().performClick()
        val confirm = compose.onNodeWithText("Выйти и удалить с устройства")
        val config = compose.activity.resources.configuration
        if (config.screenHeightDp / config.fontScale >= 420) {
            confirm.assertIsDisplayed()
            compose.onNodeWithText("Отмена").assertIsDisplayed()
        } else confirm.performScrollTo().assertIsDisplayed()
        capture("logout")
        compose.onNodeWithText("Отмена").apply { if (!isDisplayed()) performScrollTo() }.assertIsDisplayed().performClick()
        compose.onNodeWithText("Выйти из аккаунта").performClick()
        compose.onNodeWithText("Сохранить данные").assertIsSelected()
        compose.onNodeWithText("Отмена").apply { if (!isDisplayed()) performScrollTo() }.assertIsDisplayed().performClick()
        Assert.assertEquals("viewer", model.state.value.config.userId)
    }

    @Test fun addSwitchAndRenewWithoutLosingTheActiveSession() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        fun expect(id: String) = compose.waitUntil(15000) {
            model.state.value.config.userId == id && model.state.value.page == "home" &&
                model.scopedLibrary.value.entries.map { it.id } == listOf(id)
        }
        fun open() {
            // The model can reach home before the keyboard has finished closing.
            val settings = compose.onNodeWithContentDescription("Настройки")
            compose.waitUntil(5_000) { settings.isDisplayed() }
            compose.onNodeWithTag("account-switcher").assertDoesNotExist()
            settings.performClick()
            compose.onNodeWithTag("account-switcher").assertIsDisplayed()
            compose.onNodeWithText("Поиск и сервер").assertDoesNotExist()
            compose.onNodeWithText("Поиск раздач").assertIsDisplayed()
            compose.onNodeWithText("Сбалансированный").assertIsDisplayed()
            if (InstrumentationRegistry.getArguments().getString("accountProof") == "true" &&
                model.state.value.config.userId == "second")
                UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                    .takeScreenshot(File(compose.activity.filesDir, "account-settings.png"))
            compose.onNodeWithTag("account-switcher").performClick()
            compose.onNodeWithText("Добавить аккаунт").assertIsDisplayed()
        }
        expect("viewer")
        val original = model.state.value.config
        open()
        compose.onNodeWithText("Добавить аккаунт").performClick()
        compose.onNodeWithContentDescription("Имя пользователя").performTextReplacement("Михаил")
        compose.onNodeWithContentDescription("Пароль").performTextReplacement("test-password")
        compose.onNodeWithText("Войти").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { it() }
        expect("second")
        open()
        compose.onNode(hasText("Михаил") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Анна").assertIsDisplayed()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (InstrumentationRegistry.getArguments().getString("accountProof") == "true")
            UiDevice.getInstance(instrumentation).takeScreenshot(File(compose.activity.filesDir, "accounts.png"))
        compose.onNodeWithText("Анна").performClick()
        expect("viewer")
        Assert.assertEquals(1, server.logins.get())
        server.expired = "second"
        open()
        compose.onNodeWithText("Михаил").performClick()
        compose.waitUntil(10000) { model.state.value.accountLogin?.target?.userId == "second" }
        compose.onNodeWithContentDescription("Имя пользователя").assertTextContains("Михаил")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5000) { model.state.value.page == "settings" }
        Assert.assertEquals("viewer", model.state.value.config.userId)
        compose.runOnIdle { model.managed.logout(false) { model.page("connection-choice") } }
        compose.waitUntil(10000) { !model.state.value.config.historyEnabled }
        val saved = runBlocking { Settings(compose.activity).accounts.first() }
        Assert.assertFalse(saved.any { it.scope == original.scope })
        Assert.assertEquals("second", saved.first().userId)
        Assert.assertEquals("", ManagedApi(original, model.secrets).sessionTokens().getString("accessToken"))
        server.expired = ""
        val switch = compose.onNodeWithText("Сменить аккаунт")
        compose.waitUntil(5_000) { switch.isDisplayed() }
        switch.performClick()
        compose.onNodeWithText("Михаил").performClick()
        expect("second")
        Assert.assertEquals(1, server.logins.get())
    }
}
