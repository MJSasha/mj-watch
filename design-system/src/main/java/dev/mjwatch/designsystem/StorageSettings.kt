package dev.mjwatch.designsystem

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
internal fun StorageSettings(model: WatchModel) {
    val context = LocalContext.current.applicationContext
    val imageLoader = LocalImages.current
    val artwork = remember(context) { ArtworkCache.get(context) }
    val scope = rememberCoroutineScope()
    var limit by remember { mutableIntStateOf(artwork.limitMb) }
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    var chartCapacity by remember { mutableLongStateOf(1) }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun format(bytes: Long?) = bytes?.let { Formatter.formatShortFileSize(context, it) } ?: "Нет данных"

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
        message = ""
        scope.launch {
            try {
                val result = action()
                val freed = (before - refresh().clearableCache).coerceAtLeast(0)
                message = result ?: if (freed > 0) "Освобождено ${format(freed)}" else "Кеш очищен"
            } catch (_: IOException) {
                message = "Не удалось полностью очистить кеш"
                refresh()
            } finally {
                limit = artwork.limitMb
                working = false
            }
        }
    }

    val current = usage
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingsCard("Кеш на устройстве", Icons.Outlined.Storage, false) {
            if (current == null) {
                Text("Считаем объём хранилища…", style = MaterialTheme.typography.bodyMedium)
            } else {
                val colors = MaterialTheme.colorScheme
                val cacheBytes by animateFloatAsState(current.cache.toFloat(), tween(650), label = "Cache size")
                Text(format(cacheBytes.toLong()), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                CacheBar(current, chartCapacity)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StorageRow("Обложки", format(current.images), colors.primary)
                    StorageRow("Файлы обновлений", format(current.updates), colors.tertiary)
                    StorageRow("Прочий кеш Android", format(current.otherCache), colors.outline)
                }
                Action(
                    "Очистить кеш", false, Modifier.fillMaxWidth(),
                    enabled = current.clearableCache > 0 && !working,
                    loading = working,
                ) {
                    editCache {
                        if (!model.updates.clearCachedDownloads()) {
                            "Идёт проверка или загрузка обновления. Повторите позже."
                        } else {
                            withContext(Dispatchers.IO) { artwork.clear() }
                            imageLoader.memoryCache?.clear()
                            null
                        }
                    }
                }
                StorageNote("Можно очистить обложки и файлы обновлений.")
                OperationMessage(message)
            }
        }
        SettingsCard("Лимит кеша обложек", Icons.Outlined.Storage, false) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArtworkCache.limitsMb.forEach { value ->
                    FilterChip(
                        selected = limit == value,
                        enabled = !working && current != null,
                        onClick = {
                            if (value != limit) editCache {
                                withContext(Dispatchers.IO) { artwork.setLimitMb(value) }
                                imageLoader.memoryCache?.clear()
                                "Установлен лимит $value МБ"
                            }
                        },
                        label = { Text("$value МБ") },
                    )
                }
            }
            StorageNote("При достижении лимита приложение удаляет обложки, которые дольше всего не открывали. При смене лимита кеш обложек очищается.")
        }
        if (current != null) SettingsCard("Размер приложения и данные", Icons.Outlined.Download, false) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StorageRow("Приложение", format(current.app))
                StorageRow("Прочие данные", format(current.otherData))
                StorageRow("Всего на устройстве", format(current.total))
            }
            SettingsActionRow(Icons.Outlined.Download, "Офлайн-загрузки", format(current.offline), false) {
                model.openDownloads()
            }
        }
    }
}

@Composable
private fun CacheBar(usage: StorageUsage, capacity: Long) {
    val colors = MaterialTheme.colorScheme
    val images by animateFloatAsState(usage.images.toFloat() / capacity, tween(650), label = "Cover cache")
    val updateEnd by animateFloatAsState(usage.clearableCache.toFloat() / capacity, tween(650), label = "Update cache")
    val total by animateFloatAsState(usage.cache.toFloat() / capacity, tween(650), label = "Total cache")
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
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(size, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StorageNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
