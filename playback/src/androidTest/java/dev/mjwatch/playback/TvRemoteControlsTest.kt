@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.playback

import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.BackHandler
import androidx.test.platform.app.InstrumentationRegistry
import android.view.KeyEvent
import android.os.SystemClock
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.media3.common.Player
import dev.mjwatch.core.SegmentKind
import dev.mjwatch.core.appText
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.Before
import java.lang.reflect.Proxy

/** Fake engine: tests send only D-pad/OK/Back actions, never clicks. */
class TvRemoteControlsTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Before fun preferences() {InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("playback-preferences",0).edit().clear().commit()}
    private var frame by mutableStateOf(Color.Black)
    private var clock=0L
    private var position=50_000L
    private var playing=true
    private var toggles=0
    private var exits=0
    private var selected=0
    private var transitions=0
    private var retries=0
    private var status by mutableStateOf<PlaybackStatus?>(null)
    private var startsWithSplash=false
    private var back:(()->Unit)?=null
    private var panel by mutableStateOf(false)
    private var visible by mutableStateOf(false)
    private var queue=listOf(PlaybackEpisode("asset:///demo.mp4","1",1),PlaybackEpisode("asset:///demo.mp4","2",2))
    private val listeners = mutableSetOf<Player.Listener>()
    private val fake=Proxy.newProxyInstance(Player::class.java.classLoader,arrayOf(Player::class.java)) {proxy,method,args -> when(method.name) {
        "addListener" -> { listeners.add(args!![0] as Player.Listener); null }
        "removeListener" -> { listeners.remove(args!![0] as Player.Listener); null }
        "getCurrentPosition" -> position
        "getDuration" -> 1_000_000L
        "getBufferedPosition" -> position
        "isPlaying","getPlayWhenReady" -> playing
        "getPlaybackState" -> Player.STATE_READY
        "isCurrentMediaItemSeekable" -> true
        "pause" -> {playing=false;toggles++;null}
        "play" -> {playing=true;toggles++;null}
        "seekTo" -> {position=args!![0] as Long;null}
        "equals" -> proxy===args?.get(0)
        "hashCode" -> 1
        "toString" -> "FakePlayer"
        else -> null
    }} as Player
    private fun start(shown:Boolean=false) {
        visible=shown
        compose.setContent {
            Box(Modifier.fillMaxSize().background(frame)) {
            TvPlayerControls({fake},"Test",visible,false,status,{retries++}, {visible=it},{exits++},{panel=true},{panel=true},queue,0,{selected=it;transitions++},panel,{back=it},now={clock},startup=status.takeIf {startsWithSplash},onEpisodes={panel=true})
            BackHandler {if(panel)panel=false else back?.invoke()}
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }
    private fun key(key:Key) {compose.onRoot().performKeyInput {pressKey(key)};compose.waitForIdle()}
    private fun pressBack() {compose.runOnIdle {compose.activity.onBackPressedDispatcher.onBackPressed()};compose.waitForIdle()}
    private fun focus(tag:String)=compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus)
    private fun captureBuffering(name:String) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val directory=java.io.File(context.getExternalFilesDir(null),"buffering-proof").apply {mkdirs()}
        java.io.File(directory,"$name.png").outputStream().use {output->
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,output))
        }
    }
    @Test fun pauseUpdatesTimelineBeforeNextPoll() {
        start(shown = true)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                position = 52_800L
                playing = false
                listeners.forEach { it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
            }
            compose.mainClock.advanceTimeByFrame()
            val timeline = compose.onNodeWithTag("player-timeline").fetchSemanticsNode()
            assertEquals(52_800f, timeline.config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun timelineSitsBetweenBothTimes() {
        start(shown=true)
        compose.waitForIdle()
        val start=compose.onNodeWithTag("player-position").fetchSemanticsNode().boundsInRoot
        val timeline=compose.onNodeWithTag("player-timeline").fetchSemanticsNode().boundsInRoot
        val end=compose.onNodeWithTag("player-duration").fetchSemanticsNode().boundsInRoot
        assertTrue(start.right<timeline.left)
        assertTrue(timeline.right<end.left)
        assertEquals(start.center.y,timeline.center.y,1f)
        assertEquals(end.center.y,timeline.center.y,1f)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val file=java.io.File(context.getExternalFilesDir(null),"tv-polish/player-timeline.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use {compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }

    @Test fun focusedBackButtonLeavesSpaceBeforeTitle() {
        start()
        key(Key.DirectionUp)
        val button = compose.onNodeWithTag("player-back").assertIsFocused().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Test").assertIsDisplayed().getUnclippedBoundsInRoot()
        // The 56 dp focus outline extends beyond the 48 dp button.
        assertTrue("Title too close to the focused back button", title.left - button.right >= 12.dp)
        captureBuffering("tv-back-focus")
    }

    @Test fun hiddenDirectionsSelectCorrectRowAndSeekWithoutShowingControls() {
        start();key(Key.DirectionLeft);assertEquals(40_000L,position);assertFalse(visible)
        key(Key.DirectionRight);assertEquals(50_000L,position);assertFalse(visible)
        key(Key.DirectionUp);compose.onNodeWithTag("player-back").assertIsFocused()
        key(Key.DirectionUp);compose.onNodeWithTag("player-back").assertIsFocused()
        key(Key.DirectionDown);compose.onNodeWithTag("player-play").assertIsFocused()
        key(Key.DirectionUp);compose.onNodeWithTag("player-timeline").assertIsFocused()
        key(Key.DirectionRight)
        key(Key.DirectionUp);assertFalse(visible)
        assertEquals(50_000L,position)
        key(Key.DirectionDown);compose.onNodeWithTag("player-play").assertIsFocused()
        key(Key.DirectionUp);compose.onNodeWithTag("player-timeline").assertIsFocused()
        key(Key.DirectionCenter);assertEquals(50_000L,position)
    }
    @Test fun hiddenOkTogglesOnceAndPreviewRequiresConfirmationOrCancelsOnBackAndBlur() {
        start();key(Key.DirectionCenter);assertEquals(1,toggles);assertFalse(playing)
        key(Key.DirectionUp);key(Key.DirectionRight);assertEquals(50_000L,position)
        key(Key.DirectionCenter);assertEquals(60_000L,position)
        key(Key.DirectionRight);pressBack();assertEquals(60_000L,position)
        key(Key.DirectionCenter);assertEquals(60_000L,position)
        key(Key.DirectionRight);key(Key.DirectionDown);assertEquals(60_000L,position)
        pressBack();assertEquals(1,exits)
    }
    @Test fun disabledPreviousIsSkippedAndModalsRestoreFocusAndBlockTimeout() {
        start(true);focus("player-play")
        key(Key.DirectionLeft);key(Key.DirectionLeft)
        compose.onNodeWithContentDescription(appText(R.string.player_seek_back_ten)).assertIsFocused()
        focus("player-tracks");key(Key.DirectionCenter);assertTrue(panel)
        compose.runOnIdle {clock+=8000};compose.mainClock.advanceTimeBy(8000);assertTrue(visible)
        compose.runOnIdle {panel=false};compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("player-tracks").assertIsFocused()
        compose.runOnIdle {clock+=6500};compose.mainClock.advanceTimeBy(6500);assertFalse(visible)
        pressBack();assertEquals(1,exits)
    }
    @Test fun episodePanelBackRestoresItsOpeningButton() {
        start(true);focus("player-episodes");key(Key.DirectionCenter)
        assertTrue(panel)
        pressBack();compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("player-episodes").assertIsFocused()
        assertEquals(0,selected)
    }
    @Test fun heldOkDoesNotToggleMultipleTimesOrClickTheNewlyFocusedButton() {
        start()
        val time=SystemClock.uptimeMillis()
        compose.runOnIdle {compose.activity.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,0))}
        compose.runOnIdle {compose.activity.dispatchKeyEvent(KeyEvent(time,time+500,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,1))}
        compose.runOnIdle {compose.activity.dispatchKeyEvent(KeyEvent(time,time+1000,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,20))}
        compose.runOnIdle {compose.activity.dispatchKeyEvent(KeyEvent(time,time+1100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_CENTER,0))}
        compose.waitForIdle();assertEquals(1,toggles);assertFalse(playing)
    }
    @Test fun menuOutlineMovesToAudioOnTheFirstFrame() {
        start(shown = true)
        focus("player-tracks")
        compose.waitForIdle()
        fun hasOutline(tag: String): Boolean {
            val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            // Sample the top edge, clear of the icon and rounded corners.
            return pixels[pixels.width / 2, 0].red > .8f
        }
        assertTrue(hasOutline("player-tracks"))
        compose.mainClock.autoAdvance = false
        try {
            key(Key.DirectionRight)
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("player-audio").assertIsFocused()
            assertTrue(hasOutline("player-audio"))
            assertFalse(hasOutline("player-tracks"))
            captureBuffering("tv-menu-audio-first-frame")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun lateWindowFocusCallbackCannotUndoANewRemoteMove() {
        start(true)
        focus("player-tracks")
        key(Key.DirectionCenter)
        // Android has already returned input, but Compose may observe its window callback later.
        compose.runOnIdle {compose.activity.window.decorView.dispatchWindowFocusChanged(false);panel=false}
        key(Key.DirectionRight)
        compose.onNodeWithTag("player-audio").assertIsFocused()
        compose.runOnIdle {compose.activity.window.decorView.dispatchWindowFocusChanged(true)}
        compose.onNodeWithTag("player-audio").assertIsFocused()
    }
    @Test fun anAlreadyVisibleOfferDoesNotStealFocusWhenTracksClose() {
        position=970_000;start(true)
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        focus("player-tracks");key(Key.DirectionCenter)
        pressBack()
        compose.onNodeWithTag("player-tracks").assertIsFocused()
    }
    @Test fun nextEpisodeUsesIconAndCountdownWithAnOutlineOnHover() {
        position=970_000
        start(true)
        focus("player-play")
        compose.onNodeWithTag("player-play").assertIsFocused()
        val prompt=compose.onNodeWithTag("player-prompt")
            .assert(hasContentDescription(appText(R.string.player_next_episode)))
        compose.onNodeWithText(appText(R.string.player_next_episode), substring=true).assertDoesNotExist()
        compose.onNodeWithText(appText(R.string.player_seconds, 10)).assertIsDisplayed()
        val normal=prompt.captureToImage().toPixelMap()
        prompt.performMouseInput { moveTo(center) }
        val hovered=prompt.captureToImage().toPixelMap()
        val x=normal.width/2
        assertTrue((0 until normal.height/4).any { normal[x,it]!=hovered[x,it] })
        assertEquals(normal[x,normal.height/2],hovered[x,hovered.height/2])
        captureBuffering("tv-next-episode-prompt")
    }
    @Test fun explicitDownRestoresPlaybackWhileAnUnchangedNextEpisodeOfferIsVisible() {
        position=970_000;start(true)
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        focus("player-play");key(Key.DirectionUp);key(Key.DirectionUp)
        compose.onNodeWithTag("player-play").assertDoesNotExist()
        compose.onNodeWithTag("player-prompt").assertExists()
        key(Key.DirectionDown)
        compose.onNodeWithTag("player-play").assertIsFocused()
    }
    @Test fun bufferingReturnsFocusToTheSameNextEpisodeAction() {
        position = 970_000
        start(true)
        fun rebuffer(tag: String) {
            compose.onNodeWithTag(tag).assertIsFocused()
            compose.runOnIdle { status = bufferingStatus(firstFrame = true) }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithTag(tag).assertDoesNotExist()
            compose.runOnIdle { status = null }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithTag(tag).assertIsFocused()
        }
        rebuffer("player-prompt")
        key(Key.DirectionRight)
        rebuffer("player-skip-cancel")
        key(Key.DirectionCenter)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        compose.onNodeWithTag("player-play").assertIsFocused()
        assertEquals(0, transitions)
    }

    @Test fun pendingPromptWaitsForModalAndStayCancelsAutomaticAdvance() {
        start(true);focus("player-tracks");key(Key.DirectionCenter)
        compose.runOnIdle {position=970_000}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        compose.onNodeWithTag("player-tracks").assertIsFocused()
        pressBack();compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        compose.runOnIdle {playing=false;clock+=15_000}
        compose.mainClock.advanceTimeBy(15_000);assertEquals(0,transitions)
        key(Key.DirectionRight)
        compose.onNodeWithContentDescription(appText(R.string.player_stay)).assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        compose.onNodeWithTag("player-play").assertIsFocused()
        compose.runOnIdle {playing=true;position=990_000}
        compose.mainClock.advanceTimeBy(500);assertEquals(0,transitions)
    }
    @Test fun playbackProgressTriggersExactlyOneAutomaticAdvance() {
        position=970_000;start(true)
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        compose.runOnIdle {position=975_000};compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle {position=980_000};compose.mainClock.advanceTimeBy(500)
        assertEquals(1,selected);assertEquals(1,transitions)
        compose.runOnIdle {position=990_000};compose.mainClock.advanceTimeBy(500)
        assertEquals(1,transitions)
    }
    @Test fun realOpeningMarkersOfferSkipAndErrorsFocusAnAction() {
        fun SemanticsNodeInteraction.awaitFocus() {
            compose.waitUntil(5_000) { runCatching { assertIsFocused() }.isSuccess }
            assertIsFocused()
        }
        queue=listOf(queue.first().copy(openingStartMs=40_000,openingEndMs=90_000),queue.last())
        assertEquals(queue,PlaybackEpisode.decode(PlaybackEpisode.encode(queue)))
        start(true);compose.onNodeWithTag("player-prompt").awaitFocus()
        key(Key.DirectionCenter);assertEquals(90_000L,position)
        compose.runOnIdle {status=PlaybackStatus("Ошибка","Повторите загрузку",retry=true,diagnostic="Код: 4005")}
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText(appText(R.string.player_retry)).awaitFocus()
        captureBuffering("tv-error-focus")
        key(Key.DirectionRight);compose.onNodeWithText(appText(R.string.player_exit)).awaitFocus()
        compose.onAllNodes(isFocused()).assertCountEquals(1)
        captureBuffering("tv-error-secondary-focus")
        compose.onNodeWithText("Код: 4005").assertDoesNotExist()
        key(Key.DirectionRight);compose.onNodeWithText(appText(R.string.player_details)).awaitFocus()
        key(Key.DirectionCenter)
        compose.waitUntil(5000) {compose.onAllNodesWithText("Код: 4005").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Код: 4005").assertIsDisplayed()
        compose.waitUntil(5000) {compose.onAllNodes(hasText(appText(R.string.player_close)) and isFocused()).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText(appText(R.string.player_close)).performKeyInput { pressKey(Key.DirectionCenter) }
        // The node behind the dialog can remain focused while Android still
        // delivers keys to the dialog. Send the very first Left to the player.
        compose.waitUntil("Player window and details focus restored", 5_000) {
            compose.activity.hasWindowFocus() &&
                compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(hasText(appText(R.string.player_details)) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        key(Key.DirectionLeft);compose.onNodeWithText(appText(R.string.player_exit)).awaitFocus()
        key(Key.DirectionLeft);compose.onNodeWithText(appText(R.string.player_retry)).awaitFocus()
        key(Key.DirectionCenter);assertEquals(1,retries)
        pressBack();assertEquals(1,exits)
    }

    @Test fun previewKeepsFocusWhenItTemporarilyHidesAnOpeningOffer() {
        queue=listOf(queue.first().copy(openingStartMs=40_000,openingEndMs=90_000),queue.last())
        start(true);focus("player-play");key(Key.DirectionUp);key(Key.DirectionRight)
        compose.onNodeWithTag("player-timeline").assertIsFocused()
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        assertEquals(50_000L,position)
    }
    @Test fun automaticSkipOffersAnOpeningThenSeeksAfterTheCountdown() {
        queue=listOf(queue.first().copy(openingStartMs=40_000,openingEndMs=90_000),queue.last())
        start(true)
        compose.onNodeWithContentDescription(SegmentKind.INTRO.action).assertIsDisplayed()
        compose.onNodeWithText(appText(R.string.player_seconds, 5)).assertIsDisplayed()
        repeat(19) {
            compose.runOnIdle {clock+=250}
            compose.mainClock.advanceTimeBy(250)
        }
        assertEquals(50_000L,position)
        compose.runOnIdle {clock+=250}
        compose.mainClock.advanceTimeBy(350)
        assertEquals(90_000L,position)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
    }

    @Test fun earlyOpeningOfferLetsTheRemoteCancelAndSkipWithControlsHidden() {
        queue=listOf(queue.first().copy(openingStartMs=54_000,openingEndMs=90_000),queue.last())
        start()
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        key(Key.DirectionRight)
        compose.onNodeWithTag("player-skip-cancel").assertIsFocused()
        key(Key.DirectionCenter)
        compose.onNodeWithTag("player-prompt").assertDoesNotExist()
        assertEquals(50_000L,position)
        compose.runOnIdle {position=48_000}
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle {position=50_000}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("player-prompt").assertIsFocused()
        key(Key.DirectionCenter)
        assertEquals(90_000L,position)
    }

    @Test fun loadingCompletionRestoresFocusToAVisiblePlaybackAction() {
        startsWithSplash=true
        status=PlaybackStatus(appText(R.string.player_preparing_video),loading=true)
        start(true)
        compose.onNodeWithTag("player-skip-cancel").assertDoesNotExist()
        compose.runOnIdle {status=null}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("player-play").assertIsFocused()
    }

    @Test fun briefRebufferingKeepsFocusAndBackAvailable() {
        start(true);focus("player-tracks")
        compose.runOnIdle {status=bufferingStatus(firstFrame=true)}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("playback-buffering").assertExists()
        compose.onNodeWithTag("playback-status").assertDoesNotExist()
        compose.onNodeWithTag("player-tracks").assertIsFocused()
        captureBuffering("tv-compact-spinner-fake-engine")
        compose.runOnIdle {status=null}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("player-tracks").assertIsFocused()
        compose.runOnIdle {status=bufferingStatus(firstFrame=true)}
        pressBack();assertEquals(1,exits)
    }

    @Test fun startupAudioErrorCanOpenTracksWithTheRemote() {
        status = playbackFailureStatus(4003, "audio/mp4a-latm")
        startsWithSplash = true
        start()
        compose.onNodeWithText(appText(R.string.player_audio_tracks)).assertIsFocused()
        key(Key.DirectionCenter)
        assertTrue(panel)
        assertEquals(0, exits)
    }

    @Test fun prolongedBufferingKeepsStatusAndBackAvailable() {
        start(true);focus("player-tracks")
        compose.runOnIdle {status=bufferingStatus(firstFrame=true,elapsedMs=30_000)}
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("playback-buffering").assertIsDisplayed()
        compose.onNodeWithTag("player-skip-cancel").assertDoesNotExist()
        compose.onNodeWithTag("player-tracks").assertIsFocused()
        captureBuffering("tv-prolonged-buffering-focus")
        pressBack();assertEquals(1,exits)
    }

    @Test fun mobileUsesTheSameCompactBufferingFeedback() {
        status=bufferingStatus(firstFrame=true)
        compose.setContent {
            PlayerControls(player={fake},title="Test",visible=true,mobile=true,keepVisible=false,status=status,
                onRetry={},onVisibility={},onBack={exits++},onTracks={},onPip={})
            BackHandler {exits++}
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("playback-buffering").assertExists()
        compose.onNodeWithTag("playback-status").assertDoesNotExist()
        captureBuffering("mobile-compact-spinner-fake-engine")
        compose.runOnIdle {compose.activity.onBackPressedDispatcher.onBackPressed()}
        assertEquals(1,exits)
    }

    @Test fun approvedChromeRemainsLegibleOnWhiteAndBlackFrames() {
        start(true);focus("player-play")
        compose.runOnIdle {frame=Color.White}
        captureBuffering("tv-white-frame")
        compose.runOnIdle {frame=Color.Black}
        captureBuffering("tv-black-frame")
        compose.onNodeWithContentDescription(appText(R.string.player_pause)).assertExists()
        compose.onAllNodesWithText(appText(R.string.player_pause),useUnmergedTree=true).assertCountEquals(0)
    }

}
