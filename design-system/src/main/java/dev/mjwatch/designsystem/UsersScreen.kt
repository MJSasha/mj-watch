package dev.mjwatch.designsystem

import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import dev.mjwatch.core.*
import kotlinx.coroutines.flow.first

private data class UserConfirmation(val title:String,val body:String,val button:String,val action:()->Unit)

@Composable internal fun OperationMessage(text:String,error:Boolean=false) {
    if(text.isBlank())return
    val location=remember {BringIntoViewRequester()}
    LaunchedEffect(text,error){if(error){withFrameNanos {};location.bringIntoView()}}
    Text(text,color=if(error)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier=Modifier.bringIntoViewRequester(location).testTag("operation-message").semantics {liveRegion=if(error)LiveRegionMode.Assertive else LiveRegionMode.Polite})
}
@Composable private fun UserHeading(text:String) {Text(text,fontSize=26.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics {heading()})}
@Composable private fun UserAvatar(user:ManagedUser,size:androidx.compose.ui.unit.Dp){
    val initials=remember(user.name){user.name.trim().split(Regex("\\s+")).filter{it.isNotEmpty()}.take(2).joinToString(""){it.substring(0,it.offsetByCodePoints(0,1)).uppercase()}.ifBlank{"?"}}
    Surface(shape=CircleShape,color=if(user.blocked)MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer,modifier=Modifier.size(size)){
        Box(contentAlignment=Alignment.Center){Text(initials,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,color=if(user.blocked)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer)}
    }
}
@Composable private fun DangerAction(text:String,tv:Boolean,enabled:Boolean=true,description:String="",displayText:String=text,icon:ImageVector=Icons.Outlined.WarningAmber,danger:Boolean=true,action:()->Unit) {
    val color=if(danger)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Surface(onClick=action,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp).tvFocusRing(tv).semantics{contentDescription=text},shape=MaterialTheme.shapes.small,color=androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.padding(horizontal=12.dp,vertical=if(tv)12.dp else 10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Icon(icon,null,tint=color.copy(alpha=if(enabled)1f else .38f))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(displayText,style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Medium,color=color.copy(alpha=if(enabled)1f else .38f))
                if(description.isNotBlank())Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable internal fun UsersScreen(s:WatchState,model:WatchModel,tv:Boolean) {
    val controller=model.managed.users
    val state by controller.state.collectAsState()
    val current=state.takeIf {it.scope==s.config.scope} ?: UsersState()
    val user=current.selected
    val message=current.message.takeIf {current.messageTarget==when(s.page){"server-user-create"->"create";"server-users"->"users";else->current.selectedId}}.orEmpty()
    var confirmation by remember(s.page,current.selectedId) {mutableStateOf<UserConfirmation?>(null)}
    LaunchedEffect(s.config.scope) {
        if(!controller.state.value.loaded) {
            controller.state.first { !it.busy }
            controller.load()
        }
    }
    fun confirm(title:String,body:String,button:String,action:()->Unit) {confirmation=UserConfirmation(title,body,button,action)}
    confirmation?.let {dialog->AlertDialog(onDismissRequest={confirmation=null},title={Text(dialog.title)},text={Text(dialog.body)},
        confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirmation=null;dialog.action()}){Text(dialog.button)}},
        dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirmation=null}){Text(appText(R.string.management_cancel))}})}
    val list:@Composable ()->Unit={
        val scroll=rememberLazyListState()
        Column(Modifier.fillMaxHeight().padding(vertical=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Box(Modifier.weight(1f)){UserHeading(appText(R.string.management_users))}
                if(current.loaded)Badge(current.users.size.toString(),accent=true)
            }
            Text(appText(R.string.management_access_invitations_and_devices),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                Action(appText(R.string.management_add_user),tv,Modifier.weight(1f),enabled=!current.busy,icon=Icons.Outlined.PersonAdd){controller.clearMessage();model.page("server-user-create")}
                FilledTonalIconButton(onClick={controller.load()},enabled=!current.busy,modifier=Modifier.size(48.dp).tvFocusRing(tv)){Icon(Icons.Outlined.Refresh,appText(R.string.management_refresh_list))}
            }
            if(current.loaded && current.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(s.page=="server-users")OperationMessage(message,current.error)
            LazyColumn(Modifier.weight(1f).testTag("users-list"),state=scroll,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if (!current.loaded && current.busy) item(key = "users-loading") {
                    ListSkeleton(appText(R.string.management_loading_users), loadingItem(), thumbnail = true)
                }
                items(current.users,key={it.id}) {row->
                    NativeCard(tv,loadingItem().fillMaxWidth(),selected=row.id==current.selectedId,onClick={controller.select(row.id);model.page("server-user")}) {
                        Row(Modifier.fillMaxWidth().heightIn(min=72.dp).padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            UserAvatar(row,40.dp)
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(row.name,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Text(row.roleLabel+if(row.id==s.config.userId)appText(R.string.management_you) else "",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                if(row.blocked)Badge(appText(R.string.management_blocked),warning=true)
                            }
                            Icon(Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if(current.loaded&&current.users.isEmpty())item {Text(appText(R.string.management_no_users_yet))}
            }
        }
    }
    val detail:@Composable ()->Unit={Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=16.dp).testTag("user-detail"),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        if (current.busy && (s.page != "server-user-devices" || user?.id in current.devices)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        when(s.page) {
            "server-user-create"->{
                UserHeading(appText(R.string.management_new_user))
                SettingsCard(appText(R.string.management_user_account),Icons.Outlined.PersonAdd,tv){
                Text(appText(R.string.management_each_user_has_separate_history_and),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                NavigationTextField(current.draftName,controller::editName,label={Text(appText(R.string.management_username))},singleLine=true,modifier=Modifier.fillMaxWidth().tvFieldNavigation())
                OperationMessage(message,current.error)
                Action(if(current.busy)appText(R.string.management_creating_user) else appText(R.string.management_create_user_and_get_invitation),tv,enabled=validManagedUserName(current.draftName)&&!current.busy){controller.create {if(model.state.value.page=="server-user-create")model.page("server-user-invite")}}
                }
            }
            "server-user-devices"->{
                UserHeading(appText(R.string.management_devices_for, (user?.name ?: appText(R.string.management_invited_user)).toString()))
                OperationMessage(message,current.error)
                if(user!=null) {
                    LaunchedEffect(user.id) {controller.state.first { !it.busy };controller.loadDevices(user.id)}
                    val devices=current.devices[user.id]
                    LoadingLayout(devices == null) {
                        if (devices == null && (current.busy || message.isBlank())) {
                            ListSkeleton(appText(R.string.management_loading_devices), rows = 2, thumbnail = true)
                        }
                        if(devices?.isEmpty()==true)SettingsCard(appText(R.string.management_no_devices_yet),Icons.Outlined.Devices,tv){Text(appText(R.string.management_devices_will_appear_after_the_first),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        devices?.forEach {device->SettingsCard(device.name,when(device.type){"tv"->Icons.Outlined.Tv;"web"->Icons.Outlined.Language;else->Icons.Outlined.Devices},tv){
                            Text(device.typeLabel,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(device.type != "tv") {
                                val version = if(device.appVersionCode > 0 && device.appVersionName.isNotBlank())
                                    appText(R.string.management_mj_watch_build, (device.appVersionName).toString(), (device.appVersionCode).toString())
                                else appText(R.string.management_mj_watch_version_unknown)
                                Text(version, style=MaterialTheme.typography.bodySmall)
                            }
                            Text(if(device.revoked)appText(R.string.management_access_revoked) else appText(R.string.management_last_active, (activityTime(device.lastSeen)).toString()),style=MaterialTheme.typography.bodySmall)
                            DangerAction(appText(R.string.management_remove_device, (device.name).toString()),tv,enabled=!current.busy,displayText=appText(R.string.management_remove_device_2),icon=Icons.Outlined.DeleteOutline){confirm(appText(R.string.management_remove, (device.name).toString()),appText(R.string.management_the_device_will_disappear_from_the, (user.name).toString()),appText(R.string.management_remove_device_2)){controller.revokeDevices(user.id,device.id)}}
                        }}
                    }
                    Action(appText(R.string.management_refresh_devices),tv,secondary=true,enabled=!current.busy){controller.loadDevices(user.id)}
                    Action(appText(R.string.management_back_to, (user.name).toString()),tv,secondary=true){model.back()}
                }
            }
            "server-user-invite"->{
                UserHeading(appText(R.string.management_invitation_for, (user?.name ?: appText(R.string.management_invited_user)).toString()))
                OperationMessage(message,current.error)
                if(user!=null) {
                    val invitation=current.invitations[user.id]
                    if(invitation!=null) {
                        SettingsCard(appText(R.string.management_sign_in_link),Icons.Outlined.Link,tv){
                        Text(appText(R.string.management_valid_until, (activityTime(invitation.expiresAt/1000)).toString()),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        Text(appText(R.string.management_the_single_use_link_opens_the),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        var copied by remember(invitation.token){mutableStateOf(false)}
                        val context=LocalContext.current
                        val link=remember(invitation.token,s.config.managedUrl){invitationLink(s.config.managedUrl,invitation.token,model.secrets.get("ca:${endpoint(s.config.managedUrl).origin()}"))}
                        Action(appText(R.string.management_share_link),tv,Modifier.fillMaxWidth(),icon=Icons.Outlined.Share,enabled=invitation.expiresAt>System.currentTimeMillis()&&!current.busy){
                            val send=android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT,appText(R.string.management_mjwatch_invitation)).putExtra(android.content.Intent.EXTRA_TEXT,appText(R.string.management_you_re_invited_to_mjwatch_open, link.toString()))
                            context.startActivity(android.content.Intent.createChooser(send,appText(R.string.management_send_invitation_to, (user.name).toString())))
                        }
                        Action(if(copied)appText(R.string.management_link_copied) else appText(R.string.management_copy_link),tv,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.ContentCopy,enabled=invitation.expiresAt>System.currentTimeMillis()&&!current.busy){
                            val clip=ClipData.newPlainText(appText(R.string.management_invitation_for, (user.name).toString()),link)
                            clip.description.extras=PersistableBundle().apply {putBoolean("android.content.extra.IS_SENSITIVE",true)}
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip);copied=true
                        }
                        }
                    } else SettingsHint(appText(R.string.management_the_invitation_is_unavailable_on_this))
                    SettingsCard(appText(R.string.management_manage_invitation),Icons.Outlined.MailOutline,tv){
                    Action(appText(R.string.management_create_a_new_invitation),tv,secondary=true,enabled=!current.busy&&!user.blocked){confirm(appText(R.string.management_create_a_new_invitation_for, (user.name).toString()),appText(R.string.management_the_previous_invitation_will_stop_working),appText(R.string.management_create_new)){controller.invite(user.id)}}
                    DangerAction(appText(R.string.management_revoke_invitation_for, (user.name).toString()),tv,enabled=!current.busy,displayText=appText(R.string.management_revoke_invitation),icon=Icons.Outlined.LinkOff){confirm(appText(R.string.management_revoke_the_invitation_for, (user.name).toString()),appText(R.string.management_this_invitation_can_no_longer_be),appText(R.string.management_revoke)){controller.revokeInvite(user.id)}}
                    }
                    SettingsDisclosure(appText(R.string.management_verify_server_2),appText(R.string.management_address_and_certificate_fingerprint),Icons.Outlined.VerifiedUser,tv){
                        Text(s.config.managedUrl,style=MaterialTheme.typography.bodyMedium)
                        Text(appText(R.string.management_the_recipient_should_verify_this_fingerprint),style=MaterialTheme.typography.bodySmall)
                        runCatching{managedCaFingerprint(model.secrets.get("ca:${endpoint(s.config.managedUrl).origin()}"))}.getOrNull()?.let{SelectionContainerCompat(it)}
                    }
                }
            }
            else->if(user==null) {Text(appText(R.string.management_select_a_user_from_the_list));if(!current.loaded)Text(appText(R.string.management_loading_users))}
            else {
                SettingsGroup(tv){Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
                        UserAvatar(user,56.dp)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(user.name,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.semantics{heading()})
                            Text(user.roleLabel,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Badge(if(user.blocked)appText(R.string.management_access_blocked) else appText(R.string.management_access_allowed),accent=!user.blocked,warning=user.blocked)
                        if(user.id==s.config.userId)Badge(appText(R.string.management_you_2))
                    }
                }}
                OperationMessage(message,current.error)
                SettingsCard(appText(R.string.management_sign_in_and_devices),Icons.Outlined.Login,tv){
                    SettingsGroup(tv){
                        if(user.role=="user"){
                            SettingsActionRow(Icons.Outlined.Link,appText(R.string.management_invitation),appText(R.string.management_single_use_sign_in_link),tv){controller.clearMessage();model.page("server-user-invite")}
                            SettingsDivider()
                        }
                        SettingsActionRow(Icons.Outlined.Devices,appText(R.string.management_devices),appText(R.string.management_connections_and_session_management),tv){controller.clearMessage();model.page("server-user-devices")}
                    }
                }
                SettingsCard(appText(R.string.management_manage_access),Icons.Outlined.ManageAccounts,tv){
                val protected=isLastAdmin(user,current.users)
                if(protected)SettingsHint(appText(R.string.management_this_is_the_last_server_administrator))
                SettingsGroup(tv){
                DangerAction(appText(R.string.management_revoke_access_for_all_of_s, (user.name).toString()),tv,enabled=!current.busy,description=appText(R.string.management_end_all_sessions_history_will_be),displayText=appText(R.string.management_disconnect_all_devices),icon=Icons.Outlined.Logout,danger=false){confirm(appText(R.string.management_disconnect_all_devices_for, (user.name).toString()),appText(R.string.management_all_sessions_will_be_revoked_to),appText(R.string.management_disconnect_all)){controller.revokeDevices(user.id)}}
                SettingsDivider()
                DangerAction(if(user.blocked)appText(R.string.management_unblock, (user.name).toString()) else appText(R.string.management_block, (user.name).toString()),tv,enabled=current.loaded&&!current.busy&&!protected,description=if(user.blocked)appText(R.string.management_allow_the_user_to_sign_in) else appText(R.string.management_temporarily_block_sign_in_history_will),displayText=if(user.blocked)appText(R.string.management_unblock_2) else appText(R.string.management_block_2),icon=if(user.blocked)Icons.Outlined.LockOpen else Icons.Outlined.Block,danger=!user.blocked){
                    confirm(if(user.blocked)appText(R.string.management_unblock_3, (user.name).toString()) else appText(R.string.management_block_3, (user.name).toString()),
                        if(user.blocked)appText(R.string.management_the_user_will_be_able_to) else appText(R.string.management_will_be_unable_to_sign_in, (user.name).toString()),
                        if(user.blocked)appText(R.string.management_unblock_2) else appText(R.string.management_block_2)){controller.changeAccess(user)}
                }
                SettingsDivider()
                DangerAction(appText(R.string.management_delete, (user.name).toString()),tv,enabled=current.loaded&&!current.busy&&!protected,description=appText(R.string.management_the_account_and_its_history_will),displayText=appText(R.string.management_delete_user),icon=Icons.Outlined.DeleteOutline){confirm(appText(R.string.management_remove, (user.name).toString()),appText(R.string.management_the_account_and_its_history_will_2),appText(R.string.management_delete, (user.name).toString())){controller.changeAccess(user,delete=true){model.page("server-users")}}}
                }
                }
            }
        }
    }}
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if(tv||maxWidth>=840.dp)Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
            Box(Modifier.width(if(tv)tvUnit(340f) else 300.dp)){list()}
            Box(Modifier.weight(1f)){BoundedPane(!tv){detail()}}
        } else if(s.page=="server-users")list() else BoundedPane(!tv){detail()}
    }
}

internal fun activityTime(seconds:Long):String=if(seconds<=0)appText(R.string.management_unknown_2) else java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT,AppLanguage.locale).format(java.util.Date(seconds*1000))
