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
    @After fun cleanup() {instrumentation.runOnMainSync {activity()?.finish()}}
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
            compose.waitUntil(15000) {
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
        fun capture(name:String) {compose.waitForIdle();java.io.File(folder,"$name.png").outputStream().use {
            Assert.assertTrue(instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
        }}
        fun focused(tag:String) {try {compose.waitUntil(5000) {runCatching {compose.onNodeWithTag(tag).assertIsFocused();true}.getOrDefault(false)}}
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
            Assert.assertEquals("Sheet right edge", playerLocation[0] + playerView.width, sheetLocation[0] + sheet.width)
            Assert.assertEquals("Sheet top edge", playerLocation[1], sheetLocation[1])
            Assert.assertEquals("Sheet bottom edge", playerLocation[1] + playerView.height, sheetLocation[1] + sheet.height)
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

    @Test fun episodeShelfChangesSeasonInPlaceAndKeepsRemoteFocus() {
        instrumentation.setInTouchMode(false)
        val context = instrumentation.targetContext
        val artwork = "android.resource://${context.packageName}/${dev.mjwatch.designsystem.R.drawable.demo_orbit}"
        val queue = listOf(
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E01.mp4", 1, title = "Первый свет", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E02.mp4", 2, title = "За проливом", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E03.mp4", 3, title = "Берег", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S01E04.mp4", 4, title = "Тихая вода", still = artwork),
            PlaybackEpisode("asset:///demo.mp4", "Demo.S02E01.mp4", 5),
        )
        val a = launch(series = true, title = "Северный рейс", label = queue.first().path) {
            putExtra("episodes", PlaybackEpisode.encode(queue))
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("player-prompt").fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_BACK)
        val button = compose.onNodeWithTag("player-episodes")
        focus(button)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        lateinit var dialog: android.app.AlertDialog
        lateinit var grid: android.widget.GridView
        instrumentation.runOnMainSync {
            dialog = field(a, "panel") as android.app.AlertDialog
            grid = checkNotNull(dialog.findViewById(android.R.id.list))
        }
        compose.waitUntil(5000) {
            var ready = false
            instrumentation.runOnMainSync { ready = grid.hasFocus() && grid.selectedItemPosition == 0 }
            ready
        }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        instrumentation.runOnMainSync { Assert.assertEquals(1, grid.selectedItemPosition) }
        val evidence = java.io.File(context.getExternalFilesDir(null), "player-menus-native").apply { mkdirs() }
        val device = UiDevice.getInstance(instrumentation)
        device.waitForIdle()
        android.os.SystemClock.sleep(300)
        Assert.assertTrue(device.takeScreenshot(java.io.File(evidence, "tv-episodes.png")))
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        instrumentation.runOnMainSync {
            Assert.assertSame(dialog, field(a, "panel"))
            Assert.assertEquals(1, grid.count)
            Assert.assertEquals(1, field(a, "fileId"))
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        instrumentation.runOnMainSync { Assert.assertTrue(grid.hasFocus()) }
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000) { runCatching { button.assertIsFocused(); true }.getOrDefault(false) }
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
            if (label !in listOf("Субтитры", "Звук")) {
                compose.onAllNodesWithText(label,useUnmergedTree=true).assertCountEquals(0)
            }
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
                    val bytes = fixtures[request.path?.removePrefix("/")]
                        ?: return MockResponse().setResponseCode(404)
                    return MockResponse().setHeader("Content-Type", "video/x-matroska")
                        .setBody(Buffer().write(bytes))
                }
            }
            server.start()
            runBlocking {
                Settings(context).save(Config(torrServer = server.url("/").toString(), localHttp = true))
            }
            val episodes = files.mapIndexed { index, name ->
                PlaybackEpisode(server.url("/$name").toString(), name, index + 1)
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
