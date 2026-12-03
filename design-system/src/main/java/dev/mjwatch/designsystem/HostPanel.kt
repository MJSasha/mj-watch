package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

internal enum class HostPanelKind { Maintenance, TorrServer, Jacred, Prowlarr }

@Composable internal fun HostPanel(
    s: WatchState,
    model: WatchModel,
    tv: Boolean,
    kind: HostPanelKind,
    limitsRevision: Int = 0,
    onDirty: (Boolean) -> Unit = {},
    onSearchAdmin: () -> Unit = {},
) {
    val api = remember(s.config, model.secrets) { ManagedApi(s.config, model.secrets) }
    val host = remember(api) { ManagedHost(api) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val pendingKey = "httpsHost:${s.config.scope}:$kind"
    var pending by remember(pendingKey) { mutableStateOf(model.secrets.get(pendingKey)) }
    var snapshot by remember(api, kind) { mutableStateOf<JSONObject?>(null) }
    var draft by remember(api, kind) { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var jacredDirty by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val fresh = host.read(when (kind) {
            HostPanelKind.TorrServer -> "torr/read"
            HostPanelKind.Jacred -> "jacred/status"
            HostPanelKind.Prowlarr -> "prowlarr/status"
            HostPanelKind.Maintenance -> "status"
        })
        if (kind == HostPanelKind.TorrServer) {
            val previous = snapshot
            val current = draft
            val next = if (previous != null && current != null) refreshTorrSettingsDraft(previous, current, fresh)
                else JSONObject(fresh.getJSONObject("settings").toString())
            draft = next
            onDirty(torrSettingsChanges(fresh, next).length() > 0)
        }
        snapshot = fresh
    }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        keyboard?.hide()
        busy = true
        message = ""
        scope.launch {
            try { action() }
            catch (failure: TimeoutCancellationException) { message = appText(R.string.management_the_operation_has_not_been_confirmed) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: MaintenanceFailure) {
                if (kind == HostPanelKind.Jacred) message = jacredError(failure.code)
                else message = safeError(failure)
            }
            catch (failure: Exception) { message = safeError(failure) }
            finally { busy = false }
        }
    }
    fun rememberOperation(id: String) {
        model.secrets.put(pendingKey, id)
        pending = id
    }
    suspend fun completeOperation(operationKind: String, id: String, request: JSONObject? = null): JSONObject {
        return try {
            val result = host.operation(operationKind, id, request)
            rememberOperation("")
            result
        } catch (failure: MaintenanceFailure) {
            rememberOperation("")
            throw failure
        } catch (failure: HttpFailure) {
            if (failure.status in setOf(400, 403, 404, 409)) rememberOperation("")
            throw failure
        }
    }
    fun applyTorr(current: JSONObject, changes: JSONObject, defaults: Boolean) {
        confirmation = appText(R.string.management_changing_torrserver_settings_may_affect_active) to {
            perform {
                val id = UUID.randomUUID().toString()
                val request = JSONObject().put("operationId", id).put("revision", current.getString("revision"))
                    .put("changes", changes).put("defaults", defaults).put("confirmed", true)
                rememberOperation(id)
                val result = completeOperation("torr", id, request)
                snapshot = result
                draft = JSONObject(result.getJSONObject("settings").toString())
                onDirty(false)
                message = appText(R.string.management_settings_saved_and_verified)
            }
        }
    }

    LaunchedEffect(api, kind, limitsRevision) { perform { refresh() } }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) OperationMessage(message, error = false)
    confirmation?.let { (text, action) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(appText(R.string.management_confirm_the_action)) },
            text = { Text(text) }, confirmButton = {
                TextButton(onClick = { confirmation = null; action() }, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.management_confirm)) }
            }, dismissButton = {
                TextButton(onClick = { confirmation = null }, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.management_cancel)) }
            })
    }
    val current = snapshot
    if (pending.isNotBlank()) {
        Action(appText(R.string.management_check_operation_result), tv, enabled = !busy) {
            perform {
                completeOperation(if (kind == HostPanelKind.TorrServer) "torr" else "maintenance", pending)
                refresh()
                message = appText(R.string.management_operation_completed)
            }
        }
    }
    if (current == null) {
        if (!busy) Action(appText(R.string.management_load_settings), tv, secondary = true) { perform { refresh() } }
        return
    }
    when (kind) {
        HostPanelKind.TorrServer -> {
            val settings = draft ?: return
            val changes = torrSettingsChanges(current, settings)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(current.optString("version"), style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = { perform { refresh() } }, enabled = !busy, modifier = Modifier.tvFocusRing(tv)) {
                    Text(appText(R.string.management_refresh_status))
                }
            }
            TorrServerEditor(current, settings, tv, onChange = { next ->
                draft = next
                onDirty(torrSettingsChanges(current, next).length() > 0)
            }, onDefaults = { if (!busy && pending.isBlank()) applyTorr(current, JSONObject(), true) })
            Action(appText(R.string.management_save_settings), tv, Modifier.fillMaxWidth(),
                enabled = !busy && pending.isBlank() && current.optBoolean("editable") &&
                    changes.length() > 0 && torrSettingsValid(current, settings)) { applyTorr(current, changes, false) }
            if (changes.length() > 0) TextButton(onClick = {
                draft = JSONObject(current.getJSONObject("settings").toString())
                onDirty(false)
            }, enabled = !busy, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.management_discard_changes)) }
        }
        HostPanelKind.Jacred -> {
            JacredEditor(current, tv, busy, { jacredDirty = it; onDirty(it) }, onRefresh = { perform { refresh() } }) { next ->
                perform {
                    val result = host.searchOperation("jacred", "start", next)
                    val operation = result.optJSONObject("operation")
                    if (operation?.optString("state") == "failed") throw MaintenanceFailure(operation.optString("code"))
                    snapshot = result
                    jacredDirty = false
                    onDirty(false)
                    model.managed.load("admin/jacred?view=overview")
                }
            }
            if (current.optBoolean("running")) Action(appText(R.string.management_open_admin_console), tv,
                enabled = !busy && !jacredDirty, secondary = true, onClick = onSearchAdmin)
        }
        HostPanelKind.Prowlarr -> {
            val operation = current.optJSONObject("operation")
            val installing = operation?.optString("state") == "running"
            val installed = current.optBoolean("installed")
            val running = current.optBoolean("ready")
            val configured = current.optBoolean("configured")
            val selected = current.optString("provider") == "prowlarr"
            SettingsCard("Prowlarr", Icons.Outlined.Search, tv) {
                Text(if (selected) appText(R.string.management_internal_search_with_prowlarr) else appText(R.string.management_internal_search_with_jacred))
                Text(when {
                    installing -> appText(R.string.management_installing_prowlarr)
                    configured -> appText(R.string.management_torrent_trackers_are_configured)
                    running -> appText(R.string.management_add_a_torrent_tracker_in_the)
                    installed -> appText(R.string.management_prowlarr_is_installed_the_service_is)
                    else -> appText(R.string.management_prowlarr_is_not_installed_yet)
                })
                if (operation?.optString("state") == "failed") SettingsHint(prowlarrInstallError(operation.optString("code")))
                Action(appText(R.string.management_refresh_status), tv, secondary = true, enabled = !busy) { perform { refresh() } }
                if (!running && !installing) Action(if (installed) appText(R.string.management_start_prowlarr) else appText(R.string.management_install_prowlarr), tv,
                    enabled = !busy) { perform { snapshot = host.searchOperation("prowlarr", "install") } }
                if (running) Action(appText(R.string.management_open_prowlarr_admin_console), tv, secondary = true, enabled = !busy, onClick = onSearchAdmin)
                if (selected || configured) Action(if (selected) appText(R.string.management_switch_search_to_jacred) else appText(R.string.management_use_prowlarr_for_search),
                    tv, enabled = !busy) {
                    perform { snapshot = host.write("prowlarr/" + if (selected) "jacred" else "prowlarr") }
                }
            }
        }
        HostPanelKind.Maintenance -> {
            var password by remember { mutableStateOf("") }
            var newPassword by remember { mutableStateOf("") }
            var archive by remember { mutableStateOf("") }
            var passphrase by remember { mutableStateOf("") }
            fun submit(action: String, parameters: JSONObject = JSONObject()) {
                confirmation = appText(R.string.management_the_operation_may_interrupt_active_playback) to {
                    perform {
                        val id = UUID.randomUUID().toString()
                        val request = parameters.put("operationId", id).put("action", action)
                            .put("confirmed", true).put("adminPassword", password)
                        password = ""
                        passphrase = ""
                        rememberOperation(id)
                        completeOperation("maintenance", id, request)
                        message = appText(R.string.management_operation_completed)
                    }
                }
            }
            SettingsCard(appText(R.string.management_services), Icons.Outlined.Build, tv) {
                ServerSecret(password, { password = it }, appText(R.string.management_owner_password))
                val available = !busy && pending.isBlank() && password.isNotBlank()
                Action(appText(R.string.management_restart_services), tv, enabled = available) { submit("restart") }
                Action(appText(R.string.management_clear_torrserver_cache), tv, secondary = true, enabled = available) { submit("clear-cache") }
                SettingsDisclosure(appText(R.string.management_restore_from_backup), appText(R.string.management_restores_data_and_requires_signing_in), Icons.Outlined.Restore, tv) {
                    ServerField(archive, { archive = it }, appText(R.string.management_name_of_the_mjwb_archive))
                    ServerSecret(passphrase, { passphrase = it }, appText(R.string.management_archive_passphrase))
                    Action(appText(R.string.management_restore_from_backup_2), tv, secondary = true,
                        enabled = available && archive.matches(Regex("[A-Za-z0-9_-]+\\.mjwb")) && passphrase.length >= 16) {
                        submit("restore", JSONObject().put("archive", archive).put("passphrase", passphrase))
                    }
                }
            }
            SettingsCard(appText(R.string.management_owner_password), Icons.Outlined.Lock, tv) {
                ServerSecret(newPassword, { newPassword = it }, appText(R.string.management_new_owner_password))
                SettingsHint(appText(R.string.management_if_a_password_is_already_set))
                Action(appText(R.string.management_save_owner_password), tv, enabled = !busy && newPassword.length >= 10) {
                    perform {
                        api.authorized("admin/owner/password", "POST", JSONObject().put("current", password).put("password", newPassword))
                        password = ""
                        newPassword = ""
                        message = appText(R.string.management_owner_password_saved)
                    }
                }
            }
        }
    }
}
