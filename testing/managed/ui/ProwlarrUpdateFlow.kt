@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.core

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.mjwatch.designsystem.R as DesignR
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.util.concurrent.atomic.AtomicReference

abstract class ProwlarrUpdateFlow<A : ComponentActivity>(activity: Class<A>, private val tv: Boolean) {
    private val server = MockWebServer()
    private val update = AtomicReference<JSONObject?>()
    private val latest = "3.2.1.5871"

    @get:Rule(order = 0) val setup = object : ExternalResource() {
        private lateinit var config: Config
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

        override fun before() {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val response = MockResponse()
                    val url = requireNotNull(request.requestUrl)
                    return when (url.encodedPath) {
                        "/api/v1/me" -> response.setBody("""{"serverId":"fixture-${url.port}","userId":"viewer","name":"Fixture","role":"admin"}""")
                        "/api/v1/admin/host/prowlarr/status" -> {
                            val version = if (update.get() == null) "3.1.0.5799" else latest
                            val state = if (update.get() == null) "{}" else """{"action":"update","state":"complete"}"""
                            response.setBody("""{"installed":true,"version":"$version","supportsUpdate":true,"ready":true,"trackers":[],"operation":$state}""")
                        }
                        "/api/v1/admin/host/prowlarr/check" -> response.setBody(
                            """{"version":"3.1.0.5799","latestVersion":"$latest","updateAvailable":true}""")
                        "/api/v1/admin/host/prowlarr/update" -> {
                            update.set(JSONObject(request.body.readUtf8()))
                            response.setBody("""{"operation":{"state":"running","action":"update"}}""")
                        }
                        else -> request.accountResponse() ?: response.setResponseCode(404)
                    }
                }
            }
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            config = server.startMjServer()
            runBlocking {
                Settings(context).save(config)
                Settings(context).destination("settings")
            }
        }

        override fun after() {
            server.shutdown()
            // Sync saves the fixture in the account switcher even after the activity closes.
            ManagedApi(config, SecretStore(context)).clearSession()
            runBlocking { Settings(context).signOut(config) }
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule(activity)

    @Test fun ownerChecksConfirmsAndSeesUpdatedVersion() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(15000) { model.state.value.config.historyEnabled && !model.managed.state.value.busy }
        compose.runOnIdle { model.managed.load("me") }
        compose.waitUntil(15000) { model.managed.state.value.me?.optString("role") == "admin" }
        compose.runOnIdle { model.page("server-prowlarr") }
        fun waitFor(text: String) {
            compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        fun SemanticsNodeInteraction.activate() {
            assertIsEnabled()
            if (tv) {
                performSemanticsAction(SemanticsActions.RequestFocus)
                assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            } else performClick()
        }
        waitFor(appText(DesignR.string.prowlarr_check_for_updates))
        compose.onNodeWithText(appText(DesignR.string.prowlarr_check_for_updates)).performScrollTo().activate()
        waitFor(appText(DesignR.string.prowlarr_start_update))
        compose.onNodeWithText(appText(DesignR.string.prowlarr_start_update)).performScrollTo().activate()
        waitFor(appText(DesignR.string.prowlarr_confirm_update, latest))
        val confirm = compose.onNode(hasText(appText(DesignR.string.prowlarr_start_update)) and hasAnyAncestor(isDialog()))
        confirm.assertIsNotEnabled()
        assertNull(update.get())
        compose.onNodeWithContentDescription(appText(DesignR.string.management_owner_password)).performTextInput("fixture-password")
        confirm.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitFor(appText(DesignR.string.prowlarr_updated, latest))
        val submitted = requireNotNull(update.get())
        assertEquals(latest, submitted.getString("version"))
        assertEquals("fixture-password", submitted.getString("adminPassword"))
        assertTrue(submitted.getBoolean("confirmed"))
        compose.onNodeWithText(appText(DesignR.string.management_installed_version, latest)).performScrollTo().assertIsDisplayed()
    }
}
