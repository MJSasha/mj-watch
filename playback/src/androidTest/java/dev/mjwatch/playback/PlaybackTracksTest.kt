@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.mjwatch.playback

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import dev.mjwatch.core.appText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class PlaybackTracksTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun subtitlesMenuSelectsExactTrackAndCanTurnItOff() = checkTracks(mobile = false)

    @Test fun phoneCanSwitchAndDisableSubtitles() = checkTracks(mobile = true)

    private fun checkTracks(mobile: Boolean) {
        instrumentation.setInTouchMode(mobile)
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("playback-preferences", 0)
        preferences.edit().remove("subtitle-style").commit()
        val subtitle = File.createTempFile("tracks-test", ".vtt", context.cacheDir)
        try {
            subtitle.writeText("WEBVTT\n\n00:00.000 --> 00:09.000\nPlease <b>stop</b>.\n")
            val intent = Intent(context, PlaybackActivity::class.java).putExtra("mobile", mobile)
                .putExtra("path", "demo.mp4").putExtra("uri", "asset:///demo.mp4")
            ActivityScenario.launch<PlaybackActivity>(intent).use { scenario ->
                lateinit var activity: PlaybackActivity
                scenario.onActivity { activity = it }
                val playerField = PlaybackActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
                val panelField = PlaybackActivity::class.java.getDeclaredField("panel").apply { isAccessible = true }
                fun await(condition: () -> Boolean) = compose.waitUntil(10_000) {
                    var ready = false
                    instrumentation.runOnMainSync { ready = condition() }
                    ready
                }
                fun showTracksControl() {
                    await { panelField.get(activity) == null && activity.hasWindowFocus() }
                    val tracksControls = compose.onAllNodesWithTag("player-tracks")
                    if (tracksControls.fetchSemanticsNodes().isEmpty()) {
                        if (mobile) compose.onNodeWithTag("player-gestures").performSemanticsAction(SemanticsActions.OnClick)
                        else instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                    }
                    compose.waitUntil(10_000) { tracksControls.fetchSemanticsNodes().isNotEmpty() }
                }
                await { (playerField.get(activity) as? ExoPlayer)?.playbackState == Player.STATE_READY }
                showTracksControl()
                val player = playerField.get(activity) as ExoPlayer
                scenario.onActivity {
                    player.pause()
                    val tracks = listOf("Subtitle Alpha", "Subtitle Beta").mapIndexed { index, label ->
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitle)).setMimeType(MimeTypes.TEXT_VTT)
                            .setId("subtitle-$index").setLanguage("en").setLabel(label).build()
                    }
                    player.setMediaItem(checkNotNull(player.currentMediaItem).buildUpon()
                        .setSubtitleConfigurations(tracks).build(), 3_000L)
                    player.prepare()
                }
                await {
                    player.playbackState == Player.STATE_READY &&
                        player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.sumOf { it.length } == 2
                }
                fun rowFor(list: android.widget.ListView, label: String): Int =
                    (0 until list.count).first { index ->
                        val texts = ArrayList<View>()
                        list.adapter.getView(index, null, list).findViewsWithText(texts, label, View.FIND_VIEWS_WITH_TEXT)
                        texts.isNotEmpty()
                    }
                fun chooseRow(label: String) {
                    scenario.onActivity {
                        val list = (panelField.get(it) as AlertDialog).listView
                        val row = rowFor(list, label)
                        list.performItemClick(null, row, list.getItemIdAtPosition(row))
                    }
                }
                fun openTracks() {
                    showTracksControl()
                    compose.onNodeWithTag("player-tracks").performSemanticsAction(SemanticsActions.OnClick)
                }
                fun choose(label: String) {
                    openTracks()
                    chooseRow(label)
                }
                fun capture(name: String) {
                    val directory = InstrumentationRegistry.getArguments().getString("evidenceDir") ?: return
                    val folder = File(context.getExternalFilesDir(null), directory).apply { mkdirs() }
                    android.os.SystemClock.sleep(300)
                    val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    File(folder, "$name.png").outputStream().use {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                    bitmap.recycle()
                }
                choose("Subtitle Alpha")
                await { player.selectedSubtitleLabel() == "Subtitle Alpha" }
                openTracks()
                if (!mobile) await {
                    val list = (panelField.get(activity) as AlertDialog).listView
                    list.hasFocus() && list.selectedItemPosition == rowFor(list, "Subtitle Alpha")
                }
                capture("subtitle-tracks")
                chooseRow("Subtitle Beta")
                await { player.selectedSubtitleLabel() == "Subtitle Beta" }
                await { player.currentCues.cues.isNotEmpty() }
                val viewField = PlaybackActivity::class.java.getDeclaredField("view").apply { isAccessible = true }
                val subtitleView = checkNotNull((viewField.get(activity) as PlayerView).subtitleView)
                scenario.onActivity {
                    assertEquals(View.VISIBLE, subtitleView.visibility)
                    val original = player.currentCues.cues.single()
                    val styled = expressiveCue(original)
                    assertEquals(original.text.toString(), styled.text.toString())
                    val text = styled.text as Spanned
                    val accent = text.getSpans(0, text.length, RelativeSizeSpan::class.java).single()
                    assertEquals("stop", text.subSequence(text.getSpanStart(accent), text.getSpanEnd(accent)).toString())
                    val plain = original.buildUpon().setText("One moment.").build()
                    assertSame(plain, expressiveCue(plain))
                }
                openTracks()
                scenario.onActivity {
                    val dialog = panelField.get(it) as AlertDialog
                    checkNotNull(dialog.findViewById<View>(R.id.playback_menu_appearance)).performClick()
                }
                await {
                    (panelField.get(activity) as? AlertDialog)?.window?.decorView?.hasWindowFocus() == true
                }
                capture("subtitle-appearance")
                chooseRow(appText(R.string.player_subtitle_style))
                chooseRow(appText(R.string.player_subtitle_expressive))
                scenario.onActivity {
                    assertEquals(View.INVISIBLE, subtitleView.visibility)
                    assertEquals(SubtitleStyle.EXPRESSIVE.ordinal, preferences.getInt("subtitle-style", 0))
                }
                chooseRow(appText(R.string.player_subtitle_style))
                chooseRow(appText(R.string.player_subtitle_standard))
                scenario.onActivity {
                    assertEquals(View.VISIBLE, subtitleView.visibility)
                    (panelField.get(it) as AlertDialog).dismiss()
                }
                choose(appText(R.string.player_subtitles_off))
                await { !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
                scenario.onActivity {
                    assertFalse(player.trackSelectionParameters.overrides.values.any { it.type == C.TRACK_TYPE_TEXT })
                }
            }
        } finally {
            subtitle.delete()
            preferences.edit().remove("subtitle-style").commit()
        }
    }

    private fun Player.selectedSubtitleLabel(): String? =
        currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.firstNotNullOfOrNull { group ->
            (0 until group.length).firstOrNull(group::isTrackSelected)?.let { group.getTrackFormat(it).label }
        }
}
