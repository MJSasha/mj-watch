package dev.mjwatch.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter

/** The same notification follows the queue on both Android scheduling paths. */
internal class OfflineDownloadNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val destination = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
        val intent = launch.setAction(OfflineDownloads.OPEN_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        PendingIntent.getActivity(context, ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private var itemId: String? = null
    private var previousBytes = 0L
    private var previousTime = 0L
    private var rate = 0.0

    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, appText(R.string.core_video_downloads), NotificationManager.IMPORTANCE_LOW))
    }

    fun publish(item: OfflineDownload) {
        manager.notify(ID, build(item))
    }

    @Synchronized
    fun build(item: OfflineDownload? = null): Notification {
        val total = item?.totalBytes ?: 0
        val bytes = item?.bytesDownloaded ?: 0
        val percent = item?.percent?.coerceAtMost(99) ?: 0
        val preparing = total == 0L && item?.segmentPercent == null
        val speed = if (item != null) measureSpeed(item, bytes) else null
        val eta = speed?.let { (total - bytes) / it }?.takeIf { it in 5L..3600L }?.let {
            if (it < 60) appText(R.string.core_s, (it + 4) / 5 * 5) else appText(R.string.core_min, (it + 30) / 60)
        }
        val details = if (total > 0) {
            listOfNotNull("$percent%", appText(R.string.core_of, format(bytes), format(total)),
                item?.error ?: speed?.let { appText(R.string.core_s_175, format(it)) }, eta).joinToString(" · ")
        } else if (preparing) appText(R.string.core_preparing_download)
        else listOfNotNull("$percent%", format(bytes), item?.error).joinToString(" · ")
        val title = item?.let { download -> listOfNotNull(download.title,
            download.episode?.let { appText(R.string.core_episode, it) }).joinToString(" · ") } ?: appText(R.string.core_downloading_video)
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(details)
            .setSubText(appText(R.string.core_downloads))
            .setContentIntent(destination)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= 36) {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            val accent = if (night) 0xff31f5c8.toInt() else 0xff00674f.toInt()
            builder.setStyle(Notification.ProgressStyle()
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(accent)))
                .setProgress(percent)
                .setProgressIndeterminate(preparing)
                .setProgressTrackerIcon(Icon.createWithResource("android", android.R.drawable.ic_media_play)))
        } else builder.setProgress(100, percent, preparing)
        return builder.build()
    }

    private fun format(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    private fun measureSpeed(item: OfflineDownload, bytes: Long): Long? {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - previousTime
        val delta = bytes - previousBytes
        if (itemId != item.id || item.error != null || elapsed > 5_000 || delta < 0) {
            rate = 0.0
        } else if (elapsed >= 500) {
            val sample = delta * 1000.0 / elapsed
            rate = if (rate > 0) rate * .7 + sample * .3 else sample
        } else return rate.toLong().takeIf { it > 0 }
        itemId = item.id
        previousBytes = bytes
        previousTime = now
        return rate.toLong().takeIf { it > 0 }
    }

    companion object {
        private const val CHANNEL = "offline-downloads"
        const val ID = 6642
    }
}
