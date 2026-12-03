package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.*
import org.json.JSONObject

/** The production editor also accepts snapshots in native UI regression tests. */
@Composable fun TorrServerEditor(snapshot:JSONObject,draft:JSONObject,tv:Boolean,onChange:(JSONObject)->Unit,onDefaults:()->Unit){
 val fields=snapshot.getJSONArray("fields");val all=(0 until fields.length()).map{fields.getJSONObject(it)}
 fun change(name:String,value:Any)=onChange(JSONObject(draft.toString()).put(name,value))
 @Composable fun field(name:String){all.firstOrNull{it.optString("name")==name&&draft.has(name)}?.let {TorrInput(snapshot,draft,it,tv){value->change(name,value)}}}
 val settings=snapshot.getJSONObject("settings")
 val savedMode=torrCacheUsesDisk(settings)
 val selectedMode=torrCacheUsesDisk(draft)
 val budget=torrCacheBudget(snapshot,draft)
 SettingsCard(appText(R.string.management_video_cache),Icons.Outlined.Memory,tv){
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
   Text(appText(R.string.management_mode_reported_by_the_server),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
   Text(when(savedMode){true->appText(R.string.management_disk);false->appText(R.string.management_ram);null->appText(R.string.management_unknown)},style=MaterialTheme.typography.labelLarge)
  }
  Text(appText(R.string.management_where_to_store_downloaded_video_segments),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
  SettingsChoiceTabs(appText(R.string.management_in_memory),Icons.Outlined.Memory,appText(R.string.management_on_disk),Icons.Outlined.Storage,selectedMode,tv){change("UseDisk",it)}
  if(selectedMode!=savedMode)Text(appText(R.string.management_the_mode_will_change_after_saving),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
  if(budget!=null){
   val free=budget.optLong("availableBytes")/1048576
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
    Text(if(selectedMode==true)appText(R.string.management_free_disk_space) else appText(R.string.management_free_ram),color=MaterialTheme.colorScheme.onSurfaceVariant)
    Text(if(selectedMode==true)appText(R.string.management_mib_2, free.toString()) else appText(R.string.management_mib_3, free.toString(), (budget.optLong("totalBytes")/1048576).toString()),style=MaterialTheme.typography.labelLarge)
   }
   if(selectedMode==false)LinearProgressIndicator(progress={ (budget.optDouble("availableBytes")/budget.optDouble("totalBytes")).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
   budget.optLong("reserveBytes").takeIf {it>0}?.let {reserve->
    Text(if(selectedMode==true)appText(R.string.management_disk_reserve_mib, (reserve/1048576).toString()) else appText(R.string.management_ram_reserved_for_the_system_and, (reserve/1048576).toString()),
     style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
   }
  }else if(selectedMode!=null){
   val pendingPath=selectedMode&&draft.optString("TorrentsSavePath")!=settings.optString("TorrentsSavePath")
   Text(when {
    pendingPath->appText(R.string.management_available_space_in_the_new_directory)
    selectedMode->appText(R.string.management_free_disk_space_is_unknown)
    else->appText(R.string.management_free_ram_is_unknown)
   },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
  field("CacheSize")
  Text(appText(R.string.management_cache_size_applies_to_one_release),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  snapshot.optJSONObject("resources")?.optInt("plannedTorrents",0)?.takeIf{budget!=null&&it>0}?.let{count->Text(appText(R.string.management_the_estimated_maximum_assumes_releases_and, count.toString()),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
  field("PreloadCache")
 }
 var network by rememberSaveable{mutableStateOf(false)}
 SettingsGroup(tv){
  SettingsActionRow(Icons.Outlined.Lan,appText(R.string.management_network),if(network)appText(R.string.management_hide_options) else appText(R.string.management_connections_and_speed),tv){network=!network}
  if(network)Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){field("ConnectionsLimit");field("DownloadRateLimit");field("UploadRateLimit")}
 }
 var advanced by rememberSaveable{mutableStateOf(false)}
 val basic=setOf("UseDisk","CacheSize","PreloadCache","ConnectionsLimit","DownloadRateLimit","UploadRateLimit")
 SettingsGroup(tv){
  SettingsActionRow(Icons.Outlined.Tune,appText(R.string.management_advanced_settings),if(advanced)appText(R.string.management_hide_options) else appText(R.string.management_read_ahead_protocols_and_storage),tv){advanced=!advanced}
  if(advanced)Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
   all.filter{it.optString("name") !in basic&&draft.has(it.optString("name"))}.forEach{TorrInput(snapshot,draft,it,tv){value->change(it.getString("name"),value)}}
   TextButton(onClick=onDefaults,modifier=Modifier.tvFocusRing(tv)){Icon(Icons.Outlined.RestartAlt,null);Spacer(Modifier.width(8.dp));Text(appText(R.string.management_factory_settings))}
  }
 }
}

@Composable private fun TorrInput(snapshot:JSONObject,draft:JSONObject,field:JSONObject,tv:Boolean,onChange:(Any)->Unit){
 val name=field.getString("name")
 val label=when(name){
  "TorrentsSavePath" -> appText(R.string.management_torr_cache_directory)
  "CacheSize" -> appText(R.string.management_torr_cache_size)
  "PreloadCache" -> appText(R.string.management_torr_preload)
  "ReaderReadAHead" -> appText(R.string.management_torr_read_ahead)
  "UseDisk" -> appText(R.string.management_torr_disk_cache)
  "RemoveCacheOnDrop" -> appText(R.string.management_torr_remove_cache_on_drop)
  "DownloadRateLimit" -> appText(R.string.management_torr_download_limit)
  "UploadRateLimit" -> appText(R.string.management_torr_upload_limit)
  "ConnectionsLimit" -> appText(R.string.management_torr_connections)
  "TorrentDisconnectTimeout" -> appText(R.string.management_torr_disconnect_timeout)
  "ForceEncrypt" -> appText(R.string.management_torr_peer_encryption)
  "DisableUpload" -> appText(R.string.management_torr_allow_uploads)
  "PeersListenPort" -> appText(R.string.management_torr_peer_port)
  "RetrackersMode" -> appText(R.string.management_torr_retrackers)
  "ResponsiveMode" -> appText(R.string.management_torr_responsive_mode)
  else -> field.getString("label")
 }
 if(field.optBoolean("boolean")){
  val negative=field.optBoolean("negative")
  SettingsToggle(label,if(negative)!draft.optBoolean(name) else draft.optBoolean(name),{onChange(if(negative)!it else it)})
  return
 }
 if(field.optString("unit")=="path"){ServerField(draft.optString(name),{onChange(it)},label);return}
 val advice=torrFieldAdvice(snapshot,draft,field);val scale=if(name=="CacheSize")1048576L else 1L
 val unit=when {
  name=="CacheSize" -> appText(R.string.management_mib)
  name=="TorrentDisconnectTimeout" -> appText(R.string.management_torr_timeout_unit)
  field.optString("unit")=="KiB/s" -> appText(R.string.management_kib_s)
  else -> field.optString("unit")
 }
 var text by remember(draft.opt(name)){mutableStateOf((draft.opt(name) as? Number)?.let{(it.toLong()/scale).toString()} ?: draft.optString(name))}
 val value=text.toLongOrNull()?.let{runCatching{Math.multiplyExact(it,scale)}.getOrNull()}
 val old=snapshot.getJSONObject("settings").optLong(name)
 val exceeds=value!=null&&value>advice.maximum&&(if(name=="CacheSize")value>old||torrCacheUsesDisk(snapshot.getJSONObject("settings"))!=torrCacheUsesDisk(draft) else value!=old)
 val invalid=value==null||value<field.optLong("min")||value>field.optLong("max")||exceeds
 Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  NavigationTextField(text,{text=it;onChange(it.toLongOrNull()?.let{n->runCatching{Math.multiplyExact(n,scale)}.getOrNull()} ?: it)},label={Text(label)},suffix={Text(unit)},singleLine=true,isError=invalid,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth().tvFieldNavigation().semantics{contentDescription=label},shape=MaterialTheme.shapes.small,
   supportingText={if(invalid)Text(if(exceeds)appText(R.string.management_exceeds_available_server_capacity) else appText(R.string.management_enter_a_number_from_to, (field.optLong("min")/scale).toString(), (advice.maximum/scale).toString()))})
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
   advice.recommended?.let{n->AdviceTile(appText(R.string.management_recommended),if(n==0L&&name.endsWith("RateLimit"))appText(R.string.management_unlimited) else "${n/scale} $unit".trim(),tv,Modifier.weight(1f).fillMaxHeight()){onChange(n)}}
   Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.small,modifier=Modifier.weight(1f).fillMaxHeight()){
    Column(Modifier.padding(12.dp)){Text(if(advice.measured)appText(R.string.management_server_maximum) else appText(R.string.management_torrserver_limit),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text("${advice.maximum/scale} $unit".trim(),style=MaterialTheme.typography.labelLarge)}
   }
  }
  if(name=="PreloadCache"&&value!=null&&value in 0..100){
   val cache=(draft.opt("CacheSize") as? Number)?.toLong()?.takeIf {it>=0}
   if(cache!=null)Text(appText(R.string.management_of_the_selected_cache_mib_before, value.toString(), (cache/100*value/1048576).toString()),
    style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
 }
}

@Composable internal fun AdviceTile(title:String,value:String,tv:Boolean,modifier:Modifier=Modifier,onClick:()->Unit){
 val focus=androidx.compose.ui.platform.LocalFocusManager.current
 val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
 Surface(onClick={focus.clearFocus();keyboard?.hide();onClick()},color=MaterialTheme.colorScheme.primaryContainer,shape=MaterialTheme.shapes.small,modifier=modifier.tvFocusRing(tv)){
  Column(Modifier.heightIn(min=56.dp).padding(12.dp)){Text(title,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onPrimaryContainer);Text(value,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onPrimaryContainer)}
 }
}
