package dev.mjwatch.mobile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mjbase.ui.MjBottomNavigation
import dev.mjbase.ui.MjDestination
import kotlin.math.abs
import kotlin.math.roundToInt

private val Spread = CubicBezierEasing(.32f, .72f, 0f, 1f)
private val Fade = CubicBezierEasing(.23f, 1f, .32f, 1f)

/** The selected tab stays put, including when the destination is already a child route. */
@Composable
internal fun FoldingNavigation(
    destinations: List<MjDestination>,
    active: String,
    onSelect: (String) -> Unit,
    swipeTarget: String?,
    visible: Boolean,
) {
    val lastTab = remember { mutableStateOf(active) }
    if (visible) SideEffect { lastTab.value = active }
    val anchor = if (visible) active else lastTab.value
    val spread = remember { Animatable(if (visible) 1f else 0f) }
    val highlight = remember { Animatable(if (visible) 1f else 0f) }
    // Cancelling this effect leaves both values at their current positions.
    // Compose also applies the system animator duration scale to both phases.
    LaunchedEffect(visible) {
        suspend fun move(value: Animatable<Float, *>, to: Float, ms: Int, curve: CubicBezierEasing) {
            val duration = (ms * abs(to - value.value)).roundToInt()
            if (duration > 0) value.animateTo(to, tween(duration, easing = curve)) else value.snapTo(to)
        }
        if (visible) {
            move(highlight, 1f, 80, Fade)
            move(spread, 1f, 160, Spread)
        } else {
            move(spread, 0f, 120, Spread)
            move(highlight, 0f, 80, Fade)
        }
    }
    val drawn by remember { derivedStateOf { highlight.value > 0f } }
    if (!visible && !drawn) return
    val slot = destinations.indexOfFirst { it.id == anchor }.coerceAtLeast(0)
    val insets = WindowInsets.navigationBars
    val density = LocalDensity.current
    // Report only the system inset while closing, so the next screen never reflows.
    val layout = if (visible) Modifier else Modifier.clearAndSetSemantics {}.layout { measurable, constraints ->
        val bar = measurable.measure(constraints)
        val height = insets.getBottom(density).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(bar.width, height) { bar.place(0, height - bar.height) }
    }
    MjBottomNavigation(
        destinations, anchor, onSelect,
        modifier = layout.padding(horizontal = 4.dp)
            .graphicsLayer { alpha = highlight.value }
            .drawWithCache {
                val mask = Path()
                val left = insets.getLeft(this, layoutDirection) + 8.dp.toPx()
                val right = size.width - insets.getRight(this, layoutDirection) - 8.dp.toPx()
                val fraction = (slot + .5f) / destinations.size.coerceAtLeast(1)
                val x = lerp(left, right, if (layoutDirection == LayoutDirection.Rtl) 1f - fraction else fraction)
                val y = (size.height - maxOf(insets.getBottom(this).toFloat(), 8.dp.toPx())) / 2f
                onDrawWithContent {
                    val t = spread.value
                    if (t >= 1f) {
                        drawContent()
                    } else {
                        val halfWidth = lerp(16.dp.toPx(), 42.dp.toPx(), highlight.value)
                        val halfHeight = lerp(lerp(4.dp.toPx(), 21.dp.toPx(), highlight.value), 26.dp.toPx(), t)
                        mask.reset()
                        mask.addRoundRect(RoundRect(
                            lerp(x - halfWidth, left, t), y - halfHeight,
                            lerp(x + halfWidth, right, t), y + halfHeight,
                            CornerRadius(halfHeight.coerceAtMost(22.dp.toPx())),
                        ))
                        clipPath(mask) { this@onDrawWithContent.drawContent() }
                    }
                }
            },
        swipeTarget = swipeTarget, enabled = visible,
    )
}
