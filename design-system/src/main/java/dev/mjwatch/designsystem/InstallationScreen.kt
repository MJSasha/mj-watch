package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.InstallationProgress

@Suppress("DEPRECATION")
@Composable internal fun InstallationScreen(progress:InstallationProgress,busy:Boolean,message:String,tv:Boolean,onRetry:()->Unit,onRestart:()->Unit,onCancel:()->Unit,onEdit:()->Unit) {
 var details by rememberSaveable {mutableStateOf(false)}
 val clipboard=LocalClipboardManager.current
 val colors=MaterialTheme.colorScheme
 val heading=remember {BringIntoViewRequester()}
 LaunchedEffect(busy){heading.bringIntoView()}
 val labels=listOf(appText(R.string.management_checking_the_server),appText(R.string.management_installing_torrserver),appText(R.string.management_installing_the_mjwatch_service),appText(R.string.management_setting_up_security_and_automatic_startup),appText(R.string.management_installing_prowlarr),appText(R.string.management_verifying_and_connecting_the_app))
 Text(if(progress.state=="unreachable") appText(R.string.management_connection_to_the_server_was_lost) else if(progress.terminal) appText(R.string.management_installation_paused) else if(!busy) appText(R.string.management_we_ll_check_the_server_status) else appText(R.string.management_we_re_setting_everything_up_for),modifier=Modifier.bringIntoViewRequester(heading),fontSize=26.sp,fontWeight=FontWeight.Bold)
 SettingsGroup(tv) {
  labels.forEachIndexed {index,label->
   val active=index==progress.index
   val done=progress.index>index
   Row(Modifier.fillMaxWidth().background(if(active) colors.onSurface.copy(alpha=.04f) else androidx.compose.ui.graphics.Color.Transparent).padding(16.dp).semantics(mergeDescendants=true){
    stateDescription=when {done->appText(R.string.management_done);active&&progress.state=="unreachable"->appText(R.string.management_connection_lost);active&&progress.terminal->appText(R.string.management_stopped);active&&busy->appText(R.string.management_in_progress);else->appText(R.string.management_waiting_for_verification)}
   },verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
    when {
     done->Icon(Icons.Outlined.Check,null,Modifier.size(28.dp).background(colors.primary,CircleShape).padding(4.dp),tint=colors.onPrimary)
     active&&progress.attention->Icon(Icons.Outlined.ErrorOutline,null,Modifier.size(28.dp),tint=colors.error)
     active&&busy->CircularProgressIndicator(Modifier.size(28.dp),strokeWidth=3.dp)
     else->Icon(Icons.Outlined.CheckBoxOutlineBlank,null,Modifier.size(28.dp),tint=colors.onSurfaceVariant)
    }
    Text(label,Modifier.weight(1f),color=if(done||active)colors.onSurface else colors.onSurfaceVariant)
   }
   if(index<labels.lastIndex)SettingsDivider()
  }
 }
 Text(message.ifBlank{appText(R.string.management_waiting_for_confirmation_of_the_current)},color=if(progress.attention)colors.error else colors.onSurfaceVariant,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
 Text(appText(R.string.management_you_can_close_the_app_if),color=colors.onSurfaceVariant)
 Action(if(details)appText(R.string.management_hide_details) else appText(R.string.management_details),tv,secondary=true,icon=Icons.Outlined.ReceiptLong){details=!details}
 if(details) {
  Column(Modifier.fillMaxWidth().background(colors.surface,RoundedCornerShape(16.dp)).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
   Text(appText(R.string.management_installation_diagnostics),fontWeight=FontWeight.Bold)
   Text(progress.diagnostic)
   Text(appText(R.string.management_the_report_contains_only_the_step),color=colors.onSurfaceVariant)
   Action(appText(R.string.management_copy_diagnostics),tv,secondary=true){clipboard.setText(AnnotatedString(progress.diagnostic))}
  }
 }
 if(busy)Action(appText(R.string.management_stop_at_a_safe_point),tv,secondary=true,onClick=onCancel)
 else {
  Action(appText(R.string.management_check_status_and_connect),tv,Modifier.fillMaxWidth(),onClick=onRetry)
  Action(appText(R.string.management_retry_installation),tv,secondary=true,onClick=onRestart)
  Action(appText(R.string.management_back_to_ssh_settings),tv,secondary=true,onClick=onEdit)
 }
}

@Composable internal fun InstallationReady(tv:Boolean,onOpen:()->Unit,onTmdb:()->Unit,onUsers:()->Unit,onSearch:()->Unit,searchReady:Boolean) {
 val colors=MaterialTheme.colorScheme
 Icon(Icons.Outlined.Check,null,Modifier.size(64.dp).background(colors.primary,CircleShape).padding(12.dp),tint=colors.onPrimary)
 Text(appText(R.string.management_server_ready),fontSize=28.sp,fontWeight=FontWeight.Bold)
 Text(appText(R.string.management_the_server_is_ready_the_app),color=colors.onSurfaceVariant)
 SettingsGroup(tv) {
  listOf(appText(R.string.management_torrserver_installed),appText(R.string.management_history_is_syncing),appText(R.string.management_you_re_the_administrator)).forEachIndexed {index,label->
   Row(Modifier.padding(16.dp),horizontalArrangement=Arrangement.spacedBy(14.dp),verticalAlignment=Alignment.CenterVertically){
    Icon(Icons.Outlined.CheckBox,null,tint=colors.primary);Text(label)
   }
   if(index<2)SettingsDivider()
  }
 }
 SettingsGroup(tv) {
  SettingsActionRow(Icons.Outlined.Search,appText(R.string.management_release_search),
   appText(if(searchReady) R.string.prowlarr_add_tracker else R.string.management_search_setup_incomplete),tv,onSearch)
 }
 Text(appText(R.string.management_you_can_set_this_up_later),fontWeight=FontWeight.Bold)
 SettingsGroup(tv) {
  SettingsActionRow(Icons.Outlined.Layers,appText(R.string.management_tmdb_and_catalog),appText(R.string.management_add_api_key),tv,onTmdb)
  SettingsDivider()
  SettingsActionRow(Icons.Outlined.People,appText(R.string.management_users),appText(R.string.management_invite_family),tv,onUsers)
 }
 Action(appText(R.string.management_open_app),tv,Modifier.fillMaxWidth(),icon=Icons.Outlined.PlayArrow,onClick=onOpen)
}
