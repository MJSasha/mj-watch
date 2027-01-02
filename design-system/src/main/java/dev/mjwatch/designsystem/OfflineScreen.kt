package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.imageLoader
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val OfflineDownload.ready get() = state == OfflineState.READY
private val OfflineDownload.pending get() = state in setOf(OfflineState.QUEUED, OfflineState.DOWNLOADING, OfflineState.PAUSED)
private fun OfflineDownload.byteProgress() = if (totalBytes > 0)
    appText(R.string.dl_of, downloadSize(bytesDownloaded), downloadSize(totalBytes)) else downloadSize(bytesDownloaded)
private val OfflineDownload.groupKey get() = if (season != null || metadataId?.startsWith("tmdb:tv:") == true)
    "${metadataId ?: releaseId}:season:$season" else id

@Composable
internal fun OfflineScreen(
    config: Config, offline: Boolean = false, onBack: (() -> Unit)? = null,
    onChoose: ((OfflineDownload) -> Unit)? = null, onOpenMovie: (OfflineDownload) -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { OfflineDownloads.get(context) }
    val downloads by remember(store, config, offline) { store.observe(config, readyOnly = offline) }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val player = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    var error by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<List<OfflineDownload>>(emptyList()) }
    var cancelling by remember { mutableStateOf<List<OfflineDownload>>(emptyList()) }
    var cancelled by remember { mutableStateOf<OfflineDownload?>(null) }
    var notice by remember { mutableStateOf("") }
    var selection by rememberSaveable(config.profileKey) { mutableStateOf<List<String>?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val items = downloads.orEmpty()
    val groups = items.groupBy { it.groupKey }.mapValues { (_, group) -> group.sortedBy { it.episode } }
    val selecting = selection != null
    val selected = items.filter { it.ready && it.id in selection.orEmpty() }.sortedBy { it.episode }
    val ready = items.count { it.ready }
    val colors = MaterialTheme.colorScheme

    fun run(action: suspend () -> Unit) {
        error = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = safeError(e) }
        }
    }

    BackHandler(selecting) { if (!deleting) selection = null }
    LaunchedEffect(notice) { if (notice.isNotEmpty()) { delay(4500); notice = "" } }
    if (removing.isNotEmpty()) {
        val snapshot = removing
        RemoveDownloads(snapshot, items, selecting, onDismiss = { removing = emptyList() }) {
            removing = emptyList()
            deleting = true
            run {
                try {
                    snapshot.forEach { store.remove(config, it.id) }
                    selection = null
                    cancelled = null
                } finally { deleting = false }
            }
        }
    }
    if (cancelling.isNotEmpty()) {
        val remaining = items.filter { row -> row.pending && cancelling.any { it.id == row.id } }
        if (remaining.isEmpty()) LaunchedEffect(Unit) { cancelling = emptyList() }
        else DownloadSheet(appText(R.string.dl_cancel_title), { cancelling = emptyList() }, actions = {
            DownloadButton(appText(R.string.dl_cancel_group), Modifier.fillMaxWidth().testTag("offline-confirm-cancel"),
                primary = false, danger = true) {
                cancelling = emptyList()
                run {
                    store.cancelPending(config, remaining.map { it.id })
                    cancelled = remaining.first()
                }
            }
            DownloadButton(appText(R.string.dl_continue), Modifier.fillMaxWidth(), primary = false) { cancelling = emptyList() }
        }) {
            Text(appText(R.string.dl_left, remaining.size))
            Text(appText(R.string.dl_keep), color = colors.onSurfaceVariant)
        }
    }
    Column(Modifier.fillMaxSize().padding(bottom = LocalFloatingNavigationClearance.current)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onBack != null) IconButton({ if (selecting) selection = null else onBack() },
                Modifier.size(48.dp).background(colors.surface, CircleShape)) {
                Icon(Icons.Outlined.ArrowBack, appText(R.string.watch_back))
            }
            Text(appText(R.string.watch_downloads), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
            if (offline && !selecting) Text(appText(R.string.watch_offline_2),
                Modifier.background(colors.primaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                color = colors.onPrimaryContainer, style = MaterialTheme.typography.bodySmall)
            if (selecting || ready > 1) TextButton({ selection = if (selecting) null else emptyList() },
                Modifier.testTag("offline-select"), enabled = !deleting, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(appText(if (selecting) R.string.watch_cancel_2 else R.string.watch_select))
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("offline-list"),
            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (error.isNotBlank()) item { Text(error, color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (notice.isNotBlank()) item {
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, MaterialTheme.shapes.medium)
                    .padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Check, null, tint = colors.primary)
                    Text(notice)
                }
            }
            if (downloads == null) item { DownloadCardSkeleton(loadingItem()) }
            else if (items.isEmpty() && cancelled == null) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 54.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.FileDownload, null, Modifier.size(32.dp), tint = colors.primary)
                    Text(appText(R.string.watch_no_downloads_yet), style = MaterialTheme.typography.titleMedium)
                    Text(appText(R.string.dl_empty), color = colors.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            groups.toList().sortedBy { (key, rows) -> rows.first().groupKey != rows.first().id }.forEach { (key, rows) ->
                val group = if (selecting) rows.filter { it.ready } else rows
                if (group.isNotEmpty()) item(key) {
                    val first = group.first()
                    val series = first.groupKey != first.id
                    val play: (OfflineDownload) -> Unit = { row -> run { player.launch(offlinePlaybackIntent(context, config, row, true)) } }
                    DownloadGroup(store, config, group, offline, series, groups.size == 1, selection,
                        onOpen = { onOpenMovie(first) }, play = play,
                        toggle = { ids ->
                            val current = selection.orEmpty()
                            selection = if (current.containsAll(ids)) current - ids.toSet() else current + ids.filterNot { it in current }
                        },
                        cancel = { row -> run {
                            if (series && rows.size > 1) {
                                store.cancelPending(config, listOf(row.id))
                                notice = appText(R.string.dl_cancelled, row.episode)
                            } else store.cancel(config, row.id)
                        } },
                        pause = { run { store.pause(config, it.id) } },
                        retry = { run { store.retry(config, it.id) } },
                        cancelGroup = { cancelling = rows.filter { it.pending } },
                        remove = { removing = it })
                }
            }
            cancelled?.let { row -> item("cancelled") {
                val kept = groups[row.groupKey].orEmpty().any { it.ready }
                Column(Modifier.fillMaxWidth().background(colors.surface, MaterialTheme.shapes.large).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!kept) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            DownloadPoster(store, config, listOf(row), offline)
                            Column {
                                Text(row.title, fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(row.season?.let(::seasonLabel), row.quality).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = colors.surfaceContainerHigh)
                    }
                    Text(appText(if (kept) R.string.dl_some_stopped else R.string.dl_stopped), fontWeight = FontWeight.SemiBold)
                    Text(appText(if (kept) R.string.dl_kept_hint else R.string.dl_stopped_hint), color = colors.onSurfaceVariant)
                    if (onChoose != null && row.metadataId != null)
                        DownloadButton(appText(R.string.dl_pick), Modifier.fillMaxWidth(), primary = !kept) { onChoose(row) }
                }
            } }
            if (items.singleOrNull()?.let { it.ready && it.season == null } == true) item {
                Text(appText(R.string.dl_stored), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        if (selecting) SelectionFooter(selected.size, ready, selected.sumOf { it.totalBytes }, true) { removing = selected }
    }
}

@Composable
private fun RemoveDownloads(
    rows: List<OfflineDownload>, all: List<OfflineDownload>, selecting: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit,
) {
    val first = rows.first()
    val single = rows.singleOrNull()
    val rest = all.filter { it.ready && it !in rows }
    val whole = first.seasonCount == rows.size && rows.all { it.groupKey == first.groupKey }
    val title = when {
        selecting -> appText(if (rows.size == all.count { it.ready }) R.string.dl_delete_saved_title else R.string.dl_delete_selected)
        single?.episode != null -> appText(R.string.dl_delete_episode, first.episode)
        single != null -> appText(R.string.dl_delete_movie)
        whole -> appText(R.string.dl_delete_season_title, first.season)
        else -> appText(R.string.dl_delete_other_title)
    }
    DownloadSheet(title, onDismiss, actions = {
        DownloadButton(if (selecting) appText(R.string.watch_delete_1, rows.size) else appText(R.string.watch_delete),
            Modifier.fillMaxWidth().testTag("offline-confirm-delete"), primary = false, danger = true, onClick = onDelete)
        DownloadButton(appText(R.string.watch_cancel_2), Modifier.fillMaxWidth().testTag("offline-dismiss-delete"),
            primary = false, onClick = onDismiss)
    }) {
        if (selecting || rows.size > 1) Text(appText(R.string.dl_to_delete, rows.size))
        rows.groupBy { it.groupKey }.values.forEach { group ->
            val row = group.first()
            val label = listOfNotNull(row.title, row.season?.let(::seasonLabel)).joinToString(" · ")
            Text(if (row.episode == null) appText(R.string.dl_delete_item, label) else label)
            EpisodeNumbers(group.mapNotNull { it.episode })
        }
        if (selecting) Text(appText(R.string.dl_delete_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
        rest.firstOrNull { row -> rows.none { it.groupKey == row.groupKey } }?.let { Text(appText(R.string.dl_keep_other, it.title)) }
        Text(appText(R.string.dl_freed, downloadSize(rows.sumOf { it.bytesDownloaded })), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


@Composable
private fun DownloadCardSkeleton(modifier: Modifier) {
    ContentSkeleton(
        appText(R.string.watch_opening_downloads),
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(16.dp),
        gap = 10.dp,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(Modifier.size(60.dp, 86.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SkeletonBlock(Modifier.fillMaxWidth(.75f).height(18.dp))
                SkeletonBlock(Modifier.fillMaxWidth(.52f).height(14.dp))
            }
        }
        SkeletonBlock(Modifier.fillMaxWidth(.38f).height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(Modifier.size(112.dp, 52.dp), MaterialTheme.shapes.medium)
            SkeletonBlock(Modifier.size(104.dp, 48.dp), MaterialTheme.shapes.medium)
        }
    }
}

@Composable
private fun DownloadPoster(store: OfflineDownloads, config: Config, items: List<OfflineDownload>, offline: Boolean) {
    val ids = items.map { it.id }
    val poster by produceState<java.io.File?>(null, config, ids, offline, items.map { it.state }) {
        value = store.localPoster(config, ids, allowNetwork = !offline)
    }
    Box(Modifier.size(68.dp, 84.dp).clip(RoundedCornerShape(10.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Movie, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        poster?.let { file ->
            LoadingArtworkImage(model = file,
                modifier = Modifier.fillMaxSize().testTag("offline-poster"), contentScale = ContentScale.Crop,
                imageLoader = LocalContext.current.imageLoader)
        }
    }
}

@Composable
private fun DownloadGroup(
    store: OfflineDownloads, config: Config, group: List<OfflineDownload>, offline: Boolean, series: Boolean,
    only: Boolean, selection: List<String>?, onOpen: () -> Unit, play: (OfflineDownload) -> Unit,
    toggle: (List<String>) -> Unit, cancel: (OfflineDownload) -> Unit, pause: (OfflineDownload) -> Unit,
    retry: (OfflineDownload) -> Unit, cancelGroup: () -> Unit, remove: (List<OfflineDownload>) -> Unit,
) {
    val first = group.first()
    val colors = MaterialTheme.colorScheme
    val ready = group.count { it.ready }
    val pending = group.any { it.pending }
    val single = group.size == 1
    val picking = selection != null
    val ids = group.map { it.id }
    var expanded by rememberSaveable { mutableStateOf(only || pending || single) }
    val visible = picking || expanded || single
    val subtitle = listOfNotNull(
        if (series) first.season?.let(::seasonLabel) else appText(R.string.watch_movie),
        group.mapNotNull { it.quality }.distinct().joinToString(" / ").takeIf { it.isNotBlank() },
        first.runtimeMinutes?.takeIf { !series && it > 0 }?.let {
            if (it < 60) appText(R.string.watch_1_min, it) else appText(R.string.watch_1_h_2_min, it / 60, it % 60)
        }
    ).joinToString(" · ")
    val showBody = visible && (series || !picking)
    Column(Modifier.fillMaxWidth().testTag(if (series) "offline-season" else "offline-movie-${first.id}")
        .clip(MaterialTheme.shapes.large).background(colors.surface)) {
        val action = when {
            picking -> Modifier.testTag(if (series) "offline-select-season" else "offline-select-${first.id}")
                .toggleable(selection.orEmpty().containsAll(ids), role = Role.Checkbox) { toggle(ids) }
            !series -> Modifier.clickable(onClick = onOpen)
            !single -> Modifier.testTag("offline-expand").clickable { expanded = !expanded }
            else -> Modifier
        }
        Column(Modifier.fillMaxWidth().then(action)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (showBody) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DownloadPoster(store, config, group, offline)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(first.title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (picking && !series) Checkbox(selection.orEmpty().containsAll(ids), null)
            }
            if (series) Row(verticalAlignment = Alignment.CenterVertically) {
                val status = when {
                    !single && first.seasonCount != group.size && ready == group.size -> appText(R.string.dl_saved, group.size)
                    !single && ready != group.size && first.seasonCount != group.size -> appText(R.string.dl_group, group.size)
                    else -> appText(R.string.dl_done, ready, group.size)
                }
                Text(status, Modifier.weight(1f), color = if (ready == group.size) colors.primary else colors.onSurface,
                    style = MaterialTheme.typography.labelLarge)
                Text(downloadSize(group.sumOf { it.totalBytes.takeIf { total -> total > 0 } ?: it.bytesDownloaded }), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (!single && !picking) Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    appText(if (expanded) R.string.watch_collapse_episodes else R.string.watch_show_episodes))
            }
        }
        if (showBody) Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (series) {
                if (single && pending) DownloadBar(first)
                else HorizontalDivider(color = colors.surfaceContainerHigh)
                val maxListHeight = (LocalConfiguration.current.screenHeightDp.dp - 404.dp).coerceAtLeast(144.dp)
                LazyColumn(Modifier.heightIn(max = maxListHeight).testTag("offline-episodes"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(group, key = { it.id }) { item ->
                        val number = item.episode?.let { appText(R.string.watch_episode_1, it) } ?: fileLabel(item.path)
                        val label = if (AnimeSeason.parse(item.releaseId) != null && !single) "$number · ${item.quality}" else number
                        if (picking) EpisodeCheck(label, item.totalBytes, item.id in selection.orEmpty(),
                            "offline-select-${item.id}") { toggle(listOf(item.id)) }
                        else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(72.dp, 48.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                Text(item.episode?.toString()?.padStart(2, '0') ?: "—", color = colors.onSurfaceVariant)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.labelLarge)
                                val size = if (item.totalBytes > 0) downloadSize(item.totalBytes) else appText(R.string.watch_animetka)
                                val details = when (item.state) {
                                    OfflineState.READY -> size
                                    OfflineState.CANCELLED -> appText(R.string.watch_canceled) + " · " + size
                                    OfflineState.FAILED -> item.error ?: appText(R.string.watch_download_failed)
                                    OfflineState.QUEUED -> appText(R.string.watch_queued) + " · " + size
                                    OfflineState.PAUSED -> appText(R.string.dl_pause) + " · ${item.percent} %"
                                    OfflineState.DOWNLOADING -> "${item.percent} % · " + item.byteProgress()
                                }
                                Text(details, style = MaterialTheme.typography.bodySmall,
                                    color = when(item.state) {
                                        OfflineState.DOWNLOADING -> colors.primary
                                        OfflineState.FAILED -> colors.error
                                        else -> colors.onSurfaceVariant
                                    })
                                if (item.state == OfflineState.DOWNLOADING) DownloadEstimate(item.id, item.totalBytes, item.bytesDownloaded)
                            }
                            if (!single) {
                                val active = item.state == OfflineState.DOWNLOADING || item.state == OfflineState.QUEUED
                                val prefix = when { item.ready -> "play"; active -> "cancel"; else -> "retry" }
                                IconButton({
                                    when { item.ready -> play(item); active -> cancel(item); else -> retry(item) }
                                }, Modifier.size(48.dp).testTag("offline-$prefix-${item.id}")
                                    .background(if (item.ready) colors.primaryContainer else colors.surfaceContainerHigh, CircleShape)) {
                                    Icon(when {
                                        item.ready -> Icons.Outlined.PlayArrow
                                        item.state == OfflineState.QUEUED -> Icons.Outlined.FileDownload
                                        active -> Icons.Outlined.Close
                                        else -> Icons.Outlined.Refresh
                                    }, when {
                                        item.ready -> appText(R.string.dl_play_episode, item.episode)
                                        active -> appText(R.string.dl_cancel_episode, item.episode)
                                        else -> appText(R.string.watch_retry)
                                    }, tint = if (item.ready) colors.primary else colors.onSurface)
                                }
                            }
                        }
                        if (item != group.last()) HorizontalDivider(Modifier.padding(top = 12.dp), color = colors.surfaceContainerHigh)
                    }
                }
            }
            if (!picking) {
                if (!series) MovieProgress(first)
                if (single) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        first.ready -> DownloadButton(appText(R.string.watch_watch), Modifier.weight(1f).testTag("offline-play-${first.id}"),
                            icon = Icons.Outlined.PlayArrow) { play(first) }
                        first.state == OfflineState.DOWNLOADING || first.state == OfflineState.QUEUED ->
                            DownloadButton(appText(R.string.watch_pause), Modifier.weight(1f).testTag("offline-pause"), primary = false) { pause(first) }
                        else -> DownloadButton(appText(if (first.state == OfflineState.PAUSED) R.string.watch_continue else R.string.watch_retry),
                            Modifier.weight(1f).testTag("offline-retry")) { retry(first) }
                    }
                    if (pending || first.state == OfflineState.FAILED)
                        DownloadButton(appText(R.string.watch_cancel), Modifier.weight(1f).testTag("offline-cancel"), primary = false) { cancel(first) }
                    else DownloadButton(appText(R.string.watch_delete), Modifier.weight(1f).testTag("offline-remove"), primary = false, danger = true) { remove(group) }
                } else if (pending) {
                    DownloadButton(appText(R.string.dl_cancel_group), Modifier.fillMaxWidth().testTag("offline-cancel-group"),
                        primary = false, onClick = cancelGroup)
                } else {
                    DownloadButton(appText(if (first.seasonCount == group.size) R.string.dl_delete_season else R.string.dl_delete_other),
                        Modifier.fillMaxWidth().testTag("offline-remove-group"), primary = false, danger = true) { remove(group) }
                }
            }
        }
    }
}

@Composable
private fun DownloadBar(item: OfflineDownload) {
    LinearProgressIndicator(progress = { item.percent / 100f },
        modifier = Modifier.fillMaxWidth().height(6.dp), trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        gapSize = 0.dp, drawStopIndicator = {})
}

@Composable
private fun MovieProgress(item: OfflineDownload) {
    val colors = MaterialTheme.colorScheme
    val active = item.state == OfflineState.DOWNLOADING
    val showProgress = active || item.state == OfflineState.PAUSED || item.state == OfflineState.FAILED
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val label = when (item.state) {
            OfflineState.READY -> R.string.dl_ready
            OfflineState.QUEUED -> R.string.watch_queued
            OfflineState.DOWNLOADING -> R.string.dl_progress
            OfflineState.PAUSED -> R.string.dl_pause
            OfflineState.CANCELLED -> R.string.watch_canceled
            OfflineState.FAILED -> if (item.networkFailure == true) R.string.dl_network else R.string.watch_download_failed
        }
        Row(if (item.ready) Modifier.background(colors.primaryContainer, RoundedCornerShape(7.dp)).padding(horizontal = 12.dp, vertical = 4.dp)
            else Modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (item.ready) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.primary)
            Text(appText(label), style = MaterialTheme.typography.labelLarge, color = when {
                item.ready || active -> colors.primary
                item.state == OfflineState.FAILED -> colors.error
                else -> colors.onSurface
            })
        }
        Text(if (showProgress) "${item.percent} %" else if (item.totalBytes > 0) downloadSize(item.totalBytes) else appText(R.string.watch_animetka),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (showProgress) {
        DownloadBar(item)
        val bytes by rememberUpdatedState(item.bytesDownloaded)
        val speed by produceState<Long?>(null, item.id, active) {
            while (active) {
                val before = bytes
                val start = android.os.SystemClock.elapsedRealtime()
                delay(1500)
                value = ((bytes - before) * 1000 / (android.os.SystemClock.elapsedRealtime() - start).coerceAtLeast(1)).takeIf { it > 0 }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(item.byteProgress(),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (active) {
                speed?.let { Text(appText(R.string.dl_per_second, downloadSize(it)), style = MaterialTheme.typography.bodyMedium) }
                DownloadEstimate(item.id, item.totalBytes, item.bytesDownloaded)
            }
        }
        item.error?.let { Text(if (item.networkFailure == true) appText(R.string.dl_network_hint) else it) }
    }
}


@Composable
internal fun rememberNetworkAvailable(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var available by remember(manager) { mutableStateOf(manager.activeNetwork != null) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { available = true }
            override fun onLost(network: Network) { available = false }
        }
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        available = manager.activeNetwork != null
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return available
}

@Composable
internal fun OfflineHome(config: Config, onOpenMovie: (OfflineDownload) -> Unit) {
    WatchTheme(config.theme) {
        val colors = MaterialTheme.colorScheme
        Surface(color = colors.background, modifier = Modifier.fillMaxSize().testTag("offline-home")) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OfflineScreen(config, offline = true, onOpenMovie = onOpenMovie)
            }
        }
    }
}

internal suspend fun offlinePlaybackIntent(context: Context, config: Config, item: OfflineDownload, mobile: Boolean): Intent {
    val file = OfflineDownloads.get(context).localFile(config, item.id)
        ?: error(appText(R.string.watch_the_file_is_unavailable_remove_the_entry))
    val episode = PlaybackEpisode(Uri.fromFile(file).toString(), item.path, item.fileId, item.contentKey)
    return PlaybackActivity.offlineIntent(context, episode, item.title, item.releaseId, mobile)
        .putExtra("metadataId",item.metadataId)
        .putExtra("segmentSeason",item.season ?: -1)
        .putExtra("segmentEpisode",item.episode ?: -1)
        .putExtra("offlineDownloadId",item.id)
}
