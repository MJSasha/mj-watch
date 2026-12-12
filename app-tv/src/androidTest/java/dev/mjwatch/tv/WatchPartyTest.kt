package dev.mjwatch.tv

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import dev.mjwatch.designsystem.WatchModel
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.io.File
import java.net.URL

class WatchPartyTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device get() = UiDevice.getInstance(instrumentation)
    private lateinit var host: ManagedApi
    private lateinit var invitationLink: String
    private lateinit var code: String

    @get:Rule(order = 0)
    val seed = object : ExternalResource() {
        override fun before() = runBlocking(Dispatchers.IO) {
            assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedManaged") == "true")
            fun boot() = JSONObject(URL("http://127.0.0.1:18444/bootstrap").readText())
            val account = boot()
            val config = Config(connectionMode = "managed", managedUrl = account.getString("url"),
                serverId = account.getString("serverId"), userId = account.getString("userId"), theme = "dark")
            val secrets = SecretStore(context)
            secrets.put("ca:${endpoint(config.managedUrl).origin()}", account.getString("ca"))
            ManagedApi(config, secrets).saveTokens(account)
            val hostSecrets = SecretStore(context)
            val invite = ManagedApi(config, secrets).authorized("admin/users", "POST",
                JSONObject().put("name", "Аня ${System.currentTimeMillis().toString().takeLast(5)}")).getString("invite")
            val joined = ManagedApi(config, secrets).request("auth/accept-invite", "POST",
                JSONObject().put("invite", invite).put("password", "correct-horse-battery").put("device", "Phone"))
            host = ManagedApi(config.copy(userId = joined.getString("userId")), hostSecrets).also { it.saveTokens(joined) }
            val handle = host.authorized("playback", "POST", JSONObject().put("requestId", java.util.UUID.randomUUID().toString())
                .put("magnet", "magnet:?xt=urn:btih:0123456789012345678901234567890123456789")).getString("id")
            code = host.authorized("watch-party", "POST", JSONObject().put("handle", handle)
                .put("title", "Тихая орбита").put("filename", "movie.mp4").put("positionMs", 2500)
                .put("file", 17).put("speed", 1)).getString("code")
            invitationLink = watchPartyInvitationLink(config.serverId, code)
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            Settings(context).save(config)
            Settings(context).destination("home")
        }
    }

    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @After fun closePlayer() = instrumentation.runOnMainSync { PlaybackActivity.stopActivePlayback() }

    @Test fun invitationOpensRoomAndRemoteControlCanResume() {
        ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java].page("settings") }
        val playbackTab = ui.onNode(hasText("Воспроизведение") and hasClickAction())
        playbackTab.performSemanticsAction(SemanticsActions.RequestFocus)
        playbackTab.assertIsSelected()
        ui.onNodeWithText("Предпочтительное качество").assertIsDisplayed()
        ui.onNodeWithText("Войти в комнату").assertDoesNotExist()
        capture("01-tv-settings")
        val activity = ui.activity
        val launchIntent = activity.intent
        try {
            instrumentation.runOnMainSync {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(invitationLink))
                    .setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            ui.waitUntil(18_000) { ui.onAllNodesWithText("Комната на паузе").fetchSemanticsNodes().isNotEmpty() }
            capture("03-tv-joined")
            val play = ui.onNodeWithContentDescription("Воспроизвести")
            play.performSemanticsAction(SemanticsActions.RequestFocus)
            device.pressDPadCenter()
            ui.waitUntil(8_000) {
                runBlocking(Dispatchers.IO) { host.authorized("watch-party/$code").getBoolean("playing") }
            }
        } finally {
            // ActivityScenario tracks the original activity by its launch intent.
            instrumentation.runOnMainSync { activity.intent = launchIntent }
        }
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        device.waitForIdle()
        val folder = File(context.getExternalFilesDir(null), "watch-party").apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(folder, "$name.png")))
    }
}
