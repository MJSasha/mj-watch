package dev.mjwatch.designsystem

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.mjwatch.core.*
import kotlinx.coroutines.delay

internal fun downloadSize(bytes: Long) = when {
    bytes == 0L -> appText(R.string.dl_mb, 0)
    bytes < 1_000_000 -> appText(R.string.dl_kb, (bytes + 999) / 1000)
    bytes < 10_000_000 -> sizeLabel(bytes)
    bytes < 1_000_000_000 -> appText(R.string.dl_mb, (bytes + 500_000) / 1_000_000)
    else -> sizeLabel(bytes)
}

internal fun seasonLabel(season: Int) =
    if (season == 0) appText(R.string.watch_specials) else appText(R.string.watch_season_1, season)

internal fun seasonSummary(season: Int, count: Int?) = listOfNotNull(seasonLabel(season),
    count?.let { appQuantityText(R.plurals.anime_episode_count, it, it) }).joinToString(" · ")

private val formatPattern = Regex("""(?i)\b(?:WEB[- .]?DL|WEB[- .]?Rip|BDRip|Blu[- ]?Ray|HDTV|DVDRip|Remux)\b""")

internal fun Release.downloadQuality() = listOfNotNull(resolution.takeUnless { it == "Не указано" },
    formatPattern.find(title)?.value).joinToString(" · ").ifEmpty { releaseFacetLabel(resolution) }

@Composable
internal fun DownloadButton(
    text: String, modifier: Modifier = Modifier, primary: Boolean = true, danger: Boolean = false,
    enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Button(onClick, modifier.heightIn(min = if (primary) 52.dp else 48.dp), enabled = enabled,
        shape = RoundedCornerShape(15.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) colors.primary else colors.surfaceContainerHigh,
            contentColor = when { danger -> colors.error; primary -> colors.onPrimary; else -> colors.onSurface },
            disabledContainerColor = if (primary) colors.primary.copy(alpha = .4f) else colors.surface,
            disabledContentColor = if (primary) colors.onPrimary else colors.onSurfaceVariant,
        )) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontSize = 16.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Keep the action row reachable even when content overflows a short window. */
@Composable
internal fun DownloadSheet(
    title: String, onDismiss: () -> Unit, side: Boolean = false,
    actions: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } }.padding(16.dp), contentAlignment = if (side) Alignment.CenterEnd else Alignment.BottomCenter) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.background,
                modifier = Modifier.widthIn(max = if (side) 364.dp else 480.dp).fillMaxWidth()) {
                Column(Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        IconButton(onDismiss) { Icon(Icons.Outlined.Close, appText(R.string.watch_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), content = actions)
                }
            }
        }
    }
}

@Composable
internal fun DownloadTitle(s: WatchState, subtitle: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val cover = Modifier.size(68.dp, 84.dp).clip(RoundedCornerShape(10.dp))
        val poster = s.selectedMetadata?.poster
        if (poster.isNullOrBlank()) Artwork(s.selectedMetadata, s.config, cover, backdrop = true)
        else LoadingArtworkImage(poster, cover, androidx.compose.ui.layout.ContentScale.Crop)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.selectedMetadata?.title ?: s.selected?.displayTitle().orEmpty(), fontWeight = FontWeight.Bold,
                fontSize = 16.sp, lineHeight = 21.sp)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun DownloadValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun EpisodeNumbers(numbers: List<Int>) {
    if (numbers.isEmpty()) return
    FlowRow(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        numbers.forEach { number ->
            Text(number.toString(), Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 2.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun SelectionFooter(count: Int, total: Int, bytes: Long, deleting: Boolean, onClick: () -> Unit) {
    Column(Modifier.padding(top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DownloadValue(appText(R.string.dl_selected, count, total), if (count > 0 && bytes == 0L) "" else downloadSize(bytes),
            Modifier.testTag("selection-total").semantics { liveRegion = LiveRegionMode.Polite })
        val label = when { count == 0 -> R.string.dl_pick_empty; deleting -> R.string.dl_review; else -> R.string.dl_next }
        DownloadButton(appText(label), Modifier.fillMaxWidth().testTag(if (deleting) "offline-delete-selected" else "download-next"),
            primary = !deleting, danger = deleting, enabled = count > 0,
            icon = if (deleting) null else Icons.Outlined.FileDownload, onClick = onClick)
    }
}

@Composable
internal fun EpisodeCheck(label: String, bytes: Long, checked: Boolean, tag: String, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag(tag)
        .toggleable(checked, interactionSource = null, indication = null, role = Role.Checkbox, onValueChange = { onToggle() }).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, modifier = Modifier.size(24.dp))
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        if (bytes > 0) Text(downloadSize(bytes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DownloadPreparation(s: WatchState, model: WatchModel) {
    val automatic = model.isAutomaticPreparation
    val title = when {
        !s.busy -> if (automatic) appText(R.string.dl_not_found) else appText(R.string.watch_download_failed)
        s.releaseEpisode != null -> appText(R.string.dl_checking)
        automatic -> appText(R.string.watch_finding_releases)
        else -> appText(R.string.dl_checking_files)
    }
    DownloadSheet(title, model::back, actions = {
        if (!s.busy) {
            if (automatic && s.selectedMetadata != null) DownloadButton(appText(R.string.watch_choose_source),
                Modifier.fillMaxWidth().testTag("download-manual"), onClick = model::changeDownloadSource)
            DownloadButton(appText(R.string.watch_retry), Modifier.fillMaxWidth().testTag("download-retry"),
                primary = !automatic, onClick = model::retryPreparation)
        }
    }) {
        if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("download-checking"))
        else {
            DownloadTitle(s, s.releaseSeason?.let(::seasonLabel) ?: appText(R.string.watch_movie))
            Text(if (automatic && !model.animePreparation) appText(R.string.dl_not_found_hint) else s.message)
        }
    }
}

@Composable
internal fun DownloadReview(
    s: WatchState, model: WatchModel, release: Release, handle: TorrentHandle,
    queueing: Boolean, error: String, enqueue: (List<TorrentFile>, Int?, AnimeDownload?) -> Unit,
) {
    val external = AnimeSeason.parse(release.id) != null
    val sourceName = if (external) appText(R.string.watch_animetka) else release.downloadQuality()
    fun numberOf(file: TorrentFile) = if (external) file.serverFileId else episodeNumber(file.path).episode
    val season = s.releaseSeason
    val episode = s.releaseEpisode
    val catalog = season?.let { number -> s.selectedMetadata?.let {
        model.episodeCatalog(it.id, s.config).episodes.get(number)?.map { row -> row.number }
    } }
    val choices = remember(handle, season, episode, catalog) {
        downloadCandidates(handle.files, release, season, episode, catalog)
    }
    var picking by rememberSaveable(handle.hash) { mutableStateOf(s.chooseEpisodes && episode == null && season != null) }
    var selected by rememberSaveable(handle.hash) { mutableStateOf(emptyList<Int>()) }
    var review by rememberSaveable(handle.hash) { mutableStateOf(false) }
    val change = { if (model.isAutomaticPreparation && s.selectedMetadata != null) model.changeDownloadSource() else model.back() }
    val missing = catalog.orEmpty() - choices.mapNotNull(::numberOf).toSet()
    if (choices.isEmpty() || !external && !picking && episode == null && missing.isNotEmpty()) {
        val title = when {
            episode != null -> appText(R.string.dl_no_episode, episode)
            !catalog.isNullOrEmpty() -> appText(R.string.dl_incomplete, choices.size, catalog.size)
            else -> appText(R.string.dl_not_found)
        }
        DownloadSheet(title, model::back, actions = {
            DownloadButton(appText(R.string.dl_release_other), Modifier.fillMaxWidth().testTag("download-switch"), onClick = change)
            DownloadButton(appText(R.string.watch_cancel_2), Modifier.fillMaxWidth(), primary = false, onClick = model::back)
        }) {
            DownloadTitle(s, listOfNotNull(season?.let(::seasonLabel), sourceName).joinToString(" · "))
            val number = episode ?: missing.firstOrNull()
            Text(if (number == null) appText(R.string.dl_ambiguous) else appText(R.string.dl_missing, number))
        }
        return
    }
    val files = if (picking) choices.filter { it.serverFileId in selected } else choices
    val bytes = files.sumOf { it.size }
    if (picking && season != null) {
        BackHandler(!review) { model.back() }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 20.dp)) {
            Row(Modifier.heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(model::back, Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50))) {
                    Icon(Icons.Outlined.ArrowBack, appText(R.string.watch_back))
                }
                Text(appText(R.string.dl_picker), style = MaterialTheme.typography.titleLarge)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)).testTag("download-episodes")) {
                item {
                    DownloadTitle(s, "${seasonLabel(season)} · $sourceName")
                    Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (choices.size > 3) SourceChip(appText(R.string.dl_first, 3), false, "download-first") {
                            selected = choices.take(3).map { it.serverFileId }
                        }
                        SourceChip(appText(R.string.dl_all, choices.size), files.size == choices.size, "download-all") {
                            selected = if (files.size == choices.size) emptyList() else choices.map { it.serverFileId }
                        }
                    }
                }
                items(choices, key = { it.serverFileId }) { file ->
                    val number = requireNotNull(numberOf(file))
                    val checked = file.serverFileId in selected
                    val top = if (file == choices.first()) 20.dp else 0.dp
                    val bottom = if (file == choices.last()) 20.dp else 0.dp
                    Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(MaterialTheme.colorScheme.surface)) {
                        if (file != choices.first()) HorizontalDivider(Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh)
                        EpisodeCheck(appText(R.string.watch_episode_1, number), file.size, checked, "download-episode-$number") {
                            selected = if (checked) selected - file.serverFileId else selected + file.serverFileId
                        }
                    }
                }
            }
            SelectionFooter(files.size, choices.size, bytes, false) { review = true }
        }
        if (!review) return
    }
    val store = OfflineDownloads.get(LocalContext.current)
    val sampleId = files.firstOrNull()?.serverFileId
    var track by rememberSaveable(handle.hash, sampleId) { mutableIntStateOf(0) }
    var height by rememberSaveable(handle.hash, sampleId) { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var voices by remember(handle.hash, sampleId) { mutableStateOf(emptyList<AnimeVoice>()) }
    var options by remember(handle.hash, sampleId, track, retry) { mutableStateOf<AnimeOptions?>(null) }
    var failed by remember(handle.hash, sampleId, track, retry) { mutableStateOf(false) }
    if (external && sampleId != null) LaunchedEffect(handle.hash, sampleId, track, retry) {
        try {
            val result = model.downloadOptions(s.config, handle.hash, sampleId, track)
            voices = (voices + result.voices).distinctBy { it.id }
            options = result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { failed = true }
    }
    val variant = options?.takeIf { it.downloads }?.let { data ->
        val voice = data.voices.single { it.id == data.tid }
        AnimeDownload(voice, height.takeIf { it in voice.qualities } ?: data.quality)
    }
    val free by produceState<Long?>(null, handle.hash, files) {
        while (true) {
            value = store.availableBytes()
            delay(3000)
        }
    }
    val available = free
    val short = available != null && available < bytes
    val title = when {
        short -> appText(R.string.dl_space)
        picking -> appText(R.string.dl_summary, season)
        episode != null -> appText(R.string.watch_download_episode_1, episode)
        season == null -> appText(R.string.watch_download_movie)
        season == 0 -> appText(R.string.watch_download_specials_2)
        else -> appText(R.string.watch_download_season_1_2, season)
    }
    val subtitle = when {
        picking -> appText(R.string.dl_selected, files.size, choices.size)
        season == null -> appText(R.string.watch_movie)
        episode != null -> appText(R.string.watch_season_1_episode_2, season, episode)
        else -> seasonSummary(season, choices.size)
    }
    val dismiss = { if (!queueing) { if (picking) review = false else model.back() } }
    val alternative = if (short && season == null && s.selectedMetadata != null)
        model.smallerMovieRelease(release, available ?: 0) else null
    DownloadSheet(title, dismiss, actions = {
        if (short) {
            val label = when {
                alternative != null -> appText(R.string.dl_select_size, alternative.resolution, downloadSize(requireNotNull(alternative.size)))
                picking -> appText(R.string.dl_change)
                else -> appText(R.string.dl_release_other)
            }
            DownloadButton(label, Modifier.fillMaxWidth().testTag("download-switch")) {
                when {
                    alternative != null -> model.chooseMovieDownload(alternative)
                    picking -> dismiss()
                    else -> change()
                }
            }
            DownloadButton(appText(R.string.dl_open), Modifier.fillMaxWidth(), primary = false, onClick = model::openDownloads)
        } else {
            val label = when {
                picking -> appText(R.string.watch_download)
                season != null && episode == null -> appText(R.string.watch_download_1, files.size)
                external -> appText(R.string.watch_download)
                else -> appText(R.string.watch_download_size, downloadSize(bytes))
            }
            val tag = when {
                picking -> "confirm-selection-download"
                episode != null -> "confirm-episode-download"
                season == null -> "confirm-movie-download"
                else -> "confirm-season-download"
            }
            DownloadButton(label, Modifier.fillMaxWidth().testTag(tag),
                enabled = available != null && !queueing && files.isNotEmpty() && (!external || variant != null),
                icon = Icons.Outlined.FileDownload) { enqueue(files, catalog?.size, variant) }
            if (s.selectedMetadata != null) {
                val secondary = when {
                    picking -> R.string.dl_change
                    external && (episode != null || season == null) -> R.string.watch_choose_source
                    season == null -> R.string.watch_change_download_version
                    episode != null -> R.string.dl_release_change
                    else -> R.string.dl_pick
                }
                TextButton({
                    if (season != null && episode == null) {
                        if (!picking) {
                            selected = choices.map { it.serverFileId }
                            model.chooseSeasonEpisodes()
                        }
                        picking = true
                        review = false
                    } else change()
                }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download-change"), enabled = !queueing) {
                    Text(appText(secondary), fontSize = 16.sp)
                }
            }
        }
    }) {
        DownloadTitle(s, when {
            external -> "$sourceName · $subtitle"
            short && season == null -> "$sourceName · ${downloadSize(bytes)}"
            else -> subtitle
        })
        if (picking) EpisodeNumbers(files.mapNotNull(::numberOf))
        if (!short || season != null) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        if (external) {
            if (!picking && episode == null && missing.isNotEmpty())
                Text(appText(R.string.dl_external_available, choices.size, catalog.orEmpty().size))
            when {
                failed -> {
                    Text(appText(R.string.watch_anime_unavailable))
                    TextButton({ track = 0; retry++ }) { Text(appText(R.string.watch_retry)) }
                }
                options?.downloads == false -> Text(appText(R.string.dl_external_update))
                variant == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    Text(appText(R.string.watch_voice_tracks), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        voices.forEach { voice ->
                            SourceChip(voice.name, voice.id == variant.voice.id, "download-voice-${voice.id}") {
                                if (!queueing && voice.id != variant.voice.id) track = voice.id
                            }
                        }
                    }
                    Text(appText(R.string.watch_quality), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        variant.voice.qualities.forEach { quality ->
                            SourceChip("${quality}p", quality == variant.height, "download-quality-$quality") {
                                if (!queueing) height = quality
                            }
                        }
                    }
                }
            }
            Text(appText(if (files.size > 1) R.string.dl_external_batch else R.string.dl_external_size),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!external && (!short || season != null)) {
                DownloadValue(appText(R.string.watch_quality), release.downloadQuality())
                DownloadValue(appText(R.string.dl_size), downloadSize(bytes), Modifier.testTag("download-size"))
            }
            DownloadValue(appText(R.string.dl_free), available?.let(::downloadSize) ?: "…", Modifier.testTag("download-free"))
        }
        if (short && available != null) {
            val needed = downloadSize(bytes - available)
            Text(if (alternative == null) appText(R.string.dl_space_hint, needed) else
                appText(R.string.dl_space_alternative, needed, alternative.resolution, downloadSize(requireNotNull(alternative.size))))
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}
