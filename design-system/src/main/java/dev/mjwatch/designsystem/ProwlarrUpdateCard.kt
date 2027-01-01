package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.appText
import org.json.JSONObject

@Composable
internal fun ProwlarrUpdateCard(
    status: JSONObject,
    checked: JSONObject?,
    tv: Boolean,
    available: Boolean,
    onCheck: () -> Unit,
    onUpdate: (version: String, password: String) -> Unit,
) {
    val installed = checked?.optString("version").orEmpty().ifBlank { status.optString("version") }
    val candidate = checked?.takeIf { it.optBoolean("updateAvailable") }
        ?.optString("latestVersion")?.takeIf { it.isNotBlank() }
    var confirming by remember(candidate) { mutableStateOf(false) }
    SettingsCard(appText(R.string.prowlarr_update_title), Icons.Outlined.SystemUpdate, tv) {
        Text(appText(R.string.management_installed_version, installed.ifBlank { appText(R.string.management_version_unverified) }))
        val operation = status.optJSONObject("operation")
        if (checked == null && status.optBoolean("ready") && operation?.optString("action") == "update" && operation.optString("state") == "complete" && installed.isNotBlank()) {
            OperationMessage(appText(R.string.prowlarr_updated, installed), error = false)
        }
        if (!status.optBoolean("supportsUpdate")) {
            SettingsHint(appText(R.string.prowlarr_update_requires_server))
        } else if (status.optBoolean("ready")) {
            if (candidate != null) {
                Text(appText(R.string.management_available_version, candidate))
                Action(appText(R.string.prowlarr_start_update), tv, enabled = available) { confirming = true }
            } else if (checked?.optBoolean("updateAvailable") == false) {
                Text(appText(R.string.prowlarr_up_to_date))
            }
            Action(appText(R.string.prowlarr_check_for_updates), tv, secondary = true, enabled = available, onClick = onCheck)
        }
    }
    if (confirming && candidate != null) {
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(appText(R.string.prowlarr_confirm_update, candidate)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(appText(R.string.prowlarr_update_interrupts_search))
                    ServerSecret(password, { password = it }, appText(R.string.management_owner_password))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdate(candidate, password)
                        password = ""
                        confirming = false
                    },
                    enabled = available && password.isNotBlank(),
                    modifier = Modifier.tvFocusRing(tv),
                ) { Text(appText(R.string.prowlarr_start_update)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }, modifier = Modifier.tvFocusRing(tv)) {
                    Text(appText(R.string.management_cancel))
                }
            },
        )
    }
}

internal fun prowlarrRequestError(code: String): String? = when (code) {
    "update_check_failed" -> appText(R.string.prowlarr_update_check_failed)
    "update_changed" -> appText(R.string.prowlarr_update_changed)
    "busy" -> appText(R.string.prowlarr_operation_busy)
    "unsupported_architecture", "service_unavailable" -> prowlarrInstallError(code)
    else -> null
}

internal fun prowlarrUpdateError(code: String): String = when (code) {
    "backup_failed" -> appText(R.string.prowlarr_backup_failed)
    "update_rolled_back" -> appText(R.string.prowlarr_update_rolled_back)
    "rollback_failed" -> appText(R.string.prowlarr_rollback_failed)
    "unsafe_archive" -> appText(R.string.prowlarr_unsafe_archive)
    "download_failed", "checksum_mismatch" -> prowlarrInstallError(code)
    else -> prowlarrRequestError(code) ?: appText(R.string.prowlarr_update_failed)
}
