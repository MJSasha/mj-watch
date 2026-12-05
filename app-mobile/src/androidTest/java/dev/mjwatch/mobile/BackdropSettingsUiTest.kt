package dev.mjwatch.mobile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.Config
import dev.mjwatch.core.Settings
import dev.mjwatch.playback.VideoBackdropPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.io.File

class BackdropSettingsUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @get:Rule(order = 0)
    val seed = object : ExternalResource() {
        override fun before() = runBlocking<Unit> {
            val context = instrumentation.targetContext
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            Settings(context).apply {
                handleLegacyHistory()
                save(Config(demo = true, theme = "dark"))
                destination("settings")
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun openSettingsRow(label: String) {
        compose.onNodeWithTag("settings-list").performScrollToNode(hasText(label))
        compose.onNode(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun screenshot(name: String) {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "settings-fixes").apply { mkdirs() }
        Assert.assertTrue(UiDevice.getInstance(instrumentation).takeScreenshot(File(folder, "$name.png")))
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
}
