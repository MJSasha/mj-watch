@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.exoplayer.LoadControl
import java.util.concurrent.atomic.AtomicBoolean

internal class ResumeLoadControl(private val delegate: LoadControl) : LoadControl by delegate {
    val resumeLoading = AtomicBoolean()

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // Let the existing loader read ahead once even if the buffer is still at its target.
        val resume = parameters.playWhenReady && resumeLoading.getAndSet(false)
        return delegate.shouldContinueLoading(parameters) || resume
    }
}
