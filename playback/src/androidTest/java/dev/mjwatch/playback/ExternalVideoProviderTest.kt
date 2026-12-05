@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileNotFoundException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalVideoProviderTest {
    @Test fun offeredVideoIsSeekableAndCannotBeReopenedAfterRevocation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val video = ByteArray(256 * 1024) { (it % 251).toByte() }
        val uri = ExternalVideoProvider.offer(context, Uri.parse("https://fixture.invalid/video"),
            "Shangri-La Frontier - 01.mkv", video.size.toLong(), DataSource.Factory { ByteArrayDataSource(video) })
        try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals(video.size.toLong(), it.getLong(0))
                assertEquals("Shangri-La Frontier - 01.mkv", it.getString(1))
            }
            assertEquals("video/x-matroska", resolver.getType(uri))
            assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(uri, "rw")?.close() }
            resolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                assertEquals(video.size.toLong(), descriptor.statSize)
                val chunk = ByteArray(64)
                for (offset in listOf(0, 192 * 1024, 2 * 1024)) {
                    assertEquals(chunk.size, Os.pread(descriptor.fileDescriptor, chunk, 0, chunk.size, offset.toLong()))
                    assertArrayEquals(video.copyOfRange(offset, offset + chunk.size), chunk)
                }
            }
        } finally {
            ExternalVideoProvider.revoke(context, uri)
        }
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(uri, "r")?.close() }
    }
}
