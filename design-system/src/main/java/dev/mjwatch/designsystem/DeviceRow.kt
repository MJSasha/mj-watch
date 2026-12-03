package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable internal fun DeviceRow(device:ManagedDevice,current:Boolean,s:WatchState,model:WatchModel,tv:Boolean,onRevoke:()->Unit) {
    var menu by remember {mutableStateOf(false)}
    var renaming by remember {mutableStateOf(false)}
    var restoreFocus by remember {mutableStateOf(false)}
    val focus=remember {FocusRequester()}
    val host=LocalView.current
    LaunchedEffect(renaming,restoreFocus){if(!renaming&&restoreFocus){
        withTimeoutOrNull(1500){while(!host.hasWindowFocus())delay(16)}
        delay(100);focus.requestFocus();restoreFocus=false
    }}
    val remote by model.remote.collectAsState()
    val connected=remote.connected&&remote.target?.id==device.id
    SettingsGroup(tv) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(when(device.type){"tv"->Icons.Outlined.Tv;"tablet"->Icons.Outlined.TabletAndroid;"phone"->Icons.Outlined.PhoneAndroid;"web"->Icons.Outlined.Language;else->Icons.Outlined.Devices},device.typeLabel)
                Column(Modifier.weight(1f)) {
                    Text(device.name)
                    Text("${device.typeLabel} · ${device.shortId}"+(if(current)appText(R.string.watch_this_device) else ""),style=MaterialTheme.typography.bodySmall)
                }
                Box {
                    IconButton(onClick={menu=true},modifier=Modifier.size(48.dp).focusRequester(focus).focusProperties {canFocus=true}.tvFocusRing(tv).testTag("device-menu-${device.id}")){Icon(Icons.Outlined.MoreVert,appText(R.string.watch_actions_1, device.name))}
                    DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                        DropdownMenuItem(text={Text(appText(R.string.watch_rename))},onClick={menu=false;renaming=true},enabled=!device.revoked,modifier=Modifier.heightIn(min=48.dp))
                        if(!current)DropdownMenuItem(text={Text(appText(R.string.watch_remove_device))},onClick={menu=false;onRevoke()},modifier=Modifier.heightIn(min=48.dp))
                    }
                }
            }
            Text(when {device.revoked->appText(R.string.watch_access_revoked);connected->appText(R.string.watch_connected_for_playback);device.type=="tv"->if(!device.remoteVideo)appText(R.string.watch_remote_playback_is_unavailable_update_mjwatch_on) else if(device.available)appText(R.string.watch_available) else appText(R.string.watch_offline);else->appText(R.string.watch_last_active_1, activityTime(device.lastSeen))})
        }
    }
    if(renaming)RenameDeviceDialog(device,s,model,tv){renaming=false;restoreFocus=true}
}

@Composable private fun RenameDeviceDialog(device:ManagedDevice,s:WatchState,model:WatchModel,tv:Boolean,onDismiss:()->Unit) {
    var name by remember(device.id){mutableStateOf(device.name)}
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val valid=validDeviceName(name)
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(appText(R.string.watch_rename_device))},text={
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            NavigationTextField(value=name,onValueChange={name=it;message=""},enabled=!busy,label={Text(appText(R.string.watch_name))},singleLine=true,isError=!valid||message.isNotBlank(),supportingText={Text(message.ifBlank {"${name.trim().codePointCount(0,name.trim().length)} / 32"})},modifier=Modifier.fillMaxWidth().tvFieldNavigation().testTag("device-name"))
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    },confirmButton={TextButton(enabled=valid&&!busy,modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),onClick={
        busy=true;message=""
        scope.launch {try {
            withContext(Dispatchers.IO){ManagedApi(s.config,model.secrets).authorized("devices/${device.id}","PATCH",JSONObject().put("name",name.trim()))}
            model.managed.load("devices");onDismiss()
        }catch(e:CancellationException){throw e}catch(e:Exception){message=appText(R.string.watch_could_not_save_on_the_server_check)}finally{busy=false}}
    }){Text(appText(R.string.watch_save))}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss,modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv)){Text(appText(R.string.watch_cancel_2))}})
}
