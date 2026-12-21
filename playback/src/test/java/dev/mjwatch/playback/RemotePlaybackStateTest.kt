package dev.mjwatch.playback

import dev.mjwatch.core.HttpFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class RemotePlaybackStateTest {
    @Test fun launchRequiresFreshReceiverObservation() {
        val target=RemoteTarget("tv","Гостиная","instance",RemoteVideo())
        val live=RemotePlaybackState(target=target,connected=true,observedAt=System.nanoTime())
        assertTrue(live.canLaunch)
        assertFalse(live.copy(connected=false).canLaunch)
        assertFalse(live.copy(target=null).canLaunch)
        assertFalse(live.copy(busy=true).canLaunch)
        assertFalse(live.copy(observedAt=System.nanoTime()-7_000_000_000L).canLaunch)
        assertFalse(RemotePlaybackState(target=target).canLaunch)
    }
    @Test fun onlyReceiverSessionHasActiveVideo() {
        assertFalse(RemoteVideo(status="playing").active)
        val video=RemoteVideo(session="receiver-session",status="loading")
        assertTrue(video.active)
        assertTrue(video.copy(status="playing").active)
        assertTrue(video.copy(status="paused").active)
        for(status in listOf("idle","ended","error"))assertFalse(video.copy(status=status).active)
    }

    @Test fun transientRelayFailuresDoNotInvalidateTheReceiverObservation() = runBlocking {
        var reattachments = 0
        val target = RemoteTarget("tv", "Проектор", "instance", RemoteVideo(session = "playing-session", status = "playing"))
        val reattach: suspend () -> RemoteTarget = { reattachments++; target }

        assertNull(observeRemoteTarget(read = { throw SocketTimeoutException() }, reattach = reattach))
        assertNull(observeRemoteTarget(read = { throw HttpFailure(503) }, reattach = reattach))
        assertEquals(target, observeRemoteTarget(read = { target }, reattach = reattach))
        assertEquals(0, reattachments)
    }

    @Test fun deniedAccessIsNotRetriedAsAnOfflineReceiver() = runBlocking {
        val denied = HttpFailure(403)
        try {
            observeRemoteTarget(read = { throw denied }, reattach = { error("Unexpected reattach") })
            fail("Expected authorization failure to propagate")
        } catch (actual: HttpFailure) {
            assertSame(denied, actual)
        }
    }

}
