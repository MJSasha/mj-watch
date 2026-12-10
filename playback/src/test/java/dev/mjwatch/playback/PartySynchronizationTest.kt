package dev.mjwatch.playback

import org.junit.Assert.*
import org.junit.Test

class PartySynchronizationTest {
    private val room = PartyState("01234567", false, 2, 0, true, 1f, 0, false, false, "", false)

    @Test fun automaticCatchUpDoesNotSeekUntilPlaybackIsStable() {
        val sync = PartySynchronization(room.seekRevision)
        fun plan(now: Long, ready: Boolean) = sync.plan(room, 22_000, now, 12_000, 14_000, true, ready)
        assertNull(plan(0, false).seek)
        assertNull(plan(3_000, false).seek)
        assertNull(plan(4_000, true).seek)
        assertEquals(22_000L, plan(6_000, true).seek)
        assertNull(plan(7_000, false).seek)
        assertNull(plan(9_500, true).seek)
    }

    @Test fun seekCommandIsAppliedOnceEvenIfItArrivesDuringBuffering() {
        val sync = PartySynchronization(room.seekRevision)
        val seek = room.copy(seekRevision = 1)
        assertNull(sync.plan(seek, 21_000, 0, 0, 0, false, false).seek)
        assertEquals(21_000L, sync.plan(seek, 21_000, 100, 0, 0, true, false).seek)
        assertNull(sync.plan(seek, 22_000, 1_000, 0, 0, true, false).seek)
        assertEquals(33_000L, sync.plan(seek.copy(seekRevision = 2), 33_000, 2_000, 0, 0, true, false).seek)
    }

    @Test fun moderateDriftAdjustsSpeedInEitherDirection() {
        val sync = PartySynchronization(room.seekRevision)
        assertEquals(1f, sync.plan(room, 1_100, 0, 1_000, 4_000, true, true).speed, 0f)
        assertEquals(1.08f, sync.plan(room, 2_100, 900, 1_000, 4_000, true, true).speed, .001f)
        assertEquals(.92f, sync.plan(room, 1_000, 1_800, 2_100, 4_000, true, true).speed, .001f)
        val pause = sync.plan(room.copy(playing = false), 2_000, 2_700, 1_000, 4_000, true, true)
        assertEquals(2_000L, pause.seek)
        assertEquals(1f, pause.speed, 0f)
    }

    @Test fun lateArrivalCanPrepareAFrameAtTheEndWithoutRewindingExistingPlayers() {
        val finished = room.copy(position = 12_000, playing = false, finished = true)
        assertEquals(11_000L, finished.preparationPosition())
        val sync = PartySynchronization(room.seekRevision)
        assertNull(sync.plan(finished, 11_000, 0, 12_000, 12_000, true, true).seek)
    }

    @Test fun bufferingTimeoutUsesProgressAndStillHasAnAbsoluteLimit() {
        val watchdog = PartyBufferWatchdog()
        assertFalse(watchdog.stalled(0, true, 1_000))
        assertFalse(watchdog.stalled(14_000, true, 2_000))
        assertFalse(watchdog.stalled(28_000, true, 3_000))
        assertFalse(watchdog.stalled(42_000, true, 4_000))
        assertTrue(watchdog.stalled(45_000, true, 4_300))
        assertFalse(watchdog.stalled(46_000, true, 4_300))
        assertTrue(watchdog.stalled(61_000, true, 4_300))
        assertFalse(watchdog.stalled(62_000, false, 4_300))
    }
}
