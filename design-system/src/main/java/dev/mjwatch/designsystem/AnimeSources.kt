package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.AnimeSource
import dev.mjwatch.core.Config
import dev.mjwatch.core.Metadata
import dev.mjwatch.core.appQuantityText
import dev.mjwatch.core.appText
import dev.mjwatch.core.canCheckAnimetka

@Composable
internal fun rememberAnimeSource(
    model: WatchModel,
    item: Metadata?,
    config: Config,
    season: Int?,
    episode: Int?,
): AnimeSource? {
    if (item == null || config.demo || !item.canCheckAnimetka()) return null
    val number = if (item.kind == "tv") season ?: return null else 1
    val index = if (item.kind == "tv") episode else 1
    var source by remember(model, item.id, config, number, index) { mutableStateOf<AnimeSource?>(null) }
    LaunchedEffect(model, item.id, config, number, index) {
        source = if (index == null) {
            model.animeSeasons(item, emptyMap())?.singleOrNull { it.season == number }
                ?: model.animeSource(item, number, 1)
        } else model.animeSource(item, number, index)?.takeIf { it.season == number && it.episode == index }
    }
    return source
}

@Composable
internal fun AnimeSourceCard(
    source: AnimeSource,
    series: Boolean,
    tv: Boolean,
    focus: Boolean,
    selected: Boolean,
    menuFocus: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(focus) {
        if (tv && focus) {
            withFrameNanos {}
            requester.requestFocus()
        }
    }
    val navigation = if (tv && menuFocus != FocusRequester.Default) {
        Modifier.focusProperties { left = menuFocus }
    } else Modifier
    val colors = MaterialTheme.colorScheme
    val detailColor = if (selected) colors.onSurface else colors.onSurfaceVariant
    NativeCard(tv, Modifier.fillMaxWidth().focusRequester(requester).then(navigation)
        .onFocusChanged { if (tv && it.isFocused) onFocused() }
        .testTag("external-source-animetka").semantics { this.selected = selected }, selected, selectionBorder = tv, onClick = onClick) {
        val short = !tv && androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp <= 720
        Column(Modifier.fillMaxWidth().padding(horizontal = if (tv) 18.dp else 16.dp, vertical = if (tv) 18.dp else if (short) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    val title = if (series) appText(R.string.watch_anime_season, source.season)
                        else appText(R.string.watch_animetka)
                    Text(title, fontSize = if (tv) 17.sp else 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold,
                        color = if (selected) colors.primary else colors.onSurface)
                    if (series) source.episodeCount?.let { count ->
                        Text(appQuantityText(R.plurals.anime_episode_count, count, count),
                            fontSize = if (tv) 16.sp else 13.sp, lineHeight = 18.sp, color = detailColor)
                    }
                }
                if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = colors.primary)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (source.quality > 0) Badge("${source.quality}p", onCard = true, outlined = true)
                val fontSize = if (tv) 16.sp else 13.sp
                Text(appQuantityText(R.plurals.anime_voice_count, source.voices, source.voices),
                    fontSize = fontSize, lineHeight = 18.sp, color = detailColor)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("·", fontSize = fontSize, color = detailColor)
                    Icon(Icons.Outlined.CloudQueue, null, Modifier.size(14.dp), tint = detailColor)
                    Text(appText(R.string.watch_external_source), fontSize = fontSize, lineHeight = 18.sp, color = detailColor)
                }
            }
        }
    }
}
