@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeLoadControlTest {
    @Test fun resumeAllowsOneLoadWhileTheBufferIsStillFull() {
        val loadControl = ResumeLoadControl(4 * 1024 * 1024)
        val playerId = PlayerId.UNSET
        loadControl.onPrepared(playerId)
        assertEquals(0L, loadControl.getBackBufferDurationUs(playerId))
        val timeline = SinglePeriodTimeline(180_000_000L, true, false, false, null, MediaItem.EMPTY)
        val period = MediaPeriodId(timeline.getUidOfPeriod(0))
        fun parameters(playing: Boolean) = LoadControl.Parameters(
            playerId, timeline, period, 0L, 120_000_000L,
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
