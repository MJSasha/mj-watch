package dev.mjwatch.playback

import dev.mjwatch.core.appText
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.IOException
import kotlinx.coroutines.launch

private val RatingColors = darkColorScheme(
    primary = PlayerMint,
    onPrimary = Color(0xFF10332F),
    primaryContainer = Color(0xFF24413F),
    onPrimaryContainer = PlayerMint,
    surface = Color(0xFF1D2633),
    onSurface = Color(0xFFF0F6F9),
    onSurfaceVariant = Color(0xFFA9BAC6),
    outlineVariant = Color(0xFF354654),
    error = Color(0xFFFFB3A9),
)

@Composable
fun TitleRatingDialog(
    title: String,
    savedScore: Int?,
    tv: Boolean,
    rateLabel: String = appText(R.string.player_rate_movie),
    onDismiss: () -> Unit,
    onSave: suspend (Int?) -> Unit,
) {
    var score by rememberSaveable(savedScore) { mutableStateOf(savedScore) }
    var focusedScore by remember { mutableStateOf<Int?>(null) }
    val displayedScore = focusedScore ?: score
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun save(value: Int?) {
        if (saving) return
        saving = true
        error = ""
        scope.launch {
            try {
                onSave(value)
                onDismiss()
            } catch (_: IOException) {
                error = appText(R.string.player_rating_save_failed)
            } finally {
                saving = false
            }
        }
    }
    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val focus = remember { FocusRequester() }
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(tv, windowFocused) {
            if (tv && windowFocused) {
                withFrameNanos {}
                focus.requestFocus()
            }
        }
        MaterialTheme(colorScheme = RatingColors) {
            Surface(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
                    .widthIn(max = 600.dp).fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = RatingColors.surface,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val description = displayedScore?.let { appText(R.string.player_rating_out_of_ten, it) }
                        ?: appText(R.string.player_rating_choose_score)
                    Surface(
                        modifier = Modifier.testTag("rating-preview").clearAndSetSemantics {
                            contentDescription = description
                            liveRegion = LiveRegionMode.Polite
                        },
                        shape = MaterialTheme.shapes.large,
                        color = RatingColors.primaryContainer,
                        contentColor = RatingColors.onPrimaryContainer,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Star, null, Modifier.size(24.dp))
                            Text(displayedScore?.toString() ?: "–", style = MaterialTheme.typography.headlineLarge)
                            Text("/10", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(if (savedScore == null) rateLabel else appText(R.string.player_my_rating),
                        style = MaterialTheme.typography.labelLarge,
                        color = RatingColors.primary)
                    Text(title, style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val singleRow = maxWidth >= 480.dp ||
                            !tv && maxWidth >= 300.dp && LocalDensity.current.fontScale <= 1.3f
                        val columns = if (singleRow) 10 else (maxWidth / 48.dp).toInt().coerceIn(1, 5)
                        val rowWidth = if (singleRow) maxWidth else 56.dp * columns
                        val stagger = if (singleRow && !tv) ((480.dp - maxWidth) * .09f).coerceIn(0.dp, 18.dp) else 0.dp
                        val iconSize = if (singleRow) (maxWidth / 10 - 8.dp).coerceIn(22.dp, 28.dp) else 28.dp
                        Column(
                            Modifier.fillMaxWidth().selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            (1..10).chunked(columns).forEach { row ->
                                Row(Modifier.widthIn(max = rowWidth).fillMaxWidth()) {
                                    row.forEach { value ->
                                        Box(Modifier.weight(1f).height(48.dp + stagger)) {
                                            val active = score == value
                                            Surface(
                                                onClick = { score = value },
                                                enabled = !saving,
                                                modifier = (if (tv && value == (savedScore ?: 1)) {
                                                    Modifier.focusRequester(focus)
                                                } else Modifier).fillMaxWidth().height(48.dp).align(
                                                    if (value % 2 == 0) Alignment.BottomCenter else Alignment.TopCenter,
                                                ).then(if (tv) Modifier.onFocusChanged {
                                                    if (it.isFocused) focusedScore = value
                                                    else if (focusedScore == value) focusedScore = null
                                                } else Modifier).ratingFocus(tv).testTag("rating-score-$value")
                                                    .semantics {
                                                        selected = active
                                                        contentDescription = appText(R.string.player_rating_out_of_ten, value)
                                                        role = Role.RadioButton
                                                    },
                                                shape = MaterialTheme.shapes.small,
                                                color = if (displayedScore == value) RatingColors.primaryContainer
                                                    else Color.Transparent,
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    val filled = value <= (displayedScore ?: 0)
                                                    Icon(
                                                        if (filled) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(iconSize),
                                                        tint = if (filled) RatingColors.primary else RatingColors.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        appText(if (tv) R.string.player_rating_tv_hint else R.string.player_rating_touch_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (error.isNotEmpty()) {
                        Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error)
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (savedScore != null) {
                            TextButton(onClick = { save(null) }, enabled = !saving, modifier = Modifier.ratingFocus(tv)) {
                                Text(appText(R.string.player_delete_rating), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.ratingFocus(tv)) {
                            Text(appText(R.string.player_cancel))
                        }
                        Button(onClick = { save(score) }, enabled = !saving && score != null,
                            modifier = Modifier.ratingFocus(tv).testTag("rating-save")) {
                            Text(appText(R.string.player_save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.ratingFocus(tv: Boolean): Modifier {
    if (!tv) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.border(
        2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
        MaterialTheme.shapes.small,
    )
}
