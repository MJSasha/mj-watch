package dev.mjwatch.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.Config
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.core.appText
import dev.mjwatch.playback.RemotePlaybackService
import dev.mjwatch.playback.joinWatchParty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun WatchPartyEntry(config: Config, tv: Boolean, inHeader: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by rememberSaveable(config.userId) { mutableStateOf(false) }
    var code by rememberSaveable(config.userId) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    fun close() {
        dialog = false
        code = ""
        error = 0
    }
    if (inHeader) {
        IconButton(onClick = { dialog = true }, modifier = Modifier.size(48.dp)
            .background(MaterialTheme.colorScheme.surface, CircleShape).testTag("watch-party-header")) {
            Icon(Icons.Outlined.Group, appText(R.string.watch_party_header))
        }
    } else {
        Action(appText(R.string.watch_party_join_room), tv, Modifier.testTag("watch-party-entry"),
            secondary = true, icon = Icons.Outlined.Group) { dialog = true }
    }
    if (dialog) AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(appText(R.string.watch_party_join_room)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(appText(R.string.watch_party_join_hint))
                NavigationTextField(code, {
                    code = it.filter { char -> char in '0'..'9' }.take(8)
                    error = 0
                }, modifier = Modifier.fillMaxWidth().tvDialogStartFocus(tv).tvFieldNavigation().testTag("watch-party-code"),
                    label = { Text(appText(R.string.watch_party_code)) }, singleLine = true, enabled = !busy,
                    isError = error != 0, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = if (error == 0) null else ({
                        Text(appText(error), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }),
                )
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.heightIn(min = 48.dp).tvFocusRing(tv), enabled = code.length == 8 && !busy,
                onClick = {
                    busy = true
                    error = 0
                    scope.launch {
                        try {
                            context.openWatchParty(config, code, tv)
                            close()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = watchPartyError(e)
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(appText(if (busy) R.string.watch_party_joining else R.string.watch_party_join)) }
        },
        dismissButton = {
            TextButton({ close() }, Modifier.heightIn(min = 48.dp).tvFocusRing(tv), enabled = !busy) {
                Text(appText(R.string.watch_cancel_2))
            }
        },
    )
}


internal suspend fun Context.openWatchParty(config: Config, code: String, tv: Boolean) {
    val intent = joinWatchParty(applicationContext, config, code, !tv)
    if (!tv) RemotePlaybackService.disconnect(this)
    startActivity(intent)
}

internal fun watchPartyError(error: Exception): Int {
    val http = error as? HttpFailure ?: return R.string.watch_party_join_failed
    return when (runCatching { JSONObject(http.responseBody.orEmpty()).optString("code") }.getOrNull()) {
        "party_not_found" -> R.string.watch_party_code_invalid
        "party_full" -> R.string.watch_party_full
        "party_already_hosting" -> R.string.watch_party_already_hosting
        "not_found" -> R.string.watch_party_update_server
        "rate_limited" -> R.string.watch_party_rate_limited
        else -> R.string.watch_party_join_failed
    }
}
