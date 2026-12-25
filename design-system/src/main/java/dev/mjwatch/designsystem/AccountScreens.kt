package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
    val status = when {
        account?.reauthRequired == true -> appText(R.string.watch_sign_in_again_2)
        account != null && account.pending.isNotEmpty() ->
            appText(R.string.management_changes_waiting_to_sync, account.pending.size.toString())
        account != null && account.syncedAt > 0 && account.syncMessage.isNotBlank() -> account.syncMessage
        else -> s.config.managedUrl.removePrefix("https://").trimEnd('/')
    }
    SettingsGroup(tv) {
        AccountSwitcher(s.config,model,tv)
        SettingsActionRow(Icons.Outlined.ManageAccounts,appText(R.string.management_account_and_sync),status,tv){model.page("managed-account")}
        if(me?.optString("role")=="admin") {
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.AdminPanelSettings,appText(R.string.management_my_server),s.config.managedUrl,tv){model.page("server-overview")}
        }
        SettingsDivider()
        ReleaseSearchLink(s.config, model, tv)
    }
}

@Composable internal fun DeviceSettingsLink(model:WatchModel,tv:Boolean) {
    SettingsActionRow(Icons.Outlined.Devices,appText(R.string.management_device_settings),appText(R.string.management_local_settings),tv){model.page("settings-device")}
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
    var keepData by remember {mutableStateOf(true)}
    LaunchedEffect(s.page,s.config.scope,s.config.managedUrl) {if(s.page=="managed-devices"){controller.state.first { !it.busy };controller.load("devices")}}
    confirm?.let {(text,action)->AlertDialog(onDismissRequest={confirm=null},title={Text(text)},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null;action()}){Text(appText(R.string.management_confirm))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null}){Text(appText(R.string.management_cancel))}})}
    if(logout)AlertDialog(onDismissRequest={logout=false},title={Text(appText(R.string.management_sign_out_of_your_account))},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text(appText(R.string.management_changes_waiting_to_sync, (managed.pending.size).toString()))
        PreferenceChoice(appText(R.string.management_keep_data_on_this_device),keepData,tv){keepData=true}
        Text(appText(R.string.management_data_and_unsent_changes_will_be),color=MaterialTheme.colorScheme.onSurfaceVariant)
        PreferenceChoice(appText(R.string.management_remove_history_and_the_queue_from),!keepData,tv){keepData=false}
        Text(appText(R.string.management_local_history_favorites_and_unsent_account),color=MaterialTheme.colorScheme.onSurfaceVariant)
    }},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),enabled=!managed.busy,onClick={logout=false;controller.logout(!keepData) {model.page("connection-choice")}}){Text(appText(R.string.management_sign_out))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={logout=false}){Text(appText(R.string.management_cancel))}})
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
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
                SettingsCard(appText(R.string.management_account_and_sync),Icons.Outlined.ManageAccounts,tv) {
                    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Icon(if(managed.syncedAt>0)Icons.Outlined.CloudDone else Icons.Outlined.CloudSync,null,tint=if(managed.syncedAt>0)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(appText(R.string.management_sync),style=MaterialTheme.typography.titleMedium)
                                if(managed.moveStatus!=ServerMoveStatus.CHECKING&&managed.moveStatus!=ServerMoveStatus.RETRY)Text(managed.syncMessage.ifBlank {appText(R.string.management_checking_sync)},style=MaterialTheme.typography.bodySmall,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                            }
                            IconButton(enabled=!managed.busy,onClick={controller.syncNow()},modifier=Modifier.size(48.dp).tvFocusRing(tv)){Icon(Icons.Outlined.Sync,appText(R.string.management_sync_now))}
                        }
                        Text(s.config.managedUrl,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        ServerMoveStatusMessage(managed.moveStatus,tv,managed.busy,controller::syncNow)
                    }
                }
                SettingsGroup(tv) {
                    SettingsActionRow(Icons.Outlined.Devices,appText(R.string.management_devices),appText(R.string.management_manage_connected_devices),tv){model.page("managed-devices")}
                    if(scanQr==null) {SettingsDivider();SettingsActionRow(Icons.Outlined.DevicesOther,appText(R.string.management_connect_a_device),appText(R.string.management_use_a_connection_code),tv){model.page("managed-pairing")}}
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
                SettingsGroup(tv) {SettingsActionRow(Icons.Outlined.MoreHoriz,appText(R.string.management_more_actions),appText(R.string.management_import_previous_history),tv){advanced=!advanced}}
                if(advanced) {
                    var count by remember {mutableIntStateOf(0)}
                    LaunchedEffect(s.config.scope){count=model.dao.library().first().count {it.openedAt>0}+model.dao.progress().first().size}
                    if(count==0)Text(appText(R.string.management_no_previous_history_to_import))
                    Action(appText(R.string.management_import_previous_history_2, count.toString()),tv,secondary=true,enabled=count>0&&!managed.busy){confirm=appText(R.string.management_import_records_into_the_account_on, count.toString(), (managed.me?.optString("name")).toString(), (s.config.managedUrl).toString()) to {controller.importLegacy()}}
                }
                DiagnosticsSettings(model.diagnostics,tv)
                TextButton(modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),onClick={logout=true}){Text(appText(R.string.management_sign_out_of_account),color=MaterialTheme.colorScheme.error)}
            }
        }
    }
}
