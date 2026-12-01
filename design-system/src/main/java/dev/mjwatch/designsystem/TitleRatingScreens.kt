package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.Config
import dev.mjwatch.core.DemoReleases
import dev.mjwatch.core.TitleRating
import dev.mjwatch.core.TitleRatings
import dev.mjwatch.core.titleRatingScope
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun rememberTitleRatings(config: Config, ratings: TitleRatings): State<Result<List<TitleRating>>?> {
    return key(config.titleRatingScope) {
        remember(ratings) {
            ratings.observe(config).map { Result.success(it) }
                .catch { emit(Result.failure(it)) }
        }.collectAsState(initial = null)
    }
}

@Composable
internal fun PersonalTop(config: Config, model: WatchModel, tv: Boolean, restoreId: String?, onOpen: (String) -> Unit) {
    val result by rememberTitleRatings(config, model.titleRatings)
    val titles = result?.getOrNull().orEmpty()
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(restoreId, titles.isNotEmpty()) {
        if (tv && restoreId != null) {
            val index = titles.indexOfFirst { it.title.id == restoreId }
            if (index >= 0) {
                listState.scrollToItem(index)
                withFrameNanos {}
                focus.requestFocus()
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.testTag("movie-top"),
        contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + LocalFloatingNavigationClearance.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            result == null -> item { LoadingIndicator("Загружаем оценки…") }
            result?.isFailure == true -> item { OperationMessage("Не удалось загрузить оценки", error = true) }
            titles.isEmpty() -> item {
                Empty("Мой топ пока пуст", "Здесь появятся фильмы и сериалы, которые вы оценили", tv, "Открыть поиск") {
                    model.page("search")
                }
            }
        }
        items(titles, key = { it.title.id }) { rating ->
            RatedTitleCard(
                rating, config, model, tv,
                modifier = if (rating.title.id == restoreId) Modifier.focusRequester(focus) else Modifier,
                onOpen = onOpen,
            )
        }
    }
}

@Composable
internal fun RatedTitleCard(
    rating: TitleRating, config: Config, model: WatchModel, tv: Boolean,
    modifier: Modifier = Modifier, compact: Boolean = false, restoreFocus: Boolean = false, onOpen: (String) -> Unit = {},
) {
    val title = rating.title
    val demo = DemoReleases.items.firstOrNull { it.id == title.id }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (restoreFocus) { withFrameNanos {}; focus.requestFocus() } }
    NativeCard(tv, modifier.fillMaxWidth().then(if(restoreFocus) Modifier.focusRequester(focus) else Modifier)
        .testTag("rated-${title.id}"), outlined = true, onClick = {
        onOpen(title.id)
        if (demo != null) model.open(demo, metadata = null)
        else model.metadata(title, cache = false)
    }) {
        Row(
            Modifier.fillMaxWidth().then(if (compact) Modifier.padding(end = 12.dp) else Modifier.padding(12.dp)),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(title, config, Modifier.size(width = if (tv) 64.dp else 48.dp,
                height = if (tv) 96.dp else 72.dp)
                .then(if (compact) Modifier else Modifier.clip(MaterialTheme.shapes.small)), demo = demo != null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title.title,
                    style = if (compact && !tv) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                val subtitle = listOfNotNull(title.year?.toString(), "Сериал".takeIf { title.kind == "tv" })
                if (subtitle.isNotEmpty()) Text(subtitle.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("${rating.score}/10", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun MovieRatingToggle(tv: Boolean, ratings: TitleRatings) {
    val scope = rememberCoroutineScope()
    val enabled by remember(ratings) {
        ratings.promptEnabled.catch { if (it is IOException) emit(true) else throw it }
    }.collectAsState(initial = true)
    var error by remember { mutableStateOf(false) }
    SettingsToggle(
        label = "Оценка фильма",
        checked = enabled,
        onCheckedChange = { value ->
            scope.launch {
                try {
                    ratings.setPromptEnabled(value)
                    error = false
                } catch (_: IOException) {
                    error = true
                }
            }
        },
        description = "Предлагать после просмотра",
        icon = Icons.Outlined.StarBorder,
        contentPadding = if (tv) PaddingValues(16.dp) else PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    )
    if (error) OperationMessage("Не удалось сохранить настройку", error = true)
}
