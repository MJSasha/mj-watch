package dev.mjwatch.designsystem

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.mjwatch.core.appText

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*
import dev.mjwatch.playback.TitleRatingDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

internal fun detailContentInset(wide:Boolean,width:Dp):Dp =
    if (wide) (width * .05f).coerceIn(24.dp,72.dp) else 20.dp

internal fun formatTmdbRating(rating: Double): String =
    String.format(java.util.Locale.forLanguageTag("ru"), "%.1f", rating)

@Composable
internal fun DetailScreen(
    s: WatchState, entries: List<LibraryEntry>, progress: List<Progress>,
    model: WatchModel, tv: Boolean, menuFocus: FocusRequester = FocusRequester.Default, offlineOnly: Boolean = false,
    tvHeader: (@Composable (Boolean) -> Unit)? = null,
) {
    val parentColors = MaterialTheme.colorScheme
    val palette = if (parentColors.background.luminance() < .5f) parentColors.copy(
        surfaceContainer=parentColors.surface,surfaceContainerHigh=parentColors.surface
    ) else parentColors
    MaterialTheme(colorScheme=palette) {
        BoxWithConstraints(Modifier.fillMaxSize().background(palette.background)) {
            DetailContent(s,entries,progress,model,tv,maxWidth,menuFocus,offlineOnly,tvHeader)
        }
    }
}

@Composable
private fun DetailContent(
    s: WatchState, entries: List<LibraryEntry>, progress: List<Progress>,
    model: WatchModel, tv: Boolean, panelWidth: Dp, menuFocus: FocusRequester, offlineOnly: Boolean,
    tvHeader: (@Composable (Boolean) -> Unit)?,
) {
    val release = s.selected
    val metadata = s.selectedMetadata
    val title = metadata?.title ?: release?.displayTitle() ?: return
    val id = metadata?.id ?: release!!.id
    val series = when {
        metadata?.kind == "tv" -> metadata
        release?.id == "demo:series" -> Metadata(release.id, title, null, null, kind = "tv")
        else -> null
    }
    val showEpisodes = series != null && (s.config.historyEnabled || series.id == "demo:series")
    val about = if (series == null) appText(R.string.watch_about_the_movie) else appText(R.string.watch_about_the_series)
    val castTitle = metadata?.takeIf {
        !offlineOnly && !s.config.demo && s.config.historyEnabled &&
            (it.id.startsWith("tmdb:movie:") || it.id.startsWith("tmdb:tv:"))
    }
    val castTab = appText(R.string.watch_cast)
    val releasesTab = appText(R.string.watch_releases)
    val tabs = listOfNotNull(appText(R.string.watch_episodes).takeIf { showEpisodes && !offlineOnly }, about,
        releasesTab.takeUnless { offlineOnly }, castTab.takeIf { castTitle != null })
    val episodeSources = !tv && s.page == "releases" && s.releaseEpisode != null
    var selectedTab by rememberSaveable(id) { mutableStateOf(if (episodeSources) releasesTab else tabs.first()) }
    var downloadSeason by rememberSaveable(id) { mutableStateOf<Int?>(null) }
    var downloadCount by rememberSaveable(id) { mutableStateOf<Int?>(null) }
    var sourceCount by remember(id) { mutableStateOf<Int?>(null) }
    val sourceTab = !tv && series != null && selectedTab == releasesTab
    val episodesTab = appText(R.string.watch_episodes)
    val tab = selectedTab.takeIf { it in tabs } ?: tabs.first()
    var loadingFacts by remember(id, s.config, offlineOnly) {
        mutableStateOf(metadata != null && !offlineOnly && !s.config.demo &&
            (s.config.historyEnabled))
    }
    LaunchedEffect(id, s.config, offlineOnly) {
        try {
            if (!offlineOnly) metadata?.let { model.loadTitleFacts(it, s.config) }
        } finally {
            loadingFacts = false
        }
    }
    val palette=MaterialTheme.colorScheme
    val wide = tv || panelWidth >= 600.dp
    val inset = if (sourceTab && wide) 24.dp else detailContentInset(wide,panelWidth)
    val linkedIds = remember(entries,metadata?.id) {
        entries.filter { metadata != null && it.metadataId == metadata.id }.mapTo(mutableSetOf()) { it.id }
    }
    val context = LocalContext.current
    val titleDownloads = if (!tv) key(s.config, id, offlineOnly) {
        val store = remember(context) { OfflineDownloads.get(context) }
        val downloads by remember(store, s.config, offlineOnly, series != null) {
            store.observe(s.config, readyOnly = offlineOnly || series != null)
        }.collectAsState(initial = emptyList())
        downloads.filter { item ->
            when {
                metadata != null && item.metadataId != null -> item.metadataId == metadata.id
                else -> item.releaseId == release?.id || item.releaseId in linkedIds
            }
        }
    } else emptyList()
    val titleProgress = remember(progress,linkedIds,release?.id,titleDownloads) {
        val keys = titleDownloads.mapTo(mutableSetOf()) { it.contentKey }
        progress.filter { it.releaseId == release?.id || it.releaseId in linkedIds || it.key in keys }
    }
    val latest = titleProgress.filter { it.completed || it.positionMs > 0 }.maxByOrNull { it.updatedAt }
    val saved = latest?.takeIf { it.canResume }
    val sourceEpisode = saved?.let { episodeNumber(it.path) }?.takeIf { it.season != null && it.episode != null }
    val anime = rememberAnimeSource(model, metadata.takeUnless { offlineOnly }, s.config,
        sourceEpisode?.season ?: 1, sourceEpisode?.episode ?: 1)
    val resumes = remember(titleProgress) { seasonResumes(titleProgress) }
    // Keep quick play and episode menus cheap. Expand to all seasons only on the sources tab.
    var seasons by remember(id, s.config, resumes) { mutableStateOf<List<AnimeSource>?>(null) }
    LaunchedEffect(id, s.config, resumes, tab) {
        if (!episodeSources && tab == releasesTab && !offlineOnly && !s.config.demo && series != null) {
            seasons = model.animeSeasons(series, resumes)
        }
    }
    val sources = if (episodeSources) listOfNotNull(rememberAnimeSource(model, series, s.config, s.releaseSeason, s.releaseEpisode))
        else seasons ?: listOfNotNull(anime)
    val completedEpisode = latest?.takeIf { it.completed && (showEpisodes ||
        (metadata == null && episodeNumber(it.path).episode != null)) }
    val movieDownloads = if (series == null) titleDownloads.filter { it.episode == null } else emptyList()
    val localEpisodes = remember(titleDownloads, latest) {
        downloadedEpisodes(titleDownloads, titleDownloads.firstOrNull { it.contentKey == latest?.key })
    }
    val offline = movieDownloads.firstOrNull { it.state == OfflineState.READY }
        ?: localEpisodes.episodeToPlay(latest) ?: localEpisodes.firstOrNull().takeIf { offlineOnly }
    val downloading = movieDownloads.firstOrNull { it.state in setOf(OfflineState.QUEUED, OfflineState.DOWNLOADING, OfflineState.PAUSED) }
    val offlinePosition = offline?.let { item ->
        val key = item.contentKey.ifBlank { "${item.releaseId}|${item.path}" }
        progress.filter {
            it.key == key && it.positionMs > 0 && !it.completed
        }.maxByOrNull { it.updatedAt }
    }
    val player = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val scope = rememberCoroutineScope()
    fun playDownload(item: OfflineDownload) {
        scope.launch {
            try {
                val intent = offlinePlaybackIntent(context, s.config, item, mobile = true)
                if (model.state.value.config == s.config) player.launch(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, safeError(e), Toast.LENGTH_LONG).show()
            }
        }
    }
    val bookmarked = entries.any { it.id == id && it.bookmarked }
    val primaryFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    var focusTab by remember(id) { mutableStateOf(false) }
    var lastEpisode by rememberSaveable(id) { mutableStateOf<Int?>(null) }
    var restoreEpisode by remember(id) { mutableStateOf(lastEpisode) }
    var firstFocus by remember(id) { mutableStateOf(restoreEpisode == null || tab != appText(R.string.watch_episodes)) }
    val header: @Composable () -> Unit = {
        Column {
            DetailHero(
                s, model, title, series != null, bookmarked, saved, offline, offlinePosition, tv, wide, panelWidth, inset, primaryFocus,
                completedEpisode, downloading, offlineOnly, tvHeader,
                onPlayDownload = ::playDownload,
                otherDownload = localEpisodes.firstOrNull().takeIf { offline == null },
                onSeriesDownload = if (showEpisodes) ({
                    val number = downloadSeason
                    if (number != null && series != null) model.findSeriesReleases(series, number, null, download = true)
                    else selectedTab = episodesTab
                }) else null,
                seasonHint = downloadSeason?.let { seasonSummary(it, downloadCount) },
                sourceTab = sourceTab, seasonCount = seasons?.size,
                onMovieSources = if (series == null && anime != null) ({ selectedTab = releasesTab }) else null,
            )
            Column(Modifier.widthIn(max=1200.dp).fillMaxWidth().padding(horizontal=inset).padding(top=if(sourceTab) 0.dp else if(wide) 24.dp else 20.dp)) {
                DetailTabs(tabs,tab,tabFocus,tv,if (sourceTab) sourceCount else null,tag={ label ->
                    when (label) {
                        releasesTab -> if (saved == null) "detail-tab-releases" else "detail-sources"
                        appText(R.string.watch_episodes) -> "detail-tab-episodes"
                        castTab -> "detail-tab-cast"
                        else -> "detail-tab-about"
                    }
                }, displayLabel={ label ->
                    if (label == releasesTab && sources.isNotEmpty()) appText(R.string.watch_sources) else label
                }) { next -> if (next != tab) { focusTab = tv; selectedTab = next } }
                Spacer(Modifier.height(if (sourceTab && wide) 4.dp else 12.dp))
                HorizontalDivider(color=palette.onSurface.copy(alpha=.15f))
            }
        }
        LaunchedEffect(id,tab) {
            if (tv && firstFocus) {
                firstFocus = false
                primaryFocus.requestFocus()
            } else if (focusTab) {
                focusTab = false
                tabFocus.requestFocus()
            }
        }
    }
    val tabStates = rememberSaveableStateHolder()
    val tabMotion = if (tv) Modifier.tvPaneEntrance(tab) else Modifier
    Box(Modifier.fillMaxSize().then(tabMotion)) {
        tabStates.SaveableStateProvider(tab) {
            when {
                tab == appText(R.string.watch_episodes) && series != null -> ManagedEpisodes(series,s.config,model,tv,titleProgress,
                    downloads = localEpisodes, onPlayDownload = ::playDownload,
                    restoreEpisode=restoreEpisode,menuFocus=menuFocus,
                    onFocusPlaced={restoreEpisode=null},
                    onOpenEpisode={lastEpisode=it},header=header,
                    onSeason = { number, count -> downloadSeason = number; downloadCount = count })
                tab == releasesTab && episodeSources -> ReleasesScreen(s, model, false, header, inset, animeSources = sources,
                    onCount = { sourceCount = it })
                tab == releasesTab -> DetailSources(s,model,tv,inset,header,sources,resumes) { sourceCount = it }
                tab == castTab && castTitle != null -> TitleCast(castTitle,s.config,model,tv,inset,header)
                else -> LazyColumn(
                    Modifier.fillMaxSize().then(if(tv) Modifier.focusRestorer() else Modifier).testTag("detail-about"),
                    contentPadding = PaddingValues(bottom=24.dp+LocalFloatingNavigationClearance.current),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    item(key="detail-header") { header() }
                    item {
                        Column(
                            Modifier.padding(horizontal=inset).widthIn(max=760.dp),
                            verticalArrangement=Arrangement.spacedBy(12.dp)
                        ) {
                            Text(appText(R.string.watch_description),style=MaterialTheme.typography.titleLarge)
                            val loadingOverview = loadingFacts && metadata?.overview.isNullOrBlank()
                            LoadingLayout(loadingOverview) {
                                if (loadingOverview) {
                                    ContentSkeleton(appText(R.string.watch_opening_details)) {
                                        SkeletonBlock(Modifier.fillMaxWidth().height(12.dp))
                                        SkeletonBlock(Modifier.fillMaxWidth(.94f).height(12.dp))
                                        SkeletonBlock(Modifier.fillMaxWidth(.68f).height(12.dp))
                                    }
                                } else {
                                    Text(metadata?.overview?.takeIf { it.isNotBlank() }
                                        ?: if (release?.id?.startsWith("demo:")==true) appText(R.string.watch_mjwatch_demo_clip_a_local_test_video)
                                        else appText(R.string.watch_description_is_unavailable),
                                        color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyLarge)
                                }
                            }
                            if (release != null && metadata == null && release.title != title) {
                                Text(appText(R.string.watch_original_title),style=MaterialTheme.typography.titleMedium)
                                Text(release.title,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (saved != null) {
                                Text(appText(R.string.watch_you_stopped_at_1, time(saved.positionMs)),modifier=Modifier.testTag("saved-position"))
                                saved.durationMs?.takeIf { it > 0 }?.let { duration ->
                                    LinearProgressIndicator(progress={ (saved.positionMs.toFloat()/duration).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DetailHero(
    state: WatchState, model: WatchModel, title: String, series: Boolean, bookmarked: Boolean,
    saved: Progress?, offline: OfflineDownload?, offlinePosition: Progress?, tv: Boolean, wide: Boolean, width: Dp, inset: Dp, focus: FocusRequester,
    completedEpisode: Progress?, downloading: OfflineDownload?, offlineOnly: Boolean, tvHeader: (@Composable (Boolean) -> Unit)?,
    otherDownload: OfflineDownload?, onPlayDownload: (OfflineDownload) -> Unit,
    seasonHint: String?, sourceTab: Boolean, seasonCount: Int?, onSeriesDownload: (() -> Unit)?, onMovieSources: (() -> Unit)?,
) {
    val context = LocalContext.current
    val m = state.selectedMetadata
    val r = state.selected
    val remote = if (tv || offlineOnly) null else model.remote.collectAsState().value
    val target = remote?.target
    val playingOnTv = target?.video?.let { video ->
        video.active && (video.releaseId == r?.id.orEmpty() || m != null && video.metadataId == m.id)
    } == true
    val showRemotePlay = remote?.connected == true && target != null && !playingOnTv
    val ratingTitle = m?.takeIf { it.canBeRated }
        ?: r?.takeIf { m == null && it.id in setOf("demo:orbit", "demo:series") }
            ?.let { Metadata(it.id, title, null, null, kind = if (series) "tv" else "movie") }
    val rateLabel = if (series) appText(R.string.watch_rate_series) else appText(R.string.watch_rate_movie)
    val ratings = model.titleRatings
    var editRating by rememberSaveable(ratingTitle?.id, state.config.titleRatingScope) { mutableStateOf(false) }
    var showActions by remember { mutableStateOf(false) }
    val canDownload = !tv && !series && !offlineOnly && !state.config.demo && offline == null && downloading == null &&
        (m != null || r?.let { it.hash != null || !it.magnet.isNullOrBlank() || !it.download.isNullOrBlank() } == true)
    val canDownloadSeries = !tv && !offlineOnly && !state.config.demo && onSeriesDownload != null
    val canRate = ratingTitle != null && !offlineOnly
    val score = ratingTitle?.let { rated ->
        key(state.config.titleRatingScope, rated.id) {
            val savedRating by remember(ratings) {
                ratings.observeRating(state.config, rated.id).catch { emit(null) }
            }.collectAsState(initial = null)
            savedRating?.score
        }
    }
    val demoArt = r?.id?.startsWith("demo:") == true
    val art = !offlineOnly && (demoArt || ((state.config.historyEnabled) && (m?.backdrop != null || m?.poster != null)))
    val configuration = LocalConfiguration.current
    val compact = sourceTab && configuration.screenWidthDp >= 600 && configuration.screenHeightDp <= 720
    val minHeight = when {
        compact -> 0.dp
        sourceTab -> 190.dp
        !art -> 0.dp
        configuration.screenHeightDp < 480 -> 220.dp
        wide -> (configuration.screenHeightDp.dp * .65f).coerceAtMost(620.dp)
        else -> 390.dp
    }
    val titleSize = if (sourceTab) 26f else if (!tv && !wide) 36f else if (wide) (width.value*.06f).coerceIn(42f,78f) else 42f
    val bottom = if (compact) 4.dp else if(sourceTab) 8.dp else if(wide) 44.dp else 28.dp
    val fadeEnd = MaterialTheme.colorScheme.background
    WatchTheme(if (art) "dark" else state.config.theme) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxWidth()) {
            if (art && !compact) {
                Artwork(m,state.config,Modifier.matchParentSize(),backdrop=true,demo=demoArt,alignment=BiasAlignment(0f,-.3f))
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to Color(0xdf070d15), .55f to Color(0x60070d15), 1f to Color.Transparent)))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    .66f to fadeEnd.copy(alpha=0f), 1f to fadeEnd)))
            }
            Column(
                Modifier.fillMaxWidth().heightIn(min=minHeight).padding(top=if(compact) 8.dp else 16.dp,bottom=bottom-2.dp),
                verticalArrangement=Arrangement.SpaceBetween
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal=20.dp).testTag("detail-toolbar"),horizontalArrangement=Arrangement.SpaceBetween) {
                    IconButton(onClick=model::back,modifier=Modifier.size(48.dp).tvFocusRing(tv)
                        .background(if(art) Color(0xcf10171c) else colors.surface,CircleShape)) {
                        Icon(Icons.Outlined.ArrowBack,appText(R.string.watch_back),tint=colors.onSurface)
                    }
                    if (compact) Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(title, Modifier.testTag("detail-title"), fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val facts = if (state.page == "releases" && state.releaseEpisode != null)
                            appText(R.string.watch_season_1_episode_2, state.releaseSeason, state.releaseEpisode)
                        else listOfNotNull(m?.year?.toString(), seasonCount?.let { appQuantityText(R.plurals.dl_seasons, it, it) }).joinToString(" · ")
                        if (facts.isNotBlank()) Text(facts, color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 18.sp)
                    }
                    if (!tv) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            IconButton(onClick = { showActions = true }, modifier = Modifier.size(48.dp)
                                .background(if (art) Color(0xcf10171c) else colors.surface, CircleShape)
                                .testTag("detail-more")) {
                                Icon(Icons.Outlined.MoreVert, appText(R.string.watch_title_more_actions))
                            }
                            TitleActionsMenu(
                                expanded = showActions,
                                onDismissRequest = { showActions = false },
                                modifier = Modifier.testTag("detail-actions"),
                                onArtwork = art,
                            ) {
                                if (onMovieSources != null) {
                                    TitleMenuAction(appText(R.string.watch_sources), appText(R.string.watch_online_and_releases),
                                        Icons.Outlined.Tune, Modifier.testTag("detail-menu-sources")) {
                                        showActions = false
                                        onMovieSources()
                                    }
                                    HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                }
                                if (canDownload || canDownloadSeries) {
                                    TitleMenuAction(
                                        title = appText(if (series) R.string.watch_download_season else R.string.watch_download_movie),
                                        subtitle = if (series) seasonHint ?: appText(R.string.watch_choose_season_or_episode) else appText(R.string.watch_title_download_hint),
                                        icon = Icons.Filled.FileDownload,
                                        modifier = Modifier.testTag(if (series) "detail-download-series" else "detail-download-movie"),
                                        enabled = !state.busy,
                                        onClick = {
                                            showActions = false
                                            if (series) onSeriesDownload?.invoke() else model.downloadMovie(m, r)
                                        },
                                    )
                                    HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                }
                                if (canRate) {
                                    TitleMenuAction(
                                        title = rateLabel,
                                        subtitle = score?.let { appText(R.string.watch_my_rating_1_10, it) }
                                            ?: appText(R.string.watch_title_rate_hint),
                                        icon = Icons.Filled.Star,
                                        modifier = Modifier.testTag("detail-rate").semantics { contentDescription = rateLabel },
                                        onClick = {
                                            showActions = false
                                            editRating = true
                                        },
                                    )
                                    HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                }
                                TitleMenuAction(
                                    title = appText(R.string.watch_share_title),
                                    subtitle = appText(R.string.watch_share_title_link),
                                    icon = Icons.Outlined.Share,
                                    modifier = Modifier.testTag("detail-share"),
                                    onClick = {
                                        showActions = false
                                        shareTitle(context, title, m, r)
                                    },
                                )
                            }
                        }
                        if (!offlineOnly) tvHeader?.invoke(art)
                    }
                }
                if (!compact) Column(Modifier.padding(horizontal=inset).widthIn(max=690.dp).padding(top=16.dp),verticalArrangement=Arrangement.spacedBy(if(wide) 12.dp else 9.dp)) {
                    val kind = if (series) appText(R.string.watch_series) else if (m != null || r?.id=="demo:orbit") appText(R.string.watch_movie) else appText(R.string.watch_release)
                    if (!sourceTab) Text(kind.uppercase(),fontSize=12.sp,lineHeight=16.sp,letterSpacing=1.55.sp,fontWeight=FontWeight.SemiBold,color=if(art) WatchMint else colors.primary)
                    Text(title,Modifier.testTag("detail-title").semantics { heading() },fontWeight=FontWeight.Bold,
                        fontSize=titleSize.sp,lineHeight=(titleSize*1.02f).sp,letterSpacing=(-titleSize*.04f).sp,
                        maxLines=3,overflow=TextOverflow.Ellipsis,color=colors.onSurface)
                    val facts = if (sourceTab && state.page == "releases" && state.releaseEpisode != null)
                        listOf(appText(R.string.watch_season_1_episode_2, state.releaseSeason, state.releaseEpisode))
                    else if (sourceTab) listOfNotNull(m?.year?.toString(), seasonCount?.let { appQuantityText(R.plurals.dl_seasons, it, it) }) else if (m!=null) listOfNotNull(m.year?.toString(),m.genre?.takeIf { it.isNotBlank() },
                        if(series) appText(R.string.watch_series) else m.runtimeMinutes?.takeIf { it>0 }?.let { if (!tv && it >= 60) appText(R.string.watch_1_h_2_min, it / 60, it % 60) else appText(R.string.watch_1_min, it) } ?: appText(R.string.watch_movie))
                    else listOfNotNull(r?.source?.takeIf { it.isNotBlank() && !it.contains("fixture",ignoreCase=true) },
                        r?.resolution?.takeUnless { it=="Не указано" })
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "),color=if(art) Color(0xffe4e6e9) else colors.onSurfaceVariant,fontSize=16.sp,lineHeight=23.sp)
                    if (!sourceTab) m?.tmdbRating?.let { rating ->
                        val formatted = formatTmdbRating(rating)
                        Text("TMDB · $formatted/10", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!sourceTab) FlowRow(Modifier.padding(top=5.dp),horizontalArrangement=Arrangement.spacedBy(if(wide) 8.dp else 6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        val episode = saved?.let { episodeNumber(it.path).episode }
                        val label = when {
                            offlinePosition != null && offline?.episode != null -> appText(R.string.watch_resume_episode_1, offline.episode)
                            offlinePosition != null -> appText(R.string.watch_continue)
                            offline != null -> appText(R.string.watch_watch_downloaded_video)
                            completedEpisode != null -> appText(R.string.watch_next_episode)
                            saved == null && series -> appText(R.string.watch_play_first_episode)
                            saved == null -> appText(R.string.watch_watch)
                            series && episode != null -> appText(R.string.watch_resume_episode_1, episode)
                            else -> appText(R.string.watch_resume_at_1, time(saved.positionMs))
                        }
                        val primaryTag = when {
                            offline != null -> "detail-offline"
                            saved != null || completedEpisode != null -> "detail-resume"
                            else -> "detail-watch"
                        }
                        val primaryModifier = Modifier.focusRequester(focus).testTag(primaryTag)
                        val loading = offline == null && state.busy && state.page == "detail"
                        val play = {
                            if (offline != null) onPlayDownload(offline)
                            else if (completedEpisode != null) model.resume(completedEpisode, nextEpisode = true)
                            else if (saved != null) model.resume(saved)
                            else model.watchAutomatically(m, r, season = 1.takeIf { series }, episode = 1.takeIf { series })
                            Unit
                        }
                        if (tv) {
                            TvActionButton(label, primaryModifier, icon = Icons.Outlined.PlayArrow, loading = loading, onClick = play)
                        } else if (!offlineOnly || offline != null) {
                            HeroAction(label, Icons.Outlined.PlayArrow, primaryModifier, primary = true, wide = wide, loading = loading, onClick = play)
                        }
                        if (showRemotePlay) {
                            HeroAction(appText(R.string.watch_on_tv).takeIf { wide }, Icons.Outlined.Tv,
                                Modifier.testTag("watch-on-tv").semantics { contentDescription = appText(R.string.watch_watch_on_tv_1, target.name) },
                                primary = false, wide = wide, loading = remote.busy, enabled = remote.canLaunch,
                                onClick = {
                                    when {
                                        completedEpisode != null -> model.resume(completedEpisode, onTv = true, nextEpisode = true)
                                        saved != null -> model.resume(saved, onTv = true)
                                        else -> model.watchAutomatically(m, r, season = 1.takeIf { series },
                                            episode = 1.takeIf { series }, onTv = true)
                                    }
                                })
                        }
                        val bookmarkLabel = if (bookmarked) appText(R.string.watch_remove_from_watchlist) else appText(R.string.watch_add_to_watchlist)
                        val bookmarkIcon = if (bookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder
                        if (!offlineOnly) HeroAction(null,bookmarkIcon,
                            Modifier.testTag("detail-bookmark").semantics {contentDescription=bookmarkLabel},
                            primary=false,wide=wide,onClick=model::bookmark)
                        if (tv && ratingTitle != null) {
                            val ratingAction = Modifier.testTag("detail-rate").then(
                                if (score == null) Modifier.semantics { contentDescription = rateLabel }
                                else Modifier
                            )
                            HeroAction(score?.let { appText(R.string.watch_my_rating_1_10, it) },
                                if (score == null) Icons.Outlined.StarBorder else Icons.Outlined.Star,
                                ratingAction, primary = false, wide = wide) { editRating = true }
                        }
                    }
                    if (otherDownload != null && !sourceTab) {
                        TextButton(onClick = { onPlayDownload(otherDownload) }, modifier = Modifier.testTag("detail-offline")) {
                            Icon(Icons.Outlined.PlayArrow, null)
                            Text(appText(R.string.watch_watch_downloaded_video))
                        }
                    }
                    if (downloading != null) TextButton(onClick = model::openDownloads) {
                        val percent = downloading.percent
                        Text(if (downloading.state == OfflineState.PAUSED) appText(R.string.dl_pause) else if (downloading.state == OfflineState.QUEUED) appText(R.string.watch_queued)
                            else appText(R.string.watch_downloading_1, "$percent%"))
                    }
                    if (remote?.connected == true && (playingOnTv || remote.message.isNotBlank())) {
                        RemoteStatus(remote, playingTitle = playingOnTv)
                    }
                }
            }
        }
    }
    if (ratingTitle != null && editRating) {
        TitleRatingDialog(ratingTitle.title, score, tv, rateLabel = rateLabel, onDismiss = { editRating = false }) {
            ratings.setRating(state.config, ratingTitle, it)
        }
    }
}

private fun shareTitle(context: Context, title: String, metadata: Metadata?, release: Release?) {
    val subject = metadata?.year?.let { "$title ($it)" } ?: title
    val link = sharedTitleLink(title, metadata?.id ?: release?.id, metadata?.year)
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, "$subject\n$link")
    try {
        context.startActivity(Intent.createChooser(intent, null))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, appText(R.string.watch_share_title_unavailable), Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun TitleActionsMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    onArtwork: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.width(240.dp),
        offset = androidx.compose.ui.unit.DpOffset(if (onArtwork) 56.dp else 8.dp, 6.dp),
        shape = RoundedCornerShape(20.dp),
        containerColor = if (onArtwork) Color(0xFF202A34) else colors.surfaceContainerHigh,
        tonalElevation = 0.dp,
        border = BorderStroke(1.dp, colors.outlineVariant),
        content = content,
    )
}

@Composable
internal fun TitleMenuAction(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val opacity = if (enabled) 1f else .38f
    val colors = MaterialTheme.colorScheme
    val titleColor = colors.onSurface.copy(alpha = opacity)
    val subtitleColor = colors.onSurfaceVariant.copy(alpha = opacity)
    DropdownMenuItem(
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = titleColor, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) Text(subtitle, color = subtitleColor, fontSize = 14.sp, lineHeight = 18.sp)
            }
        },
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.medium),
        leadingIcon = {
            Box(
                Modifier.size(42.dp).background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = colors.onPrimaryContainer.copy(alpha = opacity))
            }
        },
        trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = subtitleColor) },
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun HeroAction(
    text:String?, icon:ImageVector, modifier:Modifier, primary:Boolean, wide:Boolean,
    loading:Boolean=false, enabled:Boolean=true, onClick:()->Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val foreground = if(primary) colors.onPrimary else if(enabled||loading) colors.onSurface else colors.onSurface.copy(alpha=.38f)
    val background = if(primary) colors.primary else if(colors.background.luminance()<.5f) Color(0xe628313a) else colors.surface
    Box(modifier.heightIn(min=48.dp).widthIn(min=48.dp).clip(shape).tvFocusRing(true,shape)
        .clickable(enabled=enabled&&!loading,role=Role.Button,onClick=onClick),contentAlignment=Alignment.Center) {
        Row(Modifier.heightIn(min=44.dp).widthIn(min=44.dp).background(background,shape)
            .padding(horizontal=if(text==null) 10.dp else if(wide) 16.dp else 12.dp, vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            if(loading) CircularProgressIndicator(Modifier.size(20.dp),color=foreground,strokeWidth=2.dp)
            else Icon(icon,null,Modifier.size(22.dp),tint=foreground)
            if(text!=null) Text(text,color=foreground,fontSize=16.sp,lineHeight=22.sp,
                fontWeight=if(primary) FontWeight.SemiBold else FontWeight.Medium)
        }
    }
}

@Composable
private fun DetailTabs(labels:List<String>,current:String,focus:FocusRequester,tv:Boolean,sourceCount:Int?,tag:(String)->String,
    displayLabel:(String)->String,onSelect:(String)->Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(if(sourceCount!=null) 18.dp else 28.dp)) {
        labels.forEach {label ->
            val active=label==current
            val modifier = Modifier.testTag(tag(label)).then(if(active)Modifier.focusRequester(focus) else Modifier)
            val text = displayLabel(label)
            if (tv) TvSelection(text, active, modifier) { onSelect(label) }
            else Box(modifier.heightIn(min=48.dp).selectable(active,role=Role.Tab,onClick={onSelect(label)})) {
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                    Text(text,Modifier.padding(horizontal=4.dp,vertical=10.dp),
                    color=if(active) colors.onSurface else colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium)
                    if (active && sourceCount != null) Text(sourceCount.toString(),
                        Modifier.testTag("sources-count").background(colors.surface, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall)
                }
                if(active) Box(Modifier.matchParentSize(),contentAlignment=Alignment.BottomCenter) {
                    HorizontalDivider(thickness=2.dp,color=colors.primary)
                }
            }
        }
    }
}

@Composable
private fun DetailSources(s: WatchState, model: WatchModel, tv: Boolean, inset: Dp, header: @Composable () -> Unit,
    animeSources: List<AnimeSource>, resumes: Map<Int, Progress>, onCount: (Int) -> Unit) {
    val m=s.selectedMetadata
    val release=s.selected?.takeUnless { AnimeSeason.parse(it.id) != null }
    val searchKey=m?.let { listOf(it.id,it.title,it.year,it.originalTitle) } to s.config
    var result by remember(searchKey) { mutableStateOf<SearchResult?>(null) }
    var retry by remember(searchKey) { mutableIntStateOf(0) }
    var page by remember(searchKey) { mutableIntStateOf(0) }
    var loadingNext by remember(searchKey) { mutableStateOf(false) }
    var searching by remember(searchKey) { mutableStateOf(m!=null) }
    var error by remember(searchKey) { mutableStateOf("") }
    LaunchedEffect(searchKey,retry,page) {
        if (m==null) return@LaunchedEffect
        error=""
        searching=page==0
        try {
            val next=model.titleReleases(m,refresh=retry>0&&page==0,loadMore=page>0) { rows ->
                if(rows.isNotEmpty()) result=SearchResult(rows)
            }
            result=if(next.releases.isEmpty()&&next.failures.isNotEmpty()&&result!=null) {
                next.copy(releases=result?.releases.orEmpty())
            } else next
            error=next.failures.joinToString("\n")
        } catch (cancel:CancellationException) { throw cancel }
        catch (e:Exception) { error=safeError(e) }
        finally { loadingNext=false;searching=false }
    }
    val cursor=result?.nextCursor
    val more=result?.more==true && (m?.kind in setOf("movie","tv") && !s.config.demo || cursor!=null)
    val fallback=release?.takeIf {
        when {
            m==null || s.config.demo -> true
            s.config.releaseSearchMode==ReleaseSearchMode.Raw -> false
            m.kind=="movie" -> MovieReleaseMatcher(m,s.config.releaseSearchMode==ReleaseSearchMode.Strict).match(it)!=null
            m.kind=="tv" -> SeriesReleaseMatcher(m,s.config.releaseSearchMode==ReleaseSearchMode.Strict).matches(it)
            else -> true
        }
    }
    val candidates=result?.releases?.ifEmpty {listOfNotNull(fallback)}
        ?: if(m==null) listOfNotNull(release) else null
    val retrySearch = {
        if (page>0 && more && error.isNotEmpty()) {
            loadingNext=true
        } else {
            result=null
            page=0
        }
        error=""
        retry++
        Unit
    }
    val showStatus = !more && (error.isNotEmpty() || animeSources.isEmpty() && candidates.isNullOrEmpty())
    val status: (@Composable () -> Unit)? = if (!showStatus) null else {{
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            when {
                error.isNotEmpty() -> Text(error,color=MaterialTheme.colorScheme.error)
                candidates==null -> ListSkeleton(appText(R.string.watch_finding_releases), rowHeight = 88.dp, badges = true)
                else -> Text(appText(R.string.watch_no_releases_found_yet),color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(error.isNotEmpty()||candidates!=null) Action(appText(R.string.watch_retry_search),tv,secondary=true,onClick=retrySearch)
            if(error.isNotEmpty()) Action(appText(R.string.watch_configure_source),tv,secondary=true) {model.page("settings-search")}
        }
    }}
    val shown = s.copy(results=candidates.orEmpty(),busy=false,more=more,nextReleaseCursor=cursor,
        loadingMore=loadingNext,failures=listOf(error).filter {it.isNotEmpty()},releaseSeason=null,releaseEpisode=null,
        episodeDownload=false,episodeTargetId=null)
    ReleasesScreen(shown,model,tv,header,inset,status,onCount=onCount,onLoadMore={
        if(more&&!loadingNext) {
            loadingNext=true
            page++
        }
    },onRetrySearch=retrySearch,searchPending=searching,animeSources=animeSources,resumes=resumes)
}
