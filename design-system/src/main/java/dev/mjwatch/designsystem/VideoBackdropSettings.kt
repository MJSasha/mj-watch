package dev.mjwatch.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.appText
import dev.mjwatch.playback.VideoBackdropPreferences
import dev.mjwatch.playback.drawPlayerSliderThumb
import kotlin.math.abs
import kotlin.math.roundToInt

private val backdropBrightnessLevels = listOf(25, 50, 75, 90, 100)

@Composable
internal fun VideoBackdropSettings(tv: Boolean) {
    if (tv) {
        SettingsCard(appText(R.string.watch_video_backdrop), Icons.Outlined.Palette, true) {
            VideoBackdropControls(true)
        }
    } else {
        LazyColumn(Modifier.testTag("settings-list"), contentPadding = PaddingValues(vertical = 16.dp)) {
            item { Column { VideoBackdropControls(false) } }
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
            val setBrightness: (Int) -> Unit = {
                brightness = it
                prefs.brightness = it
            }
            if (tv) {
                BackdropChoice(Icons.Outlined.Brightness6, appText(R.string.watch_backdrop_brightness), brightness,
                    backdropBrightnessLevels.associateWith { appText(R.string.watch_brightness_percent, it) }, true, setBrightness)
            } else {
                BackdropBrightnessSlider(brightness, setBrightness)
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
    if (!tv) {
        Spacer(Modifier.height(20.dp))
        VideoBackdropPreview(enabled, brightness, transition)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun BackdropBrightnessSlider(brightness: Int, onSelect: (Int) -> Unit) {
    val title = appText(R.string.watch_backdrop_brightness)
    val levels = backdropBrightnessLevels
    val step = levels.indices.minBy { abs(levels[it] - brightness) }
    val percentage = appText(R.string.watch_brightness_percent, levels[step])
    val accent = MaterialTheme.colorScheme.primary
    val animatedStep = animateFloatAsState(step.toFloat(), tween(180), label = "Backdrop brightness").value
    val slider = remember {
        SliderState(value = step.toFloat(), steps = levels.size - 2, valueRange = 0f..levels.lastIndex.toFloat()).apply {
            // Gestures still snap to the steps. Only the rendered position can sit between them.
            shouldAutoSnap = false
        }
    }
    SideEffect {
        slider.value = animatedStep
        slider.onValueChange = { value ->
            val selected = levels[value.roundToInt()]
            if (selected != brightness) onSelect(selected)
        }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(Icons.Outlined.Brightness6, null, Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(percentage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Slider(
                state = slider,
                thumb = { Canvas(Modifier.size(18.dp)) { drawPlayerSliderThumb(accent) } },
                track = {
                    SliderDefaults.Track(it, Modifier.height(6.dp), thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp)
                },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = title
                    stateDescription = percentage
                },
            )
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
