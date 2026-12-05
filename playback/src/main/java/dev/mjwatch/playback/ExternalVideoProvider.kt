@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Exposes only the selected video through a temporary Android read grant. */
class ExternalVideoProvider : ContentProvider() {
    private data class Video(val name: String, val size: Long, val uri: Uri, val factory: DataSource.Factory) {
        val mime = if (name.endsWith(".mkv", ignoreCase = true)) "video/x-matroska" else "video/*"
    }

    companion object {
        private val videos = ConcurrentHashMap<Uri, Video>()
        private val reader by lazy { Handler(HandlerThread("MJWatch external video").apply { start() }.looper) }

        internal fun offer(context: Context, uri: Uri, name: String, size: Long, factory: DataSource.Factory): Uri {
            require(size > 0)
            val link = Uri.Builder().scheme("content").authority("${context.packageName}.external-video")
                .appendPath(UUID.randomUUID().toString()).appendPath(name).build()
            videos[link] = Video(name, size, uri, factory)
            return link
        }

        internal fun revoke(context: Context, uri: Uri) {
            videos.remove(uri)
            context.revokeUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = videos[uri]?.mime

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns)
        val video = videos[uri] ?: return cursor
        cursor.addRow(columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> video.name
                OpenableColumns.SIZE -> video.size
                else -> null
            }
        })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only video")
        val video = videos[uri] ?: throw FileNotFoundException("Video is unavailable")
        val storage = requireNotNull(context).getSystemService(StorageManager::class.java)
        return storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,
            VideoReader(video.uri, video.size, video.factory) { videos[uri] === video }, reader)
    }

    override fun insert(uri: Uri, values: ContentValues?) = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) =
        throw UnsupportedOperationException()
}

private class VideoReader(
    private val uri: Uri,
    private val length: Long,
    private val factory: DataSource.Factory,
    private val available: () -> Boolean,
) : ProxyFileDescriptorCallback() {
    private var source: DataSource? = null
    private var position = 0L

    override fun onGetSize() = length

    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
        if (!available()) {
            onRelease()
            throw ErrnoException("read", OsConstants.EACCES)
        }
        val count = (length - offset).coerceIn(0, size.toLong()).toInt()
        if (count == 0) return 0
        try {
            val current = source?.takeIf { position == offset } ?: factory.createDataSource().also {
                onRelease()
                source = it
                it.open(DataSpec.Builder().setUri(uri).setPosition(offset).setLength(length - offset).build())
                position = offset
            }
            var read = 0
            while (read < count) {
                val bytes = current.read(data, read, count - read)
                if (bytes < 0) throw EOFException()
                read += bytes
                position += bytes
            }
            return read
        } catch (failure: IOException) {
            onRelease()
            throw ErrnoException("read", OsConstants.EIO, failure)
        }
    }

    override fun onRelease() {
        val closing = source
        source = null
        try {
            closing?.close()
        } catch (_: IOException) {
            // The descriptor is already closing.
        }
    }
}
