package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.ManagedDevice
import dev.mjwatch.playback.RemotePlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RemoteTvControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun discoveringATvReservesTheFinalButtonWidthOnTheFirstFrame() {
        var devices by mutableStateOf(emptyList<ManagedDevice>())
        compose.setContent {
            WatchTheme("dark") {
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f).height(48.dp).testTag("header-title-space"))
                    TvHeaderButton(
                        remote = RemotePlaybackState(), devices = devices, offer = true,
                        detail = false, onArtwork = false, menu = null, onMenu = {},
                        onConnect = {}, onRetry = {}, onDisconnect = {}, canDiscover = true,
                        maxButtonWidth = 174.dp,
                    )
                }
            }
        }
        val title = compose.onNodeWithTag("header-title-space")
        fun titleWidth() = title.getUnclippedBoundsInRoot().let { it.right - it.left }
        val before = titleWidth()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { devices = listOf(ManagedDevice("tv", "Living Room", 0, false)) }
            compose.mainClock.advanceTimeBy(48)
            val during = titleWidth()
            compose.mainClock.advanceTimeBy(250)
            assertTrue(during < before)
            assertEquals(during, titleWidth())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun outsideTapClosesThePopupWithoutTogglingTheAnchorOrConsumingTheTap() {
        var outsideClicks = 0
        var insideClicks = 0
        compose.setContent {
            var expanded by remember { mutableStateOf(false) }
            var anchor by remember { mutableStateOf<LayoutCoordinates?>(null) }
            WatchTheme("dark") {
                Box(
                    Modifier.fillMaxSize().testTag("screen").dismissTvMenuOnOutsideTap(
                        enabled = expanded,
                        anchor = { anchor },
                        onDismiss = { expanded = false },
                    ),
                ) {
                    Button(
                        onClick = { outsideClicks++ },
                        modifier = Modifier.align(Alignment.BottomStart).testTag("outside-button"),
                    ) { Text("Outside") }
                    Box(Modifier.align(Alignment.TopEnd)) {
                        Button(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.onGloballyPositioned { anchor = it }.testTag("tv-button"),
                        ) { Text("TV") }
                        TvHeaderPopup(expanded, motion = false) {
                            Button(onClick = { insideClicks++ }, modifier = Modifier.testTag("inside-button")) {
                                Text("Inside")
                            }
                        }
                    }
                }
            }
        }
        val anchor = compose.onNodeWithTag("tv-button")
        val panel = compose.onNodeWithTag("remote-tv-panel")
        fun tapAnchor() = anchor.performTouchInput { click() }

        tapAnchor()
        panel.assertIsDisplayed()
        compose.onNodeWithTag("inside-button").performTouchInput { click() }
        panel.assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, insideClicks) }

        compose.onNodeWithTag("outside-button").performTouchInput { click() }
        panel.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, outsideClicks) }

        tapAnchor()
        panel.assertIsDisplayed()
        compose.onNodeWithTag("screen").performTouchInput { click(center) }
        panel.assertDoesNotExist()

        tapAnchor()
        panel.assertIsDisplayed()
        tapAnchor()
        panel.assertDoesNotExist()
    }
}
