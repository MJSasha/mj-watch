package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*

@Composable internal fun InvitationScreen(model:WatchModel,tv:Boolean) {
    val controller=model.invitation
    val state by controller.state.collectAsState()
    val link=state.link
    var password by remember(link){mutableStateOf("")}
    var confirmation by remember(link){mutableStateOf("")}
    var certificate by remember(link){mutableStateOf(false)}
    fun leave(){controller.dismiss();model.back()}
    BackHandler {if(!state.busy)leave()}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Text(appText(R.string.management_you_ve_been_invited_to_mjwatch),fontSize=28.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics{heading()})
        if(link!=null) {
            Text(endpoint(link.url).let {it.host+if(it.port!=443)":${it.port}" else ""},color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(appText(R.string.management_choose_a_password_for_your_account))
            if(model.state.value.config.historyEnabled)Text(appText(R.string.management_after_registration_the_app_will_switch))
            key(link){ServerSecret(password,{password=it},appText(R.string.management_choose_a_password_at_least_10))
            ServerSecret(confirmation,{confirmation=it},appText(R.string.management_repeat_password))}
            OperationMessage(state.message,error=true)
            Action(if(state.busy)appText(R.string.management_creating_account) else appText(R.string.management_create_account_and_sign_in),tv,Modifier.fillMaxWidth(),enabled=!state.busy&&password.length>=10&&password==confirmation){controller.register(password,confirmation){password="";confirmation="";model.page("home")}}
            Text(appText(R.string.management_by_continuing_you_accept_the_invitation),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick={certificate=!certificate},enabled=!state.busy){Text(appText(R.string.management_verify_server))}
            if(certificate){Text(link.url);Text(if(link.pin.isBlank())appText(R.string.management_android_verifies_the_certificate) else appText(R.string.management_certificate_fingerprint_from_the_invitation_n)+link.pin.chunked(2).joinToString(":").uppercase())}
        } else OperationMessage(state.message,error=true)
        TextButton(onClick={leave()},enabled=!state.busy){Text(appText(R.string.management_cancel))}
    }
}
