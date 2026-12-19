package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable internal fun PlaybackLimitsPanel(s:WatchState,model:WatchModel,tv:Boolean,onDirty:(Boolean)->Unit,onSaved:()->Unit){
 val scope=rememberCoroutineScope()
 var snapshot by remember(s.config.scope){mutableStateOf<JSONObject?>(null)}
 var draft by remember(s.config.scope){mutableStateOf(JSONObject())}
 var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")};var unsupported by remember{mutableStateOf(false)}
 val dirty=snapshot?.getJSONObject("settings")?.toString()?.let{it!=draft.toString()} ?: false
 LaunchedEffect(dirty){onDirty(dirty)}
 fun load(){if(busy)return;busy=true;scope.launch{try{
  val data=withContext(Dispatchers.IO){ManagedApi(s.config,model.secrets).authorized("admin/playback/settings")}
  snapshot=data;draft=JSONObject(data.getJSONObject("settings").toString());unsupported=false;message=""
 }catch(e:CancellationException){throw e}catch(e:Exception){unsupported=e is HttpFailure&&e.status==404;message=if(unsupported)appText(R.string.watch_update_the_server_to_configure_simultaneous_streams) else safeError(e)}finally{busy=false}}}
 LaunchedEffect(s.config.scope){load()}
 LoadingLayout(snapshot == null) {
     if(snapshot==null)SettingsCard(appText(R.string.watch_simultaneous_streams),Icons.Outlined.PlayCircleOutline,tv){
      if(busy || message.isBlank()) SettingsFormSkeleton(appText(R.string.management_loading_settings),
       SettingsLoadingRow.Hint, SettingsLoadingRow.Field, SettingsLoadingRow.Field, SettingsLoadingRow.Action)
      if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodyMedium)
      if(unsupported)TextButton(onClick={model.page("server-update")},modifier=Modifier.tvFocusRing(tv)){Text(appText(R.string.watch_update_server))}
      else if(!busy && message.isNotBlank())TextButton(onClick={load()},modifier=Modifier.tvFocusRing(tv)){Text(appText(R.string.watch_retry_loading))}
     }else{
      PlaybackLimitsEditor(snapshot!!,draft,tv,busy,{draft=it}){
       if(!busy){busy=true;scope.launch{try{
        val result=withContext(Dispatchers.IO){ManagedApi(s.config,model.secrets).authorized("admin/playback/settings","PATCH",draft,snapshot!!.getString("revision"))}
        snapshot=result;draft=JSONObject(result.getJSONObject("settings").toString());message=appText(R.string.watch_limits_saved_active_streams_will_continue);onSaved()
       }catch(e:CancellationException){throw e}catch(e:Exception){message=safeError(e)}finally{busy=false}}}
      }
      if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
      if(dirty||message.isNotBlank())TextButton(onClick={load()},enabled=!busy,modifier=Modifier.tvFocusRing(tv)){Text(if(dirty)appText(R.string.watch_reload_limits_and_discard_changes) else appText(R.string.watch_refresh_limits))}
     } }

}

@Composable fun PlaybackLimitsEditor(snapshot:JSONObject,draft:JSONObject,tv:Boolean,busy:Boolean=false,onChange:(JSONObject)->Unit,onSave:()->Unit){
 val recommended=snapshot.optInt("recommendedMaxStreams",1)
 val maximum=snapshot.optInt("maximumStreams",8)
 val total=draft.optInt("maxStreams").takeIf{it>0} ?: recommended
 val dirty=draft.toString()!=snapshot.getJSONObject("settings").toString()
 fun change(name:String,n:Int){
  val next=JSONObject(draft.toString()).put(name,n)
  val nextTotal=if(n==0)recommended else n
  if(name=="maxStreams"&&next.optInt("maxStreamsPerUser")>nextTotal)next.put("maxStreamsPerUser",0)
  onChange(next)
 }

 SettingsCard(appText(R.string.watch_simultaneous_streams),Icons.Outlined.PlayCircleOutline,tv){
  Text(appText(R.string.watch_limits_apply_to_the_whole_server_and),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  LimitChoice(appText(R.string.watch_server_wide),draft.optInt("maxStreams"),recommended,maximum,tv,busy){change("maxStreams",it)}
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
   AdviceTile(appText(R.string.watch_recommended_for_available_ram),appText(R.string.watch_auto_1, recommended),tv,Modifier.weight(1f).fillMaxHeight()){if(!busy)change("maxStreams",0)}
   Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.small,modifier=Modifier.weight(1f).fillMaxHeight()){Column(Modifier.padding(12.dp)){Text(appText(R.string.watch_maximum_supported),style=MaterialTheme.typography.labelSmall);Text(appText(R.string.watch_1_streams, maximum),style=MaterialTheme.typography.labelLarge)}}
  }
  if(total>recommended)Text(appText(R.string.watch_this_exceeds_the_recommendation_for_available_memory),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.tertiary)
  LimitChoice(appText(R.string.watch_per_account),draft.optInt("maxStreamsPerUser").coerceAtMost(total),minOf(2,total),total,tv,busy){change("maxStreamsPerUser",it)}
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
   AdviceTile(appText(R.string.watch_recommended),appText(R.string.watch_auto_1, minOf(2,total)),tv,Modifier.weight(1f).fillMaxHeight()){if(!busy)change("maxStreamsPerUser",0)}
   Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.small,modifier=Modifier.weight(1f).fillMaxHeight()){Column(Modifier.padding(12.dp)){Text(appText(R.string.watch_server_maximum),style=MaterialTheme.typography.labelSmall);Text(appText(R.string.watch_1_streams, total),style=MaterialTheme.typography.labelLarge)}}
  }
  Text(appText(R.string.watch_lowering_the_limit_does_not_stop_active),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  Action(appText(R.string.watch_save_limits),tv,Modifier.fillMaxWidth(),enabled=dirty&&!busy,loading=busy,icon=Icons.Outlined.Check,onClick=onSave)
 }
}

@Composable private fun LimitChoice(label:String,value:Int,automatic:Int,maximum:Int,tv:Boolean,busy:Boolean,onChange:(Int)->Unit){
 var expanded by remember{mutableStateOf(false)}
 Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
  Text(label,style=MaterialTheme.typography.labelLarge)
  Box{
   OutlinedButton(onClick={expanded=true},enabled=!busy,modifier=Modifier.fillMaxWidth().tvFocusRing(tv).semantics{contentDescription=label}){
    Text(if(value==0)appText(R.string.watch_auto_1, automatic) else "$value",modifier=Modifier.weight(1f));Icon(Icons.Outlined.ExpandMore,null)
   }
   DropdownMenu(expanded,onDismissRequest={expanded=false},modifier=Modifier.heightIn(max=360.dp)){
    for(n in 0..maximum)DropdownMenuItem(text={Text(if(n==0)appText(R.string.watch_auto_1, automatic) else "$n")},onClick={expanded=false;onChange(n)})
   }
  }
 }
}
