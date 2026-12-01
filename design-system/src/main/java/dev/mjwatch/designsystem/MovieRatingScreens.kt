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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.Config
import dev.mjwatch.core.DemoReleases
import dev.mjwatch.core.MovieRating
import dev.mjwatch.core.MovieRatings
import dev.mjwatch.core.movieRatingScope
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun rememberMovieRatings(config: Config): State<Result<List<MovieRating>>?> {
    val context = LocalContext.current
    val ratings = remember(context) { MovieRatings(context) }
    return key(config.movieRatingScope) {
        remember(ratings) {
            ratings.observe(config).map { Result.success(it) }
                .catch { if (it is IOException) emit(Result.failure(it)) else throw it }
        }.collectAsState(initial = null)
    }
}

@Composable
internal fun MovieTop(config: Config, model: WatchModel, tv: Boolean, restoreId: String?, onOpen: (String) -> Unit) {
    val result by rememberMovieRatings(config)
    val movies = result?.getOrNull().orEmpty()
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(restoreId, movies.isNotEmpty()) {
        if (tv && restoreId != null) {
            val index = movies.indexOfFirst { it.movie.id == restoreId }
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
            movies.isEmpty() -> item {
                Empty("Мой топ пока пуст", "Оцените фильм, чтобы он появился здесь", tv, "Найти фильм") {
                    model.page("search")
                }
            }
        }
        items(movies, key = { it.movie.id }) { rating ->
            MovieTopCard(
                rating, config, model, tv,
                modifier = if (rating.movie.id == restoreId) Modifier.focusRequester(focus) else Modifier,
                onOpen = onOpen,
            )
        }
    }
}

@Composable
internal fun MovieTopCard(
    rating: MovieRating, config: Config, model: WatchModel, tv: Boolean,
    modifier: Modifier = Modifier, compact: Boolean = false, onOpen: (String) -> Unit = {},
) {
    val movie = rating.movie
    val demo = movie.id == "demo:orbit"
    NativeCard(tv, modifier.fillMaxWidth(), outlined = true, onClick = {
        onOpen(movie.id)
        if (demo) model.open(DemoReleases.items.first { it.id == movie.id }, metadata = null)
        else model.metadata(movie, cache = false)
    }) {
        Row(
            Modifier.fillMaxWidth().then(if (compact) Modifier.padding(end = 12.dp) else Modifier.padding(12.dp)),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(movie, config, Modifier.size(width = if (tv) 64.dp else 48.dp,
                height = if (tv) 96.dp else 72.dp)
                .then(if (compact) Modifier else Modifier.clip(MaterialTheme.shapes.small)), demo = demo)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(movie.title,
                    style = if (compact) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                movie.year?.let { Text(it.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text("${rating.score}/10", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun MovieRatingSettings(tv: Boolean) {
    val context = LocalContext.current
    val ratings = remember(context) { MovieRatings(context) }
    val scope = rememberCoroutineScope()
    val enabled by remember(ratings) {
        ratings.promptEnabled.catch { if (it is IOException) emit(true) else throw it }
    }.collectAsState(initial = true)
    var error by remember { mutableStateOf(false) }
    SettingsCard("Общие", Icons.Outlined.StarBorder, tv) {
        SettingsToggle("Предлагать оценить фильм после просмотра", enabled, { value ->
            scope.launch {
                try {
                    ratings.setPromptEnabled(value)
                    error = false
                } catch (_: IOException) {
                    error = true
                }
            }
        })
        if (error) OperationMessage("Не удалось сохранить настройку", error = true)
    }
}
