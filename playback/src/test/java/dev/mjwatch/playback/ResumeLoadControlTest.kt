@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeLoadControlTest {
    @Test fun resumeAllowsOneLoadWhileTheBufferIsStillFull() {
        val delegate = object : DefaultLoadControl() {
            override fun shouldContinueLoading(parameters: LoadControl.Parameters) = false
        }
        val loadControl = ResumeLoadControl(delegate)
        fun parameters(playing: Boolean) = LoadControl.Parameters(
            PlayerId.UNSET, Timeline.EMPTY, MediaPeriodId(Any()), 0L, 30_000_000L,
            1f, playing, false, C.TIME_UNSET, C.TIME_UNSET,
        )

        val playing = parameters(true)
        assertFalse(loadControl.shouldContinueLoading(playing))
        loadControl.resumeLoading.set(true)
        assertFalse(loadControl.shouldContinueLoading(parameters(false)))
        assertTrue(loadControl.shouldContinueLoading(playing))
        assertFalse(loadControl.shouldContinueLoading(playing))
    }
}
