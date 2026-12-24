@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.mjwatch.playback

import dev.mjwatch.core.appText
import dev.mjwatch.core.SegmentKind
import dev.mjwatch.core.SkipSegment
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing

import android.os.SystemClock
import android.view.KeyEvent as AndroidKey
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

@Composable internal fun TvPlayerControls(
    player:()->Player?, title:String, visible:Boolean, keepVisible:Boolean, status:PlaybackStatus?,
    onRetry:()->Unit, onVisibility:(Boolean)->Unit, onBack:()->Unit, onTracks:()->Unit, onVideo:()->Unit,
    episodes:List<PlaybackEpisode>, episodeIndex:Int, onEpisode:(Int)->Unit, externalPanel:Boolean,
    onBackHandler:((()->Unit)?)->Unit, mediaInteraction:Int=0, now:()->Long={SystemClock.uptimeMillis()},
    startup:PlaybackStatus?=null, artwork:PlaybackArtwork?=null, metrics:PlaybackLoadingMetrics?=null, progress:StartupLoadingProgress?=null,
    skipSegments:List<SkipSegment> = emptyList(), advanceAfterCredits:(Boolean)->Boolean={false},
    tvState: TvPlaybackState? = null,
    episodeLabel:String="", onEpisodes:()->Unit={}, partyLabel:String?=null, onAudio:()->Unit=onTracks,
) {
    val statusRipple=LocalRippleConfiguration.current
    val windowFocused=LocalWindowInfo.current.isWindowFocused
    val inputMode=LocalInputModeManager.current
    val remote = tvState ?: remember { TvPlaybackState() }
    val rootFocus=remember {FocusRequester()}; val backFocus=remember {FocusRequester()}
    val playFocus=remember {FocusRequester()}; val timelineFocus=remember {FocusRequester()}
    val tracksFocus=remember {FocusRequester()}; val videoFocus=remember {FocusRequester()}
    val audioFocus = remember { FocusRequester() }
    val episodesFocus=remember {FocusRequester()}; val promptFocus=remember {FocusRequester()}; val stayFocus=remember {FocusRequester()}
    val preferences=LocalContext.current.getSharedPreferences("playback-preferences",0)
    var position by remember {mutableLongStateOf(0)}; var duration by remember {mutableLongStateOf(0)}
    var playing by remember {mutableStateOf(false)}; var ready by remember {mutableStateOf(false)}
    var seekable by remember {mutableStateOf(false)}
    var bufferedPosition by remember { mutableLongStateOf(-1L) }
    var requestedFocus by remember {mutableStateOf(playFocus)}
    var modalReturn by remember {mutableStateOf(tracksFocus)}
    var lastFocused by remember {mutableStateOf(rootFocus)}
    var navigating by remember {mutableStateOf(false)}
    var navigationVersion by remember {mutableIntStateOf(0)}
    var modalNavigationVersion by remember {mutableIntStateOf(0)}
    var modalEpisodeIndex by remember {mutableIntStateOf(episodeIndex)}
    var restoreModalFocus by remember {mutableStateOf(false)}
    @Composable fun controlFocus(target:FocusRequester=remember {FocusRequester()})=Modifier.focusRequester(target).onFocusChanged {
        if(it.isFocused) {
            lastFocused=target
            if(navigating) {requestedFocus=target;navigating=false}
        }
    }
    var centerHandled by remember {mutableStateOf(false)}
    var repeats by remember {mutableIntStateOf(0)}
    var timelineFocused by remember {mutableStateOf(false)}
    val modal=externalPanel
    val splash=updateTransition(startup,label="Playback splash")
    val splashBlocking=startup!=null||splash.currentState!=null
    val blockingStatus=splashBlocking||status!=null&&!status.compact
    val chromeVisible=visible&&!blockingStatus
    val chromeAlpha = if (modal) 0f else 1f
    val blocked=splashBlocking||modal||remote.preview!=null||status!=null
    val currentBlocked by rememberUpdatedState(blocked)
    val currentIndex by rememberUpdatedState(episodeIndex)
    val currentStatus by rememberUpdatedState(status)
    val currentVisible by rememberUpdatedState(visible)
    val currentModal by rememberUpdatedState(modal)
    val currentKeepVisible by rememberUpdatedState(keepVisible)
    val currentEpisodes by rememberUpdatedState(episodes)
    val episodeSegments=remember(episodes,episodeIndex,skipSegments) {
        skipSegments.ifEmpty {episodes.getOrNull(episodeIndex)?.legacySegments().orEmpty()}
    }
    val currentSegments by rememberUpdatedState(episodeSegments)
    val markedTail by rememberUpdatedState(skipSegments.any {it.kind==SegmentKind.OUTRO||it.kind==SegmentKind.PREVIEW})
    val selectEpisode by rememberUpdatedState(onEpisode)
    val latestAdvanceAfterCredits by rememberUpdatedState(advanceAfterCredits)
    fun interact() {remote.interact(now())}
    fun openPanel(target:FocusRequester,action:()->Unit) {
        requestedFocus=target
        modalReturn=target;modalNavigationVersion=navigationVersion;modalEpisodeIndex=episodeIndex;action()
    }
    fun focusPlayback() {requestedFocus=playFocus;onVisibility(true);interact()}
    fun dismissPrompt() {remote.dismissPrompt();focusPlayback()}
    fun back() {
        interact()
        when {
            remote.preview!=null -> remote.cancelSeek()
            remote.prompt!=null && status==null -> dismissPrompt()
            else -> onBack()
        }
    }
    SideEffect {onBackHandler {back()}}
    DisposableEffect(Unit) {onDispose {onBackHandler(null)}}
    LaunchedEffect(mediaInteraction) {interact()}
    LaunchedEffect(episodeIndex) {remote.reset();interact();requestedFocus=playFocus}
    DisposableEffect(player()) {
        val p=player()
        val listener=object:Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Report the paused position with the icon even between clock ticks.
                p?.let { position = it.currentPosition.coerceAtLeast(0) }
                playing = playWhenReady
            }

            override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int) {remote.discontinuity()}
        }
        p?.addListener(listener)
        onDispose {p?.removeListener(listener)}
    }
    LaunchedEffect(Unit) {
        while(true) {
            player()?.let {p ->
                position=p.currentPosition.coerceAtLeast(0);duration=p.duration.coerceAtLeast(0)
                playing=p.playWhenReady;ready=p.playbackState==Player.STATE_READY||p.duration>0
                seekable=p.isCurrentMediaItemSeekable;bufferedPosition=p.bufferedPosition
                val index=currentIndex
                val queue=currentEpisodes
                val episode=queue.getOrNull(index)
                if(remote.update(position,duration,p.isPlaying,episode,index>=0&&index<queue.lastIndex,currentBlocked,
                        preferences.getBoolean("auto-next",true),currentSegments,preferences.autoSkip(),
                        now(),markedTail,preferences::segmentEnabled)) selectEpisode(index+1)
                if(remote.skip.offer?.remainingMs==0L&&p.isPlaying) remote.skip.seek(p) { latestAdvanceAfterCredits(true) }

            }
            if(currentVisible&&!currentKeepVisible&&currentStatus==null&&remote.shouldHide(now(),currentModal)) onVisibility(false)
            delay(250)
        }
    }
    val prompt=remote.prompt.takeIf {!blocked&&(it=="next"||remote.skip.offer!=null)}
    var offeredPrompt by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(windowFocused) {if(windowFocused)inputMode.requestInputMode(InputMode.Keyboard)}
    LaunchedEffect(visible,ready,requestedFocus,blockingStatus,modal,windowFocused,inputMode.inputMode,startup?.loading) {
        if(modal) {
            restoreModalFocus=true
            return@LaunchedEffect
        }
        if(!windowFocused)return@LaunchedEffect
        if(startup?.loading==true)rootFocus.requestFocus()
        if(!blockingStatus) {
            // Projector firmware may start in touch mode even when controlled by a D-pad.
            inputMode.requestInputMode(InputMode.Keyboard)
            if(restoreModalFocus) {
                withFrameNanos {}
                restoreModalFocus=false
                if(visible&&ready&&currentIndex==modalEpisodeIndex&&navigationVersion==modalNavigationVersion) {
                    if(prompt==null||requestedFocus!=promptFocus)requestedFocus=modalReturn
                }
            }
            val target=when {
                requestedFocus==promptFocus||requestedFocus==stayFocus -> requestedFocus.takeIf {prompt!=null}
                !visible -> rootFocus
                !ready -> backFocus
                requestedFocus==rootFocus -> playFocus
                else -> requestedFocus
            }
            target?.requestFocus()
        }
    }
    LaunchedEffect(modal) {interact()}
    LaunchedEffect(prompt,remote.prompt) {
        if(remote.prompt==null)offeredPrompt=null
        if(prompt!=null&&prompt!=offeredPrompt) {
            offeredPrompt=prompt;requestedFocus=promptFocus;promptFocus.requestFocus()
        }
        else if (prompt != null && (requestedFocus == promptFocus || requestedFocus == stayFocus)) {
            // Compact buffering removes both buttons without blocking the rest of
            // the controls. Restore the same button when it re-enters composition.
            requestedFocus.requestFocus()
        }
        else if(prompt==null&&(requestedFocus==promptFocus||requestedFocus==stayFocus)&&!modal&&status==null&&remote.preview==null) {
            requestedFocus=if(!visible)rootFocus else if(ready)playFocus else backFocus
        }
    }
    fun seek(direction:Int) {player()?.let {p -> p.seekTo((p.currentPosition+direction*10_000L).coerceIn(0,duration))}}
    CompositionLocalProvider(LocalContentColor provides Color(0xFFF4F4FA),LocalRippleConfiguration provides null) {
    MaterialTheme(colorScheme=darkColorScheme(primary=PlayerMint,onPrimary=Color(0xFF161622),surface=Color(0xFF222232),onSurface=Color(0xFFF4F4FA))) {
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {event ->
            val code=event.nativeKeyEvent.keyCode
            val down=event.type==KeyEventType.KeyDown
            if(startup?.loading==true && code in listOf(AndroidKey.KEYCODE_DPAD_CENTER,AndroidKey.KEYCODE_ENTER,AndroidKey.KEYCODE_NUMPAD_ENTER,
                    AndroidKey.KEYCODE_DPAD_UP,AndroidKey.KEYCODE_DPAD_DOWN,AndroidKey.KEYCODE_DPAD_LEFT,AndroidKey.KEYCODE_DPAD_RIGHT)) return@onPreviewKeyEvent true

            if(down) interact()
            if(code in listOf(AndroidKey.KEYCODE_DPAD_UP,AndroidKey.KEYCODE_DPAD_DOWN,AndroidKey.KEYCODE_DPAD_LEFT,AndroidKey.KEYCODE_DPAD_RIGHT)) {
                navigating=down
                if(down)navigationVersion++
            }
            if(code in listOf(AndroidKey.KEYCODE_DPAD_CENTER,AndroidKey.KEYCODE_ENTER,AndroidKey.KEYCODE_NUMPAD_ENTER)) {
                if(centerHandled) {if(!down)centerHandled=false;return@onPreviewKeyEvent true}
                if(down&&event.nativeKeyEvent.repeatCount>0)return@onPreviewKeyEvent true
                if(!splashBlocking&&!visible&&prompt==null&&down) {
                    player()?.let {if(it.playWhenReady)it.pause() else it.play()}
                    requestedFocus=playFocus;onVisibility(true);centerHandled=true;return@onPreviewKeyEvent true
                }
            }
            if(!splashBlocking&&!visible&&code in listOf(AndroidKey.KEYCODE_DPAD_UP,AndroidKey.KEYCODE_DPAD_DOWN,AndroidKey.KEYCODE_DPAD_LEFT,AndroidKey.KEYCODE_DPAD_RIGHT)) {
                if (prompt != null &&
                    (lastFocused == promptFocus || lastFocused == stayFocus) &&
                    (code == AndroidKey.KEYCODE_DPAD_LEFT || code == AndroidKey.KEYCODE_DPAD_RIGHT)
                ) return@onPreviewKeyEvent false
                if(down) when(code) {
                    AndroidKey.KEYCODE_DPAD_UP -> {requestedFocus=backFocus;onVisibility(true)}
                    AndroidKey.KEYCODE_DPAD_DOWN -> {requestedFocus=playFocus;onVisibility(true)}
                    AndroidKey.KEYCODE_DPAD_LEFT -> seek(-1)
                    AndroidKey.KEYCODE_DPAD_RIGHT -> seek(1)
                }
                true
            } else false
        }.then(controlFocus(rootFocus)).focusable()) {
            if(chromeVisible) Box(Modifier.align(Alignment.TopCenter).alpha(chromeAlpha)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(.24f).background(PlayerTopShade))
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=28.dp,vertical=16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    IconButton(modifier=Modifier.size(48.dp).testTag("player-back").then(controlFocus(backFocus)).focusProperties {up=FocusRequester.Cancel
                        down=if(ready)playFocus else FocusRequester.Cancel
                        if (ready) right=if (episodes.size>1) episodesFocus else tracksFocus}.tvPlayerFocus(),onClick=onBack) {Icon(Icons.Outlined.ArrowBack,appText(R.string.player_back))}
                    PlayerHeader(title,episodeLabel,Modifier.weight(1f),partyLabel)
                }
            }
            if (!visible && !splashBlocking && !blockingStatus && partyLabel != null) {
                PartyPresence(partyLabel, Modifier.align(Alignment.TopStart).statusBarsPadding()
                    .padding(horizontal=28.dp, vertical=16.dp))
            }
            if (chromeVisible && ready) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.38f).alpha(chromeAlpha)
                    .background(PlayerBottomShade))
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()) {
                if (prompt != null) {
                    val next = prompt == "next"
                    val offer = remote.skip.offer
                    val actionLabel = if (next) appText(R.string.player_next_episode) else offer?.segment?.kind?.action
                    if (actionLabel != null) {
                        val remaining = if (next) {
                            (NextEpisodeDelayMs - remote.nextElapsed).takeIf { preferences.getBoolean("auto-next",true) }
                        } else offer?.remainingMs
                        PlaybackPrompt(
                            actionLabel, remaining,
                            Modifier.align(Alignment.End)
                                .padding(start=28.dp, end=28.dp, bottom=if (chromeVisible && ready) 35.dp else 28.dp),
                            skipModifier=Modifier.testTag("player-prompt").then(controlFocus(promptFocus))
                                .focusProperties { right=stayFocus; left=FocusRequester.Cancel },
                            cancelModifier=Modifier.testTag("player-skip-cancel").then(controlFocus(stayFocus))
                                .focusProperties { left=promptFocus; right=FocusRequester.Cancel },
                            tv=true,
                            cancelLabel=if (next) appText(R.string.player_stay) else appText(R.string.player_cancel_skip),
                            onSkip={
                                interact()
                                if (next) onEpisode(episodeIndex+1)
                                else {
                                    player()?.let { remote.skip.seek(it) { advanceAfterCredits(false) } }
                                    focusPlayback()
                                }
                            },
                            onCancel={dismissPrompt()},
                        )
                    }
                }
                if (chromeVisible && ready) {
                    Column(Modifier.fillMaxWidth().alpha(chromeAlpha).padding(top=0.dp, bottom=32.dp)) {
                        val shown=remote.preview ?: position
                        Row(Modifier.fillMaxWidth().padding(horizontal=44.dp).testTag("player-time-row"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                            PlayerTimeLabel(shown, duration, Modifier.testTag("player-position"))
                            Slider(value=shown.toFloat().coerceIn(0f,duration.coerceAtLeast(1).toFloat()),onValueChange={remote.previewSeek(it.toLong(),duration,0,0,0);interact()},onValueChangeFinished={remote.confirmSeek()?.let {player()?.seekTo(it)};interact()},valueRange=0f..duration.coerceAtLeast(1).toFloat(),enabled=seekable&&duration>0,
                                modifier=Modifier.weight(1f).height(48.dp).testTag("player-timeline").describeSkipSegments(episodeSegments,duration).then(controlFocus(timelineFocus)).onFocusChanged {timelineFocused=it.isFocused;if(!it.hasFocus)remote.cancelSeek()}.onPreviewKeyEvent {event ->
                                    val down=event.type==KeyEventType.KeyDown
                                    when(event.nativeKeyEvent.keyCode) {
                                        AndroidKey.KEYCODE_DPAD_LEFT,AndroidKey.KEYCODE_DPAD_RIGHT -> {
                                            if(down) {repeats=event.nativeKeyEvent.repeatCount;remote.previewSeek(position,duration,if(event.nativeKeyEvent.keyCode==AndroidKey.KEYCODE_DPAD_LEFT)-1 else 1,repeats,10_000);interact()} else repeats=0
                                            true
                                        }
                                        AndroidKey.KEYCODE_DPAD_CENTER,AndroidKey.KEYCODE_ENTER,AndroidKey.KEYCODE_NUMPAD_ENTER -> {if(down&&event.nativeKeyEvent.repeatCount==0)remote.confirmSeek()?.let {player()?.seekTo(it)};true}
                                        AndroidKey.KEYCODE_DPAD_UP -> {if(down) {remote.cancelSeek();onVisibility(false)};true}
                                        AndroidKey.KEYCODE_DPAD_DOWN -> {if(down) {remote.cancelSeek();playFocus.requestFocus()};true}
                                        else -> false
                                    }
                                },thumb={},track={
                                    PlayerTimelineTrack(shown,duration,episodeSegments,bufferedPosition,focused=timelineFocused&&!modal)
                                })
                            PlayerTimeLabel(duration, shown, Modifier.testTag("player-duration"), Color(0xFFF4F4FA))
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(start = 28.dp, end = 40.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                @Composable fun buttonModifier(target:FocusRequester=remember {FocusRequester()})=Modifier.size(48.dp).then(controlFocus(target))
                                    .focusProperties {up=if(seekable)timelineFocus else backFocus;down=FocusRequester.Cancel}
                                    .onPreviewKeyEvent {event ->
                                        if(event.nativeKeyEvent.keyCode!=AndroidKey.KEYCODE_DPAD_UP) false else {
                                            if(event.type==KeyEventType.KeyDown) {
                                                val above=if(seekable&&duration>0)timelineFocus else backFocus
                                                above.requestFocus()
                                            }
                                            true
                                        }
                                    }.tvPlayerFocus()
                                if(episodes.size>1) IconButton(enabled=episodeIndex>0,modifier=Modifier.testTag("player-previous-episode").focusProperties {left=FocusRequester.Cancel}.then(buttonModifier()),onClick={interact();onEpisode(episodeIndex-1)}) {Icon(Icons.Rounded.SkipPrevious,appText(R.string.player_previous_episode))}
                                IconButton(modifier=Modifier.focusProperties {if(episodeIndex<=0)left=FocusRequester.Cancel}.then(buttonModifier()),enabled=seekable,onClick={interact();seek(-1)}) {Icon(Icons.Rounded.Replay10,appText(R.string.player_seek_back_ten))}
                                IconButton(onClick={interact();player()?.let {if(it.playWhenReady)it.pause() else it.play()}},modifier=Modifier.size(width=52.dp,height=48.dp).testTag("player-play").then(buttonModifier(playFocus))) {Icon(if(playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,if(playing) appText(R.string.player_pause) else appText(R.string.player_play),Modifier.size(24.dp))}
                                IconButton(modifier=buttonModifier(),enabled=seekable,onClick={interact();seek(1)}) {Icon(Icons.Rounded.Forward10,appText(R.string.player_seek_forward_ten))}
                                if(episodes.size>1) IconButton(enabled=episodeIndex>=0&&episodeIndex<episodes.lastIndex,modifier=Modifier.testTag("player-next-episode").then(buttonModifier()),onClick={interact();onEpisode(episodeIndex+1)}) {Icon(Icons.Rounded.SkipNext,appText(R.string.player_next_episode))}
                            }
                            val hasEpisodes = episodes.size > 1
                            val menu = remember(hasEpisodes) {
                                listOfNotNull(episodesFocus.takeIf { hasEpisodes }, tracksFocus, audioFocus, videoFocus)
                            }
                            val selected = menu.indexOf(lastFocused)
                            val outline = if (selected >= 0) {
                                animateFloatAsState(
                                    selected.toFloat(),
                                    tween(140, easing = CubicBezierEasing(.333f, .667f, .667f, 1f)),
                                    label = "Player menu focus",
                                )
                            } else null
                            Row(Modifier.drawBehind {
                                if (outline != null) {
                                    val offset = (52.dp.roundToPx() + 4.dp.roundToPx()) * outline.value
                                    val stroke = 2.dp.toPx()
                                    val radius = CornerRadius(14.dp.toPx())
                                    val side = size.height
                                    drawRoundRect(Color(0x17FFFFFF), Offset(offset, 0f), Size(side, side), radius)
                                    drawRoundRect(Color(0xFFF4F4FA), Offset(offset + stroke/2, stroke/2),
                                        Size(side - stroke, side - stroke), radius, style = Stroke(stroke))
                                }
                            }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                @Composable fun menuAction(target: FocusRequester, tag: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, label: Int, action: () -> Unit) {
                                    val index = menu.indexOf(target)
                                    PlayerMenuButton(icon, appText(label),
                                        Modifier.size(52.dp).testTag(tag).then(controlFocus(target)).focusProperties {
                                            up = if (seekable && duration > 0) timelineFocus else backFocus
                                            down = playFocus
                                            menu.getOrNull(index - 1)?.let { left = it }
                                            right = menu.getOrNull(index + 1) ?: FocusRequester.Cancel
                                        }) { interact(); openPanel(target, action) }
                                }
                                if (hasEpisodes) menuAction(episodesFocus, "player-episodes", Icons.Outlined.List, R.string.player_choose_episode, onEpisodes)
                                menuAction(tracksFocus, "player-tracks", null, R.string.player_subtitles, onTracks)
                                menuAction(audioFocus, "player-audio", Icons.Outlined.VolumeUp, R.string.player_audio_short, onAudio)
                                menuAction(videoFocus, "player-video", Icons.Outlined.Settings, R.string.player_video_settings, onVideo)
                            }
                        }
                    }
                }
            }
            PlaybackSplash(splash,title,artwork,tv=true,metrics=metrics,progress=progress,onRetry=onRetry,onCancel=onBack,onAudioRecovery=onAudio)
            if(status!=null&&!splashBlocking) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=if(visible&&ready&&!blockingStatus) 110.dp else 20.dp)) {
                CompositionLocalProvider(LocalRippleConfiguration provides statusRipple) {
                    PlaybackStatusOverlay(status,onRetry,onBack,focusAction=true,metrics=metrics,onAudioRecovery=onAudio)
                }
            }

        }
    }
}
}


/** Let the button draw its state border on the same shape as its surface. */
@Composable internal fun tvPromptBorder(interaction:MutableInteractionSource):BorderStroke {
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val color = when {
        focused -> Color(0xFFF6F6FC)
        hovered -> Color(0x99F4F4FA)
        else -> Color.Transparent
    }
    return BorderStroke(2.dp, color)
}

/** Transport focus extends slightly beyond the target, leaving the icons anchored. */
@Composable private fun Modifier.tvPlayerFocus():Modifier {
    var focused by remember {mutableStateOf(false)}
    return this.onFocusChanged {focused=it.isFocused}.drawBehind {
        if (focused) {
            val side = 56.dp.toPx()
            val origin = Offset((size.width - side) / 2, (size.height - side) / 2)
            val bounds = Size(side, side)
            val radius = CornerRadius(14.dp.toPx())
            drawRoundRect(Color(0xFF2A303A).copy(alpha = .4f),origin,bounds,radius)
            drawRoundRect(Color(0xFFF4F4FA),origin,bounds,radius,style=Stroke(1.5.dp.toPx()))
        }
    }
}
