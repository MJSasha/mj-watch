@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl.Parameters
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.util.concurrent.atomic.AtomicBoolean

private const val MIN_BUFFER_MS = 15_000
private const val MAX_BUFFER_MS = 120_000
internal const val INITIAL_BUFFER_MS = 1_500
private const val REBUFFER_MS = 3_000

internal class ResumeLoadControl(targetBufferBytes: Int) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    MIN_BUFFER_MS, MIN_BUFFER_MS,
    MAX_BUFFER_MS, MAX_BUFFER_MS,
    INITIAL_BUFFER_MS, INITIAL_BUFFER_MS,
    REBUFFER_MS, REBUFFER_MS,
    targetBufferBytes, false, false,
    DEFAULT_BACK_BUFFER_DURATION_MS, DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME,
) {
    val resumeLoading = AtomicBoolean()

    override fun shouldContinueLoading(parameters: Parameters): Boolean {
        // Let the existing loader read ahead once even if the buffer is still at its target.
        val resume = parameters.playWhenReady && resumeLoading.getAndSet(false)
        return super.shouldContinueLoading(parameters) || resume
    }
}
