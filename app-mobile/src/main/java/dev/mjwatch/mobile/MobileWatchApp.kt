package dev.mjwatch.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import dev.mjbase.ui.MjBottomNavigation
import dev.mjbase.ui.MjBoundedPane
import dev.mjbase.ui.MjDestination
import dev.mjbase.ui.MjDestinationSwipeState
import dev.mjbase.ui.MjPreferenceCard
import dev.mjbase.ui.MjPreferenceDivider
import dev.mjbase.ui.MjPreferenceLink
import dev.mjbase.ui.MjPreferenceToggle
import dev.mjbase.ui.MjSkeleton
import dev.mjbase.ui.MjSkeletonBlock
import dev.mjbase.ui.MjStartupArtwork
import dev.mjbase.ui.MjStartupBanner
import dev.mjbase.ui.mjLoadingResize
import dev.mjbase.ui.rememberMjDestinationSwipeState
import dev.mjwatch.core.appText
import dev.mjwatch.designsystem.R as WatchResources
import dev.mjwatch.designsystem.WatchApp
import dev.mjwatch.designsystem.WatchDestinationGesture
import dev.mjwatch.designsystem.WatchMobileUi
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.designsystem.WatchPreferences

@Composable
internal fun MobileWatchApp(
    model: WatchModel,
    scanQr: (() -> Unit)? = null,
    animateStartup: Boolean = false,
    startupWindowReady: Boolean = true,
) {
    WatchApp(
        model = model,
        tv = false,
        scanQr = scanQr,
        animateStartup = animateStartup,
        startupWindowReady = startupWindowReady,
        preferences = MobilePreferences,
        mobileUi = BaseMobileUi,
        bottomNavigation = { destinations, active, swipeTarget, visible, onSelect ->
            MjBottomNavigation(
                destinations = destinations.map { MjDestination(it.id, it.title, it.icon) },
                active = active,
                onSelect = onSelect,
                swipeTarget = swipeTarget,
                visible = visible,
            )
        },
        startup = { waiting, animateMark, windowReady, onDarkBackdropChanged ->
            MobileStartupBanner(waiting, animateMark, windowReady, onDarkBackdropChanged)
        },
    )
}

private object BaseMobileUi : WatchMobileUi {
    @Composable
    override fun destinationSwipe(initialPage: String): WatchDestinationGesture {
        val state = rememberMjDestinationSwipeState(initialPage)
        return remember(state) { BaseDestinationGesture(state) }
    }

    @Composable
    override fun boundedPane(maxWidth: Dp, content: @Composable () -> Unit) {
        MjBoundedPane(Modifier.fillMaxSize(), maxWidth) {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }

    override fun loadingResize(): Modifier = Modifier.mjLoadingResize()

    @Composable
    override fun skeleton(
        label: String, modifier: Modifier, gap: Dp, content: @Composable ColumnScope.() -> Unit,
    ) {
        MjSkeleton(label, modifier, gap, content)
    }

    @Composable
    override fun skeletonBlock(modifier: Modifier, shape: Shape, highlight: Boolean) {
        MjSkeletonBlock(modifier, shape, highlight)
    }
}

private class BaseDestinationGesture(private val state: MjDestinationSwipeState) : WatchDestinationGesture {
    override val previewDestination get() = state.previewDestination

    override fun arrivedBySwipe(page: String): Boolean = state.arrivedBySwipe(page)

    @Composable
    override fun motion(page: String, background: Color): Modifier = state.motion(page, background)

    @Composable
    override fun input(
        page: String,
        activeDestination: String,
        destinationIds: List<String>,
        direction: LayoutDirection,
        systemGestures: WindowInsets,
        onNavigate: (String) -> Unit,
    ): Modifier = state.input(page, activeDestination, destinationIds, direction, systemGestures, onNavigate)
}

private object MobilePreferences : WatchPreferences {
    @Composable
    override fun Card(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
        MjPreferenceCard(title, icon, content = content)
    }

    @Composable
    override fun Link(icon: ImageVector, title: String, value: String?, expanded: Boolean?, onClick: () -> Unit) {
        val trailing = when (expanded) {
            true -> Icons.Outlined.ExpandLess
            false -> Icons.Outlined.ExpandMore
            null -> Icons.AutoMirrored.Outlined.KeyboardArrowRight
        }
        MjPreferenceLink(title, value, icon, onClick, trailingIcon = trailing)
    }

    @Composable
    override fun Toggle(
        title: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
        modifier: Modifier,
        description: String?,
        icon: ImageVector?,
    ) {
        MjPreferenceToggle(title, checked, onCheckedChange, modifier, value = description, icon = icon)
    }

    @Composable
    override fun Divider() {
        MjPreferenceDivider()
    }
}

@Composable
internal fun MobileStartupBanner(
    waiting: Boolean,
    animateMark: Boolean,
    windowReady: Boolean,
    onDarkBackdropChanged: (Boolean) -> Unit,
) {
    MjStartupBanner(
        artwork = MjStartupArtwork(
            rearLayer = WatchResources.drawable.startup_rear,
            frontLayer = WatchResources.drawable.startup_front,
            wordmarkLayer = WatchResources.drawable.startup_brand,
            background = colorResource(WatchResources.color.mj_icon_background),
            rearAccent = Color(0xFF3BDA71),
            frontAccent = Color(0xFF00CED3),
        ),
        waiting = waiting,
        animateMark = animateMark,
        windowReady = windowReady,
        loadingDescription = appText(WatchResources.string.watch_starting_mjwatch),
        onDarkBackdropChanged = onDarkBackdropChanged,
    )
}
