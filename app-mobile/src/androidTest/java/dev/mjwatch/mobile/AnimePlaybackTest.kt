package dev.mjwatch.mobile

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
import dev.mjwatch.playback.*
import java.io.File
import java.net.URL
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*

/** Opt in only on a disposable AVD paired with cmd/fixture in anime mode.
 * TMDB and accounts are isolated. Playlists, streams and decoding are real. */
class AnimePlaybackTest {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private val device get() = UiDevice.getInstance(instrument)
    private lateinit var api: ManagedApi
    private lateinit var model: WatchModel
    private fun control(path: String) = URL("http://127.0.0.1:18444/$path").readText()

    @get:Rule(order = 0) val seed = object : org.junit.rules.ExternalResource() {
        override fun before() = runBlocking<Unit> {
            Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("animeLive") == "true")
            val b = JSONObject(control("bootstrap"))
            check(b.getBoolean("animeFixture"))
            val c = Config(managedUrl = b.getString("url"), serverId = b.getString("serverId"), userId = b.getString("userId"), theme = "dark")
            val secrets = SecretStore(context)
            secrets.put("ca:${endpoint(c.managedUrl).origin()}", b.getString("ca"))
            api = ManagedApi(c, secrets)
            api.saveTokens(b)
            Settings(context).save(c)
            Settings(context).handleLegacyHistory()
            Settings(context).destination("home")
            context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
            control("anime/missing?enabled=0")
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Before fun ready() {
        ui.runOnIdle { model = ViewModelProvider(ui.activity)[WatchModel::class.java] }
        ui.waitUntil(25_000) { !model.state.value.initializing && model.managed.state.value.syncedAt > 0 }
    }

    private fun shot(name: String) {
        Thread.sleep(350)
        val dir = File(context.getExternalFilesDir(null), "anime-review").apply { mkdirs() }
        check(device.takeScreenshot(File(dir, "$name.png")))
    }

    private fun launch(id: String, title: String, remote: Boolean = false) {
        val item = Metadata(id, title, null, null, id.split(':')[1], animation = true, originalLanguage = "ja")
        ui.runOnIdle { model.metadata(item) }
        val watch = if (remote) hasTestTag("watch-on-tv") else hasTestTag("detail-watch") or hasTestTag("detail-resume")
        ui.waitUntil(15_000) { ui.onAllNodes(watch).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(watch).performClick()
    }

    private fun activity() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<PlaybackActivity>().firstOrNull()

    private fun playing(id: String, season: Int = 1): Player {
        var video: Player? = null
        ui.waitUntil(55_000) {
            ui.runOnUiThread {
                val current = activity() ?: return@runOnUiThread false
                check(current.intent.getStringExtra("releaseId") == "animetka:$id:$season")
                video = PlaybackActivity::class.java.getDeclaredField("player").apply { isAccessible = true }.get(current) as? Player
                current.firstFrameSeen && video?.playbackState == Player.STATE_READY
            }
        }
        return checkNotNull(video)
    }

    @Test fun realStreamsAndSwitches() {
        val id = InstrumentationRegistry.getArguments().getString("animeId") ?: "tmdb:tv:209867"
        val title = when (id) {
            "tmdb:tv:95479" -> "Магическая битва"
            "tmdb:movie:372058" -> "Твоё имя."
            else -> "Провожающая в последний путь Фрирен"
        }
        launch(id, title)
        val player = playing(id)
        ui.runOnUiThread { player.pause(); player.seekTo(55_000) }
        fun assertPaused() = ui.waitUntil(30_000) {
            ui.runOnUiThread { player.playbackState == Player.STATE_READY && !player.playWhenReady &&
                player.currentPosition in 54_000L..56_000L && activity()?.intent?.getIntExtra("fileId", 0) == 1 }
        }
        assertPaused()
        device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)got it|понятно"))), 2_000)?.click()
        shot("paused-${id.substringAfterLast(':')}")
        var selectedTid: String? = null
        if (id == "tmdb:tv:209867") {
            fun click(tag: String) {
                ui.waitUntil(8_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag(tag).performClick()
            }
            fun text(name: String) = checkNotNull(device.wait(Until.findObject(By.text(name)), 12_000)) { name }
            click("player-video")
            text("Качество").click()
            text("480p")
            shot("quality")
            text("480p").click()
            ui.waitUntil(25_000) { ui.runOnUiThread { player.videoSize.height == 480 } }
            assertPaused()
            click("player-audio")
            text("Звук")
            shot("voice")
            val old = ui.runOnUiThread { player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("tid") }
            val list = checkNotNull(device.wait(Until.findObject(By.clazz("android.widget.ListView")), 8000))
            val next = list.children.first { it.visibleBounds.height() > 70 && !it.isSelected && !it.isChecked }
            next.click()
            ui.waitUntil(25_000) { ui.runOnUiThread { player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("tid") != old } }
            assertPaused()
            selectedTid = ui.runOnUiThread { player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("tid") }
            Assert.assertNotNull(selectedTid)
            shot("switched")
        }
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
        ui.waitUntil(12_000) { model.state.value.page == "detail" && model.progress.value.any { it.releaseId == "animetka:$id:1" && it.positionMs > 50_000 } }
        shot("resume-${id.substringAfterLast(':')}")
        if (id != "tmdb:tv:209867") return
        ui.onNodeWithTag("detail-resume").performClick()
        val resumed = playing(id)
        Assert.assertTrue(ui.runOnUiThread { resumed.currentPosition >= 50_000 })
        Assert.assertEquals(selectedTid, ui.runOnUiThread { resumed.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("tid") })
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
        ui.waitUntil(10_000) { model.state.value.page == "detail" }
        control("anime/missing?enabled=1")
        try {
            ui.onNodeWithTag("detail-resume").performClick()
            ui.waitUntil(38_000) { ui.onAllNodesWithText("Другие источники").fetchSemanticsNodes().isNotEmpty() }
            shot("unavailable")
        } finally { control("anime/missing?enabled=0") }
        ui.onNodeWithText("Повторить").performClick()
        val retried = playing(id)
        Assert.assertTrue(ui.runOnUiThread { retried.currentPosition >= 50_000 })
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
    }

    private fun openSources(id: String, title: String) {
        ui.runOnIdle { model.metadata(Metadata(id, title, null, null, "tv", animation = true, originalLanguage = "ja")) }
        val tab = hasTestTag("detail-tab-releases") or hasTestTag("detail-sources")
        ui.waitUntil(15_000) { ui.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(tab).performClick()
    }

    private fun chooseFrierenSeasonTwo(remote: Boolean) {
        openSources("tmdb:tv:209867", "Провожающая в последний путь Фрирен")
        val second = hasTestTag("external-source-animetka") and hasText("Animetka · Сезон 2")
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("release-list").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("release-list").performScrollToIndex(1)
        ui.waitUntil(30_000) { ui.onAllNodes(second).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("release-list").performScrollToNode(second)
        ui.onNode(second).performClick().assertIsSelected()
        ui.onNodeWithTag("source-continue").assertTextEquals("Смотреть сезон 2")
        shot("frieren-season-2")
        ui.onNodeWithTag(if (remote) "source-continue-tv" else "source-continue").performClick()
    }

    @Test fun selectedSeasonStartsAndResumes() {
        val id = "tmdb:tv:209867"
        chooseFrierenSeasonTwo(false)
        val player = playing(id, 2)
        ui.runOnUiThread {
            Assert.assertEquals(1, activity()?.intent?.getIntExtra("fileId", 0))
            player.pause()
            player.seekTo(39_000)
        }
        ui.waitUntil(25_000) { ui.runOnUiThread { player.currentPosition >= 38_000 && player.playbackState == Player.STATE_READY } }
        shot("frieren-s2e1")
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
        ui.waitUntil(15_000) { model.state.value.page == "detail" && model.progress.value.any {
            it.releaseId == "animetka:$id:2" && it.fileId == 1 && it.positionMs >= 38_000
        } }
        ui.waitUntil(15_000) { ui.onAllNodesWithText("Смотреть сезон 2").fetchSemanticsNodes().isNotEmpty() }
        shot("frieren-return")
        ui.onNodeWithTag("source-continue").performClick()
        val resumed = playing(id, 2)
        Assert.assertTrue(ui.runOnUiThread { resumed.currentPosition >= 38_000 })
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
    }

    @Test fun mashleCrossesPartWithoutChangingSeason() {
        val id = "tmdb:tv:204832"
        ui.runOnIdle { model.metadata(Metadata(id, "Магия и мускулы", null, null, "tv", animation = true, originalLanguage = "ja")) }
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("episode-menu-1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("detail-episode-grid").performScrollToNode(hasTestTag("episode-menu-12"))
        ui.onNodeWithTag("episode-menu-12").performClick()
        ui.waitUntil(25_000) { ui.onAllNodesWithText("Онлайн и раздачи").fetchSemanticsNodes().isNotEmpty() }
        shot("mashle-menu-12")
        ui.onNodeWithTag("episode-sources").performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("external-source-animetka").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("external-source-animetka").performClick().assertIsSelected()
        ui.onNodeWithText("24 серии").assertIsDisplayed()
        ui.onNodeWithTag("source-continue").assertTextEquals("Смотреть")
        shot("mashle-source-12")
        ui.onNodeWithTag("source-continue").performClick()
        val player = playing(id)
        fun verify(n: Int) {
            ui.waitUntil(50_000) { ui.runOnUiThread {
                activity()?.intent?.getStringExtra("contentKey") == "animetka:$id:1|$n" &&
                    activity()?.firstFrameSeen == true && player.isPlaying && player.currentPosition > 3_000
            } }
            shot("mashle-s1e$n")
        }
        verify(12)
        device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)got it|понятно"))), 2_000)?.click()
        if (ui.onAllNodesWithTag("player-next-episode").fetchSemanticsNodes().isEmpty())
            device.click(device.displayWidth / 2, device.displayHeight / 2)
        ui.waitUntil(5_000) { ui.onAllNodesWithTag("player-next-episode").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("player-next-episode").performClick()
        verify(13)
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
        ui.waitUntil(15_000) { model.state.value.page == "detail" && model.progress.value.any {
            it.releaseId == "animetka:$id:1" && it.fileId == 13 && it.positionMs > 0
        } }
        Assert.assertEquals(1, libraryTitles(model.library.value, emptyMap()).count { it.key == id })
        shot("mashle-history")
    }

    @Test fun berserk1997ManualSource() {
        manualSource(Metadata("tmdb:tv:35935", "Берсерк", null, null, "tv", animation = true, originalLanguage = "ja"), 9, "berserk")
    }

    @Test fun nightmareTeacherManualSource() {
        manualSource(Metadata("tmdb:tv:67842", "Кошмарный учитель", null, null, "tv", originalLanguage = "ko"), 2, "dorama")
    }

    private fun manualSource(item: Metadata, episode: Int, label: String) {
        ui.runOnIdle { model.metadata(item) }
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("episode-menu-1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("detail-episode-grid").performScrollToNode(hasTestTag("episode-menu-$episode"))
        ui.onNodeWithTag("episode-menu-$episode").performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithText("Онлайн и раздачи").fetchSemanticsNodes().isNotEmpty() }
        shot("$label-episode-menu")
        ui.onNodeWithTag("episode-sources").performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("external-source-animetka").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("external-source-animetka").performClick().assertIsSelected()
        ui.onNodeWithText("Внешний источник").assertIsDisplayed()
        shot("$label-sources")
        ui.onNodeWithTag("source-continue").performClick()
        val player = playing(item.id)
        device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)got it|понятно"))), 2_000)?.click()
        val start = ui.runOnUiThread { player.currentPosition }
        ui.waitUntil(20_000) { ui.runOnUiThread { player.isPlaying && player.currentPosition >= start + 3_000 } }
        ui.runOnUiThread {
            player.pause()
            Assert.assertEquals(episode, activity()?.intent?.getIntExtra("fileId", 0))
        }
        ui.waitForIdle()
        if (ui.onAllNodesWithTag("player-video").fetchSemanticsNodes().isEmpty()) {
            device.click(device.displayWidth / 2, device.displayHeight / 2)
        }
        ui.waitUntil(5_000) { ui.onAllNodesWithTag("player-video").fetchSemanticsNodes().isNotEmpty() }
        shot("$label-player")
        ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
    }

    @Test fun remembersBerserkVoiceAcrossTitles() {
        val berserk = "tmdb:tv:35935"
        val other = "tmdb:tv:95479"
        fun tid(player: Player) = ui.runOnUiThread {
            player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("tid")
        }
        fun close() {
            ui.runOnUiThread { PlaybackActivity.stopActivePlayback() }
            ui.waitUntil(10_000) { model.state.value.page == "detail" && ui.runOnUiThread { activity() == null } }
        }
        launch(berserk, "Берсерк")
        val player = playing(berserk)
        val target = if (tid(player) == "933") "757" else "933"
        val voice = if (target == "933") "Amber" else "MC Entertainment"
        ui.runOnUiThread { player.pause() }
        device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("(?i)got it|понятно"))), 2_000)?.click()
        if (ui.onAllNodesWithTag("player-audio").fetchSemanticsNodes().isEmpty()) {
            device.click(device.displayWidth / 2, device.displayHeight / 2)
        }
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("player-audio").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("player-audio").performClick()
        checkNotNull(device.wait(Until.findObject(By.text(voice)), 10_000)).click()
        ui.waitUntil(25_000) { tid(player) == target && ui.runOnUiThread { player.playbackState == Player.STATE_READY } }
        close()
        launch(other, "Магическая битва")
        Assert.assertNotEquals(target, tid(playing(other)))
        close()
        launch(berserk, "Берсерк")
        val reopened = playing(berserk)
        Assert.assertEquals(target, tid(reopened))
        ui.runOnUiThread { reopened.pause() }
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("player-audio").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("player-audio").performClick()
        checkNotNull(device.wait(Until.findObject(By.text(voice)), 10_000))
        shot("berserk-voice-restored")
        device.pressBack()
        close()
    }

    @Test fun actualTvLoadsAndAdvances() {
        val tv = runBlocking(Dispatchers.IO) {
            managedDevices(api.authorized("devices")).first { it.type == "tv" && it.available }
        }
        ui.runOnIdle { RemotePlaybackService.connect(context, tv.id, tv.name, api.config.profileKey) }
        ui.waitUntil(20_000) { RemotePlaybackService.state.value.canLaunch }
        val season = if (InstrumentationRegistry.getArguments().getString("seasonTwo") == "true") 2 else 1
        if (season == 2) chooseFrierenSeasonTwo(true)
        else launch("tmdb:tv:209867", "Провожающая в последний путь Фрирен", true)
        fun video() = RemotePlaybackService.state.value.target?.video
        ui.waitUntil(50_000) { video()?.let { it.status == "playing" && it.episode == 1 && it.nextEpisode } == true }
        check(video()?.releaseId == "animetka:tmdb:tv:209867:$season")
        shot("remote")
        val controls = checkNotNull(RemotePlaybackService.mediaController()).transportControls
        controls.pause()
        ui.waitUntil(15_000) { video()?.status == "paused" }
        controls.skipToNext()
        ui.waitUntil(50_000) { video()?.let { it.episode == 2 && it.status in listOf("playing", "paused") } == true }
        shot("remote-next")
    }
}
