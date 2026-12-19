package dev.mjwatch.designsystem

import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

interface WatchPreferences {
 @Composable fun Card(title:String, icon:ImageVector, content:@Composable ColumnScope.()->Unit)
 @Composable fun Link(icon:ImageVector, title:String, value:String?, expanded:Boolean?, onClick:()->Unit)
 @Composable fun Toggle(title:String, checked:Boolean, onCheckedChange:(Boolean)->Unit, modifier:Modifier, description:String?, icon:ImageVector?)
 @Composable fun Divider()
}

internal val LocalWatchPreferences = staticCompositionLocalOf<WatchPreferences?> { null }

internal enum class SettingsLoadingRow { Field, Switch, Hint, Action }

@Composable
internal fun SettingsFormSkeleton(label: String, vararg rows: SettingsLoadingRow) {
    ContentSkeleton(label, gap = 16.dp) {
        rows.forEach { row ->
            when (row) {
                SettingsLoadingRow.Field -> SkeletonBlock(Modifier.fillMaxWidth().height(56.dp), MaterialTheme.shapes.medium)
                SettingsLoadingRow.Switch -> Row(
                    Modifier.fillMaxWidth().height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { SkeletonBlock(Modifier.fillMaxWidth(.65f).height(16.dp)) }
                    SkeletonBlock(Modifier.size(48.dp, 28.dp), CircleShape)
                }
                SettingsLoadingRow.Hint -> {
                    SkeletonBlock(Modifier.fillMaxWidth(.8f).height(12.dp))
                }
                SettingsLoadingRow.Action -> SkeletonBlock(Modifier.fillMaxWidth().height(52.dp), MaterialTheme.shapes.medium)
            }
        }
    }
}

@Composable internal fun SettingsCard(title:String,icon:ImageVector,tv:Boolean,content:@Composable ColumnScope.()->Unit){
 val preferences=LocalWatchPreferences.current
 if(!tv && preferences!=null) {
  preferences.Card(title,icon,content)
  return
 }
 SettingsGroup(tv){Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
   Icon(icon,null,tint=MaterialTheme.colorScheme.primary)
   Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f).semantics{heading()})
  }
  content()
 }}
}

@Composable internal fun SettingsDisclosure(title:String,subtitle:String?,icon:ImageVector,tv:Boolean,initiallyOpen:Boolean=false,content:@Composable ColumnScope.()->Unit){
 var open by rememberSaveable{mutableStateOf(initiallyOpen)}
 SettingsGroup(tv){
  Box(Modifier.semantics{stateDescription=if(open)appText(R.string.management_expanded) else appText(R.string.management_collapsed)}){
   SettingsActionRow(icon,title,if(open&&subtitle!=null)appText(R.string.management_hide_options) else subtitle,tv,expanded=open){open=!open}
  }
  if(open)Column(Modifier.padding(start=20.dp,end=20.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp),content=content)
 }
}

@Composable internal fun SettingsHint(text:String){
 Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.small){
  Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
   Icon(Icons.Outlined.Info,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
   Text(text,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
 }
}

@Composable internal fun SettingsChoiceTabs(
 firstLabel:String,firstIcon:ImageVector,secondLabel:String,secondIcon:ImageVector,
 selectedSecond:Boolean?,tv:Boolean,onSelect:(Boolean)->Unit,
){
 Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
  for(second in listOf(false,true)){
   val isSelected=selectedSecond==second
   val label=if(second)secondLabel else firstLabel
   val icon=if(second)secondIcon else firstIcon
   val modifier=Modifier.weight(1f).fillMaxHeight()
   if(tv) TvSelection(label,isSelected,modifier,icon=icon){onSelect(second)}
   else OutlinedButton(
    onClick={onSelect(second)},
    modifier=modifier.semantics{selected=isSelected;role=Role.Tab},
    colors=ButtonDefaults.outlinedButtonColors(containerColor=if(isSelected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
    contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),
   ){
    Icon(icon,null,Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(label)
   }
  }
 }
}

/** Bounds are the server API contract; resource estimates are shown only when supplied by the server. */
@Composable internal fun SettingsNumber(value:String,onChange:(String)->Unit,label:String,unit:String,min:Long,max:Long,tv:Boolean,recommended:Long?=null,hint:String=""){
 val n=value.toLongOrNull();val invalid=n==null||n !in min..max
 fun formatted(number:Long):String=when{
  unit==appText(R.string.management_mib)&&number>=1048576&&number%1048576==0L->appText(R.string.management_tib, (number/1048576).toString())
  unit==appText(R.string.management_mib)&&number>=1024&&number%1024==0L->appText(R.string.management_gib, (number/1024).toString())
  else->"${java.text.NumberFormat.getIntegerInstance(AppLanguage.locale).format(number)} $unit".trim()
 }
 Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  NavigationTextField(value,onChange,label={Text(label)},suffix={Text(unit)},singleLine=true,isError=invalid,
   keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),shape=MaterialTheme.shapes.small,
   modifier=Modifier.fillMaxWidth().tvFieldNavigation().semantics{contentDescription=label},
   supportingText={if(invalid)Text(appText(R.string.management_enter_a_number_from_to, min.toString(), max.toString()))})
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
   recommended?.let{n->AdviceTile(appText(R.string.management_recommended),"$n $unit".trim(),tv,Modifier.weight(1f).fillMaxHeight()){onChange(n.toString())}}
   Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.small,modifier=Modifier.weight(1f).fillMaxHeight()){
    Column(Modifier.padding(12.dp)){Text(appText(R.string.management_setting_limit),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text("${formatted(min)} – ${formatted(max)}",style=MaterialTheme.typography.labelLarge)}
   }
  }
  if(hint.isNotBlank())Text(hint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
 }
}
