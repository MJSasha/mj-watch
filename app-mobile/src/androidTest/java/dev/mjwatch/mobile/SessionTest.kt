package dev.mjwatch.mobile

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.R as PlaybackR
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionTest {
 @get:Rule val compose = createEmptyComposeRule()

 @Test fun localPreferencesKeepTheServerPanelAndAccountObservation() = runBlocking {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app = instrumentation.targetContext.applicationContext as Application
    okhttp3.mockwebserver.MockWebServer().use { server ->
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                request.accountResponse() ?: okhttp3.mockwebserver.MockResponse().setResponseCode(404)
        }
        val config = server.startMjServer()
        val settings = Settings(app)
        settings.save(config)
        val store = ViewModelStore()
        lateinit var model: WatchModel
        instrumentation.runOnMainSync { model = WatchModel(app); store.put("test", model) }
        try {
            withTimeout(10_000) {
                while (model.state.value.config != config || model.managed.state.value.scope != config.scope) delay(20)
                instrumentation.runOnMainSync { model.managed.load("me") }
                while (model.managed.state.value.busy) delay(20)
                val initial = requireNotNull(model.managed.state.value.data)
                Assert.assertEquals(config.userId, initial.getString("userId"))
                val updated = config.copy(theme = "light", releaseSearchMode = ReleaseSearchMode.Strict)
                settings.save(updated)
                while (model.state.value.config != updated) delay(20)
                instrumentation.waitForIdleSync()
                Assert.assertSame(initial, model.managed.state.value.data)

                settings.save(Config(demo = true))
                while (!model.state.value.config.demo || model.managed.state.value.scope.isNotBlank()) delay(20)
                Assert.assertNull(model.managed.state.value.me)
                Assert.assertNull(model.managed.state.value.data)
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
        }
    }
 }

 @Test fun cancellationAndSecrets()=runBlocking {
    val i=InstrumentationRegistry.getInstrumentation(); val app=i.targetContext.applicationContext as Application
    Settings(app).save(Config(demo=true))
    val secret=SecretStore(app); secret.put("acceptance-sentinel","sentinel-only-for-test");Assert.assertEquals("sentinel-only-for-test",secret.get("acceptance-sentinel"))
    Assert.assertFalse(app.getSharedPreferences("credentials",0).all.values.any {it.toString().contains("sentinel-only-for-test")})
    Assert.assertEquals(0,app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    lateinit var model:WatchModel;val store=ViewModelStore()
    i.runOnMainSync {model=WatchModel(app);store.put("test",model)}
    withTimeout(5000) {while(!model.state.value.config.demo) delay(20)}
    i.runOnMainSync {model.open(DemoReleases.items.first());model.prepare();Assert.assertEquals("preparing",model.state.value.page);model.back()}
    delay(1000)
    Assert.assertEquals("releases",model.state.value.page);Assert.assertFalse(model.state.value.busy)
    Assert.assertNull(model.state.value.handle)
    i.runOnMainSync {store.clear()}
    Settings(app).save(Config(managedUrl="https://new.invalid"))
    ActivityScenario.launch<dev.mjwatch.playback.PlaybackActivity>(android.content.Intent(app,dev.mjwatch.playback.PlaybackActivity::class.java).putExtra("uri","https://old.invalid/video.mp4")).use {scenario->
        val connectionChanged = appText(PlaybackR.string.player_connection_changed)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(connectionChanged).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(connectionChanged).assertIsDisplayed()
        scenario.onActivity {Assert.assertFalse(it.firstFrameSeen)}
    }
    Unit

 }
}
