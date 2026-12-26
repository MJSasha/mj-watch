package dev.mjwatch.tv

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.AccountServerFixture
import dev.mjwatch.designsystem.WatchModel
import org.junit.*
import java.io.File

class AccountSwitchTest {
    @get:Rule(order = 0) val server = AccountServerFixture(both = true)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun remoteChoosesAnotherAccountAndBackCancels() {
        val remote = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(15000) { model.managed.state.value.syncedAt > 0 }
        fun settings() {
            compose.onNodeWithTag("account-switcher").assertDoesNotExist()
            compose.onNodeWithText("Настройки").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
            remote.pressDPadRight()
            compose.waitUntil(5000) { compose.onAllNodes(hasText("Аккаунт") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
            remote.pressDPadRight()
            compose.onNodeWithTag("account-switcher").assertIsFocused()
            compose.onNodeWithText("Поиск и сервер").assertDoesNotExist()
            compose.onNodeWithText("Поиск и просмотр").assertIsDisplayed()
            compose.onNodeWithText("Устройства и синхронизация").assertIsDisplayed()
        }
        settings()
        if (InstrumentationRegistry.getArguments().getString("accountProof") == "true")
            remote.takeScreenshot(File(compose.activity.filesDir, "account-settings.png"))
        remote.pressDPadCenter()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Анна") and isFocused() and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        remote.pressDPadDown()
        compose.onNode(hasText("Михаил") and isFocused()).assertExists()
        compose.onNode(hasText("Анна") and isSelected()).assertIsDisplayed()
        if (InstrumentationRegistry.getArguments().getString("accountProof") == "true")
            remote.takeScreenshot(File(compose.activity.filesDir, "accounts.png"))
        remote.pressBack()
        compose.onNodeWithTag("account-switcher").assertIsFocused()
        Assert.assertEquals("viewer", model.state.value.config.userId)
        remote.pressDPadCenter()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Анна") and isFocused() and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        remote.pressDPadDown()
        compose.onNode(hasText("Михаил") and isFocused()).assertExists()
        remote.pressDPadCenter()
        compose.waitUntil(15000) { model.state.value.config.userId == "second" &&
            model.scopedLibrary.value.entries.map { it.id } == listOf("second") }
        settings()
        compose.onNodeWithTag("account-switcher").assertTextContains("Михаил")
        remote.pressDPadCenter()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Михаил") and isFocused() and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        remote.pressDPadDown()
        compose.onNode(hasText("Анна") and isFocused()).assertExists()
        remote.pressDPadDown()
        compose.onNodeWithText("Добавить аккаунт").assertIsFocused()
        remote.pressDPadCenter()
        compose.onNodeWithText("Подключить телевизор").assertIsDisplayed()
        remote.pressBack()
        compose.waitUntil(5000) { model.state.value.page == "settings" }
        Assert.assertEquals("second", model.state.value.config.userId)
        Assert.assertEquals(0, server.logins.get())
    }
}
