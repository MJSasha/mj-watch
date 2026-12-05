package dev.mjwatch.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import dev.mjwatch.core.appText
import dev.mjwatch.playback.videoBackdropPreviewColors

@Composable
internal fun VideoBackdropPreview(enabled: Boolean, brightness: Int, transitionMs: Int) {
    val image = ImageBitmap.imageResource(R.drawable.backdrop_preview)
    val (top, bottom) = remember(image) { videoBackdropPreviewColors(image.asAndroidBitmap()) }
    val intensity by animateFloatAsState(if (enabled) brightness / 100f else 0f, tween(transitionMs), label = "Backdrop preview")
    val imageRatio = image.width.toFloat() / image.height
    val frameRatio = 16f / 9f

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(appText(R.string.watch_backdrop_preview), style = MaterialTheme.typography.titleMedium)
        Box(Modifier.fillMaxWidth().aspectRatio(frameRatio).clip(MaterialTheme.shapes.large)
            .background(Color.Black).testTag("video-backdrop-preview")) {
            Canvas(Modifier.matchParentSize()) {
                val bandHeight = size.height * (1f - frameRatio / imageRatio) / 2f
                val bandSize = Size(size.width, bandHeight)
                val amount = intensity
                val topColors = top.map { Color(ColorUtils.blendARGB(android.graphics.Color.BLACK, it, amount)) }
                val bottomColors = bottom.map { Color(ColorUtils.blendARGB(android.graphics.Color.BLACK, it, amount)) }
                drawRect(Brush.horizontalGradient(topColors), size = bandSize)
                drawRect(Brush.horizontalGradient(bottomColors), topLeft = Offset(0f, size.height - bandHeight), size = bandSize)
            }
            Image(image, contentDescription = null, Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(imageRatio))
        }
    }
}
