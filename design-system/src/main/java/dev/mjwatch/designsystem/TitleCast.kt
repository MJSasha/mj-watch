package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.mjwatch.core.CastMember
import dev.mjwatch.core.Config
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.core.historyEnabled
import dev.mjwatch.core.Metadata
import kotlinx.coroutines.CancellationException

@Composable
internal fun TitleCast(
    title: Metadata,
    config: Config,
    model: WatchModel,
    tv: Boolean,
    inset: Dp,
    header: @Composable () -> Unit,
) = key(title.id, config) {
    var actor by remember { mutableStateOf<CastMember?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val cast = rememberCredits(attempt) { model.cast(title.id, config) }
    val members = cast?.getOrNull().orEmpty()
    val spacing = 12.dp
    val tileWidth = if (tv) tvUnit(168f) else 132.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = ((maxWidth - inset * 2 + spacing) / (tileWidth + spacing)).toInt().coerceAtLeast(1)
        val rows = remember(members, columns) { members.chunked(columns) }
        LazyColumn(
            Modifier.fillMaxSize().then(if (tv) Modifier.focusRestorer() else Modifier).testTag("detail-cast-list"),
            contentPadding = PaddingValues(bottom = 24.dp + LocalFloatingNavigationClearance.current),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            item(key = "detail-header") { header() }
            if (rows.isEmpty()) item(key = "cast-status") {
                val error = cast?.exceptionOrNull()
                val message = if (config.historyEnabled && error is HttpFailure && error.status == 404) {
                    appText(R.string.watch_update_the_mjwatch_server_to_see_the)
                } else {
                    appText(R.string.watch_could_not_load_cast)
                }
                Box(loadingItem().padding(horizontal = inset)) {
                    CreditsStatus(cast, appText(R.string.watch_loading_cast), appText(R.string.watch_cast_is_unavailable),
                        message, tv, columns) { attempt++ }
                }
            }
            items(rows, key = { it.first().id }) { row ->
                Row(loadingItem().fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEach { member ->
                        ActorCard(member, tv, Modifier.weight(1f)) { actor = member }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    actor?.let { member ->
        ActorFilmography(member, config, model, tv, onClose = { actor = null }) {
            actor = null
            if (it.id != title.id) model.metadata(it)
        }
    }
}

@Composable
private fun ActorCard(actor: CastMember, tv: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val card = modifier.testTag("cast-member-${actor.id}")
        .then(if (tv) Modifier.onFocusChanged { focused = it.hasFocus } else Modifier)
    NativeCard(tv, card, onClick = onClick, outlined = !tv) {
        Box(if (tv) Modifier.padding(TvPosterClearance).tvPosterFocus(focused) else Modifier) {
            CinematicArtworkTile(actor.name, actor.character, "cast-portrait-${actor.id}", PosterAspectRatio) { artwork ->
                Box(artwork.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Person, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    actor.profile?.let { profile ->
                        LoadingArtworkImage(profile, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActorFilmography(
    actor: CastMember,
    config: Config,
    model: WatchModel,
    tv: Boolean,
    onClose: () -> Unit,
    onTitle: (Metadata) -> Unit,
) {
    var attempt by remember(actor.id) { mutableIntStateOf(0) }
    val filmography = rememberCredits(attempt) {
        model.actorFilmography(actor.id, config).sortedByDescending { it.year }
    }
    val closeFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(horizontal = 20.dp).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(.8f)
                .testTag("actor-filmography"),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(actor.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                        Text(appText(R.string.watch_filmography), style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)
                        .tvFocusRing(tv, RoundedCornerShape(24.dp))) {
                        Icon(Icons.Outlined.Close, appText(R.string.watch_close_filmography))
                    }
                }
                val titles = filmography?.getOrNull().orEmpty()
                if (titles.isEmpty()) {
                    CreditsStatus(filmography, appText(R.string.watch_loading_filmography), appText(R.string.watch_filmography_is_unavailable),
                        appText(R.string.watch_could_not_load_filmography), tv) { attempt++ }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (tv) 160.dp else 110.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(if (tv) 4.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(titles, key = { it.id }) { title ->
                            MetadataCard(title, config, tv, modifier = Modifier.testTag("filmography-title-${title.id}")) {
                                onTitle(title)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(tv) { if (tv) closeFocus.requestFocus() }
    }
}

@Composable
private fun <T> rememberCredits(attempt: Int, load: suspend () -> List<T>): Result<List<T>>? {
    var result by remember(attempt) { mutableStateOf<Result<List<T>>?>(null) }
    LaunchedEffect(attempt) {
        result = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    return result
}

@Composable
private fun CreditsStatus(
    result: Result<*>?,
    loading: String,
    empty: String,
    error: String,
    tv: Boolean,
    columns: Int = if (tv) 4 else 3,
    retry: () -> Unit,
) {
    when {
        result == null -> MediaSkeleton(loading, columns)
        result.isFailure -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Action(appText(R.string.watch_retry_loading), tv, secondary = true, onClick = retry)
        }
        else -> Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
