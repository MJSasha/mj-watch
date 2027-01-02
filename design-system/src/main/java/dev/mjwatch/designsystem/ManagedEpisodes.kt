package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import dev.mjwatch.core.appQuantityText

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class Episode(val number: Int, val name: String, val minutes: Int = 0, val image: String? = null)

/** Only the current title and four recently visited seasons are held in memory. */
internal class EpisodeCatalog(val id: String, val config: Config) {
    var seasons: List<Int>? = null
    val episodes = android.util.LruCache<Int, List<Episode>>(4)
    val demo = id == "demo:series" && config.demo
    init {
        if (demo) {
            val files = DemoGateway.files.filter { it.video && !it.sample }.map { episodeNumber(it.path) }
                .filter { it.season != null && it.episode != null }.groupBy { it.season!! }
            seasons = files.keys.sorted()
            files.forEach { (season, numbers) ->
                episodes.put(season, numbers.mapNotNull { it.episode }.distinct().sorted().map { Episode(it, appText(R.string.watch_episode_1, it)) })
            }
        }
    }
}

private fun JSONObject.rows(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

private suspend fun fetchTvMetadata(item: Metadata, config: Config, model: WatchModel, season: Int? = null): JSONObject {
    val id = item.id.removePrefix("tmdb:tv:")
    require(id.matches(Regex("[0-9]+")))
    return ManagedApi(config, model.secrets).authorized("metadata/tv/$id" + (season?.let { "/seasons/$it" } ?: ""))
}

private fun episodeStill(path: String, config: Config): String? =
    path.takeIf { it.startsWith("/api/v1/metadata/images/") }?.let { endpoint(config.managedUrl).child(it.drop(1)).toString() }

@Composable internal fun ManagedEpisodes(
    item: Metadata, config: Config, model: WatchModel, tv: Boolean, progress: List<Progress> = emptyList(),
    downloads: List<OfflineDownload>, onPlayDownload: (OfflineDownload) -> Unit,
    restoreEpisode: Int?, menuFocus: FocusRequester,
    onFocusPlaced: () -> Unit, onOpenEpisode: (Int) -> Unit,
    header: @Composable () -> Unit = {},
    onSeason: (Int, Int?) -> Unit = { _, _ -> },
) {
    val catalog = remember(item.id, config) { model.episodeCatalog(item.id, config) }
    var season by rememberSaveable(item.id) { mutableStateOf(catalog.seasons?.firstOrNull().takeIf { catalog.demo }) }
    var seasons by remember(catalog) { mutableStateOf(catalog.seasons) }
    var episodes by remember(catalog, season) { mutableStateOf(season?.let { catalog.episodes.get(it) }) }
    var message by remember(item.id, config, season) { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var menu by remember(item.id, season) { mutableStateOf<Episode?>(null) }
    var connectFor by remember(item.id, season) { mutableStateOf<Episode?>(null) }
    val anime = rememberAnimeSource(model, item.takeIf { menu != null }, config, season, menu?.number)
    val sourceLabel = appText(if (anime == null) R.string.watch_releases else R.string.watch_sources)
    val sourceHint = appText(if (anime == null) R.string.watch_choose_release else R.string.watch_online_and_releases)
    val local = remember(downloads) { downloads.associateBy { EpisodeNumber(it.season, it.episode) } }
    val positions = remember(progress, downloads) {
        val numbers = downloads.associate { it.contentKey to EpisodeNumber(it.season, it.episode) }
        progress.sortedBy { it.updatedAt }.associateBy { numbers[it.key] ?: episodeNumber(it.path) }
    }

    LaunchedEffect(item.id, config, season, retry) {
        message = ""
        if (catalog.demo) return@LaunchedEffect
        try {
            val available = seasons ?: withContext(Dispatchers.IO) {
                fetchTvMetadata(item, config, model).rows("seasons")
                    .map { it.getInt("season_number") }.distinct().sortedWith(compareBy<Int> { it == 0 }.thenBy { it })
            }.also { catalog.seasons = it; seasons = it }
            val number = season
            if (available.isNotEmpty() && number !in available) {
                season = positions.filterKeys { it.season in available }.maxByOrNull { it.value.updatedAt }?.key?.season ?: available.first()
            } else if (number != null && number in available && episodes == null) {
                episodes = withContext(Dispatchers.IO) {
                    fetchTvMetadata(item, config, model, number).rows("episodes").map { row ->
                        val episode = row.getInt("episode_number")
                        val name = row.optString("name").takeUnless { it.isBlank() || it == "null" } ?: appText(R.string.watch_episode_1, episode)
                        Episode(episode, name, row.optInt("runtime"), episodeStill(row.optString("still_path"), config))
                    }.distinctBy { it.number }.sortedBy { it.number }
                }.also { catalog.episodes.put(number, it) }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = safeError(e) }
    }
    fun releases(episode: Episode, targetId: String? = null, download: Boolean = false) {
        val number = season ?: return
        menu = null
        if (tv) onOpenEpisode(episode.number)
        model.findSeriesReleases(item, number, episode.number, targetId, download)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = tv || maxWidth >= 600.dp
        val inset = detailContentInset(wide,maxWidth)
        val contentWidth = maxWidth.coerceAtMost(1200.dp)
        val gap = 12.dp
        val columns = if (wide) 3 else 2
        val tileWidth = (contentWidth - inset * 2 - gap * (columns - 1)) / columns
        val groups = remember(episodes, columns) { episodes.orEmpty().chunked(columns) }
        val listState = rememberLazyListState()
        LaunchedEffect(season, episodes) {
            if (!tv) season?.let { onSeason(it, episodes?.size) }
        }
        val firstEpisodeRow = 3 // Header, seasons, then episode count.
        val seasonFocus = remember { FocusRequester() }
        val firstEpisodeFocus = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        val returnFocus = remember { FocusRequester() }
        LaunchedEffect(tv, restoreEpisode, season, groups) {
            if (tv && restoreEpisode != null && groups.isNotEmpty()) {
                val row = groups.indexOfFirst { episodes -> episodes.any { it.number == restoreEpisode } }
                if (row < 0) {
                    listState.scrollToItem(1)
                    withFrameNanos {}
                    if (seasonFocus.requestFocus()) onFocusPlaced()
                } else {
                    val key = "season-$season-row-${groups[row].first().number}"
                    if (listState.layoutInfo.visibleItemsInfo.none { it.key == key }) listState.scrollToItem(firstEpisodeRow + row)
                    withFrameNanos {}
                    if (returnFocus.requestFocus()) onFocusPlaced()
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("detail-episode-grid")
            .then(if (tv) Modifier.focusRestorer() else Modifier),
            contentPadding = PaddingValues(bottom = (if (wide) 48.dp else 20.dp) + LocalFloatingNavigationClearance.current), verticalArrangement = Arrangement.spacedBy(gap)) {
            item("detail-header") { header() }
            if (!seasons.isNullOrEmpty()) item("seasons") {
                val strip = rememberLazyListState(initialFirstVisibleItemIndex = seasons.orEmpty().indexOf(season).coerceAtLeast(0))
                LazyRow(state = strip, contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = loadingItem().testTag("season-selector")
                        .then(if (tv) Modifier.focusRestorer() else Modifier)) {
                    items(seasons.orEmpty(), key = { it }) { number ->
                        val selected = season == number
                        val shape = if (tv) RoundedCornerShape(50) else RoundedCornerShape(12.dp)
                        val colors = MaterialTheme.colorScheme
                        val navigation = if (tv) Modifier
                            .then(if (selected) Modifier.focusRequester(seasonFocus) else Modifier)
                            .focusProperties { if (number == seasons?.firstOrNull()) left = menuFocus }
                            .onPreviewKeyEvent { event ->
                                if (event.key != Key.DirectionDown || groups.isEmpty()) false
                                else {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                        scope.launch {
                                            if (listState.layoutInfo.visibleItemsInfo.none { it.index == firstEpisodeRow }) {
                                                listState.scrollToItem(firstEpisodeRow)
                                                withFrameNanos {}
                                            }
                                            firstEpisodeFocus.requestFocus()
                                        }
                                    }
                                    true
                                }
                            } else Modifier
                        val label = if (number == 0) appText(R.string.watch_specials) else appText(R.string.watch_season_1, number)
                        if (tv) TvSelection(label, selected, navigation, role = Role.RadioButton, shape = shape) { season = number }
                        else Box(navigation.heightIn(min=48.dp).clip(shape)
                            .background(if (selected) colors.primaryContainer else colors.surface)
                            .selectable(selected=selected, role=Role.RadioButton, onClick={ season = number })
                            .padding(horizontal=13.dp,vertical=6.dp), contentAlignment=Alignment.Center) {
                            Text(label,
                                color=if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant, style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (groups.isNotEmpty()) item("episode-count") {
                Row(loadingItem().width(contentWidth).padding(horizontal = inset).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(appText(R.string.watch_episodes_2), style = MaterialTheme.typography.titleLarge, fontSize = if (wide) 24.sp else 22.sp)
                        val count = episodes.orEmpty().size
                        Text(when {
                            catalog.demo -> appText(R.string.watch_demo_1, count)
                            tv -> count.toString()
                            else -> appQuantityText(R.plurals.anime_episode_count, count, count)
                        }, modifier = Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            when {
                message.isNotBlank() -> item("error") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OperationMessage(message, error = true)
                        Action(appText(R.string.watch_retry_loading), tv, secondary = true) { retry++ }
                    }
                }
                seasons?.isEmpty() == true -> item("empty") { Text(appText(R.string.watch_no_seasons_in_the_catalog_yet), Modifier.padding(horizontal = inset)) }
                episodes == null -> item("loading") {
                    MediaSkeleton(appText(R.string.watch_loading_episodes), columns,
                        loadingItem().width(contentWidth).padding(horizontal = inset).padding(top = 12.dp),
                        aspectRatio = 1.25f / LocalDensity.current.fontScale.coerceAtLeast(1f), gap = gap)
                }
                groups.isEmpty() -> item("empty") { Text(appText(R.string.watch_no_episodes_have_been_added_to_this), Modifier.padding(horizontal = inset)) }
                else -> itemsIndexed(groups, key = { _,row -> "season-$season-row-${row.first().number}" }) { index,group ->
                    Row(loadingItem().width(contentWidth).padding(horizontal = inset).padding(top = if (index == 0) 12.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap)) {
                        group.forEach { episode ->
                            val identity = EpisodeNumber(season, episode.number)
                            val position = positions[identity]
                            val download = local[identity]
                            val navigation = if (tv) Modifier
                                .then(if (index == 0 && episode == group.first()) Modifier.focusRequester(firstEpisodeFocus) else Modifier)
                                .then(if (episode.number == restoreEpisode) Modifier.focusRequester(returnFocus) else Modifier)
                                .focusProperties {
                                    if (episode == group.first()) left = menuFocus
                                    if (index == 0 && listState.layoutInfo.visibleItemsInfo.any { it.key == "seasons" }) {
                                        up = seasonFocus
                                    }
                                }
                                else Modifier
                            EpisodeTile(item, episode, position, catalog.demo, tv, tileWidth, Modifier.weight(1f).then(navigation),
                                downloaded = download != null,
                                menuExpanded = menu == episode,
                                onMenu = { menu = episode },
                                onDismissMenu = { menu = null },
                                menuContent = {
                                    if (download != null) {
                                        TitleMenuAction(appText(R.string.watch_watch_downloaded_video), download.quality,
                                            Icons.Outlined.PlayArrow, Modifier.testTag("episode-offline")) {
                                            menu = null
                                            onPlayDownload(download)
                                        }
                                        HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                    } else if (position != null && !position.completed && position.positionMs > 0) {
                                        TitleMenuAction(appText(R.string.watch_continue), time(position.positionMs),
                                            Icons.Outlined.PlayArrow, Modifier) {
                                            menu = null
                                            model.resume(position)
                                        }
                                        HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                    }
                                    TitleMenuAction(sourceLabel, sourceHint,
                                        Icons.Outlined.Tune, Modifier.testTag("episode-sources")) { releases(episode) }
                                    HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                    TitleMenuAction(appText(R.string.watch_download), appText(R.string.watch_title_download_hint),
                                        Icons.Filled.FileDownload, Modifier.testTag("episode-download"), enabled = !config.demo) {
                                        releases(episode, download = true)
                                    }
                                    HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                    TitleMenuAction(appText(R.string.watch_watch_on_tv), null, Icons.Outlined.Cast, Modifier) {
                                        menu = null
                                        val receiver = model.remote.value
                                        if (receiver.canLaunch && receiver.profileKey == config.profileKey) {
                                            season?.let { model.watchAutomatically(item, season = it, episode = episode.number, onTv = true) }
                                        } else connectFor = episode
                                    }
                                },
                                onPlay = {
                                    if (download != null) {
                                        onPlayDownload(download)
                                    } else if (position != null && !position.completed && position.positionMs > 0) {
                                        if (tv) onOpenEpisode(episode.number)
                                        model.resume(position)
                                    } else season?.let { number ->
                                        if (tv) onOpenEpisode(episode.number)
                                        model.watchAutomatically(item, season = number, episode = episode.number)
                                    }
                                })
                        }
                        repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    if (tv) menu?.let { episode ->
        val position = positions[EpisodeNumber(season, episode.number)]
        AlertDialog(
            modifier = Modifier.tvCardDialog(tv),
            onDismissRequest = { menu = null },
            title = { Text(episode.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (position != null && !position.completed && position.positionMs > 0) {
                        Action(appText(R.string.watch_continue), true, Modifier.fillMaxWidth(), icon = Icons.Outlined.PlayArrow) {
                            menu = null
                            onOpenEpisode(episode.number)
                            model.resume(position)
                        }
                    }
                    Action(sourceLabel, true, Modifier.fillMaxWidth().testTag("episode-sources"),
                        secondary = true, icon = Icons.Outlined.Tune) { releases(episode) }
                    if (anime != null) Text(sourceHint, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) { Text(appText(R.string.watch_close)) } },
        )
    }
    connectFor?.let { episode ->
        TargetSheet(model.state.value, model, onDismiss = { connectFor = null }, onConnected = {
            connectFor = null
            releases(episode, targetId = it)
        })
    }
}

@Composable private fun EpisodeTile(item: Metadata, episode: Episode, position: Progress?, demo: Boolean, tv: Boolean,
    tileWidth: Dp, modifier: Modifier, downloaded: Boolean, menuExpanded: Boolean, onMenu: () -> Unit, onDismissMenu: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit, onPlay: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val number = episode.number
    val elapsed = position?.positionMs?.coerceAtLeast(0) ?: 0
    val total = position?.durationMs?.takeIf { it > 0 } ?: episode.minutes.toLong() * 60_000
    val continuing = position?.completed == false && elapsed > 0
    val caption = when {
        position?.completed == true -> appText(R.string.watch_watched)
        continuing && total > 0 -> {
            val minutes = total >= 60_000
            val unit = if (minutes) 60_000 else 1_000
            appText(R.string.watch_1_of_2_3, elapsed.coerceAtMost(total) / unit, total / unit, if (minutes) appText(R.string.watch_min) else appText(R.string.watch_s))
        }
        continuing -> time(elapsed)
        episode.minutes > 0 -> appText(R.string.watch_1_min, episode.minutes)
        else -> null
    }
    val fullCaption = if (continuing) appText(R.string.watch_continue_1, caption) else caption
    val captionStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
    val measurer = rememberTextMeasurer()
    val captionWidth = with(LocalDensity.current) { (tileWidth - 24.dp).roundToPx() }
    val visibleCaption = if (continuing && measurer.measure(fullCaption.orEmpty(), captionStyle, softWrap = false).size.width > captionWidth) caption else fullCaption
    val artworkRatio = 1.25f / LocalDensity.current.fontScale.coerceAtLeast(1f)
    var focused by remember { mutableStateOf(false) }
    NativeCard(tv, modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }.testTag("episode-$number")
        .semantics { if (continuing) stateDescription = appText(R.string.watch_keep_watching) }, outlined = !tv,
        onLongClick = onMenu, onClick = onPlay) {
        val frame = if (tv) Modifier.padding(TvPosterClearance).tvPosterFocus(focused) else Modifier
        Box(frame) {
            CinematicArtworkTile(episode.name, visibleCaption.orEmpty(), "episode-banner-$number", artworkRatio,
                action = {
                    val watched = position?.completed == true
                    val badgeInk = if (watched) colors.onPrimaryContainer else Color.White
                    Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 10.dp)
                        .background(if (watched) colors.primaryContainer else Color(0xCC161B24), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .clearAndSetSemantics {
                            contentDescription = appText(R.string.watch_episode_1, number)
                            if (downloaded) stateDescription = appText(R.string.dl_downloaded)
                        },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(number.toString().padStart(2, '0'), color = badgeInk, fontSize = 14.sp,
                            lineHeight = 18.sp, fontWeight = FontWeight.Bold)
                        if (watched) Icon(Icons.Outlined.Check, null, Modifier.size(13.dp), tint = badgeInk)
                        if (downloaded) Icon(Icons.Outlined.DownloadDone, null, Modifier.size(16.dp), tint = badgeInk)
                    }
                    if (!tv) Box(Modifier.align(Alignment.TopEnd)) {
                        IconButton(onClick = onMenu, modifier = Modifier.testTag("episode-menu-$number")) {
                            Icon(Icons.Outlined.MoreVert, appText(R.string.watch_episode_1_actions, number),
                                Modifier.background(Color(0xCC161B24), CircleShape).padding(4.dp), tint = Color.White)
                        }
                        TitleActionsMenu(menuExpanded, onDismissMenu, Modifier.testTag("episode-actions"), content = menuContent)
                    }
                },
                progress = if (continuing && total > 0) {{
                    LinearProgressIndicator(
                        progress = { (elapsed.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        trackColor = Color.White.copy(alpha = .24f), gapSize = 0.dp, drawStopIndicator = {},
                    )
                }} else null,
            ) { artwork ->
                Box(artwork.background(colors.surfaceContainerHigh)) {
                    val image = episode.image ?: item.backdrop ?: item.poster
                    if (demo && image == null) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.demo_orbit),
                            null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Outlined.Movie, null, Modifier.align(Alignment.Center).size(28.dp), tint = colors.onSurfaceVariant)
                        if (image != null) LoadingArtworkImage(model = image,
                            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
        }
    }
}
