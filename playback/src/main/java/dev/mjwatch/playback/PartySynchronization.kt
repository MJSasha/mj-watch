package dev.mjwatch.playback

import kotlin.math.abs

internal data class PartyCorrection(val seek: Long? = null, val speed: Float)

internal class PartySynchronization(initialSeekRevision: Long) {
    private var appliedSeek = initialSeekRevision
    private var lastSeekAt: Long? = null
    private var readySince: Long? = null

    fun plan(
        room: PartyState,
        target: Long,
        now: Long,
        position: Long,
        bufferedPosition: Long,
        seekable: Boolean,
        ready: Boolean,
    ): PartyCorrection {
        if (!ready) readySince = null
        else if (readySince == null) readySince = now
        if (!seekable || room.finished) return PartyCorrection(speed = room.speed)

        val drift = target - position
        val distance = abs(drift)
        val explicit = appliedSeek != room.seekRevision
        appliedSeek = room.seekRevision

        // An explicit seek can interrupt buffering once. Clock corrections must let the buffer fill.
        if (explicit && distance > 250) {
            lastSeekAt = now
            return PartyCorrection(target, room.speed)
        }
        if (!ready) return PartyCorrection(speed = room.speed)
        val seekCooldownPassed = lastSeekAt?.let { now - it >= 8_000 } ?: true
        val readyForTwoSeconds = now - (readySince ?: now) >= 2_000
        val bufferedTarget = drift >= 0 && target <= bufferedPosition - 500
        if (seekCooldownPassed && (
                (!room.playing && distance >= 400) ||
                (room.playing && readyForTwoSeconds && (bufferedTarget && distance >= 2_500 || distance >= 8_000))
            )) {
            lastSeekAt = now
            return PartyCorrection(target, room.speed)
        }
        val correction = if (room.playing && distance >= 220) (drift / 7_500f).coerceIn(-.08f, .08f) else 0f
        return PartyCorrection(speed = room.speed * (1f + correction))
    }
}

internal class PartyBufferWatchdog(
    private val idleLimitMs: Long = 15_000,
    private val attemptLimitMs: Long = 45_000,
) {
    private var startedAt: Long? = null
    private var progressAt = 0L
    private var buffered = 0L

    fun stalled(now: Long, buffering: Boolean, bufferedPosition: Long): Boolean {
        if (!buffering) {
            startedAt = null
            return false
        }
        val start = startedAt ?: now.also {
            startedAt = it
            progressAt = it
            buffered = bufferedPosition
        }
        if (bufferedPosition >= buffered + 250) {
            buffered = bufferedPosition
            progressAt = now
        }
        return (now - progressAt >= idleLimitMs || now - start >= attemptLimitMs).also {
            if (it) startedAt = null
        }
    }
}
