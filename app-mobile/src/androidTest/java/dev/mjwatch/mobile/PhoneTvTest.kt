@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.mobile

import android.app.NotificationManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.playback.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import java.io.File
import java.util.regex.Pattern

class PhoneTvTest {
    @get:Rule(order=0)val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking<Unit> {
        Assume.assumeTrue("Isolated emulator fixture only",InstrumentationRegistry.getArguments().getString("isolatedRemote")=="true")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val response=JSONObject(java.net.URL("http://127.0.0.1:18444/bootstrap").readText())
        val config=Config(connectionMode="managed",managedUrl=response.getString("url"),serverId=response.getString("serverId"),userId=response.getString("userId"),metadataProvider="none",theme="dark")
        val secrets=SecretStore(context);secrets.put("ca:${endpoint(config.managedUrl).origin()}",response.getString("ca"));val api=ManagedApi(config,secrets);api.saveTokens(response)
        api.authorized("devices/${response.getString("deviceId")}","PATCH",JSONObject().put("name","Телефон"))
        Settings(context).save(config);Settings(context).destination("home");Settings(context).handleLegacyHistory()
        context.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        context.getSharedPreferences("playback-preferences", 0).edit().remove("suggest-tv").commit()
    }}
    @get:Rule(order=1)val compose=createAndroidComposeRule<MainActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val device get()=UiDevice.getInstance(instrumentation)
    private fun api()=runBlocking {ManagedApi(Settings(context).config.first(),SecretStore(context))}
    private fun snapshot(id:String,instance:String)=runBlocking(Dispatchers.IO){RemoteTarget.parse(api().authorized("remote/$id?instance=$instance"))}
    private fun waitFor(message:String,test:()->Boolean) {
        val until=System.currentTimeMillis()+25000
        while(System.currentTimeMillis()<until){if(test())return;Thread.sleep(200)}
        Assert.fail(message+"; remote="+RemotePlaybackService.state.value)
    }
    private fun proof(name:String) {
        compose.waitForIdle();instrumentation.waitForIdleSync();Thread.sleep(350)
        val dir=File(context.getExternalFilesDir(null),"phone-tv-proof").apply{mkdirs()}
        Assert.assertTrue(device.takeScreenshot(File(dir,"$name.png")))
        Assert.assertNull("Android displayed an ANR dialog; see $name.png",device.findObject(androidx.test.uiautomator.By.textContains("isn't responding")))
    }
    @Test fun backgroundNotificationControlsTheActualTv() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(15000){!model.state.value.initializing&&model.managed.state.value.syncedAt>0}
        val tv=runBlocking(Dispatchers.IO) {
            withTimeout(25000) {
                var receiver:ManagedDevice?
                do {
                    receiver=managedDevices(api().authorized("devices")).firstOrNull {it.name=="Гостиная"&&it.type=="tv"&&it.available}
                    if(receiver==null)delay(500)
                }while(receiver==null)
                receiver
            }
        }
        fun setSuggestions(enabled: Boolean) {
            compose.runOnIdle { model.page("settings") }
            compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-tv-suggestions"))
            val toggle = compose.onNodeWithTag("settings-tv-suggestions")
            if (enabled) toggle.assertIsOff() else toggle.assertIsOn()
            toggle.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
            if (enabled) toggle.assertIsOn() else toggle.assertIsOff()
            compose.runOnIdle { model.page("home") }
        }
        waitFor("Home offers a ready TV") {
            compose.onAllNodesWithTag("remote-tv-suggestion").fetchSemanticsNodes().isNotEmpty()
        }
        setSuggestions(false)
        compose.onNodeWithTag("remote-tv-suggestion").assertDoesNotExist()
        Assert.assertFalse(RemotePlaybackService.state.value.connected)
        setSuggestions(true)
        waitFor("Enabling suggestions restores the offer") {
            compose.onAllNodesWithTag("remote-tv-suggestion").fetchSemanticsNodes().isNotEmpty()
        }
        proof("16-tv-suggestion")
        if (compose.onAllNodesWithText("Выбрать экран").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("Выбрать экран").performClick()
            waitFor("Ready TV appears in the chooser") {
                compose.onAllNodesWithTag("target-${tv.id}").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("target-${tv.id}").performClick()
        } else {
            compose.onNodeWithTag("tv-header-button").performClick()
        }
        waitFor("TV connected"){RemotePlaybackService.state.value.canLaunch}
        Assert.assertEquals("Connecting does not start playback", "idle", snapshot(tv.id, RemotePlaybackService.state.value.target!!.instance).video.status)
        compose.runOnIdle {
            model.open(Release("demo:remote","Тихая орбита","fixture",magnet="magnet:?xt=urn:btih:0123456789012345678901234567890123456789"))
        }
        compose.onNodeWithTag("watch-on-tv").assertIsEnabled().performClick()
        compose.waitUntil(25000){compose.onAllNodesWithTag("file-17").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("file-17").performClick()
        compose.onNodeWithTag("file-continue").performClick()
        waitFor("TV first frame"){RemotePlaybackService.state.value.target?.video?.status=="playing"&&!RemotePlaybackService.state.value.busy}
        val target=RemotePlaybackService.state.value.target!!
        fun actual()=snapshot(tv.id,target.instance).video
        fun mediaButton(description:String)=device.wait(
            Until.findObject(By.pkg("com.android.systemui").desc(Pattern.compile(description,Pattern.CASE_INSENSITIVE))),7000
        ) ?: error("System media button absent: "+description)
        fun capture(name:String) {
            val dir=File(context.getExternalFilesDir(null),"phone-tv-proof").apply {mkdirs()}
            Assert.assertTrue(device.takeScreenshot(File(dir,"$name.png")))
        }
        fun sendNotificationAction(title:String) {
            val notifications=context.getSystemService(NotificationManager::class.java)
            var pending:android.app.PendingIntent?=null
            waitFor("Notification exposes $title") {
                pending=notifications.activeNotifications.singleOrNull {it.id==2601}
                    ?.notification?.actions?.singleOrNull {it.title.toString()==title}?.actionIntent
                pending!=null
            }
            pending!!.send()
        }
        try {
            compose.runOnIdle { model.page("home") }
            val header = compose.onNodeWithTag("tv-header-button")
            header.performClick()
            compose.onNodeWithTag("remote-tv-controls").assertIsDisplayed()
            proof("17-tv-header-controls")
            header.performClick()
            compose.onNodeWithTag("remote-tv-controls").assertDoesNotExist()
            Assert.assertEquals("Closing the menu leaves the current episode playing", "playing", actual().status)
            setSuggestions(false)
            header.assertIsDisplayed()
            Assert.assertEquals("Disabling suggestions leaves the current episode playing", "playing", actual().status)
            setSuggestions(true)
            device.pressHome()
            Assert.assertNotEquals(context.packageName,device.currentPackageName)
            device.openNotification()
            val pause=mediaButton(".*(pause|пауза).*")
            capture("13-shade-before-pause")
            pause.click()
            waitFor("Shade Pause reached ExoPlayer on TV"){actual().status=="paused"}
            val paused=actual().position
            Thread.sleep(1300)
            Assert.assertEquals("Actual paused position is frozen",paused,actual().position)
            val play=mediaButton("^(play|воспроизвести)$")
            capture("14-shade-after-pause")
            play.click()
            waitFor("Shade Play advanced ExoPlayer on TV"){actual().let {it.status=="playing"&&it.position>paused+400}}
            mediaButton(".*(pause|пауза).*")
            capture("15-shade-after-resume")
            java.net.URL("http://127.0.0.1:18445/tv-pause").readText()
            waitFor("TV local Pause still works"){actual().status=="paused"}
            mediaButton("^(play|воспроизвести)$")
            java.net.URL("http://127.0.0.1:18445/tv-play").readText()
            waitFor("TV local Play still works"){actual().status=="playing"}
            mediaButton(".*(pause|пауза).*")
            sendNotificationAction("Пауза")
            waitFor("Notification action Pause reached ExoPlayer on TV"){actual().status=="paused"}
            sendNotificationAction("Воспроизвести")
            waitFor("Notification action Play reached ExoPlayer on TV"){actual().status=="playing"}
            val controller = RemotePlaybackService.mediaController()!!
            fun hasAction(action: Long) = ((controller.playbackState?.actions ?: 0L) and action) != 0L
            waitFor("System controls offer only Next on the first episode") {
                hasAction(PlaybackState.ACTION_SKIP_TO_NEXT) && !hasAction(PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            }
            controller.transportControls.skipToNext()
            waitFor("Next starts the second episode on the TV and updates the system controls") {
                actual().let { it.contentId.endsWith(":18") && it.status == "playing" } &&
                    hasAction(PlaybackState.ACTION_SKIP_TO_PREVIOUS) && !hasAction(PlaybackState.ACTION_SKIP_TO_NEXT)
            }
            sendNotificationAction("Предыдущая серия")
            waitFor("Notification action Previous returns to the first episode") {
                actual().let { it.contentId.endsWith(":17") && it.status == "playing" } &&
                    hasAction(PlaybackState.ACTION_SKIP_TO_NEXT) && !hasAction(PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            }
            mediaButton(".*(pause|пауза).*")
            RemotePlaybackService.mediaController()!!.transportControls.stop()
            waitFor("Receiver is ready for the next test"){!actual().active}
        } finally {
            device.pressBack()
            RemotePlaybackService.disconnect(context)
        }
    }
    @Test fun headerRemoteKeepsTheCurrentTvSession() {
        lateinit var model: WatchModel
        compose.runOnIdle { model = ViewModelProvider(compose.activity)[WatchModel::class.java] }
        val header = compose.onNodeWithTag("tv-header-button")
        val panel = compose.onNodeWithTag("remote-tv-controls")
        val nav = compose.onNodeWithTag("bottom-navigation")
        val args = InstrumentationRegistry.getArguments()
        val largeFont = args.getString("largeFont") == "true"
        if (largeFont) {
            Assert.assertTrue(compose.activity.resources.configuration.fontScale >= 1.9f)
            Assert.assertFalse(android.animation.ValueAnimator.areAnimatorsEnabled())
        }
        val proofPrefix = if (largeFont) "large-font-" else "header-"
        fun capture(step: String) = proof(proofPrefix + step)
        val release = Release("demo:remote", "Тихая орбита", "fixture",
            magnet = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789")

        fun waitForText(text: String) {
            compose.waitUntil(20000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        val room = args.getString("receiverName") ?: "Гостиная"
        val tv = runBlocking(Dispatchers.IO) {
            withTimeout(25000) {
                var result: ManagedDevice?
                do {
                    result = managedDevices(api().authorized("devices")).firstOrNull { it.name == room && it.available }
                    if (result == null) delay(200)
                } while (result == null)
                result
            }
        }
        compose.waitUntil(20000) { compose.onAllNodesWithTag("remote-tv-suggestion").fetchSemanticsNodes().isNotEmpty() }
        capture("01-offer")
        compose.runOnIdle { model.open(release) }
        compose.onNodeWithTag("remote-tv-suggestion").assertIsDisplayed()
        capture("01-detail-offer")
        compose.runOnIdle { model.page("home") }
        if (args.getString("recordHeader") == "true") Thread.sleep(1800)
        val rightEdge = header.fetchSemanticsNode().boundsInRoot.right
        if (compose.onAllNodesWithText("Выбрать экран").fetchSemanticsNodes().isNotEmpty()) {
            header.performClick()
            compose.onNodeWithTag("target-${tv.id}").performClick()
        } else {
            header.performTouchInput {
                repeat(3) { click(); advanceEventTime(35) }
            }
        }
        waitFor("The idle TV connects") { RemotePlaybackService.state.value.canLaunch }
        val target = RemotePlaybackService.state.value.target!!
        fun actual() = snapshot(tv.id, target.instance).video
        Assert.assertEquals("idle", actual().status)
        val connectedBounds = header.fetchSemanticsNode().boundsInRoot
        Assert.assertEquals(rightEdge, connectedBounds.right, 1f)
        if (!largeFont && room == "Гостиная") {
            Assert.assertTrue("A short TV name keeps the status chip compact",
                connectedBounds.width / compose.activity.resources.displayMetrics.density < 155)
        }
        compose.onNodeWithTag("remote-tv-devices-menu").assertDoesNotExist()
        header.performClick()
        compose.onNodeWithTag("remote-tv-devices-menu").assertIsDisplayed()
        capture("02-connected-devices")
        device.pressBack()
        header.assertIsFocused()
        compose.onNodeWithTag("remote-tv-devices-menu").assertDoesNotExist()
        if (args.getString("recordHeader") == "true") Thread.sleep(3200)

        try {
            compose.runOnIdle { model.open(release) }
            compose.onNodeWithTag("watch-on-tv").performClick()
            val files = compose.onAllNodesWithTag("file-17")
            compose.waitUntil(25000) {
                RemotePlaybackService.state.value.target?.video?.active == true || files.fetchSemanticsNodes().isNotEmpty()
            }
            if (RemotePlaybackService.state.value.target?.video?.active != true) {
                compose.onNodeWithTag("file-17").performClick()
                compose.onNodeWithTag("file-continue").performClick()
            }
            waitFor("The actual TV plays the first episode") { actual().status == "playing" && !RemotePlaybackService.state.value.busy }
            val original = actual()
            Assert.assertEquals(1, original.season)
            Assert.assertEquals(1, original.episode)
            compose.runOnIdle { model.page("home") }
            val navBefore = nav.fetchSemanticsNode().boundsInRoot
            header.performClick()
            panel.assertIsDisplayed()
            header.performClick()
            panel.assertDoesNotExist()
            header.performClick()
            Assert.assertEquals(navBefore, nav.fetchSemanticsNode().boundsInRoot)
            compose.onNodeWithContentDescription("Предыдущая серия").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Следующая серия").assertIsEnabled()
            compose.onNodeWithContentDescription("Пауза").performClick()
            waitFor("Play/pause sends a command to the TV") { actual().status == "paused" && !RemotePlaybackService.state.value.busy }
            compose.onNodeWithContentDescription("Воспроизвести").performClick()
            waitFor("The remote resumes the same episode") { actual().status == "playing" && !RemotePlaybackService.state.value.busy }
            capture("03-home")
            compose.runOnIdle { model.page("search") }
            panel.assertIsDisplayed()
            capture("04-search")
            val series = Metadata("demo:series", release.title, null, "Демонстрационный сериал MJWatch.", kind = "tv")
            compose.runOnIdle { model.open(release, metadata = series) }
            panel.assertIsDisplayed()
            compose.onNodeWithText("О сериале").performClick()
            panel.assertDoesNotExist()
            compose.onNodeWithTag("detail-cast").performClick()
            panel.assertIsDisplayed()
            capture("05-detail")
            device.pressBack()
            compose.onNodeWithTag("detail-cast").assertIsFocused()
            panel.assertDoesNotExist()
            compose.onNodeWithTag("detail-cast").performClick()
            compose.onNodeWithTag("remote-tv-devices").performClick()
            compose.onNodeWithTag("remote-tv-devices-menu").assertIsDisplayed()
            capture("06-devices")
            compose.onNodeWithTag("remote-tv-disconnect").performClick()
            compose.onNodeWithText("Телефон отключён от ТВ").assertIsDisplayed()
            capture("07-disconnected")
            val beforeJoin = actual()
            Assert.assertEquals(original.session, beforeJoin.session)
            Assert.assertEquals("playing", beforeJoin.status)
            compose.runOnIdle { model.page("home") }
            waitForText("· играет")
            capture("08-join")
            compose.runOnIdle { model.page("search") }
            waitForText("· играет")
            capture("08-search-join")
            compose.runOnIdle { model.open(release, metadata = series) }
            waitForText("· играет")
            capture("08-detail-join")
            compose.onNodeWithTag("detail-cast").performClick()
            compose.onNodeWithTag("remote-tv-panel").assertDoesNotExist()
            waitFor("One tap rejoins without restarting TV playback") {
                RemotePlaybackService.state.value.target?.video?.session == original.session &&
                    RemotePlaybackService.state.value.canLaunch
            }
            Assert.assertTrue(actual().position >= beforeJoin.position)
            panel.assertDoesNotExist()
            compose.runOnIdle { model.page("home") }

            java.net.URL("http://127.0.0.1:18445/cut").readText()
            try {
                lateinit var transport: okhttp3.OkHttpClient
                compose.runOnIdle {
                    val service = RemotePlaybackService::class.java.getDeclaredField("current").apply { isAccessible = true }.get(null)
                    transport = (RemotePlaybackService::class.java.getDeclaredField("api").apply { isAccessible = true }.get(service) as ManagedApi).client
                }
                transport.dispatcher.cancelAll()
                transport.connectionPool.evictAll()
                waitFor("Phone loses the receiver connection") { !RemotePlaybackService.state.value.connected }
                compose.onNodeWithTag("remote-tv-lost").assertIsDisplayed()
                capture("09-lost")
            } finally {
                java.net.URL("http://127.0.0.1:18445/restore").readText()
            }
            compose.onNodeWithText("Повторить").performClick()
            waitFor("Retry reconnects to the original session") {
                RemotePlaybackService.state.value.canLaunch &&
                    RemotePlaybackService.state.value.target?.video?.session == original.session
            }
            capture("10-reconnected")
        } finally {
            RemotePlaybackService.mediaController()?.transportControls?.stop()
            waitFor("Receiver goes idle after test cleanup") { !actual().active }
            compose.runOnIdle { RemotePlaybackService.disconnect(context) }
        }
    }

    @Test fun realReceiverAndAndroidSystemSession() {
        lateinit var model:WatchModel
        compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(15000){!model.state.value.initializing&&model.managed.state.value.syncedAt>0}
        val tvs=runBlocking(Dispatchers.IO){withTimeout(25000){var rows:List<ManagedDevice>;do {rows=managedDevices(api().authorized("devices")).filter {it.type=="tv"&&it.available};if(rows.size<2)delay(500)}while(rows.size<2);rows}}
        val first=tvs.first {it.name=="Гостиная"};val second=tvs.first {it.name=="Спальня"}
        compose.runOnIdle {model.open(Release("demo:remote","Тихая орбита","fixture",magnet="magnet:?xt=urn:btih:0123456789012345678901234567890123456789"),metadata=Metadata("tmdb:movie:1","Тихая орбита",null,"История о встрече за пределами знакомого мира.",year=2026))}
        val cast=compose.onNodeWithTag("detail-cast").assertExists().fetchSemanticsNode().boundsInRoot
        val bookmark=compose.onNodeWithTag("detail-bookmark").fetchSemanticsNode().boundsInRoot
        val density=compose.activity.resources.displayMetrics.density
        Assert.assertTrue(cast.width/density>=48&&cast.height/density>=48)
        Assert.assertTrue(bookmark.width/density>=48&&bookmark.height/density>=48)
        Assert.assertTrue("Cast and bookmark are distinct touch targets", !bookmark.overlaps(cast))
        compose.onNodeWithTag("watch-on-tv").assertDoesNotExist()
        compose.runOnIdle {model.playRelease(model.state.value.selected!!,null,onTv=true);Assert.assertEquals("detail",model.state.value.page);Assert.assertFalse(model.state.value.busy)}
        compose.onNodeWithContentDescription("В «Буду смотреть»").performClick()
        compose.waitUntil(10000){model.library.value.any {it.id=="tmdb:movie:1"&&it.bookmarked}}
        proof("01-no-connection")
        compose.onNodeWithTag("detail-cast").performTouchInput {click()}
        compose.waitUntil(10000){compose.onAllNodesWithTag("target-${first.id}").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Где смотреть?").assertExists()
        proof("09-target-chooser")
        device.pressBack()
        compose.onNodeWithTag("detail-cast").assertIsFocused()
        Assert.assertNull(RemotePlaybackService.state.value.target)
        compose.onNodeWithTag("detail-cast").performTouchInput {click()}
        compose.waitUntil(10000){compose.onAllNodesWithTag("target-${first.id}").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("target-${first.id}").performClick()
        waitFor("Connection was acknowledged"){RemotePlaybackService.state.value.canLaunch}
        compose.onNodeWithText("Подключено").assertExists();proof("02-connected")
        compose.onNodeWithTag("watch-on-tv").assertIsEnabled().performClick()
        compose.waitUntil(25000){model.state.value.page=="files"||(!model.state.value.busy&&model.state.value.message.isNotBlank())}
        Assert.assertEquals("files",model.state.value.page)
        compose.waitUntil(5000){compose.onAllNodesWithTag("file-17").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("file-17").performClick()
        compose.onNodeWithTag("file-continue").performClick()
        waitFor("Receiver rendered the first frame"){RemotePlaybackService.state.value.target?.video?.status=="playing"}
        waitFor("Load completed"){!RemotePlaybackService.state.value.busy}
        Assert.assertFalse("Phone never opens its own video player",PlaybackActivity.hasActivePlayback())
        val target=RemotePlaybackService.state.value.target!!;var originalSession=target.video.session
        Assert.assertEquals(first.id,target.id);compose.onNodeWithTag("remote-status").assertExists();proof("03-playing-on-tv")
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
        val sessions=context.getSystemService(MediaSessionManager::class.java)
        waitFor("Android registered its active media card"){sessions.getActiveSessions(null).any {it.packageName==context.packageName}}
        val controller=sessions.getActiveSessions(null).single {it.packageName==context.packageName}
        Assert.assertEquals(MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE,controller.playbackInfo.playbackType)
        controller.transportControls.pause()
        waitFor("System pause reached the actual TV"){snapshot(first.id,target.instance).video.status=="paused"}
        controller.transportControls.seekTo(2000)
        waitFor("System seek reached the actual TV"){snapshot(first.id,target.instance).video.position in 1800..2500}
        val oldVolume=snapshot(first.id,target.instance).video.volume
        val newVolume=if(oldVolume>0)oldVolume-1 else 1
        controller.setVolumeTo(newVolume,0)
        waitFor("Volume changes on the TV"){snapshot(first.id,target.instance).video.volume==newVolume}
        waitFor("Foreground activity routes native keys to the remote session"){compose.activity.mediaController?.sessionToken==controller.sessionToken}
        waitFor("System volume reflects the acknowledged receiver value"){RemotePlaybackService.state.value.target?.video?.volume==newVolume&&!RemotePlaybackService.state.value.busy}
        val physicalVolume=if(newVolume>0)newVolume-1 else 1
        device.pressKeyCode(if(newVolume>0)android.view.KeyEvent.KEYCODE_VOLUME_DOWN else android.view.KeyEvent.KEYCODE_VOLUME_UP)
        waitFor("Phone volume keys adjust receiver volume $newVolume → $physicalVolume"){snapshot(first.id,target.instance).video.volume==physicalVolume}
        proof("12-system-remote-volume");Thread.sleep(3300)
        controller.transportControls.play()
        waitFor("System play reached the actual TV"){snapshot(first.id,target.instance).video.status=="playing"}
        waitFor("Android card reflects playing state"){controller.playbackState?.state==PlaybackState.STATE_PLAYING}
        device.openNotification();Thread.sleep(500);proof("04-android-media-controls");device.pressBack()
        java.net.URL("http://127.0.0.1:18445/tv-pause").readText()
        waitFor("TV remote pause reflected on the phone"){RemotePlaybackService.state.value.target?.video?.status=="paused"}
        java.net.URL("http://127.0.0.1:18445/tv-play").readText()
        waitFor("TV remote play reflected on the phone"){RemotePlaybackService.state.value.target?.video?.status=="playing"}
        java.net.URL("http://127.0.0.1:18445/cut").readText()
        // Removing an adb reverse listener leaves existing keep-alive sockets alive.
        // Drop only this controller's sockets, as a real network loss would do.
        lateinit var transport:okhttp3.OkHttpClient
        compose.runOnIdle {
            val service=RemotePlaybackService::class.java.getDeclaredField("current").apply {isAccessible=true}.get(null)
            transport=(RemotePlaybackService::class.java.getDeclaredField("api").apply {isAccessible=true}.get(service) as ManagedApi).client
        }
        runBlocking(Dispatchers.IO){transport.connectionPool.evictAll();transport.dispatcher.cancelAll()}
        waitFor("Broken transport closes the launch gate"){!RemotePlaybackService.state.value.connected}
        compose.onNodeWithTag("watch-on-tv").assertDoesNotExist()
        Assert.assertEquals("System panels leave the film open","detail",model.state.value.page)
        compose.waitUntil(5000){compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Повторить").assertExists();proof("08-connection-lost")
        val continuing=JSONObject(java.net.URL("http://127.0.0.1:18445/state?target=${first.id}&instance=${target.instance}").readText()).getJSONObject("state")
        Assert.assertEquals("TV keeps playing without the phone","playing",continuing.getString("status"))
        java.net.URL("http://127.0.0.1:18445/restore").readText()
        compose.onNodeWithText("Повторить").performClick()
        waitFor("Reconnect obtains receiver truth"){RemotePlaybackService.state.value.connected&&RemotePlaybackService.state.value.target?.video?.session==originalSession}

        device.pressHome();Thread.sleep(2200)
        Assert.assertEquals("Foreground service survives closed UI",PlaybackState.STATE_PLAYING,controller.playbackState!!.state)
        device.sleep();Thread.sleep(1500)
        Assert.assertEquals("Locked phone leaves TV playing","playing",snapshot(first.id,target.instance).video.status)
        device.wakeUp();device.pressMenu()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val handle=model.state.value.handle!!
        val same=RemoteMedia(handle.hash,17,"Тихая орбита","demo:remote","${handle.contentHash}:17")
        compose.runOnIdle {RemotePlaybackService.load(same)}
        waitFor("Repeated file attached"){!RemotePlaybackService.state.value.busy}
        Assert.assertEquals("Same file cannot restart",originalSession,snapshot(first.id,target.instance).video.session)
        JSONObject(java.net.URL("http://127.0.0.1:18445/second-controller?target=${first.id}&session=$originalSession").readText()).also {Assert.assertTrue(it.getBoolean("ok"))}
        Assert.assertEquals("A real second Android sender did not restart the TV",originalSession,snapshot(first.id,target.instance).video.session)
        // Replacement is explicit, and cancelling it keeps the current video intact.
        compose.runOnIdle {RemotePlaybackService.load(same.copy(fileId=18,contentId="${handle.contentHash}:18",title="Другое видео"))}
        compose.onNodeWithText("Заменить видео?").assertExists();proof("05-replacement")
        compose.onNodeWithText("Отмена").performClick()
        Assert.assertEquals(originalSession,snapshot(first.id,target.instance).video.session)
        compose.runOnIdle {RemotePlaybackService.load(same.copy(fileId=18,contentId="${handle.contentHash}:18",title="Другое видео"))}
        compose.onNodeWithText("Заменить").performClick()
        waitFor("Confirmed replacement reaches actual receiver") {
            RemotePlaybackService.state.value.target?.video?.let {it.status=="playing"&&it.session!=originalSession&&it.contentId=="${handle.contentHash}:18"}==true
        }
        waitFor("Replacement acknowledged"){!RemotePlaybackService.state.value.busy}
        originalSession=RemotePlaybackService.state.value.target!!.video.session
        compose.runOnIdle {RemotePlaybackService.connect(context,second.id)}
        waitFor("Second TV selected"){RemotePlaybackService.state.value.connected&&RemotePlaybackService.state.value.target?.id==second.id}
        Assert.assertEquals("Old TV keeps its video",originalSession,snapshot(first.id,target.instance).video.session)
        Assert.assertEquals("Selecting a TV never loads video","idle",RemotePlaybackService.state.value.target!!.video.status)
        compose.runOnIdle {RemotePlaybackService.load(same.copy(fileId=18,contentId="${handle.contentHash}:18",position=12000))}
        waitFor("Independent second TV starts at supplied saved position"){RemotePlaybackService.state.value.target?.video?.let {it.status=="playing"&&it.position>=12000}==true}
        Assert.assertEquals("First TV remains untouched",originalSession,snapshot(first.id,target.instance).video.session)
        compose.runOnIdle {RemotePlaybackService.disconnect(context)}
        Assert.assertEquals("Disconnecting phone leaves TV playing","playing",snapshot(first.id,target.instance).video.status)
        instrumentation.uiAutomation.dropShellPermissionIdentity()
    }
    @Test fun renameInUnifiedDevicesDialogAndLargeFont() {
        lateinit var model:WatchModel;compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java];model.page("managed-devices")}
        compose.waitUntil(15000){model.managed.state.value.data?.has("devices")==true&&!model.managed.state.value.busy}
        val rows=managedDevices(model.managed.state.value.data!!)
        val own=rows.first {it.id==model.managed.state.value.me!!.getString("deviceId")}
        compose.onNodeWithTag("device-menu-${own.id}").performScrollTo().performClick()
        compose.onNodeWithText("Переименовать").performClick()
        compose.onNodeWithTag("device-name").performTextReplacement("")
        compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        compose.onNodeWithTag("device-name").performTextReplacement("Планшет 😀")
        proof("06-rename-dialog")
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(10000){model.managed.state.value.data?.let {data->data.has("devices")&&managedDevices(data).any {it.id==own.id&&it.name=="Планшет 😀"}}==true}
        Assert.assertEquals("managed-devices",model.state.value.page)
        proof("07-unified-devices")
    }
}
