@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.mjwatch.designsystem

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

// Home keeps whole shelves, including their headings, in view.
private object HomeBringIntoView : BringIntoViewSpec {
    override fun calculateScrollDistance(offset:Float,size:Float,containerSize:Float)=0f
}

@Composable internal fun TvHomeShelves(
    rows:List<String>,focus:FocusRequester,modifier:Modifier=Modifier,
    content:@Composable (String)->Unit
) {
    val scroll=rememberScrollState()
    val heights=remember {mutableStateMapOf<String,Int>()}
    var viewport by remember {mutableIntStateOf(0)}
    var active by remember {mutableStateOf<String?>(null)}
    val density=LocalDensity.current
    val top=with(density) {16.dp.roundToPx()}
    val gap=with(density) {tvUnit(32f).roundToPx()}
    val offsets=rows.runningFold(top) {offset,row->offset+(heights[row]?:0)+gap}.dropLast(1)
    val index=rows.indexOf(active)
    val activeTop = offsets.getOrNull(index)
    val activeHeight = heights[active]
    LaunchedEffect(activeTop, activeHeight, viewport) {
        if (activeTop == null || activeHeight == null || viewport <= 0) return@LaunchedEffect
        withFrameNanos {}
        val current = scroll.value
        val minimum = activeTop + activeHeight.coerceAtMost(viewport) - viewport
        val target = current.coerceIn(minimum, activeTop).coerceAtLeast(0)
        if (target != current) scroll.scrollTo(target)
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides HomeBringIntoView) {
        Column(modifier.fillMaxSize().testTag("home-list").onSizeChanged {viewport=it.height}
            .clipToBounds().verticalScroll(scroll).focusRequester(focus).focusGroup()
            .padding(top=16.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(tvUnit(32f))) {
            rows.forEach {row->key(row) {
                Column(Modifier.fillMaxWidth().testTag("home-shelf-$row")
                    .onSizeChanged {heights[row]=it.height}
                    .onFocusChanged {
                        if (it.hasFocus) active = row
                        else if (active == row) active = null
                    }.focusGroup(),
                    verticalArrangement=Arrangement.spacedBy(8.dp)) {content(row)}
            }}
        }
    }
}
