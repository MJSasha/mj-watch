package dev.mjwatch.designsystem

import android.animation.ValueAnimator
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal class DestinationSwipeState(initialPage: String) {
    private data class Outgoing(val page: String, val direction: Int)
    private data class Settle(val velocity: Float)

    private var activePage by mutableStateOf(initialPage)
    private var outgoing by mutableStateOf<Outgoing?>(null)
    private var settle by mutableStateOf<Settle?>(null)
    private var offset by mutableFloatStateOf(0f)
    private var layerIndex by mutableStateOf(0)
    private var awaitingArrival = false
    var previewDestination by mutableStateOf<String?>(null)
        private set

    fun arrivedBySwipe(page: String) = activePage == page && outgoing != null

    @Composable
    fun motion(page: String, background: Color): Modifier {
        val first = rememberGraphicsLayer()
        val second = rememberGraphicsLayer()
        val previous = outgoing
        val isOutgoing = previous?.page == page
        val currentLayer = if ((layerIndex == 0) xor isOutgoing) first else second
        val previousLayer = if (layerIndex == 0) second else first
        val animation = settle
        LaunchedEffect(page, animation) {
            if (activePage != page) {
                if (awaitingArrival && isOutgoing) return@LaunchedEffect
                activePage = page
                offset = 0f
                outgoing = null
                settle = null
                previewDestination = null
            } else if (animation != null) {
                awaitingArrival = false
                previewDestination = null
                animate(
                    initialValue = offset,
                    targetValue = 0f,
                    initialVelocity = animation.velocity,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                ) { value, _ ->
                    if (settle === animation) offset = value.coerceIn(-1f, 1f)
                }
                if (settle === animation) {
                    outgoing = null
                    settle = null
                }
            }
        }
        return Modifier.drawWithContent {
            if (previous != null && activePage == page) {
                translate(left = (offset + previous.direction) * size.width) {
                    drawLayer(previousLayer)
                }
            }
            drawContent()
        }.graphicsLayer {
            translationX = when {
                activePage == page -> offset * size.width
                previous != null && isOutgoing -> (offset + previous.direction) * size.width
                else -> 0f
            }
        }.drawWithContent {
            // Keep just the outgoing picture during the handoff. Only the current page owns input and effects.
            currentLayer.record { this@drawWithContent.drawContent() }
            drawLayer(currentLayer)
        }.background(background)
    }

    @Composable
    fun input(
        page: String,
        activeDestination: String,
        destinations: List<WatchDestination>,
        direction: LayoutDirection,
        systemGestures: WindowInsets,
        onNavigate: (String) -> Unit,
    ): Modifier {
        val navigate by rememberUpdatedState(onNavigate)
        return Modifier.pointerInput(page, activeDestination, destinations, direction, systemGestures) {
            val index = destinations.indexOfFirst { it.id == activeDestination }
            if (index < 0) return@pointerInput
            val forward = if (direction == LayoutDirection.Ltr) -1 else 1
            val minDistance = maxOf(56.dp.toPx(), viewConfiguration.touchSlop)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width.toFloat()
                if (width <= 0 || down.type != PointerType.Touch ||
                    down.position.x < systemGestures.getLeft(this@pointerInput, direction) ||
                    down.position.x >= width - systemGestures.getRight(this@pointerInput, direction)
                ) return@awaitEachGesture

                val motionEnabled = ValueAnimator.areAnimatorsEnabled()
                val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                var step = 0
                var start = 0f
                var tracking = false
                try {
                    while (true) {
                        // At the Main pass, scrollable children have already seen the move.
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val displacement = change.position - down.position
                        if (step == 0) {
                            if (!change.pressed) break
                            if (displacement.getDistance() < viewConfiguration.touchSlop) continue
                            if (abs(displacement.y) >= abs(displacement.x)) break
                            step = if (displacement.x * forward > 0) 1 else -1
                            if (index + step !in destinations.indices) break
                            if (motionEnabled) {
                                start = offset
                                settle = null
                                tracking = true
                            }
                        }

                        val sign = step * forward
                        val destination = destinations[index + step].id
                        val distance = displacement.x * sign
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (tracking) {
                            val dragged = (start + displacement.x / width) * sign
                            offset = dragged.coerceIn(minOf(0f, start * sign), 1f) * sign
                            previewDestination = destination.takeIf { distance >= minDistance }
                        }
                        if (!change.pressed) {
                            val velocity = tracker.calculateVelocity().x
                            if (distance >= viewConfiguration.touchSlop && distance + velocity * sign * .12f >= minDistance) {
                                if (tracking) {
                                    outgoing = Outgoing(page, sign)
                                    awaitingArrival = true
                                    activePage = destination
                                    previewDestination = destination
                                    layerIndex = 1 - layerIndex
                                    offset = (offset * sign).coerceIn(0f, 1f) * sign - sign
                                    settle = Settle((velocity * sign / width).coerceIn(0f, 8f) * sign)
                                }
                                tracking = false
                                navigate(destination)
                            } else if (tracking) {
                                previewDestination = null
                                settle = Settle((velocity / width).coerceIn(-8f, 8f))
                                tracking = false
                            }
                            change.consume()
                            break
                        }
                        change.consume()
                    }
                } finally {
                    if (tracking) {
                        previewDestination = null
                        settle = Settle(0f)
                    }
                }
            }
        }
    }
}
