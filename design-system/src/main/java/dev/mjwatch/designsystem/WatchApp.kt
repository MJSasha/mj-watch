@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.core.view.WindowCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import coil.ImageLoader
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import dev.mjwatch.playback.PlaybackEpisode
import dev.mjwatch.playback.PlaybackQueue
import dev.mjwatch.playback.RemotePlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

data class WatchDestination(val id:String,val titleId:Int,val icon:ImageVector) {
    val title get()=appText(titleId)
}
internal val LocalImages=staticCompositionLocalOf<ImageLoader> {error("Image loader unavailable")}
internal val LocalFloatingNavigationClearance = compositionLocalOf { 0.dp }
private val destinations=listOf(WatchDestination("home",R.string.watch_home,Icons.Filled.Home),WatchDestination("search",R.string.watch_search,Icons.Outlined.Search),WatchDestination("library",R.string.watch_my_library,Icons.Filled.Bookmarks),WatchDestination("settings",R.string.watch_settings,Icons.Filled.Settings))

private data class DestinationSwipe(val destination: String, val direction: Int)

private fun Modifier.swipeBetweenDestinations(
    page: String,
    activeDestination: String,
    direction: LayoutDirection,
    systemGestures: WindowInsets,
    onSwipe: (DestinationSwipe) -> Unit,
): Modifier = pointerInput(page, activeDestination, direction, systemGestures) {
    val index = destinations.indexOfFirst { it.id == activeDestination }
    val forward = if (direction == LayoutDirection.Ltr) -1 else 1
    val minDistance = maxOf(56.dp.toPx(), viewConfiguration.touchSlop)
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type != PointerType.Touch || down.position.x < systemGestures.getLeft(this@pointerInput, direction) ||
            down.position.x >= size.width - systemGestures.getRight(this@pointerInput, direction)
        ) return@awaitEachGesture

        var step = 0
        while (true) {
            // At the Main pass, scrollable children have already seen the move.
            val change = awaitPointerEvent().changes.singleOrNull() ?: break
            if (change.id != down.id || change.isConsumed) break
            val displacement = change.position - down.position
            if (!change.pressed) {
                if (step != 0 && displacement.x * step * forward >= minDistance) {
                    onSwipe(DestinationSwipe(destinations[index + step].id, step * forward))
                }
                break
            }
            if (step == 0) {
                if (displacement.getDistance() < viewConfiguration.touchSlop) continue
                if (abs(displacement.y) >= abs(displacement.x)) break
                step = if (displacement.x * forward > 0) 1 else -1
                if (index + step !in destinations.indices) break
            }
            change.consume()
        }
    }
}

typealias WatchBottomNavigation = @Composable (
    destinations: List<WatchDestination>, active: String, swipeTarget: String?, visible: Boolean, onSelect: (String) -> Unit,
) -> Unit

typealias WatchStartup = @Composable (
    waiting: Boolean, animateMark: Boolean, windowReady: Boolean, onDarkBackdropChanged: (Boolean) -> Unit,
) -> Unit

@Composable fun WatchApp(
    model:WatchModel,tv:Boolean,scanQr:(()->Unit)?=null,animateStartup:Boolean=false,startupWindowReady:Boolean=true,
    bottomNavigation: WatchBottomNavigation? = null,
    startup: WatchStartup = { waiting, animate, ready, backdrop -> StartupBanner(waiting, animate, ready, backdrop) },
    preferences: WatchPreferences? = null,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val online = tv || rememberNetworkAvailable()
    val onlineState = rememberSaveableStateHolder()
    var darkStartupBackdrop by remember(animateStartup) { mutableStateOf(animateStartup) }
    val window = androidx.activity.compose.LocalActivity.current?.window
    val darkTheme = isWatchDark(state.config.theme)
    val lightBars = !state.initializing && !darkStartupBackdrop && !darkTheme
    SideEffect {
        window?.let {
            WindowCompat.getInsetsController(it, it.decorView).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
            if (online && !state.initializing && android.os.Build.VERSION.SDK_INT >= 29) {
                it.isNavigationBarContrastEnforced = false
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (state.initializing) BackHandler {}
        else Box(Modifier.fillMaxSize().testTag("app-content")) {
            if (online) onlineState.SaveableStateProvider("online") {
                WatchAppContent(model, tv, scanQr, !darkStartupBackdrop, bottomNavigation, preferences)
            }
            else if (state.page == "detail" && state.originPage == LibrarySection.Downloads.route) {
                val library by model.scopedLibrary.collectAsStateWithLifecycle()
                BackHandler { model.back() }
                WatchTheme(state.config.theme) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        DetailScreen(state, library.entries, library.positions, model, tv = false, offlineOnly = true)
                    }
                }
            } else OfflineHome(state.config, onOpenMovie = { item ->
                model.openDownloads()
                model.openDownloadedMovie(item)
            })
        }
        if(state.initializing || animateStartup) {
            startup(state.initializing, animateStartup, startupWindowReady) {
                darkStartupBackdrop = it
            }
        }
    }
}

@Composable private fun WatchAppContent(
    model:WatchModel,tv:Boolean,scanQr:(()->Unit)?,startupSettled:Boolean,bottomNavigation:WatchBottomNavigation?,
    preferences:WatchPreferences?,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val remoteState by model.remote.collectAsStateWithLifecycle()
    val tvSuggestions by model.tvSuggestions.collectAsStateWithLifecycle()
    var tvSuggestionDismissed by rememberSaveable(state.config.profileKey) { mutableStateOf(false) }
    var tvPickerOpen by remember(state.config.profileKey) { mutableStateOf(false) }
    var tvControlsMinimized by rememberSaveable(state.config.profileKey, remoteState.target?.id) { mutableStateOf(false) }
    var suggestedConnection by remember(state.config.profileKey) {
        mutableStateOf<Pair<String, RemotePlaybackState>?>(null)
    }
    var tvSuggestionFailed by remember(state.config.profileKey) { mutableStateOf(false) }
    if (!tv) LifecycleEventEffect(Lifecycle.Event.ON_STOP) { tvSuggestionDismissed = false }
    val reauthRequired by remember(model,state.config.scope) {
        model.managed.state.map {it.scope==state.config.scope&&it.reauthRequired}
    }.collectAsStateWithLifecycle(initialValue=false)
    if(!tv)RemoteReplacementDialog(model)
    val receiverActivity=androidx.activity.compose.LocalActivity.current
    LaunchedEffect(tv,state.config.profileKey,state.config.managedUrl) {if(tv&&receiverActivity!=null){dev.mjwatch.playback.RemoteReceiver.attach(receiverActivity);dev.mjwatch.playback.RemoteReceiver.start(receiverActivity.application,state.config)}}
    AutomaticUpdates(model.updates)
    if(state.legacyHistoryRecords>0) AlertDialog(onDismissRequest={},title={Text(appText(R.string.watch_existing_local_history))},text={Text(appText(R.string.watch_found_1_viewing_history_and_progress_records, state.legacyHistoryRecords))},confirmButton={TextButton(onClick={model.managed.direct(false);model.legacyHandled()}){Text(appText(R.string.watch_keep_separately))}},dismissButton={TextButton(onClick={model.managed.direct(true);model.legacyHandled()}){Text(appText(R.string.watch_delete_local_history))}})
    val snackbar=remember {SnackbarHostState()}
    LaunchedEffect(model, snackbar) {
        model.downloadQueued.collectLatest {
            if (model.state.value.page != "detail") return@collectLatest
            if (snackbar.showSnackbar(appText(R.string.watch_queued), appText(R.string.watch_downloads)) == SnackbarResult.ActionPerformed) {
                model.openDownloads()
            }
        }
    }
    LaunchedEffect(state.page) {
        if (state.page != "detail") snackbar.currentSnackbarData?.takeIf {
            it.visuals.message == appText(R.string.watch_queued) && it.visuals.actionLabel == appText(R.string.watch_downloads)
        }?.dismiss()
    }
    val partyLink by model.partyLink.collectAsStateWithLifecycle()
    val linkContext = LocalContext.current
    LaunchedEffect(partyLink, state.config.profileKey) {
        val link = partyLink ?: return@LaunchedEffect
        val config = state.config
        val invitation = link.getOrNull()
        val error = when {
            invitation == null -> R.string.watch_party_bad_link
            !config.managed || config.userId.isBlank() || invitation.serverId != config.serverId ->
                R.string.watch_party_same_server
            else -> try {
                linkContext.openWatchParty(config, invitation.code, tv)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                watchPartyError(e)
            }
        }
        if (error != null) snackbar.showSnackbar(appText(error), duration = SnackbarDuration.Long)
        model.consumePartyLink(link)
    }
    LaunchedEffect(suggestedConnection, remoteState) {
        val (id, before) = suggestedConnection ?: return@LaunchedEffect
        if (remoteState === before || remoteState.target?.id != id || remoteState.busy) return@LaunchedEffect
        suggestedConnection = null
        if (!remoteState.connected) {
            tvSuggestionFailed = true
            tvSuggestionDismissed = false
        }
    }
    LaunchedEffect(tvSuggestionFailed, tvSuggestions) {
        if (tvSuggestionFailed && tvSuggestions) {
            snackbar.showSnackbar(appText(R.string.watch_could_not_connect_to_the_tv_try))
        }
        tvSuggestionFailed = false
    }
    LaunchedEffect(state.page,state.message) {
        if((state.page in setOf("detail","home","library","history")||LibrarySection.fromRoute(state.page)!=null)&&state.message.isNotBlank()) snackbar.showSnackbar(state.message,duration=SnackbarDuration.Long)
    }
    LaunchedEffect(state.removed) {state.removed?.let {removal->
        if(snackbar.showSnackbar(if(removal.bookmarks) appText(R.string.watch_removed_from_the_list) else appText(R.string.watch_removed_from_history),appText(R.string.watch_undo),duration=SnackbarDuration.Long)==SnackbarResult.ActionPerformed) model.undo(removal) else model.clearUndo()
    }}
    val snapshot by model.scopedLibrary.collectAsStateWithLifecycle()
    val currentLibrary=snapshot.takeIf {it.context==state.config.profileKey}
    val library=currentLibrary?.entries.orEmpty()
    val progress=currentLibrary?.positions.orEmpty()
    var editorBack by remember {mutableStateOf<(() -> Unit)?>(null)}
    val saved=rememberSaveableStateHolder();val searchScroll=rememberLazyListState()
    val context=LocalContext.current.applicationContext
    val imageConfig=state.config
    val images=remember(imageConfig) {ImageLoader.Builder(context).okHttpClient {
        if(imageConfig.managed) managedImageClient(imageConfig,model.secrets) else guardedClient(imageConfig)
    }.diskCache(dev.mjwatch.playback.ArtworkCache.get(context)).build()}
    DisposableEffect(images) {onDispose {images.shutdown()}}
    val focusClearance=with(LocalDensity.current) {8.dp.toPx()}
    val tvScrollSpec=remember(focusClearance) {TVBringIntoView(focusClearance)}
    CompositionLocalProvider(LocalTvNavigation provides tv,LocalImages provides images,androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides if(tv) tvScrollSpec else androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current) {WatchTheme(state.config.theme) {
        val colors=MaterialTheme.colorScheme
        val activity=androidx.activity.compose.LocalActivity.current
        var exitRequested by remember {mutableStateOf(false)}
        val updateState by model.updates.state.collectAsStateWithLifecycle()
        val updateDialogVisible = !updateState.startedInSettings &&
            (updateState.downloading || updateState.promptInstall && updateState.ready != null)
        if(updateDialogVisible) UpdateDownloadDialog(
            updateState,tv,onCancel={model.updates.cancel()},onDismiss=model.updates::dismissInstall,
            installButton = { modifier ->
                UpdateInstallAction(
                    model.updates, tv, modifier, autoInstall = updateState.promptInstall,
                    onInstallerOpened = model.updates::dismissInstall,
                )
            }
        )
        if(exitRequested) ExitAppDialog(tv,onDismiss={exitRequested=false},onExit={
            model.cancel();model.updates.cancel();PlaybackActivity.stopActivePlayback();activity?.finishAndRemoveTask()
        })
        androidx.tv.material3.MaterialTheme(colorScheme=androidx.tv.material3.darkColorScheme(primary=colors.primary,onPrimary=colors.onPrimary,surface=colors.surface,onSurface=colors.onSurface,surfaceVariant=colors.surfaceVariant,onSurfaceVariant=colors.onSurfaceVariant)) {
            val width=LocalConfiguration.current.screenWidthDp
            val imeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
            val updateOfferInput = DailyUpdateOffer(model.updates, updateState, tv,
                safeHome = startupSettled && state.configured && state.page == "home" && !imeVisible &&
                    !exitRequested && !updateDialogVisible && state.legacyHistoryRecords == 0 &&
                    remoteState.conflict == null && snackbar.currentSnackbarData == null)
            val releaseSheet=!tv&&width<840&&state.page=="releases"
            val movieConfirmation = !tv && state.page == "files" && state.downloadSelection && state.episodeDownload &&
                state.releaseSeason == null && state.selectedMetadata?.kind != "tv" &&
                state.handle?.files?.count { it.canDownload && !it.sample } == 1
            val route=if(releaseSheet || movieConfirmation) "detail" else state.page
            val awaitingRemote=!tv&&state.remotePlayback&&!remoteState.canLaunch
            val handingOff=route=="files"&&state.hasAutomaticFileRequest&&!awaitingRemote
            val page=if(handingOff) "preparing" else route
            val searchDetail=page=="detail"&&state.originPage=="search"
            val rail=tv||(!searchDetail&&width>=600&&LocalConfiguration.current.screenHeightDp>=480&&!imeVisible)
            val railItems=if(rail) listOf(destinations[0],destinations[1],WatchDestination("history",R.string.watch_history,Icons.Outlined.History),destinations[2],destinations[3]) else destinations
            val librarySection=LibrarySection.fromRoute(page)
            val libraryPage=page in setOf("library","history")||librarySection!=null
            val indexedFiles = if (state.page == "files") {
                val files = state.handle?.files.orEmpty()
                backgroundValue(files) { sortedVideoFiles(files).map { it to episodeNumber(it.path) } }
            } else null
            val selectingEpisodes = page == "files" && (state.releaseEpisode != null ||
                (state.selectedMetadata?.let { it.kind == "tv" } ?: indexedFiles.orEmpty().any { (file, number) ->
                    file.video && !file.sample && number.episode != null
                }))
            val top=page in (destinations.map {it.id}+"history")
            val nestedRail=tv&&(page=="detail"||page=="releases")
            val cinematic=page in setOf("home","detail")
            val releaseSelection=state.query+":${state.releaseSeason}:${state.releaseEpisode}"
            val releaseKey="releases"+releaseSelection
            val routeKey=route+when(route) {
                "detail"->state.selectedMetadata?.id ?: state.selected?.id.orEmpty()
                "releases"->releaseSelection
                "files"->state.selected?.id.orEmpty()+state.config.torrServer+":${state.releaseSeason}:${state.releaseEpisode}"
                else->if(libraryPage) state.config.titleRatingScope else ""
            }
            val screenKey=if(handingOff) "preparing" else routeKey
            val railFocus=remember(tv) {railItems.associate {it.id to FocusRequester()}}
            val searchFieldFocus=remember {FocusRequester()}
            val settingsSectionFocus=remember {FocusRequester()}
            val screenFocus=remember {FocusRequester()}
            val nestedContentFocus=remember {FocusRequester()}
            val focusManager=LocalFocusManager.current
            val backFocus=remember {FocusRequester()}
            val windowFocused=LocalWindowInfo.current.isWindowFocused
            var screenFocused by remember {mutableStateOf(false)}
            var backFocused by remember {mutableStateOf(false)}
            var bodyWasFocused by remember(screenKey) {mutableStateOf(false)}
            var railFocused by remember {mutableStateOf(false)}
            var pendingRailPage by remember {mutableStateOf<String?>(null)}
            var railArrowHeld by remember {mutableStateOf(false)}
            var enterRailPage by remember {mutableStateOf<String?>(null)}
            val displayedRailDestination=when {
                top -> page
                librarySection!=null || (nestedRail && LibrarySection.fromRoute(state.originPage)!=null) -> "library"
                page.startsWith("settings-") || page.startsWith("managed-") || page.startsWith("server-") ||
                    page in setOf("connections","connection-choice") -> "settings"
                else -> state.originPage
            }
            val railDestination=pendingRailPage ?: displayedRailDestination
            val nestedMenuFocus=if(nestedRail&&state.configured) railFocus.getValue(displayedRailDestination) else FocusRequester.Default
            fun enterContent(destination:String):Boolean = when(destination) {
                "search" -> searchFieldFocus
                "settings" -> settingsSectionFocus
                else -> screenFocus
            }.requestFocus(FocusDirection.Right)
            fun openRailContent(destination:String) {
                pendingRailPage=null
                if(page==destination) enterContent(destination)
                else {
                    enterRailPage=destination
                    model.page(destination)
                }
            }
            LaunchedEffect(windowFocused) {
                if(!windowFocused) {
                    pendingRailPage=null
                    enterRailPage=null
                    railArrowHeld=false
                }
            }
            LaunchedEffect(railFocused,pendingRailPage,railArrowHeld) {
                val destination=pendingRailPage ?: return@LaunchedEffect
                if(!railFocused) {
                    pendingRailPage=null
                } else if(!railArrowHeld) {
                    // Let a quick series of presses finish before composing a destination.
                    delay(150)
                    if(pendingRailPage==destination&&railFocused&&!railArrowHeld) {
                        model.page(destination)
                        pendingRailPage=null
                    }
                }
            }
            LaunchedEffect(page,enterRailPage) {
                if(enterRailPage==page) {
                    withFrameNanos {}
                    enterContent(page)
                    enterRailPage=null
                }
            }
            BackHandler(state.page=="home"&&!imeVisible) {exitRequested=true}
            BackHandler(state.page!="home"&&!imeVisible) {model.back()}
            BackHandler(nestedRail&&railFocused&&!imeVisible) {
                nestedContentFocus.requestFocus(FocusDirection.Right)
            }
            BackHandler(tv&&top&&state.configured&&!imeVisible&&(!railFocused||railDestination!="home"||page!="home")) {
                val returnTo=if(railFocused) "home" else page
                pendingRailPage=null
                enterRailPage=null
                railArrowHeld=false
                if(returnTo!=page) model.page(returnTo)
                railFocus.getValue(returnTo).requestFocus()
            }
            val editorOwnsInitialFocus=page=="settings-search"||page=="settings-server"&&!state.config.managed
            LaunchedEffect(screenKey,editorOwnsInitialFocus) {
                if(tv&&!top&&!editorOwnsInitialFocus) {
                    withFrameNanos {}
                    if(!screenFocused&&!screenFocus.requestFocus()) backFocus.requestFocus()
                }
            }
            LaunchedEffect(screenKey,screenFocused,backFocused,railFocused,windowFocused,imeVisible) {
                if(tv&&windowFocused&&!imeVisible&&bodyWasFocused&&!screenFocused&&!backFocused&&!railFocused) {
                    withFrameNanos {}
                    if(!screenFocused&&!backFocused&&!railFocused&&!screenFocus.requestFocus()) {
                        if(top) railFocus[page]?.requestFocus() else backFocus.requestFocus()
                    }
                }
            }
            val showBottomBar=bottomNavigation!=null&&!rail&&top&&state.configured
            val floatingNavigation=showBottomBar&&!imeVisible
            val showTvFeatures = !tv && tvSuggestions && state.config.historyEnabled && !reauthRequired
            val connectedTv = remoteState.target?.takeIf {
                remoteState.connected && remoteState.profileKey == state.config.profileKey
            }
            fun openTvPicker() {
                tvSuggestionDismissed = true
                tvPickerOpen = true
            }
            if (showTvFeatures && tvPickerOpen) {
                TargetSheet(state, model, onDismiss = { tvPickerOpen = false })
            }
            val activeDestination=page.let {
                if(it=="history"||LibrarySection.fromRoute(it)!=null) "library" else it
            }
            val swipeEnabled = !tv && width < 600 && top && state.configured && !imeVisible
            var swipeRequest by remember(page, swipeEnabled) { mutableStateOf<DestinationSwipe?>(null) }
            var swipeArrival by remember { mutableStateOf<DestinationSwipe?>(null) }
            val swipeEntry = remember(page) { swipeArrival?.takeIf { it.destination == page } }
            val swipeOffset = remember(page) { Animatable(-(swipeEntry?.direction ?: 0) * 0.26f) }
            LaunchedEffect(swipeOffset, swipeRequest) {
                swipeArrival = null
                val swipe = swipeRequest
                if (swipe == null) {
                    if (swipeOffset.value != 0f) swipeOffset.animateTo(0f, tween(180, easing = LinearOutSlowInEasing))
                } else {
                    swipeOffset.animateTo(swipe.direction * 0.18f, tween(90, easing = FastOutLinearInEasing))
                    if (model.state.value.page == page) {
                        swipeArrival = swipe
                        model.page(swipe.destination)
                    }
                }
            }
            Scaffold(modifier=updateOfferInput,containerColor=colors.background,snackbarHost={SnackbarHost(snackbar)},bottomBar={
                if(!imeVisible) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (showTvFeatures && connectedTv?.video?.active == true && top && page != "settings" &&
                        LocalConfiguration.current.screenHeightDp >= 400) {
                        RemoteTvControls(
                            remoteState, tvControlsMinimized,
                            onMinimize = { tvControlsMinimized = it },
                            onChoose = ::openTvPicker,
                            onDisconnect = {
                                tvSuggestionDismissed = true
                                dev.mjwatch.playback.RemotePlaybackService.disconnect(context)
                            },
                        )
                    }
                    Box {
                        val bottomInset = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                        if(!showBottomBar) Spacer(Modifier.windowInsetsBottomHeight(bottomInset))
                        bottomNavigation?.invoke(destinations, activeDestination, swipeRequest?.destination, showBottomBar) {
                            model.page(it)
                        }
                    }
                }
            }) {padding->
                val clearance=if(floatingNavigation) padding.calculateBottomPadding() else 0.dp
                val direction=LocalLayoutDirection.current
                val swipeNavigation=if (swipeEnabled) {
                    Modifier.swipeBetweenDestinations(page, activeDestination, direction, WindowInsets.systemGestures) { swipe ->
                        if (model.state.value.page == page) {
                            if (ValueAnimator.areAnimatorsEnabled()) swipeRequest = swipe
                            else model.page(swipe.destination)
                        }
                    }
                } else Modifier
                val screenMotion = when {
                    tv -> Modifier.tvPaneEntrance(screenKey)
                    swipeRequest != null || swipeEntry != null -> Modifier.graphicsLayer {
                        val offset = swipeOffset.value
                        translationX = offset * size.width
                        alpha = 1f - abs(offset)
                    }
                    else -> Modifier.softEntrance(screenKey)
                }
                val screenPadding=if(floatingNavigation) PaddingValues(
                    start=padding.calculateStartPadding(direction), top=padding.calculateTopPadding(),
                    end=padding.calculateEndPadding(direction),
                ) else padding
                Row(Modifier.fillMaxSize().padding(screenPadding).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    if(rail&&state.configured) Column(Modifier.width(if(tv) tvUnit(112f) else 88.dp).fillMaxHeight().background(colors.background).drawBehind {val x=size.width-1f;drawLine(colors.onSurface.copy(alpha=.06f),androidx.compose.ui.geometry.Offset(x,0f),androidx.compose.ui.geometry.Offset(x,size.height),1f)}.padding(top=if(tv) tvUnit(28f) else 24.dp,bottom=24.dp)
                        .then(if(tv) Modifier.onFocusChanged {
                            railFocused=it.hasFocus
                            if(!it.hasFocus) railArrowHeld=false
                        }.focusProperties {
                            onEnter={
                                if(requestedFocusDirection==FocusDirection.Left) {
                                    railFocus[railDestination]?.requestFocus()
                                } else if(nestedRail&&(requestedFocusDirection==FocusDirection.Up||requestedFocusDirection==FocusDirection.Down)) {
                                    cancelFocusChange()
                                }
                            }
                        }.focusGroup() else Modifier),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("MJ",color=colors.primary,fontSize=if(tv) 23.sp else 26.sp,fontWeight=FontWeight.Bold)
                        Spacer(Modifier.height(if(tv) 24.dp else 28.dp))
                        railItems.forEachIndexed {index,d->
                            if(d.id=="settings") Spacer(Modifier.weight(1f))
                            val selected=railDestination==d.id
                            val remoteNavigation=if(tv) Modifier.size(width=tvUnit(96f),height=72.dp)
                                .focusRequester(railFocus.getValue(d.id))
                                .focusProperties {canFocus=top||nestedRail}
                                .onPreviewKeyEvent {event->
                                    val step=when(event.key) {
                                        Key.DirectionUp -> -1
                                        Key.DirectionDown -> 1
                                        else -> 0
                                    }
                                    when {
                                        step!=0 -> {
                                            railArrowHeld=event.type==KeyEventType.KeyDown
                                            if(railArrowHeld) railItems.getOrNull(index+step)?.let {next->
                                                if(railFocus.getValue(next.id).requestFocus()&&top) {
                                                    pendingRailPage=next.id.takeUnless {it==displayedRailDestination}
                                                }
                                            }
                                            true
                                        }
                                        event.key==Key.DirectionRight -> {
                                            if(event.type==KeyEventType.KeyDown&&event.nativeKeyEvent.repeatCount==0) {
                                                if(nestedRail) nestedContentFocus.requestFocus(FocusDirection.Right)
                                                else openRailContent(d.id)
                                            }
                                            true
                                        }
                                        else -> false
                                    }
                                }
                            else Modifier.size(48.dp)
                            RailButton(tv,d.icon,d.title,selected,Modifier.padding(vertical=6.dp).then(remoteNavigation),previewOnFocus=!nestedRail) {
                                if(tv&&(top||nestedRail)) openRailContent(d.id)
                                else if(!tv) model.page(d.id)
                            }
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().imePadding().clipToBounds()
                        .then(swipeNavigation)
                        .then(if(nestedRail&&state.configured) Modifier
                            .onKeyEvent {event->
                                event.key==Key.DirectionLeft&&event.type==KeyEventType.KeyDown&&
                                    (focusManager.moveFocus(FocusDirection.Left)||
                                        nestedMenuFocus.requestFocus())
                            }
                            .focusRequester(nestedContentFocus).focusRestorer().focusGroup() else Modifier)
                        .then(screenMotion)) {
                        if(!(tv&&(cinematic||page=="search"))&&page!="detail"&&page!="preparing"&&!(tv&&page=="settings"&&!state.configured)) {
                            Row(Modifier.fillMaxWidth().heightIn(min=if(tv) 76.dp else 64.dp).padding(horizontal=if(tv) tvUnit(40f) else 20.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                if(!top) IconButton(onClick={editorBack?.invoke() ?: model.back()},modifier=Modifier
                                    .then(if(tv) Modifier.focusRequester(backFocus).onFocusChanged {backFocused=it.isFocused} else Modifier)
                                    .tvFocusRing(tv).background(colors.surface,RoundedCornerShape(24.dp))) {Icon(Icons.Outlined.ArrowBack,appText(R.string.watch_back))}
                                val title=librarySection?.title ?: when(page) {"search"->appText(R.string.watch_search);"library"->appText(R.string.watch_my_library);"history"->appText(R.string.watch_history);"settings"->if(state.configured) appText(R.string.watch_settings) else appText(R.string.watch_connections);"connections"->appText(R.string.watch_connections);"settings-search"->appText(R.string.watch_release_search);"settings-server"->"TorrServer";"settings-catalog"->appText(R.string.watch_catalog);"settings-updates"->appText(R.string.watch_updates);"settings-storage"->appText(R.string.watch_storage_and_cache);"settings-backdrop"->appText(R.string.watch_video_backdrop);"settings-device"->appText(R.string.watch_device_settings);"files"->if(selectingEpisodes) appText(R.string.watch_choose_an_episode) else appText(R.string.watch_choose_a_file);"preparing"->appText(R.string.watch_preparing);"releases"->appText(R.string.watch_choose_a_release);else->""}
                                val libraryOverview=page=="library"
                                if(page=="home") Box(Modifier.weight(1f)) {Wordmark()} else Text(title,
                                    style=if(libraryOverview) MaterialTheme.typography.headlineLarge else LocalTextStyle.current,
                                    fontSize=when {tv->30.sp;libraryOverview->34.sp;else->24.sp},
                                    fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                                if(page=="home") HomeServerButton(state,model,tv)
                                else if(libraryOverview) LibraryHeaderActions(model, width>=360&&LocalDensity.current.fontScale<1.5f, tv) {
                                    backFocused=it
                                }
                                else if(state.config.demo&&page!="settings"&&page!="connections"&&!page.startsWith("settings-")) Badge(appText(R.string.watch_demo),accent=true)
                            }
                        }
                        val inset=if(tv) tvUnit(40f) else 20.dp
                        if (showTvFeatures && page == "home") {
                            RemoteTvSuggestion(
                                state.config, model.secrets,
                                active = startupSettled && windowFocused && !imeVisible && !exitRequested &&
                                    !updateDialogVisible && state.legacyHistoryRecords == 0 &&
                                    remoteState.conflict == null && snackbar.currentSnackbarData == null &&
                                    suggestedConnection == null && connectedTv == null && !remoteState.busy && !tvSuggestionFailed &&
                                    !tvSuggestionDismissed,
                                onConnect = { device ->
                                    tvSuggestionDismissed = true
                                    suggestedConnection = device.id to remoteState
                                    dev.mjwatch.playback.RemotePlaybackService.connect(context, device.id, device.name)
                                },
                                onChoose = ::openTvPicker,
                                onDismiss = { tvSuggestionDismissed = true },
                            )
                            if (suggestedConnection != null || remoteState.busy && !remoteState.connected) {
                                Text(
                                    appText(R.string.watch_connecting_to_tv),
                                    modifier = Modifier.padding(horizontal = inset, vertical = 8.dp)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            } else if (connectedTv != null && !connectedTv.video.active) {
                                TextButton(onClick = ::openTvPicker, modifier = Modifier.padding(horizontal = inset)) {
                                    Icon(Icons.Outlined.Tv, null, Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(appText(R.string.watch_connected_to_1, connectedTv.name))
                                }
                            }
                        }
                        if(state.config.historyEnabled&&reauthRequired&&
                            (top||page in setOf("settings-server","server-overview","managed-account"))) {
                            Surface(
                                Modifier.fillMaxWidth().padding(horizontal=inset,vertical=8.dp),
                                shape=MaterialTheme.shapes.medium,color=colors.errorContainer,
                            ) {
                                Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
                                    Text(appText(R.string.watch_session_expired),style=MaterialTheme.typography.titleMedium,
                                        modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                                    Text(appText(R.string.watch_sync_is_paused),style=MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick={model.page("managed-login")},modifier=Modifier.tvFocusRing(tv)) {Text(appText(R.string.watch_sign_in_again))}
                                }
                            }
                        }
                        val edge=page in setOf("home","detail")||page=="releases"&&!tv||page=="settings"&&!state.configured&&!tv
                        Box(
                            Modifier.weight(1f).fillMaxWidth()
                                .then(if(tv) Modifier.testTag("tv-screen-content").focusRequester(screenFocus).onFocusChanged {
                                    screenFocused=it.hasFocus
                                    if(it.hasFocus) bodyWasFocused=true
                                }.then(if(nestedRail) Modifier.focusRestorer() else Modifier).focusGroup() else Modifier)
                                .then(if(edge) Modifier else Modifier.padding(horizontal=inset))
                                .then(if(releaseSheet || movieConfirmation) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier),
                        ) {
                            val bounded=if(tv) page=="settings-search"||page=="settings-server"&&!state.config.managed
                                else page in setOf("settings","connections","settings-search","settings-server","settings-catalog","settings-updates","settings-storage","settings-backdrop","settings-device","invitation-register","managed-account","managed-devices","managed-pairing","preparing","files","releases")&&!(page=="settings-server"&&state.config.managed)
                            BoundedPane(bounded,maxWidth=if(tv) tvUnit(720f) else if(page=="releases"||page=="files") 840.dp else 640.dp) {
                            CompositionLocalProvider(LocalFloatingNavigationClearance provides clearance) {
                            if(page=="preparing") PreparingScreen(state.copy(busy=state.busy||handingOff),model,tv)
                            saved.SaveableStateProvider(routeKey) {
                                when(route) {
                                    "invitation-register"->InvitationScreen(model,tv)
                                    "home"->HomeScreen(state,currentLibrary,model,tv,!railFocused)
                                    "settings" -> if (state.configured) {
                                        CompositionLocalProvider(LocalWatchPreferences provides preferences) {
                                            SettingsOverview(state,model,tv,settingsSectionFocus,onExit={exitRequested=true})
                                        }
                                    } else ServerScreen(state.copy(page="connection-choice"),model,tv,onBack={if(tv) exitRequested=true else model.back()},registerBack={editorBack=it})
                                    "managed-account","managed-devices","managed-pairing"->AccountScreen(state,model,tv,scanQr)
                                    "settings-device"->DeviceSettings(model,tv)
                                    "settings-storage"->StorageSettings(model)
                                    "settings-backdrop"->VideoBackdropSettings(tv)
                                    "server-users","server-user","server-user-create","server-user-invite","server-user-devices"->UsersScreen(state,model,tv)
                                    "connection-choice","managed-login","server-overview","server-resources","server-tmdb","server-history","server-retention","server-torr","server-prowlarr","server-install","server-maintenance","server-update","server-migration"->ServerScreen(state,model,tv,onBack={
                                        if(tv&&!state.configured&&page=="connection-choice") exitRequested=true else model.back()
                                    },registerBack={editorBack=it})
                                    "connections"->SettingsScreen(state,model,tv,registerBack={editorBack=it})
                                    "settings-search"->SettingsScreen(state,model,tv,showIntro=false,section="search",registerBack={editorBack=it})
                                    "settings-server"->if(state.config.managed) ServerScreen(state.copy(page="server-overview"),model,tv,registerBack={editorBack=it}) else SettingsScreen(state,model,tv,showIntro=false,section="server",registerBack={editorBack=it})
                                    "settings-catalog"->if(state.config.managed) Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(20.dp)){SettingsCard(appText(R.string.watch_catalog_and_artwork),Icons.Outlined.Movie,tv){SettingsHint(appText(R.string.watch_the_tmdb_catalog_uses_your_mjwatch_server));Action(appText(R.string.watch_check_catalog),tv,Modifier.fillMaxWidth(),loading=state.catalogBusy){model.refreshCatalog(true)};OperationMessage(state.catalogMessage);SettingsActionRow(Icons.Outlined.ManageAccounts,appText(R.string.watch_account_and_server),appText(R.string.watch_manage_connection),tv){model.page("managed-account")}}} else SettingsScreen(state,model,tv,showIntro=false,section="catalog",registerBack={editorBack=it})
                                    "settings-updates"->LazyColumn(Modifier.testTag("settings-list"),contentPadding=PaddingValues(vertical=16.dp)) {item {UpdateSection(model.updates,tv)}}
                                    "search"->BoundedPane(!tv,maxWidth=840.dp) {SearchScreen(state,model,tv,searchScroll,searchFieldFocus,!railFocused)}
                                    "library"->LibraryOverview(state,currentLibrary,model,tv,!railFocused)
                                    "history"->LibraryScreen(state,currentLibrary,model,tv,!railFocused,
                                        tab=LibrarySection.History)
                                    "detail"->DetailScreen(state.copy(page=page),library,progress,model,tv,menuFocus=nestedMenuFocus)
                                    "releases"->ReleasesScreen(state,model,tv,menuFocus=nestedMenuFocus)
                                    "files"->FilesScreen(state,model,tv,indexedFiles,selectingEpisodes,handingOff,awaitingRemote)
                                    "preparing"->Unit
                                    else->if(librarySection!=null) BoundedPane(!tv, maxWidth = if (librarySection == LibrarySection.WatchLater) 1200.dp else 640.dp) {
                                        LibraryScreen(state,currentLibrary,model,tv,!railFocused,librarySection)
                                    }
                                }
                            }
                            }
                            }
                            androidx.compose.animation.AnimatedVisibility(
                                visible=state.busy&&(page=="home"||libraryPage),
                                modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=clearance).padding(12.dp),
                                enter=fadeIn(tween(150)),
                                exit=fadeOut(tween(100)),
                            ) {
                                Surface(shape=MaterialTheme.shapes.medium) {
                                    ContentSkeleton(appText(R.string.watch_opening_details), Modifier.width(280.dp).padding(20.dp)) {
                                        SkeletonBlock(Modifier.fillMaxWidth(.85f).height(16.dp))
                                        SkeletonBlock(Modifier.fillMaxWidth(.55f).height(10.dp))
                                    }
                                }
                            }
                        }
                        if (movieConfirmation) {
                            FilesScreen(state, model, tv = false, indexed = indexedFiles, selectingEpisodes = false,
                                handingOff = false, awaitingRemote = false, confirmationOnly = true)
                        }
                        if(releaseSheet) saved.SaveableStateProvider(releaseKey) {
                            ModalBottomSheet(
                                onDismissRequest={model.back()},
                                sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
                                containerColor=colors.background,
                                dragHandle={BottomSheetDefaults.DragHandle()},
                            ) {
                                Box(Modifier.fillMaxWidth().fillMaxHeight(if(LocalConfiguration.current.fontScale>=1.5f) 1f else .88f).navigationBarsPadding().padding(horizontal=20.dp)) {
                                    ReleasesScreen(state,model,false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }}
}

@Composable private fun Heading(text:String) {Text(text,fontSize=26.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics {heading()})}
@Composable internal fun Action(text:String,tv:Boolean,modifier:Modifier=Modifier,enabled:Boolean=true,secondary:Boolean=false,icon:ImageVector?=null,loading:Boolean=false,pill:Boolean=false,trailingIcon:ImageVector?=null,onClick:()->Unit) {
    if(tv) {TvActionButton(text,modifier,enabled,secondary,icon,loading,onClick=onClick);return}
    val colors=MaterialTheme.colorScheme
    val shape=if(pill)RoundedCornerShape(50) else MaterialTheme.shapes.medium
    val content:@Composable ()->Unit={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        val contentColor=LocalContentColor.current
        if(loading) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {},color=contentColor,strokeWidth=2.dp) else if(icon!=null) Icon(icon,null,Modifier.size(20.dp),tint=contentColor)
        Text(text,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.Medium,color=contentColor,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f,fill=false))
        if(trailingIcon!=null) Icon(trailingIcon,null,Modifier.size(20.dp),tint=contentColor)
    }}
    Button(
        onClick=onClick,enabled=enabled&&!loading,shape=shape,
        modifier=(if(LocalConfiguration.current.screenWidthDp>=600) Modifier.widthIn(max=320.dp) else Modifier)
            .then(modifier).semantics {
                if(loading) {stateDescription=appText(R.string.watch_in_progress);progressBarRangeInfo=ProgressBarRangeInfo.Indeterminate}
            }.heightIn(min=if(secondary) 48.dp else 52.dp).tvFocusRing(true,shape),
        colors=ButtonDefaults.buttonColors(
            containerColor=if(secondary) colors.surface else colors.primary,
            contentColor=if(secondary) colors.onSurface else colors.onPrimary,
        ),
        contentPadding=PaddingValues(horizontal=when {
            trailingIcon!=null -> 12.dp
            secondary -> 20.dp
            else -> 24.dp
        },vertical=12.dp),
    ) {content()}
}
@Composable internal fun Empty(title:String,body:String,tv:Boolean,action:String=appText(R.string.watch_open_search),onClick:()->Unit) {
    val short=!tv&&LocalConfiguration.current.screenHeightDp<480
    Column(Modifier.fillMaxWidth().padding(vertical=if(short) 8.dp else 36.dp),verticalArrangement=Arrangement.spacedBy(if(short) 12.dp else 20.dp)) {
        if(!short) Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.surface,RoundedCornerShape(22.dp)),contentAlignment=Alignment.Center) {Icon(Icons.Outlined.SearchOff,null,Modifier.size(36.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)}
        Heading(title);Text(body,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=16.sp,lineHeight=24.sp)
        Action(action,tv,if(tv) Modifier else Modifier.fillMaxWidth(),icon=Icons.Outlined.Search,onClick=onClick)
    }
}

@Composable
internal fun EmptyStateHint(title: String, message: String, icon: ImageVector) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(20.dp)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(44.dp).background(colors.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.onPrimaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun SearchStartHint(message: String) {
    val colors = MaterialTheme.colorScheme
    val centered = androidx.compose.ui.text.style.TextAlign.Center
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainerLow, RoundedCornerShape(24.dp))
            .testTag("search-start-hint").padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.padding(bottom = 8.dp).size(80.dp).background(colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Search, null, Modifier.size(36.dp), tint = colors.onPrimaryContainer)
        }
        Text(appText(R.string.watch_find_movie_or_series), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge, textAlign = centered)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = centered)
    }
}

private val releaseCodecBadge = Regex("""(?i)(?<![\p{L}\p{N}])(?:AVC|HEVC|H[ .]?26[45]|x26[45]|AV1)(?![\p{L}\p{N}])""")
private val releaseHdrBadge = Regex("""(?i)(?<![\p{L}\p{N}])(?:HDR10\+?|HDR|SDR)(?![\p{L}\p{N}])""")

@Composable private fun ReleaseCard(release:Release,tv:Boolean,focus:Boolean=false,selected:Boolean=false,
    menuFocus:FocusRequester=FocusRequester.Default,onLongClick:(()->Unit)?=null,
    speedCheck:ReleaseSpeedCheck?=null,onClick:()->Unit) {
    val requester=remember {FocusRequester()}
    LaunchedEffect(focus) {if(tv&&focus) {withFrameNanos {};requester.requestFocus()}}
    val speedFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val inset = if (tv) 18.dp else 16.dp
    val check = speedCheck?.takeIf { release.magnet != null || release.download != null }
    val speed = check?.speed(release)
    Box(Modifier.fillMaxWidth()) {
        NativeCard(tv, Modifier.fillMaxWidth().focusRequester(requester).testTag("release-card-${release.id}")
            .then(if (tv) Modifier.focusProperties {
                if (menuFocus != FocusRequester.Default) left = menuFocus
                if (check != null) right = speedFocus
            } else Modifier), selected, onLongClick, onClick) {
            Column(Modifier.fillMaxWidth().padding(
                    start = inset, top = inset, end = if (check != null) 64.dp else inset, bottom = inset,
                ),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(release.title,fontSize=if(tv) 17.sp else 16.sp,lineHeight=22.sp,fontWeight=FontWeight.Bold)
                val codec = releaseCodecBadge.find(release.title)?.value
                val hdr = releaseHdrBadge.find(release.title)?.value
                val quality = release.resolution.takeUnless { it == "Не указано" }
                val showSeeds = tv || release.seeds != null
                if (quality != null || showSeeds || speed != null || codec != null || hdr != null || release.size != null || release.source.isNotBlank()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (quality != null) {
                            val mark = when (quality) {
                                "480p" -> "SD"
                                "720p" -> "HD"
                                "1080p" -> "FHD"
                                "1440p" -> "QHD"
                                "2160p" -> "4K"
                                "4320p" -> "8K"
                                else -> quality
                            }
                            Badge(mark,onCard=true,spokenLabel=appText(R.string.watch_resolution_1, quality),outlined=true)
                        }
                        if (showSeeds) {
                            val seeds = release.seeds
                            Badge(seeds?.toString() ?: "—",
                                accent = (seeds ?: 0) > 0, warning = seeds == 0, onCard = true,
                                icon = Icons.Outlined.ArrowUpward,
                                spokenLabel = seeds?.let { appText(R.string.watch_seeders_1, it) } ?: appText(R.string.watch_seeder_count_unknown))
                        }
                        if (speed != null) ReleaseSpeedBadge(speed)
                        codec?.let { Badge(it.uppercase(),onCard=true) }
                        hdr?.let { Badge(it.uppercase(),onCard=true) }
                        release.size?.let { Badge(sizeLabel(it),onCard=true) }
                        if (release.source.isNotBlank()) {
                            Text(release.source,fontSize=if(tv) 16.sp else 13.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (check != null) {
            val checking = check.pending(release)
            val failed = check.failed(release)
            val label = appText(when {
                checking -> R.string.watch_measuring_release_speed
                failed -> R.string.watch_retry_release_speed
                else -> R.string.watch_check_release_speed
            })
            val navigation = if (tv) Modifier.focusRequester(speedFocus)
                .focusProperties { left = requester }
                .onPreviewKeyEvent { event ->
                    val direction = when (event.key) {
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionDown -> FocusDirection.Down
                        else -> null
                    }
                    if (direction == null || event.type != KeyEventType.KeyDown) false
                    else {
                        // Start vertical navigation from the full card, not the speed-button column.
                        if (requester.requestFocus()) focusManager.moveFocus(direction)
                        true
                    }
                } else Modifier
            IconButton(
                onClick = { check.start(release) },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)
                    .size(48.dp).then(navigation).tvFocusRing(tv)
                    .testTag("release-speed-${release.id}").semantics {
                        contentDescription = label
                        liveRegion = LiveRegionMode.Polite
                    },
            ) {
                if (checking) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                else Icon(
                    if (failed) Icons.Outlined.Refresh else Icons.Outlined.Speed,
                    contentDescription = null,
                    tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
@Composable private fun TvHomeScreen(s:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,allowAutoFocus:Boolean) {
    val entries=library?.titles.orEmpty()
    var featured by rememberSaveable(s.catalogSection) {mutableStateOf<String?>(null)}
    var lastCard by rememberSaveable(s.catalogSection) {mutableStateOf<String?>(null)}
    val restoreCard=remember(s.catalogSection) {lastCard.takeIf {allowAutoFocus}}
    val restoreDemoCard=remember(s.catalogSection) {s.focusKey.takeIf {allowAutoFocus}}
    val hero=s.catalog.firstOrNull {it.id==featured} ?: entries.firstOrNull {it.metadata?.id==featured}?.metadata ?: s.catalog.firstOrNull()
    val continuing=remember(library) {entries.filter {it.isContinuing(library?.continuingTitleKeys.orEmpty())}}
    val inset=tvUnit(40f)
    val hasCategories=s.config.metadataProvider=="tmdb"||s.config.demo
    val tabsFocus=remember {FocusRequester()}
    val shelfFocus=remember {FocusRequester()}
    var lastShelfFocus by remember(s.catalogSection) {mutableStateOf<FocusRequester?>(null)}
    val trackShelfFocus:(FocusRequester,Boolean)->Unit=remember(s.catalogSection) {{target,focused->
        if(focused)lastShelfFocus=target else if(lastShelfFocus===target)lastShelfFocus=null
    }}
    var started by remember {mutableStateOf(false)}
    val hasCards=continuing.isNotEmpty()||s.catalog.isNotEmpty()||s.config.demo
    LaunchedEffect(hasCards,allowAutoFocus) {
        if(!allowAutoFocus) started=true
        if(hasCards&&!started) {
            delay(100)
            started=true
            if(lastCard==null) shelfFocus.requestFocus()
        }
    }
    val rows=buildList {
        if(continuing.isNotEmpty())add("continue")
        if(s.catalog.isNotEmpty()||!s.config.demo)add("catalog")
        if(s.config.demo)add("demo")
        if(s.catalogMessage.isNotBlank()&&s.catalog.isNotEmpty()&&!s.config.demo)add("message")
        add("updates")
    }
    WatchTheme(if(hero!=null||s.config.demo) "dark" else s.config.theme) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if(hero!=null||s.config.demo) {
                Crossfade(targetState=hero,animationSpec=tween(220),label="Featured backdrop") {featuredTitle->
                    Artwork(featuredTitle,s.config,Modifier.fillMaxSize(),backdrop=true,demo=featuredTitle==null&&s.config.demo)
                }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha=.5f)))
                ArtScrim(Modifier.fillMaxSize(),true);ArtScrim(Modifier.fillMaxSize())
            }
            Column(Modifier.fillMaxSize()) {
                if(s.config.metadataProvider=="tmdb"||s.config.demo) Row(
                    Modifier.fillMaxWidth().testTag("home-categories").background(MaterialTheme.colorScheme.background.copy(alpha=.94f))
                        .padding(horizontal=inset,vertical=8.dp)
                        .focusProperties {down=lastShelfFocus ?: shelfFocus}.focusRestorer().focusGroup(),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.weight(1f)) {WatchTabs(CatalogSection.entries.map {it.label},s.catalogSection.label,true,selectedFocus=tabsFocus) {label->model.catalogSection(CatalogSection.entries.first {it.label==label})}}
                    if(s.config.demo)Badge(appText(R.string.watch_demo),true)
                }
                CompositionLocalProvider(LocalTvShelfFocus provides trackShelfFocus) {
                    val shelfMotion=Modifier.tvPaneEntrance(s.catalogSection)
                    key(s.catalogSection) {TvHomeShelves(rows,shelfFocus,shelfMotion.weight(1f)) {row->when(row) {
                        "continue"->{
                            Box(Modifier.padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_keep_watching))}
                            TvCarousel(inset,14.dp,up=if(hasCategories)tabsFocus else null) {items(continuing,key={it.key}) {e->
                                Box(Modifier.width(tvUnit(512f))) {LibraryCard(e,library?.latestProgress.orEmpty(),s,model,true,
                                    restoreFocus=restoreCard=="library:${e.key}",onFocus={lastCard="library:${e.key}";e.metadata?.let {featured=it.id}})}
                            }}
                        }
                        "catalog" -> LoadingLayout(s.catalog.isEmpty() && s.catalogBusy, gap = 8.dp) {
                            if (s.catalog.isNotEmpty()) {
                                Box(Modifier.padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_your_collections))}
                                val cardWidth = tvUnit(200f)
                                TvCarousel(inset,up=if(continuing.isEmpty()&&hasCategories)tabsFocus else null) {items(s.catalog,key={it.id}) {m->
                                    Box(Modifier.width(cardWidth)) {
                                        MetadataCard(m,s.config,true,restoreCard=="metadata:${m.id}",onFocus={lastCard="metadata:${m.id}";featured=m.id}) {model.metadata(m)}
                                    }
                                }}
                            } else Box(Modifier.padding(horizontal=inset)) {
                                when {
                                    s.catalogBusy -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SectionTitle(appText(R.string.watch_your_collections))
                                        MediaSkeleton(appText(R.string.watch_loading_catalog), columns = 5)
                                    }
                                    s.config.metadataProvider!="tmdb"->Empty(appText(R.string.watch_movies_on_your_screen),appText(R.string.watch_search_for_a_release_by_title_enable),true,appText(R.string.watch_release_search)) {model.page("search")}
                                    else->Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                        Heading(if(s.catalogMessage.isNotBlank())appText(R.string.watch_could_not_load_this_section) else appText(R.string.watch_this_section_is_empty))
                                        Text(appText(R.string.watch_1_is_unavailable_refresh_the_catalog_or, s.catalogSection.label))
                                        Action(appText(R.string.watch_refresh_section),true){model.refreshCatalog(true)}
                                        Action(appText(R.string.watch_search),true,secondary=true){model.page("search")}
                                    }
                                }
                            }
                        }
                        "demo"->{
                            Box(Modifier.padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_demo_releases))}
                            TvCarousel(inset) {items(DemoReleases.items,key={it.id}) {r->Box(Modifier.width(tvUnit(360f))) {ReleaseCard(r,true,restoreDemoCard==r.id) {model.open(r)}}}}
                        }
                        "message"->Text(s.catalogMessage,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(horizontal=inset))
                        "updates"->Box(Modifier.padding(horizontal=inset)) {UpdateSection(model.updates,true,compact=true)}
                    }}}
                }
            }
        }}
    }
}

private fun LibraryTitle.isContinuing(continuing:Set<String>) = entry.openedAt>0&&key in continuing

@Composable private fun HomeScreen(s:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,tv:Boolean,allowAutoFocus:Boolean) {
    if(tv) {TvHomeScreen(s,library,model,allowAutoFocus);return}
    val entries=library?.titles.orEmpty()
    val continuing=remember(library) {entries.filter {it.isContinuing(library?.continuingTitleKeys.orEmpty())}}
    val category=s.catalogSection.label;var featured by rememberSaveable(s.catalogSection) {mutableStateOf<String?>(null)}
    val catalogue=s.catalog
    val hero=catalogue.firstOrNull {it.id==featured} ?: entries.firstOrNull {it.metadata?.id==featured}?.metadata ?: catalogue.firstOrNull()
    val cinematic=hero!=null||s.config.demo
    val inset=20.dp
    WatchTheme(s.config.theme) {CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val resumeGap = 12.dp
        val resumeWidth = maxWidth - inset * 2
        val resumeColumns = when {
            resumeWidth >= 244.dp * fontScale * 3 + resumeGap * 2 -> 3
            continuing.size == 2 && resumeWidth >= 244.dp * fontScale * 2 + resumeGap -> 2
            else -> 1
        }
        val columns=if(maxWidth>=680.dp) 2 else 1
        val catalogueCardWidth = ((maxWidth - inset - 28.dp) / 2).coerceIn(120.dp, 200.dp)
        Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).testTag("home-list"),state=rememberLazyListState(),verticalArrangement=Arrangement.spacedBy(16.dp),contentPadding=PaddingValues(bottom=24.dp+LocalFloatingNavigationClearance.current)) {
            if(s.config.metadataProvider=="tmdb"||s.config.demo) item(key = "home-featured") {
                    Column(Modifier.padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {CatalogSection.entries.forEach {section->Pill(section.label,s.catalogSection==section) {model.catalogSection(section)}}}
                        LoadingLayout(loading = !cinematic && s.catalogBusy, modifier = Modifier.testTag("home-featured-content")) {
                            if (cinematic) {
                                val compact=LocalConfiguration.current.screenHeightDp<480
                                val background=MaterialTheme.colorScheme.background
                                var captionHeight by remember {mutableIntStateOf(0)}
                                var actionHeight by remember {mutableIntStateOf(0)}
                                val blurHeight=actionHeight+with(LocalDensity.current) {24.dp.roundToPx()}
                                Box(
                                    Modifier.fillMaxWidth().heightIn(min=if(compact) 226.dp else 296.dp)
                                        .clip(RoundedCornerShape(topStart=20.dp,topEnd=20.dp)),
                                ) {
                                    Crossfade(
                                        targetState = hero,
                                        modifier = Modifier.matchParentSize().blurPosterCaption(blurHeight),
                                        animationSpec = tween(240),
                                        label = "Featured backdrop",
                                    ) { featuredTitle ->
                                        Artwork(featuredTitle, s.config, Modifier.fillMaxSize(),
                                            backdrop = true, demo = featuredTitle == null && s.config.demo)
                                    }
                                    Box(Modifier.matchParentSize().drawWithCache {
                                        val shadeEnd=(size.height-captionHeight+20.dp.toPx()).coerceIn(1f,size.height)
                                        val shade=Brush.verticalGradient(
                                            colors=listOf(Color.Transparent,Color(0xCC10141E)),
                                            startY=(shadeEnd-60.dp.toPx()).coerceAtLeast(0f),endY=shadeEnd,
                                        )
                                        val fade=Brush.verticalGradient(
                                            0f to Color.Transparent,.46f to background.copy(alpha=.30f),1f to background,
                                            startY=(size.height-actionHeight-45.dp.toPx()).coerceAtLeast(0f),
                                            endY=(size.height-10.dp.toPx()).coerceAtLeast(1f),
                                        )
                                        onDrawBehind {drawRect(shade);drawRect(fade)}
                                    })
                                    Column(
                                        Modifier.align(Alignment.BottomStart).widthIn(max=640.dp).fillMaxWidth()
                                            .onSizeChanged {captionHeight=it.height}
                                            .padding(start=16.dp,end=16.dp,top=14.dp,bottom=8.dp),
                                        verticalArrangement=Arrangement.spacedBy(4.dp),
                                    ) {
                                        val metadataInk=Color(0xFFE5E8EE)
                                        Text(if(s.config.demo) appText(R.string.watch_demo_2) else appText(R.string.watch_featured),
                                            fontSize=11.sp,letterSpacing=1.sp,color=metadataInk)
                                        Text(hero?.title ?: appText(R.string.watch_quiet_orbit),
                                            fontSize=30.sp,lineHeight=34.sp,fontWeight=FontWeight.Bold,color=Color.White)
                                        Text(hero?.let {"${it.year ?: appText(R.string.watch_year_unknown)} · ${titleKind(it)}"} ?: appText(R.string.watch_local_demo_video),
                                            fontSize=13.sp,color=metadataInk)
                                        Action(
                                            if(hero?.kind=="tv") appText(R.string.watch_about_the_series) else appText(R.string.watch_about_the_movie),false,
                                            Modifier.fillMaxWidth().padding(top=6.dp).onSizeChanged {actionHeight=it.height}
                                                .testTag("hero-open"),
                                            icon=Icons.Outlined.PlayArrow,pill=true,
                                        ) {
                                            if(hero!=null) model.metadata(hero,"hero:${hero.id}")
                                            else model.open(DemoReleases.items.first(),"hero:${DemoReleases.items.first().id}")
                                        }
                                    }
                                }
                            } else if (s.catalogBusy) {
                                ContentSkeleton(appText(R.string.watch_loading_catalog)) {
                                    val height = if (LocalConfiguration.current.screenHeightDp < 480) 226.dp else 296.dp
                                    Box(Modifier.fillMaxWidth().height(height)) {
                                        SkeletonBlock(Modifier.matchParentSize(), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                                        Column(
                                            Modifier.align(Alignment.BottomStart).widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            SkeletonBlock(Modifier.fillMaxWidth(.64f).height(24.dp), highlight = true)
                                            SkeletonBlock(Modifier.fillMaxWidth(.38f).height(10.dp), highlight = true)
                                            SkeletonBlock(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(50), highlight = true)
                                        }
                                    }
                                }
                            } else {
                                Column(Modifier.padding(horizontal=4.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                    Heading(if(s.catalogMessage.isNotBlank())appText(R.string.watch_could_not_load_this_section) else appText(R.string.watch_this_section_is_empty))
                                    Text(appText(R.string.watch_1_is_unavailable_refresh_the_catalog_or, category))
                                    Action(appText(R.string.watch_refresh_section),tv){model.refreshCatalog(true)}
                                    Action(appText(R.string.watch_search),tv,secondary=true){model.page("search")}
                                }
                            }
                        }
                    }
            }
            if(!cinematic&&s.config.metadataProvider!="tmdb") item {Box(Modifier.padding(horizontal=inset)) {Empty(appText(R.string.watch_movies_on_your_screen),appText(R.string.watch_search_for_a_release_by_title_enable),tv,appText(R.string.watch_release_search)) {model.page("search")}}}
            if(continuing.isNotEmpty()) {
                item {Box(Modifier.padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_continue), appText(R.string.watch_continue_see_all)) { model.page(LibrarySection.Continue.route) }}}
                items(continuing.take(3).chunked(resumeColumns),key={"continue:${it.first().entry.id}"}) {row->
                    LibraryPreviewRow(row, resumeColumns, resumeGap, Modifier.padding(horizontal=inset)) { item ->
                        key(item.key) {
                            LibraryCard(item,library?.latestProgress.orEmpty(),s,model,false,
                                compact=resumeColumns>1,resumeArtHeight=88.dp.takeIf {resumeColumns>1})
                        }
                    }
                }
            }
            if(catalogue.isNotEmpty()) {
                item(key = "home-collections-heading") {Box(loadingItem().padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_your_collections))}}
                item(key = "home-collections") {
                    LazyRow(modifier = loadingItem(), contentPadding=PaddingValues(horizontal=inset),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(catalogue,key={it.id}) {m ->
                            Box(Modifier.width(catalogueCardWidth)) {
                                MetadataCard(m,s.config,false,onFocus={featured=m.id}) {model.metadata(m)}
                            }
                        }
                    }
                }
            }
            if(s.config.demo) {
                item {Box(Modifier.padding(horizontal=inset)) {SectionTitle(appText(R.string.watch_demo_releases))}}
                items(DemoReleases.items.chunked(columns),key={it.first().id}) {row->
                    Row(Modifier.padding(horizontal=inset),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                        row.forEach {r->Box(Modifier.weight(1f)) {ReleaseCard(r,tv,s.focusKey==r.id) {model.open(r)}}}
                        repeat(columns-row.size) {Spacer(Modifier.weight(1f))}
                    }
                }
            }
            if(s.catalogMessage.isNotBlank()&&!s.config.demo) item {Text(s.catalogMessage,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(horizontal=inset))}
            item {Box(Modifier.padding(horizontal=inset)) {UpdateSection(model.updates,tv,compact=true)}}
        }
        }
    }
}}}
private fun releasePageFooter(cursor:String?) = "release-page-footer/${cursor.orEmpty()}"

@Composable private fun LoadReleasePageOnScroll(
    listState:LazyListState,cursor:String?,releases:List<Release>,enabled:Boolean,load:()->Unit
) {
    val action by rememberUpdatedState(load)
    val nearEnd=remember(releases,cursor) {
        releases.takeLast(5).mapTo(mutableSetOf<Any>()) {it.id}.apply {add(releasePageFooter(cursor))}
    }
    LaunchedEffect(listState,cursor,enabled,nearEnd) {
        if(cursor!=null&&enabled) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any {it.key in nearEnd} }.first {it}
            action()
        }
    }
}

@Composable private fun ReleasePageAction(s:WatchState,tv:Boolean,load:()->Unit,retry:()->Unit) {
    when {
        s.more&&s.failures.isNotEmpty()&&!s.loadingMore -> Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(s.failures.joinToString("\n"),color=MaterialTheme.colorScheme.error)
            Action(appText(R.string.watch_retry_search),tv,secondary=true,onClick=retry)
        }
        s.nextReleaseCursor!=null -> Box(Modifier.fillMaxWidth().heightIn(min=48.dp)) {
            if(s.loadingMore) LoadingIndicator(appText(R.string.watch_loading_releases))
        }
        s.loadingMore -> LoadingIndicator(appText(R.string.watch_loading_releases))
        else -> Action(appText(R.string.watch_load_more),tv,secondary=true,onClick=load)
    }
}

@Composable private fun SearchScreen(
    s:WatchState,model:WatchModel,tv:Boolean,listState:LazyListState,
    fieldFocus:FocusRequester,allowAutoFocus:Boolean,
) {
    val keyboard=LocalSoftwareKeyboardController.current
    val resultsFocus=remember {FocusRequester()}
    val clearFocus=remember {FocusRequester()}
    val voiceFocus=remember {FocusRequester()}
    val imeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
    var fieldFocused by remember {mutableStateOf(false)}
    var submitQuery by remember {mutableStateOf<String?>(null)}
    var lastQuery by rememberSaveable {mutableStateOf("")}
    LaunchedEffect(s.query) {
        if(tv&&s.query!=lastQuery) {
            listState.scrollToItem(0)
            lastQuery=s.query
        }
    }
    LaunchedEffect(submitQuery,s.query,s.busy,imeVisible,fieldFocused) {
        if(submitQuery==null) return@LaunchedEffect
        if(submitQuery!=s.query||!fieldFocused) submitQuery=null
        else if(!s.busy&&!imeVisible) {
            withFrameNanos {}
            if(fieldFocused) resultsFocus.requestFocus()
            submitQuery=null
        }
    }
    val restoreResult=remember {allowAutoFocus}
    var releasesTab by rememberSaveable {mutableStateOf(false)}
    val catalogTabLabel=appText(R.string.watch_catalog)
    val releasesTabLabel=appText(R.string.watch_releases)
    val rawSearch=s.config.releaseSearchMode==ReleaseSearchMode.Raw
    val awaitingQuery=s.query.trim().length < if (rawSearch) 1 else 2
    val catalogPending = !awaitingQuery && s.config.metadataProvider == "tmdb" && s.busy && s.metadata.isEmpty()
    val showReleases = releasesTab || !catalogPending && s.metadata.isEmpty()
    val speedCheck = if (showReleases && !s.config.demo) rememberReleaseSpeedCheck(model, s.config, s.query) else null
    LoadReleasePageOnScroll(listState,s.nextReleaseCursor,s.results,
        showReleases&&!s.busy&&!s.loadingMore&&s.failures.isEmpty()) {model.loadMore()}
    val context=LocalContext.current
    val voice=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {result -> if(result.resultCode==android.app.Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(model::search)}
    val voiceAvailable=remember {context.packageManager.resolveActivity(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),0)!=null}
    BoxWithConstraints(Modifier.fillMaxSize().testTag("search-viewport")) {
    val posterColumns=if(tv) 4 else (maxWidth/180.dp).toInt().coerceIn(2,6)
    val posterRows=remember(s.metadata,posterColumns) {s.metadata.chunked(posterColumns)}
    Column(Modifier.fillMaxSize().padding(top=if(tv) 24.dp else 0.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    NavigationTextField(value=s.query,onValueChange=model::search,label={Text(appText(R.string.watch_movie_or_release_title))},leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={Row {if(s.query.isNotEmpty()) IconButton(modifier=Modifier.focusRequester(clearFocus).then(if(tv) Modifier.focusProperties {left=fieldFocus;right=if(voiceAvailable) voiceFocus else FocusRequester.Default} else Modifier).tvFocusRing(tv),onClick={model.search("");if(tv)fieldFocus.requestFocus()}) {Icon(Icons.Outlined.Close,appText(R.string.watch_clear_search))};if(voiceAvailable) IconButton(modifier=Modifier.focusRequester(voiceFocus).then(if(tv) Modifier.focusProperties {left=if(s.query.isNotEmpty()) clearFocus else fieldFocus} else Modifier).tvFocusRing(tv),onClick={voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,AppLanguage.locale.toLanguageTag()))}) {Icon(Icons.Outlined.Mic,appText(R.string.watch_voice_search))}}},singleLine=true,
        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),onSearch={keyboard?.hide();if(tv) submitQuery=model.state.value.query},
        modifier=Modifier.fillMaxWidth().requiredHeightIn(min=64.dp)
            .focusRequester(fieldFocus).tvFieldNavigation(if(s.query.isNotEmpty()) clearFocus else voiceFocus.takeIf {voiceAvailable}).onFocusChanged {fieldFocused=it.isFocused}.testTag("search-field"),shape=RoundedCornerShape(28.dp))
    Column {
        Spacer(Modifier.height(4.dp))
        AnimatedVisibility(
            visible = catalogPending || s.metadata.isNotEmpty(),
            enter = expandVertically(tween(200), expandFrom = Alignment.Top) + fadeIn(tween(170)),
            exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Top) + fadeOut(tween(130)),
        ) {
            Box(Modifier.padding(top = 12.dp)) {
                WatchTabs(listOf(catalogTabLabel, releasesTabLabel), if (releasesTab) releasesTabLabel else catalogTabLabel, tv) {
                    if ((it == releasesTabLabel) != releasesTab) {
                        releasesTab = it == releasesTabLabel
                        if (tv) listState.requestScrollToItem(0)
                    }
                }
            }
        }
    }
    LazyColumn(Modifier.weight(1f).testTag("search-results-viewport").then(if(tv) Modifier.focusRequester(resultsFocus).focusGroup().tvPaneEntrance(releasesTab) else Modifier),
        state=listState,verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(top=16.dp,bottom=16.dp+LocalFloatingNavigationClearance.current)) {
        if (!showReleases && (catalogPending || s.metadata.isNotEmpty())) item(key = "search-catalog-heading") {
            SectionTitle(appText(R.string.watch_search_results))
            AnimatedVisibility(visible = s.metadata.isNotEmpty() && s.metadataCached,
                enter = expandVertically(tween(180), expandFrom = Alignment.Top) + fadeIn(tween(150))) {
                Text(appText(R.string.watch_cached_results))
            }
        }
        if (!awaitingQuery && s.busy && (if (showReleases) s.results.isEmpty() else s.metadata.isEmpty())) item(key = "search-loading") {
            val label = appText(R.string.watch_searching)
            if (!showReleases) {
                MediaSkeleton(label, columns = posterColumns, modifier = loadingItem())
            } else ListSkeleton(label, loadingItem(), rowHeight = 88.dp, badges = true)
        }
        if(showReleases&&s.failures.isNotEmpty()&&s.nextReleaseCursor==null) item { Text(appText(R.string.watch_sources_that_did_not_respond_1, s.failures.joinToString("; ")),color=MaterialTheme.colorScheme.error); Action(appText(R.string.watch_retry_unavailable_sources),tv) {model.loadMore(true)} }
        if(!s.busy&&!awaitingQuery&&s.results.isEmpty()&&s.metadata.isEmpty()) item {
            val noResults = s.message==appText(R.string.watch_no_results_change_your_search_query)
            val title = if (noResults) appText(R.string.watch_no_results) else appText(R.string.watch_search_unavailable)
            val hint = if (noResults) appText(R.string.watch_try_a_shorter_title_or_a_different)
            else s.message.ifBlank { appText(R.string.watch_try_another_title_or_check_the_search) }
            if (noResults) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    EmptyStateHint(title, hint, Icons.Outlined.SearchOff)
                    Action(appText(R.string.watch_change_query), tv, icon = Icons.Outlined.Search, secondary = true) {
                        model.search("")
                        fieldFocus.requestFocus()
                        keyboard?.show()
                    }
                }
            } else Empty(title,hint,tv,appText(R.string.watch_change_query)) {model.search("");fieldFocus.requestFocus();keyboard?.show()}
        }
        else if(showReleases&&!s.busy&&s.message.isNotEmpty()&&s.metadata.isEmpty()) item {Text(s.message,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})}
        if(awaitingQuery) item {
            val hint = appText(if (rawSearch) R.string.watch_enter_title_to_search
                else R.string.watch_enter_at_least_two_characters_release_search)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tv) EmptyStateHint(
                    appText(R.string.watch_find_movie_or_series),
                    hint,
                    Icons.Outlined.Search,
                ) else SearchStartHint(hint)
                if (s.config.demo) Action(appText(R.string.watch_try_demo_search), tv, icon = Icons.Outlined.Search, secondary = true) {
                    keyboard?.hide()
                    model.search(DemoReleases.items.first().title)
                }
            }
        }
        if(!releasesTab) items(posterRows,key={it.joinToString {m->m.id}}) {row -> Row(loadingItem(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            row.forEach {m -> Column(Modifier.weight(1f)) {MetadataCard(m,s.config,tv,restoreResult&&s.focusKey==m.id) {keyboard?.hide();model.metadata(m)}}}
            repeat(posterColumns-row.size) {Spacer(Modifier.weight(1f))}
        }}
        if(showReleases) {
            val releaseRow: @Composable (Release) -> Unit = { r ->
                ReleaseCard(r,tv,restoreResult&&s.focusKey==r.id,speedCheck=speedCheck) {
                    keyboard?.hide()
                    model.open(r)
                }
            }
            items(s.results,key={it.id}) { Box(loadingItem()) { releaseRow(it) } }
        }
        if(showReleases&&s.more&&!s.busy) item(key=releasePageFooter(s.nextReleaseCursor)) {
            ReleasePageAction(s,tv,{model.loadMore()},model::retryReleaseSearch)
        }
    }
}
}
}
@Composable internal fun MetadataCard(
    m:Metadata,c:Config,tv:Boolean,restoreFocus:Boolean=false,onFocus:(()->Unit)?=null,
    modifier:Modifier=Modifier,onClick:()->Unit
) {
    val requester=remember {FocusRequester()};var focused by remember {mutableStateOf(false)}
    LaunchedEffect(restoreFocus) {if(tv&&restoreFocus) {withFrameNanos {};requester.requestFocus()}}
    LaunchedEffect(focused,m.id) {if(focused) {delay(180);onFocus?.invoke()}}
    NativeCard(tv,modifier.fillMaxWidth().focusRequester(requester).onFocusChanged {focused=it.hasFocus},
        onClick=onClick,outlined=!tv) {
        val frame = if(tv) Modifier.padding(TvPosterClearance).tvPosterFocus(focused) else Modifier
        Box(frame) {
            CinematicTitleTile(m,c,m.title,titleSubtitle(m),artworkTag="poster-${m.id}",action={
                m.tmdbRating?.let { rating ->
                    TmdbRatingBadge(rating, Modifier.align(Alignment.TopEnd).padding(8.dp))
                }
            })
        }
    }
}

@Composable private fun TmdbRatingBadge(rating: Double, modifier: Modifier = Modifier) {
    val score = formatTmdbRating(rating)
    Text(
        score,
        modifier.background(Color(0xE6161B24), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 4.dp)
            .clearAndSetSemantics { contentDescription = appText(R.string.watch_tmdb_rating_1_out_of_10, score) },
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

private fun titleSubtitle(metadata:Metadata) = listOfNotNull(metadata.year?.toString(),titleKind(metadata)).joinToString(" · ")

internal const val PosterAspectRatio = 2f / 3f

@Composable private fun CinematicTitleTile(
    metadata:Metadata?,
    config:Config,
    title:String,
    subtitle:String,
    artworkTag:String,
    demo:Boolean=false,
    action:(@Composable BoxScope.()->Unit)?=null,
    progress:(@Composable ()->Unit)?=null,
    compactCaption:Boolean=false,
    artworkAlignment:Alignment=Alignment.Center,
) {
    CinematicArtworkTile(title,subtitle,artworkTag,PosterAspectRatio,action,progress,compactCaption) { modifier ->
        Artwork(metadata,config,modifier,backdrop=true,demo=demo,alignment=artworkAlignment,posterFirst=true)
    }
}

@Composable internal fun CinematicArtworkTile(
    title:String,
    subtitle:String,
    artworkTag:String,
    aspectRatio:Float,
    action:(@Composable BoxScope.()->Unit)?=null,
    progress:(@Composable ()->Unit)?=null,
    compactCaption:Boolean=false,
    artwork:@Composable (Modifier)->Unit,
) {
    val captionBackground = Color(0xFF161B24)
    var captionHeight by remember {mutableIntStateOf(0)}
    Box(Modifier.fillMaxWidth().aspectRatio(aspectRatio).clip(RoundedCornerShape(16.dp))) {
        artwork(Modifier.matchParentSize().testTag(artworkTag).blurPosterCaption(captionHeight))
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().onSizeChanged {captionHeight=it.height}
                .background(Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to captionBackground.copy(alpha=0.66f),
                    1f to captionBackground.copy(alpha=0.82f)
                )).padding(
                    start=if(compactCaption) 8.dp else 12.dp,
                    end=if(compactCaption) 8.dp else 12.dp,
                    top=24.dp,bottom=if(compactCaption) 8.dp else 12.dp,
                ),
            verticalArrangement=Arrangement.spacedBy(4.dp)
        ) {
            Text(
                title,color=Color.White,fontSize=if(compactCaption) 14.sp else 16.sp,
                lineHeight=if(compactCaption) 17.sp else 20.sp,fontWeight=FontWeight.Bold,
                maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            if(subtitle.isNotBlank()) Text(subtitle,color=Color(0xFFBDC7D3),fontSize=13.sp,lineHeight=16.sp,
                maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            progress?.invoke()
        }
        action?.invoke(this)
    }
}

@Composable private fun Modifier.blurPosterCaption(captionHeight:Int):Modifier {
    if(Build.VERSION.SDK_INT<31||captionHeight==0) return this
    val layer=rememberGraphicsLayer()
    val tv = LocalTvNavigation.current
    return drawWithCache {
        val radius=12.dp.toPx()
        val captionTop=(size.height-captionHeight).coerceAtLeast(0f)
        val captionBounds=Rect(0f,captionTop,size.width,size.height)
        // Give the blur kernel room above the gradient's visible edge.
        val stripTop = if (tv) (captionTop - 3 * radius).toInt().coerceAtLeast(0) else 0
        val stripSize = IntSize(size.width.roundToInt(), size.height.roundToInt() - stripTop)
        layer.topLeft = IntOffset(0, stripTop)
        val blend=Brush.verticalGradient(listOf(Color.Transparent,Color.Black),
            startY=captionTop,endY=captionTop+24.dp.toPx())
        val paint=Paint()
        layer.renderEffect=BlurEffect(radius,radius,TileMode.Clamp)
        onDrawWithContent {
            drawContent()
            layer.record(size = stripSize) {
                translate(top = -stripTop.toFloat()) { this@onDrawWithContent.drawContent() }
            }
            clipRect(top=captionTop) {
                drawContext.canvas.withSaveLayer(captionBounds,paint) {
                    drawLayer(layer)
                    drawRect(blend,topLeft=Offset(0f,captionTop),size=captionBounds.size,blendMode=BlendMode.DstIn)
                }
            }
        }
    }
}
@Composable private fun <T:Any> backgroundValue(vararg inputs:Any?,calculate:suspend CoroutineScope.()->T):T? {
    var value by remember(*inputs) {mutableStateOf<T?>(null)}
    LaunchedEffect(*inputs) {value=withContext(Dispatchers.Default,calculate)}
    return value
}

private data class IndexedRelease(val release:Release,val quality:String,val seasons:Set<Int>,val voices:Set<String>)
private class ReleaseOptions(
    val rows:List<IndexedRelease>,
    val seasons:List<Int>,
    val voices:List<String>,
    val qualities:List<String>,
    val sources:List<String>,
    val collectionIds:Set<String>,
)
private data class ReleaseListFilters(val criteria:ReleaseFilter,val source:String?,val hasSeeders:Boolean)
private data class VisibleReleaseList(val options:ReleaseOptions,val filters:ReleaseListFilters,val releases:List<Release>)

@Composable internal fun ReleasesScreen(
    s:WatchState,model:WatchModel,tv:Boolean,
    detailHeader:(@Composable () -> Unit)?=null,
    detailInset:Dp=0.dp,
    sourceStatus:(@Composable () -> Unit)?=null,
    onLoadMore:()->Unit={model.loadMore()},
    onRetrySearch:()->Unit=model::retryReleaseSearch,
    menuFocus:FocusRequester=FocusRequester.Default,
    searchPending:Boolean=s.busy,
) {
    val remote by model.remote.collectAsStateWithLifecycle()
    val preferences=LocalContext.current.getSharedPreferences("playback-preferences",0)
    val rawSearch=s.config.releaseSearchMode==ReleaseSearchMode.Raw
    val strictSearch=s.config.releaseSearchMode==ReleaseSearchMode.Strict
    var filter by rememberSaveable(rawSearch) {mutableStateOf(if(rawSearch) "Все" else preferences.getString("quality","Все") ?: "Все")}
    var selectedId by rememberSaveable {mutableStateOf(s.selected?.id)}
    var source by rememberSaveable {mutableStateOf<String?>(null)}
    var hasSeeders by rememberSaveable {mutableStateOf(false)}
    var season by rememberSaveable(rawSearch) {mutableStateOf(s.releaseSeason.takeUnless {rawSearch})}
    val playbackSeason=season ?: s.releaseSeason.takeIf {rawSearch}
    var voice by rememberSaveable {mutableStateOf<String?>(null)}
    var filters by remember {mutableStateOf(false)}
    val filterButtonFocus=remember {FocusRequester()}
    val filterDialogFocus=remember {FocusRequester()}
    var restoreFilterFocus by remember {mutableStateOf(false)}
    val windowFocused=LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused,filters,restoreFilterFocus) {
        if(restoreFilterFocus&&!filters&&windowFocused) {
            withFrameNanos {}
            filterButtonFocus.requestFocus()
            restoreFilterFocus=false
        }
    }
    var focusInitialRelease by rememberSaveable {mutableStateOf(tv&&detailHeader==null)}
    var initialRelease by remember(s.query,s.selectedMetadata?.id) {mutableStateOf<String?>(null)}
    val releaseScroll=rememberLazyListState()
    val movie=s.selectedMetadata?.takeIf {it.kind=="movie"&&!s.config.demo&&!rawSearch}
    val series=s.selectedMetadata?.takeIf {it.kind=="tv"&&!s.config.demo&&!rawSearch}
    val selectedFallback=s.selected.takeIf {s.nextReleaseCursor==null&&!rawSearch}
    val indexedOptions=backgroundValue(s.results,selectedFallback,movie,series,strictSearch) {
        val matcher=movie?.let {MovieReleaseMatcher(it,strictSearch)}
        val candidates=if(selectedFallback==null || s.results.any {it.id==selectedFallback.id}) s.results
            else if(series!=null && !SeriesReleaseMatcher(series,strictSearch).matches(selectedFallback)) s.results
            else if(matcher==null) s.results+selectedFallback
            else matcher.rank(s.results+selectedFallback)
        val rows=candidates.map {
            ensureActive()
            IndexedRelease(it,it.resolution,seasonNumbers(it.title),releaseVoices(it.title))
        }
        ReleaseOptions(rows,rows.flatMap {it.seasons}.distinct().sorted(),rows.flatMap {it.voices}.distinct().sorted(),
            rows.map {it.quality}.distinct().sorted(),candidates.map {it.source}.distinct(),
            candidates.filter {matcher?.match(it)==MovieReleaseMatch.Collection}.mapTo(mutableSetOf()) {it.id})
    }
    val criteria=ReleaseFilter(filter,season,voice)
    val selectedSource=source
    val requireSeeders=hasSeeders
    val currentFilters=ReleaseListFilters(criteria,selectedSource,requireSeeders)
    var displayed by remember(s.query,s.selectedMetadata?.id) {mutableStateOf<VisibleReleaseList?>(null)}
    LaunchedEffect(indexedOptions,currentFilters,s.query,s.selectedMetadata?.id) {
        val options=indexedOptions ?: return@LaunchedEffect
        val filtered=withContext(Dispatchers.Default) {options.rows.filter {row->
            ensureActive()
            val r=row.release
            (criteria.quality=="Все"||row.quality==criteria.quality)&&
                (criteria.season==null||criteria.season in row.seasons||s.episodeDownload && row.seasons.isEmpty())&&
                (criteria.voice==null||criteria.voice in row.voices)&&
                (selectedSource==null||r.source==selectedSource)&&
                (!requireSeeders||(r.seeds ?: 0)>0)
        }.map {it.release}}
        displayed=VisibleReleaseList(options,currentFilters,filtered)
    }
    val options=displayed?.options
    val filtering=displayed?.filters!=currentFilters
    val allReleases=displayed?.releases.orEmpty()
    val collectionIds=options?.collectionIds.orEmpty()
    val (collections,individual)=remember(allReleases,collectionIds) {allReleases.partition {it.id in collectionIds}}
    var collectionsExpanded by rememberSaveable(movie?.id) {mutableStateOf(false)}
    val releases=if(collectionsExpanded) allReleases else individual
    LaunchedEffect(releases,focusInitialRelease) {
        if(focusInitialRelease&&initialRelease==null) {
            initialRelease=s.selected?.id?.takeIf {id -> releases.any {it.id==id}} ?: releases.firstOrNull()?.id
        }
    }
    val speedCheck = if (!s.config.demo) rememberReleaseSpeedCheck(model, s.config, s.query to s.selectedMetadata?.id,
        runtimeMinutes = s.selectedMetadata?.runtimeMinutes, season = playbackSeason,
        episode = s.releaseEpisode.takeIf { playbackSeason == s.releaseSeason }) else null
    val pageCursor=s.nextReleaseCursor.takeUnless {movie!=null&&individual.isEmpty()}
    LoadReleasePageOnScroll(releaseScroll,pageCursor,releases,
        !filtering&&!searchPending&&options===indexedOptions&&!s.loadingMore&&s.failures.isEmpty(),onLoadMore)
    val seasons=options?.seasons.orEmpty()
    val voices=options?.voices.orEmpty()
    val sourceChoices=listOf(appText(R.string.watch_all_sources))+options?.sources.orEmpty()
    val activeFilters=listOf(filter!="Все",season!=null,voice!=null,source!=null,hasSeeders).count {it}
    fun resetFilters() {
        focusInitialRelease=false
        filter="Все";season=null;voice=null;source=null;hasSeeders=false
        releaseScroll.requestScrollToItem(if(detailHeader==null) 0 else 1)
    }
    if(filters) ReleaseFiltersDialog(tv,allReleases.size.takeUnless {filtering},filterDialogFocus,onReset={resetFilters()},onDismiss={
        restoreFilterFocus=tv
        filters=false
    }) {
        ReleaseFilterChoices(appText(R.string.watch_quality),Icons.Outlined.HighQuality,listOf("Все")+(options?.qualities.orEmpty()+filter).filterNot {it=="Все"}.distinct().sorted(),
            filter,tv,selectedFocus=filterDialogFocus) {filter=it}
        if(voices.isNotEmpty())ReleaseFilterChoices(appText(R.string.watch_voice_tracks),Icons.Outlined.RecordVoiceOver,listOf(appText(R.string.watch_any_voice_track))+voices,voice ?: appText(R.string.watch_any_voice_track),tv,hint=appText(R.string.watch_inferred_from_the_release_title_check_the)){voice=it.takeUnless {it==appText(R.string.watch_any_voice_track)}}
        ReleaseFilterChoices(appText(R.string.watch_source),Icons.Outlined.Storage,sourceChoices,source ?: sourceChoices.first(),tv){source=it.takeUnless {it==sourceChoices.first()}}
        SettingsGroup(tv) {
            SettingsToggle(appText(R.string.watch_has_seeders),hasSeeders,{hasSeeders=it},icon=Icons.Outlined.PeopleOutline)
        }
    }
    val waitingForFirstResults = displayed == null || searchPending && options?.rows.isNullOrEmpty()
    val header: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().testTag("release-filter-controls")) {
            if (!tv && detailHeader == null && LocalConfiguration.current.screenWidthDp < 840) {
                Box(Modifier.padding(bottom = 12.dp)) { Heading(appText(R.string.watch_choose_a_release)) }
            }
            Row(
                Modifier.then(if (tv) Modifier.focusRestorer() else Modifier).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val quickQualities = listOf("Все", "1080p", "2160p", "720p", if (tv) "Не указано" else filter).distinct()
                quickQualities.forEach { label ->
                    Pill(if (label == "2160p") "4K" else releaseFacetLabel(label), filter == label, tv) {
                        focusInitialRelease = false
                        filter = label
                    }
                }
            }
            AnimatedVisibility(
                visible = seasons.isNotEmpty(),
                enter = expandVertically(tween(200), expandFrom = Alignment.Top) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Top) + fadeOut(tween(130)),
            ) {
                LazyRow(
                    modifier = Modifier.padding(top = 12.dp).then(if (tv) Modifier.focusRestorer() else Modifier),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item { Pill(appText(R.string.watch_all_seasons), season == null, tv) { focusInitialRelease = false; season = null } }
                    items(seasons, key = { it }) { number ->
                        Pill(appText(R.string.watch_season_1, number), season == number, tv) { focusInitialRelease = false; season = number }
                    }
                }
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Action(
                    if (activeFilters == 0) appText(R.string.watch_filters) else appText(R.string.watch_filters_1, activeFilters),
                    tv, modifier = if (tv) Modifier.focusRequester(filterButtonFocus) else Modifier,
                    enabled = !waitingForFirstResults, secondary = true, icon = Icons.Outlined.Tune,
                ) { focusInitialRelease = false; filters = true }
                if (searchPending && detailHeader == null && s.results.isEmpty()) {
                    TextButton(onClick = model::back, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.watch_cancel)) }
                } else if (activeFilters > 0) {
                    TextButton(onClick = { resetFilters() }, modifier = Modifier.tvFocusRing(tv)) { Text(appText(R.string.watch_clear_all)) }
                }
            }
            val badges = listOfNotNull(voice?.let(::releaseFacetLabel), source, appText(R.string.watch_has_seeders).takeIf { hasSeeders })
            Box(Modifier.animateContentSize(tween(180))) {
                if (badges.isNotEmpty()) {
                    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        badges.forEach { Badge(it, accent = true) }
                    }
                }
            }
            val status = when {
                waitingForFirstResults -> appText(R.string.watch_finding_releases)
                filtering -> appText(R.string.watch_applying_filters)
                else -> {
                    val count = appQuantityText(R.plurals.release_count, allReleases.size, allReleases.size)
                    if (tv) appText(R.string.watch_1_metadata_from_source, count) else count
                }
            }
            Text(status, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val scrollingHeader = !tv || detailHeader != null
    val directSeriesDownload = s.episodeDownload && s.releaseSeason != null
    val showActions = !tv && releases.isNotEmpty() && !directSeriesDownload
    val navigationClearance = LocalFloatingNavigationClearance.current
    Column(Modifier.padding(bottom = navigationClearance)) {
        if (!scrollingHeader) Box(Modifier.padding(bottom = 12.dp)) { header() }
        LazyColumn(
            Modifier.weight(1f).testTag("release-list").then(if (tv) Modifier.focusRestorer() else Modifier),
            state = releaseScroll,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (detailHeader != null) item(key = "detail-header") { detailHeader() }
            if (scrollingHeader) item(key = "release-filters-header") { Box(Modifier.padding(horizontal = detailInset)) { header() } }
            val releaseRow:@Composable (Release)->Unit = { r -> Box(Modifier.padding(horizontal=detailInset)) {
                ReleaseCard(r,tv,focus=focusInitialRelease&&r.id==initialRelease,selected=selectedId==r.id,menuFocus=menuFocus,
                    speedCheck=speedCheck) {
                    if(!filtering) {
                        selectedId=r.id
                        if(tv) model.playRelease(r,playbackSeason,fromDetailTab=detailHeader!=null)
                        else if (directSeriesDownload && !s.config.demo)
                            model.playRelease(r, s.releaseSeason, download = true)
                    }
                }
            }}
            items(individual,key={it.id}) {
                Box(loadingItem()) {
                    releaseRow(it)
                }
            }
            if(collections.isNotEmpty()) item(key="release-collections") {
                Box(Modifier.padding(horizontal=detailInset)) {
                    Action(appText(R.string.watch_collections_1, collections.size),tv,secondary=true,
                        icon=if(collectionsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore) {
                        focusInitialRelease=false
                        collectionsExpanded=!collectionsExpanded
                    }
                }
            }
            if(collectionsExpanded) items(collections,key={it.id}) {releaseRow(it)}
            if (waitingForFirstResults) item(key = "release-search-skeleton") {
                ListSkeleton(appText(R.string.watch_finding_releases), loadingItem().padding(horizontal = detailInset),
                    rowHeight = 88.dp, badges = true, gap = 10.dp)
            } else if(sourceStatus!=null) item(key = "release-source-status") {Box(Modifier.padding(horizontal=detailInset)) {sourceStatus()}}
            else if(searchPending) item(key="release-search-progress") {
                LoadingIndicator(appText(R.string.watch_finding_releases), Modifier.padding(horizontal = detailInset))
            }
            else if(s.more||pageCursor!=null||s.loadingMore) item(key=releasePageFooter(pageCursor)) {
                Box(Modifier.padding(horizontal=detailInset)) {ReleasePageAction(s.copy(nextReleaseCursor=pageCursor),tv,onLoadMore,onRetrySearch)}
            }
            else if(!filtering&&allReleases.isEmpty()) item {Box(Modifier.padding(horizontal=detailInset)) {
                if(options?.rows.isNullOrEmpty()&&s.message.isNotBlank()&&s.selectedMetadata!=null) {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(s.message,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                        if(s.failures.isNotEmpty()) Text(s.failures.joinToString("\n"),color=MaterialTheme.colorScheme.error)
                        Action(appText(R.string.watch_retry_search),tv,secondary=true) {
                            val seasonNumber=s.releaseSeason
                            val episodeNumber=s.releaseEpisode
                            if(seasonNumber!=null) model.findSeriesReleases(s.selectedMetadata,seasonNumber,episodeNumber,s.episodeTargetId,s.episodeDownload)
                            else if (s.episodeDownload) model.findMovieDownloadReleases()
                            else model.findReleases()
                        }
                        if(s.failures.isNotEmpty()) Action(appText(R.string.watch_configure_source),tv,secondary=true) {model.page("settings-search")}
                    }
                } else Empty(appText(R.string.watch_no_releases_match_these_filters),appText(R.string.watch_try_another_source_or_quality),tv,appText(R.string.watch_clear_filters)) {resetFilters()}
            }}
        }
        val selected=if(filtering) null else releases.firstOrNull {it.id==selectedId}
        AnimatedVisibility(
            visible = showActions,
            enter = expandVertically(tween(200), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom) + fadeOut(tween(130)),
        ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = detailInset).padding(top = 12.dp, bottom = 12.dp)) {
            val target=remote.target?.takeIf {remote.connected&&remote.profileKey==s.config.profileKey}
            if (s.episodeDownload || s.episodeTargetId != null) {
                val download = s.episodeDownload
                val available = if (download) !s.config.demo else target?.id == s.episodeTargetId && remote.canLaunch
                Action(appText(if (download) R.string.watch_download else R.string.watch_watch_on_tv), false, Modifier.fillMaxWidth().testTag("source-continue"),
                    enabled=selected!=null && available, icon=if (download) Icons.Outlined.FileDownload else Icons.Outlined.Cast) {
                    val current = model.remote.value
                    if (selected!=null && (download || current.canLaunch && current.profileKey==s.config.profileKey && current.target?.id==s.episodeTargetId))
                        model.playRelease(selected,playbackSeason,onTv=!download,download=download)
                }
                return@Box
            }
            val colors = MaterialTheme.colorScheme
            val iconColors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.surface, contentColor = colors.onSurface,
            )
            val shape = MaterialTheme.shapes.medium
            Row(
                Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(appText(R.string.watch_watch), false, Modifier.weight(1f).testTag("source-continue"),
                    enabled = selected != null, icon = Icons.Outlined.PlayArrow) {
                    selected?.let { model.playRelease(it, playbackSeason, fromDetailTab = detailHeader != null) }
                }
                if (target != null) {
                    FilledTonalIconButton(
                        onClick = {
                            val current = model.remote.value.target
                            if (current?.id == target.id && current.instance == target.instance) selected?.let {
                                model.playRelease(it, playbackSeason, onTv = true, fromDetailTab = detailHeader != null)
                            }
                        },
                        modifier = Modifier.size(52.dp).testTag("source-continue-tv"),
                        enabled = selected != null && remote.canLaunch,
                        shape = shape, colors = iconColors,
                    ) {
                        Icon(Icons.Outlined.Tv, appText(R.string.watch_watch_on_tv_1, target.name))
                    }
                }
                FilledTonalIconButton(
                    onClick = {
                        selected?.let { model.playRelease(it, playbackSeason, download = true, fromDetailTab = detailHeader != null) }
                    },
                    modifier = Modifier.size(52.dp).testTag("source-download"),
                    enabled = selected != null && !s.config.demo,
                    shape = shape, colors = iconColors,
                ) {
                    Icon(Icons.Outlined.FileDownload, appText(R.string.watch_download))
                }
            }
        }
        }
    }
}

@Composable private fun FilesScreen(
    s:WatchState,model:WatchModel,tv:Boolean,indexed:List<Pair<TorrentFile,EpisodeNumber>>?,selectingEpisodes:Boolean,
    handingOff:Boolean,awaitingRemote:Boolean,confirmationOnly:Boolean=false,
) {
    val remote by model.remote.collectAsStateWithLifecycle()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var downloadError by remember {mutableStateOf("")}
    var queueing by remember { mutableStateOf(false) }
    val handle=s.handle
    val release=s.selected
    var showDownloadSheet by rememberSaveable(handle?.hash) { mutableStateOf(s.episodeDownload) }
    var launching by remember(handle?.hash) {mutableStateOf(false)}
    var launchError by remember(handle?.hash) {mutableStateOf("")}
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val playerLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {model.playerClosed()}
    var showAll by rememberSaveable(s.handle?.hash) { mutableStateOf(false) }
    var detailsPath by rememberSaveable(s.handle?.hash) { mutableStateOf<String?>(null) }
    var autoLaunched by remember(s.handle?.hash) {mutableStateOf(false)}
    val scoped by model.scopedLibrary.collectAsStateWithLifecycle()
    val progress=if(scoped.context==s.config.profileKey)scoped.positions else emptyList()
    val allFiles=handle?.files.orEmpty()
    val additionalFiles = remember(allFiles) { allFiles.any { !it.video || it.sample } }
    val seasons = remember(indexed, release?.title) {
        (seasonNumbers(release?.title.orEmpty()) + indexed.orEmpty().mapNotNull { (file, number) ->
            number.season.takeIf { file.video && !file.sample }
        }).sorted()
    }
    val implicitSeason = seasons.singleOrNull() ?: 1.takeIf {
        s.downloadSelection && s.releaseSeason == 1 && s.releaseEpisode != null && seasons.isEmpty()
    }
    val requestedFile = remember(allFiles, release, s.releaseSeason, s.releaseEpisode, s.downloadSelection) {
        if (s.downloadSelection && s.releaseEpisode != null && release != null)
            automaticPlaybackFile(allFiles, release, s.releaseSeason, s.releaseEpisode, demo = false)
        else null
    }
    val duplicateEpisodes = remember(indexed, implicitSeason) {
        indexed.orEmpty().filter { (file, number) -> file.video && !file.sample && number.episode != null }
            .groupingBy { (_, number) -> number.copy(season = number.season ?: implicitSeason) }
            .eachCount().filterValues { it > 1 }.keys
    }
    var season by rememberSaveable(s.handle?.hash) {mutableStateOf(s.releaseSeason)}
    var episode by rememberSaveable(s.handle?.hash) {mutableStateOf(s.releaseEpisode)}
    val visibleFiles=remember(indexed,showAll,season,episode,implicitSeason,requestedFile) {
        indexed.orEmpty().filter {(file,number)->
            file == requestedFile && season == s.releaseSeason && episode == s.releaseEpisode ||
                (showAll||file.video&&!file.sample)&&(season==null||(number.season ?: implicitSeason.takeIf { number.episode != null })==season)&&
                (episode==null||number.episode==episode)
        }.map {it.first}
    }
    val videos=remember(visibleFiles) {visibleFiles.filter {it.video&&!it.sample}}
    val initialFileFocus=remember {FocusRequester()}
    val fileListFocus=remember {FocusRequester()}
    var focusInitialFile by remember {mutableStateOf(tv)}
    val initialFileId=videos.firstOrNull()?.serverFileId
    LaunchedEffect(initialFileId,handingOff) {
        if(!handingOff&&focusInitialFile&&initialFileId!=null) {
            withFrameNanos {}
            focusInitialFile=false
            initialFileFocus.requestFocus()
        }
    }
    val positionByPath=remember(progress,release?.id) {
        progress.asReversed().filter {it.releaseId==release?.id}.associateBy {it.path}
    }
    var selection by rememberSaveable(s.handle?.hash,s.downloadSelection,s.releaseSeason,s.releaseEpisode) {
        mutableStateOf<Int?>(null)
    }
    var downloadSelection by rememberSaveable(handle?.hash,release?.id,s.releaseSeason,s.releaseEpisode) {
        mutableStateOf<List<Int>?>(null)
    }
    fun launchFailed(message:String) {
        launchError=message
        if(s.hasAutomaticFileRequest&&model.isFileSelectionActive(handle?.hash,release?.id)) {
            model.clearAutomaticFileRequest("")
        }
    }
    fun launch(file:TorrentFile) {
        if(s.downloadSelection||launching||handle==null||release==null||!model.isFileSelectionActive(handle.hash,release.id)) return
        if(!tv&&s.remotePlayback) {
            val target=remote.target ?: return
            launching=true
            scope.launch {
                try {
                    val position=if(s.config.historyEnabled) {
                        val key=handle.contentHash?.let {contentKey(it,file.path,file.size)} ?: "${release.id}|${file.path}"
                        model.playbackPosition(s.config,release.id,key)
                    } else 0L
                    val current=model.remote.value.target
                    if(!model.isFileSelectionActive(handle.hash,release.id))return@launch
                    if(current?.id!=target.id||current.instance!=target.instance) {
                        launchFailed(appText(R.string.watch_the_target_changed_start_playback_on_the))
                        return@launch
                    }
                    dev.mjwatch.playback.RemotePlaybackService.load(dev.mjwatch.playback.RemoteMedia(handle.hash,file.serverFileId,s.selectedMetadata?.title ?: release.displayTitle(),release.id,"${handle.contentHash}:${file.serverFileId}",s.selectedMetadata?.id.orEmpty(),position))
                    model.playerClosed()
                } catch(e:kotlinx.coroutines.CancellationException) {
                    throw e
                } catch(e:Exception) {
                    launchFailed(appText(R.string.watch_could_not_open_video_1, safeError(e)))
                } finally {
                    launching=false
                }
            }
            return
        }
        if(!tv) dev.mjwatch.playback.RemotePlaybackService.disconnect(context)
        launching=true
        launchError=""
        scope.launch {
            val queue=PlaybackQueue.create(context.cacheDir)
            var launched=false
            val catalog = s.selectedMetadata?.takeIf { it.id.startsWith("tmdb:tv:") || it.id == "demo:series" }
                ?.let { model.episodeCatalog(it.id, s.config) }
            try {
                val intent=withContext(Dispatchers.IO) {
                    val gateway=model.streamGateway(s.config)
                    fun identity(f:TorrentFile)=if(s.config.managed) contentKey(requireNotNull(handle.contentHash),f.path,f.size) else ""
                    val request=gateway.stream(handle,file)
                    val episodes = indexed.orEmpty().asSequence().filter { (file, _) -> file.video && !file.sample }
                        .map { (queuedFile, number) ->
                            val knownSeason = number.season ?: implicitSeason ?: season.takeIf { queuedFile == file }
                            val knownEpisode = number.episode ?: episode.takeIf { queuedFile == file }
                            val information = knownSeason?.let { catalog?.episodes?.get(it) }
                                ?.firstOrNull { it.number == knownEpisode }
                            PlaybackEpisode(gateway.stream(handle, queuedFile).uri, queuedFile.path, queuedFile.serverFileId,
                                identity(queuedFile), title = information?.name, still = information?.image)
                        }.toList()
                    queue.write(episodes)
                    val recovery=org.json.JSONObject().put("id",release.id).put("title",release.title).put("source",release.source)
                        .put("magnet",release.magnet).put("download",release.download).put("hash",handle.contentHash ?: handle.hash)
                    val metadata=s.selectedMetadata
                    Intent(context,PlaybackActivity::class.java)
                        .putExtra("recoveryRelease",recovery.toString()).putExtra("torrentHandle",handle.hash)
                        .putExtra(PlaybackActivity.EXTRA_FILE_BYTES,file.size)
                        .putExtra(PlaybackActivity.EXTRA_RUNTIME_MS,(metadata?.runtimeMinutes ?: 0) * 60_000L)
                        .putExtra("remoteContentId","${handle.contentHash}:${file.serverFileId}")
                        .putExtra("metadataId",metadata?.id).putExtra("artMetadataId",metadata?.id)
                        .putExtra("segmentSeason",season ?: -1).putExtra("segmentEpisode",episode ?: -1)
                        .putExtra(PlaybackActivity.EXTRA_SEGMENT_QUEUE_SEASON,implicitSeason ?: -1)
                        .putExtra("artBackdrop",metadata?.backdrop).putExtra("artPoster",metadata?.poster).putExtra("artLogo",metadata?.logo)
                        .putExtra("trackerSeeders",release.seeds ?: -1).putExtra(PlaybackQueue.EXTRA,queue.token)
                        .putExtra("contentKey",identity(file)).putExtra("uri",request.uri).putExtra("releaseId",release.id)
                        .putExtra("fileId",file.serverFileId).putExtra("path",file.path).putExtra("mobile",!tv)
                        .putExtra("title",metadata?.title ?: release.displayTitle())
                }
                if(model.isFileSelectionActive(handle.hash,release.id)) {
                    android.util.Log.d("MJWatch","Dispatching playback activity")
                    playerLauncher.launch(intent)
                    launched=true
                }
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {launchFailed(appText(R.string.watch_could_not_open_video_1, safeError(e)))}
            finally {
                if(!launched) withContext(NonCancellable+Dispatchers.IO) {queue.delete()}
                launching=false
            }
        }
    }
    LaunchedEffect(handle?.hash,s.resumePath,s.automaticFileId,indexed,s.downloadSelection,awaitingRemote,requestedFile) {
        if(indexed==null) return@LaunchedEffect
        if(s.downloadSelection) {
            if(downloadSelection==null) {
                val selected = if (s.releaseEpisode != null) requestedFile else videos.singleOrNull { it.canDownload }
                downloadSelection = listOfNotNull(selected?.serverFileId)
            }
            return@LaunchedEffect
        }
        if(autoLaunched||awaitingRemote) return@LaunchedEffect
        val target=when {
            s.automaticFileId!=null -> allFiles.firstOrNull { it.serverFileId==s.automaticFileId && it.video }
            s.resumePath==null -> videos.singleOrNull()
            s.resumeNext -> nextEpisodeFile(allFiles,s.resumePath)
            else -> allFiles.singleOrNull {it.video&&it.path==s.resumePath}
        }
        android.util.Log.d("MJWatch","Automatic file selection: resume=${s.resumePath!=null}, target=${target!=null}")
        if(target!=null) {
            autoLaunched=true;selection=target.serverFileId;launch(target)
        } else if(s.hasAutomaticFileRequest) {
            selection=null
            if(s.resumeNext||s.automaticFileId!=null) autoLaunched=true
            model.clearAutomaticFileRequest(
                if(s.resumePath!=null&&!s.resumeNext) appText(R.string.watch_could_not_find_the_previously_used_file) else "",
            )
        }
    }
    if(handingOff) return
    val file=visibleFiles.firstOrNull {it.serverFileId==selection&&it.video}
    val downloadFiles=remember(indexed,downloadSelection) {
        val ids=downloadSelection.orEmpty().toSet()
        indexed.orEmpty().map {it.first}.filter {it.serverFileId in ids&&it.canDownload}
    }
    val seasonToDownload = (season ?: implicitSeason).takeIf { episode == null && !confirmationOnly }
    val seasonFiles = remember(indexed, release, seasonToDownload, s.downloadSelection, tv) {
        if (!tv && s.downloadSelection && seasonToDownload != null && release != null && indexed != null)
            seasonDownloadFiles(allFiles, release.title, seasonToDownload)
        else emptyList()
    }
    fun enqueue(download: suspend (OfflineDownloads) -> Unit) {
        if (queueing || !model.isFileSelectionActive(handle?.hash, release?.id)) return
        queueing = true
        downloadError = ""
        scope.launch {
            try {
                download(OfflineDownloads.get(context))
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    val permission = android.Manifest.permission.POST_NOTIFICATIONS
                    val prefs = context.getSharedPreferences("offline-notifications", 0)
                    if (context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                        !prefs.getBoolean("requested", false)) {
                        prefs.edit().putBoolean("requested", true).apply()
                        notificationPermission.launch(permission)
                    }
                }
                if (s.episodeDownload) model.finishDownload() else model.openDownloads()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                downloadError = safeError(e)
            } finally {
                queueing = false
            }
        }
    }
    if (showDownloadSheet && seasonFiles.isNotEmpty() && seasonToDownload != null && handle != null && release != null) {
        val expected = s.selectedMetadata?.let { model.episodeCatalog(it.id, s.config).episodes.get(seasonToDownload) }
        val found = seasonFiles.mapNotNull { episodeNumber(it.path).episode }.toSet()
        val missing = expected.orEmpty().count { it.number !in found }
        DownloadConfirmation(
            title = if (seasonToDownload == 0) appText(R.string.watch_download_specials_2) else appText(R.string.watch_download_season_1_2, seasonToDownload),
            summary = appText(R.string.watch_files_from_this_release_1_2, seasonFiles.size, sizeLabel(seasonFiles.sumOf { it.size })),
            quality = release.resolution,
            warning = downloadError.ifBlank {
                if (missing > 0) appText(R.string.watch_catalog_episodes_without_a_matching_file_1, missing) else ""
            }.takeIf { it.isNotBlank() },
            confirmLabel = appText(R.string.watch_download_1, seasonFiles.size),
            tag = "confirm-season-download", enabled = !queueing,
            onDismiss = { showDownloadSheet = false },
            onChange = { model.back() },
        ) { enqueue { it.enqueueSeason(s.config, release, handle, seasonToDownload, s.selectedMetadata) } }
    } else if (!tv && showDownloadSheet && s.episodeDownload && s.releaseEpisode != null &&
        requestedFile != null && handle != null && release != null) {
        val size = sizeLabel(requestedFile.size)
        DownloadConfirmation(
            title = appText(R.string.watch_download_episode_1, s.releaseEpisode),
            summary = s.selectedMetadata?.title ?: release.displayTitle(),
            quality = listOf(release.resolution, size).joinToString(" · "),
            warning = downloadError.takeIf { it.isNotBlank() },
            confirmLabel = appText(R.string.watch_download_size, size),
            tag = "confirm-episode-download", enabled = !queueing,
            onDismiss = { showDownloadSheet = false },
            onChange = model::back,
        ) { enqueue { it.enqueue(s.config, release, handle, requestedFile, s.selectedMetadata) } }
    } else if (showDownloadSheet && s.episodeDownload && s.releaseSeason == null && !selectingEpisodes &&
        handle != null && release != null && videos.count { it.canDownload } == 1 && downloadFiles.size == 1) {
        val movie = downloadFiles.single()
        val size = sizeLabel(movie.size)
        DownloadConfirmation(
            title = appText(R.string.watch_download_movie), summary = s.selectedMetadata?.title ?: release.displayTitle(),
            quality = listOf(release.resolution, size).joinToString(" · "), warning = downloadError.takeIf { it.isNotBlank() },
            confirmLabel = appText(R.string.watch_download_size, size), tag = "confirm-movie-download", enabled = !queueing,
            onDismiss = { model.back() },
            onChange = if (s.selectedMetadata == null) null else if (model.isAutomaticPreparation) model::findMovieDownloadReleases else model::back,
        ) { enqueue { it.enqueue(s.config, release, handle, movie, s.selectedMetadata) } }
    }
    if (confirmationOnly) return
    detailsPath?.let { path ->
        AlertDialog(
            onDismissRequest = { detailsPath = null },
            title = { Text(appText(R.string.watch_episode_file)) },
            text = { Text(path, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { detailsPath = null },
                    modifier = Modifier.tvDialogStartFocus(tv).tvFocusRing(tv)) { Text(appText(R.string.watch_close)) }
            },
        )
    }
    val controls:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(tv) {
            if(additionalFiles) SettingsGroup(true) {SettingsCheckbox(appText(R.string.watch_other_files),showAll) {showAll=it}}
            Artwork(s.selectedMetadata,s.config,Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(18.dp)),backdrop=true,demo=s.selected?.id?.startsWith("demo:")==true)
            Text(file?.let { selectedFile ->
                val number = episodeNumber(selectedFile.path)
                number.episode?.takeIf { selectingEpisodes && !selectedFile.sample }?.let { appText(R.string.watch_episode_1, it) }
                    ?: fileLabel(selectedFile.path)
            } ?: if(selectingEpisodes) appText(R.string.watch_no_episode_selected) else appText(R.string.watch_choose_a_video_file),fontSize=20.sp,fontWeight=FontWeight.Bold)
        }
        if(!tv&&s.downloadSelection&&release!=null&&handle!=null) {
            val count=downloadFiles.size
            val label = when {
                count > 1 -> appText(R.string.watch_download_1, count)
                s.episodeDownload && count == 1 -> appText(R.string.watch_download_size, sizeLabel(downloadFiles.single().size))
                else -> appText(R.string.watch_download)
            }
            Action(label,false,Modifier.fillMaxWidth().testTag("file-download"),
                enabled=!s.config.demo&&!queueing&&count>0,icon=Icons.Outlined.FileDownload) {
                enqueue { it.enqueueFiles(s.config,release,handle,downloadFiles,s.selectedMetadata,season ?: implicitSeason,
                    episode.takeIf {count==1}) }
            }
        } else if(file!=null) {
            val p=positionByPath[file.path]
            if(p!=null&&tv) Text(appText(R.string.watch_saved_at_1_2, time(p.positionMs), if(p.completed) appText(R.string.watch_completed) else ""))
            if(!s.downloadSelection) {
                val onTv=!tv&&s.remotePlayback
                val label=if(onTv) remote.target?.name?.let {appText(R.string.watch_watch_on_tv_1, it)} ?: appText(R.string.watch_watch_on_tv) else appText(R.string.watch_watch)
                Action(if(launching) appText(R.string.watch_opening_video) else label+if(p!=null&&!p.completed) appText(R.string.watch_from_1, time(p.positionMs)) else "",
                    tv,Modifier.fillMaxWidth().testTag("file-continue"),enabled=!onTv||remote.canLaunch&&remote.profileKey==s.config.profileKey,
                    icon=Icons.Outlined.PlayArrow,loading=launching) {launch(file)}
            }
        } else Text(if(s.downloadSelection)appText(R.string.watch_choose_a_file_to_download) else appText(R.string.watch_choose_a_file_to_watch),color=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
    val header:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val error=launchError.ifBlank {downloadError.ifBlank {s.message}}
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        if(s.downloadSelection&&s.config.demo) Text(appText(R.string.watch_downloads_are_unavailable_in_demo_mode),color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(s.selectedMetadata?.title ?: s.selected?.displayTitle().orEmpty(),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=if(tv)2 else Int.MAX_VALUE,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (s.episodeDownload && episode != null && release != null) {
            Text("${appText(R.string.watch_episode_1, episode)} · ${release.resolution}",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(
            visible = seasons.isNotEmpty() || season != null || episode != null,
            enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(loadingItemEnter),
            exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Top) + fadeOut(loadingItemExit),
        ) {
            val seasonChoices:@Composable ()->Unit={
                LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    item {Pill(appText(R.string.watch_all_seasons),season==null,tv){season=null;episode=null;selection=null}}
                    items(seasons,key={it}) {number->Pill(appText(R.string.watch_season_1, number),season==number,tv){season=number;episode=null;selection=null}}
                }
                if(episode!=null)Pill(appText(R.string.watch_episode_1_show_all_episodes, episode),true,tv){episode=null;selection=null}
            }
            if(tv)SettingsGroup(true) {
                Column(Modifier.padding(12.dp).focusProperties {
                    onExit={if(requestedFocusDirection==FocusDirection.Down) fileListFocus.requestFocus()}
                }.focusGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {seasonChoices()}
            }
            else seasonChoices()
        }
        if (seasonFiles.isNotEmpty() && seasonToDownload != null && !s.config.demo) {
            Action(if (seasonToDownload == 0) appText(R.string.watch_download_specials_2) else appText(R.string.watch_download_season_1_2, seasonToDownload),
                false, Modifier.fillMaxWidth().testTag("file-download-season"),
                enabled = !queueing, icon = Icons.Outlined.FileDownload) { showDownloadSheet = true }
        } else if (!tv && s.downloadSelection && indexed != null && seasonToDownload != null && !s.config.demo) {
            Text(appText(R.string.watch_could_not_identify_the_season_s_files),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.episodeDownload && s.releaseSeason == null && indexed != null && videos.count { it.canDownload } != 1 && s.selectedMetadata != null) {
            TextButton(onClick = {
                if (model.isAutomaticPreparation) model.findMovieDownloadReleases() else model.back()
            }) { Text(appText(R.string.watch_choose_release)) }
        }
        if(!tv && additionalFiles) {
            TextButton(
                onClick = { showAll = !showAll },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    stateDescription = if (showAll) appText(R.string.watch_shown) else appText(R.string.watch_hidden)
                },
            ) {
                Icon(if (showAll) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(appText(R.string.watch_other_files))
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(selectingEpisodes)appText(R.string.watch_episodes) else appText(R.string.watch_video_files),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f).semantics{heading()})
            if(indexed!=null) Badge(videos.size.toString())
        }
        if(tv)Text(appText(R.string.watch_press_ok_to_select_an_episode_press),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
    Row(Modifier.fillMaxSize().padding(bottom=20.dp),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(tv)header()
            LazyColumn(Modifier.weight(1f).testTag("file-list")
                .then(if(tv) Modifier.focusRequester(fileListFocus).focusGroup() else Modifier),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=12.dp)) {
                if(!tv)item {header()}
                if(indexed==null) item(key = "file-loading") {
                    ListSkeleton(appText(R.string.watch_preparing_file_list), loadingItem(), thumbnail = !selectingEpisodes,
                        rowHeight = if (selectingEpisodes) 82.dp else 96.dp, badges = true, gap = 10.dp)
                }
                else if(visibleFiles.isEmpty())item {Empty(appText(R.string.watch_no_files_for_the_selected_season_or),appText(R.string.watch_try_another_season_or_show_all_episodes),tv,appText(R.string.watch_show_all_episodes)){season=null;episode=null;selection=null}}
                items(visibleFiles,key={it.serverFileId}) {f->
                    Box(loadingItem()) {
                        val selected=if(s.downloadSelection)f.serverFileId in downloadSelection.orEmpty() else selection==f.serverFileId
                        val number = episodeNumber(f.path)
                        val episode = number.copy(season = number.season ?: implicitSeason)
                        val showDetails = selectingEpisodes && !s.downloadSelection && f.video && !f.sample && episode.episode != null
                        FileCard(f,tv,selected,progress=positionByPath[f.path],multiSelect=s.downloadSelection,
                            showPath=!selectingEpisodes || episode.episode == null || episode in duplicateEpisodes || f.sample || s.downloadSelection,
                            onInspect=if(showDetails) ({ detailsPath = f.path }) else null,
                            modifier=if(tv&&f.serverFileId==initialFileId) Modifier.focusRequester(initialFileFocus) else Modifier) {
                            if(s.downloadSelection) {
                                if(f.canDownload&&!queueing) {
                                    val ids=downloadSelection.orEmpty()
                                    downloadSelection=if(selected)ids-f.serverFileId else ids+f.serverFileId
                                }
                            } else if(f.video&&!launching) {if(tv&&selection==f.serverFileId)launch(f) else selection=f.serverFileId}
                        }
                    }
                }
            }
        if(!tv&&(file!=null||s.downloadSelection)) controls()
        }
        if(tv) Box(Modifier.width(tvUnit(320f)).fillMaxHeight().verticalScroll(rememberScrollState())) {controls()}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadConfirmation(
    title: String, summary: String, quality: String, warning: String?, confirmLabel: String, tag: String,
    enabled: Boolean, onDismiss: () -> Unit, onChange: (() -> Unit)?, onConfirm: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = { if (enabled) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(quality, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (onChange != null) TextButton(onClick = onChange, enabled = enabled) {
                    Text(appText(R.string.watch_change_download_version))
                }
            }
            if (warning != null) Text(warning, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Action(confirmLabel, false, Modifier.fillMaxWidth().testTag(tag), enabled = enabled,
                icon = Icons.Outlined.FileDownload, onClick = onConfirm)
        }
    }
}

@Composable private fun LibraryCard(item:LibraryTitle,progress:Map<String,Progress>,state:WatchState,model:WatchModel,tv:Boolean,showMenu:Boolean=false,bookmarkOnly:Boolean=false,restoreFocus:Boolean=false,compact:Boolean=false,resumeArtHeight:Dp?=null,onOpen:()->Unit={},onFocus:()->Unit={}) {
    val e=item.entry
    var menu by remember {mutableStateOf(false)}
    if(menu) {
        AlertDialog(onDismissRequest={menu=false},title={Text(e.title)},text={Text(if(bookmarkOnly) appText(R.string.watch_remove_from_the_list) else appText(R.string.watch_your_viewing_progress_will_be_removed_the))},confirmButton={TextButton(modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),onClick={model.remove(item.records,bookmarkOnly);menu=false}) {Icon(Icons.Outlined.DeleteOutline,null);Spacer(Modifier.width(8.dp));Text(appText(R.string.watch_delete))}},dismissButton={TextButton(modifier=Modifier.heightIn(min=48.dp).tvDialogStartFocus(tv).tvFocusRing(tv),onClick={menu=false}) {Text(appText(R.string.watch_cancel_2))}})
    }
    val p=remember(item,progress) {item.progress(progress)}
    val config=state.config
    val catalogMetadata = remember(state.catalog, e.metadataId) { state.catalog.firstOrNull { it.id == e.metadataId } }
    val metadata = item.metadata ?: catalogMetadata
    val tmdbRating = metadata?.tmdbRating ?: catalogMetadata?.tmdbRating
    val requester=remember {FocusRequester()}
    LaunchedEffect(Unit) {if(tv&&restoreFocus) {withFrameNanos {};requester.requestFocus()}}
    val duration=p?.durationMs?.takeIf {it>0}
    val position=p?.positionMs?.coerceAtLeast(0L)
    val elapsed=position?.let {
        val watched=it.coerceAtMost(duration ?: it)
        if(compact) android.text.format.DateUtils.formatElapsedTime(watched/1000) else time(watched)
    }
    val episode=p?.episodeLabel()
    val number=p?.let {episodeNumber(it.path)}
    val compactEpisode=number?.season?.let { season ->
        number.episode?.let { appText(R.string.watch_library_season_episode, season, it) }
    }
    val progressText=if(episode!=null&&p.completed) appText(R.string.watch_watched)
    else if(compact&&episode==null&&elapsed!=null&&duration!=null) {
        appText(R.string.watch_1_of_2, elapsed, android.text.format.DateUtils.formatElapsedTime(duration/1000))
    } else elapsed
    val subtitle=listOfNotNull(episode,progressText).joinToString(" · ").ifEmpty {
        metadata?.let(::titleSubtitle) ?: e.source
    }
    val cardSubtitle=compactEpisode?.let { listOfNotNull(it,progressText).joinToString(" · ") } ?: subtitle
    val colors=MaterialTheme.colorScheme
    val surface=colors.surface
    val secondary=colors.onSurfaceVariant
    val track=colors.outline.copy(alpha=.48f)
    val alignResumeGrid = resumeArtHeight != null
    val artHeight=resumeArtHeight ?: when {tv&&compact->tvUnit(112f);tv->tvUnit(176f);compact->72.dp;else->96.dp}
    val demoArt=e.id.startsWith("demo:")&&metadata?.backdrop==null&&metadata?.poster==null
    val playbackProgress:(@Composable ()->Unit)? = if(position!=null&&duration!=null) {{
        val fraction by animateFloatAsState(
            (position.toFloat() / duration).coerceIn(0f, 1f), tween(200), label = "history-progress"
        )
        if (tv) {
            LinearProgressIndicator(
                progress={fraction},modifier=Modifier.padding(top=tvUnit(5f)).fillMaxWidth().height(tvUnit(5f)),
                trackColor=track,gapSize=0.dp,drawStopIndicator={},
            )
        } else {
            Box(
                Modifier.progressSemantics(fraction).padding(top=4.dp).fillMaxWidth().height(4.dp)
                    .clip(CircleShape).background(track),
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(MaterialTheme.colorScheme.primary,CircleShape))
            }
        }
    }} else null
    var focused by remember {mutableStateOf(false)}
    val cardModifier=Modifier.fillMaxWidth().focusRequester(requester)
        .onFocusChanged {focused=it.isFocused;if(it.isFocused)onFocus()}.testTag("library-${e.id}")
    NativeCard(tv,cardModifier,outlined=!bookmarkOnly,onLongClick={menu=true},onClick={onOpen();model.restore(e,p)}) {
        if(bookmarkOnly) {
            val frame = if(tv) Modifier.padding(TvPosterClearance).tvPosterFocus(focused) else Modifier
            Box(frame) {
                CinematicTitleTile(metadata,config,e.title,if(compact) "" else subtitle,"library-poster-${e.id}",demo=demoArt,
                    compactCaption=compact,artworkAlignment=Alignment.TopCenter,
                    progress=playbackProgress,action=if(showMenu&&!tv) {{
                        IconButton(onClick={menu=true},modifier=Modifier.align(Alignment.TopEnd)) {
                            Icon(Icons.Outlined.MoreVert,appText(R.string.watch_actions_for_1, e.title),
                                Modifier.background(Color(0xCC161B24),CircleShape).padding(4.dp),tint=Color.White)
                        }
                    }} else null)
            }
        } else Row(Modifier.fillMaxWidth().background(surface),
            verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(width=artHeight*PosterAspectRatio,height=artHeight).testTag("library-poster-${e.id}")) {
                Artwork(metadata,config,Modifier.matchParentSize(),backdrop=true,demo=demoArt,posterFirst=true)
            }
            Column(Modifier.weight(1f).padding(
                start=if(tv) tvUnit(24f) else 12.dp,end=if(tv) tvUnit(24f) else 12.dp,
                top=if(tv) tvUnit(20f) else 8.dp,bottom=if(tv) tvUnit(20f) else 8.dp
            ), verticalArrangement=Arrangement.spacedBy(if(tv) tvUnit(8f) else 4.dp)) {
                Row(verticalAlignment = if(alignResumeGrid) Alignment.Top else Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(e.title,Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=when {tv->tvUnit(25.6f).value.sp;compact->16.sp;else->18.sp},
                        lineHeight=when {tv->tvUnit(32f).value.sp;compact->20.sp;else->22.sp},color=colors.onSurface,
                        minLines=if(alignResumeGrid) 2 else 1,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    tmdbRating?.let { TmdbRatingBadge(it) }
                }
                if(cardSubtitle.isNotEmpty()) Text(cardSubtitle,
                    modifier=if(compactEpisode!=null) Modifier.clearAndSetSemantics {contentDescription=subtitle} else Modifier,
                    fontSize=if(tv) tvUnit(18f).value.sp else 14.sp,
                    lineHeight=if(tv) tvUnit(24f).value.sp else 18.sp,color=secondary,
                    maxLines=if(alignResumeGrid) 1 else Int.MAX_VALUE,overflow=if(alignResumeGrid) TextOverflow.Ellipsis else TextOverflow.Clip)
                playbackProgress?.invoke()
            }
            if(showMenu&&!tv) IconButton(onClick={menu=true}) {Icon(Icons.Outlined.MoreVert,appText(R.string.watch_actions_for_1, e.title))}
            else Icon(Icons.Outlined.PlayCircle,null,
                modifier=Modifier.padding(end=if(tv) tvUnit(24f) else 18.dp).size(if(tv) tvUnit(32f) else 24.dp),
                tint=colors.primary)
        }
    }
}

@Composable private fun LibraryHeaderActions(model: WatchModel, showLabels: Boolean, tv: Boolean, onHistoryFocus: (Boolean) -> Unit) {
    if (tv) {
        TvActionButton(appText(R.string.watch_history), Modifier.testTag("open-library-history").onFocusChanged { onHistoryFocus(it.isFocused) },
            secondary = true, icon = Icons.Outlined.History) {
            model.page(LibrarySection.History.route)
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(LibrarySection.Downloads to Icons.Outlined.FileDownload, LibrarySection.History to Icons.Outlined.History)
            .forEach { (section, icon) ->
                val open = { if (section == LibrarySection.Downloads) model.openDownloads() else model.page(section.route) }
                val modifier = Modifier.testTag("open-${section.route}")
                if (showLabels) {
                    FilledTonalButton(
                        onClick = open,
                        modifier = modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(icon, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(section.title, style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    FilledTonalIconButton(onClick = open, modifier = modifier.size(48.dp)) {
                        Icon(icon, section.title)
                    }
                }
            }
    }
}

@Composable private fun LibraryOverview(
    state: WatchState, library: WatchModel.LibrarySnapshot?, model: WatchModel, tv: Boolean, allowAutoFocus: Boolean,
) {
    val ratings by rememberTitleRatings(state.config, model.titleRatings)
    val top = ratings?.getOrNull().orEmpty().take(2)
    val continuing = remember(library) {
        library?.titles.orEmpty().filter { it.isContinuing(library?.continuingTitleKeys.orEmpty()) }.take(2)
    }
    val watchLater = remember(library) { library?.titles.orEmpty().filter { it.entry.bookmarked }.take(3) }
    val listState = rememberLazyListState()
    val gap = if (tv) tvUnit(16f) else 8.dp
    val sectionGap = if (tv) gap else 12.dp
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val restore = remember { opened.takeIf { tv && allowAutoFocus } }
    val preview: @Composable (LibraryTitle, LibrarySection, Dp?) -> Unit = { item, section, artHeight ->
        val key = "${section.route}:${item.key}"
        LibraryCard(item, library?.latestProgress.orEmpty(), state, model, tv,
            bookmarkOnly = section == LibrarySection.WatchLater, compact = true, resumeArtHeight = artHeight,
            restoreFocus = restore == key, onOpen = { opened = key })
    }
    val rated: @Composable (TitleRating) -> Unit = { rating ->
        val key = "${LibrarySection.Top.route}:${rating.title.id}"
        RatedTitleCard(rating, state.config, model, tv, compact = true,
            restoreFocus = restore == key, onOpen = { opened = key })
    }
    val heading: @Composable (LibrarySection) -> Unit = { section ->
        LibraryOverviewHeading(section, model, tv, restore == section.route, onOpen = { opened = section.route })
    }
    val continueHint: @Composable () -> Unit = {
        if (library == null) ListSkeleton(appText(R.string.watch_loading_library), rows = 2, thumbnail = true)
        else EmptyStateHint(
            appText(R.string.watch_keep_watching),
            appText(if (state.config.managed) R.string.watch_movies_and_series_you_start_watching_will
                else R.string.watch_continue_with_server_hint),
            Icons.Outlined.PlayCircleOutline,
        )
    }
    val watchLaterCards: @Composable (Modifier, Dp) -> Unit = { modifier, spacing ->
        LoadingLayout(library == null, modifier) {
            if (watchLater.isNotEmpty()) LibraryPreviewRow(watchLater, columns = 3, gap = spacing) {
                key(it.key) { preview(it, LibrarySection.WatchLater, null) }
            } else if (library == null) {
                MediaSkeleton(appText(R.string.watch_loading_library), columns = 3, gap = spacing)
            } else EmptyStateHint(
                appText(R.string.watch_save_a_movie_or_series_for_later), appText(R.string.watch_add_to_watchlist_hint),
                Icons.Outlined.BookmarkBorder,
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val expanded = maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val paneWidth = maxWidth.coerceAtMost(if (expanded) 1080.dp else 640.dp)
        val pane = if (tv && !expanded) Modifier else Modifier.widthIn(max = paneWidth)
        LazyColumn(
            pane.fillMaxSize().testTag("library-overview").then(if(tv) Modifier.focusRestorer() else Modifier),
            state = listState,
            contentPadding = PaddingValues(top = 8.dp, bottom = (if(tv) tvUnit(32f) else 16.dp) + LocalFloatingNavigationClearance.current),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (expanded) item {
                val columnGap = 24.dp
                val cardGap = 12.dp
                val watchLaterWeight = if (tv) .54f else .57f
                val posterWidth = ((paneWidth - columnGap) * watchLaterWeight - cardGap * 2) / 3
                val resumeHeight = ((posterWidth / PosterAspectRatio - cardGap) / 2).coerceAtLeast(88.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(columnGap)) {
                    Column(Modifier.weight(1f - watchLaterWeight), verticalArrangement = Arrangement.spacedBy(cardGap)) {
                        heading(LibrarySection.Continue)
                        LoadingLayout(library == null, gap = cardGap) {
                            if (continuing.isEmpty()) continueHint()
                            continuing.forEach { key(it.key) { preview(it, LibrarySection.Continue, resumeHeight) } }
                        }
                    }
                    Column(Modifier.weight(watchLaterWeight), verticalArrangement = Arrangement.spacedBy(cardGap)) {
                        heading(LibrarySection.WatchLater)
                        watchLaterCards(Modifier, cardGap)
                    }
                }
            } else {
                item { heading(LibrarySection.Continue) }
                item(key = "library-continue") {
                    LoadingLayout(library == null, gap = gap) {
                        when {
                            continuing.isEmpty() -> continueHint()
                            tv -> LibraryPreviewRow(continuing, columns = 2, gap = gap) { preview(it, LibrarySection.Continue, null) }
                            else -> continuing.forEach { key(it.key) { preview(it, LibrarySection.Continue, null) } }
                        }
                    }
                }

                item { Box(Modifier.padding(top = sectionGap)) { heading(LibrarySection.WatchLater) } }
                item(key = "library-watch-later") {
                    watchLaterCards(Modifier.widthIn(max = if(tv) tvUnit(650f) else 468.dp), gap)
                }
            }

            item { Box(Modifier.padding(top = sectionGap)) { heading(LibrarySection.Top) } }
            item(key = "library-ratings") {
                LoadingLayout(ratings == null, gap = gap) {
                    when {
                        ratings == null -> {
                            val label = appText(R.string.watch_loading_ratings)
                            if (tv || expanded) MediaSkeleton(label, columns = 2, gap = gap)
                            else ListSkeleton(label, rows = 2, thumbnail = true, gap = gap)
                        }
                        ratings?.isFailure == true -> OperationMessage(appText(R.string.watch_could_not_load_ratings), error = true)
                        top.isEmpty() -> EmptyStateHint(
                            appText(R.string.watch_rate_a_title),
                            appText(if (tv) R.string.watch_rate_a_title_tv_hint else R.string.watch_rate_a_title_phone_hint),
                            Icons.Outlined.StarBorder,
                        )
                        tv || expanded -> LibraryPreviewRow(top, columns = 2, gap = if (expanded) 12.dp else gap) { rated(it) }
                        else -> top.forEach { key(it.title.id) { rated(it) } }
                    }
                }
            }
        }
    }
}

@Composable private fun <T> LibraryPreviewRow(
    cards: List<T>, columns: Int, gap: Dp, modifier: Modifier = Modifier, content: @Composable (T) -> Unit,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        cards.forEach { card -> Box(Modifier.weight(1f)) { content(card) } }
        repeat(columns - cards.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable private fun LibraryOverviewHeading(
    section: LibrarySection, model: WatchModel, tv: Boolean, restoreFocus: Boolean, onOpen: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (restoreFocus) { withFrameNanos {}; focus.requestFocus() } }
    val label = if (section == LibrarySection.Top) appText(R.string.watch_all_ratings) else appText(R.string.watch_full_list)
    val open = { onOpen(); model.page(section.route) }
    val button = Modifier.testTag("open-${section.route}").focusRequester(focus).semantics {
        contentDescription = appText(R.string.watch_open_1, section.title)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(section.title, Modifier.weight(1f).semantics { heading() },
            style = if (tv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
        if (tv) TvActionButton(label, button, secondary = true, icon = Icons.Outlined.ChevronRight, onClick = open)
        else TextButton(onClick = open, modifier = button, contentPadding = PaddingValues(start = 8.dp)) {
            Text(label)
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp))
        }
    }
}

@Composable private fun LibraryScreen(libraryState:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,tv:Boolean,allowAutoFocus:Boolean,tab:LibrarySection) {
    var returnFocusId by rememberSaveable {mutableStateOf<String?>(null)}
    val restoreFocusId=remember {returnFocusId.takeIf {allowAutoFocus}}
    val filtered=remember(library,tab) {
        library?.titles.orEmpty().filter {entry->
            when(tab) {
                LibrarySection.WatchLater -> entry.entry.bookmarked
                LibrarySection.Continue -> entry.isContinuing(library?.continuingTitleKeys.orEmpty())
                else -> entry.entry.openedAt>0
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bookmarkOnly=tab==LibrarySection.WatchLater
        val columns = if (tv) 4 else ((maxWidth + 12.dp) / 172.dp).toInt().coerceIn(2, 7)
        val cards=remember(filtered,bookmarkOnly,columns) {filtered.chunked(if(bookmarkOnly) columns else 1)}
        if(tab==LibrarySection.Top) {
            key(libraryState.config.titleRatingScope) {
                PersonalTop(libraryState.config, model, tv, restoreFocusId) { returnFocusId = it }
            }
        } else if(tab==LibrarySection.Downloads&&!tv) OfflineScreen(libraryState.config, onOpenMovie = model::openDownloadedMovie) else LazyColumn(contentPadding=PaddingValues(top=8.dp,bottom=8.dp+LocalFloatingNavigationClearance.current),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            if(library==null) item(key = "library-loading") {
                val label = appText(R.string.watch_loading_library)
                if (bookmarkOnly) MediaSkeleton(label, columns, loadingItem())
                else ListSkeleton(label, loadingItem(), thumbnail = true)
            }
            else if(filtered.isEmpty()) item { Empty(appText(R.string.watch_nothing_here_yet),if(bookmarkOnly) appText(R.string.watch_save_a_movie_or_series_for_later) else if(!libraryState.config.managed) appText(R.string.watch_direct_connection_does_not_save_viewing_history) else appText(R.string.watch_what_you_watch_will_appear_here),tv,onClick={model.page("search")}) }
            items(cards,key={it.first().key}) {row ->
                Row(loadingItem().fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    row.forEach {e ->
                        Box(Modifier.weight(1f)) {
                            LibraryCard(e,library?.latestProgress.orEmpty(),libraryState,model,tv,
                                showMenu=tab!=LibrarySection.Continue,bookmarkOnly=bookmarkOnly,
                                restoreFocus=restoreFocusId==e.key,onOpen={returnFocusId=e.key})
                        }
                    }
                    if(bookmarkOnly) repeat(columns-row.size) {Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
}
@Composable private fun SettingsScreen(s:WatchState,model:WatchModel,tv:Boolean,showIntro:Boolean=true,section:String?=null,registerBack: (((() -> Unit)?) -> Unit)?=null) {
    val context=LocalContext.current
    val serverSearch=section=="search"&&s.config.managed
    var c by remember { mutableStateOf(model.draftConfig?.takeIf {!serverSearch||it.profileKey==s.config.profileKey} ?: s.config) }
    var metadataToken by remember { mutableStateOf(model.draftMetadata) }; var key by remember { mutableStateOf(model.draftKey) }; var user by remember { mutableStateOf(model.draftUser) }; var password by remember { mutableStateOf(model.draftPassword) }
    var stopConfirmation by remember {mutableStateOf(false)}
    fun applySettings() {
        if(c.torrServer!=s.config.torrServer&&PlaybackActivity.hasActivePlayback()) stopConfirmation=true
        else model.save(c,key,user,password,metadataToken,section)
    }
    if(stopConfirmation) AlertDialog(onDismissRequest={stopConfirmation=false},title={Text(appText(R.string.watch_stop_playback_and_apply_settings))},text={Text(appText(R.string.watch_the_torrserver_address_is_changing_your_viewing))},confirmButton={TextButton(onClick={stopConfirmation=false;PlaybackActivity.stopActivePlayback();model.save(c,key,user,password,metadataToken,section)}) {Text(appText(R.string.watch_stop_and_apply))}},dismissButton={TextButton(onClick={stopConfirmation=false}) {Text(appText(R.string.watch_cancel_2))}})
    var leave by remember {mutableStateOf(false)}
    var baseline by remember {mutableStateOf(listOf("","","",""))}
    var preview by remember { mutableStateOf<Config?>(null) }; var importError by remember { mutableStateOf("") }
    if(importError.isNotBlank()) {
        AlertDialog(onDismissRequest={importError=""},title={Text(appText(R.string.watch_import_and_export))},text={Text(importError)},
            confirmButton={TextButton(modifier=Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),onClick={importError=""}) {Text(appText(R.string.watch_got_it))}})
    }
    LaunchedEffect(Unit) { if(model.draftConfig==null) { metadataToken=model.secrets.get("tmdb"); key=model.secrets.get("jackett:${s.config.jackett}");user=model.secrets.get("torrUser:${s.config.torrServer}");password=model.secrets.get("torrPassword:${s.config.torrServer}") }; baseline=listOf(model.secrets.get("jackett:${s.config.jackett}"),model.secrets.get("torrUser:${s.config.torrServer}"),model.secrets.get("torrPassword:${s.config.torrServer}"),model.secrets.get("tmdb")) }
    LaunchedEffect(c,key,user,password,metadataToken) {
        model.draftConfig=c
        if(!serverSearch) {model.draftKey=key;model.draftUser=user;model.draftPassword=password;model.draftMetadata=metadataToken}
    }
    val editorImeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
    val dirty=c!=s.config||(!serverSearch&&listOf(key,user,password,metadataToken)!=baseline)
    val requestBack=rememberUpdatedState<()->Unit>({if(dirty) leave=true else {model.discardDraft();model.back()}})
    DisposableEffect(Unit) {registerBack?.invoke {requestBack.value()};onDispose {registerBack?.invoke(null)}}
    BackHandler((tv||dirty)&&!editorImeVisible) {requestBack.value()}
    if(leave) AlertDialog(onDismissRequest={leave=false},title={Text(appText(R.string.watch_save_changes))},text={Text(appText(R.string.watch_your_changes_haven_t_been_applied_yet))},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={leave=false;applySettings()}) {Text(appText(R.string.watch_save))}},dismissButton={Row {TextButton(modifier=Modifier.tvFocusRing(tv),onClick={leave=false;model.discardDraft();model.back()}) {Text(appText(R.string.watch_discard))};TextButton(modifier=Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),onClick={leave=false}) {Text(appText(R.string.watch_cancel_2))}}})
    val export=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> val uri=result.data?.data?.takeIf {result.resultCode==android.app.Activity.RESULT_OK}; if(uri!=null) context.contentResolver.openOutputStream(uri)?.use { it.write(encodeConfig(c.copy(torrServer=normalizeDirectAddress(c.torrServer)),includeAccount=false).toByteArray()) } }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> val uri=result.data?.data?.takeIf {result.resultCode==android.app.Activity.RESULT_OK}; if(uri!=null) try {
        val raw=context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes().also { b -> require(b.size<65536) }) }; preview=decodeConfig(raw)
    } catch(_:Exception) {importError=appText(R.string.watch_could_not_import_configuration)} }
    fun urlError(raw:String)=raw.isNotBlank()&&runCatching {endpoint(raw)}.isFailure
    fun changed(new:Config) { c=new; model.invalidateChecks() }
    var setupStep by rememberSaveable {mutableIntStateOf(1)}
    val setup=!tv&&!s.configured
    val searchSettings=section=="search"
    val editorScroll=rememberLazyListState()
    val initialFormFocus=remember {FocusRequester()}
    val editorWindow=LocalWindowInfo.current
    LaunchedEffect(tv,section,editorWindow) {
        if(tv&&(searchSettings||section=="server")) {
            snapshotFlow { editorWindow.isWindowFocused }.first { it }
            editorScroll.scrollToItem(0)
            withFrameNanos {}
            initialFormFocus.requestFocus()
        }
    }
    val canCheckSearch=c.managed||(!urlError(c.jackett)&&c.hasSearchIndexerIds()&&
        (c.releaseApi!="prowlarr"||c.jackett.isNotBlank()))
    BackHandler(setup&&setupStep==2&&!editorImeVisible) {setupStep=1}
    Row(Modifier.fillMaxSize().then(if(tv&&!s.configured) Modifier.padding(horizontal=tvUnit(80f)) else Modifier),
        horizontalArrangement=if(searchSettings) Arrangement.Center else Arrangement.spacedBy(32.dp)) {
    if(tv&&showIntro) Column(Modifier.weight(.8f).padding(top=32.dp),verticalArrangement=Arrangement.spacedBy(24.dp)) {
        Wordmark();Spacer(Modifier.height(24.dp));Text(if(s.configured) appText(R.string.watch_set_up_nyour_sources) else appText(R.string.watch_your_movies_nyour_sources),fontSize=36.sp,lineHeight=44.sp,fontWeight=FontWeight.Bold)
        Text(appText(R.string.watch_jackett_finds_releases_ntorrserver_prepares_the_stream),fontSize=18.sp,lineHeight=28.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Badge(appText(R.string.watch_connections),true)
    }
    LazyColumn(Modifier.weight(1f,fill=!searchSettings).then(if(searchSettings) Modifier.widthIn(max=760.dp).fillMaxWidth() else Modifier).testTag("settings-list"),
        state=editorScroll,verticalArrangement=Arrangement.spacedBy(16.dp),contentPadding=PaddingValues(horizontal=if(!tv&&!s.configured)20.dp else 0.dp,vertical=24.dp)) {
        if(setup)item {Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(appText(R.string.watch_step_1_of_2, setupStep),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            Heading(if(setupStep==1)appText(R.string.watch_add_a_release_source) else appText(R.string.watch_connect_torrserver))
        }} else if(section==null)item{Heading(appText(R.string.watch_connections))}
        if(searchSettings) {
            item {ReleaseSearchModeSettings(c,tv,initialFormFocus,::changed)}
        }
        if((!setup||setupStep==1)&&(section==null||searchSettings))item {SettingsCard(if(searchSettings) appText(R.string.watch_connection) else appText(R.string.watch_release_source),Icons.Outlined.Search,tv){
            if(c.managed) {
                val account by model.managed.state.collectAsStateWithLifecycle()
                SettingsHint(appText(R.string.watch_the_mjwatch_server_administrator_configures_the_available))
                if(account.scope==c.scope&&account.me?.optString("role")=="admin") {
                    Action(appText(R.string.watch_manage_search),tv,secondary=true,icon=Icons.Outlined.Tune){model.page("server-prowlarr")}
                }
            } else {
            if(!searchSettings) Text(appText(R.string.watch_search_finds_releases_to_watch),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val addressLabel=when {
                c.releaseApi=="prowlarr" -> appText(R.string.watch_prowlarr_address)
                else -> appText(R.string.watch_search_provider_address)
            }
            NavigationTextField(c.jackett,{key="";changed(c.copy(jackett=it))},label={Text(addressLabel)},isError=urlError(c.jackett),supportingText={Text(when {
                urlError(c.jackett) -> appText(R.string.watch_enter_an_http_or_https_address_without)
                c.releaseApi=="prowlarr" -> appText(R.string.watch_enter_your_prowlarr_base_url)
                c.releaseApi=="torznab" -> appText(R.string.watch_enter_your_jackett_base_url)
                else -> appText(R.string.watch_enter_your_jackett_base_url)
            })},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(key,{key=it;model.invalidateChecks()},appText(R.string.watch_api_key_if_required))
            if(c.releaseApi=="prowlarr") {
                NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text(appText(R.string.watch_prowlarr_indexer_ids))},
                    isError=c.indexers.isNotBlank()&&!c.hasSearchIndexerIds(),supportingText={Text(appText(R.string.watch_enter_numeric_ids_separated_by_commas_for))},
                    modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            }
            }
            Action(appText(R.string.watch_test_search),tv,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.Refresh,enabled=canCheckSearch,loading=s.checkingJackett){model.check(true,c,key,user,password)}
            OperationMessage(s.checkJackett)
        }}
        if((!setup||setupStep==2)&&(section==null||section=="server"))item {SettingsCard(appText(R.string.watch_video_server),Icons.Outlined.Dns,tv){
            NavigationTextField(c.torrServer,{user="";password="";changed(c.copy(torrServer=it))},label={Text(appText(R.string.watch_torrserver_address))},isError=runCatching{endpoint(normalizeDirectAddress(c.torrServer))}.isFailure&&c.torrServer.isNotBlank(),supportingText={Text(if(runCatching{endpoint(normalizeDirectAddress(c.torrServer))}.isFailure&&c.torrServer.isNotBlank())appText(R.string.watch_enter_an_http_or_https_url_without) else runCatching{appText(R.string.watch_resulting_address_1, normalizeDirectAddress(c.torrServer))}.getOrDefault(appText(R.string.watch_enter_an_ip_address_or_full_url)))},modifier=Modifier.fillMaxWidth().then(if(tv&&section=="server") Modifier.focusRequester(initialFormFocus) else Modifier).tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SettingsHint(appText(R.string.watch_ip_addresses_without_a_port_use_8090))
            SettingsToggle(appText(R.string.watch_allow_local_http),c.localHttp,{changed(c.copy(localHttp=it))},description=appText(R.string.watch_for_a_server_on_your_local_network))
            Action(appText(R.string.watch_test_torrserver),tv,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.Refresh,loading=s.checkingTorr){model.check(false,c,key,user,password)}
            OperationMessage(s.checkTorr)
        }}
        if(searchSettings&&!c.managed)item {SettingsDisclosure(appText(R.string.watch_advanced_options),if(c.releaseApi=="prowlarr") appText(R.string.watch_local_http) else appText(R.string.watch_indexers_and_local_http),Icons.Outlined.Tune,tv){
            if(c.releaseApi!="prowlarr") NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text(appText(R.string.watch_indexers_optional))},supportingText={Text(appText(R.string.watch_leave_blank_to_use_all_sources))},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),shape=MaterialTheme.shapes.small)
            SettingsToggle(appText(R.string.watch_allow_local_http),c.localHttp,{changed(c.copy(localHttp=it))},description=appText(R.string.watch_for_a_source_on_your_local_network))
        }}
        if(section=="server")item {SettingsDisclosure(appText(R.string.watch_server_authentication),if(user.isNotBlank()||password.isNotBlank())appText(R.string.watch_authentication_configured) else appText(R.string.watch_basic_auth_credentials),Icons.Outlined.Lock,tv,initiallyOpen=user.isNotBlank()||password.isNotBlank()){
            NavigationTextField(user,{user=it;model.invalidateChecks()},label={Text(appText(R.string.watch_basic_auth_username_optional))},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(password,{password=it;model.invalidateChecks()},appText(R.string.watch_torrserver_password))
            SettingsHint(appText(R.string.watch_leave_the_fields_blank_if_torrserver_does))
        }}
        if(section=="catalog")item {SettingsCard(appText(R.string.watch_catalog_and_artwork),Icons.Outlined.Movie,tv){
            SettingsToggle(appText(R.string.watch_tmdb_catalog),c.metadataProvider=="tmdb",{changed(c.copy(metadataProvider=if(it)"tmdb" else "none"))},description=appText(R.string.watch_movies_series_descriptions_and_posters))
            if(c.metadataProvider=="tmdb")SecretField(metadataToken,{metadataToken=it},"TMDB Read Access Token")
            SettingsHint(appText(R.string.watch_release_search_works_without_the_catalog_the))
        }}
        if(section==null)item {SettingsCard(appText(R.string.watch_playback_mode),Icons.Outlined.PlayCircleOutline,tv){
            SettingsToggle(appText(R.string.watch_demo_with_local_video),c.demo,{changed(c.copy(demo=it))},description=appText(R.string.watch_try_the_interface_and_player_without_connecting))
        }}
        if(setup&&setupStep==1&&!c.demo)item {Action(appText(R.string.watch_next_torrserver),false,Modifier.fillMaxWidth(),enabled=!urlError(c.jackett),icon=Icons.Outlined.ArrowForward){setupStep=2}}
        if(section==null)item {SettingsDisclosure(appText(R.string.watch_advanced_settings),appText(R.string.watch_protocol_authentication_catalog_and_theme),Icons.Outlined.Tune,tv){
            if(c.releaseApi!="prowlarr") NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text(appText(R.string.watch_indexers_optional))},supportingText={Text(appText(R.string.watch_leave_blank_to_use_all_sources))},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),shape=MaterialTheme.shapes.small)
            NavigationTextField(user,{user=it;model.invalidateChecks()},label={Text(appText(R.string.watch_basic_auth_username_optional))},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(password,{password=it;model.invalidateChecks()},appText(R.string.watch_torrserver_password))
            SettingsToggle(appText(R.string.watch_tmdb_catalog),c.metadataProvider=="tmdb",{changed(c.copy(metadataProvider=if(it)"tmdb" else "none"))})
            if(c.metadataProvider=="tmdb")SecretField(metadataToken,{metadataToken=it},"TMDB Read Access Token")
            Text(appText(R.string.watch_appearance),style=MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("system" to appText(R.string.watch_system_default),"dark" to appText(R.string.watch_dark),"light" to appText(R.string.watch_light)).forEach{(id,label)->Pill(label,c.theme==id,tv){c=c.copy(theme=id)}}}
        }}
        if(section!=null||!setup||setupStep==2||c.demo)item {Action(if(s.busy)appText(R.string.watch_saving) else if(section==null)appText(R.string.watch_save_and_continue) else appText(R.string.watch_save),tv,Modifier.fillMaxWidth(),enabled=!s.busy&&(!searchSettings||canCheckSearch),icon=Icons.Outlined.Check,loading=s.busy){applySettings()}}
        if(s.message.isNotBlank())item {OperationMessage(s.message,error=true)}
        if(section==null)item {SettingsCard(appText(R.string.watch_transfer_settings),Icons.Outlined.ImportExport,tv){
            Action(appText(R.string.watch_import_configuration),tv,secondary=true,icon=Icons.Outlined.FileDownload) {try {val request=filePickerIntent(context,ActivityResultContracts.OpenDocument().createIntent(context,arrayOf("application/json")));if(request==null) importError=appText(R.string.watch_no_file_picker_is_available_connect_by) else importer.launch(request)} catch(_:android.content.ActivityNotFoundException) {importError=appText(R.string.watch_no_file_picker_is_available_connect_by)}}
            TextButton(onClick={if(!urlError(c.jackett)&&(c.torrServer.isBlank()||runCatching {endpoint(normalizeDirectAddress(c.torrServer))}.isSuccess)) try {val request=filePickerIntent(context,ActivityResultContracts.CreateDocument("application/json").createIntent(context,"mjwatch-config.json"));if(request==null) importError=appText(R.string.watch_no_app_can_save_this_file_use) else export.launch(request)} catch(_:android.content.ActivityNotFoundException) {importError=appText(R.string.watch_no_app_can_save_this_file_use)} else importError=appText(R.string.watch_correct_the_addresses_before_exporting)}) {Text(appText(R.string.watch_export_configuration))}
            SettingsHint(appText(R.string.watch_the_export_excludes_keys_and_passwords_you))
        }}
        if(section==null)item {Text(appText(R.string.watch_mjwatch_1_optional_tmdb_catalog_this_product, model.updates.versionName),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
    }
    preview?.let { imported -> AlertDialog(onDismissRequest={preview=null},title={Text(appText(R.string.watch_apply_configuration))},text={Text(appText(R.string.watch_jackett_1_nindexers_2_ntorrserver_3_nenter, imported.jackett, imported.indexers, imported.torrServer))},confirmButton={TextButton(onClick={c=imported.copy(serverId="",userId="");key="";user="";password="";preview=null;model.invalidateChecks()}) {Text(appText(R.string.watch_fill_in_settings))}},dismissButton={TextButton(onClick={preview=null}) {Text(appText(R.string.watch_cancel_2))}}) }
}
@Composable private fun SecretField(value:String,onChange:(String)->Unit,label:String) =
    ServerSecret(value,onChange,label,modifier=Modifier)
internal fun time(ms:Long):String = "%d:%02d".format(ms/60000,ms/1000%60)

@Composable private fun SettingsOverview(s:WatchState,model:WatchModel,tv:Boolean,sectionFocus:FocusRequester,onExit:()->Unit) {
    var selectedSection by rememberSaveable {mutableIntStateOf(R.string.watch_connections)}
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var themes by remember {mutableStateOf(false)}
    if(themes) AlertDialog(onDismissRequest={themes=false},title={Text(appText(R.string.watch_theme))},text={Column {listOf("system" to appText(R.string.watch_system_default_2),"dark" to appText(R.string.watch_dark),"light" to appText(R.string.watch_light)).forEach {(id,label)->PreferenceChoice(label,s.config.theme==id) {scope.launch {Settings(context).save(s.config.copy(theme=id))};themes=false}}}},confirmButton={TextButton(onClick={themes=false}) {Text(appText(R.string.watch_close))}})
    val appearance:@Composable ()->Unit={SettingsCard(appText(R.string.watch_app_theme),Icons.Outlined.Palette,tv) {
        Text(appText(R.string.watch_choose_the_appearance_for_this_device),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        listOf("system" to appText(R.string.watch_system_default_2),"dark" to appText(R.string.watch_dark),"light" to appText(R.string.watch_light)).forEach {(id,label)->PreferenceChoice(label,s.config.theme==id,tv) {scope.launch {Settings(context).save(s.config.copy(theme=id))}}}
        SettingsDivider()
        AppLanguageSetting(tv)
    }}
    if(tv) {
        val sections = listOfNotNull(R.string.watch_connections, R.string.watch_account.takeIf { s.config.managed },
            R.string.watch_playback, R.string.watch_appearance, R.string.watch_about)
        val section = selectedSection.takeIf { it in sections } ?: sections.first()
        val panelFocus=remember {FocusRequester()}
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
            Column(Modifier.width(tvUnit(320f)).verticalScroll(rememberScrollState()).focusProperties {
                onEnter={if(requestedFocusDirection==FocusDirection.Left) sectionFocus.requestFocus()}
            }.focusGroup(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                sections.forEach {id->
                    val active=section==id
                    Action(appText(id),true,Modifier.fillMaxWidth().then(if(active) Modifier.focusRequester(sectionFocus) else Modifier)
                        .focusProperties {right=panelFocus}
                        .onFocusChanged {if(it.isFocused) selectedSection=id}
                        .semantics {selected=active;role=Role.Tab},secondary=!active) {selectedSection=id}
                }
                Action(appText(R.string.watch_exit_app),true,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.ExitToApp,onClick=onExit)
            }
            val sectionScroll=key(section) {rememberScrollState()}
            Column(Modifier.weight(1f).tvPaneEntrance(section).verticalScroll(sectionScroll).padding(vertical=4.dp)
                .focusRequester(panelFocus).focusGroup(),verticalArrangement=Arrangement.spacedBy(16.dp)) {when(section) {
                R.string.watch_connections->SettingsCard(appText(R.string.watch_sources_and_server),Icons.Outlined.Hub,true){ConnectionLinks(s,model,true)}
                R.string.watch_account->AccountLinks(s,model,true)
                R.string.watch_playback->{PlaybackPreferences(true,model);VideoBackdropSettings(true)}
                R.string.watch_appearance->appearance()
                else->Column(verticalArrangement=Arrangement.spacedBy(20.dp)) {Wordmark();UpdateLink(model,true);if(!s.config.managed)DeviceSettingsLink(model,true);Text(appText(R.string.watch_optional_tmdb_catalog_this_product_uses_the))}
            }}
        }
        return
    }
    LazyColumn(Modifier.testTag("settings-list"),verticalArrangement=Arrangement.spacedBy(20.dp),contentPadding=PaddingValues(top=16.dp,bottom=16.dp+LocalFloatingNavigationClearance.current)) {
        item {SettingsCard(appText(R.string.watch_sources_and_server),Icons.Outlined.Hub,false){ConnectionLinks(s,model,false)}}
        if(s.config.managed)item {SettingsCard(appText(R.string.watch_account),Icons.Outlined.PersonOutline,false){AccountLinks(s,model,false)}}
        item {PlaybackPreferences(false,model)}
        if (!s.config.demo && s.config.metadataProvider == "tmdb") item {ReleaseNotificationSetting(s.config)}
        item {SettingsCard(appText(R.string.watch_appearance),Icons.Outlined.Contrast,false) {
            SettingsGroup(false) {
                SettingsActionRow(Icons.Outlined.Palette,appText(R.string.watch_theme),when(s.config.theme) {"dark"->appText(R.string.watch_dark);"light"->appText(R.string.watch_light);else->appText(R.string.watch_system_default_2)},false) {themes=true}
                SettingsDivider()
                AppLanguageSetting(false)
            }
        }}
        item {SettingsCard(appText(R.string.watch_app),Icons.Outlined.Info,false) {
            SettingsGroup(false) {
                SettingsActionRow(Icons.Outlined.Storage,appText(R.string.watch_storage_and_cache),appText(R.string.watch_usage_and_cleanup),false){model.page("settings-storage")}
                SettingsDivider()
                UpdateLink(model,false)
                if(!s.config.managed) {
                    SettingsDivider()
                    DeviceSettingsLink(model,false)
                }
            }
        }}
        item {Action(appText(R.string.watch_exit_app),false,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.ExitToApp,onClick=onExit)}
        item {Text(appText(R.string.watch_mjwatch_1_noptional_tmdb_catalog_this_product, model.updates.versionName),color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=12.sp)}
    }
}
@Composable private fun PlaybackPreferences(tv:Boolean,model:WatchModel) {
    val context=LocalContext.current
    val prefs=remember {context.getSharedPreferences("playback-preferences",0)}
    var audio by remember {mutableStateOf(prefs.getString("audio-language",null))}
    var subtitlesOff by remember {mutableStateOf(prefs.getBoolean("subtitles-off",false))}
    var quality by remember {mutableStateOf(prefs.getString("quality","Все") ?: "Все")}
    var qualityDialog by remember {mutableStateOf(false)}
    if(qualityDialog) AlertDialog(onDismissRequest={qualityDialog=false},title={Text(appText(R.string.watch_release_quality))},text={Column {listOf("Все","720p","1080p","2160p").forEach {label->PreferenceChoice(releaseFacetLabel(label),quality==label,tv) {quality=label;prefs.edit().putString("quality",label).apply();model.preferencesChanged();qualityDialog=false}}}},confirmButton={TextButton(onClick={qualityDialog=false}) {Text(appText(R.string.watch_close))}})
    var dialog by remember {mutableStateOf(false)}
    if(dialog) AlertDialog(onDismissRequest={dialog=false},title={Text(appText(R.string.watch_audio_language))},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {listOf(null to appText(R.string.watch_auto),"ru" to appText(R.string.watch_russian),"en" to appText(R.string.watch_english),"ja" to appText(R.string.watch_japanese)).forEach {(id,label)->PreferenceChoice(label,audio==id,tv) {audio=id;prefs.edit().putString("audio-language",id).apply();model.preferencesChanged();dialog=false}}}},confirmButton={TextButton(onClick={dialog=false}) {Text(appText(R.string.watch_close))}})
    var subtitles by remember {mutableStateOf(prefs.getString("subtitle-language",null))}
    var subtitleDialog by remember {mutableStateOf(false)}
    val subtitleLabel=if(subtitlesOff) appText(R.string.watch_off) else when(subtitles) {"ru"->appText(R.string.watch_russian);"en"->appText(R.string.watch_english);else->appText(R.string.watch_automatic)}
    if(subtitleDialog) AlertDialog(onDismissRequest={subtitleDialog=false},title={Text(appText(R.string.watch_subtitles))},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("auto" to appText(R.string.watch_automatic),"off" to appText(R.string.watch_off),"ru" to appText(R.string.watch_russian),"en" to appText(R.string.watch_english)).forEach {(id,label)->PreferenceChoice(label,if(id=="off") subtitlesOff else !subtitlesOff&&(subtitles ?: "auto")==id,tv) {
            subtitlesOff=id=="off";subtitles=id.takeIf {it!="auto"&&it!="off"};prefs.edit().putBoolean("subtitles-off",subtitlesOff).putString("subtitle-language",subtitles).apply();model.preferencesChanged();subtitleDialog=false
        }}
    }},confirmButton={TextButton(onClick={subtitleDialog=false}) {Text(appText(R.string.watch_close))}})
    SettingsCard(appText(R.string.watch_playback),Icons.Outlined.PlayCircleOutline,tv) {
        SettingsGroup(tv) {
        SettingsActionRow(Icons.Outlined.HighQuality,appText(R.string.watch_preferred_quality),if(quality=="Все") appText(R.string.watch_any) else quality,tv) {qualityDialog=true}
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Translate,appText(R.string.watch_audio_language),when(audio) {"ru"->appText(R.string.watch_russian);"en"->appText(R.string.watch_english);"ja"->appText(R.string.watch_japanese);else->appText(R.string.watch_auto)},tv) {dialog=true}
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Subtitles,appText(R.string.watch_subtitles),subtitleLabel,tv) {subtitleDialog=true}
        if (!tv) {
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.Palette,appText(R.string.watch_video_backdrop),null,false) {
                model.page("settings-backdrop")
            }
            val suggestTv by model.tvSuggestions.collectAsStateWithLifecycle()
            SettingsDivider()
            SettingsToggle(
                appText(R.string.watch_suggest_connecting_to_a_tv), suggestTv, model::setTvSuggestions,
                modifier = Modifier.testTag("settings-tv-suggestions"),
                icon = Icons.Outlined.Tv,
            )
        }
        }
    }
}

@Composable internal fun SettingsRow(icon:ImageVector,title:String,value:String?,modifier:Modifier=Modifier,chevron:Boolean=true,expanded:Boolean?=null) {
    Row(modifier.fillMaxWidth().heightIn(min=48.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,tint=MaterialTheme.colorScheme.onSurface)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {Text(title,fontWeight=FontWeight.Medium,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurface);if(value!=null)Text(value.ifBlank {appText(R.string.watch_not_configured)},fontSize=13.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)}
        if(chevron) Icon(if(expanded==true)Icons.Outlined.ExpandLess else if(expanded==false)Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable internal fun SettingsGroup(tv:Boolean,featured:Boolean=false,content:@Composable ColumnScope.()->Unit) {
    if (!tv && LocalWatchPreferences.current != null) {
        Column(Modifier.fillMaxWidth(), content = content)
        return
    }
    val shape=MaterialTheme.shapes.large
    val background=if(featured) Modifier.background(featureSurfaceGradient(),shape) else Modifier.background(MaterialTheme.colorScheme.surface,shape)
    Column(Modifier.fillMaxWidth().then(background).then(if(tv) Modifier else Modifier.clip(shape)),content=content)
}
@Composable internal fun SettingsDivider() {
    val preferences = LocalWatchPreferences.current
    if (preferences != null) preferences.Divider()
    else HorizontalDivider(Modifier.padding(horizontal=16.dp),color=MaterialTheme.colorScheme.outline.copy(alpha=.18f))
}
@Composable internal fun SettingsActionRow(icon:ImageVector,title:String,value:String?,tv:Boolean,onClick:()->Unit) =
    SettingsActionRow(icon,title,value,tv,expanded=null,onClick=onClick)
@Composable internal fun SettingsActionRow(icon:ImageVector,title:String,value:String?,tv:Boolean,expanded:Boolean?,onClick:()->Unit) {
    val preferences = LocalWatchPreferences.current
    if(tv) NativeCard(true,Modifier.fillMaxWidth(),onClick=onClick) {SettingsRow(icon,title,value,Modifier.padding(16.dp),expanded=expanded)}
    else if (preferences != null) preferences.Link(icon, title, value?.ifBlank { appText(R.string.watch_not_configured) }, expanded, onClick)
    else Surface(onClick=onClick,color=androidx.compose.ui.graphics.Color.Transparent,modifier=Modifier.fillMaxWidth()) {SettingsRow(icon,title,value,Modifier.padding(horizontal=16.dp,vertical=8.dp),expanded=expanded)}
}
@Composable private fun ConnectionLinks(s:WatchState,model:WatchModel,tv:Boolean) {
    val account by model.managed.state.collectAsState()
    val managed=account.takeIf {it.scope==s.config.scope}
    val admin=managed?.me?.optString("role")=="admin"
    SettingsGroup(tv) {
        SettingsActionRow(Icons.Outlined.Search,appText(R.string.watch_release_search),when {
            s.config.demo -> appText(R.string.watch_demo_mode)
            s.config.managed -> appText(R.string.watch_mjwatch_server)
            else -> s.config.jackett
        },tv) {model.page("settings-search")}
        if(!s.config.managed) {
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.Dns,"TorrServer",if(s.config.demo) appText(R.string.watch_local_demo_video) else s.config.torrServer,tv) {model.page("settings-server")}
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.Movie,appText(R.string.watch_catalog),if(s.config.metadataProvider=="tmdb") "TMDB" else appText(R.string.watch_metadata_and_artwork),tv) {model.page("settings-catalog")}
        }
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Cloud,appText(R.string.watch_connection_method),if(s.config.managed) appText(R.string.watch_mjwatch_server) else appText(R.string.watch_torrserver_no_history),tv){model.page("connection-choice")}

    }
}
@Composable private fun UpdateLink(model:WatchModel,tv:Boolean) {
    val update by model.updates.state.collectAsStateWithLifecycle()
    val requester=remember {FocusRequester()}
    var restoreFocus by rememberSaveable {mutableStateOf(false)}
    LaunchedEffect(Unit) {if(tv&&restoreFocus) {withFrameNanos {};requester.requestFocus()}}
    SettingsGroup(tv) {Box(Modifier.focusRequester(requester).focusGroup()) {SettingsActionRow(Icons.Outlined.SystemUpdate,appText(R.string.watch_updates),update.available?.let {appText(R.string.watch_1_available_build_2, it.versionName, it.versionCode)} ?: appText(R.string.watch_version_1_build_2, model.updates.versionName, model.updates.versionCode),tv) {restoreFocus=true;model.page("settings-updates")}}}
}
@Composable private fun RailButton(tv:Boolean,icon:ImageVector,label:String,selected:Boolean,modifier:Modifier,previewOnFocus:Boolean,onClick:()->Unit) {
    val colors=MaterialTheme.colorScheme;val shape=RoundedCornerShape(12.dp)
    if(tv) androidx.tv.material3.IconButton(onClick=onClick,modifier=modifier.semantics {this.selected=selected;role=Role.Tab},shape=androidx.tv.material3.IconButtonDefaults.shape(shape=shape),scale=androidx.tv.material3.IconButtonDefaults.scale(focusedScale=1f,pressedScale=1f),colors=androidx.tv.material3.IconButtonDefaults.colors(containerColor=if(selected) colors.primaryContainer else colors.background,contentColor=if(selected) colors.primary else colors.onSurface,focusedContainerColor=if(selected||previewOnFocus) colors.primaryContainer else colors.surfaceContainerHigh,focusedContentColor=if(selected||previewOnFocus) colors.primary else colors.onSurface),border=androidx.tv.material3.IconButtonDefaults.border(focusedBorder=tvFocusBorder(12.dp))) {Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {Icon(icon,label,Modifier.size(24.dp),tint=androidx.tv.material3.LocalContentColor.current);Text(label,fontSize=11.sp,color=androidx.tv.material3.LocalContentColor.current,maxLines=1)}}
    else {
        val container by animateColorAsState(
            if (selected) colors.primaryContainer else colors.background, tween(200), label = "Rail selection",
        )
        val foreground by animateColorAsState(
            if (selected) colors.primary else colors.onSurface, tween(150), label = "Rail icon",
        )
        Surface(onClick=onClick,modifier=modifier.tvFocusRing(true,shape).semantics {this.selected=selected;role=Role.Tab},
            shape=shape,color=container,contentColor=foreground) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {Icon(icon,label,Modifier.size(24.dp))}
        }
    }
}
