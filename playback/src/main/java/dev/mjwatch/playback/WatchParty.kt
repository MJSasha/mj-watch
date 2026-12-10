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
import java.io.IOException

internal const val PARTY_EXTRA = "watchParty"
internal const val PARTY_PROFILE = "watchPartyProfile"

suspend fun joinWatchParty(context: Context, config: Config, code: String, mobile: Boolean): Intent =
    withContext(Dispatchers.IO) {
        require(code.matches(Regex("[0-9]{8}")))
        val api = ManagedApi(config, SecretStore(context))
        val room = withTimeoutOrNull(8_000) {
            api.authorized("watch-party/join", "POST", JSONObject().put("code", code))
        } ?: throw IOException("Room join timed out")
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
    val seekRevision: Long,
    val waitingForBuffer: Boolean,
    val finished: Boolean,
    val pausedBy: String,
    val pausedByYou: Boolean,
) {
    // The exact end boundary often contains no decodable frame for a late arrival.
    fun preparationPosition() = if (finished) (position - 1_000).coerceAtLeast(0) else position

    companion object {
        fun read(json: JSONObject) = PartyState(
            json.getString("code").also { require(it.matches(Regex("[0-9]{8}"))) },
            json.getBoolean("host"), json.getInt("participants"), json.getLong("positionMs"),
            json.getBoolean("playing"), json.getDouble("speed").toFloat(),
            json.optLong("seekRevision"), json.optBoolean("waitingForBuffer"), json.optBoolean("finished"),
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
    private val canWatchBuffer: () -> Boolean,
    private val stalled: () -> Unit,
) {
    private val commands = Channel<JSONObject>(32, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private var applying = false
    private var suspended = false
    private var state = initial
    private var snapshotAt = SystemClock.elapsedRealtime()
    private var latencyOffset = 0L
    private var connected = true
    private val synchronization = PartySynchronization(initial.seekRevision)

    fun targetPosition(): Long {
        val extra = if (state.playing)
            ((SystemClock.elapsedRealtime() - snapshotAt).coerceIn(0, 4_000) * state.speed).toLong() + latencyOffset
        else 0L
        val duration = player.duration.takeIf { it >= 0 } ?: Long.MAX_VALUE
        return (state.preparationPosition() + extra).coerceIn(0, duration)
    }

    fun shouldPlay() = !suspended && connected && state.playing

    fun applyLocally(block: () -> Unit) {
        val wasApplying = applying
        applying = true
        try { block() } finally { applying = wasApplying }
    }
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
        if (!applying && !suspended && connected) commands.trySend(command)
    }

    fun suspendPlayback(suspend: Boolean) {
        suspended = suspend
        if (suspend) applyLocally { player.pause() }
    }

    fun start(scope: CoroutineScope) = scope.launch {
        val watchdog = PartyBufferWatchdog()
        val watchBuffer = launch {
            while (isActive) {
                val buffering = !suspended && canWatchBuffer() && player.playbackState == Player.STATE_BUFFERING
                if (watchdog.stalled(SystemClock.elapsedRealtime(), buffering, player.bufferedPosition)) stalled()
                delay(1_000)
            }
        }
        var lastSuccess = snapshotAt
        var command: JSONObject? = null
        update(state, true)
        player.addListener(listener)
        try {
            while (isActive) {
                try {
                    val sent = SystemClock.elapsedRealtime()
                    val wasBuffering = !suspended && player.playbackState == Player.STATE_BUFFERING
                    val json = withTimeoutOrNull(3_000) { request(command, wasBuffering) }
                        ?: throw IOException("Room request timed out")
                    val nextState = PartyState.read(json)
                    snapshotAt = SystemClock.elapsedRealtime()
                    lastSuccess = snapshotAt
                    state = nextState
                    latencyOffset = if (state.playing)
                        ((snapshotAt - sent).coerceAtMost(600) * state.speed / 2).toLong() else 0L
                    connected = true
                    update(state, true)
                    val next = commands.tryReceive().getOrNull()
                    if (!suspended && next == null) applyLocally {
                        val correction = synchronization.plan(
                            state, targetPosition(), snapshotAt, player.currentPosition, player.bufferedPosition,
                            player.isCurrentMediaItemSeekable, player.playbackState == Player.STATE_READY,
                        )
                        correction.seek?.let(player::seekTo)
                        if (kotlin.math.abs(player.playbackParameters.speed - correction.speed) >= .01f) {
                            player.setPlaybackSpeed(correction.speed)
                        }
                        if (player.playWhenReady != state.playing) player.playWhenReady = state.playing
                    }
                    command = next ?: withTimeoutOrNull(850) { commands.receive() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val sinceLastSync = SystemClock.elapsedRealtime() - lastSuccess
                    if (e is ManagedSessionExpired || (e is HttpFailure && e.status in listOf(401, 403, 404)) ||
                        sinceLastSync >= 45_000) {
                        ended()
                        break
                    }
                    connected = false
                    if (sinceLastSync >= 3_500 && player.playWhenReady) applyLocally { player.pause() }
                    update(state, false)
                    // The server might have accepted the command. Fetch its state before sending any later input.
                    command = null
                    while (commands.tryReceive().isSuccess) { /* Pending input belongs to the old snapshot. */ }
                    delay(950)
                }
            }
        } finally {
            watchBuffer.cancel()
            player.removeListener(listener)
            commands.cancel()
        }
    }

    private suspend fun request(command: JSONObject?, buffering: Boolean) = withContext(Dispatchers.IO) {
        val path = "watch-party/${initial.code}"
        if (command == null) api.authorized("$path?buffering=${if (buffering) 1 else 0}")
        else api.authorized(path, "PATCH", command)
    }

    suspend fun leave() = withContext(Dispatchers.IO) {
        api.authorized("watch-party/${initial.code}", "DELETE")
    }
}
