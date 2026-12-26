package dev.mjwatch.mobile

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mjbase.ui.MjBottomNavigation
import dev.mjbase.ui.MjDestination

// A single spring keeps its velocity when Back interrupts the transition.
private val MenuMotion = spring<Float>(
    dampingRatio = 1f,
    stiffness = 480f,
    visibilityThreshold = .003f,
)

@Composable
internal fun FoldingNavigation(
    destinations: List<MjDestination>,
    active: String,
    onSelect: (String) -> Unit,
    swipeTarget: String?,
    visible: Boolean,
) {
    // Remove the layer immediately when the system requests no animation. Re-entry starts at rest.
    if (destinations.isEmpty() || (!visible && !ValueAnimator.areAnimatorsEnabled())) return
    var lastTab by remember { mutableStateOf(active) }
    if (visible) SideEffect { lastTab = active }
    val anchor = if (visible) active else lastTab
    val progress = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = MenuMotion,
        label = "Bottom menu visibility",
    )
    val drawn by remember { derivedStateOf { progress.value > 0f } }
    if (!visible && !drawn) return

    // Freeze the pivot for this transition, even if a tab is tapped during entry.
    val fraction = remember(visible, destinations.size) {
        (destinations.indexOfFirst { it.id == anchor }.coerceAtLeast(0) + .5f) / destinations.size
    }
    val insets = WindowInsets.navigationBars
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val semantics = if (visible) Modifier else Modifier.clearAndSetSemantics {}
    MjBottomNavigation(
        destinations, anchor, onSelect,
        modifier = semantics.layout { measurable, constraints ->
            val bar = measurable.measure(constraints)
            // The child screen gets its final padding immediately, independent of the animation.
            val height = if (visible) bar.height else
                insets.getBottom(density).coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(bar.width, height) { bar.place(0, height - bar.height) }
        }.padding(horizontal = 4.dp).graphicsLayer {
            val t = progress.value.coerceIn(0f, 1f)
            val left = insets.getLeft(this, layoutDirection) + 8.dp.toPx()
            val right = size.width - insets.getRight(this, layoutDirection) - 8.dp.toPx()
            val x = lerp(left, right, if (layoutDirection == LayoutDirection.Rtl) 1f - fraction else fraction)
            val bottom = maxOf(insets.getBottom(this).toFloat(), 8.dp.toPx())
            transformOrigin = TransformOrigin(
                x / size.width.coerceAtLeast(1f),
                (size.height - bottom) * .5f / size.height.coerceAtLeast(1f),
            )
            // Transform the whole surface, including the outline. No moving clip through the icons.
            scaleX = lerp(.90f, 1f, t)
            scaleY = scaleX
            translationY = 10.dp.toPx() * (1f - t)
            alpha = t
        },
        swipeTarget = swipeTarget,
        enabled = visible,
    )
}
