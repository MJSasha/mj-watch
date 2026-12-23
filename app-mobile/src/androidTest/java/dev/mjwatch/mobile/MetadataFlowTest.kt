@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package dev.mjwatch.mobile
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import dev.mjwatch.designsystem.WatchState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
/** Synthetic cached TMDB-shaped data; no real metadata credentials or network requests. */
@RunWith(AndroidJUnit4::class)
class MetadataFlowTest {
 private val item=Metadata("tmdb:movie:999999999","Тихая орбита",null,"Вымышленный фильм для fixture-проверки.",year=2026)
 @get:Rule(order=0) val fixture = CatalogServerFixture()
 private val config get() = fixture.config
 @get:Rule(order=1) val seed=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
    val c=InstrumentationRegistry.getInstrumentation().targetContext
    val db=Room.databaseBuilder(c,WatchDatabase::class.java,"watch.db").addMigrations(*WatchDatabase.MIGRATIONS).build()
    try {db.dao().delete(item.id);db.dao().cacheMetadata("${config.scope}:home",listOf(item),System.currentTimeMillis(),config.scope);db.dao().cacheMetadata("${config.scope}:search:${item.title}",listOf(item),System.currentTimeMillis(),config.scope)} finally {db.close()}
    Settings(c).save(config);Settings(c).destination("home")
 }}
 @get:Rule(order=2) val compose=createAndroidComposeRule<MainActivity>()
 @Test fun homeFeaturedKeepsItsBoundsWhenCatalogArrives() {
    val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
    compose.waitUntil(10_000) { model.state.value.configured }
    val field = WatchModel::class.java.getDeclaredField("mutable").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    val state = field.get(model) as MutableStateFlow<WatchState>
    compose.runOnIdle {
        state.update { it.copy(config = it.config.copy(demo = false), catalog = emptyList(), catalogBusy = true) }
    }
    compose.onNodeWithTag("content-skeleton").assertIsDisplayed()
    val featured = compose.onNodeWithTag("home-featured-content")
    val loadingBounds = featured.getUnclippedBoundsInRoot()
    compose.runOnIdle { state.update { it.copy(catalog = listOf(item), catalogBusy = false) } }
    compose.onNodeWithTag("hero-open").assertIsDisplayed()
    val loadedBounds = featured.getUnclippedBoundsInRoot()
    Assert.assertEquals(loadingBounds.top.value, loadedBounds.top.value, 1f)
    Assert.assertEquals(loadingBounds.bottom.value, loadedBounds.bottom.value, 1f)
 }
 @Test fun searchTabsTakeTheReservedSpaceWhenCatalogResultsArrive() {
    val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
    compose.waitUntil(10_000) { model.state.value.configured }
    val field = WatchModel::class.java.getDeclaredField("mutable").apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    val state = field.get(model) as MutableStateFlow<WatchState>
    compose.runOnIdle {
        model.page("search")
        state.update { it.copy(query = item.title, busy = true) }
    }
    compose.onNodeWithTag("content-skeleton").assertIsDisplayed()
    val list = compose.onNodeWithTag("search-results-viewport")
    val loadingTop = list.getUnclippedBoundsInRoot().top
    compose.runOnIdle { state.update { it.copy(metadata = listOf(item), busy = false) } }
    compose.onNode(hasText("Каталог") and isSelectable()).assertIsDisplayed()
    Assert.assertEquals(loadingTop.value, list.getUnclippedBoundsInRoot().top.value, 1f)
    compose.runOnIdle { state.update { it.copy(metadata = emptyList()) } }
    Assert.assertEquals(loadingTop.value, list.getUnclippedBoundsInRoot().top.value, 1f)
 }
 @Test fun heroArtworkShowsSkeletonUntilTheImageArrives() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val visualReview = InstrumentationRegistry.getArguments().getString("visualReview") == "true"
    MockWebServer().use { server ->
        val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val png = java.io.ByteArrayOutputStream()
        Assert.assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
        bitmap.recycle()
        server.dispatcher=object: okhttp3.mockwebserver.QueueDispatcher(){
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest)=request.accountResponse() ?: if(request.path=="/poster.png") super.dispatch(request) else MockResponse().setResponseCode(404)
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png")
            .setBody(Buffer().write(png.toByteArray())).setBodyDelay(2500, TimeUnit.MILLISECONDS))
        val connected = server.startMjServer()
        val endpoint = server.url("/").toString()
        runBlocking {
            Settings(context).save(connected)
        }
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
        compose.waitUntil(10_000) { model.state.value.config.managedUrl.trimEnd('/') == endpoint.trimEnd('/') }
        val title = item.copy(poster = server.url("/poster.png").toString())
        compose.runOnIdle { model.metadata(title, cache = false) }
        val skeleton = compose.onNodeWithTag("artwork-loading", useUnmergedTree = true)
        skeleton.assertIsDisplayed()
        if (visualReview) {
            Assert.assertTrue(UiDevice.getInstance(instrumentation).takeScreenshot(
                File(context.getExternalFilesDir(null), "artwork-skeleton-review.png"),
            ))
        }
        Assert.assertTrue(generateSequence { server.takeRequest(5, TimeUnit.SECONDS) }.take(40).any { it.path == "/poster.png" })
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artwork-loading", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }
 }
 @Test fun sharedLinkOpensCachedDescriptionAndPoster() {
    val model = compose.runOnIdle { ViewModelProvider(compose.activity)[WatchModel::class.java] }
    val linked = item.copy(id = "tmdb:movie:999999998", poster = "https://image.tmdb.org/t/p/w500/fixture.jpg")
    runBlocking {
        model.dao.cacheMetadata("${config.scope}:shared-link-fixture", listOf(linked), System.currentTimeMillis(), config.scope)
    }
    compose.runOnIdle { model.openAppLink(sharedTitleLink(linked.title, linked.id, linked.year)) }
    compose.waitUntil(10_000) {
        val state = model.state.value
        state.page == "detail" && state.selectedMetadata?.id == linked.id
    }
    val opened = model.state.value.selectedMetadata
    Assert.assertEquals(linked.poster, opened?.poster)
    Assert.assertEquals(linked.overview, opened?.overview)
 }
 @Test fun portraitPosterFillsCardWidthWithoutLosingItsEdges() {
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    val poster=File.createTempFile("fixture-poster",".png",context.cacheDir)
    try {
        val bitmap=Bitmap.createBitmap(120,180,Bitmap.Config.ARGB_8888).apply {eraseColor(Color.MAGENTA)}
        val canvas=Canvas(bitmap)
        val paint=Paint().apply {color=Color.CYAN}
        canvas.drawRect(0f,0f,120f,12f,paint)
        paint.color=Color.GREEN
        canvas.drawRect(0f,168f,120f,180f,paint)
        poster.outputStream().use {Assert.assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
        val model=compose.runOnIdle {ViewModelProvider(compose.activity)[WatchModel::class.java]}
        compose.waitUntil(10000) {model.state.value.catalog.any {it.id==item.id}}
        runBlocking {
            model.dao.cacheMetadata("${config.scope}:search:${item.title}",listOf(item.copy(poster=Uri.fromFile(poster).toString())),
                System.currentTimeMillis(),config.scope)
        }
        compose.runOnIdle {model.search(item.title)}
        compose.waitUntil(10000) {model.state.value.metadata.any {it.id==item.id&&it.poster!=null}}
        val artwork=compose.onNodeWithTag("poster-${item.id}",useUnmergedTree=true).performScrollTo()
        compose.waitUntil(5000) {
            val image=artwork.captureToImage().asAndroidBitmap()
            val inset=image.width/20
            val y=image.height/4
            image.getPixel(inset,y)==Color.MAGENTA&&image.getPixel(image.width-1-inset,y)==Color.MAGENTA
        }
        val image=artwork.captureToImage().asAndroidBitmap()
        Assert.assertEquals("Top of the poster",Color.CYAN,image.getPixel(image.width/2,image.height/40))
        val bottom=image.getPixel(image.width/2,image.height-1-image.height/40)
        Assert.assertTrue("Bottom of the poster remains visible through the caption, pixel=${bottom.toUInt().toString(16)}",
            Color.green(bottom)>Color.red(bottom)&&Color.green(bottom)>Color.blue(bottom))
        if(Build.VERSION.SDK_INT>=31) {
            val x=image.width*19/20
            val edge=image.height*14/15
            val above=Color.green(image.getPixel(x,edge-2))
            val below=Color.green(image.getPixel(x,edge+2))
            Assert.assertTrue("Blur should soften the colour boundary under the caption, green=$above/$below",abs(below-above)<16)
        }
    } finally {
        poster.delete()
    }
 }
 @Test fun searchShowsCinematicTileAndOpensTitle() {
    lateinit var model: WatchModel
    compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    compose.waitUntil(10000) {model.state.value.catalog.any {it.id==item.id}}
    compose.runOnIdle {model.search(item.title)}
    compose.waitUntil(10000) {model.state.value.metadata.any {it.id==item.id}}
    val artwork=compose.onNodeWithTag("poster-${item.id}",useUnmergedTree=true).getUnclippedBoundsInRoot()
    val resultTitle=hasText(item.title) and !hasTestTag("search-field")
    val title=compose.onNode(resultTitle,useUnmergedTree=true).getUnclippedBoundsInRoot()
    val height=artwork.bottom-artwork.top
    Assert.assertEquals(2f/3f,(artwork.right-artwork.left).value/height.value,0.02f)
    Assert.assertTrue("Title should sit over the lower part of the poster",title.top>artwork.top+height/2&&title.bottom<artwork.bottom)
    val configuration=compose.activity.resources.configuration
    val hasBottomNavigation=configuration.screenWidthDp<600
    val navigation=compose.onNodeWithTag("bottom-navigation")
    val withinNavigation=hasAnyAncestor(hasTestTag("bottom-navigation"))
    val before=if(hasBottomNavigation) {
        compose.onNode(withinNavigation and hasContentDescription("Поиск") and hasClickAction()).assertIsSelected()
        navigation.getUnclippedBoundsInRoot()
    } else null
    compose.onNode(resultTitle and hasClickAction()).performClick()
    compose.waitUntil(5000) {model.state.value.page=="detail"&&model.state.value.selectedMetadata?.id==item.id}
    navigation.assertDoesNotExist()
    compose.onNode(hasContentDescription("Назад") and hasAnyAncestor(hasTestTag("detail-toolbar"))).performClick()
    compose.waitUntil(5000) {model.state.value.page=="search"}
    if(before!=null) {
        Assert.assertEquals(before,navigation.getUnclippedBoundsInRoot())
        compose.onNode(withinNavigation and hasContentDescription("Поиск") and hasClickAction()).assertIsSelected()
        compose.onNode(withinNavigation and hasText("Поиск"),useUnmergedTree=true).assertDoesNotExist()
    }
 }
 @Test fun dismissingSourcesReturnsToDetailsWithoutSimilarTitles() {
    lateinit var model: WatchModel
    compose.runOnIdle { model=ViewModelProvider(compose.activity)[WatchModel::class.java] }
    compose.waitUntil(10000) { model.state.value.configured }
    compose.runOnIdle { model.metadata(item) }
    val about=compose.onNodeWithTag("detail-about")
    about.assertIsDisplayed()
    compose.onNodeWithText("Похожие").assertDoesNotExist()

    compose.runOnIdle { model.findReleases() }
    compose.waitUntil(10000) { !model.state.value.busy&&model.state.value.results.isNotEmpty() }
    compose.onNodeWithTag("release-list").assertIsDisplayed()
    UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
    compose.waitUntil(5000) { model.state.value.page=="detail" }

    Assert.assertEquals(item.id,model.state.value.selectedMetadata?.id)
    about.assertIsDisplayed()
    compose.onNodeWithText("Похожие").assertDoesNotExist()
 }

 @Test fun cachedMetadataDetailBookmarksAndReleaseAssociation() {
    lateinit var model:WatchModel
    compose.runOnIdle {model=ViewModelProvider(compose.activity)[WatchModel::class.java]}
    compose.waitUntil(10000) {model.state.value.catalog.any {it.id==item.id}}
    compose.onNodeWithTag("home-list").performScrollToNode(hasTestTag("hero-open"))
    compose.onNodeWithTag("hero-open").performClick()
    compose.onNodeWithText(item.overview!!).assertExists()
    compose.onNodeWithContentDescription("В «Буду смотреть»").performClick()
    compose.waitUntil(5000) {model.library.value.any {it.id==item.id&&it.bookmarked}}
    compose.onNodeWithText("Раздачи").performClick()
    val releases = compose.onNodeWithTag("release-list")
    val expected = hasText(fixture.movieTitle)
    compose.waitUntil(10000) {
        try {
            releases.performScrollToNode(expected)
            true
        } catch (_: AssertionError) {
            false
        }
    }
    compose.onNodeWithText(fixture.movieTitle).performClick()
    compose.onNodeWithTag("source-continue").assertIsDisplayed()
    compose.runOnIdle { Assert.assertEquals("detail", model.state.value.page) }
    compose.runOnIdle {Assert.assertTrue(model.library.value.any {it.id==item.id&&it.bookmarked});Assert.assertFalse(model.library.value.any {it.id==DemoReleases.items.first().id});Assert.assertEquals(item.id,model.state.value.selectedMetadata?.id)}
 }
 @Test fun episodeGridAndActionMenu() {
    lateinit var model: WatchModel
    compose.runOnIdle { model = ViewModelProvider(compose.activity)[WatchModel::class.java] }
    compose.waitUntil(10000) { model.state.value.catalog.any { it.id == item.id } }
    runBlocking { Settings(InstrumentationRegistry.getInstrumentation().targetContext).save(Config(demo=true,theme="dark")) }
    compose.waitUntil(10000) { model.state.value.config.demo }
    val release = DemoReleases.items.single { it.id == "demo:series" }
    compose.runOnIdle {
        model.open(release, metadata = Metadata(release.id, "Тестовый сериал", null, null, kind = "tv"))
    }
    val grid = compose.onNodeWithTag("detail-episode-grid")
    grid.performScrollToNode(hasTestTag("season-selector"))
    compose.onNodeWithTag("season-selector").assertIsDisplayed()
    grid.performScrollToNode(hasTestTag("episode-1"))
    val banner = compose.onNodeWithTag("episode-banner-1", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val badge = compose.onNodeWithContentDescription("Серия 1", useUnmergedTree = true).getUnclippedBoundsInRoot()
    Assert.assertTrue(badge.left > banner.left && badge.top > banner.top)
    Assert.assertTrue(badge.right < (banner.left + banner.right) / 2)
    val title = compose.onNode(hasText("Серия 1") and hasAnyAncestor(hasTestTag("episode-1")),
        useUnmergedTree = true).getUnclippedBoundsInRoot()
    Assert.assertTrue("The episode title overlays the lower half of the artwork",
        title.top > (banner.top + banner.bottom) / 2 && title.bottom < banner.bottom)
    val first = compose.onNodeWithTag("episode-1").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithTag("episode-2").getUnclippedBoundsInRoot()
    Assert.assertEquals(first.top.value, second.top.value, 1f)
    Assert.assertTrue(first.right <= second.left)
    compose.onNodeWithTag("episode-download").assertDoesNotExist()
    compose.onNodeWithTag("episode-menu-2").performClick()
    compose.onNodeWithTag("episode-actions").assertIsDisplayed()
    compose.onNode(hasTestTag("episode-download") and hasAnyAncestor(isPopup())).assertIsDisplayed()
    compose.onNodeWithTag("episode-sources").assertIsDisplayed()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device = UiDevice.getInstance(instrumentation)
    if (InstrumentationRegistry.getArguments().getString("visualReview") == "true") {
        val screenshot = File(instrumentation.targetContext.getExternalFilesDir(null), "episode-actions-review.png")
        Assert.assertTrue(device.takeScreenshot(screenshot))
    }
    device.pressBack()
    compose.onNodeWithTag("episode-actions").assertDoesNotExist()
    compose.onNodeWithTag("episode-2").assertIsDisplayed()
 }
}
