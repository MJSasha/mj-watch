@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.exoplayer.DefaultLoadControl

internal data class PlaybackBuffer(val maximumBytes:Int,val recommendedBytes:Int)

// Leave room for the decoder, UI, images and other apps; these are targets, not an RSS cap.
internal fun playbackBuffer(heapLimit:Long,heapUsed:Long,availableRam:Long,lowRam:Boolean):PlaybackBuffer {
    val mib=1048576L
    val maximum=minOf(heapLimit/4,(heapLimit-heapUsed-32*mib).coerceAtLeast(0)/2,
        availableRam.coerceAtLeast(0)/8,if(lowRam)24*mib else 128*mib)
        .coerceAtLeast(4*mib)/mib*mib
    return PlaybackBuffer(maximum.toInt(),minOf(maximum,if(lowRam)16*mib else 64*mib).toInt())
}

private const val MAX_BUFFER_MS = 120_000
internal const val INITIAL_BUFFER_MS = 1_500
private const val REBUFFER_MS = 3_000

// Refill as soon as there is room instead of waiting for the last 15 seconds.
internal fun playbackLoadControl(targetBufferBytes: Int): DefaultLoadControl =
    DefaultLoadControl.Builder()
        .setBufferDurationsMsForStreaming(MAX_BUFFER_MS, MAX_BUFFER_MS, INITIAL_BUFFER_MS, REBUFFER_MS)
        .setBufferDurationsMsForLocalPlayback(15_000, MAX_BUFFER_MS, INITIAL_BUFFER_MS, REBUFFER_MS)
        .setTargetBufferBytes(targetBufferBytes)
        .setPrioritizeTimeOverSizeThresholdsForStreaming(false)
        .setPrioritizeTimeOverSizeThresholdsForLocalPlayback(false)
        .build()
