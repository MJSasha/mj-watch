package dev.mjwatch.mobile

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.io.File
import java.net.URL
import kotlin.math.abs

class WatchPartyTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device get() = UiDevice.getInstance(instrumentation)
    private lateinit var config: Config
    private lateinit var api: ManagedApi
    private lateinit var peer: ManagedApi

    @get:Rule(order = 0)
    val seed = object : ExternalResource() {
        override fun before() = runBlocking(Dispatchers.IO) {
            assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedManaged") == "true")
            val boot = JSONObject(URL("http://127.0.0.1:18444/bootstrap").readText())
            config = Config(connectionMode = "managed", managedUrl = boot.getString("url"),
                serverId = boot.getString("serverId"), userId = boot.getString("userId"), theme = "dark")
            val secrets = SecretStore(context)
            secrets.put("ca:${endpoint(config.managedUrl).origin()}", boot.getString("ca"))
            api = ManagedApi(config, secrets).also { it.saveTokens(boot) }
            val name = "Маша ${System.currentTimeMillis().toString().takeLast(5)}"
            val invite = api.authorized("admin/users", "POST", JSONObject().put("name", name)).getString("invite")
            val login = api.request("auth/accept-invite", "POST", JSONObject()
                .put("invite", invite).put("password", "correct-horse-battery").put("device", "TV"))
            peer = ManagedApi(config.copy(userId = login.getString("userId")), secrets).also { it.saveTokens(login) }
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            Settings(context).save(config)
            Settings(context).destination("home")
        }
    }

    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @After fun stop() = instrumentation.runOnMainSync { PlaybackActivity.stopActivePlayback() }

    @Test fun roomCreationJoiningAndSharedPauseOnRealManagedServer() {
        val handle = handle(api)
        instrumentation.runOnMainSync {
            ui.activity.startActivity(Intent(ui.activity, PlaybackActivity::class.java)
                .putExtra("uri", stream(handle)).putExtra("title", "Тихая орбита")
                .putExtra("path", "movie.mp4").putExtra("torrentHandle", handle).putExtra("fileId", 17))
        }
        waitForPlayer()
        instrumentation.runOnMainSync { activePlayer().pause() }
        capture("01-player")
        ui.onNodeWithContentDescription("Параметры видео").performClick()
        capture("02-video-settings")
        click("Совместный просмотр")
        capture("03-create-room")
        click("Создать комнату")
        val roomText = requireNotNull(device.wait(Until.findObject(By.textStartsWith("Код комнаты:")), 5_000)).text
        val code = roomText.filter { it in '0'..'9' }
        assertEquals(8, code.length)
        capture("04-room-code")
        val room = "watch-party/$code"
        runBlocking(Dispatchers.IO) { peer.authorized("watch-party/join", "POST", JSONObject().put("code", code)) }
        device.pressBack()
        device.pressBack()
        command(peer, room, "seek", "positionMs", 2500L)
        command(peer, room, "play", "playing", false)
        val peerName = runBlocking(Dispatchers.IO) { peer.authorized("me").getString("name") }
        assertEquals(peerName, state(api, room).getString("pausedBy"))
        ui.waitUntil(8_000) { ui.onAllNodesWithText("Пауза · $peerName").fetchSemanticsNodes().isNotEmpty() }
        ui.waitUntil(5_000) {
            var synced = false
            instrumentation.runOnMainSync { synced = abs(activePlayer().currentPosition - 2500) < 400 && !activePlayer().playWhenReady }
            synced
        }
        capture("05-peer-paused")
        val revision = state(peer, room).getLong("revision")
        Thread.sleep(1100)
        assertEquals("Do not echo remote pause or seek", revision, state(peer, room).getLong("revision"))
        ui.onNodeWithContentDescription("Воспроизвести").performClick()
        ui.waitUntil(5_000) { state(peer, room).getBoolean("playing") }
        assertEquals("", state(peer, room).getString("pausedBy"))
        assertTrue(state(peer, "$room?buffering=1").getBoolean("waitingForBuffer"))
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Комната ждёт загрузки видео").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(state(peer, "$room?buffering=0").getBoolean("playing"))
        instrumentation.runOnMainSync { PlaybackActivity.stopActivePlayback() }
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("home-list").fetchSemanticsNodes().isNotEmpty() }

        val invitation = runBlocking(Dispatchers.IO) {
            peer.authorized("watch-party", "POST", JSONObject().put("handle", handle(peer))
                .put("title", "Тихая орбита").put("filename", "movie.mp4").put("file", 17)
                .put("positionMs", 2500).put("speed", 1))
        }
        val newCode = invitation.getString("code")
        val newRoom = "watch-party/$newCode"
        ui.onNodeWithTag("watch-party-header").assertDoesNotExist()
        capture("06-home")
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
        ui.runOnIdle { model.page("settings") }
        ui.onNodeWithTag("settings-list").performScrollToNode(hasText("Предпочтительное качество"))
        ui.onNodeWithText("Войти в комнату").assertDoesNotExist()
        capture("07-playback-settings")
        ui.runOnIdle { model.page("home") }
        val activity = ui.activity
        val launchIntent = activity.intent
        fun openLink(serverId: String) {
            instrumentation.runOnMainSync {
                activity.startActivity(Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse(watchPartyInvitationLink(serverId, newCode)))
                    .setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
        try {
            openLink("A".repeat(43))
            ui.waitUntil(8_000) { ui.onAllNodesWithText(
                "Войдите в аккаунт на сервере, где открыта комната, и снова нажмите ссылку."
            ).fetchSemanticsNodes().isNotEmpty() }
            val stallControl = URL("http://127.0.0.1:18444/stream-stall")
            runBlocking(Dispatchers.IO) {
                val arm = stallControl.openConnection() as java.net.HttpURLConnection
                try {
                    arm.requestMethod = "POST"
                    assertEquals("1", arm.inputStream.bufferedReader().use { it.readText() })
                } finally { arm.disconnect() }
            }
            openLink(config.serverId)
            waitForPlayer(35_000)
            assertEquals("The stalled upstream request was cancelled", "3",
                runBlocking(Dispatchers.IO) { stallControl.readText() })
            ui.waitUntil(8_000) { ui.onAllNodesWithText("Комната на паузе").fetchSemanticsNodes().isNotEmpty() }
            capture("09-joined")
            ui.onNodeWithContentDescription("Воспроизвести").performClick()
            ui.waitUntil(5_000) { state(peer, newRoom).getBoolean("playing") }
            instrumentation.runOnMainSync { activePlayer().pause() }
            ui.waitUntil(5_000) { state(peer, newRoom).optString("pausedBy") == "owner" }
            capture("10-you-paused")
            runBlocking(Dispatchers.IO) { peer.authorized(newRoom, "DELETE") }
            waitText("Комната закрыта или связь с ней потеряна.")
            capture("11-room-ended")
            click("Вернуться из плеера")
            ui.waitUntil(8_000) { ui.onNodeWithTag("home-list").isDisplayed() }
        } finally {
            // ActivityScenario identifies the original activity by its launch intent.
            instrumentation.runOnMainSync { activity.intent = launchIntent }
        }
    }

    private fun waitForPlayer(timeoutMs: Long = 20_000) {
        ui.waitUntil(timeoutMs) {
            var ready = false
            instrumentation.runOnMainSync { ready = active()?.firstFrameSeen == true }
            ready
        }
    }

    private fun active() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<PlaybackActivity>().firstOrNull()

    private fun activePlayer() = PlaybackActivity::class.java.getDeclaredField("player")
        .apply { isAccessible = true }.get(requireNotNull(active())) as Player

    private fun click(text: String) = waitText(text).click()

    private fun waitText(text: String) = requireNotNull(device.wait(Until.findObject(By.text(text)), 8_000)) { text }

    private fun capture(name: String) {
        ui.waitForIdle()
        device.waitForIdle(700)
        val evidence = InstrumentationRegistry.getArguments().getString("partyEvidence") ?: "watch-party"
        val folder = File(context.getExternalFilesDir(null), evidence).apply { mkdirs() }
        assertTrue(device.takeScreenshot(File(folder, "$name.png")))
    }

    private fun handle(client: ManagedApi): String = runBlocking(Dispatchers.IO) {
        client.authorized("playback", "POST", JSONObject().put("requestId", java.util.UUID.randomUUID().toString())
            .put("magnet", "magnet:?xt=urn:btih:0123456789012345678901234567890123456789")).getString("id")
    }

    private fun stream(handle: String) = "${config.managedUrl}/api/v1/playback/$handle/stream?file=17"

    private fun command(client: ManagedApi, path: String, action: String, key: String, value: Any) =
        runBlocking(Dispatchers.IO) { client.authorized(path, "PATCH", JSONObject().put("action", action).put(key, value)) }

    private fun state(client: ManagedApi, path: String) = runBlocking(Dispatchers.IO) { client.authorized(path) }
}
