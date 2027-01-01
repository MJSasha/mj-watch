package dev.mjwatch.designsystem

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.appText
import dev.mjwatch.core.historyEnabled
import dev.mjwatch.core.seasonPoster
import dev.mjwatch.playback.PlaybackBackground

@Composable
internal fun PreparingScreen(s: WatchState, model: WatchModel, tv: Boolean) {
    val colors = MaterialTheme.colorScheme
    val primaryFocus = remember { FocusRequester() }
    val canRetry = !s.busy && model.canStartPlayback
    LaunchedEffect(tv, s.busy, canRetry) {
        if (tv) {
            withFrameNanos { }
            primaryFocus.requestFocus()
        }
    }
    val selected = s.selectedMetadata
    val title = selected?.title ?: s.selected?.displayTitle().orEmpty()
    var artwork by remember(selected, s.config) { mutableStateOf(selected) }
    LaunchedEffect(selected, s.config) {
        if (s.config.historyEnabled && selected != null && selected.id.startsWith("tmdb:") &&
            (selected.backdrop.isNullOrBlank() || selected.kind == "tv" && selected.seasonPosters.isEmpty())) {
            artwork = model.playbackArtwork(selected, s.config)
        }
    }
    val backdrop = artwork?.backdrop ?: selected?.backdrop
    val poster = artwork?.poster ?: selected?.poster
    val seasonPoster = remember(artwork, selected, s.resumePath, s.releaseSeason) {
        artwork?.seasonPoster(s.resumePath, s.releaseSeason) ?: selected?.seasonPoster(s.resumePath, s.releaseSeason)
    }
    val inset = if (tv) 44.dp else 24.dp
    Box(Modifier.fillMaxSize().testTag("playback-preparation").background(colors.background), contentAlignment = Alignment.Center) {
        if (s.config.demo || s.config.historyEnabled && (backdrop != null || seasonPoster != null || poster != null)) {
            if (s.config.demo) {
                Artwork(selected, s.config, Modifier.matchParentSize(), backdrop = true, demo = true)
            } else {
                PlaybackBackground(LocalImages.current, backdrop, seasonPoster, poster, Modifier.matchParentSize())
            }
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(colors.background.copy(alpha = .16f), colors.background.copy(alpha = .82f), colors.background)
            )))
        }
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                if (s.busy) {
                    CircularProgressIndicator(Modifier.matchParentSize(), color = colors.primary,
                        trackColor = colors.outlineVariant.copy(alpha = .55f), strokeWidth = 3.dp)
                }
                Surface(shape = CircleShape, color = colors.primaryContainer, modifier = Modifier.size(80.dp)) {
                    Crossfade(s.preparation to s.busy, animationSpec = tween(240), label = "Playback stage") { (phase, running) ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                if (!running) Icons.Outlined.CloudOff else when (phase) {
                                    PlaybackPreparation.Finding -> Icons.Outlined.Search
                                    PlaybackPreparation.Choosing -> Icons.Outlined.Tune
                                    PlaybackPreparation.Connecting -> if (s.downloadSelection) Icons.Outlined.FileDownload else Icons.Outlined.PlayArrow
                                }, contentDescription = null, modifier = Modifier.size(36.dp),
                                tint = colors.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            Crossfade(s.preparation to s.busy, animationSpec = tween(240), label = "Playback message") { (phase, running) ->
                Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val headline = if (!running && model.animePreparation) R.string.watch_anime_unavailable
                    else if (!running) R.string.watch_auto_try_again else when (phase) {
                        PlaybackPreparation.Finding -> R.string.watch_auto_finding
                        PlaybackPreparation.Choosing -> R.string.watch_auto_choosing
                        PlaybackPreparation.Connecting -> if (s.downloadSelection) R.string.watch_preparing_file_list else R.string.watch_auto_connecting
                    }
                    val body = if (!running) s.message else if (s.downloadSelection && phase == PlaybackPreparation.Connecting) "" else appText(when (phase) {
                        PlaybackPreparation.Finding -> R.string.watch_auto_finding_hint
                        PlaybackPreparation.Choosing -> R.string.watch_auto_choosing_hint
                        PlaybackPreparation.Connecting -> R.string.watch_auto_connecting_hint
                    })
                    Text(appText(headline), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    if (body.isNotBlank() && body != appText(headline))
                        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            if (s.busy && model.isAutomaticPreparation) Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaybackPreparation.entries.forEach { phase ->
                    val width by animateDpAsState(if (phase == s.preparation) 28.dp else 9.dp, label = "Step width")
                    val color by animateColorAsState(
                        if (phase <= s.preparation) colors.primary else colors.outlineVariant, label = "Step color",
                    )
                    Box(Modifier.width(width).height(5.dp).background(color, RoundedCornerShape(4.dp)))
                }
            }
            if (canRetry) Action(appText(R.string.watch_retry), tv, Modifier.focusRequester(primaryFocus)) { model.retryPreparation() }
            if (canRetry && model.animePreparation) {
                Action(appText(R.string.watch_alternate_sources), tv, secondary = true) { model.otherAnimeSources() }
            }
            if (canRetry && s.downloadSelection && s.releaseSeason == null && s.selectedMetadata != null) {
                Action(appText(R.string.watch_choose_release), false, secondary = true) { model.findMovieDownloadReleases() }
            }
            Action(appText(if (s.busy) R.string.watch_cancel else R.string.watch_back), tv,
                if (canRetry) Modifier else Modifier.focusRequester(primaryFocus), secondary = true) { model.back() }
        }
    }
}
