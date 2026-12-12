package dev.mjwatch.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.mjwatch.core.Config
import dev.mjwatch.core.Release
import dev.mjwatch.core.ReleaseSpeed
import dev.mjwatch.core.appText
import kotlinx.coroutines.CancellationException

private val Release.speedKey get() = hash?.lowercase() ?: magnet ?: id

internal class ReleaseSpeedCheck {
    private val measured = mutableStateMapOf<String, ReleaseSpeed?>()
    var active by mutableStateOf<Release?>(null)
        private set

    fun start(release: Release) {
        if (!pending(release)) active = release
    }

    fun complete(release: Release, speed: ReleaseSpeed?) {
        if (active !== release) return
        measured[release.speedKey] = speed
        active = null
    }
    fun speed(release: Release) = measured[release.speedKey]
    fun pending(release: Release) = active?.speedKey == release.speedKey
    fun failed(release: Release) = release.speedKey in measured && speed(release) == null
}

@Composable internal fun rememberReleaseSpeedCheck(
    model: WatchModel, config: Config, listKey: Any?, runtimeMinutes: Int? = null,
    season: Int? = null, episode: Int? = null,
): ReleaseSpeedCheck {
    val check = remember(config, listKey, runtimeMinutes, season, episode) { ReleaseSpeedCheck() }
    val release = check.active
    LaunchedEffect(check, release) {
        if (release == null) return@LaunchedEffect
        val speed = try {
            model.releaseSpeedProbe(config).measure(release, runtimeMinutes, season, episode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        check.complete(release, speed)
    }
    return check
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
    Badge(rate, onCard = true, contentColor = ink,
        spokenLabel = appText(R.string.watch_release_speed_accessibility, rate, appText(label)))
}
