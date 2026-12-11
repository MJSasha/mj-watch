package dev.mjwatch.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TabletTest {
 @get:Rule(order=0) val settings=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
    val c=InstrumentationRegistry.getInstrumentation().targetContext
    Settings(c).save(Config(demo=true,theme="dark"));Settings(c).destination("search")
 }}
 @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
 @Test fun searchOpensFullWidthDetailAndBackRestoresResults() {
    Assume.assumeTrue(compose.activity.resources.configuration.screenWidthDp>=840)
    val result=DemoReleases.items.first().title
    val field=compose.onNodeWithTag("search-field")
    field.performTextInput("тест")
    compose.waitUntil(10000) {compose.onAllNodesWithText(result).fetchSemanticsNodes().isNotEmpty()}
    compose.onNodeWithText(result).performClick()
    compose.onNodeWithTag("search-viewport").assertDoesNotExist()
    val screen=compose.onNodeWithTag("app-content").getUnclippedBoundsInRoot()
    val toolbar=compose.onNodeWithTag("detail-toolbar").assertIsDisplayed().getUnclippedBoundsInRoot()
    Assert.assertTrue("Detail spans the window without a search pane or navigation rail",
        (screen.right-screen.left)-(toolbar.right-toolbar.left)<=48.dp)
    compose.waitForIdle()
    val i=InstrumentationRegistry.getInstrumentation();i.waitForIdleSync()
    val dir=java.io.File(i.targetContext.getExternalFilesDir(null),"screenshots").apply {mkdirs()}
    UiDevice.getInstance(i).takeScreenshot(java.io.File(dir,"tablet-search-detail.png"))
    compose.onNode(hasContentDescription("Назад") and hasAnyAncestor(hasTestTag("detail-toolbar"))).performClick()
    field.assertIsDisplayed().assertTextContains("тест")
    compose.onNodeWithText(result).assertIsDisplayed()
 }
}
