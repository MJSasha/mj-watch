package dev.mjwatch.designsystem

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*

@Composable
internal fun SourceChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .background(if (selected) colors.primaryContainer else colors.surface)
        .testTag(tag).selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 13.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun SourceFilterBar(
    seasons: List<Int>, qualities: List<String>, current: ReleaseListFilters,
    onSeason: (Int?) -> Unit, onQuality: (String) -> Unit, onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val criteria = current.criteria
    val extras = listOf(criteria.quality != "Все" && seasons.isNotEmpty(), criteria.voice != null,
        current.source != null, current.hasSeeders).count { it }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (seasons.isNotEmpty()) {
                SourceChip(appText(R.string.watch_all_seasons), criteria.season == null, "season-all") { onSeason(null) }
                seasons.forEach { SourceChip(seasonLabel(it), criteria.season == it, "season-$it") { onSeason(it) } }
            } else qualities.forEach { q ->
                SourceChip(releaseFacetLabel(q), q == criteria.quality, "quality-$q") { onQuality(q) }
            }
        }
        Row(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (extras > 0) colors.primaryContainer else colors.surface)
            .testTag("source-filters").clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            val label = appText(R.string.watch_filters)
            val tint = if (extras > 0) colors.onPrimaryContainer else colors.onSurface
            Icon(Icons.Outlined.Tune, if (!wide && seasons.isNotEmpty()) label else null, Modifier.size(18.dp), tint)
            if (extras > 0 && !(wide && extras == 1 && criteria.quality != "Все")) {
                Text(extras.toString(), Modifier.background(colors.primary, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = colors.onPrimary)
            } else if (wide || seasons.isEmpty()) Text(if (extras > 0) criteria.quality else label,
                color = tint, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun SourceFilters(
    seasons: List<Int>, qualities: List<String>, sources: List<String>, voices: List<String>,
    current: ReleaseListFilters, count: (ReleaseListFilters) -> Int, onDismiss: () -> Unit,
    onApply: (ReleaseListFilters) -> Unit,
) {
    var draft by remember { mutableStateOf(current) }
    val criteria = draft.criteria
    val total = count(draft)
    DownloadSheet(appText(R.string.dl_filters), onDismiss, side = LocalConfiguration.current.screenWidthDp >= 600, actions = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ draft = ReleaseListFilters(ReleaseFilter(), null, false) }, Modifier.testTag("filters-reset")) {
                Text(appText(R.string.watch_clear_all))
            }
            DownloadButton(appText(R.string.dl_show, total), Modifier.weight(1f).testTag("filters-apply")
                .semantics { liveRegion = LiveRegionMode.Polite }, icon = Icons.Outlined.Check) { onApply(draft) }
        }
    }) {
        if (seasons.isNotEmpty()) FilterGroup(appText(R.string.watch_season)) {
            SourceChip(appText(R.string.watch_all_seasons), criteria.season == null, "filter-season-all") {
                draft = draft.copy(criteria = criteria.copy(season = null))
            }
            seasons.forEach { n -> SourceChip(seasonLabel(n), criteria.season == n, "filter-season-$n") {
                draft = draft.copy(criteria = criteria.copy(season = n))
            } }
        }
        FilterGroup(appText(R.string.watch_quality)) {
            qualities.forEach { q -> SourceChip(releaseFacetLabel(q), criteria.quality == q, "filter-quality-$q") {
                draft = draft.copy(criteria = criteria.copy(quality = q))
            } }
        }
        FilterGroup(appText(R.string.watch_source)) {
            (listOf(null) + sources).forEach { source ->
                SourceChip(source ?: releaseFacetLabel("Все"), source == draft.source, "filter-source-$source") {
                    draft = draft.copy(source = source)
                }
            }
        }
        if (voices.isNotEmpty()) FilterGroup(appText(R.string.watch_voice_tracks)) {
            (listOf(null) + voices).forEach { voice ->
                SourceChip(voice ?: appText(R.string.watch_any_voice_track), criteria.voice == voice, "filter-voice-$voice") {
                    draft = draft.copy(criteria = criteria.copy(voice = voice))
                }
            }
        }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            SettingsToggle(appText(R.string.watch_has_seeders), draft.hasSeeders, { draft = draft.copy(hasSeeders = it) },
                modifier = Modifier.testTag("filter-seeds"), icon = Icons.Outlined.PeopleOutline, contentPadding = PaddingValues(12.dp))
        }
    }
}

@Composable
private fun FilterGroup(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
internal fun MobileReleaseCard(release: Release, selected: Boolean, wholeSeason: Boolean, speedCheck: ReleaseSpeedCheck?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val short = LocalConfiguration.current.screenHeightDp <= 720
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(if (selected) colors.primaryContainer else colors.surface)
        .testTag("release-card-${release.id}").semantics { this.selected = selected }
        .combinedClickable(role = Role.RadioButton, onClick = onClick,
            onLongClickLabel = appText(R.string.watch_check_release_speed),
            onLongClick = speedCheck?.let { check -> { check.start(release) } })
        .padding(horizontal = 16.dp, vertical = if (short) 10.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(release.title, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface)
            if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = colors.onPrimaryContainer)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            speedCheck?.speed(release)?.let { ReleaseSpeedBadge(it) }
            if (speedCheck?.pending(release) == true) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            if (release.resolution != "Не указано") Badge(release.resolution, onCard = true, outlined = true)
            release.seeds?.let { Badge(it.toString(), accent = it > 0, warning = it == 0, onCard = true, icon = Icons.Outlined.ArrowUpward) }
            Text(listOfNotNull(release.size?.let { downloadSize(it) + if (wholeSeason) appText(R.string.dl_pack) else "" },
                release.source).joinToString("  ·  "), fontSize = 13.sp, lineHeight = 18.sp,
                color = if (selected) colors.onSurface else colors.onSurfaceVariant)
        }
    }
}
