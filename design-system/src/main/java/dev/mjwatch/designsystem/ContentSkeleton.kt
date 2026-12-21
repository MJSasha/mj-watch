package dev.mjwatch.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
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
    val resize = LocalWatchMobileUi.current?.loadingResize()
        ?: Modifier.animateContentSize(tween(240, easing = FastOutSlowInEasing))
    Column(
        modifier.fillMaxWidth().then(resize).then(entrance),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

private val LocalSkeletonPulse = staticCompositionLocalOf<State<Float>?> { null }

@Composable
private fun SkeletonMotion(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSkeletonPulse provides rememberSkeletonPulse(), content = content)
}

@Composable
private fun rememberSkeletonPulse(): State<Float> =
    rememberInfiniteTransition(label = "Content loading").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "Placeholder pulse",
    )

@Composable
internal fun ContentSkeleton(
    label: String,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mobileUi = LocalWatchMobileUi.current
    if (mobileUi != null) {
        mobileUi.skeleton(label, modifier.testTag("content-skeleton"), gap, content)
        return
    }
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
    val pulse = LocalSkeletonPulse.current
    val mobileUi = LocalWatchMobileUi.current
    if (mobileUi != null && pulse == null) {
        mobileUi.skeletonBlock(modifier, shape, highlight)
        return
    }
    val colors = MaterialTheme.colorScheme
    val base = if (highlight) colors.onSurface.copy(alpha = .13f) else colors.surfaceContainerHighest
    val pulseStrength = if (highlight) .05f else .08f
    Box(modifier.clip(shape).drawBehind {
        drawRect(base)
        val intensity = pulse?.value ?: 0f
        if (intensity > 0f) drawRect(colors.onSurface, alpha = pulseStrength * intensity)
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
