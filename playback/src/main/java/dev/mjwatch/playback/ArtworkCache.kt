package dev.mjwatch.playback

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import okio.FileSystem
import okio.Path

@OptIn(ExperimentalCoilApi::class)
class ArtworkCache private constructor(context: Context) : DiskCache {
    private val prefs = context.getSharedPreferences("artwork-cache", Context.MODE_PRIVATE)
    private val directoryRoot = context.cacheDir
    private val caches = mutableMapOf<Int, DiskCache>()

    @Volatile
    var limitMb = prefs.getInt("limit-mb", DEFAULT_LIMIT).takeIf { it in limitsMb } ?: DEFAULT_LIMIT
        private set

    private fun current() = caches.getOrPut(limitMb) {
        val name = if (limitMb == DEFAULT_LIMIT) "image_cache" else "image_cache_$limitMb"
        DiskCache.Builder()
            .directory(directoryRoot.resolve(name))
            .maxSizeBytes(limitMb * 1_000_000L)
            .build()
    }

    @Synchronized
    fun setLimitMb(value: Int) {
        require(value in limitsMb)
        if (value == limitMb) return
        // Requests use the selected cache immediately. Open snapshots can finish in the old directory.
        clear()
        prefs.edit().putInt("limit-mb", value).apply()
        limitMb = value
    }

    @get:Synchronized
    override val size: Long
        get() {
            current()
            return caches.values.sumOf { it.size }
        }
    @get:Synchronized
    override val maxSize: Long get() = current().maxSize
    @get:Synchronized
    override val directory: Path get() = current().directory
    override val fileSystem: FileSystem get() = FileSystem.SYSTEM

    @Synchronized override fun openSnapshot(key: String) = current().openSnapshot(key)
    @Synchronized override fun openEditor(key: String) = current().openEditor(key)
    @Synchronized override fun remove(key: String) = current().remove(key)
    @Synchronized override fun clear() {
        current()
        caches.values.forEach { it.clear() }
    }

    @Deprecated("Use openSnapshot") override fun get(key: String) = openSnapshot(key)
    @Deprecated("Use openEditor") override fun edit(key: String) = openEditor(key)

    companion object {
        private const val DEFAULT_LIMIT = 250
        val limitsMb = listOf(50, 100, DEFAULT_LIMIT)

        @Volatile private var instance: ArtworkCache? = null
        fun get(context: Context): ArtworkCache = instance ?: synchronized(this) {
            instance ?: ArtworkCache(context.applicationContext).also { instance = it }
        }
    }
}
