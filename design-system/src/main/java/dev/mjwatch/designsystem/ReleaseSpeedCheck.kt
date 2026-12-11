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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

private val Release.speedKey get() = hash?.lowercase() ?: magnet ?: id

internal class ReleaseSpeedCheck {
    private val measured = mutableStateMapOf<String, ReleaseSpeed?>()
    var candidates by mutableStateOf(emptyList<Release>())
    var active by mutableStateOf<String?>(null)

    fun next() = candidates.firstOrNull { it.speedKey !in measured }
    fun complete(release: Release, speed: ReleaseSpeed?) { measured[release.speedKey] = speed }
    fun speed(release: Release) = measured[release.speedKey]
    fun pending(release: Release) = release.speedKey == active ||
        (release.speedKey !in measured && candidates.any { it.speedKey == release.speedKey })

    fun recommended(releases: List<Release>): Release? {
        return releases.asSequence().mapNotNull { release ->
            speed(release)?.takeIf { it.headroom >= 1 }?.let { release to it.headroom }
        }.maxByOrNull { it.second }?.first
    }
}

@Composable internal fun rememberReleaseSpeedCheck(
    model: WatchModel, config: Config, listKey: Any?, releases: List<Release>, enabled: Boolean, runtimeMinutes: Int? = null,
    season: Int? = null, episode: Int? = null,
): ReleaseSpeedCheck {
    val candidates = remember(releases, enabled, config.demo) {
        if (!enabled || config.demo) emptyList() else releases.asSequence()
            .distinctBy { it.speedKey }.take(3).toList()
    }
    val check = remember(config, listKey, runtimeMinutes, season, episode) { ReleaseSpeedCheck() }
    SideEffect { check.candidates = candidates }
    LaunchedEffect(check) {
        val probe by lazy { model.releaseSpeedProbe(config) }
        while (true) {
            val release = snapshotFlow { check.next() }.filterNotNull().first()
            check.active = release.speedKey
            try {
                check.complete(release, probe.measure(release, runtimeMinutes, season, episode))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                check.complete(release, null)
            } finally {
                check.active = null
            }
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
