package dev.mjwatch.playback

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A double tap starts seeking. While the indicator is up, each tap on its side seeks again. */
internal suspend fun PointerInputScope.detectPlayerTaps(
    canExtendSeek: (forward: Boolean, uptimeMillis: Long) -> Boolean,
    onSeek: (forward: Boolean, uptimeMillis: Long) -> Unit,
    onToggleControls: () -> Unit,
) = coroutineScope {
    val timeout = viewConfiguration.doubleTapTimeoutMillis
    var pendingTap: Job? = null
    var previousSide = false
    var previousUp = 0L
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
        up.consume()

        val fraction = up.position.x / size.width.coerceAtLeast(1)
        if (fraction in 0.4f..0.6f) {
            pendingTap?.cancel()
            onToggleControls()
            return@awaitEachGesture
        }
        val forward = fraction > 0.6f
        val isDoubleTap = pendingTap?.isActive == true && previousSide == forward &&
            down.uptimeMillis - previousUp in viewConfiguration.doubleTapMinTimeMillis..timeout
        pendingTap?.cancel()
        if (isDoubleTap || canExtendSeek(forward, up.uptimeMillis)) {
            onSeek(forward, up.uptimeMillis)
        } else {
            previousSide = forward
            previousUp = up.uptimeMillis
            pendingTap = launch {
                delay(timeout)
                onToggleControls()
            }
        }
    }
}
