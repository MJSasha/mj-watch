@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import org.junit.Assert.*
import org.junit.Test

class PlaybackBufferTest {
    private val mib=1048576L
    @Test fun leavesDecoderHeapAndNeighbouringAppsRoom() {
        val normal=playbackBuffer(512*mib,80*mib,2048*mib,false)
        assertEquals(128*mib,normal.maximumBytes.toLong())
        assertEquals(64*mib,normal.recommendedBytes.toLong())
        val weak=playbackBuffer(128*mib,40*mib,256*mib,true)
        assertEquals(24*mib,weak.maximumBytes.toLong())
        assertEquals(16*mib,weak.recommendedBytes.toLong())
        val busy=playbackBuffer(256*mib,64*mib,64*mib,false)
        assertEquals(8*mib,busy.maximumBytes.toLong())
        val full=playbackBuffer(128*mib,127*mib,0,true)
        assertEquals(4*mib,full.maximumBytes.toLong())
        assertTrue(full.recommendedBytes<=full.maximumBytes)
    }

    @Test fun refillsBeforeAndDuringPauseWhileRespectingTheLimit() {
        val loadControl = playbackLoadControl(4 * 1024 * 1024)
        val playerId = PlayerId.UNSET
        loadControl.onPrepared(playerId)
        assertEquals(0L, loadControl.getBackBufferDurationUs(playerId))
        val timeline = SinglePeriodTimeline(180_000_000L, true, false, false, null, MediaItem.EMPTY)
        val period = MediaPeriodId(timeline.getUidOfPeriod(0))
        fun parameters(playing: Boolean, seconds: Int) = LoadControl.Parameters(
            playerId, timeline, period, 0L, seconds * 1_000_000L,
            1f, playing, false, C.TIME_UNSET, C.TIME_UNSET,
        )

        assertFalse(loadControl.shouldContinueLoading(parameters(true, 120)))
        assertTrue(loadControl.shouldContinueLoading(parameters(false, 30)))
        assertFalse(loadControl.shouldContinueLoading(parameters(false, 120)))
        assertTrue(loadControl.shouldContinueLoading(parameters(true, 119)))
    }
}
