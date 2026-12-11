package dev.mjwatch.designsystem

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.mjwatch.core.Config
import dev.mjwatch.core.Release
import dev.mjwatch.core.ReleaseSpeed
import dev.mjwatch.core.appText
import kotlinx.coroutines.CancellationException

internal class ReleaseSpeedCheck(candidates: List<Release>) {
    val pending = mutableStateListOf<Release>().apply { addAll(candidates) }
    val results = mutableStateMapOf<Release, ReleaseSpeed>()

    fun recommended(releases: List<Release>): Release? {
        if (pending.isNotEmpty()) return null
        return releases.asSequence().mapNotNull { release ->
            results[release]?.takeIf { it.headroom >= 1 }?.let { release to it.headroom }
        }.maxByOrNull { it.second }?.first
    }
}

@Composable internal fun rememberReleaseSpeedCheck(
    model: WatchModel, config: Config, listKey: Any?, releases: List<Release>, enabled: Boolean, runtimeMinutes: Int? = null,
    season: Int? = null, episode: Int? = null,
): ReleaseSpeedCheck {
    val candidates = remember(releases, enabled, config.demo) {
        if (!enabled || config.demo) emptyList() else releases.asSequence()
            .distinctBy { it.hash?.lowercase() ?: it.magnet ?: it.id }.take(3).toList()
    }
    val check = remember(config, listKey, candidates, runtimeMinutes, season, episode) { ReleaseSpeedCheck(candidates) }
    LaunchedEffect(check) {
        if (candidates.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        try {
            val probe = model.releaseSpeedProbe(config)
            for (release in candidates) {
                try {
                    probe.measure(release, runtimeMinutes, season, episode)?.let { check.results[release] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // An unavailable release should not prevent checking the next one.
                } finally {
                    check.pending.remove(release)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            check.pending.clear()
        }
    }
    return check
}

@Composable internal fun ReleaseSpeedBadge(speed: ReleaseSpeed?) {
    if (speed == null) {
        Badge("", onCard = true, icon = Icons.Outlined.Speed, loading = true,
            spokenLabel = appText(R.string.watch_measuring_release_speed))
        return
    }
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val (label, ink) = when {
        speed.headroom < 1 -> R.string.watch_release_speed_poor to if (dark) Color(0xFFFFB4AB) else Color(0xFF8C1D18)
        speed.headroom < 1.5 -> R.string.watch_release_speed_fair to if (dark) Color(0xFFF1C879) else Color(0xFF684A00)
        else -> R.string.watch_release_speed_good to if (dark) Color(0xFF87DCA0) else Color(0xFF175B30)
    }
    val rate = appText(R.string.watch_release_speed_mbps, speed.bytesPerSecond * 8 / 1_000_000)
    Badge(rate, onCard = true, icon = Icons.Outlined.Speed, contentColor = ink,
        spokenLabel = appText(R.string.watch_release_speed_accessibility, rate, appText(label)))
}
