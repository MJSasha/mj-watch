@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.mjwatch.designsystem
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.UUID

private const val JACRED_OVERVIEW = "admin/jacred?view=overview"
private const val JACRED_JOBS = "admin/jacred/jobs"

private enum class JacredSection(private val titleRes: Int) {
 Overview(R.string.management_overview),
 Jobs(R.string.management_tasks),
 Settings(R.string.management_settings);

 val title: String get() = appText(titleRes)
}

@Composable internal fun ServerScreen(s:WatchState,model:WatchModel,tv:Boolean,onBack:()->Unit=model::back,registerBack:((()->Unit)?)->Unit) {
 val keyboard=LocalSoftwareKeyboardController.current
 val controller=model.managed;val account by controller.state.collectAsState();val managed=if(account.scope==s.config.scope)account else account.copy(me=null,data=null,pending=emptyList(),reauthRequired=false);val page=s.page
 var confirm by remember {mutableStateOf<Pair<String,()->Unit>?>(null)}
 var mobileQr by rememberSaveable(page) {mutableStateOf(false)}
 var tvLegacy by rememberSaveable(page) {mutableStateOf(false)}
 var manualLogin by rememberSaveable(page) {mutableStateOf(false)}
 val imeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
 val screenScroll=rememberScrollState()
 LaunchedEffect(page,mobileQr) {screenScroll.scrollTo(0)}
 var dirty by remember(page) {mutableStateOf(false)}
 var leave by remember {mutableStateOf<(() -> Unit)?>(null)}
 var searchAdmin by remember(page,s.config.scope,s.config.managedUrl) {mutableStateOf<Boolean?>(null)}
 val adminTarget=searchAdmin?.takeIf {managed.me?.optString("role")=="admin"}
 fun leaveOr(action:()->Unit) {if(dirty)leave=action else action()}
 val back:()->Unit={
  if(adminTarget!=null)searchAdmin=null
  else if(page=="managed-login"&&mobileQr)mobileQr=false
  else leaveOr {
   when {
    page=="managed-login"&&tv&&manualLogin -> manualLogin=false
    page=="managed-login"&&tv&&tvLegacy -> tvLegacy=false
    else -> onBack()
   }
  }
 }
 val latestBack by rememberUpdatedState(back)
 DisposableEffect(page){registerBack {latestBack()};onDispose{registerBack(null)}}
 BackHandler(enabled=adminTarget==null&&(!tv||!imeVisible)) {back()}
 leave?.let {discard->AlertDialog(onDismissRequest={leave=null},title={Text(appText(R.string.management_unsaved_changes))},
  text={Text(appText(R.string.management_apply_the_changes_on_this_page))},
  confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={leave=null;dirty=false;discard()}){Text(appText(R.string.management_discard))}},
  dismissButton={TextButton(modifier=Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),onClick={leave=null}){Text(appText(R.string.management_keep_editing))}})}
 confirm?.let {(text,action)->AlertDialog(onDismissRequest={confirm=null},title={Text(appText(R.string.management_confirm_the_action))},text={Text(text)},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null;action()}){Text(appText(R.string.management_confirm))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={confirm=null}){Text(appText(R.string.management_cancel))}})}
 LaunchedEffect(page,s.config.scope,managed.me,managed.reauthRequired){if(page=="managed-login"&&!managed.reauthRequired&&s.config.historyEnabled&&managed.me?.optString("userId")==s.config.userId){controller.cancelPairing();model.page("home")}}
 val load=when(page){"server-overview"->"admin/status";"server-users"->"admin/users";"server-tmdb"->"admin/tmdb";"server-jacred"->JACRED_OVERVIEW;"server-history"->"admin/backups";"server-retention"->"admin/settings";"server-maintenance","server-update"->"admin/status";"managed-account"->"devices";else->null}
 LaunchedEffect(page,s.config.scope,s.config.managedUrl,managed.reauthRequired){if(load!=null&&s.config.historyEnabled&&!managed.reauthRequired) {
  do {controller.load(load);if(page=="server-overview")delay(15000)} while(page=="server-overview")
 }}
 val content:@Composable ()->Unit={Column(Modifier.fillMaxSize().verticalScroll(screenScroll).imePadding().padding(vertical=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
  if(managed.busy&&page!="server-overview"&&page!="server-jacred"&&page!="server-resources") LinearProgressIndicator(Modifier.fillMaxWidth())
  if(page in setOf("server-torr","server-maintenance","server-update","server-migration")&&managed.me?.optString("role")!="admin") {
   SettingsHint(if(managed.me==null)appText(R.string.management_checking_server_access_permissions) else appText(R.string.management_management_is_available_to_server_administrators))
  } else
  when(page) {
   "connection-choice"->{
    Text(appText(R.string.management_how_to_connect),fontSize=28.sp,fontWeight=FontWeight.Bold)
    Text(appText(R.string.management_choose_how_to_watch_set_up))
    SettingsGroup(tv) {
     SettingsActionRow(Icons.Outlined.Dns,appText(R.string.management_existing_torrserver),appText(R.string.management_connect_by_ip_or_url_history),tv) {confirm=appText(R.string.management_keep_your_previous_local_history_separately) to {controller.direct(false);model.page("settings-server")}}
     SettingsDivider();SettingsActionRow(Icons.Outlined.Cloud,appText(R.string.management_sign_in_to_an_mjwatch_server),appText(R.string.management_history_and_catalog_across_your_devices),tv) {model.page("managed-login")}
     SettingsDivider();SettingsActionRow(Icons.Outlined.Terminal,appText(R.string.management_install_server),appText(R.string.management_requires_an_ip_address_root_and),tv) {model.page("server-install")}
     SettingsDivider()
     AppLanguageSetting(tv)
    }
    Action(appText(R.string.management_demo_import_and_export),tv,secondary=true){model.page("connections")}
    Action(appText(R.string.management_delete_previous_local_history),tv,secondary=true){confirm=appText(R.string.management_previous_viewing_activity_and_playback_positions) to {controller.direct(true);model.page("settings-server")}}
   }
   "managed-login"->{
    var url by rememberSaveable(s.config.managedUrl,managed.reauthRequired) {mutableStateOf(s.config.managedUrl)}
    var name by rememberSaveable(managed.reauthRequired) {mutableStateOf(if(managed.reauthRequired) managed.me?.optString("name").orEmpty() else "")}
    var password by remember {mutableStateOf("")};var invite by remember {mutableStateOf("")};var ca by remember {mutableStateOf("")};var advanced by remember {mutableStateOf(false)}
    if(managed.reauthRequired) Text(appText(R.string.management_the_session_expired_sign_in_to),style=MaterialTheme.typography.bodyMedium)
    if(tv&&(tvLegacy||manualLogin))Action(appText(R.string.management_connect_by_qr_code_2),true,secondary=true){
     leaveOr {tvLegacy=false;manualLogin=false}
    }
    if(!tv&&mobileQr) TvQrScreen(model,tv=false){mobileQr=false}
    else if(tv&&!manualLogin) {if(tvLegacy)TvPairingScreen(s,model){manualLogin=true} else TvQrScreen(model){tvLegacy=true}} else {
    DisposableEffect(Unit){onDispose{controller.cancelPairing()}}
    val loginContext=LocalContext.current
    var importOpen by remember {mutableStateOf(false)};var packet by remember {mutableStateOf("")};var importError by remember {mutableStateOf("")}
    fun fillInvitation(raw:String):Boolean {
     return try {
      if(raw.trim().startsWith("https://mjsasha.github.io/")||raw.trim().startsWith("mjwatch://")){decodeInvitationLink(raw.trim());model.openInvitation(raw.trim());return true}
      val parsed=decodeManagedInvitation(raw)
      url=parsed.url;invite=parsed.invite;ca=parsed.ca;password="";name="";advanced=true;dirty=true;packet="";importOpen=false
      val origin=endpoint(parsed.url).origin();val fingerprint=managedCaFingerprint(parsed.ca)
      confirm=appText(R.string.management_connect_to_verify_the_certificate_fingerprint, origin.toString(), fingerprint.toString()) to {model.secrets.put("ca:$origin",parsed.ca);ca="";advanced=false}
      true
     } catch(e:Exception){importError=appText(R.string.management_invitation_not_recognized_get_the_complete);false}
    }
    Text(appText(R.string.management_sign_in_to_an_mjwatch_server),fontSize=26.sp,fontWeight=FontWeight.Bold)
    if(!tv)Action(appText(R.string.management_sign_in_by_qr_code_from),false,secondary=true){keyboard?.hide();mobileQr=true}
    OperationMessage(managed.message,error=true)
    Text(appText(R.string.management_received_an_invitation_copy_it_from),color=MaterialTheme.colorScheme.onSurfaceVariant)
    Action(appText(R.string.management_paste_invitation),tv,secondary=true,enabled=!managed.busy){
     val clipboard=loginContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
     val copied=clipboard.primaryClip?.let {if(it.itemCount>0)it.getItemAt(0).coerceToText(loginContext)?.toString() else null}.orEmpty()
     if(copied.isBlank()){packet="";importError="";importOpen=true}
     else if(!fillInvitation(copied)){packet="";importOpen=true}
    }
    if(importOpen)AlertDialog(onDismissRequest={importOpen=false;packet=""},title={Text(appText(R.string.management_paste_the_invitation))},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
     Text(appText(R.string.management_copy_the_invitation_from_the_owner))
     ServerSecret(packet,{packet=it;importError=""},appText(R.string.management_invitation))
     if(importError.isNotBlank())Text(importError,color=MaterialTheme.colorScheme.error)
    }},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),enabled=packet.isNotBlank(),onClick={fillInvitation(packet)}){Text(appText(R.string.management_continue))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={importOpen=false;packet=""}){Text(appText(R.string.management_cancel))}})

    if(invite.isBlank())ServerField(url,{url=it;dirty=true},appText(R.string.management_mjwatch_https_address))
    if(invite.isBlank())ServerField(name,{name=it;dirty=true},appText(R.string.management_username))
    if(invite.isNotBlank()){
     val origin=runCatching{endpoint(url).origin()}.getOrDefault("")
     SettingsGroup(tv){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){Text(appText(R.string.management_invitation_added),fontWeight=FontWeight.Bold);Text(origin);Text(if(ca.isBlank())appText(R.string.management_certificate_saved_choose_a_password_of) else appText(R.string.management_verify_the_server_using_its_certificate))}}
    }
    ServerSecret(password,{password=it;dirty=true},if(invite.isBlank())appText(R.string.management_password) else appText(R.string.management_choose_a_password_at_least_10))
    if(invite.isBlank())Action(appText(R.string.management_sign_in),tv,Modifier.fillMaxWidth(),enabled=!managed.busy&&url.isNotBlank()&&name.isNotBlank()&&password.isNotBlank()&&ca.isBlank()&&invite.isBlank()){dirty=false;controller.login(url,name,password);password=""}
    if(invite.isBlank())Action(appText(R.string.management_sign_in_with_a_tv_code),tv,secondary=true,enabled=!managed.busy&&url.isNotBlank()&&ca.isBlank()){controller.startPairing(url)}
    managed.pairing?.let {pair->Text(pair.getString("code"),fontSize=48.sp,fontWeight=FontWeight.Bold);Text(appText(R.string.management_the_code_is_valid_for_5));Action(appText(R.string.management_cancel_code_sign_in),tv,secondary=true){controller.cancelPairing()}}
    if(invite.isNotBlank())Action(appText(R.string.management_create_account_and_sign_in),tv,Modifier.fillMaxWidth(),enabled=!managed.busy&&password.length>=10&&ca.isBlank()){dirty=false;controller.login(url,name,password,invite);password=""}
    TextButton(modifier=Modifier.tvFocusRing(tv),onClick={advanced=!advanced}){Text(appText(R.string.management_manual_connection_settings))}
    if(advanced){ServerSecret(invite,{invite=it;dirty=true},appText(R.string.management_one_time_invitation));Action(appText(R.string.management_accept_invitation),tv,enabled=!managed.busy&&invite.isNotBlank()&&password.length>=10&&ca.isBlank()){dirty=false;controller.login(url,name,password,invite);password="";invite=""};ServerField(ca,{ca=it},appText(R.string.management_public_ca_from_a_trusted_invitation),singleLine=false)
     if(ca.isNotBlank()){
      val normalizedCa=normalizeManagedCa(ca)
      val fingerprint=runCatching {managedCaFingerprint(normalizedCa)}.getOrNull()
      val origin=runCatching {endpoint(url).takeIf {it.scheme=="https"}?.origin()}.getOrNull()
      Text(fingerprint ?: appText(R.string.management_invalid_ca_import_the_complete_invitation))
      if(origin==null)Text(appText(R.string.management_enter_a_valid_https_server_address),color=MaterialTheme.colorScheme.error)
      Action(appText(R.string.management_trust_this_ca_for_the_server),tv,secondary=true,enabled=fingerprint!=null&&origin!=null){confirm=appText(R.string.management_server_verify_the_ca_fingerprint_with, origin.toString(), fingerprint.toString()) to {model.secrets.put("ca:$origin",normalizedCa);ca=""}}
     }
     val origin=runCatching {endpoint(url).origin()}.getOrNull()
     if(origin!=null&&model.secrets.get("ca:$origin").isNotBlank())Text(appText(R.string.management_ca_saved_for_the_address_and, origin.toString()),color=MaterialTheme.colorScheme.primary)

    }
    }
   }
   "server-overview"->{
    Text(appText(R.string.management_my_server),fontSize=28.sp,fontWeight=FontWeight.Bold)
    if(!managed.reauthRequired) {
    ServerStatusOverview(s.config.managedUrl,managed.me?.optString("role"),managed.data?.takeIf {it.has("databaseHealthy")&&it.has("torrserverHealthy")},managed.busy,managed.message.isNotBlank(),managed.statusCheckedAt,tv){controller.load("admin/status")}
    if(managed.me?.optString("role")=="admin") SettingsGroup(tv){listOf(Triple(appText(R.string.management_server_resources),"server-resources",Icons.Outlined.Speed),Triple(appText(R.string.management_users),"server-users",Icons.Outlined.People),Triple("TorrServer","server-torr",Icons.Outlined.Dns),Triple(appText(R.string.management_release_search),"server-jacred",Icons.Outlined.Search),Triple(appText(R.string.management_tmdb_and_catalog),"server-tmdb",Icons.Outlined.Movie),Triple(appText(R.string.management_history_and_backups),"server-history",Icons.Outlined.History),Triple(appText(R.string.management_maintenance),"server-maintenance",Icons.Outlined.Build)).forEach {(title,destination,icon)->SettingsActionRow(icon,title,when(destination){"server-resources"->appText(R.string.management_cpu_memory_and_disk);"server-users"->managed.data?.takeIf {it.has("users")}?.let {appText(R.string.management_users_2, (it.getInt("users")).toString())} ?: appText(R.string.management_not_loaded);"server-tmdb"->managed.data?.optJSONObject("tmdb")?.let {if(it.optBoolean("credentialConfigured"))appText(R.string.management_key_configured) else appText(R.string.management_key_not_configured)} ?: appText(R.string.management_not_loaded);else->appText(R.string.management_settings_and_status)},tv){model.page(destination)};SettingsDivider()}}
    }
   }
   "server-tmdb"->{
    var enabled by remember {mutableStateOf(false)};var language by rememberSaveable {mutableStateOf("ru-RU")};var cache by rememberSaveable {mutableStateOf("256")};var credential by remember {mutableStateOf("")};var revision by remember {mutableStateOf("")}
    LaunchedEffect(managed.data){managed.data?.optJSONObject("settings")?.let {data->enabled=data.optBoolean("enabled");language=data.optString("language","ru-RU");cache=data.optLong("cacheMiB",256).toString();revision=managed.data!!.optString("revision");dirty=false}}
    Text(appText(R.string.management_tmdb_and_catalog),fontSize=26.sp,fontWeight=FontWeight.Bold)
    SettingsCard(appText(R.string.management_metadata_and_artwork),Icons.Outlined.Movie,tv){
     ServerToggle(appText(R.string.management_use_tmdb),enabled){enabled=it;dirty=true}
     Text(if(managed.data?.optJSONObject("settings")?.optBoolean("credentialConfigured")==true)appText(R.string.management_key_configured) else appText(R.string.management_key_not_configured),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
     managed.data?.optString("lastCheckedAt")?.toLongOrNull()?.takeIf{it>0}?.let{Text(appText(R.string.management_last_successful_check, (java.time.Instant.ofEpochSecond(it)).toString()),style=MaterialTheme.typography.bodySmall)}
     ServerField(language,{language=it;dirty=true},appText(R.string.management_catalog_language_for_example_en_us))
     ServerSecret(credential,{credential=it;dirty=true},appText(R.string.management_new_read_access_token_or_v3))
     SettingsHint(appText(R.string.management_the_key_is_stored_on_the))
    }
    SettingsCard(appText(R.string.management_catalog_cache),Icons.Outlined.Storage,tv){
     SettingsNumber(cache,{cache=it;dirty=true},appText(R.string.management_cache_limit),appText(R.string.management_mib),1,1024,tv,recommended=256,hint=appText(R.string.management_metadata_and_images_this_limit_applies))
    }
    fun body()=JSONObject().put("enabled",enabled).put("language",language).put("cacheMiB",cache.toLongOrNull() ?: 0).put("credential",credential)
    Action(appText(R.string.management_verify_and_apply),tv,Modifier.fillMaxWidth(),enabled=!managed.busy&&dirty&&revision.isNotBlank()&&(cache.toLongOrNull() ?: 0) in 1L..1024L){val input=body();credential="";controller.action("admin/tmdb","PATCH",input,revision,"admin/tmdb")}
    Action(appText(R.string.management_check_connection),tv,secondary=true,enabled=!managed.busy){val input=body();credential="";controller.action("admin/tmdb/check","POST",input,reload="admin/tmdb")}
    SettingsDisclosure(appText(R.string.management_data_management),appText(R.string.management_clear_cache_and_remove_key),Icons.Outlined.ManageAccounts,tv){
     Action(appText(R.string.management_clear_cache),tv,secondary=true){confirm=appText(R.string.management_clear_the_metadata_and_image_cache) to {controller.action("admin/tmdb/cache","DELETE",reload="admin/tmdb")}}
     TextButton(modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),onClick={confirm=appText(R.string.management_remove_the_server_s_tmdb_key) to {credential="";controller.action("admin/tmdb/credential","DELETE",reload="admin/tmdb")}}){Text(appText(R.string.management_remove_key_and_disable),color=MaterialTheme.colorScheme.error)}
    }
   }
   "server-retention"->{
    val fixedBackupKeep=managed.data?.optBoolean("backupKeepFixed")==true
    var days by remember{mutableStateOf("0")};var limit by remember{mutableStateOf("1024")};var keep by remember{mutableStateOf("7")};var hour by remember{mutableStateOf("3")};var enabled by remember{mutableStateOf(false)};var phrase by remember{mutableStateOf("")};var revision by remember{mutableStateOf("")}
    LaunchedEffect(managed.data){managed.data?.optJSONObject("settings")?.let {v->days=v.optInt("historyDays").toString();limit=v.optLong("databaseLimitMiB",1024).toString();keep=v.optInt("backupKeep",7).toString();hour=v.optInt("backupHourUTC",3).toString();enabled=v.optBoolean("backupEnabled");revision=managed.data!!.getString("revision");dirty=false}}
    Text(appText(R.string.management_retention_and_backup_schedule),fontSize=26.sp,fontWeight=FontWeight.Bold)
    SettingsCard(appText(R.string.management_watch_history),Icons.Outlined.History,tv){
     SettingsNumber(days,{days=it;dirty=true},appText(R.string.management_keep_history_for),appText(R.string.management_days),0,36500,tv,hint=appText(R.string.management_0_means_unlimited_retention_this_change))
     SettingsNumber(limit,{limit=it;dirty=true},appText(R.string.management_database_limit),appText(R.string.management_mib),32,1048576,tv,recommended=1024,hint=appText(R.string.management_this_limit_applies_to_the_setting))
    }
    SettingsCard(appText(R.string.management_daily_backups),Icons.Outlined.Backup,tv){
     ServerToggle(appText(R.string.management_daily_backup),enabled){enabled=it;dirty=true}
     SettingsNumber(hour,{hour=it;dirty=true},appText(R.string.management_start_hour_utc),appText(R.string.management_hr),0,23,tv,recommended=3,hint=appText(R.string.management_server_time_is_in_utc_with))
     if(fixedBackupKeep) SettingsHint(appText(R.string.management_the_server_keeps_the_three_most))
     else SettingsNumber(keep,{keep=it;dirty=true},appText(R.string.management_scheduled_backups_to_keep),appText(R.string.management_backups),1,365,tv,recommended=7)
     ServerSecret(phrase,{phrase=it;dirty=true},appText(R.string.management_new_scheduled_backup_passphrase))
     SettingsHint(appText(R.string.management_the_archive_does_not_include_the))
    }
    val valid=(days.toIntOrNull() ?: -1) in 0..36500&&(limit.toLongOrNull() ?: -1) in 32L..1048576L&&(keep.toIntOrNull() ?: -1) in 1..365&&(hour.toIntOrNull() ?: -1) in 0..23
    Action(appText(R.string.management_save),tv,Modifier.fillMaxWidth(),enabled=dirty&&!managed.busy&&revision.isNotBlank()&&valid){val body=JSONObject().put("historyDays",days.toIntOrNull() ?: -1).put("databaseLimitMiB",limit.toLongOrNull() ?: -1).put("backupKeep",keep.toIntOrNull() ?: -1).put("backupHourUTC",hour.toIntOrNull() ?: -1).put("backupEnabled",enabled).put("backupPassphrase",phrase);phrase="";controller.action("admin/settings","PATCH",body,revision,"admin/settings")}
   }
   "server-history"->{
    Text(appText(R.string.management_history_and_backups_2),fontSize=26.sp,fontWeight=FontWeight.Bold)
    SettingsGroup(tv){SettingsActionRow(Icons.Outlined.Schedule,appText(R.string.management_retention_and_backup_schedule),appText(R.string.management_history_retention_database_size_and_daily),tv){model.page("server-retention")}}
    var downloadId by rememberSaveable{mutableStateOf("")};var downloadSize by rememberSaveable{mutableLongStateOf(0L)};var password by remember{mutableStateOf("")}
    val downloader=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null)controller.downloadBackup(downloadId,password,downloadSize,uri);password=""}
    var passphrase by remember{mutableStateOf("")}
    SettingsCard(appText(R.string.management_create_backup),Icons.Outlined.Backup,tv){
     ServerSecret(passphrase,{passphrase=it},appText(R.string.management_archive_passphrase_at_least_16_characters))
     SettingsHint(appText(R.string.management_the_archive_is_encrypted_with_this))
     Action(appText(R.string.management_create_backup_2),tv,Modifier.fillMaxWidth(),enabled=passphrase.length>=16&&!managed.busy){val pass=passphrase;passphrase="";controller.action("admin/backups","POST",JSONObject().put("passphrase",pass),reload="admin/backups")}
    }
    SettingsCard(appText(R.string.management_download_backup),Icons.Outlined.FileDownload,tv){
     ServerSecret(password,{password=it},appText(R.string.management_owner_password_for_download_re_authentication))
     Text(appText(R.string.management_if_the_owner_password_is_not),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     managed.data?.optJSONArray("backups")?.let{rows->
      if(rows.length()==0)Text(appText(R.string.management_no_backups_yet),style=MaterialTheme.typography.bodyMedium)
      for(index in 0 until rows.length()){val backup=rows.getJSONObject(index)
       HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
       Text(backup.getString("id"),style=MaterialTheme.typography.labelLarge)
       Text(sizeLabel(backup.getLong("size")),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
       Action(appText(R.string.management_download_encrypted_backup),tv,secondary=true,enabled=password.isNotBlank()&&!managed.busy){downloadId=backup.getString("id");downloadSize=backup.getLong("size");downloader.launch(downloadId)}
      }
     }
    }
    SettingsDisclosure(appText(R.string.management_clear_history),appText(R.string.management_viewing_activity_and_positions_for_the),Icons.Outlined.DeleteOutline,tv){
     Text(appText(R.string.management_favorites_are_kept_other_accounts_are),style=MaterialTheme.typography.bodySmall)
     TextButton(modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),onClick={confirm=appText(R.string.management_clear_viewing_activity_and_positions_for) to {controller.action("history","DELETE");controller.syncNow()}}){Text(appText(R.string.management_clear_my_history),color=MaterialTheme.colorScheme.error)}
    }
   }
   "server-maintenance"->{
    Text(appText(R.string.management_maintenance),fontSize=26.sp,fontWeight=FontWeight.Bold)
    SettingsCard(appText(R.string.management_server_update),Icons.Outlined.SystemUpdate,tv){
     Text(appText(R.string.management_server_version, (managed.data?.optString("version") ?: appText(R.string.management_version_unverified)).toString()),style=MaterialTheme.typography.labelLarge)
     Text(appText(R.string.management_we_ll_verify_access_save_a),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
     Action(appText(R.string.management_update_server),tv,Modifier.fillMaxWidth()){model.page("server-update")}
    }
    if(managed.me?.optString("role")=="admin")SettingsCard(appText(R.string.management_move_server),Icons.Outlined.CloudSync,tv){
     Text(appText(R.string.management_accounts_history_and_device_sign_ins),style=MaterialTheme.typography.bodyMedium)
     Action(appText(R.string.management_prepare_move),tv,Modifier.fillMaxWidth(),secondary=true){model.page("server-migration")}
    }
    SettingsDisclosure(appText(R.string.management_other_operations),appText(R.string.management_restart_clear_cache_change_password_and),Icons.Outlined.Build,tv){HostPanel(s,model,tv,HostPanelKind.Maintenance)}
   }
   "server-update"->key(s.config.managedUrl){ServerUpdateScreen(s,model,tv)}
   "server-migration"->ServerMigrationScreen(s.config.managedUrl,managed,controller,tv)

   "server-resources"->{
    Text(appText(R.string.management_server_resources),fontSize=28.sp,fontWeight=FontWeight.Bold)
    if(managed.me?.optString("role")=="admin") ServerResourcesScreen(s.config,model.secrets,tv)
    else SettingsHint(appText(R.string.management_server_resources_are_available_to_administrators))
   }
   "server-jacred"->{
    Text(appText(R.string.management_release_search),fontSize=28.sp,fontWeight=FontWeight.Bold)
    val admin=managed.me?.optString("role")=="admin"
    if(admin) {
     var prowlarr by rememberSaveable(s.config.scope){mutableStateOf(false)}
     SettingsChoiceTabs("JacRed",Icons.Outlined.Dns,"Prowlarr",Icons.Outlined.Search,prowlarr,tv) {next->
      if(next!=prowlarr) {
       if(dirty)confirm=appText(R.string.management_discard_unsaved_jacred_changes) to {dirty=false;prowlarr=next}
       else prowlarr=next
      }
     }
     if(prowlarr) key(s.config.managedUrl,"prowlarr") {
      HostPanel(s,model,tv,HostPanelKind.Prowlarr,onSearchAdmin={searchAdmin=true})
     } else {
     var section by rememberSaveable(s.config.scope,s.config.managedUrl){mutableStateOf(JacredSection.Overview)}
     LaunchedEffect(section) {screenScroll.scrollTo(0)}
     JacredSectionTabs(section,tv) {next->
      if(next!=section) {
       if(dirty)confirm=appText(R.string.management_discard_unsaved_jacred_changes) to {dirty=false;section=next}
       else section=next
      }
     }
     val diagnostics=managed.data?.takeIf {it.optBoolean("jacredDiagnostics")}
     val installed=diagnostics?.optBoolean("installed")==true
     val api by remember(s.config,model.secrets){lazy{ManagedApi(s.config,model.secrets)}}
     var catalog by remember(s.config.scope,s.config.managedUrl) {mutableStateOf<JSONObject?>(null)}
     var catalogLoading by remember(s.config.scope,s.config.managedUrl) {mutableStateOf(false)}
     var catalogError by remember(s.config.scope,s.config.managedUrl) {mutableStateOf("")}
     var catalogRefresh by remember(s.config.scope,s.config.managedUrl) {mutableIntStateOf(0)}
     var requestedCatalogRefresh by remember(s.config.scope,s.config.managedUrl) {mutableIntStateOf(0)}
     when(section) {
      JacredSection.Settings -> key(s.config.managedUrl) {
       HostPanel(s,model,tv,HostPanelKind.Jacred,onDirty={dirty=it},onSearchAdmin={searchAdmin=false})
      }
      JacredSection.Jobs -> key(s.config.scope,s.config.managedUrl) {
       if(installed&&diagnostics!=null) {
        JacredJobsPanel(tv,
         load={withContext(Dispatchers.IO){api.authorized(JACRED_JOBS)}},
         start={tracker,job->withContext(Dispatchers.IO){
          api.authorized(JACRED_JOBS,"POST",JSONObject().put("tracker",tracker).put("job",job))
         }},
        )
        JacredCollectionPanel(diagnostics,tv,managed.busy,
         onCollect={controller.action("admin/jacred/collect","POST",reload=JACRED_OVERVIEW)},
         onSettings={section=JacredSection.Settings},
        )
       } else SettingsCard(appText(R.string.management_jacred_background_tasks),Icons.Outlined.Schedule,tv) {
        Text(if(diagnostics==null) appText(R.string.management_service_information_unavailable) else appText(R.string.management_jacred_is_not_installed_yet))
        if(diagnostics==null) Action(appText(R.string.management_refresh_status_2),tv,secondary=true,enabled=!managed.busy) {controller.load(JACRED_OVERVIEW)}
        else Action(appText(R.string.management_install_jacred),tv) {section=JacredSection.Settings}
       }
      }
      JacredSection.Overview -> {
       val separateCatalog=diagnostics?.optBoolean("separateCatalogStats")==true
       val canRebuildCatalog=diagnostics?.optBoolean("refreshCatalogStats")==true
       val lastRun=diagnostics?.optJSONObject("index")?.optJSONArray("history")?.optJSONObject(0)?.optLong("updatedAt")
       LaunchedEffect(s.config.scope,s.config.managedUrl,separateCatalog,canRebuildCatalog,installed,lastRun,catalogRefresh) {
        if(separateCatalog&&installed) {
         catalogLoading=true
         catalogError=""
         try {
          if(canRebuildCatalog&&catalogRefresh!=requestedCatalogRefresh) {
           withContext(Dispatchers.IO){api.authorized("admin/jacred/stats","POST")}
           requestedCatalogRefresh=catalogRefresh
          }
          do {
           val fresh=withContext(Dispatchers.IO){api.authorized("admin/jacred/stats")}
           if(fresh.has("catalogCount")||catalog==null)catalog=fresh
           val refreshState=fresh.optString("refreshState")
           if(refreshState=="failed")catalogError=appText(R.string.management_jacred_could_not_recalculate_statistics_try)
           if(refreshState=="running")delay(2_000)
          } while(refreshState=="running")
         } catch(e:CancellationException) {
          throw e
         } catch(e:Exception) {
          if(e is HttpFailure&&e.status in setOf(401,403))catalog=null
          catalogError=safeError(e)
         } finally {
          catalogLoading=false
         }
        }
       }
       JacredOverviewPanel(diagnostics,tv,managed.busy,
        catalog=if(separateCatalog) catalog else diagnostics,
        catalogLoading=if(separateCatalog) catalogLoading||(installed&&catalog==null&&catalogError.isBlank()) else managed.busy,
        catalogError=if(separateCatalog) catalogError else "",
        onCatalogRefresh={if(separateCatalog) catalogRefresh++ else controller.load(JACRED_OVERVIEW)},
        onSettings={section=JacredSection.Settings},
        onRefresh={controller.load(JACRED_OVERVIEW)},
        onProbe={query->withContext(Dispatchers.IO){
         val encoded=java.net.URLEncoder.encode(query,"UTF-8").replace(".","%2E")
         api.authorized("$JACRED_OVERVIEW&query=$encoded").getInt("probeCount")
        }},
       )
      }
     }
     val indexing=diagnostics?.optBoolean("collectQueued")==true||diagnostics?.optJSONObject("index")?.optString("state")=="running"
     val lifecycle=LocalLifecycleOwner.current.lifecycle
     LaunchedEffect(s.config.scope,s.config.managedUrl,section) {
      if(section==JacredSection.Jobs)controller.load(JACRED_OVERVIEW)
     }
     LaunchedEffect(s.config.scope,s.config.managedUrl,lifecycle,section,indexing) {
      if(section==JacredSection.Jobs&&indexing)lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
       while(true){delay(6_000);controller.load(JACRED_OVERVIEW)}
      }
     }
     }
    } else if(managed.me!=null) SettingsHint(appText(R.string.management_search_settings_are_available_to_server))
   }
   "server-install"->{Text(appText(R.string.management_server_installation),fontSize=28.sp,fontWeight=FontWeight.Bold);InstallSshPanel(s,model,tv)}
   "server-torr"->{
    var limitsDirty by remember{mutableStateOf(false)};var torrDirty by remember{mutableStateOf(false)};var limitsRevision by remember{mutableIntStateOf(0)}
    Text(appText(R.string.management_torrserver_settings),fontSize=26.sp,fontWeight=FontWeight.Bold)
    if(managed.me?.optString("role")=="admin") PlaybackStreamsPanel(s.config,model.secrets,tv)
    PlaybackLimitsPanel(s,model,tv,onDirty={limitsDirty=it;dirty=it||torrDirty},onSaved={limitsRevision++})
    key(s.config.managedUrl){HostPanel(s,model,tv,HostPanelKind.TorrServer,limitsRevision=limitsRevision,onDirty={torrDirty=it;dirty=it||limitsDirty})}
   }
  }
  if(page!="managed-login"&&managed.message.isNotBlank()) Text(managed.message,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
 }
 }
 Box(Modifier.fillMaxSize()) {
 BoxWithConstraints(if(adminTarget==null||tv) Modifier.fillMaxSize() else Modifier.fillMaxSize().alpha(0f).clearAndSetSemantics { hideFromAccessibility() }) {
  if((tv||maxWidth>=840.dp)&&page.startsWith("server-")&&page!="server-install") Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
   Column(Modifier.width(if(tv)240.dp else 260.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    listOf(appText(R.string.management_overview) to "server-overview",appText(R.string.management_resources) to "server-resources",appText(R.string.management_users) to "server-users","TorrServer" to "server-torr",appText(R.string.management_release_search) to "server-jacred",appText(R.string.management_tmdb_and_catalog) to "server-tmdb",appText(R.string.management_history_and_backups) to "server-history",appText(R.string.management_maintenance) to "server-maintenance").filter {it.second=="server-overview"||managed.me?.optString("role")=="admin"}.forEach {(label,destination)->Action(label,tv,Modifier.fillMaxWidth(),secondary=page!=destination){if(dirty)confirm=appText(R.string.management_discard_unsaved_changes) to {dirty=false;model.page(destination)} else model.page(destination)}}
   }
   Box(Modifier.weight(1f)){BoundedPane(!tv){content()}}
  }else BoundedPane(!tv){content()}
 }
 if(adminTarget!=null) {
  val config=s.config
  val admin=remember(config,model.secrets){ManagedSearchAdmin(ManagedApi(config,model.secrets))}
  val close={keyboard?.hide();searchAdmin=null}
  val screen:@Composable ()->Unit={
   SearchAdminScreen(tv,if(adminTarget)"Prowlarr" else "JacRed",onClose=close) { opened ->admin.open(adminTarget,opened)}
  }
  if(tv) Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false),content=screen)
  else screen()
 }
 }
}
@Composable private fun JacredSectionTabs(section:JacredSection,tv:Boolean,onSelect:(JacredSection)->Unit) {
 Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
  JacredSection.entries.forEach {destination->
   val current=destination==section
   val modifier=Modifier.weight(1f).fillMaxHeight()
   if(tv) TvSelection(destination.title,current,modifier){onSelect(destination)}
   else OutlinedButton(
    onClick={onSelect(destination)},
    modifier=modifier.semantics{selected=current;role=Role.Tab},
    colors=ButtonDefaults.outlinedButtonColors(
     containerColor=if(current)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
     contentColor=if(current)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
    ),
    contentPadding=PaddingValues(horizontal=4.dp,vertical=8.dp),
   ){Text(destination.title)}
  }
 }
}

@Composable internal fun SelectionContainerCompat(text:String){androidx.compose.foundation.text.selection.SelectionContainer {Text(text)}}
@Composable internal fun ServerField(value:String,onChange:(String)->Unit,label:String,singleLine:Boolean=true){
 NavigationTextField(value,onChange,label={Text(label)},singleLine=singleLine,maxLines=if(singleLine)1 else 6,modifier=Modifier.fillMaxWidth().tvFieldNavigation().semantics{contentDescription=label},shape=MaterialTheme.shapes.small)
}
@Composable internal fun ServerSecret(value:String,onChange:(String)->Unit,label:String,modifier:Modifier=Modifier.semantics{contentDescription=label}){
 var visible by remember{mutableStateOf(false)}
 val tv=LocalTvNavigation.current
 val field=remember {FocusRequester()}
 val toggle=remember {FocusRequester()}
 Box(if(tv) Modifier.focusProperties {onEnter={field.requestFocus()}}.focusGroup() else Modifier) {
 NavigationTextField(value,onChange,label={Text(label)},singleLine=true,
  keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Password,autoCorrectEnabled=false),
  hideText=!visible,
  modifier=modifier.fillMaxWidth().focusRequester(field).tvFieldNavigation(toggle),shape=MaterialTheme.shapes.small,
  trailingIcon={IconButton(modifier=Modifier.focusRequester(toggle)
   .then(if(tv) Modifier.focusProperties {left=field} else Modifier).tvFocusRing(tv),
   onClick={visible=!visible}){Icon(if(visible)Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,if(visible)appText(R.string.management_hide_password) else appText(R.string.management_show_password))}})
 }
}
@Composable private fun ServerToggle(label:String,value:Boolean,onChange:(Boolean)->Unit){SettingsToggle(label,value,onChange)}

@Composable private fun InstallSshPanel(s:WatchState,model:WatchModel,tv:Boolean) {
 val context=LocalContext.current
 val keyboard=LocalSoftwareKeyboardController.current
 val scope=rememberCoroutineScope()
 val ssh=remember(context,model.secrets){OwnerSsh(context,model.secrets)}
 val pendingKey="install.pending:${s.config.scope.ifBlank{"direct"}}"
 var host by rememberSaveable{mutableStateOf("")}
 var port by rememberSaveable{mutableStateOf("22")}
 var password by remember{mutableStateOf("")}
 var save by remember{mutableStateOf(true)}
 var advanced by remember{mutableStateOf(false)}
 var ready by remember{mutableStateOf(false)}
 var busy by remember{mutableStateOf(false)}
 var message by remember{mutableStateOf("")}
 var trust by remember{mutableStateOf<HostKeyRequired?>(null)}
 var verifiedFingerprint by remember{mutableStateOf("")}
 var installationJson by rememberSaveable{mutableStateOf<String?>(null)}
 val progress=installationJson?.let {InstallationProgress.from(JSONObject(it))}
 fun showProgress(value:InstallationProgress){installationJson=JSONObject().put("stage",value.stage).put("state",value.state).put("code",value.code).put("updated",value.updated).toString()}
 fun target()=SshTarget(host.trim(),port.toIntOrNull() ?: 0,"root",password)
 fun perform(block:suspend (SshTarget)->Unit){
  if(busy)return
  keyboard?.hide();busy=true;message=appText(R.string.management_checking_ssh)
  scope.launch {
   try{block(target())}
   catch(e:CancellationException){throw e}
   catch(e:HostKeyRequired){trust=e;message=e.message.orEmpty()}
   catch(e:Exception){
    message=installationError(e)
    if(installationJson!=null)showProgress(InstallationProgress.from(JSONObject(installationJson!!)).copy(
     state=if(e is IllegalArgumentException)"failed" else "unreachable",
     code=if(e is IllegalArgumentException)"client_validation" else "connection_error"))
   }finally{busy=false}
  }
 }
 suspend fun finishInstallation(target:SshTarget){
  var result:InstallationProgress
  do {
   result=InstallationProgress.from(ssh.status(target));showProgress(result)
   message=if(result.terminal)installationFailure(result.code) else installationLabel(JSONObject().put("stage",result.stage))
   if(result.state=="running")delay(3000)
  }while(result.state=="running")
  if(result.state!="installed")return
  showProgress(result.copy(stage="verifying",state="running"));message=appText(R.string.management_checking_https_the_database_and_torrserver)
  connectInstalled(target,ssh,model){message=it}
  model.secrets.put(pendingKey,"");ready=true;password=""
 }
 fun checkInstallation(){showProgress((progress ?: InstallationProgress()).copy(state="running",code=""));perform{target->finishInstallation(target)}}
 fun startInstallation(){
  showProgress(InstallationProgress());perform{target->
   message=appText(R.string.management_checking_ssh_and_transferring_the_signed)
   ssh.install(target)
   if(save)model.secrets.put(pendingKey,JSONObject().put("host",target.host).put("port",target.port).put("password",target.password).toString())
   message=appText(R.string.management_the_server_task_started_waiting_for);delay(3000);finishInstallation(target)
  }
 }
 val unlock=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
  if(it.resultCode==Activity.RESULT_OK){
   password=runCatching{JSONObject(model.secrets.get(pendingKey)).getString("password")}.getOrDefault("")
   message=appText(R.string.management_ssh_access_is_unlocked_on_this)
  }
 }
 if(ready){InstallationReady(tv,onOpen={model.page("home")},onTmdb={model.page("server-tmdb")},onUsers={model.page("server-users")});return}
 if(progress!=null)InstallationScreen(progress,busy,message,tv,onRetry={checkInstallation()},onRestart={startInstallation()},
  onCancel={scope.launch{try{ssh.cancel(target());message=appText(R.string.management_stop_requested_waiting_for_server_confirmation)}catch(e:CancellationException){throw e}catch(e:Exception){message=installationError(e)}}},
  onEdit={installationJson=null})
 else {
  Text(appText(R.string.management_grant_ssh_access),fontSize=26.sp,fontWeight=FontWeight.Bold)
  Text(appText(R.string.management_ssh_is_required_to_install_mjwatch))
  if(model.secrets.get(pendingKey).isNotBlank())Action(appText(R.string.management_resume_the_last_installation),tv,secondary=true,enabled=!busy){
   val pending=JSONObject(model.secrets.get(pendingKey))
   host=pending.getString("host");port=pending.getInt("port").toString()
   val manager=context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
   val intent=manager.createConfirmDeviceCredentialIntent("MJWatch",appText(R.string.management_unlock_saved_ssh_access))
   if(intent!=null)unlock.launch(intent) else message=appText(R.string.management_enter_the_ssh_password_to_continue)
  }
  ServerField(host,{host=it},appText(R.string.management_server_ip_or_domain))
  ServerField("root",{},appText(R.string.management_ssh_user))
  ServerSecret(password,{password=it},appText(R.string.management_ssh_password))
  TextButton(modifier=Modifier.tvFocusRing(tv),onClick={advanced=!advanced}){Text(appText(R.string.management_advanced_ssh_port, port.toString()))}
  if(advanced)ServerField(port,{port=it},appText(R.string.management_ssh_port))
  ServerToggle(appText(R.string.management_save_ssh_access_until_installation_is),save){save=it}
  Action(appText(R.string.management_install_automatically),tv,Modifier.fillMaxWidth(),enabled=!busy&&host.isNotBlank()&&password.isNotBlank()){startInstallation()}
  Action(appText(R.string.management_check_status_and_connect),tv,secondary=true,enabled=!busy&&host.isNotBlank()&&password.isNotBlank()){
   showProgress(InstallationProgress());checkInstallation()
  }
  if(message.isNotBlank())Text(message,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
 }
 if(trust!=null)AlertDialog(onDismissRequest={trust=null},title={Text(if(trust!!.changed)appText(R.string.management_ssh_host_key_changed) else appText(R.string.management_check_the_ssh_host_key))},text={Column{Text(trust!!.fingerprint);Text(appText(R.string.management_compare_the_fingerprint_with_your_provider));if(trust!!.changed)ServerField(verifiedFingerprint,{verifiedFingerprint=it},appText(R.string.management_fingerprint_from_the_trusted_console))}},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),enabled=!trust!!.changed||verifiedFingerprint==trust!!.fingerprint,onClick={ssh.trust(target(),trust!!.fingerprint);trust=null;message=appText(R.string.management_trust_saved_retry_the_operation)}){Text(appText(R.string.management_trust_the_verified_key))}},dismissButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={trust=null}){Text(appText(R.string.management_cancel))}})
}

private suspend fun connectInstalled(target:SshTarget,ssh:OwnerSsh,model:WatchModel,message:(String)->Unit){
 val key="installOperation:${target.host}:${target.port}";var operation=model.secrets.get(key);if(operation.isBlank()){operation=UUID.randomUUID().toString();model.secrets.put(key,operation)}
 val bootstrap=ssh.bootstrap(target,operation);val host=if(target.host.contains(':'))"[${target.host}]" else target.host;val url="https://$host${bootstrap.getString("listen")}";val c=model.state.value.config.copy(connectionMode="managed",managedUrl=url,serverId="",userId="",demo=false)
 model.secrets.put("ca:${endpoint(url).origin()}",bootstrap.getString("ca"));val api=ManagedApi(c,model.secrets);api.saveTokens(bootstrap);val me=api.authorized("me");check(me.getString("role")=="admin"){appText(R.string.management_the_server_did_not_confirm_administrator)};val status=api.authorized("admin/status");check(status.getBoolean("databaseHealthy")&&status.getBoolean("torrserverHealthy")){appText(R.string.management_https_is_available_but_the_database)};api.authorized("admin/probe","POST")
 model.managed.connected(c,api.sessionTokens())
 message(appText(R.string.management_the_server_is_ready_the_app))
}

private fun installationLabel(result:JSONObject):String {val stage=when(result.optString("stage")){"checking"->appText(R.string.management_checking_the_server);"installing_torrserver"->appText(R.string.management_installing_torrserver);"installing_mjwatch"->appText(R.string.management_installing_mjwatch);"securing"->appText(R.string.management_setting_up_security_and_automatic_startup);"verifying","awaiting_app_verification"->appText(R.string.management_verifying_and_connecting_the_app);"failed"->appText(R.string.management_installation_interrupted);else->appText(R.string.management_checking_status)};return stage+result.optString("code").takeIf{it.isNotBlank()}?.let{" · $it"}.orEmpty()}

internal fun prowlarrInstallError(code:String):String=when(code){
 "unsupported_architecture"->appText(R.string.management_prowlarr_installation_is_supported_on_linux)
 "existing_service_conflict"->appText(R.string.management_the_server_already_has_a_prowlarr)
 "port_in_use"->appText(R.string.management_port_19696_is_already_in_use)
 "download_failed"->appText(R.string.management_the_server_could_not_download_prowlarr)
 "dependency_install_failed"->appText(R.string.management_could_not_install_sqlite_check_the)
 "checksum_mismatch"->appText(R.string.management_the_prowlarr_archive_checksum_did_not)
 "service_unavailable"->appText(R.string.management_prowlarr_did_not_respond_after_starting)
 else->appText(R.string.management_prowlarr_installation_was_interrupted_refresh_the)
}
