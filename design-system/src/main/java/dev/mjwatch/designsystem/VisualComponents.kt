@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.mjwatch.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import dev.mjwatch.core.appText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.ImageLoader
import coil.request.ImageRequest
import dev.mjwatch.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Only the active screen handles input and runs effects during navigation.
@Composable internal fun Modifier.softEntrance(contentKey: Any, offset: Dp = 8.dp): Modifier {
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return this
    val progress = remember(contentKey) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(220, easing = LinearOutSlowInEasing)) }
    return graphicsLayer {
        alpha = .82f + .18f * progress.value
        translationY = offset.toPx() * (1f - progress.value)
    }
}

// Soften the cut without keeping the old focus tree or rendering a full-size alpha layer.
@Composable internal fun Modifier.tvPaneEntrance(contentKey: Any): Modifier {
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return this
    val background = MaterialTheme.colorScheme.background
    var appeared by remember { mutableStateOf(false) }
    val scrim = remember(contentKey) { Animatable(if (appeared) .36f else 0f) }
    LaunchedEffect(scrim) {
        appeared = true
        if (scrim.value > 0f) scrim.animateTo(0f, tween(220, easing = LinearOutSlowInEasing))
    }
    return drawWithContent {
        drawContent()
        val opacity = scrim.value
        if (opacity > 0f) drawRect(background, alpha = opacity)
    }
}

/** Bound a task pane, never the application window or a list/detail split. */
@Composable internal fun BoundedPane(bounded:Boolean,maxWidth:Dp=640.dp,content:@Composable ()->Unit) {
    if(!bounded) {content();return}
    val mobileUi = LocalWatchMobileUi.current
    if (mobileUi != null) {
        mobileUi.boundedPane(maxWidth, content)
        return
    }
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        Box(Modifier.widthIn(max=maxWidth).fillMaxSize()) {content()}
    }
}
@Composable internal fun tvUnit(value:Float):Dp=(value*LocalConfiguration.current.screenWidthDp/1280f).dp
@Composable internal fun Wordmark(scaleWithFont: Boolean = true) {
    val size = if (scaleWithFont) 23.sp else with(LocalDensity.current) { 23.dp.toSp() }
    val brand = buildAnnotatedString {
        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("MJ") }
        append("Watch")
    }
    Text(brand, fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, maxLines = 1)
}
@Composable internal fun Badge(
    text:String,accent:Boolean=false,warning:Boolean=false,onCard:Boolean=false,
    icon:ImageVector?=null,spokenLabel:String?=null,outlined:Boolean=false,contentColor:Color?=null,loading:Boolean=false,
) {
    val colors = MaterialTheme.colorScheme
    val ink = contentColor ?: when {
        warning -> if (colors.background.luminance() < .5) Color(0xFFF1C879) else Color(0xFF775500)
        accent -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    val fill = when {
        accent && onCard -> lerp(colors.primaryContainer, colors.onPrimaryContainer, .08f)
        accent -> colors.primaryContainer
        onCard -> lerp(colors.surfaceContainerHigh, colors.onSurface, .08f)
        else -> colors.surfaceContainerHigh
    }
    val shape = RoundedCornerShape(if (outlined) 4.dp else 8.dp)
    Row(
        Modifier.background(fill,shape)
            .then(if (outlined) Modifier.border(1.dp,colors.outline,shape) else Modifier)
            .padding(horizontal=8.dp,vertical=4.dp)
            .then(if (spokenLabel != null) Modifier.clearAndSetSemantics { contentDescription = spokenLabel } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon,null,Modifier.size(14.dp),tint=ink)
        if (loading) CircularProgressIndicator(Modifier.size(14.dp), color = ink, strokeWidth = 2.dp)
        else Text(text,color=ink,fontSize=12.sp,lineHeight=16.sp,
            fontWeight=if (outlined) FontWeight.SemiBold else FontWeight.Normal)
    }
}
@Composable internal fun Pill(text:String,selected:Boolean,tv:Boolean=false,modifier:Modifier=Modifier,onClick:()->Unit) {
    val colors=MaterialTheme.colorScheme
    if(tv) TvSelection(text, selected, modifier, role = Role.Button, onClick = onClick)
    else {
        val shape = RoundedCornerShape(12.dp)
        val container by animateColorAsState(
            if (selected) colors.primaryContainer else colors.surface, tween(180), label = "Chip selection",
        )
        val label by animateColorAsState(
            if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant, tween(150), label = "Chip label",
        )
        FilterChip(
            selected=selected,onClick=onClick,modifier=modifier.heightIn(min=48.dp).tvFocusRing(true,shape),
            label={Text(text,fontSize=14.sp,lineHeight=20.sp)},
            shape=shape,border=null,colors=FilterChipDefaults.filterChipColors(
                containerColor=container,labelColor=label,selectedContainerColor=container,selectedLabelColor=label,
            ),
        )
    }
}
@Composable internal fun SettingsToggle(label:String,checked:Boolean,onCheckedChange:(Boolean)->Unit,modifier:Modifier=Modifier,description:String?=null,icon:ImageVector?=null,contentPadding:PaddingValues=PaddingValues(16.dp)) {
    val preferences = LocalWatchPreferences.current
    if (preferences != null) {
        preferences.Toggle(label, checked, onCheckedChange, modifier, description, icon)
        return
    }
    Row(modifier.fillMaxWidth().heightIn(min=48.dp).tvFocusRing(true,MaterialTheme.shapes.small).toggleable(value=checked,role=Role.Switch,onValueChange=onCheckedChange).padding(contentPadding),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        if(icon!=null) Icon(icon,null,Modifier.size(24.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(label,style=MaterialTheme.typography.bodyLarge)
            if(description!=null) Text(description,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked=checked,onCheckedChange=null)
    }
}
@Composable internal fun SettingsCheckbox(label:String,checked:Boolean,onCheckedChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).tvFocusRing(true,MaterialTheme.shapes.small).toggleable(value=checked,role=Role.Checkbox,onValueChange=onCheckedChange).padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Checkbox(checked=checked,onCheckedChange=null)
        Text(label,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.weight(1f))
    }
}
@Composable internal fun PreferenceChoice(text:String,selected:Boolean,tv:Boolean=false,description:String?=null,modifier:Modifier=Modifier,onClick:()->Unit) {
    val row=modifier.fillMaxWidth().heightIn(min=48.dp).semantics {stateDescription=if(selected)appText(R.string.watch_selected) else appText(R.string.watch_not_selected)}
    val content: @Composable ()->Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            RadioButton(selected=selected,onClick=null)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(text,color=MaterialTheme.colorScheme.onSurface)
                if(description!=null) Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if(tv) NativeCard(true,row.tvFocusRing(true,MaterialTheme.shapes.small).semantics {
        this.selected=selected
        role=Role.RadioButton
    },outlined=false,onClick=onClick,content=content)
    else Box(row.selectable(selected=selected,role=Role.RadioButton,onClick=onClick)) {content()}
}
@Composable internal fun SectionTitle(text:String,action:String?=null,onClick:()->Unit={}) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(text,fontSize=22.sp,lineHeight=28.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f).semantics {heading()})
        if(action!=null) TextButton(onClick=onClick) {Text(action);Icon(Icons.Outlined.ArrowForward,null,Modifier.padding(start=6.dp).size(18.dp))}
    }
}
private fun Key.isTvConfirm() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter

// Start on the first down, even for remotes that don't send key repeats.
@Composable private fun tvCardPress(onClick: () -> Unit, onLongClick: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val longClick by rememberUpdatedState(onLongClick)
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    var held by remember { mutableStateOf<Key?>(null) }
    var timer by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun cancel() {
        timer?.cancel()
        timer = null
        held = null
    }
    fun open() {
        val active = held != null && window.isWindowFocused
        cancel()
        if (active) longClick()
    }
    return Modifier.onFocusChanged { if (!it.isFocused) cancel() }.onPreviewKeyEvent { event ->
        if (!event.key.isTvConfirm()) return@onPreviewKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (held == null && event.nativeKeyEvent.repeatCount == 0) {
                    held = event.key
                    timer = scope.launch { delay(600); open() }
                } else if (held == event.key && event.nativeKeyEvent.isLongPress) {
                    open()
                }
            }
            KeyEventType.KeyUp -> {
                val click = held == event.key && !event.nativeKeyEvent.isCanceled
                cancel()
                if (click) onClick()
            }
        }
        true
    }
}

// The dialog owns a new window. Ignore repeats and the release of the key
// that opened it, allowing the next distinct press to activate a button.
@Composable internal fun Modifier.tvCardDialog(tv: Boolean): Modifier {
    if (!tv) return this
    var down by remember { mutableStateOf<Key?>(null) }
    return onPreviewKeyEvent { event ->
        if (!event.key.isTvConfirm()) return@onPreviewKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount > 0) true else {
                    down = event.key
                    false
                }
            }
            KeyEventType.KeyUp -> {
                val orphan = down != event.key
                down = null
                orphan
            }
            else -> false
        }
    }
}

@Composable internal fun NativeCard(tv:Boolean,modifier:Modifier=Modifier,selected:Boolean=false,onLongClick:(()->Unit)?=null,onClick:()->Unit,outlined:Boolean=true,quietSelection:Boolean=false,selectionBorder:Boolean=true,content:@Composable ()->Unit) {
    val shape=RoundedCornerShape(16.dp);val colors=MaterialTheme.colorScheme
    val selectedSurface = if (quietSelection) colors.surfaceContainerHigh else colors.primaryContainer
    val surface = if (selected) selectedSurface else colors.surface
    val shelfFocus=LocalTvShelfFocus.current
    val shelfTarget=remember {FocusRequester()}
    if(tv&&shelfFocus!=null) DisposableEffect(shelfTarget,shelfFocus) {onDispose {shelfFocus(shelfTarget,false)}}
    val shelfModifier=if(tv&&shelfFocus!=null) Modifier.focusRequester(shelfTarget).onFocusChanged {if(it.isFocused)shelfFocus(shelfTarget,true)} else Modifier
    val remoteModifier = if (tv && onLongClick != null) tvCardPress(onClick, onLongClick) else Modifier
    if(tv) androidx.tv.material3.Card(onClick=onClick,onLongClick=onLongClick,modifier=modifier.then(shelfModifier).then(remoteModifier),scale=androidx.tv.material3.CardDefaults.scale(focusedScale=1f,pressedScale=1f),shape=androidx.tv.material3.CardDefaults.shape(shape=shape),colors=androidx.tv.material3.CardDefaults.colors(containerColor=if(outlined) surface else Color.Transparent,focusedContainerColor=when { !outlined -> Color.Transparent; quietSelection -> surface; else -> colors.primaryContainer }),border=androidx.tv.material3.CardDefaults.border(focusedBorder=if(outlined) tvFocusBorder(16.dp) else androidx.tv.material3.Border.None)) {content()}
    else Card(modifier=modifier.combinedClickable(onClick=onClick,onLongClick=onLongClick),shape=shape,colors=CardDefaults.cardColors(containerColor=surface),border=if(selected&&selectionBorder&&!quietSelection) BorderStroke(1.dp,colors.primary) else null) {content()}
}
@Composable internal fun Artwork(metadata:Metadata?,config:Config,modifier:Modifier=Modifier,backdrop:Boolean=false,demo:Boolean=false,alignment:Alignment?=null,posterFirst:Boolean=false) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if(demo) Image(painterResource(R.drawable.demo_orbit),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,alignment=alignment ?: if(backdrop) BiasAlignment(.38f,0f) else Alignment.CenterEnd)
        else {
            val enabled = config.historyEnabled
            var showFallback by remember(config, metadata?.poster, metadata?.backdrop, backdrop) {
                mutableStateOf(!enabled || metadata?.poster.isNullOrBlank() && (!backdrop || metadata?.backdrop.isNullOrBlank()))
            }
            if (showFallback) Icon(Icons.Outlined.Movie,null,Modifier.align(Alignment.Center).size(40.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
            if (enabled) {
                val poster = metadata?.poster?.takeIf(String::isNotBlank)
                val background = metadata?.backdrop?.takeIf(String::isNotBlank)?.takeIf { backdrop }
                val primary = if (posterFirst) poster ?: background else background ?: poster
                val fallback = listOfNotNull(poster, background).firstOrNull { it != primary }
                var primaryFailed by remember(config, primary, fallback) { mutableStateOf(false) }
                val uri = if (primaryFailed) fallback else primary
                if (uri == null) return@Box
                val useBackdrop = uri == background
                val context=LocalContext.current
                val request=remember(context,uri) {ImageRequest.Builder(context).data(uri).crossfade(220).build()}
                LoadingArtworkImage(model=request,modifier=Modifier.fillMaxSize(),contentScale=if(useBackdrop) ContentScale.Crop else ContentScale.Fit,alignment=alignment ?: if(useBackdrop) BiasAlignment(.38f,0f) else Alignment.Center,
                    onError = {
                        if (uri == primary && fallback != null) primaryFailed = true
                        else showFallback = true
                    })
            }
        }
    }
}

@Composable
internal fun LoadingArtworkImage(
    model: Any,
    modifier: Modifier,
    contentScale: ContentScale,
    alignment: Alignment = Alignment.Center,
    imageLoader: ImageLoader = LocalImages.current,
    onError: () -> Unit = {},
) {
    var loading by remember(model, imageLoader) { mutableStateOf(true) }
    val context = LocalContext.current
    val request = remember(context, model) {
        if (model is ImageRequest) model
        else ImageRequest.Builder(context).data(model).crossfade(220).build()
    }
    Box(modifier) {
        AnimatedVisibility(
            visible = loading,
            modifier = Modifier.matchParentSize(),
            exit = fadeOut(tween(180)),
        ) {
            ArtworkSkeleton(Modifier.fillMaxSize())
        }
        AsyncImage(
            model = request,
            imageLoader = imageLoader,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = contentScale,
            alignment = alignment,
            onLoading = { loading = true },
            onSuccess = { loading = false },
            onError = {
                loading = false
                onError()
            },
        )
    }
}

@Composable internal fun ArtScrim(modifier:Modifier=Modifier,horizontal:Boolean=false) {
    Box(modifier.background(if(horizontal) Brush.horizontalGradient(0f to Color(0xE80C0E15),.6f to Color(0x330C0E15),1f to Color.Transparent) else Brush.verticalGradient(0f to Color.Transparent,.45f to Color.Transparent,1f to Color(0xFF0C0E15))))
}
internal fun Release.displayTitle()=when(id) {"demo:orbit"->appText(R.string.watch_quiet_orbit);"demo:series"->appText(R.string.watch_demo_series);else->title}
internal fun fileLabel(path:String):String=path.substringAfterLast('/').substringBeforeLast('.')
internal fun sizeLabel(bytes:Long?)=bytes?.let {if(it>=1_000_000_000) appText(R.string.watch_1f_gb,it/1e9) else appText(R.string.watch_1f_mb,it/1e6)} ?: appText(R.string.watch_size_unknown)
internal fun titleKind(m:Metadata) = if(m.kind=="tv") appText(R.string.watch_series) else appText(R.string.watch_movie)
@Composable internal fun WatchTabs(labels:List<String>,selected:String,tv:Boolean=false,selectedFocus:FocusRequester?=null,onSelect:(String)->Unit) {
    val tabBounds = remember(labels) { mutableStateMapOf<String, IntOffset>() }
    val target = tabBounds[selected]
    val indicator = if (target == null) null else animateIntOffsetAsState(
        target, tween(220, easing = LinearOutSlowInEasing), label = "Tab underline",
    )
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup().drawWithContent {
            drawContent()
            val edges = indicator?.value ?: return@drawWithContent
            val height = 3.dp.toPx()
            drawRoundRect(
                colors.primary, Offset(edges.x.toFloat(), size.height - height),
                Size((edges.y - edges.x).toFloat().coerceAtLeast(0f), height), CornerRadius(height / 2f),
            )
        },
        horizontalArrangement=Arrangement.spacedBy(if(tv) 16.dp else 20.dp),
    ) {
        labels.forEach {label->
            val active=selected==label
            val modifier = if(active && selectedFocus != null) Modifier.focusRequester(selectedFocus) else Modifier
            if (tv) TvSelection(label, active, modifier) { onSelect(label) }
            else {
                val tint by animateColorAsState(
                    if (active) colors.onSurface else colors.onSurfaceVariant, tween(150), label = "Tab label",
                )
                Column(
                    modifier.width(IntrinsicSize.Max).heightIn(min=48.dp).onPlaced { coordinates ->
                        val left = coordinates.positionInParent().x.roundToInt()
                        tabBounds[label] = IntOffset(left, left + coordinates.size.width)
                    }.selectableTab(active) {onSelect(label)},
                    horizontalAlignment=Alignment.CenterHorizontally,
                ) {
                    Text(label,color=tint,fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(vertical=12.dp))
                    Spacer(Modifier.height(3.dp).widthIn(min=32.dp).fillMaxWidth())
                }
            }
        }
    }
}

@Composable private fun Modifier.selectableTab(selected:Boolean,onClick:()->Unit):Modifier {
    var focused by remember {mutableStateOf(false)}
    return this.onFocusChanged {focused=it.isFocused}.border(if(focused) 2.dp else 0.dp,if(focused) MaterialTheme.colorScheme.primary else Color.Transparent,RoundedCornerShape(8.dp)).background(if(focused) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,RoundedCornerShape(8.dp)).selectable(selected=selected,role=Role.Tab,onClick=onClick).padding(horizontal=4.dp)
}

@Composable internal fun TvSelection(
    label: String, selected: Boolean, modifier: Modifier = Modifier, role: Role = Role.Tab,
    shape: Shape = RoundedCornerShape(12.dp), icon: ImageVector? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    val base = if (selected) colors.primaryContainer else colors.surface
    val targetForeground = when {
        selected -> colors.onPrimaryContainer
        focused || hovered -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val targetContainer = when {
        pressed -> targetForeground.copy(alpha = .12f).compositeOver(base)
        selected || focused -> base
        hovered -> colors.surfaceContainerHigh
        else -> base
    }
    val container by animateColorAsState(targetContainer, tween(120), label = "TV selection surface")
    val foreground by animateColorAsState(targetForeground, tween(120), label = "TV selection label")
    Box(modifier.heightIn(min = 48.dp).tvFocusRing(true, shape).clip(shape).background(container)
        .selectable(selected = selected, interactionSource = interactions, indication = null, role = role, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = foreground)
            Text(label, color = foreground, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center)
        }
    }
}

/** A dialog gets its own window. Place focus after that window becomes active. */
@Composable internal fun Modifier.tvDialogStartFocus(tv:Boolean):Modifier {
    if(!tv) return this
    val requester=remember {FocusRequester()}
    val windowFocused=androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {if(windowFocused) {withFrameNanos {};requester.requestFocus()}}
    return focusRequester(requester)
}

@Composable internal fun Modifier.tvFocusRing(tv:Boolean,shape:Shape=RoundedCornerShape(24.dp)):Modifier {
    if(!tv) return this
    var focused by remember {mutableStateOf(false)}
    val color=MaterialTheme.colorScheme.primary
    val inside=LocalTvNavigation.current
    return this.onFocusChanged {focused=it.isFocused}.drawWithContent {
        drawContent()
        if(focused) {
            // TV rows can fill a clipped viewport; keep their stroke inside it.
            val offset=(if(inside) (-1).dp else 4.dp).toPx()
            val outline=shape.createOutline(Size((size.width+offset*2).coerceAtLeast(0f),(size.height+offset*2).coerceAtLeast(0f)),layoutDirection,this)
            translate(-offset,-offset) {drawOutline(outline,color,style=Stroke(2.dp.toPx()))}
        }
    }
}

/** Keep the active shelf/card centred; native scroll bounds retain the first/last items. */
internal object TvCenteredBringIntoView:androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset:Float,size:Float,containerSize:Float):Float =
        offset-((containerSize-size)/2).coerceAtLeast(0f)
}

/** A quiet poster frame, independent of the title and card layout. */
@Composable internal fun Modifier.tvPosterFocus(focused:Boolean):Modifier {
    val colors=MaterialTheme.colorScheme
    val color=if(colors.background.luminance()<.5f) Color.White else colors.primary
    return drawWithContent {
        drawContent()
        if(focused) {
            val gap=5.dp.toPx()
            val outline=RoundedCornerShape(21.dp).createOutline(Size(size.width+gap*2,size.height+gap*2),layoutDirection,this)
            translate(-gap,-gap) {drawOutline(outline,color,style=Stroke(3.dp.toPx()))}
        }
    }
}

@Composable internal fun TvCarousel(inset:Dp=0.dp,spacing:Dp=16.dp,up:FocusRequester?=null,content:androidx.compose.foundation.lazy.LazyListScope.()->Unit) {
    val parentFocus=LocalTvShelfFocus.current
    val inputMode=LocalInputModeManager.current
    var lastFocusedCard by remember {mutableStateOf<FocusRequester?>(null)}
    val trackRowFocus:(FocusRequester,Boolean)->Unit=remember(parentFocus) {{target,active->
        if(active) lastFocusedCard=target else if(lastFocusedCard===target) lastFocusedCard=null
        parentFocus?.invoke(target,active)
    }}
    CompositionLocalProvider(LocalTvShelfFocus provides trackRowFocus,androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides TvCenteredBringIntoView) {
        androidx.compose.foundation.lazy.LazyRow(
            modifier=Modifier.testTag("tv-carousel").onPreviewKeyEvent {event->
                if (up != null && event.key == Key.DirectionUp && event.type == KeyEventType.KeyDown) {
                    inputMode.requestInputMode(InputMode.Keyboard)
                    up.requestFocus(FocusDirection.Up)
                } else false
            }.focusProperties {
                if(up!=null)this.up=up
                onEnter={lastFocusedCard?.requestFocus()}
            }.focusGroup(),
            contentPadding=PaddingValues(horizontal=inset),
            horizontalArrangement=Arrangement.spacedBy(spacing),content=content)
    }
}

/** Keep an already visible TV control in place; the platform pivot otherwise scrolls the hero offscreen. */
internal class TVBringIntoView(private val clearance:Float):androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset:Float,size:Float,containerSize:Float):Float=when {
        size>containerSize->offset
        offset<clearance->offset-clearance
        offset+size>containerSize-clearance->offset+size-containerSize+clearance
        else->0f
    }
}

@Composable internal fun LoadingIndicator(label:String,modifier:Modifier=Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp,Alignment.CenterHorizontally),verticalAlignment=Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp).semantics {contentDescription=label},strokeWidth=3.dp)
        Text(label,modifier=Modifier.clearAndSetSemantics {},style=MaterialTheme.typography.bodyMedium)
    }
}

internal val LocalTvNavigation=staticCompositionLocalOf {false}
internal val LocalTvShelfFocus=staticCompositionLocalOf<((FocusRequester,Boolean)->Unit)?> {null}

/** With no keyboard shown, arrows navigate the screen instead of moving the text cursor. */
@Composable internal fun Modifier.tvFieldNavigation(trailing:FocusRequester?=null):Modifier {
    if(!LocalTvNavigation.current) return this
    val focus=LocalFocusManager.current
    val imeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
    var editingFieldFocused by remember {mutableStateOf(false)}
    return onFocusChanged {editingFieldFocused=it.isFocused}.onPreviewKeyEvent {event->
        val direction=when(event.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            else -> null
        }
        if(imeVisible||direction==null) false
        else {
            if(event.type==KeyEventType.KeyDown) {
                if(direction!=FocusDirection.Right||!editingFieldFocused||trailing?.requestFocus(direction)!=true) {
                    focus.moveFocus(direction)
                }
            }
            true
        }
    }
}

/** Stock Android TV advertises a document activity that only displays a no-provider toast. */
internal fun filePickerIntent(context:android.content.Context,intent:android.content.Intent):android.content.Intent? {
    val handlers=context.packageManager.queryIntentActivities(intent,0)
    val unavailable=handlers.filter {it.activityInfo.packageName=="com.android.tv.frameworkpackagestubs"}
    val available=handlers-unavailable.toSet()
    if(available.isEmpty()) return null
    if(unavailable.isEmpty()) return intent
    if(available.size==1) return intent.setComponent(android.content.ComponentName(available.first().activityInfo.packageName,available.first().activityInfo.name))
    return android.content.Intent.createChooser(intent,appText(R.string.watch_choose_an_app)).putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS,unavailable.map {android.content.ComponentName(it.activityInfo.packageName,it.activityInfo.name)}.toTypedArray())
}
