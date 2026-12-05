package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.appText
import dev.mjwatch.playback.VideoBackdropPreferences

@Composable
internal fun VideoBackdropSettings(tv: Boolean) {
    if (tv) {
        SettingsCard(appText(R.string.watch_video_backdrop), Icons.Outlined.Palette, true) {
            VideoBackdropControls(true)
        }
    } else {
        LazyColumn(Modifier.testTag("settings-list"), contentPadding = PaddingValues(vertical = 16.dp)) {
            item { VideoBackdropControls(false) }
        }
    }
}

@Composable
private fun VideoBackdropControls(tv: Boolean) {
    val context = LocalContext.current
    val prefs = remember(context) { VideoBackdropPreferences(context) }
    var enabled by remember(prefs) { mutableStateOf(prefs.enabled) }
    var brightness by remember(prefs) { mutableIntStateOf(prefs.brightness) }
    var transition by remember(prefs) { mutableIntStateOf(prefs.transitionMs) }

    SettingsGroup(tv) {
        SettingsToggle(appText(R.string.watch_color_video_bars), enabled, {
            enabled = it
            prefs.enabled = it
        }, icon = Icons.Outlined.Palette)
        if (enabled) {
            SettingsDivider()
            BackdropChoice(Icons.Outlined.Brightness6, appText(R.string.watch_backdrop_brightness),
                brightness, listOf(25, 50, 75, 90, 100).associateWith { appText(R.string.watch_brightness_percent, it) }, tv) {
                brightness = it
                prefs.brightness = it
            }
            SettingsDivider()
            BackdropChoice(Icons.Outlined.Speed, appText(R.string.watch_backdrop_transition), transition, mapOf(
                300 to appText(R.string.watch_backdrop_quick),
                900 to appText(R.string.watch_backdrop_smooth),
                1500 to appText(R.string.watch_backdrop_extra_smooth),
            ), tv) {
                transition = it
                prefs.transitionMs = it
            }
        }
    }
}

@Composable
private fun BackdropChoice(icon: ImageVector, title: String, value: Int, choices: Map<Int, String>,
                           tv: Boolean, onSelect: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsActionRow(icon, title, choices[value].orEmpty(), tv) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                choices.forEach { (choice, label) ->
                    PreferenceChoice(label, choice == value, tv, modifier = Modifier.tvDialogStartFocus(tv && choice == value)) {
                        onSelect(choice)
                        open = false
                    }
                }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.tvFocusRing(tv), onClick = { open = false }) {
            Text(appText(R.string.watch_close))
        } },
    )
}
