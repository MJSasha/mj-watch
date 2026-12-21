@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mjwatch.core.*
import dev.mjwatch.playback.*
import kotlinx.coroutines.*

internal enum class TvHeaderMenu { Playback, Devices, Picker }

private sealed interface TvHeaderPanel {
    data class Playback(val video: RemoteVideo, val busy: Boolean) : TvHeaderPanel
    data class Devices(val name: String, val status: String) : TvHeaderPanel
    data class Picker(val devices: List<ManagedDevice>, val canDiscover: Boolean) : TvHeaderPanel
}

private fun ManagedDevice.canReceiveVideo() = type == "tv" && remoteVideo && !revoked

@Composable
internal fun rememberAvailableTvs(config: Config, secrets: SecretStore, enabled: Boolean): List<ManagedDevice> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var devices by remember(config.profileKey, enabled) { mutableStateOf(emptyList<ManagedDevice>()) }
    LaunchedEffect(config, lifecycle, enabled) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val api = ManagedApi(config, secrets)
            while (true) {
                devices = try {
                    withContext(Dispatchers.IO) { managedDevices(api.authorized("devices")) }
                        .filter { it.canReceiveVideo() && it.available }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                delay(4_000L)
            }
        }
    }
    return devices
}

@Composable
internal fun Modifier.dismissTvMenuOnOutsideTap(
    enabled: Boolean,
    anchor: () -> LayoutCoordinates?,
    onDismiss: () -> Unit,
): Modifier {
    if (!enabled) return this
    var container by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val currentAnchor by rememberUpdatedState(anchor)
    val dismiss by rememberUpdatedState(onDismiss)
    return onGloballyPositioned { container = it }.pointerInput(Unit) {
        awaitEachGesture {
            // Popup taps go to its own window. The anchor handles its own toggle.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val root = container?.takeIf { it.isAttached }
            val button = currentAnchor()?.takeIf { it.isAttached }
            if (root != null && button != null && root.localBoundingBoxOf(button).contains(down.position)) {
                return@awaitEachGesture
            }
            val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
            if (up != null && (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) dismiss()
        }
    }
}

@Composable
internal fun TvHeaderButton(
    remote: RemotePlaybackState,
    devices: List<ManagedDevice>,
    offer: Boolean,
    detail: Boolean,
    onArtwork: Boolean,
    menu: TvHeaderMenu?,
    onMenu: (TvHeaderMenu?) -> Unit,
    onConnect: (ManagedDevice) -> Unit,
    onRetry: () -> Unit,
    onDisconnect: () -> Unit,
    canDiscover: Boolean,
    maxButtonWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val target = remote.target
    val connecting = remote.busy && !remote.connected
    val connected = target != null && remote.connected
    val lost = target != null && !connecting && !connected
    val video = target?.video?.takeIf { connected && it.active }
    val direct = devices.singleOrNull { it.remotePlaybackActive } ?: devices.singleOrNull()
    val joining = direct?.remotePlaybackActive == true
    val offering = target == null && offer && devices.isNotEmpty()
    val shown = target != null || offering || detail
    val visibility = remember { MutableTransitionState(shown && !offering) }
    visibility.targetState = shown
    if (!shown && !visibility.currentState && visibility.isIdle) return

    val colors = MaterialTheme.colorScheme
    val status = appText(when {
        connecting -> R.string.watch_tv_header_connecting
        lost -> R.string.watch_tv_header_lost
        video != null -> R.string.watch_tv_header_playing
        else -> R.string.watch_tv_header_connected
    })
    val firstLine = target?.name ?: when {
        !offering -> ""
        direct == null -> appText(R.string.watch_choose_screen_2)
        joining -> appText(R.string.watch_connect_2)
        else -> appText(R.string.watch_tv_header_connect)
    }
    val secondLine = when {
        target != null -> status
        !offering -> ""
        direct == null -> appText(R.string.watch_available_screens)
        joining -> appText(R.string.watch_tv_header_already_playing, direct.name)
        else -> direct.name
    }
    val largeText = LocalDensity.current.fontScale >= 1.3f
    val motion = android.animation.ValueAnimator.areAnimatorsEnabled()
    val panel = when {
        !shown || menu == null -> null
        connected && video != null && menu == TvHeaderMenu.Playback -> TvHeaderPanel.Playback(video, remote.busy)
        connected -> TvHeaderPanel.Devices(target.name, status)
        target == null && menu == TvHeaderMenu.Picker -> TvHeaderPanel.Picker(devices, canDiscover)
        else -> null
    }
    val expanded = panel != null
    val arrow by animateFloatAsState(if (expanded && motion) 180f else 0f,
        if (motion) tween(200) else snap(), label = "TV menu arrow")
    val focus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    fun closeMenu() { onMenu(null) }
    BackHandler(expanded) {
        closeMenu()
        inputMode.requestInputMode(InputMode.Keyboard)
        focus.requestFocus()
    }
    AnimatedVisibility(
        visibleState = visibility,
        enter = if (motion) fadeIn(tween(200))
            else EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        Box(if (offering) Modifier.testTag("remote-tv-suggestion") else Modifier) {
            Surface(
                onClick = {
                    when {
                        expanded -> closeMenu()
                        connected -> onMenu(if (video == null) TvHeaderMenu.Devices else TvHeaderMenu.Playback)
                        lost -> onRetry()
                        offering && direct != null -> onConnect(direct)
                        else -> onMenu(TvHeaderMenu.Picker)
                    }
                },
                enabled = !connecting,
                modifier = modifier.widthIn(min = 48.dp, max = maxButtonWidth.coerceAtLeast(48.dp))
                    .heightIn(min = 48.dp).focusRequester(focus)
                    .testTag(if (detail) "detail-cast" else "tv-header-button").semantics {
                        role = Role.Button
                        liveRegion = LiveRegionMode.Polite
                        if (lost) onClick(label = appText(R.string.watch_retry), action = null)
                    },
                color = if (onArtwork && firstLine.isEmpty()) Color(0xcf10171c) else colors.surface,
                shape = CircleShape,
            ) {
                if (firstLine.isEmpty()) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_cast), appText(R.string.watch_where_to_watch), Modifier.size(24.dp))
                    }
                } else {
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val accent = when {
                            !lost -> colors.primary
                            colors.surface.luminance() < .5f -> Color(0xFFFFB35F)
                            else -> Color(0xFF854700)
                        }
                        Icon(Icons.Outlined.Tv, null, Modifier.size(20.dp), tint = accent)
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(firstLine, style = MaterialTheme.typography.labelMedium,
                                color = if (offering) accent else colors.onSurface, maxLines = if (offering && largeText) 2 else 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(secondLine, style = MaterialTheme.typography.bodySmall,
                                color = if (connected || lost) accent else colors.onSurfaceVariant,
                                maxLines = if (largeText) 2 else 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (connected) Icon(
                            if (!motion && expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                            Modifier.size(16.dp).rotate(arrow), tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            TvHeaderPopup(panel, motion) { displayedPanel ->
                when (displayedPanel) {
                    is TvHeaderPanel.Playback ->
                        TvPlaybackMenu(displayedPanel.video, displayedPanel.busy) { onMenu(TvHeaderMenu.Devices) }
                    is TvHeaderPanel.Devices -> TvDevicesMenu(displayedPanel.name, displayedPanel.status, onDisconnect)
                    is TvHeaderPanel.Picker -> TvPickerMenu(displayedPanel.devices, displayedPanel.canDiscover, onConnect)
                }
            }
        }
    }
}

@Composable
internal fun <Panel : Any> TvHeaderPopup(
    panel: Panel?,
    motion: Boolean,
    content: @Composable ColumnScope.(Panel) -> Unit,
) {
    var lastPanel by remember { mutableStateOf<Panel?>(null) }
    if (panel != null) SideEffect { lastPanel = panel }
    // Keep the panel that was on screen while the popup animates out.
    val displayedPanel = panel ?: lastPanel ?: return
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = panel != null
    if (panel == null && !visible.currentState && visible.isIdle) return
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    val position = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
            ): IntOffset = IntOffset(
                (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                (anchorBounds.bottom + gap).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
            )
        }
    }
    // The activity handles Back and outside taps. Keep its navigation and the anchor reachable.
    Popup(position, properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
        val origin = TransformOrigin(.95f, 0f)
        AnimatedVisibility(
            visibleState = visible,
            enter = fadeIn(tween(200)) + if (motion) scaleIn(tween(200), .95f, origin) else EnterTransition.None,
            exit = fadeOut(tween(200)) + if (motion) scaleOut(tween(200), .95f, origin) else ExitTransition.None,
        ) {
            val configuration = LocalConfiguration.current
            val panelWidth = if (LocalDensity.current.fontScale >= 1.3f) 400.dp else 328.dp
            Surface(
                modifier = Modifier.width(minOf(panelWidth, (configuration.screenWidthDp - 40).dp))
                    .heightIn(max = (configuration.screenHeightDp * .65f).dp)
                    .testTag("remote-tv-panel"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                    content(displayedPanel)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TvPlaybackMenu(video: RemoteVideo, busy: Boolean, onDevices: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val artwork by RemotePlaybackService.remoteArtwork.collectAsState()
    val poster = artwork?.takeIf { it.first == video.metadataId }?.second
    val episode = listOfNotNull(
        video.season?.let { appText(R.string.watch_season_1, it) },
        video.episode?.let { appText(R.string.watch_episode_1, it) },
    ).joinToString(" · ")
    Column(Modifier.testTag("remote-tv-controls")) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val posterFrame = Modifier.size(44.dp, 64.dp).clip(RoundedCornerShape(8.dp))
            if (poster != null) {
                Image(remember(poster) { poster.asImageBitmap() }, null, posterFrame, contentScale = ContentScale.Crop)
            } else if (video.releaseId.startsWith("demo:")) {
                Image(painterResource(R.drawable.demo_orbit), null, posterFrame,
                    contentScale = ContentScale.Crop, alignment = Alignment.CenterEnd)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (episode.isNotEmpty()) Text(episode, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (video.duration > 0) {
            LinearProgressIndicator(
                progress = { (video.position.toFloat() / video.duration).coerceIn(0f, 1f) },
                modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth().height(3.dp),
                color = colors.primary, trackColor = colors.onSurface.copy(alpha = .16f),
                gapSize = 0.dp, drawStopIndicator = {},
            )
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val enabled = !busy && video.status != "loading"
            val playing = video.status == "playing"
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(enabled = enabled && video.previousEpisode, onClick = {
                    RemotePlaybackService.mediaController()?.transportControls?.skipToPrevious()
                }) { Icon(Icons.Outlined.SkipPrevious, appText(R.string.watch_previous_episode)) }
                FilledIconButton(
                    enabled = enabled,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                    ),
                    onClick = {
                        RemotePlaybackService.mediaController()?.transportControls?.let { if (playing) it.pause() else it.play() }
                    },
                ) {
                    Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        appText(if (playing) R.string.watch_pause else R.string.watch_play))
                }
                IconButton(enabled = enabled && video.nextEpisode, onClick = {
                    RemotePlaybackService.mediaController()?.transportControls?.skipToNext()
                }) { Icon(Icons.Outlined.SkipNext, appText(R.string.watch_next_episode)) }
            }
            TextButton(
                onClick = onDevices,
                modifier = Modifier.heightIn(min = 48.dp).testTag("remote-tv-devices"),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.Outlined.Tv, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(appText(R.string.watch_tv_header_devices_action))
            }
        }
    }
}

@Composable
private fun TvDevicesMenu(name: String, status: String, onDisconnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("remote-tv-devices-menu"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(appText(R.string.watch_tv_header_devices), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.heightIn(min = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Tv, null, Modifier.size(20.dp), tint = colors.primary)
            Column {
                Text(name, style = MaterialTheme.typography.labelLarge)
                Text(status, style = MaterialTheme.typography.bodySmall, color = colors.primary)
            }
        }
        Surface(onClick = onDisconnect, modifier = Modifier.fillMaxWidth().testTag("remote-tv-disconnect"),
            shape = MaterialTheme.shapes.medium, color = colors.surface) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.LinkOff, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Text(appText(R.string.watch_disconnect_from_tv), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun TvPickerMenu(devices: List<ManagedDevice>, canDiscover: Boolean, onConnect: (ManagedDevice) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(appText(R.string.watch_where_to_watch), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    if (devices.isEmpty()) {
        Text(appText(if (canDiscover) R.string.watch_no_tvs_available_open_mjwatch_on_a
            else R.string.watch_sign_in_to_your_mjwatch_account_to), Modifier.padding(top = 8.dp))
    }
    val duplicateNames = devices.groupingBy { it.name }.eachCount()
    devices.forEach { device ->
        Surface(onClick = { onConnect(device) }, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().testTag("target-${device.id}"),
            shape = MaterialTheme.shapes.medium, color = colors.surface) {
            Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Tv, null, Modifier.size(20.dp), tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text(if (duplicateNames[device.name] == 1) device.name else "${device.name} · ${device.shortId}",
                        style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(appText(if (device.remotePlaybackActive) R.string.watch_tv_header_playing else R.string.watch_available),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(appText(R.string.watch_connect_2), style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
        }
    }
}

@Composable
internal fun TvConnectionLost(name: String, onRetry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).testTag("remote-tv-lost"),
        shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.LinkOff, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                Text(appText(R.string.watch_tv_header_lost_name, name), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(appText(R.string.watch_tv_header_may_continue), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(appText(R.string.watch_retry)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TargetSheet(s:WatchState,model:WatchModel,onDismiss:()->Unit,onConnected:((String)->Unit)?=null) {
    val context=LocalContext.current
    var devices by remember {mutableStateOf<List<ManagedDevice>?>(null)}
    var message by remember {mutableStateOf("")}
    val remote by model.remote.collectAsState()
    val scope=rememberCoroutineScope()
    var connecting by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(s.config.scope) {
        if(s.config.historyEnabled)try {devices=withContext(Dispatchers.IO){managedDevices(ManagedApi(s.config,model.secrets).authorized("devices"))}}
        catch(e:CancellationException){throw e}catch(e:Exception){message=appText(R.string.watch_could_not_load_devices_try_again)}
    }
    ModalBottomSheet(onDismissRequest=onDismiss,sheetMaxWidth=480.dp,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(appText(R.string.watch_where_to_watch),style=MaterialTheme.typography.titleLarge,
                    modifier=Modifier.weight(1f).semantics{heading()})
                IconButton(onClick=onDismiss,modifier=Modifier.size(48.dp)) {Icon(Icons.Outlined.Close,appText(R.string.watch_close))}
            }
            if(!s.config.historyEnabled)Text(appText(R.string.watch_sign_in_to_your_mjwatch_account_to))
            if(message.isNotBlank())Text(message,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
            if(connecting!=null)LinearProgressIndicator(Modifier.fillMaxWidth())
            val targets=devices.orEmpty().filter { it.canReceiveVideo() }
                .sortedByDescending {remote.connected && remote.target?.id == it.id}
            if(devices!=null&&targets.isEmpty())Text(appText(R.string.watch_no_tvs_available_open_mjwatch_on_a))
            val duplicateNames = targets.groupingBy { it.name }.eachCount()
            targets.forEach {device->
                val connected = remote.connected && remote.target?.id == device.id
                Surface(enabled=device.available&&connecting==null,onClick={
                    connecting=device.id;message=""
                    scope.launch {try {
                        withContext(Dispatchers.IO){ManagedApi(s.config,model.secrets).authorized("remote/${device.id}/connect","POST")}
                        ensureActive();RemotePlaybackService.connect(context,device.id,device.name);if(onConnected!=null)onConnected(device.id) else onDismiss()
                    }catch(e:CancellationException){throw e}catch(e:Exception){message=appText(R.string.watch_tv_unavailable_check_the_connection);connecting=null}}
                },modifier=Modifier.fillMaxWidth().testTag("target-${device.id}"),shape=MaterialTheme.shapes.medium,
                    color=colors.surfaceContainerHigh,
                    border=if(connected) BorderStroke(1.dp,colors.primary.copy(alpha=.55f)) else null) {
                    Row(Modifier.heightIn(min=64.dp).padding(horizontal=14.dp,vertical=10.dp),
                        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        val accent = if(connected) colors.primary else colors.onSurfaceVariant
                        Icon(Icons.Outlined.Tv,null,tint=accent)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            val name = if(duplicateNames[device.name]==1) device.name else "${device.name} · ${device.shortId}"
                            Text(name,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(when {connected->appText(R.string.watch_connected_for_playback);device.available->appText(R.string.watch_available);else->appText(R.string.watch_offline)},
                                style=MaterialTheme.typography.bodySmall,color=accent)
                        }
                        if(connected) Icon(Icons.Outlined.Check,null,tint=accent)
                        else if(device.available) Icon(Icons.Outlined.ChevronRight,null,tint=accent)
                    }
                }
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                TextButton(onClick={onDismiss();model.page(if(s.config.historyEnabled)"managed-devices" else "settings")},
                    modifier=Modifier.heightIn(min=48.dp)) {
                    Icon(Icons.Outlined.Devices,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.watch_all_devices))
                }
                if(remote.target!=null) TextButton(onClick={RemotePlaybackService.disconnect(context);onDismiss()},
                    modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.textButtonColors(contentColor=colors.onSurfaceVariant)) {
                    Icon(Icons.Outlined.LinkOff,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.watch_disconnect))
                }
            }
        }
    }
}

@Composable internal fun RemoteStatus(remote: RemotePlaybackState, playingTitle: Boolean) {
    val target = remote.target ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (playingTitle) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Tv, null)
                val status = appText(when (target.video.status) {
                    "loading" -> R.string.watch_preparing_on_tv
                    "paused" -> R.string.watch_paused_on_tv
                    else -> R.string.watch_playing_on_tv
                })
                Text("$status · ${target.name}", Modifier.weight(1f).testTag("remote-status")
                    .semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        if (remote.message.isNotBlank()) Text(remote.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable internal fun RemoteReplacementDialog(model:WatchModel) {
    val remote by model.remote.collectAsState()
    remote.conflict?.let {replacement->
        AlertDialog(onDismissRequest={RemotePlaybackService.dismissConflict()},title={Text(appText(R.string.watch_replace_video))},text={Text(appText(R.string.watch_2_is_playing_on_1_play_3, replacement.name, replacement.videoTitle, replacement.media.title))},confirmButton={TextButton(onClick={RemotePlaybackService.confirm(replacement)},modifier=Modifier.heightIn(min=48.dp)){Text(appText(R.string.watch_replace))}},dismissButton={TextButton(onClick={RemotePlaybackService.dismissConflict()},modifier=Modifier.heightIn(min=48.dp)){Text(appText(R.string.watch_cancel_2))}})
    }
}
