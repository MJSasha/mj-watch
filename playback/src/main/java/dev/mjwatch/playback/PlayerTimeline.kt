package dev.mjwatch.playback

import dev.mjwatch.core.SkipSegment
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.describeSkipSegments(segments: List<SkipSegment>, duration: Long): Modifier {
    val description = remember(segments, duration) {
        segments.filter { it.isValidFor(duration) }.joinToString(". ") {
            "${it.kind.label}, ${playerTime(it.startMs, duration)} – ${playerTime(it.endMs, duration)}"
        }
    }
    if (description.isEmpty()) return this
    return semantics { contentDescription = description }
}

@Composable
internal fun PlayerTimelineTrack(
    position: Long,
    duration: Long,
    segments: List<SkipSegment>,
    bufferedPosition: Long,
    focused: Boolean = false,
) {
    Canvas(Modifier.fillMaxWidth().height(7.dp).testTag("player-timeline-track")) {
        val y = size.height / 2
        val x = size.width * (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
        val thickness = 2.dp.toPx()
        val start = Offset(0f, y)
        val thumb = Offset(x, y)
        drawLine(Color(0xFF68696B), start, Offset(size.width, y), thickness, StrokeCap.Round)
        if (duration > 0 && bufferedPosition in position..duration) {
            val bufferedX = size.width * (bufferedPosition.toFloat() / duration)
            drawLine(Color(0xFFA7BBC9), start, Offset(bufferedX, y), thickness, StrokeCap.Round)
        }
        if (x > 0f) {
            val fill = Brush.horizontalGradient(listOf(Color(0xFF45FF91), Color(0xFF00E5FF)), endX = x)
            drawLine(fill, start, thumb, thickness, StrokeCap.Round)
        }

        val markerHeight = 6.dp.toPx()
        for (segment in segments) {
            if (!segment.isValidFor(duration)) continue
            val left = size.width * (segment.startMs.toFloat() / duration)
            val right = size.width * (segment.endMs.toFloat() / duration)
            drawRoundRect(
                Color(0xFF58CDEB),
                topLeft = Offset(left, y - markerHeight / 2),
                size = Size(right - left, markerHeight),
                cornerRadius = CornerRadius(markerHeight / 2),
            )
        }

        drawCircle(PlayerMint.copy(alpha = .18f), 9.dp.toPx(), thumb)
        if (focused) drawCircle(Color.White, 8.dp.toPx(), thumb, style = Stroke(1.5.dp.toPx()))
        drawCircle(Color.White, 3.5.dp.toPx(), thumb)
        drawCircle(PlayerMint, 3.5.dp.toPx(), thumb, style = Stroke(.6.dp.toPx()))
    }
}
