@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.mjwatch.playback

import dev.mjwatch.core.appText
import dev.mjwatch.core.appTextOr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.TorrentPlaybackStats
import kotlin.math.roundToInt

internal data class PlaybackLoadingMetrics(
    val torrent:TorrentPlaybackStats?,
    val streamBytesPerSecond:Double?,
    val trackerSeeders:Int?,
    val streamBytesReceived:Long,
)

internal data class PlaybackStatus(
    val title:String,
    val message:String="",
    val loading:Boolean=false,
    val retry:Boolean=false,
    val compact:Boolean=false,
    val audioRecovery:Boolean=false,
    val diagnostic:String="",
    val openExternalVideo: (() -> Unit)? = null,
    val openOtherSources: (() -> Unit)? = null,
    val sourceEpisode: String? = null,
)

internal fun bufferingStatus(firstFrame: Boolean, elapsedMs: Long = 0): PlaybackStatus = PlaybackStatus(
    title = if (firstFrame) appTextOr(R.string.player_buffering, "Буферизация")
        else appTextOr(R.string.player_preparing_video, "Готовим видео"),
    message = if (elapsedMs >= 30_000) appTextOr(R.string.player_loading_delayed, "Загрузка занимает больше времени") else "",
    loading = true,
    compact = firstFrame,
)

internal fun playbackFailureStatus(code:Int?,mime:String?=null,details:String="",offline:Boolean=false):PlaybackStatus {
    val audio=mime?.startsWith("audio/")==true
    val video=mime?.startsWith("video/")==true
    val audioRecovery=code in 5000..5999 || (audio && code in 4000..4999)
    val track=if(audio) appTextOr(R.string.player_audio_track, "Аудиодорожка") else if(video) appTextOr(R.string.player_video_track, "Видеодорожка") else appTextOr(R.string.player_track, "Дорожка")
    val (title,message)=when(code) {
        3001,3003 -> appTextOr(R.string.player_container_read_failed, "Не удалось прочитать контейнер") to appTextOr(R.string.player_try_different_release_for_video, "Попробуйте другую раздачу этого видео.")
        4001,4002 -> appTextOr(R.string.player_decoder_start_failed, "Не удалось запустить декодер") to appTextOr(R.string.player_decoders_unavailable, "Доступные декодеры не удалось запустить. Попробуйте другую раздачу.")
        4004,4005 -> appTextOr(R.string.player_unsupported_track, "$track не поддерживается", track) to if(audio) appTextOr(R.string.player_use_different_audio_track, "Выберите раздачу с другой аудиодорожкой.") else appTextOr(R.string.player_use_different_video_codec, "Выберите раздачу с другим кодеком или меньшим разрешением.")
        in 4000..4999 -> appTextOr(R.string.player_decoding_error, "Ошибка декодирования") to appTextOr(R.string.player_try_different_release, "Попробуйте другую раздачу.")
        in 5000..5999 -> appTextOr(R.string.player_audio_output_failed, "Не удалось вывести звук") to appTextOr(R.string.player_check_audio_output, "Проверьте настройки вывода звука или выберите другую аудиодорожку.")
        else -> appTextOr(R.string.player_video_unavailable, "Видео недоступно") to appTextOr(R.string.player_stream_recovery_failed, "Не удалось восстановить поток. Повторите попытку или проверьте сервер.")
    }
    val diagnostic=listOfNotNull(code?.let {appTextOr(R.string.player_error_code, "Код: $it", it)},mime,details.takeIf {it.isNotBlank()}).joinToString(" · ")
    val guidance=when {
        audioRecovery -> appTextOr(R.string.player_choose_or_disable_audio_track, "Откройте аудиодорожки и выберите другую дорожку или отключите звук.")
        offline -> appTextOr(R.string.player_use_different_download, "Попробуйте другую загрузку.")
        else -> message
    }
    return PlaybackStatus(title,guidance,
        retry=code==null||code !in 4000..5999,audioRecovery=audioRecovery,diagnostic=diagnostic)
}

@Composable
internal fun PlaybackStatusOverlay(
    status: PlaybackStatus,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    focusAction: Boolean = false,
    active: Boolean = true,
    metrics: PlaybackLoadingMetrics? = null,
    progress: StartupLoadingProgress? = null,
    onAudioRecovery: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    var detailsOpen by remember(status) { mutableStateOf(false) }
    var restoreDetailsFocus by remember(status) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focusAction, active, status, windowFocused, detailsOpen) {
        if (focusAction && active && !status.loading && !detailsOpen && windowFocused) {
            if (restoreDetailsFocus) {
                // The details button is already attached. A delayed request here
                // can override the first D-pad movement after the dialog closes.
                detailsFocus.requestFocus()
                restoreDetailsFocus = false
            } else {
                withFrameNanos { }
                focus.requestFocus()
            }
        }
    }
    if (detailsOpen) {
        val closeFocus = remember { FocusRequester() }
        val close = { detailsOpen = false }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(appText(R.string.player_details)) },
            text = { Text(status.diagnostic, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                val dialogFocused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(dialogFocused) {
                    if (focusAction && dialogFocused) {
                        withFrameNanos { }
                        closeFocus.requestFocus()
                    }
                }
                TextButton(onClick = close, modifier = Modifier.focusRequester(closeFocus).playerFocus()) { Text(appText(R.string.player_close)) }
            },
        )
    }

    val foreground = Color(0xFFF4F4F3)
    val muted = Color(0xFFC3C3C5)
    if (status.sourceEpisode != null && status.openOtherSources != null && !focusAction) {
        Column(
            modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 16.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("playback-status").semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            if (status.sourceEpisode.isNotBlank()) Text(status.sourceEpisode, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(status.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(status.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (active) {
                if (status.retry) Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(appText(R.string.player_retry))
                }
                TextButton(onClick = status.openOtherSources, modifier = Modifier.fillMaxWidth()) {
                    Text(appText(R.string.player_other_sources))
                }
                TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    Text(appText(R.string.player_close))
                }
            }
        }
        return
    }
    val tag = if (status.compact) "playback-buffering" else "playback-status"
    BoxWithConstraints(modifier.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        val available = maxWidth / LocalDensity.current.fontScale
        val torrent = metrics?.torrent
        val metricsAvailable = status.loading && metrics != null
        val showStatus = !metricsAvailable || status.compact || status.message.isNotBlank()
        val serverSpeed = torrent?.downloadBytesPerSecond
        val streamSpeed = metrics?.streamBytesPerSecond
        val receivedBytes = metrics?.streamBytesReceived?.takeIf { it > 0 }
        val cachedBytes = torrent?.cachedBytes?.takeIf { it > 0 }
        val context = LocalContext.current
        val transferred = when {
            receivedBytes != null -> appText(R.string.player_bytes_received, android.text.format.Formatter.formatShortFileSize(context, receivedBytes))
            cachedBytes != null -> appText(R.string.player_bytes_cached, android.text.format.Formatter.formatShortFileSize(context, cachedBytes))
            else -> null
        }
        val speed = when {
            serverSpeed != null -> formatSpeed(serverSpeed, R.string.player_server_speed, R.string.player_server_speed_decimal)
            streamSpeed != null -> formatSpeed(streamSpeed, R.string.player_stream_speed, R.string.player_stream_speed_decimal)
            else -> appText(R.string.player_speed_unavailable)
        }
        val connectedSeeders = torrent?.connectedSeeders
        val trackerSeeders = metrics?.trackerSeeders
        val seeders = when {
            connectedSeeders != null -> appText(R.string.player_seeders, connectedSeeders)
            trackerSeeders != null -> appText(R.string.player_tracker_seeders, trackerSeeders)
            else -> appText(R.string.player_seeders_unavailable)
        }
        val peers = torrent?.activePeers
        val totalPeers = torrent?.totalPeers
        FlowRow(
            Modifier.widthIn(max = 760.dp).testTag(tag)
                .background(Color(0xDE202020), if (status.loading) CircleShape else RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = if (status.loading) 9.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (status.loading) {
                if (showStatus || progress != null || transferred == null) Row(
                    Modifier.heightIn(min = 18.dp).semantics {
                        if (!metricsAvailable && progress == null) liveRegion = LiveRegionMode.Polite
                        else stateDescription = status.title
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showStatus) Text(status.title, color = foreground, style = MaterialTheme.typography.bodyMedium)
                    if (status.compact) LinearProgressIndicator(
                        Modifier.width(34.dp).height(3.dp), color = foreground, trackColor = Color.DarkGray,
                    )
                    if (progress == null) {
                        if (!showStatus && transferred == null) Text(appText(R.string.player_waiting_for_data), color = foreground,
                            style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text("≈${(progress.fraction * 100f).roundToInt()}%", color = foreground,
                            fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        progress.remainingSeconds?.let { seconds ->
                            Text(appText(R.string.player_loading_eta, seconds), color = foreground,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (metricsAvailable) {
                    if (transferred != null) Text(transferred, color = foreground, style = MaterialTheme.typography.bodyMedium)
                    Text(speed, color = foreground, style = MaterialTheme.typography.bodyMedium)
                    Text(seeders, color = muted, style = MaterialTheme.typography.bodyMedium)
                    if (peers != null && totalPeers != null && available >= 405.dp) {
                        Text("$peers / $totalPeers", color = muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (status.message.isNotBlank() && available >= 570.dp) {
                    Text(status.message, color = muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            } else {
                Row(
                    Modifier.heightIn(min = 36.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(17.dp), tint = muted)
                    Column {
                        Text(status.title, color = foreground, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold)
                        if (status.message.isNotBlank()) Text(status.message, color = muted,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (!status.loading && active) {
                val actionColors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = foreground)
                if (status.retry) TextButton(onClick = onRetry, colors = actionColors,
                    modifier = Modifier.focusRequester(focus).playerFocus()) { Text(appText(R.string.player_retry)) }
                if (status.audioRecovery) TextButton(onClick = onAudioRecovery, colors = actionColors,
                    modifier = Modifier.focusRequester(focus).playerFocus()) { Text(appText(R.string.player_audio_tracks)) }
                status.openExternalVideo?.let { open ->
                    TextButton(onClick = open, colors = actionColors,
                        modifier = Modifier.focusRequester(focus).playerFocus()) { Text(appText(R.string.player_open_external_video)) }
                }
                val otherSources = status.openOtherSources
                TextButton(onClick = otherSources ?: onBack, colors = actionColors,
                    modifier = (if (status.retry || status.audioRecovery || status.openExternalVideo != null) Modifier
                        else Modifier.focusRequester(focus)).playerFocus()) {
                    Text(appText(if (otherSources == null) R.string.player_exit else R.string.player_other_sources))
                }
                if (status.diagnostic.isNotBlank()) {
                    TextButton(onClick = {
                        restoreDetailsFocus = focusAction
                        detailsOpen = true
                    }, colors = actionColors, modifier = Modifier.focusRequester(detailsFocus).playerFocus()) {
                        Text(appText(R.string.player_details))
                    }
                }
            }
        }
    }
}

private fun formatSpeed(bytesPerSecond: Double, wholeSpeedId: Int, decimalSpeedId: Int): String {
    val mbit = bytesPerSecond * 8.0 / 1_000_000
    return if (mbit >= 10 || mbit == 0.0) appText(wholeSpeedId, mbit.roundToInt())
        else appText(decimalSpeedId, mbit)
}
