package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import dev.mjwatch.core.appText
import dev.mjwatch.playback.RemotePlaybackState
import dev.mjwatch.playback.RemoteTarget
import dev.mjwatch.playback.RemoteVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RemoteTvControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun morphKeepsPanelAnchoredAndTitleLayoutStable() {
        assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        val title = "A long episode title that can wrap onto a second line"
        val remote = RemotePlaybackState(
            target = RemoteTarget("tv", "Living room projector", "session",
                RemoteVideo(title = title, status = "playing", duration = 100, position = 35,
                    previousEpisode = true, nextEpisode = true)),
            connected = true,
        )
        compose.setContent {
            var minimized by remember { mutableStateOf(false) }
            WatchTheme("dark") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    RemoteTvControls(remote, minimized, { minimized = it }, {}, {})
                }
            }
        }
        val panel = compose.onNodeWithTag("remote-tv-panel")
        val compact = compose.onNodeWithTag("remote-tv-collapsed")
        val expanded = panel.getUnclippedBoundsInRoot()
        fun width(bounds: DpRect) = bounds.right - bounds.left
        fun titleWidth(): Int {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single().layoutInput.constraints.maxWidth
        }
        val expandedTitleWidth = titleWidth()
        compose.onNodeWithContentDescription(appText(R.string.watch_collapse_mini_remote)).performClick()
        val collapsed = panel.getUnclippedBoundsInRoot()
        assertTrue(width(collapsed) < width(expanded))
        assertEquals(expanded.right, collapsed.right)
        assertEquals(expanded.bottom, collapsed.bottom)

        compose.mainClock.autoAdvance = false
        try {
            compact.performClick()
            compose.mainClock.advanceTimeBy(160)
            val frame = panel.getUnclippedBoundsInRoot()
            assertTrue(width(frame) > width(collapsed) && width(frame) < width(expanded))
            assertEquals(expanded.right, frame.right)
            assertEquals(expanded.bottom, frame.bottom)
            assertEquals(expandedTitleWidth, titleWidth())
        } finally {
            compose.mainClock.autoAdvance = true
        }
        assertEquals(expanded, panel.getUnclippedBoundsInRoot())
        compact.assertDoesNotExist()
    }
}
