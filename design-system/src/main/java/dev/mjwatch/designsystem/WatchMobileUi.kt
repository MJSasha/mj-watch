package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

internal val LocalWatchMobileUi = staticCompositionLocalOf<WatchMobileUi?> { null }

interface WatchMobileUi {
    @Composable
    fun destinationSwipe(initialPage: String): WatchDestinationGesture

    @Composable
    fun boundedPane(maxWidth: Dp, content: @Composable () -> Unit)

    fun loadingResize(): Modifier

    @Composable
    fun skeleton(label: String, modifier: Modifier, gap: Dp, content: @Composable ColumnScope.() -> Unit)

    @Composable
    fun skeletonBlock(modifier: Modifier, shape: Shape, highlight: Boolean)
}

interface WatchDestinationGesture {
    val previewDestination: String?
    fun arrivedBySwipe(page: String): Boolean

    @Composable
    fun motion(page: String, background: Color): Modifier

    @Composable
    fun input(
        page: String,
        activeDestination: String,
        destinationIds: List<String>,
        direction: LayoutDirection,
        systemGestures: WindowInsets,
        onNavigate: (String) -> Unit,
    ): Modifier
}
