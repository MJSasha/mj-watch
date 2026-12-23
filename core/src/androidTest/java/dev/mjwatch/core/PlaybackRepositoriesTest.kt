package dev.mjwatch.core

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRepositoriesTest {
    @Test fun playbackUsesServerBasePathAndFileId() {
        val config = Config(managedUrl = "https://mjwatch.example/root", serverId = "s", userId = "u")
        val secrets = SecretStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val (_, gateway) = playbackRepositories(config, secrets)
        val file = TorrentFile(7, "Series.S01E02.mkv", 100)
        val handle = TorrentHandle("fixture-handle", listOf(file), "a".repeat(40))

        assertEquals("https://mjwatch.example/root/api/v1/playback/fixture-handle/stream?file=7", gateway.stream(handle, file).uri)
    }
}
