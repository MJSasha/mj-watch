@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.mjwatch.playback

import dev.mjwatch.core.appText
import dev.mjwatch.core.SkipSegment
import androidx.compose.animation.core.updateTransition

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlin.math.abs

private const val TapSeekWindowMs = 700L
private const val TapSeekStepSeconds = 10L

private data class TapSeekFeedback(val forward: Boolean, val distanceMs: Long, val uptimeMillis: Long) {
    val seconds get() = distanceMs / 1000
}

internal val PlayerMint=Color(0xFF31F5C8)
@Composable internal fun PlayerControls(player:()->Player?,title:String,visible:Boolean,mobile:Boolean,keepVisible:Boolean,status:PlaybackStatus?,onRetry:()->Unit,onVisibility:(Boolean)->Unit,onBack:()->Unit,onTracks:()->Unit,onPip:()->Unit,episodeCount:Int=0,episodeIndex:Int=-1,episodeLabel:String="",onEpisode:(Int)->Unit={},episodes:List<PlaybackEpisode> = emptyList(),externalPanel:Boolean=false,onTvBackHandler:((()->Unit)?)->Unit={},onVideo:()->Unit={},mediaInteraction:Int=0,beforeFirstFrame:Boolean=false,artwork:PlaybackArtwork?=null,metrics:PlaybackLoadingMetrics?=null,progress:StartupLoadingProgress?=null,skipSegments:List<SkipSegment> = emptyList(),advanceAfterCredits:(Boolean)->Boolean={false},onEpisodes:()->Unit={},partyLabel:String?=null,onAudio:()->Unit=onTracks) {
    val startup=status.takeIf {beforeFirstFrame}
    if(!mobile) {
        TvPlayerControls(player,title,visible,keepVisible,status,onRetry,onVisibility,onBack,onTracks,onVideo,episodes,episodeIndex,onEpisode,externalPanel,onTvBackHandler,mediaInteraction,startup=startup,artwork=artwork,metrics=metrics,progress=progress,skipSegments=skipSegments,advanceAfterCredits=advanceAfterCredits,episodeLabel=episodeLabel,onEpisodes=onEpisodes,partyLabel=partyLabel,onAudio=onAudio)
        return
    }
    val splash=updateTransition(startup,label="Playback splash")
    val splashBlocking=startup!=null||splash.currentState!=null
    var position by remember {mutableLongStateOf(0)};var duration by remember {mutableLongStateOf(0)};var playing by remember {mutableStateOf(false)};var ready by remember {mutableStateOf(false)}
    var bufferedPosition by remember { mutableLongStateOf(-1L) }
    var interaction by remember {mutableIntStateOf(0)};var scrubbing by remember {mutableStateOf(false)}
    val seekOpacity = remember { Animatable(1f) }
    var seekFeedback by remember(episodeIndex, externalPanel, splashBlocking) {
        mutableStateOf<TapSeekFeedback?>(null)
    }
    LaunchedEffect(seekFeedback) {
        if (seekFeedback == null) return@LaunchedEffect
        seekOpacity.snapTo(1f)
        delay(TapSeekWindowMs)
        seekOpacity.animateTo(0f, tween(125, easing = CubicBezierEasing(.23f, 1f, .32f, 1f)))
        seekFeedback = null
    }
    LaunchedEffect(Unit) {while(true) {player()?.let {p->if(!scrubbing) position=p.currentPosition;duration=p.duration.coerceAtLeast(0);bufferedPosition=p.bufferedPosition;playing=p.playWhenReady;ready=p.playbackState==Player.STATE_READY||p.duration>0};delay(250)}}
    val preferences=LocalContext.current.getSharedPreferences("playback-preferences",0)
    val skip=remember(episodeIndex) {SegmentSkipState()}
    val segments=remember(episodeIndex,episodes,skipSegments) {
        skipSegments.ifEmpty {episodes.getOrNull(episodeIndex)?.legacySegments().orEmpty()}
    }
    val skipBlocked=splashBlocking||externalPanel||status!=null||scrubbing
    val latestBlocked by rememberUpdatedState(skipBlocked)
    val latestAdvanceAfterCredits by rememberUpdatedState(advanceAfterCredits)
    var footerHeight by remember { mutableIntStateOf(0) }
    DisposableEffect(player(),skip) {
        val p=player()
        val listener=object:Player.Listener {
            override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int) {
                skip.discontinuity()
            }
        }
        p?.addListener(listener)
        onDispose {p?.removeListener(listener)}
    }
    LaunchedEffect(skip,segments) {
        if(segments.isEmpty()) {
            skip.reset()
            return@LaunchedEffect
        }
        while(true) {
            player()?.let {p->
                skip.update(segments,p.currentPosition,p.duration,p.isPlaying,latestBlocked,
                    preferences.autoSkip(),android.os.SystemClock.uptimeMillis(),preferences::segmentEnabled)
                if(skip.offer?.remainingMs==0L&&p.isPlaying)skip.seek(p) { latestAdvanceAfterCredits(true) }
            }
            delay(200)
        }
    }
    LaunchedEffect(visible,playing,interaction,keepVisible,externalPanel,status) {if(visible&&playing&&status==null&&!keepVisible&&!externalPanel) {delay(4000);onVisibility(false)}}
    fun touch(block:()->Unit) {interaction++;block()}
    fun canExtendSeek(forward: Boolean, uptimeMillis: Long): Boolean =
        seekFeedback?.let { it.forward == forward && uptimeMillis - it.uptimeMillis in 0..TapSeekWindowMs } == true

    val toggleControls by rememberUpdatedState {
        seekFeedback = null
        touch { onVisibility(keepVisible || !visible) }
    }
    val tapSeek by rememberUpdatedState { forward: Boolean, uptimeMillis: Long ->
        val current = player()
        if (current != null && current.isCurrentMediaItemSeekable && current.duration > 0 && !externalPanel) touch {
            val delta = TapSeekStepSeconds * if (forward) 1000L else -1000L
            val durationMs = current.duration
            val start = current.currentPosition.coerceIn(0L, durationMs)
            val target = (start + delta).coerceIn(0L, durationMs)
            if (target != start) {
                current.seekTo(target)
                if (!scrubbing) position = target
            }
            val previous = seekFeedback?.distanceMs?.takeIf { canExtendSeek(forward, uptimeMillis) } ?: 0L
            seekFeedback = TapSeekFeedback(forward, previous + abs(target - start), uptimeMillis)
        }
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=PlayerMint,onPrimary=Color(0xFF161622),surface=Color(0xFF222232),onSurface=Color(0xFFF4F4FA))) {
        CompositionLocalProvider(LocalContentColor provides Color(0xFFF4F4FA)) {Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().testTag("player-gestures").then(if(!visible&&!splashBlocking)Modifier.semantics {onClick(label=appText(R.string.player_show_controls)){onVisibility(true);true}} else Modifier).pointerInput(episodeIndex, externalPanel, splashBlocking) {
                if (!splashBlocking) detectPlayerTaps(::canExtendSeek, { forward, time -> tapSeek(forward, time) }) {
                    toggleControls()
                }
            })
            if(!splashBlocking) PlayerChrome(visible,Modifier.align(Alignment.TopCenter).alpha(if (externalPanel) 0f else 1f)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(.24f).background(Brush.verticalGradient(0f to Color(0xAA000000),.45f to Color(0x44000000),1f to Color.Transparent)))
                Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).statusBarsPadding().padding(horizontal=20.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    IconButton(modifier=Modifier.size(48.dp).playerFocus(),onClick=onBack) {Icon(Icons.Outlined.ArrowBack,appText(R.string.player_back))}
                    PlayerHeader(title,episodeLabel,Modifier.weight(1f),partyLabel)
                }
            }
            if (!visible && !splashBlocking && partyLabel != null) {
                PartyPresence(partyLabel, Modifier.align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal=20.dp, vertical=12.dp))
            }
            if(!splashBlocking) PlayerChrome(visible && ready,Modifier.align(Alignment.BottomCenter).alpha(if (externalPanel) 0f else 1f)) {
                Box(contentAlignment=Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.38f).background(Brush.verticalGradient(0f to Color.Transparent,.55f to Color(0x44000000),1f to Color(0xAA000000))))
                    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).navigationBarsPadding()
                        .onSizeChanged { footerHeight = it.height }.padding(horizontal=28.dp,vertical=20.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth().testTag("player-time-row"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            PlayerTimeLabel(position, duration, Modifier.testTag("player-position"))
                            Slider(
                                value=position.toFloat().coerceIn(0f,duration.coerceAtLeast(1).toFloat()),
                                onValueChange={scrubbing=true;position=it.toLong();interaction++},
                                onValueChangeFinished={player()?.seekTo(position);scrubbing=false;interaction++},
                                valueRange=0f..duration.coerceAtLeast(1).toFloat(),
                                enabled=duration>0&&player()?.isCurrentMediaItemSeekable==true,
                                modifier=Modifier.weight(1f).height(48.dp).testTag("player-timeline")
                                    .describeSkipSegments(segments,duration),
                                thumb={},
                                track={PlayerTimelineTrack(position,duration,segments,bufferedPosition)},
                            )
                            PlayerTimeLabel(duration, position, Modifier.testTag("player-duration"), Color(0xFFB6BACD))
                        }
                        FlowRow(Modifier.fillMaxWidth().testTag("player-controls-actions"),horizontalArrangement=Arrangement.SpaceBetween,verticalArrangement=Arrangement.spacedBy(8.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                            if(episodeCount>1) IconButton(enabled=episodeIndex>0,modifier=Modifier.size(48.dp).testTag("player-previous-episode").playerFocus(),onClick={touch {onEpisode(episodeIndex-1)}}) {Icon(Icons.Rounded.SkipPrevious,appText(R.string.player_previous_episode))}
                            IconButton(modifier=Modifier.size(48.dp).playerFocus(),onClick={touch {player()?.seekBack()}}) {Icon(Icons.Rounded.Replay10,appText(R.string.player_seek_back_ten))}
                            IconButton(onClick={touch {player()?.let {if(it.playWhenReady) it.pause() else it.play()}}},modifier=Modifier.size(56.dp).testTag("player-play").playerFocus()) {Icon(if(playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing) appText(R.string.player_pause) else appText(R.string.player_play),Modifier.size(24.dp))}
                            IconButton(modifier=Modifier.size(48.dp).playerFocus(),onClick={touch {player()?.seekForward()}}) {Icon(Icons.Rounded.Forward10,appText(R.string.player_seek_forward_ten))}
                            if(episodeCount>1) IconButton(enabled=episodeIndex>=0&&episodeIndex<episodeCount-1,modifier=Modifier.size(48.dp).testTag("player-next-episode").playerFocus(),onClick={touch {onEpisode(episodeIndex+1)}}) {Icon(Icons.Rounded.SkipNext,appText(R.string.player_next_episode))}
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (episodeCount > 1) PlayerMenuButton(
                                    Icons.Outlined.List, appText(R.string.player_episodes_short),
                                    Modifier.testTag("player-episodes").playerFocus(),
                                    stacked = true, description = appText(R.string.player_choose_episode),
                                ) { touch(onEpisodes) }
                                PlayerMenuButton(
                                    Icons.Outlined.Subtitles, appText(R.string.player_subtitles),
                                    Modifier.testTag("player-tracks").playerFocus(), stacked = true,
                                ) { touch(onTracks) }
                                PlayerMenuButton(
                                    Icons.Outlined.VolumeUp, appText(R.string.player_audio_short),
                                    Modifier.testTag("player-audio").playerFocus(), stacked = true,
                                ) { touch(onAudio) }
                                PlayerMenuButton(
                                    Icons.Outlined.Settings, appText(R.string.player_video_short),
                                    Modifier.testTag("player-video").playerFocus(),
                                    stacked = true, description = appText(R.string.player_video_settings),
                                ) { touch(onVideo) }
                                PlayerMenuButton(
                                    Icons.Outlined.PictureInPictureAlt, "",
                                    Modifier.size(48.dp).playerFocus(),
                                    description = appText(R.string.player_picture_in_picture),
                                ) { touch(onPip) }
                            }
                        }
                    }
                }
            }
            seekFeedback?.takeIf { it.seconds > 0 }?.let { feedback ->
                TapSeekIndicator(
                    feedback,
                    modifier = Modifier.align(if (feedback.forward) Alignment.CenterEnd else Alignment.CenterStart)
                        .fillMaxWidth(.4f).fillMaxHeight()
                        .graphicsLayer { alpha = seekOpacity.value }
                        .testTag(if (feedback.forward) "seek-forward-feedback" else "seek-back-feedback"),
                )
            }
            skip.offer?.takeUnless {skipBlocked}?.let {offer->
                val bottom = if (visible && ready) with(LocalDensity.current) { footerHeight.toDp() } else 16.dp
                PlaybackPrompt(
                    offer.segment.kind.action, offer.remainingMs,
                    Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .navigationBarsPadding().padding(start=20.dp, end=20.dp, bottom=bottom),
                    skipModifier=Modifier.testTag("player-skip"),
                    onSkip={touch {player()?.let { skip.seek(it) { advanceAfterCredits(false) } }}},
                    onCancel={touch(skip::dismiss)},
                )
            }
            PlaybackSplash(splash,title,artwork,tv=false,metrics=metrics,progress=progress,onRetry=onRetry,onCancel=onBack,onAudioRecovery=onAudio)
            if(status!=null&&!splashBlocking)Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=if(visible&&ready) 120.dp else 20.dp)){PlaybackStatusOverlay(status,onRetry,onBack,metrics=metrics,onAudioRecovery=onAudio)}

        }
    }
}
}

@Composable
private fun TapSeekIndicator(feedback: TapSeekFeedback, modifier: Modifier) {
    val directionLabel = appText(
        if (feedback.forward) R.string.player_seek_feedback_forward else R.string.player_seek_feedback_back,
        feedback.seconds,
    )
    Box(
        modifier.semantics { contentDescription = directionLabel }.drawWithCache {
            val shade = Brush.radialGradient(
                listOf(Color.Black.copy(alpha = .78f), Color.Black.copy(alpha = .34f), Color.Transparent),
                center = Offset(size.width / 2, size.height / 2),
                radius = minOf(size.width, size.height) * .52f,
            )
            onDrawBehind { drawRect(shade) }
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(
                if (feedback.forward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = PlayerMint,
            )
            Text(appText(R.string.player_seconds, feedback.seconds), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun PlayerMenuButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    description: String = label,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(11.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier.background(Color(0xB3161622), shape)
            .then(modifier)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = description },
        shape = shape,
        color = Color.Transparent,
        contentColor = Color(0xFFF4F4FA),
    ) {
        Box(
            Modifier.padding(horizontal = if (label.isEmpty()) 0.dp else if (stacked) 8.dp else 12.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            val text: @Composable () -> Unit = {
                Text(
                    label, Modifier.clearAndSetSemantics {},
                    fontSize = if (stacked) 12.sp else 15.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
            }
            if (stacked) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(icon, contentDescription = null, Modifier.size(20.dp))
                    text()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, contentDescription = null, Modifier.size(20.dp))
                    if (label.isNotEmpty()) text()
                }
            }
        }
    }
}

@Composable
internal fun PlayerHeader(title: String, episodeLabel: String, modifier: Modifier = Modifier, partyLabel: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (episodeLabel.isNotBlank()) {
            Text(episodeLabel, color = Color(0xFFC7C6D3), fontSize = 14.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (partyLabel != null) PartyPresence(partyLabel)
    }
}

@Composable
internal fun PartyPresence(label: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal=8.dp, vertical=4.dp),
            verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.Group, null, Modifier.size(16.dp), tint=MaterialTheme.colorScheme.primary)
            Text(label, style=MaterialTheme.typography.labelMedium, maxLines=2, overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PlayerChrome(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    // Remove outgoing controls from focus and accessibility while they fade.
    val exiting = if (visible) Modifier else Modifier
        .focusProperties { canFocus = false }
        .clearAndSetSemantics { hideFromAccessibility() }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.then(exiting),
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(160)),
    ) { content() }
}

internal fun playerTime(ms: Long, timelineMs: Long = 0L): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (maxOf(ms, timelineMs) >= 3_600_000L) {
        "%d:%02d:%02d".format(seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

@Composable internal fun Modifier.playerFocus():Modifier {
    var focused by remember {mutableStateOf(false)}
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    return this.onFocusChanged {focused=it.isFocused}.drawBehind {
        if(focused && windowFocused) {
            val inset=2.dp.toPx()
            val origin=androidx.compose.ui.geometry.Offset(inset,inset)
            val bounds=androidx.compose.ui.geometry.Size(size.width-2*inset,size.height-2*inset)
            val radius=androidx.compose.ui.geometry.CornerRadius(11.dp.toPx())
            drawRoundRect(Color(0x662A303A),origin,bounds,radius)
            drawRoundRect(Color(0xFFF4F4FA),origin,bounds,radius,style=Stroke(1.5.dp.toPx()))
        }
    }
}
