package dev.mjwatch.designsystem

import android.content.Context
import dev.mjwatch.core.Config
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.playback.RemotePlaybackService
import dev.mjwatch.playback.joinWatchParty
import org.json.JSONObject

internal suspend fun Context.openWatchParty(config: Config, code: String, tv: Boolean) {
    val intent = joinWatchParty(applicationContext, config, code, !tv)
    if (!tv) RemotePlaybackService.disconnect(this)
    startActivity(intent)
}

internal fun watchPartyError(error: Exception): Int {
    val http = error as? HttpFailure ?: return R.string.watch_party_join_failed
    return when (runCatching { JSONObject(http.responseBody.orEmpty()).optString("code") }.getOrNull()) {
        "party_not_found" -> R.string.watch_party_code_invalid
        "party_full" -> R.string.watch_party_full
        "party_already_hosting" -> R.string.watch_party_already_hosting
        "not_found" -> R.string.watch_party_update_server
        "rate_limited" -> R.string.watch_party_rate_limited
        else -> R.string.watch_party_join_failed
    }
}
