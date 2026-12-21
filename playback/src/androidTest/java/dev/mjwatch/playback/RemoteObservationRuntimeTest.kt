package dev.mjwatch.playback

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mjwatch.core.HttpFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteObservationRuntimeTest {
    @Test fun reattachesReadOnlyToTheSameDeviceAfterReceiverRestart() = runBlocking {
        val video = RemoteVideo(session = "playing-session", status = "playing", position = 49_000)
        val target = RemoteTarget("projector", "Проектор", "new-instance", video)
        val receiverChanged = HttpFailure(409, responseBody = """{"code":"receiver_changed"}""")

        assertNull(observeRemoteTarget(read = { throw receiverChanged }))

        var calls = 0
        val recovered = observeRemoteTarget(
            read = { throw receiverChanged },
            reattach = { calls++; target },
        )
        assertEquals(1, calls)
        assertEquals(target, recovered)
    }

    @Test fun offlineReceiverDoesNotAskForANewRegistration() = runBlocking {
        val offline = HttpFailure(409, responseBody = """{"code":"receiver_offline"}""")
        assertNull(observeRemoteTarget(read = { throw offline }, reattach = { error("Unexpected reattach") }))
    }
}
