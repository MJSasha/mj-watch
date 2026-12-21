package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.annotation.ExperimentalCoilApi
import dev.mjwatch.core.OfflineDownloads
import dev.mjwatch.playback.ArtworkCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private data class StorageUsage(
    val app: Long?,
    val data: Long?,
    val androidCache: Long?,
    val offline: Long,
    val images: Long,
    val updates: Long,
) {
    val clearableCache get() = images + updates
    val otherCache get() = androidCache?.let { (it - clearableCache).coerceAtLeast(0) }
    val cache get() = clearableCache + (otherCache ?: 0)
    val otherData get() = data?.let { (it - (androidCache ?: 0) - offline).coerceAtLeast(0) }
    val total get() = if (app != null && data != null) app + data else null
}

private fun storageStats(context: Context) = try {
    context.getSystemService(StorageStatsManager::class.java)?.queryStatsForUid(
        context.applicationInfo.storageUuid, Process.myUid()
    )
} catch (_: IOException) {
    null
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: SecurityException) {
    null
}

@Composable
@OptIn(ExperimentalCoilApi::class, ExperimentalLayoutApi::class)
internal fun StorageSettings(model: WatchModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current.applicationContext
    val imageLoader = LocalImages.current
    val artwork = remember(context) { ArtworkCache.get(context) }
    val scope = rememberCoroutineScope()
    var limit by remember { mutableIntStateOf(artwork.limitMb) }
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    var chartCapacity by remember { mutableLongStateOf(1) }
    var working by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun format(bytes: Long?) = bytes?.let { Formatter.formatShortFileSize(context, it) } ?: appText(R.string.management_no_data)

    suspend fun refresh(): StorageUsage {
        val measured = withContext(Dispatchers.IO) {
            val stats = storageStats(context)
            StorageUsage(
                app = stats?.appBytes,
                data = stats?.dataBytes,
                androidCache = stats?.cacheBytes,
                offline = OfflineDownloads.get(context).storedBytes(),
                images = artwork.size,
                updates = model.updates.cachedDownloadBytes(),
            )
        }
        chartCapacity = maxOf(chartCapacity, measured.cache)
        usage = measured
        return measured
    }

    LaunchedEffect(context) { refresh() }

    fun editCache(action: suspend () -> String?) {
        val before = usage?.clearableCache ?: 0
        working = true
        scope.launch {
            val message = try {
                val result = action()
                val freed = (before - refresh().clearableCache).coerceAtLeast(0)
                result ?: if (freed > 0) appText(R.string.management_freed, format(freed)) else appText(R.string.management_cache_cleared)
            } catch (_: IOException) {
                refresh()
                appText(R.string.management_could_not_clear_all_cached_files)
            } finally {
                limit = artwork.limitMb
                working = false
            }
            snackbar.showSnackbar(message)
        }
    }

    val current = usage
    fun displayedSize(bytes: Long?) = if (current == null) "—" else format(bytes)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingsCard(appText(R.string.management_device_cache), Icons.Outlined.Storage, false) {
            val colors = MaterialTheme.colorScheme
            val loadingDescription = appText(R.string.management_calculating_storage_usage)
            Text(
                displayedSize(current?.cache),
                modifier = if (current == null) Modifier.semantics { contentDescription = loadingDescription } else Modifier,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
            CacheBar(current, chartCapacity)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StorageRow(appText(R.string.management_artwork), displayedSize(current?.images), colors.primary)
                StorageRow(appText(R.string.management_update_files), displayedSize(current?.updates), colors.tertiary)
                StorageRow(appText(R.string.management_other_android_cache), displayedSize(current?.otherCache), colors.outline)
            }
            Action(
                appText(R.string.management_clear_cache_2), false, Modifier.fillMaxWidth(),
                enabled = (current?.clearableCache ?: 0) > 0 && !working,
                loading = working,
            ) { confirmClear = true }
            StorageNote(appText(R.string.management_you_can_clear_cached_artwork_and))
        }
        SettingsCard(appText(R.string.management_artwork_cache_limit), Icons.Outlined.Storage, false) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArtworkCache.limitsMb.forEach { value ->
                    FilterChip(
                        selected = limit == value,
                        enabled = !working && current != null,
                        onClick = {
                            if (value != limit) editCache {
                                withContext(Dispatchers.IO) { artwork.setLimitMb(value) }
                                imageLoader.memoryCache?.clear()
                                appText(R.string.management_limit_set_to_mb, value.toString())
                            }
                        },
                        label = { Text(appText(R.string.management_mb, value.toString())) },
                    )
                }
            }
            StorageNote(appText(R.string.management_when_the_limit_is_reached_the))
        }
        SettingsCard(appText(R.string.management_app_size_and_data), Icons.Outlined.Download, false) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StorageRow(appText(R.string.management_app), displayedSize(current?.app))
                StorageRow(appText(R.string.management_other_data), displayedSize(current?.otherData))
                StorageRow(appText(R.string.management_total_on_this_device), displayedSize(current?.total))
            }
            SettingsActionRow(Icons.Outlined.Download, appText(R.string.management_offline_downloads), displayedSize(current?.offline), false) {
                model.openDownloads()
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(appText(R.string.management_clear_cache_2)) },
        text = { Text(appText(R.string.management_you_can_clear_cached_artwork_and)) },
        dismissButton = {
            TextButton(onClick = { confirmClear = false }) { Text(appText(R.string.management_cancel)) }
        },
        confirmButton = {
            Button(onClick = {
                confirmClear = false
                editCache {
                    if (!model.updates.clearCachedDownloads()) {
                        appText(R.string.management_an_update_check_or_download_is)
                    } else {
                        withContext(Dispatchers.IO) { artwork.clear() }
                        imageLoader.memoryCache?.clear()
                        null
                    }
                }
            }) { Text(appText(R.string.management_clear_cache_2)) }
        },
    )
}

@Composable
private fun CacheBar(usage: StorageUsage?, capacity: Long) {
    val colors = MaterialTheme.colorScheme
    val images = (usage?.images ?: 0).toFloat() / capacity
    val updateEnd = (usage?.clearableCache ?: 0).toFloat() / capacity
    val total = (usage?.cache ?: 0).toFloat() / capacity
    Canvas(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
        drawRect(colors.outline, size = Size(size.width * total, size.height))
        drawRect(colors.tertiary, size = Size(size.width * updateEnd, size.height))
        drawRect(colors.primary, topLeft = Offset.Zero, size = Size(size.width * images, size.height))
    }
}

@Composable
private fun StorageRow(label: String, size: String, color: Color? = null) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
        Text(size, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StorageNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
