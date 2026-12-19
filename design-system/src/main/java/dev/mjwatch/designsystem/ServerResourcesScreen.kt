package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mjwatch.core.Config
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.core.ManagedApi
import dev.mjwatch.core.SecretStore
import dev.mjwatch.core.safeError
import dev.mjwatch.core.scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
internal fun ServerResourcesScreen(config: Config, secrets: SecretStore, tv: Boolean) {
    var data by remember(config.scope, config.managedUrl) { mutableStateOf<JSONObject?>(null) }
    var history by remember(config.scope, config.managedUrl) { mutableStateOf(emptyList<Float>()) }
    var error by remember(config.scope, config.managedUrl) { mutableStateOf("") }
    var loading by remember(config.scope, config.managedUrl) { mutableStateOf(false) }
    var refresh by remember(config.scope, config.managedUrl) { mutableIntStateOf(0) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val visible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(config.scope, config.managedUrl, refresh, visible) {
        if (!visible) return@LaunchedEffect
        val api by lazy { ManagedApi(config, secrets) }
        while (true) {
            loading = true
            try {
                val sample = withContext(Dispatchers.IO) {
                    api.authorized("admin/resources")
                }
                data = sample
                sample.optJSONObject("cpu").percentage()?.let { history = (history + it).takeLast(18) }
                error = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val status = (failure as? HttpFailure)?.status
                if (status in setOf(401, 403)) {
                    data = null
                    history = emptyList()
                }
                error = when (status) {
                    404 -> appText(R.string.management_update_the_mjwatch_server_to_0)
                    403 -> appText(R.string.management_server_resources_are_available_to_administrators)
                    else -> safeError(failure)
                }
                if (status in setOf(401, 403, 404)) break
            } finally {
                loading = false
            }
            delay(5_000)
        }
    }
    ServerResourcesPanel(data, history, error, loading, tv) { refresh++ }
    key(config.scope, config.managedUrl) { ClientDiagnosticsHistory(config, secrets, tv) }
}

@Composable
private fun ClientDiagnosticsHistory(config: Config, secrets: SecretStore, tv: Boolean) {
    SettingsDisclosure(appText(R.string.management_device_diagnostics), appText(R.string.management_phone_tablet_and_tv_events), Icons.Outlined.Info, tv) {
        val scope = rememberCoroutineScope()
        var events by remember { mutableStateOf<JSONArray?>(null) }
        var before by remember { mutableLongStateOf(0) }
        var loading by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        fun load(cursor: Long) {
            loading = true
            error = ""
            scope.launch {
                try {
                    val data = withContext(Dispatchers.IO) {
                        val query = if (cursor > 0) "?before=$cursor" else ""
                        ManagedApi(config, secrets).authorized("admin/diagnostics$query")
                    }
                    events = data.getJSONArray("events")
                    before = data.optLong("nextBefore")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    when ((failure as? HttpFailure)?.status) {
                        401, 403 -> { events = null; before = 0 }
                    }
                    error = if ((failure as? HttpFailure)?.status == 404) appText(R.string.management_update_the_server_to_view_the) else safeError(failure)
                } finally {
                    loading = false
                }
            }
        }
        Action(appText(R.string.management_recent_events), tv, secondary = true, enabled = !loading, loading = loading) { load(0) }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val page = events
        if (page != null && page.length() == 0) SettingsHint(appText(R.string.management_no_server_events_yet))
        val format = remember { DateTimeFormatter.ofPattern("dd.MM HH:mm:ss").withZone(ZoneId.systemDefault()) }
        if (page != null) for (index in 0 until page.length()) {
            val row = page.getJSONObject(index)
            val device = when (row.optString("deviceType")) { "tv" -> appText(R.string.management_tv); "tablet" -> appText(R.string.management_tablet); else -> appText(R.string.management_phone) }
            val time = format.format(Instant.ofEpochSecond(row.optLong("at")))
            Text("$time · $device · ${row.optString("event")}", style = MaterialTheme.typography.titleSmall)
            val fields = row.optJSONObject("fields")
            val details = fields?.let { values -> values.keys().asSequence().joinToString("  ") { "$it=${values.optString(it)}" } }.orEmpty()
            Text("${row.optString("deviceId").take(8)} · MJWatch ${row.optString("appVersion")} · Android API ${row.optInt("sdk")}",
                style = MaterialTheme.typography.bodySmall)
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
        }
        if (before > 0) Action(appText(R.string.management_earlier_events), tv, secondary = true, enabled = !loading) { load(before) }
    }
}

@Composable
internal fun ServerResourcesPanel(
    data: JSONObject?, history: List<Float>, error: String, loading: Boolean, tv: Boolean, onRefresh: () -> Unit,
) {
    val initialLoading = data == null && error.isBlank()
    SettingsCard(appText(R.string.management_server_status), Icons.Outlined.Dns, tv) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        error.isNotBlank() -> appText(R.string.management_could_not_refresh)
                        data != null -> appText(R.string.management_server_is_responding)
                        else -> appText(R.string.management_connecting_to_the_server)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        error.isNotBlank() -> MaterialTheme.colorScheme.error
                        data != null -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                val updated = data?.optLong("checkedAt")?.takeIf { it > 0 }?.let { seconds ->
                    val time = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
                    DateTimeFormatter.ofPattern("HH:mm:ss").format(time)
                }
                Text(updated?.let { appText(R.string.management_last_updated, it.toString()) } ?: appText(R.string.management_waiting_for_the_first_measurement),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (loading && !initialLoading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefresh, enabled = !loading, modifier = Modifier.tvFocusRing(tv)) {
                        Icon(Icons.Outlined.Refresh, appText(R.string.management_refresh_resources))
                    }
                }
            }
        }
        if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }

    val cpu = data?.optJSONObject("cpu")
    val cpuPercent = cpu.percentage()
    val cores = cpu?.optInt("cores")?.takeIf { it > 0 }
    val memory = data?.optJSONObject("memory")
    val ramTotal = memory?.optLong("totalBytes")?.takeIf { it > 0 }
    val ramAvailable = memory?.optLong("availableBytes", -1)?.takeIf { ramTotal != null && it in 0..ramTotal }
    val ramUsed = if (ramTotal != null && ramAvailable != null) ramTotal - ramAvailable else null
    val cpuCard: @Composable (Modifier) -> Unit = { modifier ->
        ResourceCard(modifier, appText(R.string.management_cpu), Icons.Outlined.Speed, cpuPercent, cpuPercent?.asPercent() ?: "—",
            cores?.let { appText(R.string.management_logical_cores, it.toString()) } ?: appText(R.string.management_cpu_data_is_not_available_yet),
            loading = initialLoading) {
            if (history.isNotEmpty()) CpuTrend(history)
        }
    }
    val ramCard: @Composable (Modifier) -> Unit = { modifier ->
        val value = if (ramUsed != null) "${sizeLabel(ramUsed)} / ${sizeLabel(ramTotal)}" else "—"
        ResourceCard(modifier, appText(R.string.management_memory), Icons.Outlined.Memory, usedPercent(ramUsed, ramTotal), value,
            ramAvailable?.let { appText(R.string.management_available, (sizeLabel(it)).toString()) } ?: appText(R.string.management_memory_data_is_not_available_yet),
            loading = initialLoading)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 570.dp) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                cpuCard(Modifier.weight(1f).fillMaxHeight())
                ramCard(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cpuCard(Modifier.fillMaxWidth())
                ramCard(Modifier.fillMaxWidth())
            }
        }
    }

    val disks = data?.optJSONArray("disks")
    if (disks == null || disks.length() == 0) {
        ResourceCard(Modifier.fillMaxWidth(), appText(R.string.management_disk), Icons.Outlined.Storage, null, "—",
            appText(R.string.management_disk_data_is_not_available_yet), loading = initialLoading)
    } else {
        for (position in 0 until disks.length()) {
            val disk = disks.optJSONObject(position) ?: continue
            val total = disk.optLong("totalBytes")
            val used = disk.optLong("usedBytes")
            val available = disk.optLong("availableBytes")
            ResourceCard(
                Modifier.fillMaxWidth(),
                if (disk.optString("id") == "data") appText(R.string.management_mjwatch_data_disk) else appText(R.string.management_system_disk),
                Icons.Outlined.Storage, usedPercent(used, total),
                "${sizeLabel(used)} / ${sizeLabel(total)}", appText(R.string.management_available, (sizeLabel(available)).toString()),
            )
        }
    }
}

@Composable
private fun ResourceCard(
    modifier: Modifier, title: String, icon: ImageVector, percent: Float?, value: String, caption: String,
    loading: Boolean = false, valueDetail: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (percent != null && percent >= 90f) colors.error else colors.primary
    val fill by animateFloatAsState((percent ?: 0f) / 100f, label = title)
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(36.dp).clip(MaterialTheme.shapes.medium).background(accent.copy(alpha = .11f)),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(20.dp), tint = accent)
                }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                percent?.asPercent()?.takeIf { it != value }?.let {
                    Text(it, style = MaterialTheme.typography.labelLarge, color = accent)
                }
            }
            LoadingLayout(loading, gap = 10.dp) {
                if (loading) {
                    ContentSkeleton(appText(R.string.management_loading_statistics), gap = 10.dp) {
                        SkeletonBlock(Modifier.fillMaxWidth(.45f).height(28.dp))
                        SkeletonBlock(Modifier.fillMaxWidth().height(4.dp))
                        SkeletonBlock(Modifier.fillMaxWidth(.68f).height(16.dp))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        valueDetail()
                    }
                    LinearProgressIndicator(progress = { fill }, modifier = Modifier.fillMaxWidth(), color = accent)
                    Text(caption, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CpuTrend(values: List<Float>) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier.size(width = 96.dp, height = 22.dp)
            .semantics { contentDescription = appText(R.string.management_cpu_usage_chart) }
    ) {
        val inset = 2.dp.toPx()
        val width = size.width - 2 * inset
        val height = size.height - 2 * inset
        val line = Path()
        var latest = Offset.Zero
        values.forEachIndexed { index, value ->
            val progress = if (values.size == 1) 1f else index.toFloat() / values.lastIndex
            latest = Offset(inset + width * progress, inset + height * (1f - value / 100f))
            if (index == 0) line.moveTo(latest.x, latest.y) else line.lineTo(latest.x, latest.y)
        }
        drawPath(line, color = accent, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(accent, radius = inset, center = latest)
    }
}

private fun JSONObject?.percentage(): Float? =
    this?.optDouble("percent")?.toFloat()?.takeIf { it in 0f..100f }

private fun usedPercent(used: Long?, total: Long?): Float? =
    if (used != null && total != null && total > 0) (used.toDouble() * 100 / total).toFloat().coerceIn(0f, 100f) else null

private fun Float.asPercent() = "${roundToInt()}%"
