@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mjwatch.core.*
import dev.mjwatch.playback.*
import kotlinx.coroutines.*

@Composable
internal fun RemoteTvSuggestion(
    config: Config,
    secrets: SecretStore,
    active: Boolean,
    onConnect: (ManagedDevice) -> Unit,
    onChoose: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!active) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var devices by remember(config.profileKey) { mutableStateOf(emptyList<ManagedDevice>()) }
    LaunchedEffect(config, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val api by lazy { ManagedApi(config, secrets) }
            try {
                var checks = 0
                while (true) {
                    devices = try {
                        withContext(Dispatchers.IO) { managedDevices(api.authorized("devices")) }
                            .filter { it.type == "tv" && it.remoteVideo && it.available && !it.revoked }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    delay(if (++checks < 8) 4_000L else 12_000L)
                }
            } finally {
                devices = emptyList()
            }
        }
    }
    if (devices.isEmpty()) return
    val device = devices.singleOrNull()
    val action = if (device == null) appText(R.string.watch_choose_screen_2) else appText(R.string.watch_connect)
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
            .testTag("remote-tv-suggestion"),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Row(
            Modifier.padding(end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = action) {
                    if (device == null) onChoose() else onConnect(device)
                }.padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Tv, null, tint = colors.primary)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(device?.name ?: appText(R.string.watch_available_screens), style = MaterialTheme.typography.titleMedium)
                    Text(action, color = colors.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.onSurfaceVariant),
            ) {
                Icon(Icons.Outlined.Close, appText(R.string.watch_dismiss_connection_suggestion))
            }
        }
    }
}

@Composable
internal fun RemoteTvControls(
    remote: RemotePlaybackState,
    minimized: Boolean,
    onMinimize: (Boolean) -> Unit,
    onChoose: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val target = remote.target ?: return
    val video = target.video
    val enabled = !remote.busy && video.status != "loading"
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        val expandedWidth = maxWidth
        val compactWidth = minOf(172.dp, expandedWidth)
        val motion = updateTransition(minimized, label = "TV remote")
        val corner by motion.animateDp(
            transitionSpec = { tween(360, easing = FastOutSlowInEasing) },
            label = "TV remote corner",
        ) { if (it) 28.dp else 16.dp }
        Surface(
            modifier = Modifier.testTag("remote-tv-panel"),
            shape = RoundedCornerShape(corner),
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = .28f)),
        ) {
            motion.AnimatedContent(
                transitionSpec = {
                    (fadeIn(tween(150, delayMillis = if (targetState) 100 else 145)) togetherWith
                        fadeOut(tween(100)))
                        .using(SizeTransform(clip = false) { _, _ -> tween(360, easing = FastOutSlowInEasing) })
                },
                contentAlignment = Alignment.BottomEnd,
            ) { collapsed ->
                // Measure each layout at its final width. Only the surface bounds clip and morph.
                val layout = Modifier.width(if (collapsed) compactWidth else expandedWidth)
                    .semantics { if (collapsed != minimized) hideFromAccessibility() }
                if (collapsed) {
                    Row(
                        layout.heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClickLabel = appText(R.string.watch_expand_mini_remote)) { onMinimize(false) }
                            .testTag("remote-tv-collapsed")
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Tv, null, tint = colors.primary)
                        Text(target.name, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Icon(Icons.Outlined.ExpandLess, null, tint = colors.onSurfaceVariant)
                    }
                } else {
                    Column(layout.testTag("remote-tv-controls").padding(start = 12.dp, end = 6.dp, bottom = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).heightIn(min = 48.dp)
                                    .clickable(role = Role.Button, onClickLabel = appText(R.string.watch_where_to_watch), onClick = onChoose),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Tv, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                                Text(target.name, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val headerButtons = IconButtonDefaults.iconButtonColors(contentColor = colors.onSurfaceVariant)
                            IconButton(onClick = { onMinimize(true) }, colors = headerButtons) {
                                Icon(Icons.Outlined.ExpandMore, appText(R.string.watch_collapse_mini_remote))
                            }
                            IconButton(onClick = onDisconnect, colors = headerButtons) {
                                Icon(Icons.Outlined.LinkOff, appText(R.string.watch_disconnect_from_tv))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(video.title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (video.previousEpisode) {
                                IconButton(enabled = enabled, onClick = {
                                    RemotePlaybackService.mediaController()?.transportControls?.skipToPrevious()
                                }) { Icon(Icons.Outlined.SkipPrevious, appText(R.string.watch_previous_episode)) }
                            }
                            IconButton(
                                enabled = enabled,
                                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.primary),
                                onClick = {
                                    RemotePlaybackService.mediaController()?.transportControls?.let {
                                        if (video.status == "playing") it.pause() else it.play()
                                    }
                                },
                            ) {
                                Icon(
                                    if (video.status == "playing") Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    if (video.status == "playing") appText(R.string.watch_pause) else appText(R.string.watch_play),
                                )
                            }
                            if (video.nextEpisode) {
                                IconButton(enabled = enabled, onClick = {
                                    RemotePlaybackService.mediaController()?.transportControls?.skipToNext()
                                }) { Icon(Icons.Outlined.SkipNext, appText(R.string.watch_next_episode)) }
                            }
                        }
                        if (video.duration > 0) {
                            LinearProgressIndicator(
                                progress = { (video.position.toFloat() / video.duration).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, end = 6.dp, bottom = 4.dp),
                                color = colors.primary,
                                trackColor = colors.onSurface.copy(alpha = .16f),
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun RemoteCastButton(s:WatchState,model:WatchModel,hasArt:Boolean=false) {
    val remote by model.remote.collectAsState()
    var show by remember {mutableStateOf(false)}
    var restoreFocus by remember {mutableStateOf(false)}
    var button by remember {mutableStateOf<android.widget.ImageButton?>(null)}
    val host=LocalView.current
    val tint=if(remote.connected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val background=if(hasArt)MaterialTheme.colorScheme.background.copy(alpha=.7f) else MaterialTheme.colorScheme.surface
    val description=appText(R.string.watch_where_to_watch)+(remote.target?.let {" · ${it.name} · "+if(remote.connected)appText(R.string.watch_connected) else appText(R.string.watch_offline)} ?: "")
    LaunchedEffect(show,restoreFocus){if(!show&&restoreFocus){
        withTimeoutOrNull(1500){while(!host.hasWindowFocus())delay(16)}
        delay(100)
        button?.apply {
            requestFocusFromTouch()
            if(context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled)
                performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null)
        }
        restoreFocus=false
    }}
    // A native focus target supports restoring TalkBack focus as well as keyboard
    // focus. Compose's FocusRequester only restores the latter for virtual nodes.
    androidx.compose.ui.viewinterop.AndroidView(modifier=Modifier.size(48.dp).testTag("detail-cast"),factory={context->
        android.widget.ImageButton(context).apply {
            isFocusable=true
            val padding=(12*resources.displayMetrics.density).toInt();setPadding(padding,padding,padding,padding)
            button=this
        }
    },update={view->
        view.contentDescription=description
        view.setImageResource(if(remote.connected)R.drawable.ic_cast_connected else R.drawable.ic_cast)
        view.imageTintList=android.content.res.ColorStateList.valueOf(tint.toArgb())
        view.background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(tint.copy(alpha=.16f).toArgb()),android.graphics.drawable.GradientDrawable().apply {shape=android.graphics.drawable.GradientDrawable.OVAL;setColor(background.toArgb())},null)
        view.setOnClickListener {show=true}
    })
    if(show)TargetSheet(s,model,onDismiss={show=false;restoreFocus=true})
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
            val targets=devices.orEmpty().filter {it.type=="tv"&&it.remoteVideo&&!it.revoked}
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

@Composable internal fun RemoteStatus(remote:RemotePlaybackState,playingTitle:Boolean,showConnected:Boolean) {
    val context=LocalContext.current
    val target=remote.target
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        when {
            !remote.connected&&remote.busy->{Text(appText(R.string.watch_connecting_to_tv),modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
            !remote.connected&&target!=null->{
                Text(appText(R.string.watch_tv_connection_lost_1, target.name),modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                Text(appText(R.string.watch_the_video_may_still_be_playing_on),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={RemotePlaybackService.connect(context,target.id)},modifier=Modifier.heightIn(min=48.dp)){Text(appText(R.string.watch_retry))}
            }
            remote.connected&&target!=null&&playingTitle->{
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Tv,null)
                Text((if(target.video.status=="loading")appText(R.string.watch_preparing_on_tv) else if(target.video.status=="paused")appText(R.string.watch_paused_on_tv) else appText(R.string.watch_playing_on_tv))+" · ${target.name}",modifier=Modifier.weight(1f).testTag("remote-status").semantics{liveRegion=LiveRegionMode.Polite})
                }
            }
            remote.connected&&target!=null&&showConnected->
                Text(appText(R.string.watch_tv_connected_1, target.name),style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("connected-tv"))
        }
        if(remote.message.isNotBlank()&&remote.connected)Text(remote.message,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
    }
}

@Composable internal fun RemoteReplacementDialog(model:WatchModel) {
    val remote by model.remote.collectAsState()
    remote.conflict?.let {replacement->
        AlertDialog(onDismissRequest={RemotePlaybackService.dismissConflict()},title={Text(appText(R.string.watch_replace_video))},text={Text(appText(R.string.watch_2_is_playing_on_1_play_3, replacement.name, replacement.videoTitle, replacement.media.title))},confirmButton={TextButton(onClick={RemotePlaybackService.confirm(replacement)},modifier=Modifier.heightIn(min=48.dp)){Text(appText(R.string.watch_replace))}},dismissButton={TextButton(onClick={RemotePlaybackService.dismissConflict()},modifier=Modifier.heightIn(min=48.dp)){Text(appText(R.string.watch_cancel_2))}})
    }
}
