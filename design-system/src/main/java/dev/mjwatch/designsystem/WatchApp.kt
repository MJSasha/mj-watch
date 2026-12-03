@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.mjwatch.designsystem

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class Destination(val id:String,val title:String,val icon:ImageVector)
internal val LocalImages=staticCompositionLocalOf<ImageLoader> {error("Image loader unavailable")}
internal val LocalFloatingNavigationClearance = compositionLocalOf { 0.dp }
private val destinations=listOf(Destination("home","Главная",Icons.Filled.Home),Destination("search","Поиск",Icons.Outlined.Search),Destination("library","Моё",Icons.Filled.Bookmarks),Destination("settings","Настройки",Icons.Filled.Settings))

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

@Composable fun WatchApp(
    model:WatchModel,tv:Boolean,scanQr:(()->Unit)?=null,animateStartup:Boolean=false,startupWindowReady:Boolean=true,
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
            if (online) onlineState.SaveableStateProvider("online") { WatchAppContent(model, tv, scanQr, !darkStartupBackdrop) }
            else OfflineHome(state.config)
        }
        if(state.initializing || animateStartup) {
            StartupBanner(state.initializing, animateStartup, startupWindowReady) {
                darkStartupBackdrop = it
            }
        }
    }
}

@Composable private fun WatchAppContent(model:WatchModel,tv:Boolean,scanQr:(()->Unit)?,startupSettled:Boolean) {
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
    if(state.legacyHistoryRecords>0) AlertDialog(onDismissRequest={},title={Text("Прежняя локальная история")},text={Text("Найдено ${state.legacyHistoryRecords} записей открытий и позиций. В direct история скрыта и больше не обновляется. Импорт на сервер доступен отдельным действием.")},confirmButton={TextButton(onClick={model.managed.direct(false);model.legacyHandled()}){Text("Сохранить отдельно")}},dismissButton={TextButton(onClick={model.managed.direct(true);model.legacyHandled()}){Text("Удалить локальную историю")}})
    val snackbar=remember {SnackbarHostState()}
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
            snackbar.showSnackbar("Не удалось подключиться к ТВ. Попробуйте ещё раз.")
        }
        tvSuggestionFailed = false
    }
    LaunchedEffect(state.page,state.message) {
        if((state.page in setOf("detail","home","library","history")||LibrarySection.fromRoute(state.page)!=null)&&state.message.isNotBlank()) snackbar.showSnackbar(state.message,duration=SnackbarDuration.Long)
    }
    LaunchedEffect(state.removed) {state.removed?.let {removal->
        if(snackbar.showSnackbar(if(removal.bookmarks) "Убрано из подборки" else "Удалено из истории","Отменить",duration=SnackbarDuration.Long)==SnackbarResult.ActionPerformed) model.undo(removal) else model.clearUndo()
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
        var updateDialogDismissed by rememberSaveable {mutableStateOf(false)}
        LaunchedEffect(updateState.downloading) {if(updateState.downloading)updateDialogDismissed=false}
        val updateDialogVisible = updateState.downloading || updateState.promptInstall && updateState.ready != null && !updateDialogDismissed
        if(updateDialogVisible) UpdateDownloadDialog(
            updateState,tv,onCancel={model.updates.cancel()},onDismiss={updateDialogDismissed=true},
            installButton={modifier->UpdateInstallAction(model.updates,tv,modifier)}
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
            val rail=tv||(width>=600&&LocalConfiguration.current.screenHeightDp>=480&&!imeVisible)
            val railItems=if(rail) listOf(destinations[0],destinations[1],Destination("history","История",Icons.Outlined.History),destinations[2],destinations[3]) else destinations
            val releaseSheet=!tv&&width<840&&state.page=="releases"
            val page=if(releaseSheet) "detail" else state.page
            val librarySection=LibrarySection.fromRoute(page)
            val libraryPage=page in setOf("library","history")||librarySection!=null
            val indexedFiles = if (page == "files") {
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
            val screenKey=page+when(page) {
                "detail"->state.selectedMetadata?.id ?: state.selected?.id.orEmpty()
                "releases"->releaseSelection
                "files"->state.selected?.id.orEmpty()+state.config.torrServer+":${state.releaseSeason}:${state.releaseEpisode}"
                else->if(libraryPage) state.config.titleRatingScope else ""
            }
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
            LaunchedEffect(screenKey) {
                if(tv&&!top) {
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
            val showBottomBar=!rail&&top&&state.configured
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
                        androidx.compose.animation.AnimatedVisibility(
                            visible=showBottomBar,
                            enter=fadeIn(tween(180))+expandVertically(tween(240)),
                            exit=fadeOut(tween(120))+shrinkVertically(tween(200)),
                        ) {
                            val floatingInset=bottomInset.union(WindowInsets(bottom=8.dp))
                            val shape=RoundedCornerShape(22.dp)
                            Column(Modifier.fillMaxWidth().windowInsetsPadding(floatingInset)
                                .padding(horizontal=8.dp).border(1.dp,colors.outline.copy(alpha=.35f),shape).clip(shape)) {
                                NavigationBar(
                                    modifier=Modifier.fillMaxWidth().height(52.dp).testTag("bottom-navigation"),
                                    containerColor=colors.surface,
                                    tonalElevation=0.dp,
                                    windowInsets=WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal),
                                ) {
                                    destinations.forEach { destination ->
                                        val selected=destination.id==activeDestination
                                        NavigationBarItem(
                                            selected=selected,
                                            enabled=showBottomBar,
                                            onClick={model.page(destination.id)},
                                            colors=NavigationBarItemDefaults.colors(
                                                selectedIconColor=colors.primary,
                                                unselectedIconColor=colors.onSurfaceVariant,
                                                indicatorColor=Color.Transparent,
                                            ),
                                            icon={
                                                Box(
                                                    Modifier.size(60.dp,32.dp)
                                                        .then(if(selected) Modifier.background(colors.primaryContainer,CircleShape) else Modifier),
                                                    contentAlignment=Alignment.Center,
                                                ) {
                                                    Icon(destination.icon,destination.title,Modifier.size(24.dp))
                                                }
                                            },
                                        )
                                    }
                                }
                            }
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
                    tv -> Modifier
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
                        if(!(tv&&(cinematic||page=="search"))&&page!="detail"&&!(tv&&page=="settings"&&!state.configured)) {
                            Row(Modifier.fillMaxWidth().heightIn(min=if(tv) 76.dp else 64.dp).padding(horizontal=if(tv) tvUnit(40f) else 20.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                if(!top) IconButton(onClick={editorBack?.invoke() ?: model.back()},modifier=Modifier
                                    .then(if(tv) Modifier.focusRequester(backFocus).onFocusChanged {backFocused=it.isFocused} else Modifier)
                                    .tvFocusRing(tv).background(colors.surface,RoundedCornerShape(24.dp))) {Icon(Icons.Outlined.ArrowBack,"Назад")}
                                val title=librarySection?.title ?: when(page) {"search"->"Поиск";"library"->"Моё";"history"->"История";"settings"->if(state.configured) "Настройки" else "Подключения";"connections"->"Подключения";"settings-search"->"Поиск раздач";"settings-server"->"TorrServer";"settings-catalog"->"Каталог";"settings-updates"->"Обновление MJWatch";"settings-storage"->"Хранилище и кеш";"settings-device"->"Настройки устройства";"files"->if(selectingEpisodes) "Выберите серию" else "Выберите файл";"preparing"->"Подготовка";"releases"->"Выберите раздачу";else->""}
                                val libraryOverview=page=="library"
                                if(page=="home") Box(Modifier.weight(1f)) {Wordmark()} else Text(title,
                                    style=if(libraryOverview) MaterialTheme.typography.headlineLarge else LocalTextStyle.current,
                                    fontSize=when {tv->30.sp;libraryOverview->34.sp;else->24.sp},
                                    fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                                if(page=="home") HomeServerButton(state,model,tv,reauthRequired)
                                else if(libraryOverview) LibraryHeaderActions(model, width>=360&&LocalDensity.current.fontScale<1.5f, tv) {
                                    backFocused=it
                                }
                                else if(state.config.demo&&page!="settings"&&page!="connections"&&!page.startsWith("settings-")) Badge("ДЕМО",accent=true)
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
                                    "Подключаемся к ТВ…",
                                    modifier = Modifier.padding(horizontal = inset, vertical = 8.dp)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            } else if (connectedTv != null && !connectedTv.video.active) {
                                TextButton(onClick = ::openTvPicker, modifier = Modifier.padding(horizontal = inset)) {
                                    Icon(Icons.Outlined.Tv, null, Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Подключён экран «${connectedTv.name}»")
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
                                    Text("Сессия закончилась",style=MaterialTheme.typography.titleMedium,
                                        modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                                    Text("Синхронизация приостановлена.",style=MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick={model.page("managed-login")},modifier=Modifier.tvFocusRing(tv)) {Text("Войти заново")}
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
                                .then(if(releaseSheet) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier),
                        ) {
                            val bounded=if(tv) page=="settings-search"||page=="settings-server"&&!state.config.managed
                                else page in setOf("settings","connections","settings-search","settings-server","settings-catalog","settings-updates","settings-storage","settings-device","invitation-register","managed-account","managed-devices","managed-pairing","preparing","files","releases")&&!(page=="settings-server"&&state.config.managed)
                            BoundedPane(bounded,maxWidth=if(tv) tvUnit(720f) else if(page=="releases"||page=="files") 840.dp else 640.dp) {
                            CompositionLocalProvider(LocalFloatingNavigationClearance provides clearance) {
                            saved.SaveableStateProvider(screenKey) {
                                when(page) {
                                    "invitation-register"->InvitationScreen(model,tv)
                                    "home"->HomeScreen(state,currentLibrary,model,tv,!railFocused)
                                    "settings"->if(state.configured) SettingsOverview(state,model,tv,settingsSectionFocus,onExit={exitRequested=true}) else ServerScreen(state.copy(page="connection-choice"),model,tv,onBack={if(tv) exitRequested=true else model.back()},registerBack={editorBack=it})
                                    "managed-account","managed-devices","managed-pairing"->AccountScreen(state,model,tv,scanQr)
                                    "settings-device"->DeviceSettings(model,tv)
                                    "settings-storage"->StorageSettings(model)
                                    "server-users","server-user","server-user-create","server-user-invite","server-user-devices"->UsersScreen(state,model,tv)
                                    "connection-choice","managed-login","server-overview","server-resources","server-tmdb","server-history","server-retention","server-torr","server-jacred","server-install","server-maintenance","server-update","server-migration"->ServerScreen(state,model,tv,onBack={
                                        if(tv&&!state.configured&&page=="connection-choice") exitRequested=true else model.back()
                                    },registerBack={editorBack=it})
                                    "connections"->SettingsScreen(state,model,tv,registerBack={editorBack=it})
                                    "settings-search"->SettingsScreen(state,model,tv,showIntro=false,section="search",registerBack={editorBack=it})
                                    "settings-server"->if(state.config.managed) ServerScreen(state.copy(page="server-overview"),model,tv,registerBack={editorBack=it}) else SettingsScreen(state,model,tv,showIntro=false,section="server",registerBack={editorBack=it})
                                    "settings-catalog"->if(state.config.managed) Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(20.dp)){SettingsCard("Каталог и обложки",Icons.Outlined.Movie,tv){SettingsHint("Каталог TMDB работает через сервер MJWatch. Ключ хранится у владельца сервера.");Action("Проверить каталог",tv,Modifier.fillMaxWidth(),loading=state.catalogBusy){model.refreshCatalog(true)};OperationMessage(state.catalogMessage);SettingsActionRow(Icons.Outlined.ManageAccounts,"Аккаунт и сервер","Управление подключением",tv){model.page("managed-account")}}} else SettingsScreen(state,model,tv,showIntro=false,section="catalog",registerBack={editorBack=it})
                                    "settings-updates"->LazyColumn(Modifier.testTag("settings-list"),contentPadding=PaddingValues(vertical=16.dp)) {item {UpdateSection(model.updates,tv)}}
                                    "search"->BoundedPane(!tv,maxWidth=840.dp) {SearchScreen(state,model,tv,searchScroll,searchFieldFocus,!railFocused)}
                                    "library"->LibraryOverview(state,currentLibrary,model,tv,!railFocused)
                                    "history"->LibraryScreen(state,currentLibrary,model,tv,!railFocused,
                                        tab=LibrarySection.History)
                                    "detail"->if(!tv&&width>=840&&state.originPage=="search") Row(Modifier.fillMaxSize()) {
                                        Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp)) {Heading("Поиск");Spacer(Modifier.height(16.dp));SearchScreen(state,model,false,searchScroll)}
                                        VerticalDivider()
                                        Box(Modifier.weight(1f).fillMaxHeight().background(colors.surface)) {DetailScreen(state,library,progress,model,false,compact=true)}
                                    } else DetailScreen(state.copy(page=page),library,progress,model,tv,menuFocus=nestedMenuFocus)
                                    "releases"->ReleasesScreen(state,model,tv,menuFocus=nestedMenuFocus)
                                    "files"->FilesScreen(state,model,tv,indexedFiles,selectingEpisodes)
                                    "preparing"->PreparingScreen(state,model,tv)
                                    else->if(librarySection!=null) BoundedPane(!tv) {
                                        LibraryScreen(state,currentLibrary,model,tv,!railFocused,librarySection)
                                    }
                                }
                            }
                            }
                            }
                            if(state.busy&&(page=="home"||libraryPage)) {
                                Surface(Modifier.align(Alignment.BottomCenter).padding(bottom=clearance).padding(12.dp),shape=MaterialTheme.shapes.medium) {
                                    LoadingIndicator("Открываем карточку…",Modifier.widthIn(max=280.dp))
                                }
                            }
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
                if(loading) {stateDescription="Выполняется";progressBarRangeInfo=ProgressBarRangeInfo.Indeterminate}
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
@Composable internal fun Empty(title:String,body:String,tv:Boolean,action:String="Открыть поиск",onClick:()->Unit) {
    val short=!tv&&LocalConfiguration.current.screenHeightDp<480
    Column(Modifier.fillMaxWidth().padding(vertical=if(short) 8.dp else 36.dp),verticalArrangement=Arrangement.spacedBy(if(short) 12.dp else 20.dp)) {
        if(!short) Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.surface,RoundedCornerShape(22.dp)),contentAlignment=Alignment.Center) {Icon(Icons.Outlined.SearchOff,null,Modifier.size(36.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)}
        Heading(title);Text(body,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=16.sp,lineHeight=24.sp)
        Action(action,tv,if(tv) Modifier else Modifier.fillMaxWidth(),icon=Icons.Outlined.Search,onClick=onClick)
    }
}
private val releaseCodecBadge = Regex("""(?i)(?<![\p{L}\p{N}])(?:AVC|HEVC|H[ .]?26[45]|x26[45]|AV1)(?![\p{L}\p{N}])""")
private val releaseHdrBadge = Regex("""(?i)(?<![\p{L}\p{N}])(?:HDR10\+?|HDR|SDR)(?![\p{L}\p{N}])""")

@Composable private fun ReleaseCard(release:Release,tv:Boolean,focus:Boolean=false,selected:Boolean=false,
    menuFocus:FocusRequester=FocusRequester.Default,onLongClick:(()->Unit)?=null,onClick:()->Unit) {
    val requester=remember {FocusRequester()}
    LaunchedEffect(focus) {if(tv&&focus) {withFrameNanos {};requester.requestFocus()}}
    NativeCard(tv,Modifier.fillMaxWidth().focusRequester(requester)
        .then(if(menuFocus!=FocusRequester.Default) Modifier.focusProperties {left=menuFocus} else Modifier),selected,onLongClick,onClick) {
        Column(Modifier.fillMaxWidth().padding(if(tv) 18.dp else 16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(release.title,fontSize=if(tv) 17.sp else 16.sp,lineHeight=22.sp,fontWeight=FontWeight.Bold,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val codec = releaseCodecBadge.find(release.title)?.value
            val hdr = releaseHdrBadge.find(release.title)?.value
            val quality = release.resolution.takeUnless { it == "Не указано" }
            val showSeeds = tv || release.seeds != null
            if (quality != null || showSeeds || codec != null || hdr != null || release.size != null || release.source.isNotBlank()) {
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
                        Badge(mark,onCard=true,spokenLabel="Разрешение: $quality",outlined=true)
                    }
                    if (showSeeds) {
                        val seeds = release.seeds
                        Badge(seeds?.toString() ?: "—",
                            accent = (seeds ?: 0) > 0, warning = seeds == 0, onCard = true,
                            icon = Icons.Outlined.ArrowUpward,
                            spokenLabel = seeds?.let { "Сиды: $it" } ?: "Число сидов не указано")
                    }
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
}
@Composable private fun TvHomeScreen(s:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,allowAutoFocus:Boolean) {
    val entries=library?.titles.orEmpty()
    var featured by rememberSaveable(s.catalogSection) {mutableStateOf<String?>(null)}
    var lastCard by rememberSaveable(s.catalogSection) {mutableStateOf<String?>(null)}
    val restoreCard=remember(s.catalogSection) {lastCard.takeIf {allowAutoFocus}}
    val restoreDemoCard=remember(s.catalogSection) {s.focusKey.takeIf {allowAutoFocus}}
    val hero=s.catalog.firstOrNull {it.id==featured} ?: entries.firstOrNull {it.metadata?.id==featured}?.metadata ?: s.catalog.firstOrNull()
    val continuing=remember(library) {entries.filter {it.canContinue(library?.unfinishedTitleKeys.orEmpty())}}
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
        if(s.catalog.isEmpty()&&!s.config.demo)add("status")
        if(continuing.isNotEmpty())add("continue")
        if(s.catalog.isNotEmpty())add("catalog")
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
                    if(s.config.demo)Badge("ДЕМО",true)
                }
                CompositionLocalProvider(LocalTvShelfFocus provides trackShelfFocus) {
                    key(s.catalogSection) {TvHomeShelves(rows,shelfFocus,Modifier.weight(1f)) {row->when(row) {
                        "continue"->{
                            Box(Modifier.padding(horizontal=inset)) {SectionTitle("Продолжить просмотр")}
                            TvCarousel(inset,14.dp,up=if(hasCategories)tabsFocus else null) {items(continuing,key={it.key}) {e->
                                Box(Modifier.width(tvUnit(512f))) {LibraryCard(e,library?.latestProgress.orEmpty(),s,model,true,
                                    restoreFocus=restoreCard=="library:${e.key}",onFocus={lastCard="library:${e.key}";e.metadata?.let {featured=it.id}})}
                            }}
                        }
                        "catalog"->{
                            Box(Modifier.padding(horizontal=inset)) {SectionTitle("Ваши подборки")}
                            val cardWidth = tvUnit(200f)
                            TvCarousel(inset,up=if(continuing.isEmpty()&&hasCategories)tabsFocus else null) {items(s.catalog,key={it.id}) {m->
                                Box(Modifier.width(cardWidth)) {
                                    MetadataCard(m,s.config,true,restoreCard=="metadata:${m.id}",onFocus={lastCard="metadata:${m.id}";featured=m.id}) {model.metadata(m)}
                                }
                            }}
                        }
                        "demo"->{
                            Box(Modifier.padding(horizontal=inset)) {SectionTitle("Тестовые раздачи")}
                            TvCarousel(inset) {items(DemoReleases.items,key={it.id}) {r->Box(Modifier.width(tvUnit(360f))) {ReleaseCard(r,true,restoreDemoCard==r.id) {model.open(r)}}}}
                        }
                        "status"->Box(Modifier.padding(horizontal=inset)) {
                            when {
                                s.catalogBusy->LoadingIndicator("Загрузка каталога")
                                s.config.metadataProvider!="tmdb"->Empty("Кино. На вашем экране.","Найдите раздачу по названию. Каталог и постеры можно подключить в настройках.",true,"Поиск раздач") {model.page("search")}
                                else->Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                    Heading(if(s.catalogMessage.isNotBlank())"Не удалось загрузить раздел" else "В разделе пока нет карточек")
                                    Text("Раздел «${s.catalogSection.label}». Попробуйте обновить каталог или найдите название через поиск.")
                                    Action("Обновить раздел",true){model.refreshCatalog(true)}
                                    Action("Поиск",true,secondary=true){model.page("search")}
                                }
                            }
                        }
                        "message"->Text(s.catalogMessage,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(horizontal=inset))
                        "updates"->Box(Modifier.padding(horizontal=inset)) {UpdateSection(model.updates,true,compact=true)}
                    }}}
                }
            }
        }}
    }
}

private fun LibraryTitle.canContinue(unfinished:Set<String>) = entry.openedAt>0&&key in unfinished

@Composable private fun HomeScreen(s:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,tv:Boolean,allowAutoFocus:Boolean) {
    if(tv) {TvHomeScreen(s,library,model,allowAutoFocus);return}
    val entries=library?.titles.orEmpty()
    val continuing=remember(library) {entries.filter {it.canContinue(library?.unfinishedTitleKeys.orEmpty())}}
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
            if(s.config.metadataProvider=="tmdb"||s.config.demo) item {
                    Column(Modifier.padding(horizontal=16.dp).animateContentSize(tween(240)),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {CatalogSection.entries.forEach {section->Pill(section.label,s.catalogSection==section) {model.catalogSection(section)}}}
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
                                Artwork(hero,s.config,Modifier.matchParentSize().blurPosterCaption(blurHeight),
                                    backdrop=true,demo=hero==null&&s.config.demo)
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
                                    Text(if(s.config.demo) "ДЕМОНСТРАЦИЯ" else "НА ВЕЧЕР",
                                        fontSize=11.sp,letterSpacing=1.sp,color=metadataInk)
                                    Text(hero?.title ?: "Тихая орбита",
                                        fontSize=30.sp,lineHeight=34.sp,fontWeight=FontWeight.Bold,color=Color.White)
                                    Text(hero?.let {"${it.year ?: "Год не указан"} · ${titleKind(it)}"} ?: "Локальное тестовое видео",
                                        fontSize=13.sp,color=metadataInk)
                                    Action(
                                        if(hero?.kind=="tv") "О сериале" else "О фильме",false,
                                        Modifier.fillMaxWidth().padding(top=6.dp).onSizeChanged {actionHeight=it.height}
                                            .testTag("hero-open"),
                                        icon=Icons.Outlined.PlayArrow,pill=true,
                                    ) {
                                        if(hero!=null) model.metadata(hero,"hero:${hero.id}")
                                        else model.open(DemoReleases.items.first(),"hero:${DemoReleases.items.first().id}")
                                    }
                                }
                            }
                        }
                    }
            }
            if(!cinematic&&s.config.metadataProvider!="tmdb") item {Box(Modifier.padding(horizontal=inset)) {Empty("Кино. На вашем экране.","Найдите раздачу по названию. Каталог и постеры можно подключить в настройках.",tv,"Поиск раздач") {model.page("search")}}}
            if(s.catalogBusy&&s.catalog.isEmpty()&&!s.config.demo) item {LoadingIndicator("Загрузка каталога",Modifier.padding(horizontal=inset))}
            if(!s.catalogBusy&&catalogue.isEmpty()&&s.config.metadataProvider=="tmdb"&&!s.config.demo) item {
                Column(Modifier.padding(horizontal=inset),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Heading(if(s.catalogMessage.isNotBlank())"Не удалось загрузить раздел" else "В разделе пока нет карточек")
                    Text("Раздел «$category». Попробуйте обновить каталог или найдите название через поиск.")
                    Action("Обновить раздел",tv){model.refreshCatalog(true)}
                    Action("Поиск",tv,secondary=true){model.page("search")}
                }
            }
            if(continuing.isNotEmpty()) {
                item {Box(Modifier.padding(horizontal=inset)) {SectionTitle("Продолжить","Вся история") {model.page("history")}}}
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
                item {Box(Modifier.padding(horizontal=inset)) {SectionTitle("Ваши подборки")}}
                item {
                    LazyRow(contentPadding=PaddingValues(horizontal=inset),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(catalogue,key={it.id}) {m ->
                            Box(Modifier.width(catalogueCardWidth)) {
                                MetadataCard(m,s.config,false,onFocus={featured=m.id}) {model.metadata(m)}
                            }
                        }
                    }
                }
            }
            if(s.config.demo) {
                item {Box(Modifier.padding(horizontal=inset)) {SectionTitle("Тестовые раздачи")}}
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
            Action("Повторить поиск",tv,secondary=true,onClick=retry)
        }
        s.nextReleaseCursor!=null -> Box(Modifier.fillMaxWidth().heightIn(min=48.dp)) {
            if(s.loadingMore) LoadingIndicator("Загружаем раздачи…")
        }
        s.loadingMore -> LoadingIndicator("Загружаем раздачи…")
        else -> Action("Загрузить ещё",tv,secondary=true,onClick=load)
    }
}

@Composable private fun SearchScreen(
    s:WatchState,model:WatchModel,tv:Boolean,listState:LazyListState,
    fieldFocus:FocusRequester=remember {FocusRequester()},allowAutoFocus:Boolean=true,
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
    var resultTab by rememberSaveable {mutableStateOf("Каталог")}
    val showReleases=s.metadata.isEmpty()||resultTab=="Раздачи"
    LoadReleasePageOnScroll(listState,s.nextReleaseCursor,s.results,
        showReleases&&!s.busy&&!s.loadingMore&&s.failures.isEmpty()) {model.loadMore()}
    val context=LocalContext.current
    val voice=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {result -> if(result.resultCode==android.app.Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(model::search)}
    val voiceAvailable=remember {context.packageManager.resolveActivity(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),0)!=null}
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val posterColumns=if(tv) 4 else (maxWidth/180.dp).toInt().coerceIn(2,6)
    val posterRows=remember(s.metadata,posterColumns) {s.metadata.chunked(posterColumns)}
    Column(Modifier.fillMaxSize().padding(top=if(tv) 24.dp else 0.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    NavigationTextField(value=s.query,onValueChange=model::search,label={Text("Название фильма или раздачи")},leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={Row {if(s.query.isNotEmpty()) IconButton(modifier=Modifier.focusRequester(clearFocus).then(if(tv) Modifier.focusProperties {left=fieldFocus;right=if(voiceAvailable) voiceFocus else FocusRequester.Default} else Modifier).tvFocusRing(tv),onClick={model.search("");if(tv)fieldFocus.requestFocus()}) {Icon(Icons.Outlined.Close,"Очистить поиск")};if(voiceAvailable) IconButton(modifier=Modifier.focusRequester(voiceFocus).then(if(tv) Modifier.focusProperties {left=if(s.query.isNotEmpty()) clearFocus else fieldFocus} else Modifier).tvFocusRing(tv),onClick={voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU"))}) {Icon(Icons.Outlined.Mic,"Голосовой поиск")}}},singleLine=true,
        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),onSearch={keyboard?.hide();if(tv) submitQuery=model.state.value.query},
        modifier=Modifier.fillMaxWidth().requiredHeightIn(min=64.dp)
            .focusRequester(fieldFocus).tvFieldNavigation(if(s.query.isNotEmpty()) clearFocus else voiceFocus.takeIf {voiceAvailable}).onFocusChanged {fieldFocused=it.isFocused}.testTag("search-field"),shape=RoundedCornerShape(28.dp))
    Spacer(Modifier.height(4.dp))
    if(tv) {
        if(s.busy) LoadingIndicator("Поиск…")
    } else AnimatedVisibility(
        visible=s.busy,
        enter=fadeIn(tween(150))+expandVertically(tween(200),expandFrom=Alignment.Top),
        exit=fadeOut(tween(100))+shrinkVertically(tween(180),shrinkTowards=Alignment.Top),
    ) {LoadingIndicator("Поиск…")}
    if(s.metadata.isNotEmpty()) {
        Box(if(tv) Modifier else Modifier.softEntrance("search-tabs",offset=0.dp)) {
            WatchTabs(listOf("Каталог","Раздачи"),resultTab,tv) {
                if(it!=resultTab) {
                    resultTab=it
                    if(tv) listState.requestScrollToItem(0)
                }
            }
        }
    }
    LazyColumn(Modifier.weight(1f).then(if(tv) Modifier.focusRequester(resultsFocus).focusGroup() else Modifier),
        state=listState,verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(top=16.dp,bottom=16.dp+LocalFloatingNavigationClearance.current)) {
        if(s.failures.isNotEmpty()&&s.nextReleaseCursor==null) item { Text("Не ответили источники: ${s.failures.joinToString("; ")}",color=MaterialTheme.colorScheme.error); Action("Повторить недоступные источники",tv) {model.loadMore(true)} }
        if(!s.busy&&s.query.length>=2&&s.results.isEmpty()&&s.metadata.isEmpty()) item {
            val noResults = s.message.startsWith("Ничего")
            val title = if (noResults) "Ничего не найдено" else "Поиск недоступен"
            val hint = if (noResults) "Попробуйте более короткое название или другой вариант написания."
            else s.message.ifBlank { "Попробуйте другое название или проверьте подключение поиска." }
            Empty(title,hint,tv,"Изменить запрос") {model.search("");fieldFocus.requestFocus();keyboard?.show()}
        }
        else if(s.message.isNotEmpty()&&s.metadata.isEmpty()) item {Text(s.message,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})}
        if(s.query.length<2) item { Text("Введите не менее двух символов. Поиск раздач работает без каталога.",color=MaterialTheme.colorScheme.onSurfaceVariant) }
        if(s.metadata.isNotEmpty()) item {SectionTitle("Результаты поиска");if(s.metadataCached) Text("Данные из кеша")}
        if(resultTab=="Каталог") items(posterRows,key={it.joinToString {m->m.id}}) {row -> Row(if(tv) Modifier else Modifier.animateItem(placementSpec=tween(220)),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            row.forEach {m -> Column(Modifier.weight(1f)) {MetadataCard(m,s.config,tv,restoreResult&&s.focusKey==m.id) {keyboard?.hide();model.metadata(m)}}}
            repeat(posterColumns-row.size) {Spacer(Modifier.weight(1f))}
        }}
        if(showReleases) items(s.results,key={it.id}) {r->
            ReleaseCard(r,tv,restoreResult&&s.focusKey==r.id) {keyboard?.hide();model.open(r)}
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
            .clearAndSetSemantics { contentDescription = "Рейтинг TMDB $score из 10" },
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

private fun titleSubtitle(metadata:Metadata) = listOfNotNull(metadata.year?.toString(),titleKind(metadata)).joinToString(" · ")

private const val PosterAspectRatio = 2f / 3f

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
) {
    CinematicArtworkTile(title,subtitle,artworkTag,PosterAspectRatio,action,progress,compactCaption) { modifier ->
        Artwork(metadata,config,modifier,backdrop=true,demo=demo,alignment=Alignment.Center,posterFirst=true)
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
    return drawWithCache {
        val radius=12.dp.toPx()
        val captionTop=(size.height-captionHeight).coerceAtLeast(0f)
        val captionBounds=Rect(0f,captionTop,size.width,size.height)
        val blend=Brush.verticalGradient(listOf(Color.Transparent,Color.Black),
            startY=captionTop,endY=captionTop+24.dp.toPx())
        val paint=Paint()
        layer.renderEffect=BlurEffect(radius,radius,TileMode.Clamp)
        onDrawWithContent {
            drawContent()
            layer.record {this@onDrawWithContent.drawContent()}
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

private val russianRelease=Regex("(?i)(rus|russian|рус|дубляж)")
private data class IndexedRelease(val release:Release,val quality:String,val seasons:Set<Int>,val voices:Set<String>,val russian:Boolean)
private class ReleaseOptions(
    val rows:List<IndexedRelease>,
    val seasons:List<Int>,
    val voices:List<String>,
    val qualities:List<String>,
    val sources:List<String>,
    val collectionIds:Set<String>,
)
private data class ReleaseListFilters(val criteria:ReleaseFilter,val source:String,val seeds:String,val language:String)
private data class VisibleReleaseList(val options:ReleaseOptions,val filters:ReleaseListFilters,val releases:List<Release>)

@Composable internal fun ReleasesScreen(
    s:WatchState,model:WatchModel,tv:Boolean,
    detailHeader:(@Composable () -> Unit)?=null,
    detailInset:Dp=0.dp,
    sourceStatus:(@Composable () -> Unit)?=null,
    onLoadMore:()->Unit={model.loadMore()},
    onRetrySearch:()->Unit=model::retryReleaseSearch,
    menuFocus:FocusRequester=FocusRequester.Default,
) {
    val remote by model.remote.collectAsStateWithLifecycle()
    val preferences=LocalContext.current.getSharedPreferences("playback-preferences",0)
    val rawSearch=s.config.releaseSearchMode==ReleaseSearchMode.Raw
    val strictSearch=s.config.releaseSearchMode==ReleaseSearchMode.Strict
    var filter by rememberSaveable(rawSearch) {mutableStateOf(if(rawSearch) "Все" else preferences.getString("quality","Все") ?: "Все")}
    var selectedId by rememberSaveable {mutableStateOf(s.selected?.id)}
    var source by rememberSaveable {mutableStateOf("Все источники")}
    var seeds by rememberSaveable {mutableStateOf("Любые сиды")}
    var language by rememberSaveable {mutableStateOf("Любой язык")}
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
    val releaseScroll=rememberLazyListState()
    if(s.busy) {
        Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
            LoadingIndicator("Ищем раздачи…")
            Action("Отменить",tv,secondary=true) {model.back()}
        }
        return
    }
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
            IndexedRelease(it,it.resolution,seasonNumbers(it.title),releaseVoices(it.title),russianRelease.containsMatchIn(it.title))
        }
        ReleaseOptions(rows,rows.flatMap {it.seasons}.distinct().sorted(),rows.flatMap {it.voices}.distinct().sorted(),
            rows.map {it.quality}.distinct().sorted(),candidates.map {it.source}.distinct(),
            candidates.filter {matcher?.match(it)==MovieReleaseMatch.Collection}.mapTo(mutableSetOf()) {it.id})
    }
    val criteria=ReleaseFilter(filter,season,voice)
    val selectedSource=source
    val selectedSeeds=seeds
    val selectedLanguage=language
    val currentFilters=ReleaseListFilters(criteria,selectedSource,selectedSeeds,selectedLanguage)
    var displayed by remember(s.query,s.selectedMetadata?.id) {mutableStateOf<VisibleReleaseList?>(null)}
    LaunchedEffect(indexedOptions,currentFilters,s.query,s.selectedMetadata?.id) {
        val options=indexedOptions ?: return@LaunchedEffect
        val filtered=withContext(Dispatchers.Default) {options.rows.filter {row->
            ensureActive()
            val r=row.release
            (criteria.quality=="Все"||row.quality==criteria.quality)&&
                (criteria.season==null||criteria.season in row.seasons)&&
                (criteria.voice==null||criteria.voice in row.voices)&&
                (selectedSource=="Все источники"||r.source==selectedSource)&&
                when(selectedSeeds) {"Есть сиды" -> (r.seeds ?: 0)>0;"0 сидов" -> r.seeds==0;"Сиды не указаны" -> r.seeds==null;else -> true}&&
                when(selectedLanguage) {"Русский (название)" -> row.russian;"Русский не указан" -> !row.russian;else -> true}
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
    val pageCursor=s.nextReleaseCursor.takeUnless {movie!=null&&individual.isEmpty()}
    LoadReleasePageOnScroll(releaseScroll,pageCursor,releases,
        !filtering&&options===indexedOptions&&!s.loadingMore&&s.failures.isEmpty(),onLoadMore)
    val seasons=options?.seasons.orEmpty()
    val voices=options?.voices.orEmpty()
    val activeFilters=listOf(filter!="Все",season!=null,voice!=null,source!="Все источники",seeds!="Любые сиды",language!="Любой язык").count {it}
    fun resetFilters() {
        focusInitialRelease=false
        filter="Все";season=null;voice=null;source="Все источники";seeds="Любые сиды";language="Любой язык"
        releaseScroll.requestScrollToItem(if(detailHeader==null) 0 else 1)
    }
    if(filters) ReleaseFiltersDialog(tv,allReleases.size.takeUnless {filtering},filterDialogFocus,onReset={resetFilters()},onDismiss={
        restoreFilterFocus=tv
        filters=false
    }) {
        ReleaseFilterChoices("Качество",Icons.Outlined.HighQuality,listOf("Все")+(options?.qualities.orEmpty()+filter).filterNot {it=="Все"}.distinct().sorted(),
            filter,tv,selectedFocus=filterDialogFocus) {filter=it}
        if(seasons.isNotEmpty())ReleaseFilterChoices("Сезон",Icons.Outlined.Layers,listOf("Все сезоны")+seasons.map {"Сезон $it"},season?.let {"Сезон $it"} ?: "Все сезоны",tv){label->season=seasons.firstOrNull {"Сезон $it"==label}}
        if(voices.isNotEmpty())ReleaseFilterChoices("Озвучка",Icons.Outlined.RecordVoiceOver,listOf("Любая озвучка")+voices,voice ?: "Любая озвучка",tv,hint="Определена по названию раздачи. Точные дорожки доступны в плеере."){voice=it.takeUnless {it=="Любая озвучка"}}
        ReleaseFilterChoices("Источник",Icons.Outlined.Storage,listOf("Все источники")+options?.sources.orEmpty(),source,tv){source=it}
        ReleaseFilterChoices("Сиды",Icons.Outlined.PeopleOutline,listOf("Любые сиды","Есть сиды","0 сидов","Сиды не указаны"),seeds,tv){seeds=it}
        ReleaseFilterChoices("Язык",Icons.Outlined.Translate,listOf("Любой язык","Русский (название)","Русский не указан"),language,tv,hint="Язык указан по названию раздачи. Проверьте аудиодорожки в плеере."){language=it}
    }
    val header:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(!tv&&detailHeader==null&&LocalConfiguration.current.screenWidthDp<840) Heading("Выберите раздачу")
        Row(Modifier.then(if(tv) Modifier.focusRestorer() else Modifier).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            val quickQualities=listOf("Все","1080p","2160p","720p",if(tv)"Не указано" else filter).distinct()
            quickQualities.forEach {label->
                Pill(if(label=="2160p") "4K" else label,filter==label,tv) {focusInitialRelease=false;filter=label}
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Action(if(activeFilters==0)"Фильтры" else "Фильтры · $activeFilters",tv,
                modifier=if(tv) Modifier.focusRequester(filterButtonFocus) else Modifier,
                secondary=true,icon=Icons.Outlined.Tune) {focusInitialRelease=false;filters=true}
            if(activeFilters>0)TextButton(onClick={resetFilters()},modifier=Modifier.tvFocusRing(tv)){Text("Сбросить всё")}
        }
        if(seasons.isNotEmpty()) LazyRow(modifier=if(tv) Modifier.focusRestorer() else Modifier,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            item {Pill("Все сезоны",season==null,tv){focusInitialRelease=false;season=null}}
            items(seasons,key={it}) {number->Pill("Сезон $number",season==number,tv){focusInitialRelease=false;season=number}}
        }
        if(voice!=null||source!="Все источники"||seeds!="Любые сиды"||language!="Любой язык")FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            listOfNotNull(voice,source.takeUnless {it=="Все источники"},seeds.takeUnless {it=="Любые сиды"},language.takeUnless {it=="Любой язык"}).forEach {Badge(it,accent=true)}
        }
        if(filtering) LoadingIndicator("Применяем фильтры…")
        else {
            val resourceContext=LocalContext.current
            val countText=remember(resourceContext,allReleases.size) {releaseCountText(resourceContext,allReleases.size)}
            Text(if(tv) "$countText · свойства указаны источником" else countText,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }}
    val scrollingHeader=!tv||detailHeader!=null
    val entrance=if(!tv&&detailHeader==null) Modifier.softEntrance("releases-loaded",offset=4.dp) else Modifier
    val showActions=!tv&&releases.isNotEmpty()
    val navigationClearance=LocalFloatingNavigationClearance.current
    Column(entrance,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(!scrollingHeader) header()
        if(displayed==null&&detailHeader==null) {
            if(scrollingHeader) Box(Modifier.padding(horizontal=detailInset)) {header()}
            Spacer(Modifier.weight(1f))
        } else LazyColumn(Modifier.weight(1f).testTag("release-list").then(if(tv) Modifier.focusRestorer() else Modifier),state=releaseScroll,verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=12.dp+if(showActions) 0.dp else navigationClearance)) {
            if(detailHeader!=null) item(key="detail-header") {detailHeader()}
            if(scrollingHeader && sourceStatus==null) item(key="release-filters-header") {Box(Modifier.padding(horizontal=detailInset)) {header()}}
            val initialRelease=s.selected?.id?.takeIf {id -> releases.any {it.id==id}} ?: releases.firstOrNull()?.id
            val releaseRow:@Composable (Release)->Unit = { r -> Box(Modifier.padding(horizontal=detailInset)) {
                ReleaseCard(r,tv,focus=focusInitialRelease&&r.id==initialRelease,selected=selectedId==r.id,menuFocus=menuFocus) {
                    if(!filtering) {
                        selectedId=r.id
                        if(tv) model.playRelease(r,playbackSeason,fromDetailTab=detailHeader!=null)
                    }
                }
            }}
            items(individual,key={it.id}) {releaseRow(it)}
            if(collections.isNotEmpty()) item(key="release-collections") {
                Box(Modifier.padding(horizontal=detailInset)) {
                    Action("Коллекции · ${collections.size}",tv,secondary=true,
                        icon=if(collectionsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore) {
                        focusInitialRelease=false
                        collectionsExpanded=!collectionsExpanded
                    }
                }
            }
            if(collectionsExpanded) items(collections,key={it.id}) {releaseRow(it)}
            if(sourceStatus!=null) item {Box(Modifier.padding(horizontal=detailInset)) {sourceStatus()}}
            else if(s.more||pageCursor!=null||s.loadingMore) item(key=releasePageFooter(pageCursor)) {
                Box(Modifier.padding(horizontal=detailInset)) {ReleasePageAction(s.copy(nextReleaseCursor=pageCursor),tv,onLoadMore,onRetrySearch)}
            }
            else if(!filtering&&allReleases.isEmpty()) item {Box(Modifier.padding(horizontal=detailInset)) {
                if(options?.rows.isNullOrEmpty()&&s.message.isNotBlank()&&s.selectedMetadata!=null) {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(s.message,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                        if(s.failures.isNotEmpty()) Text(s.failures.joinToString("\n"),color=MaterialTheme.colorScheme.error)
                        Action("Повторить поиск",tv,secondary=true) {
                            val seasonNumber=s.releaseSeason
                            val episodeNumber=s.releaseEpisode
                            if(seasonNumber!=null) model.findSeriesReleases(s.selectedMetadata,seasonNumber,episodeNumber,s.episodeTargetId,s.episodeDownload)
                            else model.findReleases()
                        }
                        if(s.failures.isNotEmpty()) Action("Настроить источник",tv,secondary=true) {model.page("settings-search")}
                    }
                } else Empty("Нет раздач с этими фильтрами","Попробуйте другой источник или качество.",tv,"Сбросить фильтры") {resetFilters()}
            }}
        }
        val selected=if(filtering) null else releases.firstOrNull {it.id==selectedId}
        if(showActions) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=detailInset).padding(bottom=12.dp+navigationClearance)) {
            val gap=8.dp
            val density = LocalDensity.current
            val buttonWidth = if (maxWidth >= 320.dp * density.fontScale.coerceAtLeast(1f)) {
                with(density) { ((constraints.maxWidth - gap.roundToPx()) / 2).toDp().coerceAtMost(240.dp) }
            } else maxWidth
            val target=remote.target?.takeIf {remote.connected&&remote.profileKey==s.config.profileKey}
            if (s.episodeDownload || s.episodeTargetId != null) {
                val download = s.episodeDownload
                val available = if (download) !s.config.demo else target?.id == s.episodeTargetId && remote.canLaunch
                Action(if (download && s.releaseEpisode == null) "Скачать сезон" else if (download) "Скачать" else "Смотреть на ТВ", false, Modifier.fillMaxWidth().testTag("source-continue"),
                    enabled=selected!=null && available, icon=if (download) Icons.Outlined.FileDownload else Icons.Outlined.Cast) {
                    val current = model.remote.value
                    if (selected!=null && (download || current.canLaunch && current.profileKey==s.config.profileKey && current.target?.id==s.episodeTargetId))
                        model.playRelease(selected,playbackSeason,onTv=!download,download=download)
                }
                return@BoxWithConstraints
            }
            var chooseDevice by remember(selected?.id,season,target?.id,target?.instance) {mutableStateOf(false)}
            FlowRow(horizontalArrangement=Arrangement.spacedBy(gap),verticalArrangement=Arrangement.spacedBy(gap)) {
                Box {
                    val watchButton=Modifier.width(buttonWidth).testTag("source-continue").semantics {
                        if(target!=null)stateDescription="Выбор экрана"
                    }
                    Action("Смотреть",false,watchButton,enabled=selected!=null,
                        icon=Icons.Outlined.PlayArrow,
                        trailingIcon=if(target!=null) Icons.Outlined.ExpandMore else null) {
                        if(selected!=null) {
                            if(target==null)model.playRelease(selected,playbackSeason,fromDetailTab=detailHeader!=null) else chooseDevice=true
                        }
                    }
                    if(target!=null&&selected!=null) DropdownMenu(expanded=chooseDevice,onDismissRequest={chooseDevice=false}) {
                        DropdownMenuItem(text={Text("На этом устройстве")},leadingIcon={Icon(Icons.Outlined.Devices,null)},
                            modifier=Modifier.heightIn(min=48.dp).testTag("source-continue-local"),onClick={
                                chooseDevice=false
                                model.playRelease(selected,playbackSeason,fromDetailTab=detailHeader!=null)
                            })
                        DropdownMenuItem(text={Text("На ТВ · ${target.name}")},leadingIcon={Icon(Icons.Outlined.Tv,null)},
                            modifier=Modifier.heightIn(min=48.dp).testTag("source-continue-tv"),enabled=remote.canLaunch,onClick={
                                chooseDevice=false
                                val current=model.remote.value.target
                                if(current?.id==target.id&&current.instance==target.instance)model.playRelease(selected,playbackSeason,onTv=true,fromDetailTab=detailHeader!=null)
                            })
                    }
                }
                Action("Скачать",false,Modifier.width(buttonWidth).heightIn(min=52.dp).testTag("source-download"),enabled=selected!=null&&!s.config.demo,secondary=true,icon=Icons.Outlined.FileDownload) {
                    selected?.let {model.playRelease(it,playbackSeason,download=true,fromDetailTab=detailHeader!=null)}
                }
            }
        }
    }
}

@Composable private fun FilesScreen(
    s:WatchState,model:WatchModel,tv:Boolean,indexed:List<Pair<TorrentFile,EpisodeNumber>>?,selectingEpisodes:Boolean,
) {
    val remote by model.remote.collectAsStateWithLifecycle()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var downloadError by remember {mutableStateOf("")}
    var queueing by remember { mutableStateOf(false) }
    var confirmSeason by remember { mutableStateOf(false) }
    val handle=s.handle
    val release=s.selected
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
    val implicitSeason = seasons.singleOrNull()
    val duplicateEpisodes = remember(indexed, implicitSeason) {
        indexed.orEmpty().filter { (file, number) -> file.video && !file.sample && number.episode != null }
            .groupingBy { (_, number) -> number.copy(season = number.season ?: implicitSeason) }
            .eachCount().filterValues { it > 1 }.keys
    }
    var season by rememberSaveable(s.handle?.hash) {mutableStateOf(s.releaseSeason)}
    var episode by rememberSaveable(s.handle?.hash) {mutableStateOf(s.releaseEpisode)}
    val visibleFiles=remember(indexed,showAll,season,episode,implicitSeason) {
        indexed.orEmpty().filter {(file,number)->
            (showAll||file.video&&!file.sample)&&(season==null||(number.season ?: implicitSeason.takeIf { number.episode != null })==season)&&
                (episode==null||number.episode==episode)
        }.map {it.first}
    }
    val videos=remember(visibleFiles) {visibleFiles.filter {it.video&&!it.sample}}
    val initialFileFocus=remember {FocusRequester()}
    val fileListFocus=remember {FocusRequester()}
    var focusInitialFile by remember {mutableStateOf(tv)}
    val initialFileId=videos.firstOrNull()?.serverFileId
    LaunchedEffect(initialFileId) {
        if(focusInitialFile&&initialFileId!=null) {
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
                    if(current?.id!=target.id||current.instance!=target.instance||!model.isFileSelectionActive(handle.hash,release.id))return@launch
                    dev.mjwatch.playback.RemotePlaybackService.load(dev.mjwatch.playback.RemoteMedia(handle.hash,file.serverFileId,s.selectedMetadata?.title ?: release.displayTitle(),release.id,"${handle.contentHash}:${file.serverFileId}",s.selectedMetadata?.id.orEmpty(),position))
                    model.playerClosed()
                } catch(e:kotlinx.coroutines.CancellationException) {
                    throw e
                } catch(e:Exception) {
                    launchError="Не удалось открыть видео. ${safeError(e)}"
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
            try {
                val intent=withContext(Dispatchers.IO) {
                    val gateway=model.streamGateway(s.config)
                    fun identity(f:TorrentFile)=if(s.config.managed) contentKey(requireNotNull(handle.contentHash),f.path,f.size) else ""
                    val request=gateway.stream(handle,file)
                    val episodes=indexed.orEmpty().asSequence().map {it.first}.filter {it.video&&!it.sample}.map {f->
                        PlaybackEpisode(gateway.stream(handle,f).uri,f.path,f.serverFileId,identity(f))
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
                        .putExtra(PlaybackActivity.EXTRA_RATING_MOVIE,metadata?.takeIf { isRateableMovie(it.id) }?.json())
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
            catch(e:Exception) {launchError="Не удалось открыть видео. ${safeError(e)}"}
            finally {
                if(!launched) withContext(NonCancellable+Dispatchers.IO) {queue.delete()}
                launching=false
            }
        }
    }
    val awaitingRemote=!tv&&s.remotePlayback&&!remote.canLaunch
    LaunchedEffect(handle?.hash,s.resumePath,indexed,s.downloadSelection,awaitingRemote) {
        if(indexed==null) return@LaunchedEffect
        if(s.downloadSelection) {
            if(downloadSelection==null) downloadSelection=listOfNotNull(videos.singleOrNull {it.canDownload}?.serverFileId)
            return@LaunchedEffect
        }
        if(autoLaunched||awaitingRemote) return@LaunchedEffect
        val target=if(s.resumePath!=null) allFiles.singleOrNull {it.video&&it.path==s.resumePath} else videos.singleOrNull()
        android.util.Log.d("MJWatch","Automatic file selection: resume=${s.resumePath!=null}, target=${target!=null}")
        if(target!=null) {autoLaunched=true;selection=target.serverFileId;launch(target)}
        if(s.resumePath!=null) {if(target==null) selection=null;model.consumeResume(target==null)}
    }
    val file=visibleFiles.firstOrNull {it.serverFileId==selection&&it.video}
    val downloadFiles=remember(indexed,downloadSelection) {
        val ids=downloadSelection.orEmpty().toSet()
        indexed.orEmpty().map {it.first}.filter {it.serverFileId in ids&&it.canDownload}
    }
    val seasonToDownload = (season ?: implicitSeason).takeIf { episode == null }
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
                model.openDownloads()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                downloadError = safeError(e)
            } finally {
                queueing = false
            }
        }
    }
    if (confirmSeason && seasonToDownload != null && handle != null && release != null) {
        val expected = s.selectedMetadata?.let { model.episodeCatalog(it.id, s.config).episodes.get(seasonToDownload) }
        val found = seasonFiles.mapNotNull { episodeNumber(it.path).episode }.toSet()
        val missing = expected.orEmpty().count { it.number !in found }
        AlertDialog(
            onDismissRequest = { confirmSeason = false },
            title = { Text(if (seasonToDownload == 0) "Скачать спецвыпуски?" else "Скачать сезон $seasonToDownload?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Файлов из выбранной раздачи: ${seasonFiles.size} · ${sizeLabel(seasonFiles.sumOf { it.size })}")
                    if (missing > 0) Text("Серий из каталога, которые не удалось сопоставить: $missing")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSeason = false
                    enqueue { it.enqueueSeason(s.config, release, handle, seasonToDownload, s.selectedMetadata) }
                }, modifier = Modifier.testTag("confirm-season-download")) { Text("Скачать") }
            },
            dismissButton = { TextButton(onClick = { confirmSeason = false }) { Text("Отмена") } }
        )
    }
    detailsPath?.let { path ->
        AlertDialog(
            onDismissRequest = { detailsPath = null },
            title = { Text("Файл серии") },
            text = { Text(path, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { detailsPath = null },
                    modifier = Modifier.tvDialogStartFocus(tv).tvFocusRing(tv)) { Text("Закрыть") }
            },
        )
    }
    val controls:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(tv) {
            if(additionalFiles) SettingsGroup(true) {SettingsCheckbox("Другие файлы",showAll) {showAll=it}}
            Artwork(s.selectedMetadata,s.config,Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(18.dp)),backdrop=true,demo=s.selected?.id?.startsWith("demo:")==true)
            Text(file?.let { selectedFile ->
                val number = episodeNumber(selectedFile.path)
                number.episode?.takeIf { selectingEpisodes && !selectedFile.sample }?.let { "Серия $it" }
                    ?: fileLabel(selectedFile.path)
            } ?: if(selectingEpisodes) "Серия не выбрана" else "Выберите видеофайл",fontSize=20.sp,fontWeight=FontWeight.Bold)
        }
        if(!tv&&s.downloadSelection&&release!=null&&handle!=null) {
            val count=downloadFiles.size
            Action(if(count>1)"Скачать ($count)" else "Скачать",false,Modifier.fillMaxWidth().testTag("file-download"),
                enabled=!s.config.demo&&!queueing&&count>0,icon=Icons.Outlined.FileDownload) {
                enqueue { it.enqueueFiles(s.config,release,handle,downloadFiles,s.selectedMetadata,implicitSeason,
                    episode.takeIf {count==1}) }
            }
        } else if(file!=null) {
            val p=positionByPath[file.path]
            if(p!=null&&tv) Text("Сохранено ${time(p.positionMs)}${if(p.completed) " · завершено" else ""}")
            if(!s.downloadSelection) {
                val onTv=!tv&&s.remotePlayback
                val label=if(onTv) remote.target?.name?.let {"Смотреть на ТВ · $it"} ?: "Смотреть на ТВ" else "Смотреть"
                Action(if(launching) "Открываем видео…" else label+if(p!=null&&!p.completed) " с ${time(p.positionMs)}" else "",
                    tv,Modifier.fillMaxWidth().testTag("file-continue"),enabled=!onTv||remote.canLaunch&&remote.profileKey==s.config.profileKey,
                    icon=Icons.Outlined.PlayArrow,loading=launching) {launch(file)}
            }
        } else Text(if(s.downloadSelection)"Выберите файл для загрузки" else "Выберите файл для просмотра",color=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
    val header:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val error=launchError.ifBlank {downloadError.ifBlank {s.message}}
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        if(s.downloadSelection&&s.config.demo) Text("Загрузки недоступны в деморежиме",color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(s.selectedMetadata?.title ?: s.selected?.displayTitle().orEmpty(),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=if(tv)2 else Int.MAX_VALUE,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if(seasons.isNotEmpty()||season!=null||episode!=null) {
            val seasonChoices:@Composable ()->Unit={
                LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    item {Pill("Все сезоны",season==null,tv){season=null;episode=null;selection=null}}
                    items(seasons,key={it}) {number->Pill("Сезон $number",season==number,tv){season=number;episode=null;selection=null}}
                }
                if(episode!=null)Pill("Серия $episode · показать все серии",true,tv){episode=null;selection=null}
            }
            if(tv)SettingsGroup(true) {
                Column(Modifier.padding(12.dp).focusProperties {
                    onExit={if(requestedFocusDirection==FocusDirection.Down) fileListFocus.requestFocus()}
                }.focusGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {seasonChoices()}
            }
            else seasonChoices()
        }
        if (seasonFiles.isNotEmpty() && seasonToDownload != null && !s.config.demo) {
            Action(if (seasonToDownload == 0) "Скачать спецвыпуски" else "Скачать сезон $seasonToDownload",
                false, Modifier.fillMaxWidth().testTag("file-download-season"),
                enabled = !queueing, icon = Icons.Outlined.FileDownload) { confirmSeason = true }
        } else if (!tv && s.downloadSelection && indexed != null && seasonToDownload != null && !s.config.demo) {
            Text("В раздаче не удалось определить файлы сезона. Отметьте нужные файлы в списке.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(!tv && additionalFiles) {
            TextButton(
                onClick = { showAll = !showAll },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    stateDescription = if (showAll) "Показаны" else "Скрыты"
                },
            ) {
                Icon(if (showAll) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Другие файлы")
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(selectingEpisodes)"Серии" else "Видеофайлы",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f).semantics{heading()})
            if(indexed!=null) Badge(videos.size.toString())
        }
        if(tv)Text("OK — выбрать серию · повторный OK — смотреть",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
    Row(Modifier.fillMaxSize().padding(bottom=20.dp),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(tv)header()
            LazyColumn(Modifier.weight(1f).testTag("file-list")
                .then(if(tv) Modifier.focusRequester(fileListFocus).focusGroup() else Modifier),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=12.dp)) {
                if(!tv)item {header()}
                if(indexed==null) item {LoadingIndicator("Готовим список файлов…")}
                else if(visibleFiles.isEmpty())item {Empty("Нет файлов для выбранного сезона или серии","Попробуйте другой сезон или покажите все серии.",tv,"Показать все серии"){season=null;episode=null;selection=null}}
                items(visibleFiles,key={it.serverFileId}) {f->
                    Box(if(tv) Modifier else Modifier.animateItem(placementSpec=tween(220))) {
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

@Composable private fun LibraryCard(item:LibraryTitle,progress:Map<String,Progress>,state:WatchState,model:WatchModel,tv:Boolean,showMenu:Boolean=false,bookmarkOnly:Boolean=false,restoreFocus:Boolean=false,compact:Boolean=false,resumeArtHeight:Dp?=null,onOpen:()->Unit={},onFocus:()->Unit={}) {
    val e=item.entry
    var menu by remember {mutableStateOf(false)}
    if(menu) {
        AlertDialog(onDismissRequest={menu=false},title={Text(e.title)},text={Text(if(bookmarkOnly) "Убрать из подборки?" else "Позиция просмотра будет удалена. Фильм останется доступен в каталоге.")},confirmButton={TextButton(modifier=Modifier.heightIn(min=48.dp).tvFocusRing(tv),colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),onClick={model.remove(item.records,bookmarkOnly);menu=false}) {Icon(Icons.Outlined.DeleteOutline,null);Spacer(Modifier.width(8.dp));Text("Удалить")}},dismissButton={TextButton(modifier=Modifier.heightIn(min=48.dp).tvDialogStartFocus(tv).tvFocusRing(tv),onClick={menu=false}) {Text("Отмена")}})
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
    val number=p?.let {episodeNumber(it.path)}
    val episode=number?.episode?.let {index->listOfNotNull(number.season?.let {"С$it"},"Серия $index").joinToString(" · ")}
    val progressText=if(compact&&episode==null&&elapsed!=null&&duration!=null) {
        "$elapsed из ${android.text.format.DateUtils.formatElapsedTime(duration/1000)}"
    } else elapsed
    val subtitle=listOfNotNull(episode,progressText).joinToString(" · ").ifEmpty {
        metadata?.let(::titleSubtitle) ?: e.source
    }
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
    NativeCard(tv,cardModifier,outlined=!bookmarkOnly,onLongClick={menu=true},onClick={onOpen();model.restore(e)}) {
        if(bookmarkOnly) {
            val frame = if(tv) Modifier.padding(TvPosterClearance).tvPosterFocus(focused) else Modifier
            Box(frame) {
                CinematicTitleTile(metadata,config,e.title,if(compact) "" else subtitle,"library-poster-${e.id}",demo=demoArt,
                    compactCaption=compact,
                    progress=playbackProgress,action=if(showMenu&&!tv) {{
                        IconButton(onClick={menu=true},modifier=Modifier.align(Alignment.TopEnd)) {
                            Icon(Icons.Outlined.MoreVert,"Действия с «${e.title}»",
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
                if(subtitle.isNotEmpty()) Text(subtitle,fontSize=if(tv) tvUnit(18f).value.sp else 14.sp,
                    lineHeight=if(tv) tvUnit(24f).value.sp else 18.sp,color=secondary,
                    maxLines=if(alignResumeGrid) 1 else Int.MAX_VALUE,overflow=if(alignResumeGrid) TextOverflow.Ellipsis else TextOverflow.Clip)
                playbackProgress?.invoke()
            }
            if(showMenu&&!tv) IconButton(onClick={menu=true}) {Icon(Icons.Outlined.MoreVert,"Действия с «${e.title}»")}
            else Icon(Icons.Outlined.PlayCircle,null,
                modifier=Modifier.padding(end=if(tv) tvUnit(24f) else 18.dp).size(if(tv) tvUnit(32f) else 24.dp),
                tint=colors.primary)
        }
    }
}

@Composable private fun LibraryHeaderActions(model: WatchModel, showLabels: Boolean, tv: Boolean, onHistoryFocus: (Boolean) -> Unit) {
    if (tv) {
        TvActionButton("История", Modifier.testTag("open-library-history").onFocusChanged { onHistoryFocus(it.isFocused) },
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
        library?.titles.orEmpty().filter { it.canContinue(library?.unfinishedTitleKeys.orEmpty()) }.take(2)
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
        if (library == null) LoadingIndicator("Загружаем библиотеку…")
        else LibraryOverviewHint(if (state.config.managed) "Здесь появятся фильмы и сериалы, которые вы начали смотреть."
            else "В прямом режиме позиции просмотра не сохраняются.")
    }
    val watchLaterCards: @Composable (Modifier, Dp) -> Unit = { modifier, spacing ->
        if (watchLater.isNotEmpty()) LibraryPreviewRow(watchLater, columns = 3, gap = spacing, modifier = modifier) {
            key(it.key) { preview(it, LibrarySection.WatchLater, null) }
        } else if (library != null) LibraryOverviewHint("Сохраняйте фильмы и сериалы, чтобы вернуться к ним позже.")
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val expanded = !tv && maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val paneWidth = maxWidth.coerceAtMost(if (expanded) 1080.dp else 640.dp)
        val pane = if (tv) Modifier else Modifier.widthIn(max = paneWidth)
        LazyColumn(
            pane.fillMaxSize().testTag("library-overview").then(if(tv) Modifier.focusRestorer() else Modifier),
            state = listState,
            contentPadding = PaddingValues(top = 8.dp, bottom = (if(tv) tvUnit(32f) else 16.dp) + LocalFloatingNavigationClearance.current),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (expanded) item {
                val columnGap = 24.dp
                val cardGap = 12.dp
                val watchLaterWeight = .57f
                val posterWidth = ((paneWidth - columnGap) * watchLaterWeight - cardGap * 2) / 3
                val resumeHeight = ((posterWidth / PosterAspectRatio - cardGap) / 2).coerceAtLeast(88.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(columnGap)) {
                    Column(Modifier.weight(1f - watchLaterWeight), verticalArrangement = Arrangement.spacedBy(cardGap)) {
                        heading(LibrarySection.Continue)
                        if (continuing.isEmpty()) continueHint()
                        continuing.forEach { key(it.key) { preview(it, LibrarySection.Continue, resumeHeight) } }
                    }
                    Column(Modifier.weight(watchLaterWeight), verticalArrangement = Arrangement.spacedBy(cardGap)) {
                        heading(LibrarySection.WatchLater)
                        watchLaterCards(Modifier, cardGap)
                    }
                }
            } else {
                item { heading(LibrarySection.Continue) }
                if (continuing.isEmpty()) item { continueHint() }
                if (tv && continuing.isNotEmpty()) item {
                    LibraryPreviewRow(continuing, columns = 2, gap = gap) { preview(it, LibrarySection.Continue, null) }
                } else items(continuing, key = { "continue:${it.key}" }) { preview(it, LibrarySection.Continue, null) }

                item { Box(Modifier.padding(top = sectionGap)) { heading(LibrarySection.WatchLater) } }
                if (library != null || watchLater.isNotEmpty()) item {
                    watchLaterCards(Modifier.widthIn(max = if(tv) tvUnit(650f) else 468.dp), gap)
                }
            }

            item { Box(Modifier.padding(top = sectionGap)) { heading(LibrarySection.Top) } }
            when {
                ratings == null -> item { LoadingIndicator("Загружаем оценки…") }
                ratings?.isFailure == true -> item { OperationMessage("Не удалось загрузить оценки", error = true) }
                top.isEmpty() -> item { LibraryOverviewHint("Здесь появятся фильмы и сериалы, которые вы оценили.") }
            }
            if ((tv || expanded) && top.isNotEmpty()) item {
                LibraryPreviewRow(top, columns = 2, gap = if(expanded) 12.dp else gap) { rated(it) }
            } else items(top, key = { "top:${it.title.id}" }) { rated(it) }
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
    val label = if (section == LibrarySection.Top) "Весь топ" else "Весь список"
    val open = { onOpen(); model.page(section.route) }
    val button = Modifier.testTag("open-${section.route}").focusRequester(focus).semantics {
        contentDescription = "Открыть раздел «${section.title}»"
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

@Composable private fun LibraryOverviewHint(message: String) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun LibraryScreen(libraryState:WatchState,library:WatchModel.LibrarySnapshot?,model:WatchModel,tv:Boolean,allowAutoFocus:Boolean,tab:LibrarySection) {
    var returnFocusId by rememberSaveable {mutableStateOf<String?>(null)}
    val restoreFocusId=remember {returnFocusId.takeIf {allowAutoFocus}}
    val filtered=remember(library,tab) {
        library?.titles.orEmpty().filter {entry->
            when(tab) {
                LibrarySection.WatchLater -> entry.entry.bookmarked
                LibrarySection.Continue -> entry.canContinue(library?.unfinishedTitleKeys.orEmpty())
                else -> entry.entry.openedAt>0
            }
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
        val bookmarkOnly=tab==LibrarySection.WatchLater
        val columns=if(tv) 4 else 2
        val cards=remember(filtered,bookmarkOnly,columns) {filtered.chunked(if(bookmarkOnly) columns else 1)}
        if(tab==LibrarySection.Top) {
            key(libraryState.config.titleRatingScope) {
                PersonalTop(libraryState.config, model, tv, restoreFocusId) { returnFocusId = it }
            }
        } else if(tab==LibrarySection.Downloads&&!tv) OfflineScreen(libraryState.config) else LazyColumn(contentPadding=PaddingValues(top=8.dp,bottom=8.dp+LocalFloatingNavigationClearance.current),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            if(library==null) item {LoadingIndicator("Загружаем библиотеку…")}
            else if(filtered.isEmpty()) item { Empty("Пока пусто",if(bookmarkOnly) "Сохраните фильм или сериал на потом" else if(!libraryState.config.managed) "В direct история и позиции не сохраняются. Избранное доступно отдельно." else "Здесь появится то, что вы смотрели",tv,onClick={model.page("search")}) }
            items(cards,key={it.first().key}) {row ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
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
    if(stopConfirmation) AlertDialog(onDismissRequest={stopConfirmation=false},title={Text("Остановить просмотр и применить?")},text={Text("Адрес TorrServer меняется. Позиция текущего просмотра будет сохранена.")},confirmButton={TextButton(onClick={stopConfirmation=false;PlaybackActivity.stopActivePlayback();model.save(c,key,user,password,metadataToken,section)}) {Text("Остановить и применить")}},dismissButton={TextButton(onClick={stopConfirmation=false}) {Text("Отмена")}})
    var leave by remember {mutableStateOf(false)}
    var baseline by remember {mutableStateOf(listOf("","","",""))}
    var preview by remember { mutableStateOf<Config?>(null) }; var importError by remember { mutableStateOf("") }
    if(importError.isNotBlank()) {
        AlertDialog(onDismissRequest={importError=""},title={Text("Импорт и экспорт")},text={Text(importError)},
            confirmButton={TextButton(modifier=Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),onClick={importError=""}) {Text("Понятно")}})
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
    if(leave) AlertDialog(onDismissRequest={leave=false},title={Text("Сохранить изменения?")},text={Text("Введённые параметры ещё не применены")},confirmButton={TextButton(modifier=Modifier.tvFocusRing(tv),onClick={leave=false;applySettings()}) {Text("Сохранить")}},dismissButton={Row {TextButton(modifier=Modifier.tvFocusRing(tv),onClick={leave=false;model.discardDraft();model.back()}) {Text("Не сохранять")};TextButton(modifier=Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),onClick={leave=false}) {Text("Отмена")}}})
    val export=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> val uri=result.data?.data?.takeIf {result.resultCode==android.app.Activity.RESULT_OK}; if(uri!=null) context.contentResolver.openOutputStream(uri)?.use { it.write(encodeConfig(c.copy(torrServer=normalizeDirectAddress(c.torrServer)),includeAccount=false).toByteArray()) } }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> val uri=result.data?.data?.takeIf {result.resultCode==android.app.Activity.RESULT_OK}; if(uri!=null) try {
        val raw=context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes().also { b -> require(b.size<65536) }) }; preview=decodeConfig(raw)
    } catch(_:Exception) {importError="Не удалось импортировать конфигурацию"} }
    fun urlError(raw:String)=raw.isNotBlank()&&runCatching {endpoint(raw)}.isFailure
    fun changed(new:Config) { c=new; model.invalidateChecks() }
    var setupStep by rememberSaveable {mutableIntStateOf(1)}
    val setup=!tv&&!s.configured
    val searchSettings=section=="search"
    val editorScroll=rememberLazyListState()
    val searchModeFocus=remember {FocusRequester()}
    LaunchedEffect(tv,searchSettings) {
        if(tv&&searchSettings) {
            editorScroll.scrollToItem(0)
            withFrameNanos {}
            searchModeFocus.requestFocus()
        }
    }
    val canCheckSearch=c.managed||(!urlError(c.jackett)&&c.hasSearchIndexerIds()&&
        (c.releaseApi!="prowlarr"||c.jackett.isNotBlank()))
    BackHandler(setup&&setupStep==2&&!editorImeVisible) {setupStep=1}
    Row(Modifier.fillMaxSize().then(if(tv&&!s.configured) Modifier.padding(horizontal=tvUnit(80f)) else Modifier),
        horizontalArrangement=if(searchSettings) Arrangement.Center else Arrangement.spacedBy(32.dp)) {
    if(tv&&showIntro) Column(Modifier.weight(.8f).padding(top=32.dp),verticalArrangement=Arrangement.spacedBy(24.dp)) {
        Wordmark();Spacer(Modifier.height(24.dp));Text(if(s.configured) "Настройте\nсвои источники." else "Ваше кино.\nВаши источники.",fontSize=36.sp,lineHeight=44.sp,fontWeight=FontWeight.Bold)
        Text("Jackett найдёт раздачи.\nTorrServer подготовит поток.\nMJWatch начнёт просмотр.",fontSize=18.sp,lineHeight=28.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Badge("Подключения",true)
    }
    LazyColumn(Modifier.weight(1f,fill=!searchSettings).then(if(searchSettings) Modifier.widthIn(max=760.dp).fillMaxWidth() else Modifier).testTag("settings-list"),
        state=editorScroll,verticalArrangement=Arrangement.spacedBy(16.dp),contentPadding=PaddingValues(horizontal=if(!tv&&!s.configured)20.dp else 0.dp,vertical=24.dp)) {
        if(setup)item {Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("ШАГ $setupStep ИЗ 2",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            Heading(if(setupStep==1)"Добавьте источник раздач" else "Подключите TorrServer")
        }} else if(section==null)item{Heading("Подключения")}
        if(searchSettings) {
            item {ReleaseSearchModeSettings(c,tv,searchModeFocus,::changed)}
            item {ReleaseSearchProviderSettings(c,tv,::changed)}
        }
        if((!setup||setupStep==1)&&(section==null||searchSettings))item {SettingsCard(if(searchSettings) "Подключение" else "Источник раздач",Icons.Outlined.Search,tv){
            if(c.managed) {
                val account by model.managed.state.collectAsStateWithLifecycle()
                SettingsHint("Доступные поисковики настраивает администратор сервера MJWatch.")
                if(account.scope==c.scope&&account.me?.optString("role")=="admin") {
                    Action("Управление поиском",tv,secondary=true,icon=Icons.Outlined.Tune){model.page("server-jacred")}
                }
            } else {
            if(!searchSettings) Text("Jackett / JacRed находит раздачи для просмотра.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val addressLabel=when {
                !searchSettings -> "Адрес Jackett / JacRed"
                c.releaseApi=="prowlarr" -> "Адрес Prowlarr"
                else -> "Адрес поисковика"
            }
            NavigationTextField(c.jackett,{key="";changed(c.copy(jackett=it))},label={Text(addressLabel)},isError=urlError(c.jackett),supportingText={Text(when {
                urlError(c.jackett) -> "Введите адрес HTTP или HTTPS без логина и параметров"
                c.releaseApi=="prowlarr" -> "Укажите базовый адрес вашего Prowlarr"
                c.releaseApi=="torznab" -> "Укажите базовый адрес Jackett"
                else -> "Например, https://jac.red"
            })},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(key,{key=it;model.invalidateChecks()},"API-ключ (если требуется)")
            if(searchSettings&&c.releaseApi=="prowlarr") {
                NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text("ID индексаторов Prowlarr")},
                    isError=c.indexers.isNotBlank()&&!c.hasSearchIndexerIds(),supportingText={Text("Укажите числовые ID через запятую, например 2, 7")},
                    modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            }
            }
            Action("Проверить поиск",tv,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.Refresh,enabled=canCheckSearch,loading=s.checkingJackett){model.check(true,c,key,user,password)}
            OperationMessage(s.checkJackett)
        }}
        if((!setup||setupStep==2)&&(section==null||section=="server"))item {SettingsCard("Сервер видео",Icons.Outlined.Dns,tv){
            NavigationTextField(c.torrServer,{user="";password="";changed(c.copy(torrServer=it))},label={Text("Адрес TorrServer")},isError=runCatching{endpoint(normalizeDirectAddress(c.torrServer))}.isFailure&&c.torrServer.isNotBlank(),supportingText={Text(if(runCatching{endpoint(normalizeDirectAddress(c.torrServer))}.isFailure&&c.torrServer.isNotBlank())"Введите http/https URL без логина, query и fragment" else runCatching{"Итоговый адрес: ${normalizeDirectAddress(c.torrServer)}"}.getOrDefault("Введите IP или полный URL"))},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SettingsHint("Для IP без порта используется 8090. В прямом подключении открытия и позиции просмотра не сохраняются.")
            SettingsToggle("Разрешить локальный HTTP",c.localHttp,{changed(c.copy(localHttp=it))},description="Для сервера в вашей локальной сети")
            Action("Проверить TorrServer",tv,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.Refresh,loading=s.checkingTorr){model.check(false,c,key,user,password)}
            OperationMessage(s.checkTorr)
        }}
        if(searchSettings&&!c.managed)item {SettingsDisclosure("Дополнительные параметры",if(c.releaseApi=="prowlarr") "Локальный HTTP" else "Индексаторы и локальный HTTP",Icons.Outlined.Tune,tv){
            if(c.releaseApi!="prowlarr") NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text("Индексаторы (необязательно)")},supportingText={Text("Пусто — все источники")},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),shape=MaterialTheme.shapes.small)
            SettingsToggle("Разрешить локальный HTTP",c.localHttp,{changed(c.copy(localHttp=it))},description="Для источника в вашей локальной сети")
        }}
        if(section=="server")item {SettingsDisclosure("Авторизация сервера",if(user.isNotBlank()||password.isNotBlank())"Авторизация настроена" else "Логин и пароль Basic Auth",Icons.Outlined.Lock,tv,initiallyOpen=user.isNotBlank()||password.isNotBlank()){
            NavigationTextField(user,{user=it;model.invalidateChecks()},label={Text("Basic Auth: логин (необязательно)")},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(password,{password=it;model.invalidateChecks()},"Пароль TorrServer")
            SettingsHint("Оставьте поля пустыми, если TorrServer не запрашивает логин и пароль.")
        }}
        if(section=="catalog")item {SettingsCard("Каталог и обложки",Icons.Outlined.Movie,tv){
            SettingsToggle("Каталог TMDB",c.metadataProvider=="tmdb",{changed(c.copy(metadataProvider=if(it)"tmdb" else "none"))},description="Фильмы, сериалы, описания и постеры")
            if(c.metadataProvider=="tmdb")SecretField(metadataToken,{metadataToken=it},"TMDB Read Access Token")
            SettingsHint("Поиск раздач работает и без каталога. Токен хранится в зашифрованном хранилище устройства.")
        }}
        if(section==null)item {SettingsCard("Режим просмотра",Icons.Outlined.PlayCircleOutline,tv){
            SettingsToggle("Демонстрация с локальным видео",c.demo,{changed(c.copy(demo=it))},description="Проверить интерфейс и плеер без подключения источников")
        }}
        if(setup&&setupStep==1&&!c.demo)item {Action("Далее · TorrServer",false,Modifier.fillMaxWidth(),enabled=!urlError(c.jackett),icon=Icons.Outlined.ArrowForward){setupStep=2}}
        if(section==null)item {SettingsDisclosure("Дополнительные настройки","Протокол, авторизация, каталог и тема",Icons.Outlined.Tune,tv){
            Text("Протокол поиска",style=MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("auto" to "Авто","torznab" to "Torznab","jacred" to "JacRed JSON").forEach{(id,label)->Pill(label,c.releaseApi==id,tv){changed(c.copy(releaseApi=id))}}}
            NavigationTextField(c.indexers,{changed(c.copy(indexers=it))},label={Text("Индексаторы (необязательно)")},supportingText={Text("Пусто — все источники")},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),shape=MaterialTheme.shapes.small)
            NavigationTextField(user,{user=it;model.invalidateChecks()},label={Text("Basic Auth: логин (необязательно)")},modifier=Modifier.fillMaxWidth().tvFieldNavigation(),singleLine=true,shape=MaterialTheme.shapes.small)
            SecretField(password,{password=it;model.invalidateChecks()},"Пароль TorrServer")
            SettingsToggle("Каталог TMDB",c.metadataProvider=="tmdb",{changed(c.copy(metadataProvider=if(it)"tmdb" else "none"))})
            if(c.metadataProvider=="tmdb")SecretField(metadataToken,{metadataToken=it},"TMDB Read Access Token")
            Text("Оформление",style=MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("system" to "Системная","dark" to "Тёмная","light" to "Светлая").forEach{(id,label)->Pill(label,c.theme==id,tv){c=c.copy(theme=id)}}}
        }}
        if(section!=null||!setup||setupStep==2||c.demo)item {Action(if(s.busy)"Сохранение…" else if(section==null)"Сохранить и продолжить" else "Сохранить",tv,Modifier.fillMaxWidth(),enabled=!s.busy&&(!searchSettings||canCheckSearch),icon=Icons.Outlined.Check,loading=s.busy){applySettings()}}
        if(s.message.isNotBlank())item {OperationMessage(s.message,error=true)}
        if(section==null)item {SettingsCard("Перенос настроек",Icons.Outlined.ImportExport,tv){
            Action("Импорт конфигурации",tv,secondary=true,icon=Icons.Outlined.FileDownload) {try {val request=filePickerIntent(context,ActivityResultContracts.OpenDocument().createIntent(context,arrayOf("application/json")));if(request==null) importError="На устройстве нет приложения для выбора файлов. Подключитесь по QR или введите настройки вручную." else importer.launch(request)} catch(_:android.content.ActivityNotFoundException) {importError="На устройстве нет приложения для выбора файлов. Подключитесь по QR или введите настройки вручную."}}
            TextButton(onClick={if(!urlError(c.jackett)&&(c.torrServer.isBlank()||runCatching {endpoint(normalizeDirectAddress(c.torrServer))}.isSuccess)) try {val request=filePickerIntent(context,ActivityResultContracts.CreateDocument("application/json").createIntent(context,"mjwatch-config.json"));if(request==null) importError="На устройстве нет приложения для сохранения файлов. Используйте QR или настройте подключение вручную." else export.launch(request)} catch(_:android.content.ActivityNotFoundException) {importError="На устройстве нет приложения для сохранения файлов. Используйте QR или настройте подключение вручную."} else importError="Исправьте адреса перед экспортом"}) {Text("Экспорт конфигурации")}
            SettingsHint("Экспорт не содержит ключей и паролей. Подключения можно сохранить без проверки.")
        }}
        if(section==null)item {Text("MJWatch ${model.updates.versionName} · TMDB: необязательный каталог. This product uses the TMDB API but is not endorsed or certified by TMDB.\nТестовое видео: Android Emulator virtual scene, Apache 2.0",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
    }
    preview?.let { imported -> AlertDialog(onDismissRequest={preview=null},title={Text("Применить конфигурацию?")},text={Text("Jackett: ${imported.jackett}\nИндексаторы: ${imported.indexers}\nTorrServer: ${imported.torrServer}\nКлючи потребуется ввести заново. Сетевые запросы не выполнялись.")},confirmButton={TextButton(onClick={c=imported.copy(serverId="",userId="");key="";user="";password="";preview=null;model.invalidateChecks()}) {Text("Применить к форме")}},dismissButton={TextButton(onClick={preview=null}) {Text("Отмена")}}) }
}
@Composable private fun SecretField(value:String,onChange:(String)->Unit,label:String) =
    ServerSecret(value,onChange,label,modifier=Modifier)
internal fun time(ms:Long):String = "%d:%02d".format(ms/60000,ms/1000%60)

@Composable private fun SettingsOverview(s:WatchState,model:WatchModel,tv:Boolean,sectionFocus:FocusRequester,onExit:()->Unit) {
    var selectedSection by rememberSaveable {mutableStateOf("Подключения")}
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var themes by remember {mutableStateOf(false)}
    if(themes) AlertDialog(onDismissRequest={themes=false},title={Text("Тема")},text={Column {listOf("system" to "Как в системе","dark" to "Тёмная","light" to "Светлая").forEach {(id,label)->PreferenceChoice(label,s.config.theme==id) {scope.launch {Settings(context).save(s.config.copy(theme=id))};themes=false}}}},confirmButton={TextButton(onClick={themes=false}) {Text("Закрыть")}})
    val appearance:@Composable ()->Unit={SettingsCard("Тема приложения",Icons.Outlined.Palette,tv) {
        Text("Выберите оформление для этого устройства.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        listOf("system" to "Как в системе","dark" to "Тёмная","light" to "Светлая").forEach {(id,label)->PreferenceChoice(label,s.config.theme==id,tv) {scope.launch {Settings(context).save(s.config.copy(theme=id))}}}
    }}
    if(tv) {
        val sections = listOfNotNull("Подключения", "Аккаунт".takeIf { s.config.managed },
            "Воспроизведение", "Оформление", "О приложении")
        val section = selectedSection.takeIf { it in sections } ?: sections.first()
        val panelFocus=remember {FocusRequester()}
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
            Column(Modifier.width(tvUnit(320f)).verticalScroll(rememberScrollState()).focusProperties {
                onEnter={if(requestedFocusDirection==FocusDirection.Left) sectionFocus.requestFocus()}
            }.focusGroup(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                sections.forEach {label->
                    val active=section==label
                    Action(label,true,Modifier.fillMaxWidth().then(if(active) Modifier.focusRequester(sectionFocus) else Modifier)
                        .focusProperties {right=panelFocus}
                        .onFocusChanged {if(it.isFocused) selectedSection=label}
                        .semantics {selected=active;role=Role.Tab},secondary=!active) {selectedSection=label}
                }
                Action("Выйти из приложения",true,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.ExitToApp,onClick=onExit)
            }
            val sectionScroll=key(section) {rememberScrollState()}
            Column(Modifier.weight(1f).verticalScroll(sectionScroll).padding(vertical=4.dp)
                .focusRequester(panelFocus).focusGroup(),verticalArrangement=Arrangement.spacedBy(16.dp)) {when(section) {
                "Подключения"->SettingsCard("Источники и сервер",Icons.Outlined.Hub,true){ConnectionLinks(s,model,true)}
                "Аккаунт"->AccountLinks(s,model,true)
                "Воспроизведение"->PlaybackPreferences(true,model)
                "Оформление"->appearance()
                else->Column(verticalArrangement=Arrangement.spacedBy(20.dp)) {Wordmark();UpdateLink(model,true);if(!s.config.managed)DeviceSettingsLink(model,true);Text("TMDB: необязательный каталог. This product uses the TMDB API but is not endorsed or certified by TMDB.")}
            }}
        }
        return
    }
    LazyColumn(Modifier.testTag("settings-list"),verticalArrangement=Arrangement.spacedBy(20.dp),contentPadding=PaddingValues(top=16.dp,bottom=16.dp+LocalFloatingNavigationClearance.current)) {
        item {SettingsCard("Источники и сервер",Icons.Outlined.Hub,false){ConnectionLinks(s,model,false)}}
        if(s.config.managed)item {SettingsCard("Аккаунт",Icons.Outlined.PersonOutline,false){AccountLinks(s,model,false)}}
        item {PlaybackPreferences(false,model)}
        item {SettingsCard("Оформление",Icons.Outlined.Contrast,false) {
            SettingsActionRow(Icons.Outlined.Palette,"Тема",when(s.config.theme) {"dark"->"Тёмная";"light"->"Светлая";else->"Как в системе"},false) {themes=true}
        }}
        item {SettingsCard("Приложение",Icons.Outlined.Info,false) {
            SettingsActionRow(Icons.Outlined.Storage,"Хранилище и кеш","Размеры и очистка",false){model.page("settings-storage")}
            UpdateLink(model,false)
            if(!s.config.managed)DeviceSettingsLink(model,false)
        }}
        item {Action("Выйти из приложения",false,Modifier.fillMaxWidth(),secondary=true,icon=Icons.Outlined.ExitToApp,onClick=onExit)}
        item {Text("MJWatch ${model.updates.versionName}\nTMDB: необязательный каталог. This product uses the TMDB API but is not endorsed or certified by TMDB.\nТестовое видео: Android Emulator virtual scene, Apache 2.0",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=12.sp)}
    }
}
@Composable private fun PlaybackPreferences(tv:Boolean,model:WatchModel) {
    val context=LocalContext.current
    val prefs=remember {context.getSharedPreferences("playback-preferences",0)}
    var audio by remember {mutableStateOf(prefs.getString("audio-language",null))}
    var subtitlesOff by remember {mutableStateOf(prefs.getBoolean("subtitles-off",false))}
    var quality by remember {mutableStateOf(prefs.getString("quality","Все") ?: "Все")}
    var qualityDialog by remember {mutableStateOf(false)}
    if(qualityDialog) AlertDialog(onDismissRequest={qualityDialog=false},title={Text("Качество раздач")},text={Column {listOf("Все","720p","1080p","2160p").forEach {label->PreferenceChoice(label,quality==label,tv) {quality=label;prefs.edit().putString("quality",label).apply();model.preferencesChanged();qualityDialog=false}}}},confirmButton={TextButton(onClick={qualityDialog=false}) {Text("Закрыть")}})
    var dialog by remember {mutableStateOf(false)}
    if(dialog) AlertDialog(onDismissRequest={dialog=false},title={Text("Язык аудио")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {listOf(null to "Авто","ru" to "Русский","en" to "Английский","ja" to "Японский").forEach {(id,label)->PreferenceChoice(label,audio==id,tv) {audio=id;prefs.edit().putString("audio-language",id).apply();model.preferencesChanged();dialog=false}}}},confirmButton={TextButton(onClick={dialog=false}) {Text("Закрыть")}})
    var subtitles by remember {mutableStateOf(prefs.getString("subtitle-language",null))}
    var subtitleDialog by remember {mutableStateOf(false)}
    val subtitleLabel=if(subtitlesOff) "Выключены" else when(subtitles) {"ru"->"Русский";"en"->"Английский";else->"Автоматически"}
    if(subtitleDialog) AlertDialog(onDismissRequest={subtitleDialog=false},title={Text("Субтитры")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("auto" to "Автоматически","off" to "Выключены","ru" to "Русский","en" to "Английский").forEach {(id,label)->PreferenceChoice(label,if(id=="off") subtitlesOff else !subtitlesOff&&(subtitles ?: "auto")==id,tv) {
            subtitlesOff=id=="off";subtitles=id.takeIf {it!="auto"&&it!="off"};prefs.edit().putBoolean("subtitles-off",subtitlesOff).putString("subtitle-language",subtitles).apply();model.preferencesChanged();subtitleDialog=false
        }}
    }},confirmButton={TextButton(onClick={subtitleDialog=false}) {Text("Закрыть")}})
    SettingsCard("Воспроизведение",Icons.Outlined.PlayCircleOutline,tv) {
        Text("Предпочтения для следующих просмотров. Дорожки можно менять и в самом плеере.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsGroup(tv) {
        SettingsActionRow(Icons.Outlined.HighQuality,"Предпочтительное качество",if(quality=="Все") "Любое" else quality,tv) {qualityDialog=true}
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Translate,"Язык аудио",when(audio) {"ru"->"Русский";"en"->"Английский";"ja"->"Японский";else->"Авто"},tv) {dialog=true}
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Subtitles,"Субтитры",subtitleLabel,tv) {subtitleDialog=true}
        SettingsDivider()
        MovieRatingToggle(tv, model.titleRatings)
        if (!tv) {
            val suggestTv by model.tvSuggestions.collectAsStateWithLifecycle()
            SettingsDivider()
            SettingsToggle(
                "Предлагать подключение к ТВ", suggestTv, model::setTvSuggestions,
                modifier = Modifier.testTag("settings-tv-suggestions"),
                description = "Показывать доступные экраны и управление просмотром в приложении.",
                icon = Icons.Outlined.Tv,
            )
        }
        }
    }
}

@Composable internal fun SettingsRow(icon:ImageVector,title:String,value:String,modifier:Modifier=Modifier,chevron:Boolean=true,expanded:Boolean?=null) {
    Row(modifier.fillMaxWidth().heightIn(min=48.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,tint=MaterialTheme.colorScheme.onSurface)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {Text(title,fontWeight=FontWeight.Medium,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurface);Text(value.ifBlank {"Не настроен"},fontSize=13.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)}
        if(chevron) Icon(if(expanded==true)Icons.Outlined.ExpandLess else if(expanded==false)Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun PreparingScreen(s:WatchState,model:WatchModel,tv:Boolean) {
    val recoveryFocus=remember {FocusRequester()}
    val canRetry=!s.busy&&!s.message.contains("Нет magnet",ignoreCase=true)&&model.canStartPlayback
    LaunchedEffect(s.busy,canRetry) {if(tv){withFrameNanos {};recoveryFocus.requestFocus()}}
    var elapsed by remember {mutableIntStateOf(0)}
    LaunchedEffect(s.busy) {while(s.busy) {delay(1000);elapsed++}}
    val artwork:@Composable ()->Unit={Artwork(s.selectedMetadata,s.config,Modifier.fillMaxWidth().aspectRatio(if(tv) 1.4f else 2f).clip(RoundedCornerShape(20.dp)),backdrop=true,demo=s.selected?.id?.startsWith("demo:")==true)}
    val content:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(if(tv) 12.dp else 20.dp)) {
        Text(s.selectedMetadata?.title ?: s.selected?.displayTitle().orEmpty(),fontSize=12.sp,letterSpacing=1.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Heading(if(s.busy) "Готовим к просмотру" else "Не удалось подготовить поток")
        if(s.busy) {
            Column(Modifier.fillMaxWidth().background(featureSurfaceGradient(),MaterialTheme.shapes.large).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                PreparationStep(Icons.Outlined.CheckCircle,"Раздача выбрана",s.selected?.resolution.orEmpty(),true)
                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=.15f))
                Row(horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp);Column {Text("Получаем информацию о файлах",fontWeight=FontWeight.Medium);Text("Ожидаем ответ TorrServer",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=.15f))
                PreparationStep(Icons.Outlined.PlayCircle,"Затем — выбор файла","Видео откроется в плеере",false)
            }
            Text("Прошло $elapsed с. Подготовку можно отменить.",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(!s.busy&&s.message.isNotBlank()) Text(s.message,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
        if(!s.busy) {Icon(Icons.Outlined.CloudOff,null,Modifier.size(48.dp),tint=MaterialTheme.colorScheme.error);if(canRetry)Action("Повторить",tv,Modifier.focusRequester(recoveryFocus),icon=Icons.Outlined.Refresh) {model.prepare()};Action("Подключения",tv,secondary=true,icon=Icons.Outlined.Settings) {model.page("connections")}}
        Action(if(s.busy) "Отменить" else "К раздачам",tv,(if(tv&&!canRetry) Modifier.focusRequester(recoveryFocus) else Modifier).then(if(tv) Modifier else Modifier.fillMaxWidth()),secondary=true,icon=Icons.Outlined.Close) {model.back()}
    }}
    if(tv) Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top=24.dp),horizontalArrangement=Arrangement.spacedBy(28.dp)) {
        if(s.busy) {Box(Modifier.weight(1.1f)) {content()};Box(Modifier.weight(.9f)) {artwork()}} else {Box(Modifier.weight(.8f)) {artwork()};Box(Modifier.weight(1.2f)) {content()}}
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=16.dp),verticalArrangement=Arrangement.spacedBy(24.dp)) {artwork();content()}
}
@Composable private fun PreparationStep(icon:ImageVector,title:String,subtitle:String,complete:Boolean) {
    Row(horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,tint=if(complete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Column {Text(title,fontWeight=FontWeight.Medium,lineHeight=22.sp,color=if(complete) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant);Text(subtitle,fontSize=13.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}

@Composable internal fun SettingsGroup(tv:Boolean,featured:Boolean=false,content:@Composable ColumnScope.()->Unit) {
    val shape=MaterialTheme.shapes.large
    val background=if(featured) Modifier.background(featureSurfaceGradient(),shape) else Modifier.background(MaterialTheme.colorScheme.surface,shape)
    Column(Modifier.fillMaxWidth().then(background).then(if(tv) Modifier else Modifier.clip(shape)),content=content)
}
@Composable internal fun SettingsDivider() {HorizontalDivider(Modifier.padding(horizontal=16.dp),color=MaterialTheme.colorScheme.outline.copy(alpha=.18f))}
@Composable internal fun SettingsActionRow(icon:ImageVector,title:String,value:String,tv:Boolean,onClick:()->Unit) =
    SettingsActionRow(icon,title,value,tv,expanded=null,onClick=onClick)
@Composable internal fun SettingsActionRow(icon:ImageVector,title:String,value:String,tv:Boolean,expanded:Boolean?,onClick:()->Unit) {
    if(tv) NativeCard(true,Modifier.fillMaxWidth(),onClick=onClick) {SettingsRow(icon,title,value,Modifier.padding(16.dp),expanded=expanded)}
    else Surface(onClick=onClick,color=androidx.compose.ui.graphics.Color.Transparent,modifier=Modifier.fillMaxWidth()) {SettingsRow(icon,title,value,Modifier.padding(horizontal=16.dp,vertical=8.dp),expanded=expanded)}
}
@Composable private fun ConnectionLinks(s:WatchState,model:WatchModel,tv:Boolean) {
    val account by model.managed.state.collectAsState()
    val managed=account.takeIf {it.scope==s.config.scope}
    val admin=managed?.me?.optString("role")=="admin"
    SettingsGroup(tv) {
        SettingsActionRow(Icons.Outlined.Search,"Поиск раздач",when {
            s.config.demo -> "Демонстрационный режим"
            s.config.managed -> "Сервер MJWatch"
            else -> s.config.jackett
        },tv) {model.page("settings-search")}
        if(!s.config.managed) {
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.Dns,"TorrServer",if(s.config.demo) "Локальное тестовое видео" else s.config.torrServer,tv) {model.page("settings-server")}
            SettingsDivider()
            SettingsActionRow(Icons.Outlined.Movie,"Каталог",if(s.config.metadataProvider=="tmdb") "TMDB" else "Метаданные и обложки",tv) {model.page("settings-catalog")}
        }
        SettingsDivider()
        SettingsActionRow(Icons.Outlined.Cloud,"Способ подключения",if(s.config.managed) "Сервер MJWatch" else "TorrServer · Без истории",tv){model.page("connection-choice")}

    }
}
@Composable private fun UpdateLink(model:WatchModel,tv:Boolean) {
    val update by model.updates.state.collectAsStateWithLifecycle()
    val requester=remember {FocusRequester()}
    var restoreFocus by rememberSaveable {mutableStateOf(false)}
    LaunchedEffect(Unit) {if(tv&&restoreFocus) {withFrameNanos {};requester.requestFocus()}}
    SettingsGroup(tv) {Box(Modifier.focusRequester(requester).focusGroup()) {SettingsActionRow(Icons.Outlined.SystemUpdate,"Обновления",update.available?.let {"Доступна ${it.versionName} · сборка ${it.versionCode}"} ?: "Версия ${model.updates.versionName} · сборка ${model.updates.versionCode}",tv) {restoreFocus=true;model.page("settings-updates")}}}
}
@Composable private fun RailButton(tv:Boolean,icon:ImageVector,label:String,selected:Boolean,modifier:Modifier,previewOnFocus:Boolean,onClick:()->Unit) {
    val colors=MaterialTheme.colorScheme;val shape=RoundedCornerShape(12.dp)
    if(tv) androidx.tv.material3.IconButton(onClick=onClick,modifier=modifier.semantics {this.selected=selected;role=Role.Tab},shape=androidx.tv.material3.IconButtonDefaults.shape(shape=shape),scale=androidx.tv.material3.IconButtonDefaults.scale(focusedScale=1f,pressedScale=1f),colors=androidx.tv.material3.IconButtonDefaults.colors(containerColor=if(selected) colors.primaryContainer else colors.background,contentColor=if(selected) colors.primary else colors.onSurface,focusedContainerColor=if(selected||previewOnFocus) colors.primaryContainer else colors.surfaceContainerHigh,focusedContentColor=if(selected||previewOnFocus) colors.primary else colors.onSurface),border=androidx.tv.material3.IconButtonDefaults.border(focusedBorder=tvFocusBorder(12.dp))) {Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {Icon(icon,label,Modifier.size(24.dp),tint=androidx.tv.material3.LocalContentColor.current);Text(label,fontSize=11.sp,color=androidx.tv.material3.LocalContentColor.current,maxLines=1)}}
    else Surface(onClick=onClick,modifier=modifier.tvFocusRing(true,shape).semantics {this.selected=selected;role=Role.Tab},shape=shape,color=if(selected) colors.primaryContainer else colors.background,contentColor=if(selected) colors.primary else colors.onSurface) {Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {Icon(icon,label,Modifier.size(24.dp))}}
}
