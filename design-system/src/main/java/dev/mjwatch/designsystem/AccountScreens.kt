package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mjwatch.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable internal fun AccountLinks(s:WatchState,model:WatchModel,tv:Boolean) {
    val state by model.managed.state.collectAsState()
    val account = state.takeIf { it.scope == s.config.scope }
    val me = account?.me
    MenuGroup(tv) {
        AccountSwitcher(s.config,model,tv)
        MenuDivider(tv)
        MenuRow(Icons.Outlined.Devices, appText(R.string.menu_devices), tv, detail = syncStatus(account),
            error = account?.reauthRequired == true || account?.syncFailed == true) {
            model.page("managed-account")
        }
        if (me?.optString("role") == "admin") {
            MenuDivider(tv)
            MenuRow(Icons.Outlined.AdminPanelSettings, appText(R.string.menu_server), tv,
                detail = s.config.managedUrl.removePrefix("https://").trimEnd('/')) { model.page("server-overview") }
        }
    }
}

private fun syncStatus(account: ManagedState?): String = when {
    account?.reauthRequired == true -> appText(R.string.watch_sign_in_again_2)
    account?.syncFailed == true -> account.syncMessage
    account?.pending?.isNotEmpty() == true -> appText(R.string.management_changes_waiting_to_sync, account.pending.size.toString())
    account != null && account.syncMessage.isNotBlank() -> account.syncMessage
    else -> appText(R.string.management_checking_sync)
}

@Composable internal fun DeviceSettings(model:WatchModel,tv:Boolean) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=16.dp)) {
        DiagnosticsSettings(model.diagnostics,tv)
    }
}

@Composable private fun DiagnosticsSettings(diagnostics:Diagnostics,tv:Boolean) {
    val enabled by diagnostics.enabled.collectAsStateWithLifecycle()
    val available by diagnostics.available.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var message by remember {mutableStateOf("")}
    SettingsDisclosure(appText(R.string.management_diagnostics),appText(R.string.management_send_to_the_mjwatch_server),Icons.Outlined.Info,tv) {
        if (available) {
            SettingsToggle(appText(R.string.management_send_diagnostics),enabled,{value ->
                scope.launch {
                    try {
                        diagnostics.setEnabled(value)
                        message=""
                    } catch (_:java.io.IOException) {
                        message=appText(R.string.management_could_not_save_the_setting)
                    }
                }
            },description=appText(R.string.management_events_from_this_device_are_sent))
        } else SettingsHint(appText(R.string.management_sign_in_to_your_mjwatch_server))
        if(message.isNotEmpty()) SettingsHint(message)
    }
}
@Composable internal fun AccountScreen(s:WatchState,model:WatchModel,tv:Boolean,scanQr:(()->Unit)?=null) {
    val controller=model.managed
    val qr by controller.qr.phone.collectAsState()
    val raw by controller.state.collectAsState()
    val managed=raw.takeIf {it.scope==s.config.scope} ?: ManagedState()
    var confirm by remember(s.page) {mutableStateOf<Pair<String,()->Unit>?>(null)}
    var logout by remember {mutableStateOf(false)}
    val accounts by controller.accounts.collectAsStateWithLifecycle()
    val name = accounts.firstOrNull { it.scope == s.config.scope }?.name
        ?: managed.me?.optString("name")?.takeIf { it.isNotBlank() } ?: s.config.userId
    LaunchedEffect(s.page,s.config.scope,s.config.managedUrl) {if(s.page=="managed-devices"){controller.state.first { !it.busy };controller.load("devices")}}
    confirm?.let {(text,action)->AlertDialog(onDismissRequest={confirm=null},title={Text(text)},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null;action()}){Text(appText(R.string.management_confirm))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null}){Text(appText(R.string.management_cancel))}})}
    if (logout) {
        var keepData by remember { mutableStateOf(true) }
        MenuDialog(appText(R.string.menu_sign_out, name), appText(R.string.menu_sign_out_hint), tv, { logout = false }, choices = {
            if (managed.pending.isNotEmpty()) Text(appText(R.string.management_changes_waiting_to_sync, managed.pending.size.toString()))
            MenuChoice(appText(R.string.menu_keep), keepData, tv, Modifier.tvDialogStartFocus(tv),
                appText(R.string.menu_keep_hint)) { keepData = true }
            MenuChoice(appText(R.string.menu_remove), !keepData, tv,
                description = appText(R.string.menu_remove_hint)) { keepData = false }
        }) {
            FilledTonalButton(onClick = {
                logout = false
                controller.logout(!keepData) { model.page("connection-choice") }
            }, enabled = !managed.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFocusRing(tv)) {
                Text(appText(if (keepData) R.string.management_sign_out_of_account else R.string.menu_sign_out_remove),
                    color = MaterialTheme.colorScheme.error)
            }
            Action(appText(R.string.management_cancel), tv, Modifier.fillMaxWidth(), secondary = true) { logout = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        if (s.page != "managed-account") Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(when(s.page){"managed-devices"->appText(R.string.management_devices);"managed-pairing"->appText(R.string.management_connect_a_device);else->managed.me?.optString("name") ?: appText(R.string.management_account)},fontSize=26.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f).semantics {heading()})
            if(scanQr!=null&&s.page in setOf("managed-account","managed-pairing")) FilledTonalIconButton(
                onClick={model.page("managed-pairing");scanQr()},
                enabled=!managed.busy&&qr.stage !in setOf("sending","waiting","approving"),
                modifier=Modifier.size(48.dp)
            ) {Icon(Icons.Outlined.QrCodeScanner,appText(R.string.management_scan_qr_code))}
        }
        if(managed.busy && s.page != "managed-devices")LinearProgressIndicator(Modifier.fillMaxWidth())
        OperationMessage(managed.message.takeUnless {s.page=="managed-account"&&it==managed.syncMessage}.orEmpty())
        when(s.page) {
            "managed-devices"->{
                val devices=managed.data?.takeIf {it.has("devices")}?.let {managedDevices(it)}
                LoadingLayout(devices == null) {
                    if (devices == null && !managed.reauthRequired && s.config.historyEnabled &&
                        (managed.busy || managed.message.isBlank())
                    ) ListSkeleton(appText(R.string.management_loading_devices), rows = 2, thumbnail = true)
                    if(devices?.isEmpty()==true){Text(appText(R.string.management_no_devices_yet));Text(appText(R.string.management_devices_will_appear_after_the_first))}
                    devices?.forEach {device->key(device.id){DeviceRow(device,device.id==managed.me?.optString("deviceId"),s,model,tv){confirm=appText(R.string.management_remove_from_the_list_access_will, (device.name).toString()) to {controller.action("devices/${device.id}","DELETE",reload="devices")}}}}
                }
                Action(appText(R.string.management_refresh_devices),tv,secondary=true,loading=managed.busy && devices != null,
                    enabled=!managed.busy){controller.load("devices")}
            }
            "managed-pairing"->{
                DisposableEffect(Unit){onDispose{controller.qr.cancelPhone()}}
                SettingsCard(appText(R.string.management_connect_by_qr_code),Icons.Outlined.QrCodeScanner,tv){SettingsHint(appText(R.string.management_open_the_sign_in_qr_code))}
                if(qr.stage in setOf("sending","waiting","approving")) {
                    CircularProgressIndicator()
                    Text(when(qr.stage){"sending"->appText(R.string.management_sending_settings_to_the_device);"approving"->appText(R.string.management_confirming_the_device);else->appText(R.string.management_choose_connect_on_the_new_device)},modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                }
                if(qr.stage=="preview") {
                    SettingsCard(appText(R.string.management_confirm_the_device),Icons.Outlined.Devices,tv){
                    Text(appText(R.string.management_device, (qr.device).toString()),fontWeight=FontWeight.Medium)
                    Text(appText(R.string.management_account_2, (qr.account).toString()))
                    val shown=qr
                    Action(appText(R.string.management_connect_a_device),tv){controller.qr.approvePhone(shown)}
                    }
                }
                OperationMessage(qr.message,error=qr.stage=="error")
                if(qr.stage.isNotBlank()&&qr.stage!="approved")Action(appText(R.string.management_cancel_connection),tv,secondary=true){controller.qr.cancelPhone()}
                SettingsDisclosure(appText(R.string.management_enter_code_manually),appText(R.string.management_transfer_settings_and_enter_a_six),Icons.Outlined.Password,tv) {
                var code by rememberSaveable {mutableStateOf("")}
                val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)controller.exportTvSetup(uri)}
                Text(appText(R.string.management_for_the_first_connection_save_the))
                Action(appText(R.string.management_save_tv_settings),tv,secondary=true,enabled=!managed.busy){exporter.launch("mjwatch-tv.json")}
                val ca=model.secrets.get("ca:${endpoint(s.config.managedUrl).origin()}")
                if(ca.isNotBlank()) {
                    Text(appText(R.string.management_server_certificate_fingerprint),fontWeight=FontWeight.Medium)
                    Text(managedCaFingerprint(ca),fontSize=16.sp)
                }
                Text(appText(R.string.management_when_the_tv_shows_a_code))
                NavigationTextField(code,{code=it},label={Text(appText(R.string.management_tv_code))},singleLine=true,modifier=Modifier.fillMaxWidth().tvFieldNavigation())
                Action(appText(R.string.management_verify_tv),tv,enabled=code.matches(Regex("[0-9]{6}"))&&!managed.busy){controller.action("pairing/lookup","POST",JSONObject().put("code",code))}
                managed.data?.optJSONObject("pairing")?.takeIf {it.optString("code")==code}?.let {pair->
                    Text(appText(R.string.management_device_user, (pair.getString("device")).toString(), (managed.me?.optString("name")).toString()))
                    Action(appText(R.string.management_add_tv),tv,enabled=!managed.busy){confirm=appText(R.string.management_add_to_the_account, (pair.getString("device")).toString(), (managed.me?.optString("name")).toString()) to {controller.action("pairing/${pair.getString("code")}/approve","POST",JSONObject().put("code",pair.getString("code")),reload="devices");code=""}}
                }
                }
            }
            else->{
                MenuGroup(tv) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccountInitial(name, 0)
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(s.config.managedUrl.removePrefix("https://").trimEnd('/'),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (managed.moveStatus != ServerMoveStatus.CHECKING && managed.moveStatus != ServerMoveStatus.RETRY) {
                            Text(syncStatus(managed), style = MaterialTheme.typography.titleMedium,
                                color = if (managed.syncFailed || managed.reauthRequired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (managed.syncedAt > 0 && managed.pending.isEmpty() && managed.syncMessage == appText(R.string.management_synced))
                            Text(appText(R.string.menu_sync_info), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ServerMoveStatusMessage(managed.moveStatus,tv,managed.busy,controller::syncNow)
                        FilledTonalButton(onClick = { controller.syncNow() }, enabled = !managed.busy,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvFocusRing(tv)) {
                            Text(appText(R.string.management_sync_now))
                        }
                    }
                }
                MenuHeading(appText(R.string.management_devices))
                MenuGroup(tv) {
                    MenuRow(Icons.Outlined.Devices, appText(R.string.menu_my_devices), tv) { model.page("managed-devices") }
                    MenuDivider(tv)
                    if (scanQr == null) MenuRow(Icons.Outlined.DevicesOther, appText(R.string.management_connect_a_device), tv,
                        detail = appText(R.string.management_use_a_connection_code)) { model.page("managed-pairing") }
                    else MenuRow(Icons.Outlined.QrCodeScanner, appText(R.string.menu_scan_qr), tv,
                        modifier = Modifier.semantics { contentDescription = appText(R.string.management_scan_qr_code) }) {
                        if (!managed.busy && qr.stage !in setOf("sending","waiting","approving")) {
                            model.page("managed-pairing")
                            scanQr()
                        }
                    }
                }
                val history by model.scopedLibrary.collectAsState()
                managed.pending.filter {it.conflict.isNotBlank()}.forEach {pending->
                    val local=JSONObject(pending.json)
                    val title=history.entries.firstOrNull {it.id==local.optString("releaseId")}?.title ?: local.optString("title",local.optString("path",pending.entityKey))
                    SettingsCard(appText(R.string.management_conflict, title.toString()),Icons.Outlined.SyncProblem,tv){
                    if(pending.kind=="progress") {
                        val remote=runCatching{JSONObject(pending.conflict).optJSONObject("entity")?.optJSONObject("value")}.getOrNull()
                        Text(appText(R.string.management_on_this_device_sec_on_the, (local.optLong("positionMs")/1000).toString(), (remote?.optLong("positionMs")?.div(1000) ?: appText(R.string.management_no_position)).toString()))
                    }
                    Action(appText(R.string.management_use_server_version),tv,secondary=true){controller.resolve(pending,false)}
                    Action(appText(R.string.management_use_this_version),tv){confirm=appText(R.string.management_replace_the_current_server_version_with) to {controller.resolve(pending,true)}}
                    }
                }
                var advanced by rememberSaveable {mutableStateOf(false)}
                MenuHeading(appText(R.string.menu_data))
                MenuGroup(tv) {
                    MenuRow(Icons.Outlined.MoreHoriz, appText(R.string.management_import_previous_history), tv) { advanced = !advanced }
                    MenuDivider(tv)
                    DiagnosticsSettings(model.diagnostics,tv)
                }
                if(advanced) {
                    var count by remember {mutableIntStateOf(0)}
                    LaunchedEffect(s.config.scope){count=model.dao.library().first().count {it.openedAt>0}+model.dao.progress().first().size}
                    if(count==0)Text(appText(R.string.management_no_previous_history_to_import))
                    Action(appText(R.string.management_import_previous_history_2, count.toString()),tv,secondary=true,enabled=count>0&&!managed.busy){confirm=appText(R.string.management_import_records_into_the_account_on, count.toString(), (managed.me?.optString("name")).toString(), (s.config.managedUrl).toString()) to {controller.importLegacy()}}
                }
                MenuRow(Icons.AutoMirrored.Outlined.ExitToApp, appText(R.string.management_sign_out_of_account), tv,
                    error = true, chevron = false) { logout = true }
            }
        }
    }
}
