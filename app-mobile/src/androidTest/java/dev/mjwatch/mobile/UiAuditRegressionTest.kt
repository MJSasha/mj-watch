package dev.mjwatch.mobile

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.runBlocking
import org.junit.*

class UiAuditRegressionTest {
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {
        override fun before()=runBlocking {
            val context=InstrumentationRegistry.getInstrumentation().targetContext
            context.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
            Settings(context).handleLegacyHistory()
            Settings(context).save(Config(demo=true))
            Settings(context).destination("home")
        }
    }
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @Test fun landscapeSearchKeepsMinimumFieldHeightAndQuery() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {model.state.value.config.demo&&model.state.value.configured}
        compose.runOnIdle {
            model.page("search");model.search("orbit")
            compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        try {
            compose.waitUntil(10_000) {
                compose.runOnIdle {
                    compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                }
            }
            val search = compose.onNodeWithTag("search-field")
            val viewport = compose.onNodeWithTag("search-viewport")
            val heightBeforeIme = viewport.fetchSemanticsNode().boundsInRoot.height
            val ime = WindowInsetsCompat.Type.ime()
            compose.runOnIdle {
                val content = compose.activity.findViewById<View>(android.R.id.content)
                val current = ViewCompat.getRootWindowInsets(content) ?: WindowInsetsCompat.CONSUMED
                // Drive the same edge-to-edge inset the keyboard delivers without starting the emulator's IME.
                ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
                    WindowInsetsCompat.Builder(insets)
                        .setInsets(ime, Insets.of(0, 0, 0, content.height * 2 / 3))
                        .setVisible(ime, true).build()
                }
                ViewCompat.dispatchApplyWindowInsets(content, current)
            }
            Assert.assertTrue("Keyboard insets must reduce the search viewport",
                viewport.fetchSemanticsNode().boundsInRoot.height < heightBeforeIme)
            search.assertIsDisplayed().assertHeightIsAtLeast(64.dp).assertTextContains("orbit")
        } finally {
            compose.runOnIdle {
                val content = compose.activity.findViewById<View>(android.R.id.content)
                ViewCompat.setOnApplyWindowInsetsListener(content, null)
                ViewCompat.requestApplyInsets(content)
                compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}
