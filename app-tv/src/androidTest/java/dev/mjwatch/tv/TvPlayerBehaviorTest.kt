@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.tv

import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import dev.mjwatch.playback.PlaybackQueue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.*

/** Installed TV APK + ExoPlayer + bundled real MP4. No user devices or mouse input. */
class TvPlayerBehaviorTest {
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=instrumentation.targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        c.getSharedPreferences("playback-preferences",0).edit().clear().putBoolean("auto-next",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true));Settings(c).destination("home")
    }}
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    private fun activity():PlaybackActivity?=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull()
    private fun field(a:PlaybackActivity,name:String):Any?=PlaybackActivity::class.java.getDeclaredField(name).apply {isAccessible=true}.get(a)
    private fun key(code:Int) {
        val dpadKey = when(code) {
            KeyEvent.KEYCODE_DPAD_UP -> Key.DirectionUp
            KeyEvent.KEYCODE_DPAD_DOWN -> Key.DirectionDown
            KeyEvent.KEYCODE_DPAD_LEFT -> Key.DirectionLeft
            KeyEvent.KEYCODE_DPAD_RIGHT -> Key.DirectionRight
            KeyEvent.KEYCODE_DPAD_CENTER -> Key.DirectionCenter
            else -> null
        }
        var playerOwnsInput=false
        // Compose focus returns before Android finishes transferring input from a closing dialog.
        compose.waitUntil(5000) {
            val composeDialog=compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
            var focused=false
            instrumentation.runOnMainSync {activity()?.let {a ->
                val dialog=field(a,"panel") as? android.app.AlertDialog
                playerOwnsInput=dialog==null&&!composeDialog
                focused=when {
                    dialog!=null -> dialog.window?.decorView?.hasWindowFocus()==true
                    composeDialog -> android.os.Build.VERSION.SDK_INT<29||android.view.inspector.WindowInspector.getGlobalWindowViews().any {it!==a.window.decorView&&it.hasWindowFocus()}
                    else -> a.window.decorView.hasWindowFocus()
                }
            }}
            focused
        }
        // Send D-pad events to the Compose window that owns focus.
        if(dpadKey!=null&&playerOwnsInput) compose.onRoot().performKeyInput {pressKey(dpadKey)}
        else instrumentation.sendKeyDownUpSync(code)
        compose.waitForIdle()
    }
    private fun focus(node:SemanticsNodeInteraction) {
        // Android may still own the dismissed dialog's window after Compose becomes idle.
        compose.waitUntil(5000) {
            var focused=false
            instrumentation.runOnMainSync {activity()?.let {focused=field(it,"panel")==null&&it.window.decorView.hasWindowFocus()}}
            focused
        }
        // Evidence capture can outlast the chrome's inactivity timeout. Down wakes it
        // without changing playback, and gives the target a fresh interaction window.
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitUntil(5000) {runCatching {node.assertIsDisplayed();true}.getOrDefault(false)}
        node.performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitUntil(5000) {runCatching {node.assertIsFocused();true}.getOrDefault(false)}
        instrumentation.waitForIdleSync()
    }
    private fun hideControlsFromPlay() {
        key(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitUntil(5000) {runCatching {compose.onNodeWithTag("player-timeline").assertIsFocused();true}.getOrDefault(false)}
        key(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
    }
    private fun awaitReady(a:PlaybackActivity) {
        compose.waitUntil(10000) {
            var ready=false
            instrumentation.runOnMainSync {ready=(field(a,"player") as Player).playbackState==Player.STATE_READY}
            ready&&compose.onAllNodesWithTag("playback-status").fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
    }
    private fun launch(series:Boolean=false,title:String="TV remote regression",label:String="1.mp4",episodeCount:Int=if(series) 2 else 1,
        configureIntent:Intent.()->Unit={}):PlaybackActivity {
        val c=instrumentation.targetContext
        val queue=(1..episodeCount).map {PlaybackEpisode("asset:///demo.mp4",if(series&&it>1)"$it.mp4" else label,it)}
        c.startActivity(Intent(c,PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("uri",queue.first().uri).putExtra("title",title).putExtra("mobile",false).putExtra("path",queue.first().path).putExtra("fileId",1).putExtra("episodes",PlaybackEpisode.encode(queue)).apply(configureIntent))
        var a:PlaybackActivity?=null
        compose.waitUntil(20000) {instrumentation.runOnMainSync {a=activity()?.takeIf {it.firstFrameSeen}};a!=null}
        instrumentation.runOnMainSync {(field(a!!,"player") as Player).apply {pause();seekTo(2000)}}
        awaitReady(a!!)
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isNotEmpty()}
        return a!!
    }
    private fun selectDialog(index:Int) {
        lateinit var dialog:android.app.AlertDialog
        instrumentation.runOnMainSync {dialog=field(activity()!!,"panel") as android.app.AlertDialog;dialog.listView.requestFocus()}
        var selected=-1
        instrumentation.runOnMainSync {selected=dialog.listView.selectedItemPosition}
        repeat(20) {
            if(selected==index)return@repeat
            key(if(selected<index)KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
            instrumentation.runOnMainSync {selected=dialog.listView.selectedItemPosition}
        }
        Assert.assertEquals(index,selected)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
    }
    @After fun cleanup() {
        instrumentation.runOnMainSync { PlaybackActivity.stopActivePlayback() }
        instrumentation.waitForIdleSync()
    }
    @Test fun episodeStartsFromBeginningWhenInitialPositionIsPastTheEnd() {
        val context=instrumentation.targetContext
        context.startActivity(Intent(context,PlaybackActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("uri","asset:///demo.mp4")
            .putExtra("path","Show.S03E08.mp4")
            .putExtra("fileId",8)
            .putExtra("mobile",false)
            .putExtra("remotePosition",120_000L))
        var snapshot="Player activity did not start"
        try {
            compose.waitUntil("Restart the decoder after an out-of-range initial position", 30_000) {
                var playingFromStart=false
                instrumentation.runOnMainSync {
                    activity()?.let { current ->
                        val player=field(current,"player") as? Player ?: return@let
                        snapshot="frame=${current.firstFrameSeen}, state=${player.playbackState}, position=${player.currentPosition}, duration=${player.duration}, error=${player.playerError}"
                        playingFromStart=current.firstFrameSeen && player.playbackState==Player.STATE_READY &&
                            player.currentPosition in 0L..5_000L
                    }
                }
                playingFromStart
            }
        } catch(e:ComposeTimeoutException) {
            throw AssertionError(snapshot,e)
        }
        compose.onNodeWithText("Просмотр завершён").assertDoesNotExist()
    }

    @Test fun remoteOnlyWalkthroughKeepsFocusAcrossTracksAndNestedVideoPanels() {
        launch(series=true,title="Тихая орбита",label="Сезон 1 · Серия 4")
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-prompt").fetchSemanticsNodes().isNotEmpty()}
        val folder=java.io.File(instrumentation.targetContext.getExternalFilesDir(null),"remote-audit/"+
            InstrumentationRegistry.getArguments().getString("evidenceDir","before")).apply {mkdirs()}
        fun capture(name: String) {
            compose.waitForIdle()
            val image = instrumentation.uiAutomation.takeScreenshot()
            try {
                java.io.File(folder, "$name.png").outputStream().use {
                    Assert.assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                image.recycle()
            }
        }
        fun focused(tag:String) {try {compose.waitUntil("Focus on $tag", 5000) {runCatching {compose.onNodeWithTag(tag).assertIsFocused();true}.getOrDefault(false)}}
            catch(error:Throwable) {capture("failure-$tag");java.io.File(folder,"failure.txt").writeText(compose.onRoot().printToString());throw error}}
        fun focusHeaderTracks() {
            key(KeyEvent.KEYCODE_DPAD_UP);focused("player-back")
            key(KeyEvent.KEYCODE_DPAD_RIGHT);focused("player-episodes")
            key(KeyEvent.KEYCODE_DPAD_RIGHT);focused("player-tracks")
        }
        capture("00-prompt")
        key(KeyEvent.KEYCODE_BACK)
        focused("player-play");capture("01-play")
        hideControlsFromPlay()
        focusHeaderTracks();capture("02-tracks-button")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        capture("03-tracks-open")
        instrumentation.runOnMainSync {
            val panel = field(activity()!!, "panel") as android.app.AlertDialog
            Assert.assertNotNull(panel.findViewById<View>(dev.mjwatch.playback.R.id.playback_menu_appearance))
        }
        key(KeyEvent.KEYCODE_BACK);focused("player-tracks")
        key(KeyEvent.KEYCODE_DPAD_RIGHT);focused("player-audio")
        key(KeyEvent.KEYCODE_DPAD_CENTER);capture("04-audio-row")
        key(KeyEvent.KEYCODE_BACK);focused("player-audio")
        capture("05-tracks-return")
        key(KeyEvent.KEYCODE_DPAD_RIGHT);focused("player-video")
        key(KeyEvent.KEYCODE_DPAD_CENTER);capture("06-video-panel")
        selectDialog(0);capture("07-speed-panel")
        key(KeyEvent.KEYCODE_BACK)
        instrumentation.runOnMainSync {
            val panel=field(activity()!!,"panel") as android.app.AlertDialog
            Assert.assertEquals("Скорость",panel.listView.selectedItem)
        }
        key(KeyEvent.KEYCODE_BACK);focused("player-video");capture("08-video-return")
        key(KeyEvent.KEYCODE_DPAD_DOWN);focused("player-play")
        key(KeyEvent.KEYCODE_DPAD_UP);focused("player-timeline");capture("09a-timeline-focused")
        key(KeyEvent.KEYCODE_DPAD_RIGHT);capture("09-seek-preview")
        key(KeyEvent.KEYCODE_BACK);focused("player-timeline")
        key(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-play").fetchSemanticsNodes().isEmpty()}
        focusHeaderTracks()
        key(KeyEvent.KEYCODE_DPAD_CENTER);capture("10-tracks-reopened")
        key(KeyEvent.KEYCODE_BACK);focused("player-tracks")
        capture("11-tracks-return")
        key(KeyEvent.KEYCODE_DPAD_DOWN);focused("player-play")
    }
    @Test fun remotePreviewModalFocusHiddenControlsAndSingleBackExitWithRealVideo() {
        val a=launch();val player=field(a,"player") as Player
        focus(compose.onNodeWithTag("player-play"))
        key(KeyEvent.KEYCODE_DPAD_UP);compose.onNodeWithTag("player-timeline").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        instrumentation.runOnMainSync {Assert.assertEquals(2000L,player.currentPosition)}
        key(KeyEvent.KEYCODE_BACK)
        instrumentation.runOnMainSync {Assert.assertSame(a,activity());Assert.assertEquals(2000L,player.currentPosition)}
        key(KeyEvent.KEYCODE_DPAD_LEFT);key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.runOnMainSync {Assert.assertEquals(0L,player.currentPosition)}
        awaitReady(a)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        focus(compose.onNodeWithTag("player-tracks"))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        val outside = IntArray(2)
        instrumentation.runOnMainSync {
            val dialog = field(a, "panel") as android.app.AlertDialog
            val window = checkNotNull(dialog.window)
            val sheet = window.findViewById<View>(dev.mjwatch.playback.R.id.playback_menu_sheet)
            val playerView = a.window.decorView
            val sheetLocation = IntArray(2).also(sheet::getLocationOnScreen)
            val playerLocation = IntArray(2).also(playerView::getLocationOnScreen)
            Assert.assertEquals("Sheet host uses the full viewport", playerView.width, window.decorView.width)
            Assert.assertTrue("Only the right side is covered", sheetLocation[0] > playerLocation[0])
            val density = playerView.resources.displayMetrics.density
            val right = (12 * density + .5f).toInt()
            val vertical = (10 * density + .5f).toInt()
            Assert.assertEquals("Sheet right edge", playerLocation[0] + playerView.width - right, sheetLocation[0] + sheet.width)
            Assert.assertEquals("Sheet top edge", playerLocation[1] + vertical, sheetLocation[1])
            Assert.assertEquals("Sheet bottom edge", playerLocation[1] + playerView.height - vertical, sheetLocation[1] + sheet.height)
            outside[0] = (playerLocation[0] + sheetLocation[0]) / 2
            outside[1] = playerLocation[1] + playerView.height / 2
        }
        Assert.assertTrue(UiDevice.getInstance(instrumentation).click(outside[0], outside[1]))
        compose.waitUntil(5000) {runCatching {compose.onNodeWithTag("player-tracks").assertIsFocused();true}.getOrDefault(false)}
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(5000) {
            var showing = false
            instrumentation.runOnMainSync {showing = (field(a, "panel") as? android.app.AlertDialog)?.isShowing == true}
            showing
        }
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000) {runCatching {compose.onNodeWithTag("player-tracks").assertIsFocused();true}.getOrDefault(false)}
        key(KeyEvent.KEYCODE_DPAD_DOWN);compose.onNodeWithTag("player-play").assertIsFocused()
        hideControlsFromPlay()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag("player-play").assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_UP);compose.onNodeWithTag("player-back").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN);compose.onNodeWithTag("player-play").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil("A single Back finishes playback and resumes the main activity", 10_000) {
            var returned = false
            instrumentation.runOnMainSync {
                returned = (a.isFinishing || a.isDestroyed) &&
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .any { it is MainActivity && it.hasWindowFocus() }
            }
            returned
        }
        compose.waitUntilAtLeastOneExists(hasTestTag("app-content"), 5_000)
    }
    private fun withSystemController(block:(MediaController)->Unit) {
        val context=instrumentation.targetContext
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
        try {
            val manager=context.getSystemService(MediaSessionManager::class.java)
            var controller:MediaController?=null
            compose.waitUntil(5000) {
                controller=manager.getActiveSessions(null).firstOrNull {it.packageName==context.packageName && it.playbackState!=null}
                controller!=null
            }
            block(controller!!)
        } finally {instrumentation.uiAutomation.dropShellPermissionIdentity()}
    }
    @Test fun systemNextPlaysTheFollowingEpisodeAndDisappearsAtTheEnd() {
        val a=launch(series=true,episodeCount=3)
        withSystemController {controller->
            for(file in 2..3) {
                compose.waitUntil(5000) {checkNotNull(controller.playbackState).actions and PlaybackState.ACTION_SKIP_TO_NEXT!=0L}
                controller.transportControls.skipToNext()
                compose.waitUntil(10000) {
                    var playing=false
                    instrumentation.runOnMainSync {playing=a.intent.getIntExtra("fileId",0)==file && a.firstFrameSeen}
                    playing
                }
            }
            compose.waitUntil(5000) {checkNotNull(controller.playbackState).actions and PlaybackState.ACTION_SKIP_TO_NEXT==0L}
            controller.transportControls.skipToNext()
            instrumentation.waitForIdleSync()
            Assert.assertEquals(3,a.intent.getIntExtra("fileId",0))
        }
    }
    @Test fun systemNextIsUnavailableForStandaloneFilm() {
        val a=launch()
        withSystemController {controller->
            Assert.assertEquals(0L,checkNotNull(controller.playbackState).actions and PlaybackState.ACTION_SKIP_TO_NEXT)
            controller.transportControls.skipToNext()
            instrumentation.waitForIdleSync()
            Assert.assertEquals(1,a.intent.getIntExtra("fileId",0))
        }
    }
    @Test fun hardwareEpisodeChangeIsSingleAndRecreationPreservesPausePositionAndSpeed() {
        var a=launch(true) {
            putExtra("segmentSeason",2)
            putExtra("segmentEpisode",1)
            putExtra(PlaybackActivity.EXTRA_SEGMENT_QUEUE_SEASON,2)
        }
        // The ten-second fixture is inside the final section immediately; dismiss its offer.
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-prompt").fetchSemanticsNodes().isNotEmpty()}
        key(KeyEvent.KEYCODE_BACK)
        key(KeyEvent.KEYCODE_MEDIA_NEXT)
        compose.waitUntil(10000) {var loaded=false;instrumentation.runOnMainSync {activity()?.let {a=it;loaded=field(it,"fileId")==2&&it.firstFrameSeen}};loaded}
        instrumentation.runOnMainSync {(field(a,"player") as Player).apply {pause();seekTo(3000);setPlaybackSpeed(1.5f)};a.recreate()}
        compose.waitUntil(10000) {var loaded=false;instrumentation.runOnMainSync {activity()?.let {a=it;loaded=it.firstFrameSeen}};loaded}
        instrumentation.runOnMainSync {
            val p=field(a,"player") as Player
            Assert.assertEquals(2,field(a,"fileId"))
            Assert.assertFalse(p.playWhenReady)
            Assert.assertEquals(3000L,p.currentPosition)
            Assert.assertEquals(1.5f,p.playbackParameters.speed,0f)
            Assert.assertEquals(2,a.intent.getIntExtra(PlaybackActivity.EXTRA_SEGMENT_QUEUE_SEASON,-1))
            Assert.assertFalse(a.intent.hasExtra("segmentSeason"))
            Assert.assertFalse(a.intent.hasExtra("segmentEpisode"))
        }
        key(KeyEvent.KEYCODE_MEDIA_NEXT)
        instrumentation.runOnMainSync {Assert.assertEquals(2,field(a,"fileId"))}
    }
    @Test fun changingAudioSpeedAndFitKeepsPausedPosition() {
        val a=launch();val player=field(a,"player") as Player
        fun videoMenu() {
            focus(compose.onNodeWithTag("player-video"))
            key(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        videoMenu()
        instrumentation.runOnMainSync {
            val rows=(field(a,"panel") as android.app.AlertDialog).listView.adapter
            Assert.assertFalse((0 until rows.count).any {rows.getItem(it).toString()=="Качество"})
            Assert.assertEquals(2000L,player.currentPosition);Assert.assertFalse(player.playWhenReady)
        }
        selectDialog(0);selectDialog(4)
        videoMenu();selectDialog(1);selectDialog(1)
        focus(compose.onNodeWithTag("player-audio"))
        key(KeyEvent.KEYCODE_DPAD_CENTER);selectDialog(0)
        instrumentation.runOnMainSync {
            Assert.assertEquals(2000L,player.currentPosition);Assert.assertFalse(player.playWhenReady)
            Assert.assertEquals(1.5f,player.playbackParameters.speed,0f)
        }
        focus(compose.onNodeWithTag("player-play"))
        hideControlsFromPlay();key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000) {var gone=false;instrumentation.runOnMainSync {gone=activity()==null};gone}
    }

    @Test fun styledPlaybackMenusKeepDpadFocusAndSaveSkipSettings() {
        val activity=launch()
        focus(compose.onNodeWithTag("player-video"))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.runOnMainSync {
            val dialog=field(activity,"panel") as android.app.AlertDialog
            val list=dialog.listView
            Assert.assertEquals("Скорость",list.adapter.getItem(0))
            val row=list.adapter.getView(0,null,list) as android.view.ViewGroup
            Assert.assertNotNull((row.getChildAt(0) as android.widget.ImageView).drawable)
        }
        selectDialog(3)
        val preferences=activity.getSharedPreferences("playback-preferences",0)
        fun assertRows(vararg labels:String) {
            instrumentation.runOnMainSync {
                val rows=(field(activity,"panel") as android.app.AlertDialog).listView.adapter
                Assert.assertEquals(labels.toList(),(0 until rows.count).map {rows.getItem(it).toString()})
            }
        }
        val skipRows=arrayOf("Начало автопропуска","Время отсчёта","Опенинг","В предыдущих сериях","Титры","Анонс следующей серии")
        assertRows(*skipRows)
        selectDialog(0)
        assertRows("За 5 секунд до метки","В момент метки","Отключить")
        selectDialog(2)
        Assert.assertEquals("OFF",preferences.getString("auto-skip-start",null))
        assertRows(*skipRows)
        selectDialog(1)
        assertRows("5 с","10 с","15 с","Нет, пропускать сразу")
        selectDialog(1)
        Assert.assertEquals(10,preferences.getInt("auto-skip-seconds",0))
        assertRows(*skipRows)
        lateinit var skipPanel:android.app.AlertDialog
        instrumentation.runOnMainSync {skipPanel=field(activity,"panel") as android.app.AlertDialog}
        selectDialog(2)
        instrumentation.runOnMainSync {
            Assert.assertSame(skipPanel,field(activity,"panel"))
            Assert.assertFalse(preferences.getBoolean("skip-segment-intro",true))
        }
        key(KeyEvent.KEYCODE_BACK)
        assertRows("Скорость","Масштаб","Автопереход","Пропуск фрагментов","Буфер")
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000) {
            runCatching {compose.onNodeWithTag("player-video").assertIsFocused();true}.getOrDefault(false)
        }
    }

    private fun evidence(name: String) {
        compose.waitForIdle()
        android.os.SystemClock.sleep(300)
        val folder = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "player-states").apply { mkdirs() }
        val image = instrumentation.uiAutomation.takeScreenshot()
        java.io.File(folder, "$name.png").outputStream().use {
            Assert.assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        image.recycle()
    }

    @Test fun panelShadeCoversTheVideoEvenWhenTvInsetsTheDialog() {
        val activity = launch(series = true)
        val back = KeyEvent.KEYCODE_BACK
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        key(back) // Dismiss the next-episode offer.
        // Use a solid frame to measure the actual composited shade at all four edges.
        instrumentation.runOnMainSync {
            val controls = field(activity, "overlay") as View
            val root = controls.parent as android.view.ViewGroup
            val white = View(activity).apply { setBackgroundColor(android.graphics.Color.WHITE) }
            root.addView(white, root.indexOfChild(controls), android.widget.FrameLayout.LayoutParams(-1, -1))
        }

        fun checkFrame(name: String, verify: (android.graphics.Bitmap) -> Unit) {
            evidence(name)
            val file = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "player-states/$name.png")
            val image = android.graphics.BitmapFactory.decodeFile(file.path)
            try { verify(image) } finally { image.recycle() }
        }
        fun checkShade(name: String, tint: Int) {
            var inset = false
            compose.waitUntil("Visible player dialog", 5_000) {
                instrumentation.runOnMainSync {
                    val window = (field(activity, "panel") as? android.app.AlertDialog)?.window
                    if (window?.decorView?.hasWindowFocus() == true) {
                        val host = activity.window.decorView
                        window.setLayout(host.width * 92 / 100, host.height * 90 / 100)
                        inset = true
                    }
                }
                inset
            }
            val expected = androidx.core.graphics.ColorUtils.compositeColors(tint, android.graphics.Color.WHITE)
            checkFrame(name) { pixels ->
                val w = pixels.width
                val h = pixels.height
                for (x in listOf(w / 100, w / 2, w - w / 100)) {
                    for (y in listOf(h / 100, h / 2, h - h / 100)) {
                        if (x == w / 2 && y == h / 2) continue
                        val actual = pixels.getPixel(x, y)
                        for (shift in listOf(0, 8, 16)) {
                            Assert.assertEquals("$name ($x, $y)", ((expected shr shift) and 255).toDouble(),
                                ((actual shr shift) and 255).toDouble(), 3.0)
                        }
                    }
                }
            }
        }
        focus(compose.onNodeWithTag("player-tracks"))
        key(ok)
        checkShade("shade-cc", 0x52080910)
        key(ok)
        checkShade("shade-appearance", 0x52080910)
        key(back)
        key(back)
        focus(compose.onNodeWithTag("player-episodes"))
        key(ok)
        checkShade("shade-episodes", 0x61090910)
        key(back)
        checkFrame("shade-closed") { pixels ->
            Assert.assertEquals(android.graphics.Color.WHITE, pixels.getPixel(pixels.width / 2, pixels.height / 2))
        }
    }

    @Test fun settingsAndTransportFollowRemotePrototype() {
        val a = launch(series = true, title = "Тихая орбита", label = "Demo.S01E04.mp4")
        val player = field(a, "player") as Player
        val prefs = a.getSharedPreferences("playback-preferences", 0)
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        val back = KeyEvent.KEYCODE_BACK
        val right = KeyEvent.KEYCODE_DPAD_RIGHT
        val left = KeyEvent.KEYCODE_DPAD_LEFT
        val up = KeyEvent.KEYCODE_DPAD_UP
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        fun focused(tag: String) {
            compose.waitUntil(5000) { runCatching { compose.onNodeWithTag(tag).assertIsFocused(); true }.getOrDefault(false) }
        }
        fun selected(label: String) {
            compose.waitUntil(5000) { compose.runOnUiThread {
                (field(a,"panel") as? android.app.AlertDialog)?.listView?.selectedItem == label
            } }
        }
        focused("player-prompt")
        evidence("next-off")
        key(back)
        focused("player-play")
        evidence("paused")
        key(ok)
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty() }
        evidence("playing")
        key(ok)
        instrumentation.runOnMainSync { player.seekTo(2000) }
        awaitReady(a)
        key(up)
        focused("player-timeline")
        evidence("timeline")
        key(right)
        evidence("seek")
        key(back)
        key(up)
        evidence("hidden")
        key(down)
        focused("player-play")
        repeat(3) { key(right) }
        focused("player-episodes")
        key(right)
        focused("player-tracks")
        evidence("cc-focus")
        key(ok)
        evidence("subtitles")
        key(ok)
        selected("Стиль")
        evidence("appearance")
        listOf("Стиль" to "style", "Размер" to "size", "Положение" to "position").forEachIndexed { index, (title, file) ->
            selectDialog(index)
            evidence(file)
            key(back)
            selected(title)
        }
        key(back)
        key(back)
        focused("player-tracks")
        evidence("cc-return")
        key(right)
        focused("player-audio")
        evidence("audio-focus")
        key(ok)
        evidence("audio")
        key(back)
        focused("player-audio")
        key(right)
        focused("player-video")
        evidence("video-focus")
        key(ok)
        selected("Скорость")
        evidence("video")
        selectDialog(0)
        selected("0.5×")
        evidence("speed")
        key(back)
        selected("Скорость")
        selectDialog(1)
        evidence("scale")
        key(back)
        selected("Масштаб")
        selectDialog(4)
        evidence("buffer")
        key(back)
        selected("Буфер")
        selectDialog(3)
        evidence("skip")
        selectDialog(0)
        evidence("start")
        key(back)
        selected("Начало автопропуска")
        selectDialog(1)
        evidence("countdown")
        selectDialog(1)
        selected("Время отсчёта")
        Assert.assertEquals(10, prefs.getInt("auto-skip-seconds", 0))
        key(back)
        selected("Пропуск фрагментов")
        selectDialog(2)
        selected("Автопереход")
        Assert.assertTrue(prefs.getBoolean("auto-next", false))
        evidence("auto-on")
        key(back)
        focused("player-video")
        evidence("video-return")
        instrumentation.runOnMainSync {
            Assert.assertFalse(player.playWhenReady)
            Assert.assertEquals(2000L, player.currentPosition)
        }
        key(left)
        focused("player-audio")
        key(left)
        focused("player-tracks")
        key(left)
        focused("player-episodes")
    }

    @Test fun countdownCancelStaysOnTheCurrentFile() {
        val prefs = instrumentation.targetContext.getSharedPreferences("playback-preferences", 0)
        prefs.edit().putBoolean("auto-next", true).commit()
        val a = launch(series = true, title = "Тихая орбита", label = "Demo.S01E04.mp4")
        compose.waitUntil(5000) { runCatching { compose.onNodeWithTag("player-prompt").assertIsFocused(); true }.getOrDefault(false) }
        val player = field(a, "player") as Player
        // The fixture lasts only ten seconds. Leave room for a full poll
        // after both play events before testing the three-second label.
        instrumentation.runOnMainSync { player.seekTo(0L) }
        awaitReady(a)
        fun playToCountdown(label: String) {
            instrumentation.runOnMainSync { player.play() }
            compose.waitUntil("Visible countdown $label", 15_000) {
                // A single Compose frame per poll lets a slow emulator observe each second.
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            instrumentation.runOnMainSync { player.pause() }
        }
        playToCountdown("6 с")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        evidence("next")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("player-skip-cancel").assertIsFocused()
        playToCountdown("3 с")
        evidence("stay")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        instrumentation.runOnMainSync {
            Assert.assertEquals(1, field(a,"fileId"))
            player.seekTo(player.duration - 500)
            player.play()
        }
        compose.waitUntil(5000) { compose.runOnUiThread { player.playbackState == Player.STATE_ENDED } }
        android.os.SystemClock.sleep(500)
        instrumentation.runOnMainSync { Assert.assertEquals(1, field(a,"fileId")) }
    }

    @Test fun episodeShelfChangesSeasonInPlaceAndKeepsRemoteFocus() {
        instrumentation.setInTouchMode(false)
        val context = instrumentation.targetContext
        val artwork = "android.resource://${context.packageName}/${dev.mjwatch.designsystem.R.drawable.demo_orbit}"
        val names = listOf("Первый свет", "За проливом", "Берег", "Тихая вода")
        val queue = (1..14).map { n ->
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E${n.toString().padStart(2, '0')}.mp4", n,
                title = names.getOrNull(n-1) ?: "Серия $n", still = if (n == 7) null else artwork)
        } + PlaybackEpisode("asset:///demo.mp4", "Demo.S02E04.mp4", 15)
        val a = launch(series = true, title = "Тихая орбита", label = queue.first().path) {
            putExtra("episodes", PlaybackEpisode.encode(queue))
        }
        val player = field(a, "player") as Player
        val left = KeyEvent.KEYCODE_DPAD_LEFT
        val right = KeyEvent.KEYCODE_DPAD_RIGHT
        val up = KeyEvent.KEYCODE_DPAD_UP
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        val back = KeyEvent.KEYCODE_BACK
        fun panel() = field(a, "panel") as? android.app.AlertDialog
        fun tagged(tag: String) = panel()?.window?.decorView?.findViewWithTag<View>(tag)
        fun await(condition: () -> Boolean) = compose.waitUntil(5000) { compose.runOnUiThread(condition) }
        fun onCard(index: Int) {
            await {
                val card = tagged("player-episode-$index") ?: return@await false
                val bounds = android.graphics.Rect()
                card.isFocused && card.getGlobalVisibleRect(bounds) && bounds.width() == card.width && bounds.height() == card.height
            }
        }
        fun stillPaused() {
            instrumentation.runOnMainSync {
                Assert.assertFalse(player.playWhenReady)
                Assert.assertEquals(2000L, player.currentPosition)
                Assert.assertEquals(1, field(a,"fileId"))
            }
        }
        fun focused(tag: String) {
            compose.waitUntil(5000) { runCatching { compose.onNodeWithTag(tag).assertIsFocused(); true }.getOrDefault(false) }
        }
        focused("player-prompt")
        key(back)
        focused("player-play")
        repeat(3) { key(right) }
        focused("player-episodes")
        evidence("episodes-focus")
        key(ok)
        onCard(0)
        evidence("current")
        val original = compose.runOnUiThread { panel() }
        key(left)
        onCard(0)
        key(right)
        onCard(1)
        instrumentation.runOnMainSync {
            val current = requireNotNull(tagged("player-episode-0"))
            Assert.assertTrue(current.isSelected && current.contentDescription.contains("Сейчас"))
            Assert.assertTrue(current.findViewWithTag<View>("player-episode-progress").isShown)
            Assert.assertFalse(requireNotNull(tagged("player-episode-1")).isSelected)
        }
        evidence("carousel")
        repeat(12) { key(right) }
        onCard(13)
        key(right)
        onCard(13)
        evidence("last")
        repeat(13) { key(left) }
        onCard(0)
        evidence("first-again")
        key(up)
        await { tagged("player-season-0")?.isFocused == true }
        evidence("season")
        key(right)
        await { tagged("player-season-1")?.isSelected == true }
        key(down)
        await { panel()?.findViewById<View>(android.R.id.list)?.hasFocus() == true }
        evidence("no-stills")
        key(up)
        key(right)
        await { tagged("player-episodes-close")?.isFocused == true }
        evidence("close")
        // A list with no focus must not keep a second remote outline under the close button.
        instrumentation.runOnMainSync {
            val grid = requireNotNull(panel()?.findViewById<android.widget.GridView>(android.R.id.list))
            val bounds = grid.selector.bounds
            val bitmap = android.graphics.Bitmap.createBitmap(grid.width, grid.height, android.graphics.Bitmap.Config.ARGB_8888)
            grid.selector.draw(android.graphics.Canvas(bitmap))
            Assert.assertEquals(0, bitmap.getPixel(bounds.centerX(), bounds.top + 1))
            bitmap.recycle()
        }
        key(left)
        key(left)
        key(down)
        onCard(0)
        Assert.assertSame(original, compose.runOnUiThread { panel() })
        stillPaused()
        key(back)
        focused("player-episodes")
        key(ok)
        onCard(0)
        key(up)
        key(right)
        key(right)
        await { tagged("player-episodes-close")?.isFocused == true }
        key(ok)
        focused("player-episodes")
        stillPaused()
        key(ok)
        onCard(0)
        repeat(10) { key(right) }
        onCard(10)
        stillPaused()
        key(ok)
        await { panel() == null && field(a,"fileId") == 11 && a.firstFrameSeen && player.isPlaying }
        instrumentation.runOnMainSync { player.pause() }
        evidence("episode-11")
        focused("player-prompt")
        key(back)
        repeat(3) { key(right) }
        focused("player-episodes")
        key(ok)
        onCard(10)
        evidence("reopened")
        key(up)
        key(right)
        key(down)
        key(ok)
        await { panel() == null && field(a,"fileId") == 15 && a.firstFrameSeen && player.isPlaying }
        instrumentation.runOnMainSync { player.pause() }
        focused("player-play")
        repeat(2) { key(right) }
        focused("player-episodes")
        key(ok)
        await { panel()?.findViewById<View>(android.R.id.list)?.hasFocus() == true }
        evidence("no-stills-current")
        key(back)
        focused("player-episodes")
    }

    @Test fun approvedDesignSemanticsTargetsAndFocusEvidenceWithRealVideo() {
        val largeFont=InstrumentationRegistry.getArguments().getString("evidenceDir")=="font200"
        launch(series=true,title=if(largeFont)"Тихая орбита · Очень длинное русское название фильма для проверки крупного шрифта" else "Тихая орбита",
            label=if(largeFont)"Сезон 1 · Серия 4 · Очень длинное название файла с дополнительной информацией о серии.mp4" else "Сезон 1 · Серия 4")
        compose.waitUntil(5000) {compose.onAllNodesWithTag("player-prompt").fetchSemanticsNodes().isNotEmpty()}
        key(KeyEvent.KEYCODE_BACK)
        val folder=java.io.File(instrumentation.targetContext.getExternalFilesDir(null),"issue-32-player/"+InstrumentationRegistry.getArguments().getString("evidenceDir","720p")).apply {mkdirs()}
        fun capture(name:String) {
            compose.waitForIdle()
            if (name.endsWith("-dialog")) UiDevice.getInstance(instrumentation).waitForIdle()
            java.io.File(folder,"$name.png").outputStream().use {
                Assert.assertTrue(instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
        }
        val labels=listOf("Предыдущая серия","Следующая серия","Назад","Назад на 10 секунд","Воспроизвести","Вперёд на 10 секунд","Выбор серии","Субтитры","Звук","Параметры видео")
        for(label in labels) {
            val node=compose.onNodeWithContentDescription(label)
            try {node.assertExists().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)}
            catch(e:AssertionError) {throw AssertionError("Target: $label",e)}
            compose.onAllNodesWithText(label,useUnmergedTree=true).assertCountEquals(0)
        }
        compose.onNodeWithTag("player-previous-episode").assertIsNotEnabled()
        focus(compose.onNodeWithTag("player-play"))
        hideControlsFromPlay()
        for(tag in listOf("player-next-episode","player-play","player-back","player-episodes","player-tracks","player-audio","player-video","player-timeline")) {
            focus(compose.onNodeWithTag(tag))
            compose.onNodeWithTag(tag).assertIsFocused()
            capture(tag)
        }
        focus(compose.onNodeWithTag("player-timeline"))
        key(KeyEvent.KEYCODE_DPAD_RIGHT);capture("timeline-preview")
        key(KeyEvent.KEYCODE_BACK)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        for(tag in listOf("player-episodes","player-tracks","player-audio","player-video")) {
            focus(compose.onNodeWithTag(tag))
            key(KeyEvent.KEYCODE_DPAD_CENTER);capture("$tag-dialog")
            key(KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5000) {runCatching {compose.onNodeWithTag(tag).assertIsFocused();true}.getOrDefault(false)}
        }
        focus(compose.onNodeWithTag("player-play"))
        hideControlsFromPlay()
        capture("hidden-video")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.runOnMainSync {Assert.assertTrue((field(activity()!!,"player") as Player).playWhenReady)}
        compose.waitUntil(5000) {compose.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("Пауза",useUnmergedTree=true).assertCountEquals(0)
        capture("playing-pause-icon")
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        instrumentation.runOnMainSync {Assert.assertFalse((field(activity()!!,"player") as Player).playWhenReady)}
        key(KeyEvent.KEYCODE_MEDIA_PLAY)
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        instrumentation.runOnMainSync {Assert.assertFalse((field(activity()!!,"player") as Player).playWhenReady)}
    }

    @Test fun remembersLabeledAudioAcrossReorderedEpisodesAndReopen() {
        val context = instrumentation.targetContext
        val releaseId = "test:audio-tracks:${java.util.UUID.randomUUID()}"
        val files = listOf("audio-tracks-original.mkv", "audio-tracks-reordered.mkv")
        val fixtures = files.associateWith { name ->
            instrumentation.context.assets.open(name).use { it.readBytes() }
        }

        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    request.accountResponse()?.let { return it }
                    val index = request.requestUrl?.queryParameter("file")?.toIntOrNull() ?: 0
                    val bytes = fixtures[files.getOrNull(index - 1)]
                        ?: return MockResponse().setResponseCode(404)
                    return MockResponse().setHeader("Content-Type", "video/x-matroska")
                        .setBody(Buffer().write(bytes))
                }
            }
            val config = server.startMjServer()
            runBlocking {
                Settings(context).save(config)
            }
            val episodes = files.mapIndexed { index, name ->
                PlaybackEpisode(server.streamUrl(index + 1), name, index + 1)
            }
            fun openRelease() {
                val first = episodes.first()
                val queue = PlaybackQueue.create(context.cacheDir).apply { write(episodes) }
                context.startActivity(Intent(context, PlaybackActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("uri", first.uri)
                    .putExtra("path", first.path)
                    .putExtra("fileId", first.fileId)
                    .putExtra("releaseId", releaseId)
                    .putExtra(PlaybackQueue.EXTRA, queue.token)
                    .putExtra("mobile", false))
            }
            fun awaitAudio(fileId: Int, label: String): PlaybackActivity {
                var match: PlaybackActivity? = null
                compose.waitUntil(10000) {
                    instrumentation.runOnMainSync {
                        val current = activity()?.takeIf { it.firstFrameSeen && field(it, "fileId") == fileId }
                            ?: return@runOnMainSync
                        val player = field(current, "player") as Player
                        val audio = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                        if (audio.any { group ->
                                (0 until group.length).any { index ->
                                    group.isTrackSelected(index) && group.getTrackFormat(index).label == label
                                }
                            }
                        ) match = current
                    }
                    match != null
                }
                return checkNotNull(match)
            }

            openRelease()
            val first = awaitAudio(1, "Studio")
            instrumentation.runOnMainSync { (field(first, "player") as Player).pause() }
            awaitReady(first)
            compose.onNodeWithTag("player-audio").performClick()
            var commentary = -1
            instrumentation.runOnMainSync {
                val dialog = field(first, "panel") as android.app.AlertDialog
                val rows = dialog.listView.adapter
                commentary = (0 until rows.count).first { index ->
                    val texts = ArrayList<View>()
                    rows.getView(index, null, dialog.listView).findViewsWithText(texts, "Commentary", View.FIND_VIEWS_WITH_TEXT)
                    texts.isNotEmpty()
                }
            }
            selectDialog(commentary)
            awaitAudio(1, "Commentary")

            compose.onNodeWithTag("player-next-episode").performClick()
            val second = awaitAudio(2, "Commentary")
            instrumentation.runOnMainSync { second.finish() }
            compose.waitUntil(5000) {
                var closed = false
                instrumentation.runOnMainSync { closed = activity() == null }
                closed
            }

            openRelease()
            val reopened = awaitAudio(1, "Commentary")
            instrumentation.runOnMainSync { reopened.finish() }
        }
    }
}
