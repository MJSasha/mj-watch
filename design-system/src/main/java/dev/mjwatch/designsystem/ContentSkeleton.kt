package dev.mjwatch.designsystem

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun ContentSkeleton(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "Content loading")
    val opacity = transition.animateFloat(
        initialValue = 1f,
        targetValue = .72f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "Placeholder opacity",
    )
    Column(
        modifier.fillMaxWidth().testTag("content-skeleton").semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        }.graphicsLayer { alpha = opacity.value },
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun SkeletonBlock(
    modifier: Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    highlight: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(
        if (highlight) colors.onSurface.copy(alpha = .13f) else colors.surfaceContainerHighest,
        shape,
    ))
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
) {
    ContentSkeleton(label, modifier) {
        repeat(rows) { index ->
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (thumbnail) SkeletonBlock(Modifier.size(width = 38.dp, height = 52.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBlock(Modifier.fillMaxWidth(if (index == 1) .64f else .88f).height(14.dp))
                    SkeletonBlock(Modifier.fillMaxWidth(.38f).height(10.dp))
                }
            }
        }
    }
}
