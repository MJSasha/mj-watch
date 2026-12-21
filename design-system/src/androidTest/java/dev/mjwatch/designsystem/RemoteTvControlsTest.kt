package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RemoteTvControlsTest {
    @get:Rule val compose = createComposeRule()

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
