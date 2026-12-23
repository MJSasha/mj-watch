package dev.mjwatch.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE)
class ProfileMigrationTest {
    @Test fun upgradeDropsOnlyProviderSecretsAndPreservesAccountAndNavigation() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val credentials = app.getSharedPreferences("credentials", 0)
        val old = listOf("jackett:old", "torrAuth:old", "torrPassword:old", "torrUser:old", "tmdb", "release::old")
        val keep = listOf("access:origin:s:u", "refresh:origin:s:u", "ca:origin", "release:s:u:item", "sshHost:host")
        credentials.edit().apply { (old + keep).forEach { putString(it, "encrypted") } }.commit()
        credentials.edit().putString("install.pending:direct","encrypted-installation").commit()
        val job = SupervisorJob()
        val file = File(app.filesDir,"migration.preferences_pb")
        val before = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        before.edit {
            it[stringPreferencesKey("json")] = """{"schemaVersion":2,"connectionMode":"managed","managedUrl":"https://mj.example","serverId":"s","userId":"u","torrServer":{"baseUrl":"http://old.invalid"}}"""
            it[stringPreferencesKey("destination")] = "library"
        }
        job.cancelAndJoin()

        val newJob = SupervisorJob()
        val after = PreferenceDataStoreFactory.create(
            migrations = listOf(ServerProfileMigration(app)),
            scope = CoroutineScope(Dispatchers.IO + newJob)
        ) { file }
        val saved = try { after.data.first() } finally { newJob.cancelAndJoin() }
        val migrated = decodeConfig(requireNotNull(saved[stringPreferencesKey("json")]))
        assertEquals("managed:s:u", migrated.profileKey)
        assertEquals("https://mj.example", migrated.managedUrl)
        assertEquals("library", saved[stringPreferencesKey("destination")])
        assertFalse(String(file.readBytes()).contains("old.invalid"))
        assertTrue(old.none(credentials::contains))
        assertFalse(credentials.contains("install.pending:direct"))
        assertEquals("encrypted-installation",credentials.getString("install.pending:setup",null))
        assertTrue(keep.all { credentials.getString(it, null) == "encrypted" })
    }
}
