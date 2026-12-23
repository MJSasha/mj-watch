package dev.mjwatch.mobile

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BufferingUiTest {
    private val server=MockWebServer()
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        server.dispatcher=object:okhttp3.mockwebserver.QueueDispatcher() {
            override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):MockResponse =
                request.accountResponse() ?: if (request.requestUrl?.encodedPath == fixtureStreamPath)
                    super.dispatch(request) else MockResponse().setResponseCode(404)
        }
        val config = server.startMjServer()
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        Settings(c).handleLegacyHistory();Settings(c).save(config);Settings(c).destination("home")
    };override fun after(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync {PlaybackActivity.stopActivePlayback()}
        server.shutdown()
    }}
    @get:Rule(order=1) val compose=createEmptyComposeRule()
    @Test fun startupSplashAndRetryRendersARealFirstFrame() {
        val i=InstrumentationRegistry.getInstrumentation();val context=i.targetContext
        server.enqueue(MockResponse().setHeadersDelay(8,TimeUnit.SECONDS).setBody("not a video"))
        context.startActivity(Intent(context,PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("uri",server.streamUrl(7)).putExtra("title","Проверка подгрузки").putExtra("releaseId","buffering-fixture").putExtra("path","movie.mp4"))
        compose.waitUntil(10000){compose.onAllNodesWithTag("playback-status").fetchSemanticsNodes().isNotEmpty()}
        UiDevice.getInstance(i).wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("(?i)got it"))),1000)?.click()
        Thread.sleep(500)
        val splash=compose.onNodeWithTag("playback-splash").fetchSemanticsNode().boundsInRoot
        val status=compose.onNodeWithTag("playback-status").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Status stays in the lower part of the splash",status.center.y>splash.center.y)
        for(tag in listOf("player-play","player-timeline","player-tracks"))compose.onNodeWithTag(tag).assertDoesNotExist()
        compose.onNodeWithText("Готовим видео").assertExists()
        compose.onNodeWithText("Буферизация… · Назад — отменить").assertDoesNotExist()
        val dir=File(context.getExternalFilesDir(null),"issues-6-7").apply {mkdirs()}
        UiDevice.getInstance(i).takeScreenshot(File(dir,"compact-buffering.png"))
        compose.waitUntil(20000){compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().isNotEmpty()}
        server.enqueue(MockResponse().setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(context.assets.open("demo.mp4").use {it.readBytes()})))
        compose.onNodeWithText("Повторить").performClick()
        var player:PlaybackActivity?=null
        compose.waitUntil(20000){i.runOnMainSync {player=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}};player!=null}
        compose.onNodeWithTag("playback-status").assertDoesNotExist()
        compose.onNodeWithTag("playback-splash").assertDoesNotExist()
        i.runOnMainSync {player!!.finish()}
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun pauseKeepsBufferedVideoWhenTheHttpConnectionCloses() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clip = context.assets.open("demo.mp4").use { it.readBytes() }
        // MockWebServer drops the connection halfway through the response.
        // A trailing MP4 free box puts that cutoff three quarters into the actual media.
        val paddingSize = clip.size / 2
        val video = clip + Buffer().writeInt(paddingSize).writeUtf8("free")
            .write(ByteArray(paddingSize - 8)).readByteArray()
        val rangeRequested = CountDownLatch(1)
        val deliverRemainingVideo = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                request.accountResponse()?.let { return it }
                if (request.requestUrl?.encodedPath != fixtureStreamPath) return MockResponse().setResponseCode(404)
                val offset = request.getHeader("Range")?.substringAfter("bytes=")
                    ?.substringBefore('-')?.toIntOrNull() ?: 0
                val response = MockResponse()
                    .setHeader("Content-Type", "video/mp4")
                    .setHeader("Accept-Ranges", "bytes")
                    .setBody(okio.Buffer().write(video, offset, video.size - offset))
                if (offset == 0) {
                    return response.throttleBody(64 * 1024L, 150, TimeUnit.MILLISECONDS)
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                }
                rangeRequested.countDown()
                if (!deliverRemainingVideo.await(30, TimeUnit.SECONDS)) return MockResponse().setResponseCode(503)
                return response.setResponseCode(206)
                    .setHeader("Content-Range", "bytes $offset-${video.lastIndex}/${video.size}")
            }
        }
        val intent = Intent(context, PlaybackActivity::class.java)
            .putExtra("uri", server.streamUrl(7))
            .putExtra("path", "movie.mp4")
        ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
            val field = PlaybackActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
            fun awaitPlayer(condition: (Player) -> Boolean) = compose.waitUntil(15_000) {
                var ready = false
                scenario.onActivity { activity ->
                    if (activity.firstFrameSeen) ready = condition(field.get(activity) as Player)
                }
                ready
            }
            val transitions = mutableListOf<Pair<Int, Long>>()
            val crossedBuffer = CountDownLatch(1)
            var pausedAt = 0L
            var bufferedUntil = 0L
            try {
                // STATE_READY can precede the first movement of the media clock.
                awaitPlayer { it.isPlaying && it.currentPosition >= 300 }
                scenario.onActivity { activity ->
                    val player = field.get(activity) as Player
                    player.pause()
                    pausedAt = player.currentPosition
                }
                Assert.assertTrue("Media3 requests a new byte range after the connection closes",
                    rangeRequested.await(10, TimeUnit.SECONDS))
                scenario.onActivity { activity ->
                    val player = field.get(activity) as ExoPlayer
                    bufferedUntil = player.bufferedPosition
                    Assert.assertTrue("Paused player still has video buffered", bufferedUntil - pausedAt > 1_000)
                    player.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            transitions += playbackState to player.currentPosition
                        }
                    })
                    // Unblock the range at the playback position even if the test thread is delayed.
                    player.createMessage { _, _ -> deliverRemainingVideo.countDown() }
                        .setPosition(pausedAt + 300)
                        .send()
                    // Wait on the playback clock instead of continuously posting to the UI thread
                    // while the emulator is both decoding and rendering the resumed stream.
                    player.createMessage { _, _ -> crossedBuffer.countDown() }
                        .setPosition(bufferedUntil + 1)
                        .send()
                    player.play()
                }
                Assert.assertTrue("Playback must advance before the range is released",
                    deliverRemainingVideo.await(15, TimeUnit.SECONDS))
                Assert.assertTrue("Playback must cross the original buffer boundary",
                    crossedBuffer.await(15, TimeUnit.SECONDS))
                awaitPlayer { it.isPlaying && it.currentPosition > bufferedUntil }
                scenario.onActivity {
                    Assert.assertTrue("Playback must stay ready from $pausedAt ms with video buffered to $bufferedUntil ms: $transitions",
                        transitions.all { (state, _) -> state == Player.STATE_READY })
                }
            } finally {
                deliverRemainingVideo.countDown()
            }
        }
    }

    @Test fun temporaryHttpFailureAndManualRetryRetainActivityPositionAndPause() {
        val i=InstrumentationRegistry.getInstrumentation();val context=i.targetContext
        val data=context.assets.open("demo.mp4").use {it.readBytes()}
        val mode=java.util.concurrent.atomic.AtomicInteger(4)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val lost=java.util.concurrent.atomic.AtomicBoolean(true)
        val adds=java.util.concurrent.atomic.AtomicInteger()
        val denied=java.util.concurrent.atomic.AtomicInteger()
        val denyRequestStarted=CountDownLatch(1)
        val sendDenial=CountDownLatch(1)
        val hash="0123456789012345678901234567890123456789"
        server.dispatcher=object:okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):MockResponse {
                request.accountResponse()?.let { return it }
                when (request.requestUrl?.encodedPath) {
                    playbackPath -> { adds.incrementAndGet(); lost.set(false) }
                    "$playbackPath/$fixtureHandle" -> if (lost.get()) return MockResponse().setResponseCode(404)
                    fixtureStreamPath -> Unit
                    else -> return MockResponse().setResponseCode(404)
                }
                if (request.requestUrl?.encodedPath != fixtureStreamPath)
                    return playbackResponse(hash, """[{"id":7,"path":"movie.mp4","length":${data.size}}]""")
                calls.incrementAndGet()
                if(mode.get()==-1) {
                    denied.incrementAndGet()
                    denyRequestStarted.countDown()
                    sendDenial.await(20,TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(403)
                }
                if(mode.getAndUpdate {if(it>0)it-1 else it}>0)return MockResponse().setResponseCode(503)
                val start=request.getHeader("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                return MockResponse().setResponseCode(if(start>0)206 else 200).setHeader("Content-Type","video/mp4")
                    .setHeader("Accept-Ranges","bytes").apply {if(start>0)setHeader("Content-Range","bytes $start-${data.lastIndex}/${data.size}")}
                    .setBody(okio.Buffer().write(data,start,data.size-start))
            }
        }
        context.startActivity(Intent(context,PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("uri",server.streamUrl(7)).putExtra("title","Recovery test").putExtra("path","movie.mp4").putExtra("torrentHandle",fixtureHandle)
            .putExtra("recoveryRelease",org.json.JSONObject().put("id","recovery").put("title","Recovery").put("source","fixture").put("hash",hash).put("magnet","magnet:?xt=urn:btih:$hash").toString()))
        var activity:PlaybackActivity?=null
        compose.waitUntil(45000){i.runOnMainSync {activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<PlaybackActivity>().firstOrNull {it.firstFrameSeen}};activity!=null}
        Assert.assertTrue("Temporary HTTP errors must recover automatically",calls.get()>=5)
        Assert.assertEquals("A missing torrent is prepared again inside the player",1,adds.get())
        val same=activity!!
        Assert.assertEquals("Exact file is reselected with its current server ID",7,same.intent.getIntExtra("fileId",-1))
        lateinit var player:androidx.media3.common.Player
        lateinit var frozenFrame:android.widget.ImageView
        i.runOnMainSync {
            val field=PlaybackActivity::class.java.getDeclaredField("player").apply {isAccessible=true}
            player=field.get(same) as androidx.media3.common.Player
            val frameField=PlaybackActivity::class.java.getDeclaredField("frozenFrame").apply {isAccessible=true}
            frozenFrame=frameField.get(same) as android.widget.ImageView
        }
        compose.waitUntil(5000){var playing=false;i.runOnMainSync {playing=player.currentPosition>=500};playing}
        try {
            i.runOnMainSync {
                player.pause();mode.set(-1)
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri(server.streamUrl(7)),2000)
                player.prepare()
            }
            Assert.assertTrue("Player requests the stream while buffering",denyRequestStarted.await(10,TimeUnit.SECONDS))
            compose.onNodeWithTag("playback-buffering").assertExists()
            i.runOnMainSync {Assert.assertTrue("The last decoded frame remains visible during buffering",frozenFrame.isShown&&frozenFrame.drawable!=null)}
        } finally {
            sendDenial.countDown()
        }
        compose.waitUntil(10000){compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().isNotEmpty()}
        Assert.assertEquals("Access denial must not retry the same HTTP request",1,denied.get())
        i.runOnMainSync {Assert.assertTrue("The last decoded frame remains visible after a stream failure",frozenFrame.isShown&&frozenFrame.drawable!=null)}
        mode.set(0)
        compose.onNodeWithText("Повторить").performClick()
        compose.waitUntil(20000){var ready=false;i.runOnMainSync {ready=player.playbackState==androidx.media3.common.Player.STATE_READY&&!frozenFrame.isShown};ready}
        i.runOnMainSync {
            Assert.assertFalse("Retry preserves pause",player.playWhenReady)
            Assert.assertTrue("Retry preserves position",player.currentPosition>=1900)
            Assert.assertFalse(same.isFinishing);same.finish()
        }
    }

}
