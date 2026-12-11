package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.Config
import dev.mjwatch.core.Release
import dev.mjwatch.core.ReleaseSpeed
import dev.mjwatch.core.appText
import kotlinx.coroutines.CancellationException

internal class ReleaseSpeedCheck {
    var candidates by mutableStateOf<List<Release>>(emptyList())
    var checking by mutableStateOf(false)
    var results by mutableStateOf<Map<Release, ReleaseSpeed>?>(null)

    fun recommended(releases: List<Release>): Release? {
        val measurements = results ?: return null
        return releases.asSequence().mapNotNull { release ->
            measurements[release]?.takeIf { it.headroom >= 1 }?.let { release to it.headroom }
        }.maxByOrNull { it.second }?.first
    }
}

@Composable internal fun rememberReleaseSpeedCheck(
    model: WatchModel, config: Config, listKey: Any?, runtimeMinutes: Int? = null,
    season: Int? = null, episode: Int? = null,
): ReleaseSpeedCheck {
    val check = remember(config, listKey, runtimeMinutes, season, episode) { ReleaseSpeedCheck() }
    LaunchedEffect(check, check.checking) {
        if (!check.checking) return@LaunchedEffect
        val measured = mutableMapOf<Release, ReleaseSpeed>()
        try {
            val probe = model.releaseSpeedProbe(config)
            for (release in check.candidates) {
                try {
                    probe.measure(release, runtimeMinutes, season, episode)?.let { measured[release] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // An unavailable release should not prevent checking the next one.
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A connection setup failure is shown like any other unavailable measurement.
        }
        check.results = measured
        check.checking = false
    }
    return check
}

@Composable internal fun ReleaseSpeedControl(check: ReleaseSpeedCheck, candidates: List<Release>, tv: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Action(
            appText(if (check.checking) R.string.watch_cancel_speed_check else R.string.watch_check_release_speed),
            tv, secondary = true, icon = Icons.Outlined.Speed,
        ) {
            if (check.checking) {
                check.checking = false
            } else {
                check.candidates = candidates.distinctBy { it.hash?.lowercase() ?: it.magnet ?: it.id }.take(3)
                check.results = null
                check.checking = true
            }
        }
        val message = when {
            check.checking -> R.string.watch_measuring_release_speed
            check.results?.isEmpty() == true -> R.string.watch_release_speed_unavailable
            else -> null
        }
        if (message != null) Text(
            appText(message),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable internal fun ReleaseSpeedBadge(speed: ReleaseSpeed) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val (label, ink) = when {
        speed.headroom < 1 -> R.string.watch_release_speed_poor to if (dark) Color(0xFFFFB4AB) else Color(0xFF8C1D18)
        speed.headroom < 1.5 -> R.string.watch_release_speed_fair to if (dark) Color(0xFFF1C879) else Color(0xFF684A00)
        else -> R.string.watch_release_speed_good to if (dark) Color(0xFF87DCA0) else Color(0xFF175B30)
    }
    val rate = appText(R.string.watch_release_speed_mbps, speed.bytesPerSecond * 8 / 1_000_000)
    Badge(appText(R.string.watch_release_speed_rating, rate, appText(label)), onCard = true,
        icon = Icons.Outlined.Speed, contentColor = ink)
}
