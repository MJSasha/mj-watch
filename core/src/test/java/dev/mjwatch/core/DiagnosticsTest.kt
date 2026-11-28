package dev.mjwatch.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DiagnosticsTest {
    @Test fun structuredEventsKeepDiagnosticFieldsAndDropFreeText() {
        val event = diagnosticEvent(Diagnostics.Event.PLAYER_ERROR,
            "code=4003 mime=video/hevc decoder=c2.vendor.hevc.decoder offline=false retry=null url=https://example.invalid/file decoder=https://example.invalid")
        assertEquals("PLAYER_ERROR", event.getString("event"))
        val fields = event.getJSONObject("fields")
        assertEquals("4003", fields.getString("code"))
        assertEquals("video/hevc", fields.getString("mime"))
        assertEquals("c2.vendor.hevc.decoder", fields.getString("decoder"))
        assertFalse(fields.has("retry"))
        assertFalse(fields.has("url"))
        assertFalse(event.toString().contains("example.invalid"))
    }

    @Test fun serverUploadRequiresNewConsentAndAnAccount() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val settings = Settings(app)
        val config = Config(connectionMode = "managed", managedUrl = "https://127.0.0.1:1",
            serverId = "managed-fixture", userId = "viewer")
        val legacy = File(app.noBackupFilesDir, "diagnostics.txt").apply { writeText("old diagnostic") }
        settings.save(config)
        val diagnostics = Diagnostics.get(app)
        withTimeout(5000) { diagnostics.available.first { it } }
        assertFalse(legacy.exists())
        assertFalse(diagnostics.enabled.value)
        diagnostics.record(Diagnostics.Event.CATALOG) { error("disabled events must do no work") }

        diagnostics.setEnabled(true)
        withTimeout(5000) { diagnostics.enabled.first { it } }
        assertEquals(config.scope, settings.diagnosticsUploadScope.first())
        diagnostics.record(Diagnostics.Event.CATALOG) { "ms=80" }
        assertFalse(legacy.exists())

        settings.save(config.copy(userId = "other"))
        withTimeout(5000) { diagnostics.enabled.first { !it } }
        diagnostics.record(Diagnostics.Event.CATALOG) { error("consent belongs to the previous account") }
        settings.save(Config())
        withTimeout(5000) { diagnostics.available.first { !it } }
        assertFalse(diagnostics.enabled.value)
        assertTrue(runCatching { diagnostics.setEnabled(true) }.isFailure)
    }
}
