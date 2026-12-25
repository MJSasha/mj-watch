package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*

@Composable internal fun TvPairingScreen(s:WatchState,model:WatchModel,manualLogin:()->Unit) {
    val controller=model.managed
    val state by controller.state.collectAsState()
    var url by rememberSaveable {mutableStateOf(s.accountLogin?.target?.managedUrl ?: s.config.managedUrl)}
    var address by rememberSaveable {mutableStateOf(false)}
    var pickerError by remember {mutableStateOf("")}
    val focus=remember {FocusRequester()}
    LaunchedEffect(state.pairing?.optString("id"),state.busy,state.pairingSetup){if(!state.busy&&state.pairingSetup==null){withFrameNanos {};focus.requestFocus()}}
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri->if(uri!=null)controller.importTvSetup(uri)}
    DisposableEffect(Unit){onDispose{controller.cancelPairing();controller.dismissTvSetup()}}
    state.pairingSetup?.let {setup->
        val origin=endpoint(setup.url).origin()
        AlertDialog(onDismissRequest={controller.dismissTvSetup()},title={Text(appText(R.string.watch_verify_server))},text={Column {
            Text(origin)
            Text(if(setup.ca.isBlank())appText(R.string.watch_android_will_verify_the_certificate) else appText(R.string.watch_match_this_fingerprint_to_the_one_on))
            if(setup.ca.isNotBlank())Text(managedCaFingerprint(setup.ca),fontSize=16.sp)
        }},confirmButton={Action(if(setup.ca.isBlank())appText(R.string.watch_connect_2) else appText(R.string.watch_fingerprint_matches),true,enabled=!state.busy){url=setup.url;controller.confirmTvSetup()}},dismissButton={Action(appText(R.string.watch_cancel_2),true,secondary=true){controller.dismissTvSetup()}})
    }
    Text(appText(R.string.watch_connect_tv),fontSize=28.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics{heading()})
    OperationMessage(pickerError.ifBlank{state.message},error=true)
    if(state.busy)Text(appText(R.string.watch_connecting_to_server),modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
    val pair=state.pairing
    if(pair!=null) {
        Text(pair.getString("code"),fontSize=56.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        Text(appText(R.string.watch_on_your_phone_open_account_and_sync))
        Text(appText(R.string.watch_waiting_for_confirmation_code_expires_in_1, pair.getInt("expiresIn")/60))
        Action(appText(R.string.watch_cancel_sign_in_by_code),true,Modifier.focusRequester(focus),secondary=true){controller.cancelPairing()}
    } else {
        Text(appText(R.string.watch_on_a_signed_in_phone_open_account))
        Action(appText(R.string.watch_import_settings),true,Modifier.fillMaxWidth().focusRequester(focus),enabled=!state.busy){
            pickerError=""
            try{importer.launch(arrayOf("application/json","text/plain","application/octet-stream"))}
            catch(e:android.content.ActivityNotFoundException){pickerError=appText(R.string.watch_no_file_picker_is_available_on_this)}
        }
        if(url.isNotBlank())Action(if(state.message.isBlank())appText(R.string.watch_get_code) else appText(R.string.watch_retry_getting_code),true,enabled=!state.busy){controller.startPairing(url)}
        Action(appText(R.string.watch_enter_server_address),true,secondary=true,enabled=!state.busy){address=!address}
        if(address) {
            ServerField(url,{url=it},appText(R.string.watch_mjwatch_https_address))
            Text(appText(R.string.watch_for_a_private_certificate_import_settings_from))
        }
        if(state.busy)Action(appText(R.string.watch_cancel_connection),true,secondary=true){controller.cancelPairing()}
        Action(appText(R.string.watch_sign_in_with_a_password_or_invitation),true,secondary=true,enabled=!state.busy,onClick=manualLogin)
    }
}
