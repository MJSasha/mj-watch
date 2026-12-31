@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.mjwatch.playback

import android.os.SystemClock
import android.view.SurfaceView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class LongPausePlaybackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pauseSurvivesReconnectLongerThanTheRamBuffer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movie = context.assets.open("demo.mp4").use { it.readBytes() }
        val input = ByteArrayDataSource(movie)
        val clock = AtomicLong()
        val readTo = AtomicLong()
        val reopenedAt = AtomicLong(-1)
        val upstream = object : DataSource by input {
            private var opened = 0L
            override fun getResponseHeaders() = mapOf("Accept-Ranges" to listOf("bytes"))
            override fun open(dataSpec: DataSpec): Long {
                opened = clock.get()
                if (opened != 0L) {
                    reopenedAt.set(dataSpec.position)
                    SystemClock.sleep(6_000)
                }
                readTo.set(dataSpec.position)
                return input.open(dataSpec)
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (opened != clock.get()) throw IOException("idle stream closed")
                return input.read(buffer, offset, length).also { if (it > 0) readTo.addAndGet(it.toLong()) }
            }
        }
        // The clip lasts 10s. RAM and the pause reserve each hold about 4s.
        val mib = 1024 * 1024
        val pause = StreamPause()
        val scope = MainScope()
        val source = ProgressiveMediaSource.Factory {
            ResumeHttpDataSource(upstream, context.cacheDir, pause.paused, scope, mib.toLong(), clock::get)
        }.createMediaSource(MediaItem.fromUri("https://example.test/movie.mp4"))
        lateinit var player: ExoPlayer
        lateinit var surface: SurfaceView
        compose.setContent { AndroidView(factory = { SurfaceView(it).also { surface = it } }) }
        var stalls = 0
        val rendered = AtomicLong()
        try {
            compose.runOnIdle {
                player = ExoPlayer.Builder(context).setLoadControl(playbackLoadControl(mib)).build()
                player.addListener(pause)
                player.setVideoSurfaceView(surface)
                player.setVideoFrameMetadataListener { timestamp, _, _, _ -> rendered.set(timestamp) }
                player.setMediaSource(source)
                player.prepare()
                player.play()
            }
            compose.waitUntil(20_000) { rendered.get() > 300_000 }
            compose.runOnIdle {
                player.pause()
                assertTrue(player.totalBufferedDuration in 1L..5_500L)
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_BUFFERING) stalls++
                    }
                })
            }
            compose.waitUntil(10_000) { pause.paused.value }
            val endOfReserve = readTo.get() + mib
            compose.waitUntil(15_000) { readTo.get() == endOfReserve }
            compose.runOnIdle {
                clock.set(100_000)
                player.play()
            }
            compose.waitUntil(20_000) { rendered.get() > 9_500_000 }
            assertEquals(endOfReserve, reopenedAt.get())
            compose.runOnIdle { assertEquals("Rebuffered after Play", 0, stalls) }
        } finally {
            compose.runOnIdle { player.release() }
            scope.cancel()
        }
    }
}
