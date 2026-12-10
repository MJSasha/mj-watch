package dev.mjwatch.playback

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.Player
import dev.mjwatch.core.Config
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.core.ManagedApi
import dev.mjwatch.core.ManagedSessionExpired
import dev.mjwatch.core.SecretStore
import dev.mjwatch.core.endpoint
import dev.mjwatch.core.profileKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.abs

internal const val PARTY_EXTRA = "watchParty"
internal const val PARTY_PROFILE = "watchPartyProfile"

suspend fun joinWatchParty(context: Context, config: Config, code: String, mobile: Boolean): Intent =
    withContext(Dispatchers.IO) {
        require(code.matches(Regex("[0-9]{8}")))
        val api = ManagedApi(config, SecretStore(context))
        val room = api.authorized("watch-party/join", "POST", JSONObject().put("code", code))
        val handle = room.getString("handle").also { require(it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
        val file = room.getInt("file").also { require(it > 0) }
        val uri = endpoint(config.managedUrl).newBuilder().addPathSegments("api/v1/playback/$handle/stream")
            .addQueryParameter("file", file.toString()).build()
        Intent(context, PlaybackActivity::class.java)
            .putExtra(PARTY_EXTRA, room.toString()).putExtra(PARTY_PROFILE, config.profileKey)
            .putExtra("uri", uri.toString()).putExtra("mobile", mobile)
            .putExtra("title", room.getString("title")).putExtra("path", room.getString("filename"))
            .putExtra("torrentHandle", handle).putExtra("fileId", file)
    }

internal data class PartyState(
    val code: String,
    val host: Boolean,
    val participants: Int,
    val position: Long,
    val playing: Boolean,
    val speed: Float,
    val revision: Long,
    val pausedBy: String,
    val pausedByYou: Boolean,
) {
    companion object {
        fun read(json: JSONObject) = PartyState(
            json.getString("code").also { require(it.matches(Regex("[0-9]{8}"))) },
            json.getBoolean("host"), json.getInt("participants"), json.getLong("positionMs"),
            json.getBoolean("playing"), json.getDouble("speed").toFloat(), json.getLong("revision"),
            json.optString("pausedBy"), json.optBoolean("pausedByYou"),
        )
    }
}

/** Commands are serialized with polls. Apply a room snapshot without echoing it as a local command. */
internal class PartyPlayback(
    private val api: ManagedApi,
    private val player: Player,
    private val initial: PartyState,
    private val update: (PartyState, Boolean) -> Unit,
    private val ended: () -> Unit,
) {
    private val commands = Channel<JSONObject>(32, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private var applying = false
    private var suspended = false
    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                send(JSONObject().put("action", "play").put("playing", playWhenReady))
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK)
                send(JSONObject().put("action", "seek").put("positionMs", newPosition.positionMs.coerceAtLeast(0)))
        }

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
            send(JSONObject().put("action", "speed").put("speed", playbackParameters.speed.toDouble()))
        }
    }

    private fun send(command: JSONObject) {
        if (!applying && !suspended) commands.trySend(command)
    }

    fun suspendPlayback(suspend: Boolean) {
        suspended = suspend
        if (suspend) player.pause()
    }

    fun start(scope: CoroutineScope) = scope.launch {
        var state = initial
        var lastSuccess = SystemClock.elapsedRealtime()
        var nextRevision = -1L
        var command: JSONObject? = null
        update(state, true)
        player.addListener(listener)
        try {
            while (isActive) {
                try {
                    val sent = SystemClock.elapsedRealtime()
                    val json = request(command)
                    lastSuccess = SystemClock.elapsedRealtime()
                    state = PartyState.read(json)
                    update(state, true)
                    val next = commands.tryReceive().getOrNull()
                    if (!suspended && next == null) {
                        val duration = player.duration.takeIf { it >= 0 } ?: Long.MAX_VALUE
                        val position = (state.position + if (state.playing)
                            ((lastSuccess-sent).coerceAtMost(600) * state.speed / 2).toLong() else 0L).coerceIn(0, duration)
                        applying = true
                        try {
                            // Avoid starving a slow stream with seek loops while it buffers.
                            if ((state.revision != nextRevision || player.playbackState == Player.STATE_READY) &&
                                abs(player.currentPosition-position) > if (state.revision != nextRevision) 300 else 1600) {
                                player.seekTo(position)
                            }
                            if (player.playbackParameters.speed != state.speed) player.setPlaybackSpeed(state.speed)
                            if (player.playWhenReady != state.playing) player.playWhenReady = state.playing
                            nextRevision = state.revision
                        } finally { applying = false }
                    }
                    command = next ?: withTimeoutOrNull(950) { commands.receive() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is ManagedSessionExpired || (e is HttpFailure && e.status in listOf(401, 403, 404)) ||
                        SystemClock.elapsedRealtime()-lastSuccess >= 45_000) {
                        ended()
                        break
                    }
                    update(state, false)
                    // A timed-out command might already have been applied. Read the room before accepting new state.
                    delay(1_200)
                    command = commands.tryReceive().getOrNull()
                }
            }
        } finally {
            player.removeListener(listener)
            commands.cancel()
        }
    }

    private suspend fun request(command: JSONObject?) = withContext(Dispatchers.IO) {
        api.authorized("watch-party/${initial.code}", if (command == null) "GET" else "PATCH", command)
    }

    suspend fun leave() = withContext(Dispatchers.IO) {
        api.authorized("watch-party/${initial.code}", "DELETE")
    }
}
