@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.mjwatch.designsystem

import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.endpoint
import dev.mjwatch.core.safeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Locale

internal fun jacredStage(stage: String) = when (stage) {
    "proxy" -> appText(R.string.management_checking_the_proxy_port_on_the)
    "download" -> appText(R.string.management_downloading_jacred_and_verifying_its_checksum)
    "configure" -> appText(R.string.management_preparing_the_service_and_directory)
    "start" -> appText(R.string.management_starting_jacred_and_checking_search)
    "ready" -> appText(R.string.management_jacred_is_responding_to_requests)
    else -> appText(R.string.management_waiting_for_a_response_from_the)
}

internal fun jacredError(code: String) = when (code) {
    "tracker_proxy_unreachable" -> appText(R.string.management_the_server_s_proxy_port_is)
    "archive_digest", "archive_size", "archive_layout" -> appText(R.string.management_the_jacred_archive_failed_verification)
    "unsupported_arch" -> appText(R.string.management_installation_requires_linux_on_x86_64)
    "existing_unit" -> appText(R.string.management_the_server_already_has_a_service)
    "libicu_unavailable" -> appText(R.string.management_the_icu_package_required_by_jacred)
    "startup_failed" -> appText(R.string.management_jacred_did_not_respond_after_starting)
    "URLError", "HTTPError", "TimeoutExpired" -> appText(R.string.management_the_server_couldn_t_download_or)
    "interrupted" -> appText(R.string.management_the_server_interrupted_installation_check_its)
    else -> appText(R.string.management_the_server_did_not_confirm_that)
}

private fun JSONObject.strings(key: String): List<String> = optJSONArray(key)?.let { array ->
    List(array.length()) { array.getString(it) }
}.orEmpty()

private val trackerProxyAddress = Regex("(?:http|socks5)://127\\.0\\.0\\.1:([1-9][0-9]{0,4})")
private const val dnsLabel = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
private val trackerHostname = Regex("$dnsLabel(?:\\.$dnsLabel)+")

@Composable
internal fun JacredEditor(snapshot: JSONObject, tv: Boolean, busy: Boolean, onDirty: (Boolean) -> Unit,
                          onRefresh: () -> Unit, onApply: (JSONObject) -> Unit) {
    val settings = snapshot.getJSONObject("settings")
    val initialSync = settings.getString("syncUrl")
    val initialTrackers = settings.strings("trackers").toSet()
    val initialCollect = settings.getBoolean("collect")
    val initialInterval = settings.getInt("interval").toString()
    val initialProxy = settings.optJSONObject("trackerProxy")
    val initialProxyUrl = initialProxy?.optString("url").orEmpty()
    val initialProxyHosts = initialProxy?.strings("hosts").orEmpty()
    val revision = settings.toString()
    var syncUrl by remember(revision) { mutableStateOf(initialSync) }
    var selected by remember(revision) { mutableStateOf(initialTrackers) }
    var collect by remember(revision) { mutableStateOf(initialCollect) }
    var interval by remember(revision) { mutableStateOf(initialInterval) }
    var proxyUrl by remember(revision) { mutableStateOf(initialProxyUrl) }
    var proxyHostText by remember(revision) { mutableStateOf(initialProxyHosts.joinToString(", ")) }
    val installed = snapshot.optBoolean("installed")
    val activateManualCollection = snapshot.has("manualIndex") && !snapshot.optBoolean("manualIndex")
    val running = snapshot.optBoolean("running")
    val operation = snapshot.optJSONObject("operation")
    val installing = operation?.optString("state") == "running"
    val proxyHosts = proxyHostText.lowercase(Locale.ROOT).split(',', '\n').map(String::trim).filter(String::isNotEmpty).distinct()
    val proxyAddress = proxyUrl.trim()
    val proxyChanged = proxyAddress != initialProxyUrl || proxyHosts != initialProxyHosts
    val proxyPort = trackerProxyAddress.matchEntire(proxyAddress)?.groupValues?.get(1)?.toIntOrNull()
    val proxyValid = (proxyAddress.isEmpty() && proxyHosts.isEmpty()) ||
        (proxyPort in 1..65535 && proxyHosts.size in 1..12 && proxyHosts.all { it.length <= 253 && trackerHostname.matches(it) })
    val changed = syncUrl.trim() != initialSync || selected != initialTrackers || collect != initialCollect ||
        interval != initialInterval || proxyChanged
    val refreshMinutes = interval.toIntOrNull()
    val syncValid = syncUrl.isBlank() || runCatching { endpoint(syncUrl).scheme == "https" }.getOrDefault(false)
    val configured = collect || syncUrl.isNotBlank()
    val valid = syncValid && proxyValid && refreshMinutes in 30..1440 && (!configured || selected.isNotEmpty())
    LaunchedEffect(changed) { onDirty(changed) }

    SettingsCard(appText(R.string.management_service_status), Icons.Outlined.Dns, tv) {
        Text(
            when {
                installing -> jacredStage(operation?.optString("stage").orEmpty())
                running -> appText(R.string.management_running, (snapshot.optString("version")).toString())
                installed -> appText(R.string.management_installed_service_stopped)
                else -> appText(R.string.management_ready_to_install)
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (operation?.optString("state") == "failed") {
            Text(jacredError(operation.optString("code")), color = MaterialTheme.colorScheme.error)
        }
        snapshot.optLong("catalogCount", -1).takeIf { it >= 0 }?.let { count ->
            Text(appText(R.string.management_releases_in_the_catalog, (NumberFormat.getIntegerInstance(AppLanguage.locale).format(count)).toString()),
                style = MaterialTheme.typography.bodyMedium)
        }
        val indexing = snapshot.optJSONObject("indexing")
        indexing?.optLong("updated")?.takeIf { it > 0 }?.let { seconds ->
            val updated = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
            Text(appText(R.string.management_collection_checked_on, (DateTimeFormatter.ofPattern("dd.MM HH:mm").format(updated)).toString()),
                style = MaterialTheme.typography.bodyMedium)
            val failures = indexing.strings("failed")
            if (failures.isNotEmpty()) Text(appText(R.string.management_request_errors, (failures.joinToString()).toString()), color = MaterialTheme.colorScheme.error)
        }
        if (running && indexing == null && initialCollect) {
            SettingsHint(appText(R.string.management_the_first_collection_is_scheduled_releases))
        }
        Action(appText(R.string.management_refresh_status), tv, secondary = true, enabled = !busy, icon = Icons.Outlined.Refresh, onClick = onRefresh)
    }

    SettingsCard(appText(R.string.management_build_the_catalog), Icons.Outlined.CloudDownload, tv) {
        SettingsToggle(appText(R.string.management_collect_from_trackers), collect, { collect = it }, description = appText(R.string.management_jacred_updates_the_server_catalog_on))
        ServerField(syncUrl, { syncUrl = it }, appText(R.string.management_https_address_of_the_sync_server))
        SettingsHint(appText(R.string.management_leave_this_blank_if_you_build))
        if (!syncValid) Text(appText(R.string.management_enter_an_https_address_without_a), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(30 to appText(R.string.management_30_min), 60 to appText(R.string.management_1_hr), 120 to appText(R.string.management_2_hr), 360 to appText(R.string.management_6_hr), 1440 to appText(R.string.management_once_a_day)).forEach { (minutes, title) ->
                Pill(title, refreshMinutes == minutes, tv) { interval = minutes.toString() }
            }
        }
        if (!configured) SettingsHint(appText(R.string.management_enable_collection_or_specify_a_sync))
    }

    SettingsDisclosure(appText(R.string.management_trackers), appText(R.string.management_selected, (selected.size).toString()), Icons.Outlined.Search, tv, initiallyOpen = !installed) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            snapshot.strings("trackers").forEach { tracker ->
                Pill(tracker, tracker in selected, tv) { selected = if (tracker in selected) selected - tracker else selected + tracker }
            }
        }
        if (selected.isEmpty() && configured) SettingsHint(appText(R.string.management_select_at_least_one_tracker))
    }
    if (initialProxy != null) SettingsDisclosure(
        appText(R.string.management_proxy_for_trackers), if (initialProxyUrl.isEmpty()) appText(R.string.management_off) else appText(R.string.management_routed_domains, (initialProxyHosts.size).toString()),
        Icons.Outlined.Dns, tv,
    ) {
        ServerField(proxyUrl, { proxyUrl = it.take(64) }, appText(R.string.management_local_proxy_address))
        ServerField(proxyHostText, { proxyHostText = it.take(3072) }, appText(R.string.management_comma_separated_tracker_domains))
        SettingsHint(appText(R.string.management_enter_the_exact_domains_and_the))
        if (!proxyValid) Text(appText(R.string.management_enter_an_http_or_socks5_address),
            color = MaterialTheme.colorScheme.error)
    }
    Action(
        if (!installed) appText(R.string.management_install_jacred) else if (!running && !changed) appText(R.string.management_start_jacred)
        else if (activateManualCollection && !changed) appText(R.string.management_apply_settings) else appText(R.string.management_save_settings),
        tv, Modifier.fillMaxWidth(), enabled = !busy && !installing && valid && (!running || changed || activateManualCollection),
        icon = if (installed) Icons.Outlined.Check else Icons.Outlined.CloudDownload, loading = busy,
    ) {
        val draft = JSONObject().put("syncUrl", syncUrl.trim()).put("trackers", JSONArray(selected.sorted()))
            .put("collect", collect).put("interval", refreshMinutes)
        if (proxyChanged) draft.put("trackerProxy", JSONObject().put("url", proxyAddress).put("hosts", JSONArray(proxyHosts)))
        onApply(draft)
    }
}

@Composable
internal fun JacredOverviewPanel(
    data: JSONObject?, tv: Boolean, busy: Boolean, catalog: JSONObject?, catalogLoading: Boolean,
    catalogError: String, onCatalogRefresh: () -> Unit, onSettings: () -> Unit,
    onRefresh: () -> Unit, onProbe: suspend (String) -> Int,
) {
    val installed = data?.optBoolean("installed") == true
    val searchReady = data?.optBoolean("searchReady") == true
    val collection = data?.opt("collect") as? Boolean
    val sync = data?.opt("syncConfigured") as? Boolean
    SettingsCard(appText(R.string.management_service_status), Icons.Outlined.Dns, tv) {
        Text(
            when {
                data == null -> if (busy) appText(R.string.management_connecting) else appText(R.string.management_service_information_unavailable)
                !installed -> appText(R.string.management_jacred_is_not_installed_yet)
                searchReady -> appText(R.string.management_search_is_responding)
                else -> appText(R.string.management_search_is_unavailable)
            },
            style = MaterialTheme.typography.titleLarge,
            color = when {
                searchReady -> MaterialTheme.colorScheme.primary
                installed -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        if (installed) {
            if (collection == true) Text(appText(R.string.management_scheduled_collection_every_min, (data?.optInt("interval")).toString()))
            if (sync == true) Text(appText(R.string.management_sync_is_configured))
            if (collection == false && sync == false) SettingsHint(appText(R.string.management_enable_collection_or_configure_sync))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (data != null && (!installed || collection == false && sync == false)) {
                Action(if (installed) appText(R.string.management_set_up_collection) else appText(R.string.management_install_jacred), tv, onClick = onSettings)
            }
            Action(appText(R.string.management_refresh_status_2), tv, secondary = true, enabled = !busy, loading = busy,
                icon = Icons.Outlined.Refresh, onClick = onRefresh)
        }
    }
    if (!installed) return
    JacredCatalogPanel(catalog, catalogLoading, catalogError, tv, onCatalogRefresh)
    SettingsDisclosure(appText(R.string.management_test_search), appText(R.string.management_count_results_for_a_title), Icons.Outlined.Search, tv) {
        var query by rememberSaveable { mutableStateOf("") }
        var submitted by rememberSaveable { mutableStateOf("") }
        var found by rememberSaveable { mutableStateOf<Int?>(null) }
        var error by remember { mutableStateOf("") }
        var checking by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        ServerField(query, { query = it.take(120) }, appText(R.string.management_movie_or_tv_show_title))
        Action(appText(R.string.management_test_query), tv, secondary = true, enabled = !checking && query.isNotBlank(), loading = checking) {
            submitted = query.trim()
            found = null
            error = ""
            checking = true
            scope.launch {
                try {
                    found = onProbe(submitted)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = safeError(failure)
                } finally {
                    checking = false
                }
            }
        }
        if (query.trim() == submitted) {
            found?.let { Text(appText(R.string.management_found, (NumberFormat.getIntegerInstance(AppLanguage.locale).format(it)).toString()), style = MaterialTheme.typography.titleMedium) }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun JacredCollectionPanel(
    data: JSONObject, tv: Boolean, busy: Boolean, onCollect: () -> Unit, onSettings: () -> Unit,
) {
    val searchReady = data.optBoolean("searchReady")
    val index = data.optJSONObject("index")
    val state = index?.optString("state")
    val queued = data.optBoolean("collectQueued")
    val active = state == "running"
    val manual = data.optBoolean("manualCollect")
    val collection = data.opt("collect") as? Boolean
    val results = index?.optJSONArray("results")
    val rows = (0 until (results?.length() ?: 0)).mapNotNull { results?.optJSONObject(it) }
    val unfinished = setOf("pending", "running")
    val failed = setOf("http_error", "parser_error", "timeout", "connection_error")
    val completed = rows.count { it.optString("state") !in unfinished }
    SettingsCard(appText(R.string.management_mjwatch_release_collection), Icons.Outlined.Schedule, tv) {
        Text(
            when {
                active -> appText(R.string.management_collecting_of, completed.toString(), (rows.size).toString())
                queued -> appText(R.string.management_run_queued)
                state == "complete" -> appText(R.string.management_last_collection_complete)
                state == "interrupted" -> appText(R.string.management_collection_interrupted)
                else -> appText(R.string.management_waiting_for_the_first_collection)
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (active && rows.isNotEmpty()) {
            val progress by animateFloatAsState(completed.toFloat() / rows.size, label = "JacRed collection")
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        if (collection == true) Text(appText(R.string.management_scheduled_collection_every_min, (data.optInt("interval")).toString()))
        if (collection == false) Text(appText(R.string.management_scheduled_collection_is_off))
        if (manual && collection == true) {
            Action(appText(R.string.management_start_collection), tv, enabled = !busy && !active && !queued && searchReady,
                icon = Icons.Outlined.PlayArrow, onClick = onCollect)
        } else {
            Action(appText(R.string.management_set_up_collection), tv, secondary = true, onClick = onSettings)
        }
        if (queued && !active) LinearProgressIndicator(Modifier.fillMaxWidth())
        index?.optLong("updatedAt")?.takeIf { it > 0 }?.let { Text(appText(R.string.management_last_event, (jacredTime(it)).toString())) }
        rows.forEach { row ->
            val rowState = row.optString("state")
            val status = when (rowState) {
                "pending" -> if (state == "interrupted") appText(R.string.management_not_started) else appText(R.string.management_queued)
                "running" -> if (state == "interrupted") appText(R.string.management_interrupted) else appText(R.string.management_request_in_progress)
                "responded" -> appText(R.string.management_parser_responded)
                "busy" -> appText(R.string.management_parser_is_busy)
                "disabled" -> appText(R.string.management_parser_is_disabled)
                "http_error" -> "HTTP ${row.optInt("httpCode")}"
                "parser_error" -> appText(R.string.management_parser_reported_an_error)
                "timeout" -> appText(R.string.management_timed_out)
                "connection_error" -> appText(R.string.management_connection_error)
                else -> appText(R.string.management_status_unknown)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(row.optString("tracker"), Modifier.weight(1f))
                Text(status, color = when {
                    rowState in failed -> MaterialTheme.colorScheme.error
                    rowState == "running" && active -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                })
            }
        }
    }

    val history = index?.optJSONArray("history")
    if (history != null && history.length() > 0) SettingsDisclosure(
        appText(R.string.management_run_history), appText(R.string.management_runs, (history.length()).toString()), Icons.Outlined.Schedule, tv,
    ) {
        for (position in 0 until history.length()) {
            val run = history.optJSONObject(position) ?: continue
            val trigger = if (run.optString("trigger") == "manual") appText(R.string.management_manual) else appText(R.string.management_scheduled)
            val interrupted = run.optString("state") == "interrupted"
            val result = if (interrupted) appText(R.string.management_interrupted_2) else appText(R.string.management_trackers_errors, (run.optInt("total")).toString(), (run.optInt("failed")).toString())
            Column {
                Text("$trigger · ${jacredTime(run.optLong("startedAt"))}", style = MaterialTheme.typography.titleSmall)
                Text(result, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

}

@Composable
private fun JacredCatalogPanel(data: JSONObject?, loading: Boolean, error: String, tv: Boolean, onRefresh: () -> Unit) {
    val number = NumberFormat.getIntegerInstance(AppLanguage.locale)
    val count = data?.optLong("catalogCount", -1) ?: -1
    val trackers = data?.optJSONArray("trackers")
    val updated = data?.optLong("statsUpdatedAt", 0) ?: 0
    SettingsCard(appText(R.string.management_catalog_statistics), Icons.Outlined.BarChart, tv) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JacredMetric(Modifier.weight(1f), appText(R.string.management_releases), if (count >= 0) number.format(count) else "—")
            JacredMetric(Modifier.weight(1f), appText(R.string.management_trackers), trackers?.length()?.let(number::format) ?: "—")
        }
        Text(
            when {
                error.isNotBlank() -> error
                updated > 0 -> appText(R.string.management_statistics_as_of, (jacredTime(updated)).toString())
                count >= 0 -> appText(R.string.management_catalog_data_received)
                loading -> appText(R.string.management_loading_statistics)
                else -> appText(R.string.management_the_first_summary_is_not_ready)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (count == 0L) SettingsHint(appText(R.string.management_the_catalog_is_empty_start_a))
        Action(appText(R.string.management_refresh_statistics), tv, secondary = true, enabled = !loading, loading = loading,
            icon = Icons.Outlined.Refresh, onClick = onRefresh)
    }
    if (trackers == null || trackers.length() == 0) return
    SettingsDisclosure(appText(R.string.management_catalog_by_tracker), appText(R.string.management_sources, (trackers.length()).toString()), Icons.Outlined.Search, tv) {
        val rows = (0 until trackers.length()).mapNotNull { trackers.optJSONObject(it) }
        for (row in rows.sortedByDescending { it.optLong("alltorrents") }) {
            val entries = row.optLong("alltorrents")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.optString("trackerName"))
                    Text(number.format(entries), style = MaterialTheme.typography.titleSmall)
                }
                if (count > 0) {
                    val fraction = (entries.toDouble() / count).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
    }
}

@Composable
private fun JacredMetric(modifier: Modifier, label: String, value: String) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge)
        }
    }
}

internal fun jacredTime(seconds: Long): String = if (seconds > 0) {
    val time = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
    DateTimeFormatter.ofPattern("dd.MM HH:mm:ss").format(time)
} else appText(R.string.management_time_unknown)
