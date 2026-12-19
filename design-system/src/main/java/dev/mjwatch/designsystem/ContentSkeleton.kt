package dev.mjwatch.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val loadingItemEnter = tween<Float>(220)
internal val loadingItemExit = tween<Float>(140)

internal fun LazyItemScope.loadingItem(): Modifier =
    Modifier.animateItem(fadeInSpec = loadingItemEnter, placementSpec = null, fadeOutSpec = loadingItemExit)

internal fun LazyGridItemScope.loadingItem(): Modifier =
    Modifier.animateItem(fadeInSpec = loadingItemEnter, placementSpec = null, fadeOutSpec = loadingItemExit)

/** Keep one live content tree and interpolate how much space it takes in the parent. */
@Composable
internal fun LoadingLayout(
    loading: Boolean,
    modifier: Modifier = Modifier,
    gap: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val initiallyLoading = remember { loading }
    val entrance = if (initiallyLoading && !loading) Modifier.softEntrance(Unit, offset = 0.dp) else Modifier
    Column(
        modifier.fillMaxWidth().animateContentSize(tween(240, easing = FastOutSlowInEasing)).then(entrance),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

private val LocalSkeletonSweep = staticCompositionLocalOf<State<Float>?> { null }
private val LocalSkeletonRenderer = staticCompositionLocalOf<WatchSkeletonRenderer?> { null }

interface WatchSkeletonRenderer {
    @Composable fun Animate(content: @Composable () -> Unit)
    @Composable fun Block(modifier: Modifier, shape: Shape, highlight: Boolean)
}

@Composable
fun ProvideWatchSkeletonRenderer(renderer: WatchSkeletonRenderer, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSkeletonRenderer provides renderer, content = content)
}

@Composable
private fun SkeletonMotion(content: @Composable () -> Unit) {
    val renderer = LocalSkeletonRenderer.current
    if (renderer != null) renderer.Animate(content)
    else CompositionLocalProvider(LocalSkeletonSweep provides rememberSkeletonSweep(), content = content)
}

@Composable
private fun rememberSkeletonSweep(): State<Float> =
    rememberInfiniteTransition(label = "Content loading").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1550, easing = LinearEasing)),
        label = "Placeholder highlight",
    )

@Composable
internal fun ContentSkeleton(
    label: String,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    SkeletonMotion {
        Column(
            modifier.fillMaxWidth().testTag("content-skeleton").semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
            verticalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
    }
}

@Composable
internal fun SkeletonBlock(
    modifier: Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    highlight: Boolean = false,
) {
    val renderer = LocalSkeletonRenderer.current
    if (renderer != null) {
        renderer.Block(modifier, shape, highlight)
        return
    }
    val colors = MaterialTheme.colorScheme
    val sweep = LocalSkeletonSweep.current
    val base = if (highlight) colors.onSurface.copy(alpha = .13f) else colors.surfaceContainerHighest
    val sweepColor = colors.onSurface.copy(alpha = .23f)
    Box(modifier.clip(shape).drawWithCache {
        val bandWidth = (size.width * .72f).coerceAtLeast(1f)
        val brush = Brush.horizontalGradient(
            listOf(Color.Transparent, sweepColor, Color.Transparent),
            endX = bandWidth,
        )
        onDrawBehind {
            drawRect(base)
            if (sweep != null) clipRect {
                val x = (size.width + bandWidth) * sweep.value - bandWidth
                translate(left = x) { drawRect(brush, size = Size(bandWidth, size.height)) }
            }
        }
    })
}

@Composable
internal fun ArtworkSkeleton(modifier: Modifier) {
    SkeletonMotion {
        SkeletonBlock(modifier.testTag("artwork-loading"), RectangleShape)
    }
}

@Composable
internal fun MediaSkeleton(
    label: String,
    columns: Int,
    modifier: Modifier = Modifier,
    aspectRatio: Float = PosterAspectRatio,
    gap: Dp = 12.dp,
) {
    ContentSkeleton(label, modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            repeat(columns) {
                Box(Modifier.weight(1f)) {
                    SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(aspectRatio), RoundedCornerShape(16.dp))
                    Column(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SkeletonBlock(Modifier.fillMaxWidth(.74f).height(10.dp), highlight = true)
                        SkeletonBlock(Modifier.fillMaxWidth(.42f).height(8.dp), highlight = true)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ListSkeleton(
    label: String,
    modifier: Modifier = Modifier,
    rows: Int = 3,
    thumbnail: Boolean = false,
    rowHeight: Dp = 72.dp,
    badges: Boolean = false,
    gap: Dp = 12.dp,
) {
    ContentSkeleton(label, modifier, gap = gap) {
        repeat(rows) { index ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = rowHeight)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (thumbnail) SkeletonBlock(Modifier.size(width = 38.dp, height = 52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBlock(Modifier.fillMaxWidth(if (index == 1) .64f else .88f).height(16.dp))
                    if (badges) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkeletonBlock(Modifier.size(36.dp, 19.dp))
                        SkeletonBlock(Modifier.size(44.dp, 19.dp))
                        SkeletonBlock(Modifier.size(58.dp, 19.dp))
                    } else SkeletonBlock(Modifier.fillMaxWidth(.38f).height(12.dp))
                }
            }
        }
    }
}
