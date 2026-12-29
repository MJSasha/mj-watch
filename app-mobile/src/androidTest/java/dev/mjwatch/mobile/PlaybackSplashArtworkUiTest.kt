package dev.mjwatch.mobile

import dev.mjwatch.core.*
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.mjwatch.core.Config
import dev.mjwatch.core.Settings
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class PlaybackSplashArtworkUiTest {
    private val server=MockWebServer()
    private val releaseVideo=CountDownLatch(1)
    @get:Rule(order=0) val fixture=object:ExternalResource() {
        override fun before() { runBlocking { Settings(InstrumentationRegistry.getInstrumentation().targetContext).save(server.startMjServer()) } }
        override fun after() {
            releaseVideo.countDown()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {PlaybackActivity.stopActivePlayback()}
            server.shutdown()
        }
    }
    @get:Rule(order=1) val compose=createEmptyComposeRule()

    @Test fun artworkSplashStaysUntilFirstFrame() = checkSplash(withLogo = true)

    @Test fun textProgressStaysUntilFirstFrame() = checkSplash(withLogo = false)

    private fun checkSplash(withLogo: Boolean) {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        runBlocking {
            Settings(context).handleLegacyHistory()
        }
        val backdrop=context.resources.openRawResource(dev.mjwatch.designsystem.R.drawable.demo_orbit).use {it.readBytes()}
        val video=context.assets.open("demo.mp4").use {it.readBytes()}
        val logo=android.graphics.Bitmap.createBitmap(900,180,android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(logo).drawText("Тихая орбита",450f,125f,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color=android.graphics.Color.WHITE
            textAlign=android.graphics.Paint.Align.CENTER
            textSize=113f
            typeface=android.graphics.Typeface.create("serif",android.graphics.Typeface.ITALIC)
        })
        val logoBytes=java.io.ByteArrayOutputStream().apply {logo.compress(android.graphics.Bitmap.CompressFormat.PNG,100,this)}.toByteArray()
        logo.recycle()
        val hash="0123456789012345678901234567890123456789"
        val cachedBytes=AtomicLong(1_000_000)
        val keepFillingCache=AtomicBoolean(false)
        val titleBackdrop = AtomicBoolean(false)
        val seasonRequested = AtomicBoolean(false)
        server.dispatcher=object:okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request:okhttp3.mockwebserver.RecordedRequest):MockResponse = request.accountResponse() ?: when(request.requestUrl?.encodedPath) {
                "/api/v1/metadata/tv/73223" -> MockResponse().setBody("""{
                    "id":73223,"name":"Тихая орбита","original_language":"ja","genres":[{"id":16}],
                    "backdrop_path":"/api/v1/metadata/images/w1280/scene.png",
                    "seasons":[{"season_number":1,"episode_count":170,"poster_path":"/api/v1/metadata/images/w500/first.png"}]
                }""")
                "/api/v1/metadata/images/original/first.png", "/api/v1/metadata/images/w500/first.png" -> {
                    seasonRequested.set(true)
                    MockResponse().setResponseCode(404)
                }
                "/api/v1/metadata/images/original/scene.png", "/api/v1/metadata/images/w1280/scene.png" -> {
                    if (!withLogo && request.path?.contains("/original/") == true) return MockResponse().setResponseCode(404)
                    titleBackdrop.set(true)
                    MockResponse().setHeader("Content-Type","image/png").setBody(okio.Buffer().write(backdrop))
                }
                "/logo.png" -> MockResponse().setHeader("Content-Type","image/png").setBody(okio.Buffer().write(logoBytes))
                "$playbackPath/$fixtureHandle/stats" -> {
                    val bytes=if(keepFillingCache.get()) cachedBytes.addAndGet(100_000) else cachedBytes.get()
                    MockResponse().setHeader("Content-Type","application/json")
                        .setBody("""{"hash":"$hash","download_speed":7125000,"active_peers":12,"total_peers":446,"connected_seeders":12,"preloaded_bytes":$bytes}""")
                }
                fixtureStreamPath -> if(releaseVideo.await(25,TimeUnit.SECONDS)) {
                    MockResponse().setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(video))
                } else MockResponse().setResponseCode(503)
                else -> MockResponse().setResponseCode(404)
            }
        }
        context.startActivity(Intent(context,PlaybackActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("uri",server.streamUrl()).putExtra("title","Тихая орбита")
            .apply {
                if (withLogo) putExtra("artLogo",server.url("/logo.png").toString())
                    .putExtra("metadataId","tmdb:tv:73223").putExtra("path","Тихая орбита - 06.mkv")
                else putExtra("artBackdrop",server.url("/api/v1/metadata/images/w1280/scene.png").toString())
            }
            .putExtra("torrentHandle",fixtureHandle).putExtra("fileId",1))
        val logoDescription=if (withLogo) hasContentDescription("Тихая орбита") else hasText("Тихая орбита")
        awaitNode(hasTestTag("playback-splash"))
        awaitNode(logoDescription)
        compose.waitUntil(8_000) { titleBackdrop.get() }
        check(!seasonRequested.get()) { "Season poster requested before the title backdrop" }
        awaitNode(hasText("57 Мбит/с"))
        awaitNode(hasText("Сиды 12"))
        val cacheLabel=hasText("В кэше раздачи ",substring=true)
        awaitNode(cacheLabel)
        fun capture(name: String) {
            val directory = java.io.File(context.getExternalFilesDir(null), "mobile-player-design/phone").apply { mkdirs() }
            java.io.File(directory, (if (withLogo) "logo-" else "") + "$name.png").outputStream().use {
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                bitmap.recycle()
            }
        }
        compose.waitForIdle()
        Thread.sleep(200)
        capture("loading")
        val initialCache=compose.onNode(cacheLabel).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        keepFillingCache.set(true)
        awaitNode(cacheLabel and !hasText(initialCache))
        awaitNode(matchesText(Regex("≈[1-9][0-9]*%")))
        awaitNode(matchesText(Regex("≈ [0-9]+ с")))
        compose.mainClock.advanceTimeBy(250)
        Thread.sleep(250)
        capture("estimated")
        releaseVideo.countDown()
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasTestTag("playback-splash")).fetchSemanticsNodes(atLeastOneRootRequired=false).isEmpty()
        }
        if(InstrumentationRegistry.getArguments().getString("capturePlaybackPreview")=="true") Thread.sleep(4500)
    }

    private fun awaitNode(matcher:SemanticsMatcher) = compose.waitUntil(matcher.description,8_000) {
        compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired=false).isNotEmpty()
    }

    private fun matchesText(pattern:Regex) = SemanticsMatcher("Text matches $pattern") { node ->
        node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { pattern.matches(it.text) }
    }
}
