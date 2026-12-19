package dev.mjwatch.designsystem

import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** One compact telemetry strip; management actions stay in the settings list below. */
@Composable fun ServerStatusOverview(url:String,role:String?,data:JSONObject?,loading:Boolean,failed:Boolean,checkedAt:Long,tv:Boolean,onRefresh:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val initialLoading = loading && data == null && !failed
    val status=when {failed->appText(R.string.management_no_connection);data!=null->appText(R.string.management_server_is_reachable);loading->appText(R.string.management_connecting);else->appText(R.string.management_no_data)}
    val statusColor=when {failed->colors.error;data!=null->colors.primary;else->colors.onSurfaceVariant}
    Surface(shape=MaterialTheme.shapes.large,color=colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(statusColor.copy(alpha=.07f),colors.surfaceContainer))).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(36.dp).background(statusColor.copy(alpha=.12f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                    Icon(if(failed)Icons.Outlined.CloudOff else Icons.Outlined.Dns,null,Modifier.size(20.dp),tint=statusColor)
                }
                Text(status,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,color=statusColor,modifier=Modifier.weight(1f).semantics {liveRegion=LiveRegionMode.Polite})
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (loading && !initialLoading) {
                        CircularProgressIndicator(Modifier.size(16.dp).semantics {
                            contentDescription = appText(R.string.management_refreshing_status)
                        }, strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = onRefresh, enabled = !loading, modifier = Modifier.tvFocusRing(tv)) {
                            Icon(Icons.Outlined.Refresh, appText(R.string.management_refresh_status_2), Modifier.size(20.dp))
                        }
                    }
                }
            }
            Text(url,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            HorizontalDivider(color=colors.outlineVariant)
            val metrics: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    StatusMetric(Icons.Outlined.Dns,"TorrServer",data?.let {if(it.optBoolean("torrserverHealthy"))appText(R.string.management_running_2) else appText(R.string.management_unavailable)} ?: "—",data?.optBoolean("torrserverHealthy"),Modifier.weight(1f), loading = initialLoading)
                    StatusMetric(Icons.Outlined.Storage,appText(R.string.management_database),data?.let {if(it.optBoolean("databaseHealthy"))appText(R.string.management_healthy) else appText(R.string.management_error)} ?: "—",data?.optBoolean("databaseHealthy"),Modifier.weight(1f), loading = initialLoading)
                    StatusMetric(Icons.Outlined.GraphicEq,appText(R.string.management_streams),data?.optInt("activeStreams")?.toString() ?: "—",null,Modifier.weight(1f),highlightValue=true, loading = initialLoading)
                }
            }
            LoadingLayout(initialLoading, gap = 12.dp) {
                if (initialLoading) ContentSkeleton(appText(R.string.management_loading_statistics)) { metrics() }
                else metrics()
                val details=listOfNotNull(
                    when(role){"admin"->appText(R.string.management_administrator);"member"->appText(R.string.management_member);else->null},
                    data?.optString("version")?.takeIf {it.isNotBlank()}?.let {"v$it"},
                    if(failed&&data!=null)appText(R.string.management_latest_data) else checkedAt.takeIf {it>0&&data!=null}?.let {appText(R.string.management_updated, (java.text.SimpleDateFormat("HH:mm:ss",AppLanguage.locale).format(java.util.Date(it))).toString())})
                if(details.isNotEmpty()) Text(details.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun StatusMetric(icon:ImageVector,title:String,value:String,healthy:Boolean?,modifier:Modifier,highlightValue:Boolean=false,loading:Boolean=false) {
    val colors=MaterialTheme.colorScheme
    val accent=when {healthy==false->colors.error;healthy==true->colors.primary;highlightValue&&value!="—"->colors.tertiary;else->colors.onSurfaceVariant}
    Column(modifier.background(accent.copy(alpha=.06f),RoundedCornerShape(12.dp)).padding(horizontal=10.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Icon(icon,null,Modifier.size(20.dp),tint=accent)
        Text(title,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
        if (loading) SkeletonBlock(Modifier.fillMaxWidth(.72f).height(20.dp))
        else Text(value,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,color=accent)
    }
}
