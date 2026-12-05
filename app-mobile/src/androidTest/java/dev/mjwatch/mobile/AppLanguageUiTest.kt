@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package dev.mjwatch.mobile

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.mjwatch.core.Config
import dev.mjwatch.core.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

@SdkSuppress(minSdkVersion = 33)
class AppLanguageUiTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val localeManager get() = context.getSystemService(LocaleManager::class.java)

    @get:Rule(order = 0)
    val appSetup = object : ExternalResource() {
        private lateinit var previousLocales: LocaleList

        override fun before() {
            previousLocales = localeManager.applicationLocales
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            runBlocking {
                Settings(context).apply {
                    handleLegacyHistory()
                    save(Config(demo = true, theme = "dark"))
                    destination("settings")
                }
            }
            localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        }

        override fun after() {
            localeManager.applicationLocales = previousLocales
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun choosesLanguagePersistsItAndReturnsToSystemDefault() {
        val systemLocales = localeManager.systemLocales
        val systemLanguage = (0 until systemLocales.size()).firstNotNullOfOrNull {
            systemLocales[it].language.takeIf { code -> code == "en" || code == "ru" }
        } ?: "en"
        val systemTitle = if (systemLanguage == "ru") "Язык приложения" else "App language"

        choose(systemTitle, "Русский")
        showSetting("Язык приложения")
        assertEquals("ru", localeManager.applicationLocales.toLanguageTags())

        choose("Язык приложения", "English")
        showSetting("App language")
        assertEquals("en", localeManager.applicationLocales.toLanguageTags())

        compose.activityRule.scenario.recreate()
        showSetting("App language")
        assertEquals("en", localeManager.applicationLocales.toLanguageTags())

        choose("App language", "System default")
        showSetting(systemTitle)
        assertEquals("", localeManager.applicationLocales.toLanguageTags())
    }

    private fun choose(title: String, option: String) {
        showSetting(title)
        compose.onNode(hasText(title) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        val choice = hasText(option) and hasAnyAncestor(isDialog()) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(choice).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(choice).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun showSetting(title: String) {
        val navigationLabel = if (title == "Язык приложения") "Настройки" else "Settings"
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(navigationLabel)).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasTestTag("settings-list")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("settings-list").performScrollToNode(hasText(title))
        compose.onNodeWithText(title).assertIsDisplayed()
    }
}
