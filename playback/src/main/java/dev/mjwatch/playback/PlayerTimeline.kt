package dev.mjwatch.playback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.SkipSegment

@Composable
internal fun PlayerTimeLabel(
    time: Long,
    otherTime: Long,
    modifier: Modifier,
    color: Color = Color.Unspecified,
) {
    val style = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum")
    val longest = playerTime(maxOf(time, otherTime)).map { if (it.isDigit()) '0' else it }.joinToString("")
    Box(Modifier.widthIn(min = 40.dp)) {
        Text(
            longest,
            Modifier.alpha(0f).clearAndSetSemantics { hideFromAccessibility() },
            maxLines = 1,
            style = style,
        )
        Text(playerTime(time, otherTime), modifier, color = color, maxLines = 1, style = style)
    }
}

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
        if (x > 0f) drawLine(Color(0xFF50E3C2), start, thumb, thickness, StrokeCap.Round)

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

        drawPlayerSliderThumb(PlayerMint, thumb, focused)
    }
}

fun DrawScope.drawPlayerSliderThumb(accent: Color, position: Offset = center, focused: Boolean = false) {
    drawCircle(accent.copy(alpha = .18f), 9.dp.toPx(), position)
    if (focused) drawCircle(Color.White, 8.dp.toPx(), position, style = Stroke(1.5.dp.toPx()))
    drawCircle(Color.White, 3.5.dp.toPx(), position)
    drawCircle(accent, 3.5.dp.toPx(), position, style = Stroke(.6.dp.toPx()))
}
