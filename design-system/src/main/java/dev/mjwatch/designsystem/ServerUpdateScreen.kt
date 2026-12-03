package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

@Composable internal fun ServerUpdateScreen(s: WatchState, model: WatchModel, tv: Boolean) {
    val context = LocalContext.current
    val host = remember(s.config, model.secrets) { ManagedHost(ManagedApi(s.config, model.secrets)) }
    val bundledVersion = remember(context) {
        runCatching { ServerBundles(context).bundledVersion() }.getOrNull()
    }
    val account by model.managed.state.collectAsState()
    val installed = account.data?.takeIf { account.scope == s.config.scope }?.optString("version").orEmpty()
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val pendingKey = "httpsUpdate:${s.config.scope}"
    var pending by remember(pendingKey) {
        mutableStateOf(runCatching { JSONObject(model.secrets.get(pendingKey)) }.getOrNull())
    }
    var candidate by remember(host) { mutableStateOf(bundledVersion) }
    var busy by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var completed by remember { mutableStateOf("") }

    LaunchedEffect(host) {
        try {
            available = host.read("status").optBoolean("available")
            if (available) {
                try { candidate = host.read("update/available").getString("version") }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* The bundled version can still be considered. */ }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpFailure) {
            message = if (failure.status == 404) appText(R.string.management_before_you_can_manage_the_server) else safeError(failure)
        } catch (failure: Exception) {
            message = safeError(failure)
        }
    }

    fun update(version: String, id: String, request: JSONObject?) {
        if (busy) return
        busy = true
        keyboard?.hide()
        message = appText(R.string.management_the_server_is_verifying_the_package)
        scope.launch {
            try {
                val result = host.operation("maintenance", id, request)
                check(result.optBoolean("verified")) { appText(R.string.management_the_server_did_not_confirm_the) }
                completed = version
                message = ""
                pending = null
                model.secrets.put(pendingKey, "")
                model.managed.load("admin/status")
            } catch (_: TimeoutCancellationException) {
                message = appText(R.string.management_verification_is_still_in_progress_check)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: MaintenanceFailure) {
                message = serverUpdateFailure(failure.code)
                pending = null
                model.secrets.put(pendingKey, "")
            } catch (failure: HttpFailure) {
                message = safeError(failure)
                if (failure.status in setOf(400, 403, 404, 409)) {
                    pending = null
                    model.secrets.put(pendingKey, "")
                }
            } catch (failure: Exception) {
                message = safeError(failure)
            } finally {
                busy = false
            }
        }
    }

    Text(appText(R.string.management_server_update), fontSize = 28.sp, fontWeight = FontWeight.Bold)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) OperationMessage(message, error = !busy)
    if (completed.isNotBlank()) {
        Text(appText(R.string.management_server_updated_to_https_the_database, completed.toString()))
        Action(appText(R.string.management_done_2), tv) { model.page("server-maintenance") }
        return
    }
    val previous = pending
    if (previous != null) {
        Action(appText(R.string.management_check_update_result), tv, enabled = !busy) {
            update(previous.getString("version"), previous.getString("operationId"), null)
        }
        return
    }
    if (!available) return

    ServerUpdateForm(installed, candidate, tv, busy) { version, passphrase, ownerPassword ->
        val id = UUID.randomUUID().toString()
        val job = JSONObject().put("operationId", id).put("version", version)
        model.secrets.put(pendingKey, job.toString())
        pending = job
        val request = JSONObject(job.toString()).put("action", "update").put("confirmed", true)
            .put("passphrase", passphrase).put("adminPassword", ownerPassword)
        update(version, id, request)
    }
}

@Composable fun ServerUpdateForm(
    installed: String,
    candidate: String?,
    tv: Boolean,
    busy: Boolean,
    onStart: (version: String, backupPassphrase: String, ownerPassword: String) -> Unit,
) {
    var ownerPassword by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    SettingsCard(appText(R.string.management_signed_server_package), Icons.Outlined.SystemUpdate, tv) {
        Text(appText(R.string.management_installed_version, (installed.ifBlank { appText(R.string.management_version_unverified) }).toString()))
        Text(appText(R.string.management_available_version, (candidate ?: appText(R.string.management_version_not_found)).toString()))
        if (candidate != null && newerServerVersion(candidate, installed)) {
            ServerSecret(ownerPassword, { ownerPassword = it }, appText(R.string.management_owner_password))
            ServerSecret(passphrase, { passphrase = it }, appText(R.string.management_backup_passphrase))
            ServerSecret(repeated, { repeated = it }, appText(R.string.management_repeat_passphrase))
            SettingsHint(appText(R.string.management_keep_the_passphrase_to_restore_the))
            Action(appText(R.string.management_start_update), tv, Modifier.fillMaxWidth(), enabled = !busy && ownerPassword.isNotBlank() &&
                passphrase.length in 16..1024 && passphrase == repeated) { confirmed = true }
        }
    }
    if (confirmed && candidate != null) AlertDialog(
        onDismissRequest = { confirmed = false },
        title = { Text(appText(R.string.management_install_version, candidate.toString())) },
        text = { Text(appText(R.string.management_the_server_will_create_an_encrypted)) },
        confirmButton = {
            TextButton(onClick = {
                confirmed = false
                onStart(candidate, passphrase, ownerPassword)
                passphrase = ""
                repeated = ""
                ownerPassword = ""
            }, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.management_install)) }
        },
        dismissButton = { TextButton(onClick = { confirmed = false }, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.management_cancel)) } },
    )
}

private fun newerServerVersion(candidate: String, current: String): Boolean {
    val newer = candidate.split('.').mapNotNull(String::toIntOrNull)
    val older = current.split('.').mapNotNull(String::toIntOrNull)
    if (newer.size != 3 || older.size != 3) return false
    return newer.zip(older).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } == true
}
