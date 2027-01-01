package dev.mjwatch.mobile

import android.animation.ValueAnimator
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.runBlocking
import org.junit.*
import java.io.File

/** Geometry and navigation contracts; local demo data, no backend. Run at phone and tablet sizes. */
class AdaptiveLayoutTest {
 @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource() {override fun before()=runBlocking {
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
  c.getSharedPreferences("playback-preferences",0).edit().clear().commit()
  Settings(c).handleLegacyHistory();Settings(c).save(Config(demo=true,theme="dark"));Settings(c).destination("home")
 }}
 @get:Rule(order=1) val ui=createAndroidComposeRule<MainActivity>()
 private val device get()=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
 private val density get()=ui.activity.resources.displayMetrics.density
 private fun hideKeyboard() {
  val ime=WindowInsetsCompat.Type.ime()
  val decor=ui.activity.window.decorView
  ui.runOnUiThread { ViewCompat.getWindowInsetsController(decor)?.hide(ime) }
  ui.waitUntil("Keyboard is hidden",5000) { ui.runOnUiThread {
   ViewCompat.getRootWindowInsets(decor)?.let { !it.isVisible(ime) && it.getInsets(ime).bottom==0 } == true
  } }
 }
 private fun capture(name:String) {
  ui.waitForIdle();Thread.sleep(400)
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  val dir=File(c.getExternalFilesDir(null),"adaptive-layout").apply{mkdirs()}
  Assert.assertTrue(device.takeScreenshot(File(dir,"$name.png")))
 }
 @After fun restoreRotation(){device.setOrientationNatural();device.unfreezeRotation()}
 @Test fun watchlistAlignsShortPostersToTheTopOfTheCard() {
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val settings=Settings(context)
  val config=Config(demo=false,theme="dark",managedUrl="https://127.0.0.1:1",serverId="poster-alignment",userId="fixture")
  val color=0xFF297BB5.toInt()
  val poster=File.createTempFile("short-watchlist-poster", ".png", context.cacheDir)
  val bitmap=Bitmap.createBitmap(120,140,Bitmap.Config.ARGB_8888)
  try {
   bitmap.eraseColor(color)
   poster.outputStream().use {Assert.assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
  } finally { bitmap.recycle() }
  val title=Metadata("tmdb:movie:990000020","Фильм с коротким постером",poster.toURI().toString(),null)
  val entry=LibraryEntry("short-poster",title.title,"Тестовый каталог",bookmarked=true,metadataId=title.id)
  val db=Room.databaseBuilder(context,WatchDatabase::class.java,"watch.db")
      .addMigrations(*WatchDatabase.MIGRATIONS).enableMultiInstanceInvalidation().build()
  try {
   runBlocking {
    db.dao().put(CachedMetadata("${config.scope}:${title.id}",title.json(),System.currentTimeMillis()))
    db.syncDao().pull(config.scope,listOf(SyncEntity(config.scope,"favorite",entry.id,entry.syncJson().toString(),1)),
     SyncCursor(config.scope,"fixture",1))
    settings.save(config)
   }
   val model=ui.runOnIdle {ViewModelProvider(ui.activity)[WatchModel::class.java]}
   ui.waitUntil(10000) {model.scopedLibrary.value.entries.any {it.id==entry.id}}
   ui.runOnIdle {model.page("library")}
   ui.onNodeWithTag("library-overview").performScrollToNode(hasTestTag("library-${entry.id}"))
   val artwork=ui.onNodeWithTag("library-poster-${entry.id}",useUnmergedTree=true).assertIsDisplayed()
   ui.waitUntil(10000) {
    val bounds=artwork.fetchSemanticsNode().boundsInWindow
    val screenshot=checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
    try {
     screenshot.getPixel(bounds.center.x.toInt(),(bounds.top+bounds.height*.05f).toInt())==color
    } finally {screenshot.recycle()}
   }
  } finally {
   runBlocking {settings.save(Config(demo=true,theme="dark"))}
   db.close()
   poster.delete()
  }
 }
 @Test fun wideHomeAndLibraryUseTheAvailableColumns() {
  val resources=ui.activity.resources
  Assume.assumeTrue(resources.configuration.screenWidthDp>=920 && resources.configuration.fontScale<=1f)
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val settings=Settings(context)
  val config=Config(demo=false,theme="dark",managedUrl="https://127.0.0.1:1",
      serverId="adaptive-shelves",userId="fixture")
  val continuing=listOf("Ателье колдовских колпаков","Ходячие мертвецы","Медведь").mapIndexed { i,title ->
   LibraryEntry("resume-$i",title,"Тестовый каталог",openedAt=100L-i)
  }
  val watchLater=(1..5).map { LibraryEntry("favorite-$it","Будущий сериал $it","Тестовый каталог",bookmarked=true) }
  val rated=(1..2).map { Metadata("tmdb:movie:99000001$it","Фильм из топа $it",null,null,year=2026) }
  val ratings=TitleRatings(context)
  val db=Room.databaseBuilder(context,WatchDatabase::class.java,"watch.db")
      .addMigrations(*WatchDatabase.MIGRATIONS).enableMultiInstanceInvalidation().build()
  try {
   runBlocking {
    val dao=db.syncDao()
    dao.clearEntities(config.scope)
    dao.clearOutbox(config.scope)
    val entities=continuing.flatMap { entry ->
     val progress=Progress("${entry.id}|file",entry.id,1,"S01E01.mkv",50_000,120_000,entry.openedAt,false)
     listOf(SyncEntity(config.scope,"opening",entry.id,entry.syncJson().toString(),1),
        SyncEntity(config.scope,"progress",progress.key,progress.syncJson().toString(),1))
    }+watchLater.map { SyncEntity(config.scope,"favorite",it.id,it.syncJson().toString(),1) }
    dao.pull(config.scope,entities,SyncCursor(config.scope,"fixture",1))
    rated.forEach { ratings.setRating(config,it,8) }
    settings.save(config)
   }
   val model=ui.runOnIdle {ViewModelProvider(ui.activity)[WatchModel::class.java]}
   ui.waitUntil(10000) {model.state.value.config.profileKey==config.profileKey && model.scopedLibrary.value.positions.size==3}
   ui.runOnIdle {model.page("home")}
   ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("library-${continuing.first().id}"))
   fun bounds(tag:String)=ui.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
   val home=continuing.map {bounds("library-${it.id}")}
   Assert.assertTrue(home.zipWithNext().all {(left,right)->left.right<right.left && left.top==right.top})
   if(InstrumentationRegistry.getArguments().getString("captureWideShelves")=="true") capture("wide-home")
   ui.runOnIdle {model.page("library")}
   val resume=bounds("open-library-continue")
   val later=bounds("open-library-watch-later")
   Assert.assertTrue(resume.right<later.left && resume.top==later.top)
   val lastResume=bounds("library-${continuing[1].id}")
   val poster=bounds("library-${watchLater.first().id}")
   Assert.assertEquals(poster.bottom.value,lastResume.bottom.value,2f)
   ui.onNodeWithTag("library-overview").performScrollToNode(hasTestTag("rated-${rated.first().id}"))
   val top=rated.map {bounds("rated-${it.id}")}.sortedBy {it.left}
   Assert.assertTrue(top[0].right<top[1].left && top[0].top==top[1].top)
   if(InstrumentationRegistry.getArguments().getString("captureWideShelves")=="true") capture("wide-library")
   ui.runOnIdle {model.page("library-watch-later")}
   val grid = watchLater.take(3).map { bounds("library-${it.id}") }
   Assert.assertTrue("Tablet bookmarks should fit at least three posters in the first row",
    grid.zipWithNext().all { (left, right) -> left.right < right.left && left.top == right.top })
   if(InstrumentationRegistry.getArguments().getString("captureWideShelves")=="true") capture("wide-bookmarks")
  } finally {
   runBlocking {
    rated.forEach { ratings.setRating(config,it,null) }
    settings.save(Config(demo=true,theme="dark"))
   }
   db.close()
  }
 }
 @Test fun libraryOverviewOpensFullListsAndReturnsFromRatedFilm() {
  val model=ui.runOnIdle {ViewModelProvider(ui.activity)[WatchModel::class.java]}
  ui.waitUntil(15000) {model.state.value.configured}
  val config=model.state.value.config
  val ratings=TitleRatings(InstrumentationRegistry.getInstrumentation().targetContext)
  val movie=Metadata("tmdb:movie:990000001","Фильм для проверки топа",null,null,year=2026)
  runBlocking {ratings.setRating(config,movie,9)}
  try {
   ui.runOnIdle {model.page("library")}
   val overview=ui.onNodeWithTag("library-overview")
   fun openList(route:String) {
    val action="open-$route"
    overview.performScrollToNode(hasTestTag(action))
    ui.onNodeWithTag(action).performClick()
    Assert.assertEquals(route,model.state.value.page)
   }
   fun backToOverview() {
    ui.onNodeWithContentDescription("Назад").performClick()
    overview.assertIsDisplayed()
   }
   openList("library-continue")
   backToOverview()
   openList("library-watch-later")
   backToOverview()
   openList("library-top")
   ui.onNodeWithTag("movie-top").assertIsDisplayed()
   ui.onNodeWithText(movie.title).performClick()
   ui.onNodeWithTag("detail-title").assertTextEquals(movie.title)
   hideKeyboard()
   device.pressBack()
   ui.waitUntil(10000) { model.state.value.page=="library-top" && ui.onNodeWithTag("movie-top").isDisplayed() }
   backToOverview()
   ui.onNodeWithTag("open-library-downloads").performClick()
   ui.onNodeWithTag("offline-list").assertIsDisplayed()
   backToOverview()
   ui.onNodeWithTag("open-library-history").performClick()
   ui.onNodeWithText("История").assertIsDisplayed()
   backToOverview()
  } finally {
   runBlocking {ratings.setRating(config,movie,null)}
  }
 }
 @Test fun ratingSlotsUseAvailableWidthAndRemainSelectable() {
  val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000) { model.state.value.configured }
  ui.runOnIdle { model.open(DemoReleases.items.first()) }
  ui.onNodeWithTag("detail-more").performClick()
  ui.onNodeWithTag("detail-rate").performClick()
  val stars = (1..10).map { ui.onNodeWithTag("rating-score-$it") }
  val bounds = stars.map { it.assertIsDisplayed().getUnclippedBoundsInRoot() }
  val configuration = ui.activity.resources.configuration
  if (configuration.screenWidthDp <= 340 ||
      configuration.screenWidthDp <= 480 && configuration.fontScale > 1.3f) {
   Assert.assertTrue(bounds.last().top > bounds.first().bottom)
  } else if (configuration.screenWidthDp in 360..480 && configuration.fontScale <= 1.3f) {
   Assert.assertEquals(bounds[0].top, bounds[2].top)
   Assert.assertTrue(bounds[1].top > bounds[0].top)
   Assert.assertTrue(bounds[9].left > bounds[8].left)
  }
  stars[7].performClick().assertIsSelected()
  capture("rating-${configuration.screenWidthDp}dp-${configuration.fontScale}")
 }

 @Test fun seriesRatingCanBeEditedInItsCardAndAppearsOnceInTheTop() {
  val model=ui.runOnIdle {ViewModelProvider(ui.activity)[WatchModel::class.java]}
  ui.waitUntil(15000) {model.state.value.configured}
  val config=model.state.value.config
  val ratings=TitleRatings(InstrumentationRegistry.getInstrumentation().targetContext)
  val series=Metadata("tmdb:tv:990000002","Сериал для проверки топа",null,null,kind="tv")
  runBlocking {ratings.setRating(config,series,null)}
  try {
   ui.runOnIdle {model.metadata(series)}
   ui.onNodeWithTag("detail-more").performClick()
   ui.onNodeWithTag("detail-rate").assertContentDescriptionEquals("Оценить сериал").performClick()
   ui.onNodeWithText("Оценить сериал").assertIsDisplayed()
   ui.onNodeWithTag("rating-score-7").performClick()
   ui.onNodeWithTag("rating-save").performClick()
   ui.onNodeWithTag("detail-more").performClick()
   ui.waitUntil(5000) {ui.onAllNodesWithText("Моя оценка · 7/10").fetchSemanticsNodes().isNotEmpty()}
   ui.onNodeWithTag("detail-rate").performClick()
   ui.onNodeWithTag("rating-score-9").performClick()
   ui.onNodeWithTag("rating-save").performClick()
   ui.onNodeWithTag("detail-more").performClick()
   ui.waitUntil(5000) {ui.onAllNodesWithText("Моя оценка · 9/10").fetchSemanticsNodes().isNotEmpty()}
   ui.runOnIdle {model.page("library")}
   ui.onNodeWithTag("library-overview").performScrollToNode(hasTestTag("open-library-top"))
   ui.onNodeWithTag("open-library-top").performClick()
   ui.onAllNodesWithText(series.title).assertCountEquals(1)
   ui.onNodeWithText("9/10").assertIsDisplayed()
   ui.onNodeWithText(series.title).performClick()
   ui.onNodeWithTag("detail-more").performClick()
   ui.onNodeWithText("Моя оценка · 9/10").assertIsDisplayed()
   ui.onNodeWithTag("detail-rate").performClick()
   ui.onNodeWithText("Удалить оценку").performClick()
   ui.onNodeWithTag("detail-more").performClick()
   ui.waitUntil(5000) {ui.onAllNodesWithContentDescription("Оценить сериал").fetchSemanticsNodes().isNotEmpty()}
  } finally {
   runBlocking {ratings.setRating(config,series,null)}
  }
 }
 @Test fun horizontalSwipesFollowThePhoneNavigationOrder() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenWidthDp<600)
  val model=ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000) { model.state.value.configured }
  val content=ui.onNodeWithTag("app-content")
  val navigation=hasAnyAncestor(hasTestTag("bottom-navigation")) and hasClickAction()
  val topInset=ui.runOnIdle {
   ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
  }
  fun swipeBetweenTabs(left: Boolean) = content.performTouchInput {
   val start=Offset(center.x * 1.5f, topInset + 28f * density)
   val end=start.copy(x=center.x * 0.5f)
   if (left) swipe(start,end) else swipe(end,start)
  }
  fun assertDestination(page: String, label: String) {
   ui.onNode(navigation and hasContentDescription(label)).assertIsSelected()
   Assert.assertEquals(page,model.state.value.page)
  }

  swipeBetweenTabs(left=false)
  assertDestination("home","Главная")
  ui.onNodeWithTag("home-list").performTouchInput {
   swipe(Offset(center.x * 1.5f, 20f * density), Offset(center.x * 0.5f, 20f * density))
  }
  assertDestination("home","Главная")
  if (ValueAnimator.areAnimatorsEnabled()) {
   val home=ui.onNodeWithTag("home-list")
   val search=ui.onNodeWithTag("search-field")
   val bar=ui.onNodeWithTag("bottom-navigation")
   val indicator=ui.onNodeWithTag("bottom-navigation-indicator")
   val homeStart=home.getUnclippedBoundsInRoot().left
   val barStart=bar.getUnclippedBoundsInRoot()
   val indicatorStart=indicator.getUnclippedBoundsInRoot().left
   ui.mainClock.autoAdvance=false
   try {
    fun beginSwipe() = content.performTouchInput {
     val start = Offset(center.x * 1.5f, topInset + 28f * density)
     down(start)
     moveTo(start.copy(x = center.x * 0.5f), delayMillis = 80)
    }
    beginSwipe()
    ui.mainClock.advanceTimeByFrame()
    Assert.assertEquals("home",model.state.value.page)
    Assert.assertTrue(home.getUnclippedBoundsInRoot().left<homeStart)
    Assert.assertEquals(barStart,bar.getUnclippedBoundsInRoot())
    content.performTouchInput { cancel() }
    ui.mainClock.advanceTimeBy(500)
    Assert.assertEquals("home",model.state.value.page)
    Assert.assertEquals(homeStart,home.getUnclippedBoundsInRoot().left)

    beginSwipe()
    ui.mainClock.advanceTimeByFrame()
    content.performTouchInput { up() }
    Assert.assertEquals("search",model.state.value.page)
    ui.mainClock.advanceTimeByFrame()
    val searchEntering=search.getUnclippedBoundsInRoot().left
    Assert.assertEquals(barStart,bar.getUnclippedBoundsInRoot())
    ui.mainClock.advanceTimeBy(500)
    Assert.assertTrue(searchEntering>search.getUnclippedBoundsInRoot().left)
    Assert.assertTrue(indicator.getUnclippedBoundsInRoot().left>indicatorStart)
   } finally {
    ui.mainClock.autoAdvance=true
   }
  } else {
   swipeBetweenTabs(left=true)
  }
  assertDestination("search","Поиск")
  swipeBetweenTabs(left=true)
  assertDestination("library","Моё")
  swipeBetweenTabs(left=true)
  swipeBetweenTabs(left=true)
  assertDestination("settings","Настройки")
  ui.onNodeWithTag("settings-list").performTouchInput { swipeUp() }
  assertDestination("settings","Настройки")
  swipeBetweenTabs(left=false)
  assertDestination("library","Моё")
  swipeBetweenTabs(left=false)
  assertDestination("search","Поиск")
  swipeBetweenTabs(left=false)
  assertDestination("home","Главная")

  ui.runOnIdle { model.page("settings-storage") }
  swipeBetweenTabs(left=false)
  Assert.assertEquals("settings-storage",model.state.value.page)
 }
 @Test fun inlineReleaseActionsStayAboveSystemNavigationAndRespondToTouch() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenWidthDp<600)
  Assume.assumeTrue(ui.activity.resources.configuration.screenHeightDp>=480)
  val model=ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000){model.state.value.configured}
  ui.runOnIdle { model.open(DemoReleases.items.first()) }
  val list=ui.onNodeWithTag("release-list")
  ui.onNodeWithTag("detail-tab-releases").performTouchInput { click() }
  val navigation=ui.onNodeWithTag("bottom-navigation")
  val watch=ui.onNodeWithTag("source-continue")
  val download=ui.onNodeWithTag("source-download")
  val window=ui.activity.window
  val type=WindowInsetsCompat.Type.navigationBars()
  val controller=WindowCompat.getInsetsController(window,window.decorView)
  fun assertActionsClear() {
   navigation.assertDoesNotExist()
   val bottomInset=ui.runOnIdle {ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(type)?.bottom ?: 0}
   val navigationTop=ui.onRoot().getUnclippedBoundsInRoot().bottom-(bottomInset/density).dp
   for(action in listOf(watch,download)) {
    Assert.assertTrue("Release action must be above system navigation",
     action.assertIsDisplayed().getUnclippedBoundsInRoot().bottom<=navigationTop)
   }
  }
  assertActionsClear()
  try {
   ui.runOnIdle {controller.hide(type)}
   ui.waitUntil(5000) {ui.runOnIdle {ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(type)?.bottom==0}}
   list.performTouchInput { swipeUp() }
   assertActionsClear()
   capture("inline-release-actions-zero-inset")
   watch.assertIsEnabled().performTouchInput { click() }
   ui.waitUntil(10000) {model.state.value.page=="files"}
   ui.onNodeWithTag("file-list").assertIsDisplayed()
   ui.onNodeWithTag("bottom-navigation").assertDoesNotExist()
  } finally {
   ui.runOnIdle {controller.show(type)}
  }
 }
 @Test fun foldingMenuCanReverseAndKeepsActiveTab() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenWidthDp < 600)
  val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000) { model.state.value.configured }
  ui.runOnIdle { model.page("settings") }
  val bar = ui.onNodeWithTag("bottom-navigation")
  val indicator = ui.onNodeWithTag("bottom-navigation-indicator")
  ui.waitForIdle()
  val start = bar.getUnclippedBoundsInRoot()
  val anchor = indicator.getUnclippedBoundsInRoot()
  fun captureStep(label: String) {
   if (InstrumentationRegistry.getArguments().getString("menuProof") == null) return
   ui.waitForIdle()
   // Allow the platform compositor to present the frozen Compose frame.
   Thread.sleep(80)
   Assert.assertTrue(device.takeScreenshot(File(ui.activity.filesDir, "fold-$label.png")))
  }
  fun captureMotion() {
   val run = InstrumentationRegistry.getArguments().getString("foldProof") ?: return
   val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
   val root = File(ui.activity.filesDir, "motion-$run").apply { mkdirs() }
   fun frame(stage: String, step: Int) {
    ui.waitForIdle()
    val bitmap = requireNotNull(automation.takeScreenshot())
    val height = (132 * density).toInt().coerceAtMost(bitmap.height)
    val crop = Bitmap.createBitmap(bitmap, 0, bitmap.height - height, bitmap.width, height)
    File(root, "$stage-$step.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
    crop.recycle()
    bitmap.recycle()
   }
   for (closing in listOf(true, false)) {
    val stage = if (closing) "close" else "open"
    frame(stage, 0)
    ui.runOnUiThread { if (closing) model.page("settings-search") else model.back() }
    repeat(24) {
     ui.mainClock.advanceTimeByFrame()
     frame(stage, it + 1)
    }
    ui.mainClock.advanceTimeBy(400)
   }
  }
  ui.mainClock.autoAdvance = false
  try {
   captureMotion()
   ui.runOnUiThread { model.page("settings-search") }
   ui.mainClock.advanceTimeBy(80)
   if (!ValueAnimator.areAnimatorsEnabled()) bar.assertDoesNotExist()
   captureStep("closing")
   ui.runOnUiThread { model.back() }
   ui.mainClock.advanceTimeBy(400)
   Assert.assertEquals(start, bar.getUnclippedBoundsInRoot())
   Assert.assertEquals(anchor, indicator.getUnclippedBoundsInRoot())
   ui.runOnUiThread { model.page("settings-search") }
   ui.mainClock.advanceTimeBy(400)
   bar.assertDoesNotExist()
   ui.runOnUiThread { model.back() }
   ui.mainClock.advanceTimeBy(96)
   captureStep("opening")
   if (ValueAnimator.areAnimatorsEnabled()) {
    val entering = bar.getUnclippedBoundsInRoot()
    Assert.assertTrue("The menu returns from below without a jump", entering.top > start.top && entering.top < start.bottom)
    ui.mainClock.advanceTimeBy(64)
    val settling = bar.getUnclippedBoundsInRoot()
    Assert.assertTrue("The menu approaches its resting position without overshoot", settling.top in start.top..entering.top)
   } else Assert.assertEquals(start, bar.getUnclippedBoundsInRoot())
   ui.mainClock.advanceTimeBy(400)
   Assert.assertEquals(start, bar.getUnclippedBoundsInRoot())
   Assert.assertEquals(anchor, indicator.getUnclippedBoundsInRoot())
   ui.onNode(hasContentDescription("Настройки") and hasClickAction()).assertIsSelected()
  } finally {
   ui.mainClock.autoAdvance = true
  }
 }

 @Test fun floatingNavigationKeepsEntireSettingsViewportAboveIt() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenWidthDp<600)
  val instrumentation=InstrumentationRegistry.getInstrumentation()
  val theme=InstrumentationRegistry.getArguments().getString("navigationTheme") ?: "dark"
  lateinit var model:WatchModel
  ui.runOnIdle { model=ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000){model.state.value.configured}
  runBlocking { Settings(instrumentation.targetContext).save(model.state.value.config.copy(theme=theme)) }
  ui.waitUntil(5000){model.state.value.config.theme==theme}
  ui.runOnIdle { model.page("settings") }
  val list=ui.onNodeWithTag("settings-list").assertIsDisplayed()
  val navigation=ui.onNodeWithTag("bottom-navigation").assertIsDisplayed()
  Assert.assertTrue("Settings stop above floating navigation",
   list.getUnclippedBoundsInRoot().bottom<=navigation.getUnclippedBoundsInRoot().top)
  list.performTouchInput { swipe(center, center.copy(y=center.y-130f), 500L) }
  capture("floating-navigation-$theme")
  val controller=WindowCompat.getInsetsController(ui.activity.window,ui.activity.window.decorView)
  val type=WindowInsetsCompat.Type.navigationBars()
  try {
   ui.runOnIdle { controller.hide(type) }
   ui.waitUntil(5000) {
    ui.runOnIdle { ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.getInsets(type)?.bottom==0 }
   }
   capture("floating-navigation-$theme-zero-inset")
  } finally {
   ui.runOnIdle { controller.show(type) }
  }
  repeat(3) { list.performTouchInput { swipeUp() } }
  val lastAction=ui.onNodeWithText("Закрыть приложение").assertIsDisplayed()
  Assert.assertTrue("Last action scrolls clear of the floating navigation",
   lastAction.getUnclippedBoundsInRoot().bottom<=navigation.getUnclippedBoundsInRoot().top)
 }
 @Test fun playbackSettingsEndWithTheVideoBackdrop() {
  val model = ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil(15000) { model.state.value.configured }
  ui.runOnIdle { model.page("settings") }
  ui.scrollToSettingsRow(hasText("Подсветка видео"))
  ui.onNodeWithText("Предлагать подключить ТВ", useUnmergedTree = true).assertDoesNotExist()
 }

 @Test fun floatingNavigationUsesTheLargerOfSystemInsetAndEightDp() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenWidthDp<600)
  val model=ui.runOnIdle { ViewModelProvider(ui.activity)[WatchModel::class.java] }
  ui.waitUntil("The demo home screen has loaded",15000) {
   model.state.value.config.demo && model.state.value.configured && model.state.value.page=="home"
  }
  hideKeyboard()
  val navigation=ui.onNodeWithTag("bottom-navigation")
  ui.waitUntil("The floating navigation is visible",5000) { navigation.isDisplayed() }
  val window=ui.activity.window
  val type=WindowInsetsCompat.Type.navigationBars()
  val controller=WindowCompat.getInsetsController(window,window.decorView)
  fun bottomInset()=ui.runOnIdle {
   (ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(type)?.bottom ?: 0)/density
  }
  fun navigationGap():Float {
   val available=ui.onRoot().getUnclippedBoundsInRoot().bottom
   val bar=navigation.getUnclippedBoundsInRoot().bottom
   return (available-bar).value
  }
  fun assertGap() {
   val expected=maxOf(8f,bottomInset())
   Assert.assertEquals("System inset or eight dp, whichever is larger",expected,navigationGap(),1f)
  }
  assertGap()
  try {
   ui.runOnIdle {controller.hide(type)}
   ui.waitUntil(5000) {bottomInset()==0f && kotlin.math.abs(navigationGap()-8f)<=1f}
   assertGap()
   capture("navigation-zero-inset")
  } finally {
   ui.runOnIdle { controller.show(type) }
  }
  device.setOrientationLeft()
  ui.waitUntil(5000) {ui.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE}
  if(ui.onAllNodesWithTag("bottom-navigation").fetchSemanticsNodes().isNotEmpty()) assertGap()
 }
 @Test fun boundedActionsFormsAndReleaseBackSurviveRotation() {
  lateinit var model:WatchModel
  ui.runOnIdle{model=ViewModelProvider(ui.activity)[WatchModel::class.java]}
  ui.waitUntil(15000){model.state.value.config.demo&&model.state.value.configured}
  val width=ui.activity.resources.configuration.screenWidthDp
  ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("hero-open"))
  val hero=ui.onNodeWithTag("hero-open").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
  Assert.assertTrue("CTA touch height",hero.height/density>=51)
  if(width>=600) Assert.assertTrue("Tablet CTA bounded",hero.width/density<=321)
  else Assert.assertEquals("CTA spans the hero caption",(width-64).toFloat(),hero.width/density,2f)
  ui.onNodeWithTag("hero-open").assertHasClickAction()
  capture("01-home")
  if(width>=800) {
   ui.onNodeWithTag("home-list").performScrollToNode(hasText(DemoReleases.items.last().title))
   val first=ui.onNodeWithText(DemoReleases.items.first().title).fetchSemanticsNode().boundsInRoot
   val second=ui.onNodeWithText(DemoReleases.items.last().title).fetchSemanticsNode().boundsInRoot
   Assert.assertTrue("Home cards share a row after rail",first.right<second.left)
  }
  ui.runOnIdle{model.page("settings")}
  Assert.assertTrue("Settings reading width",ui.onNodeWithTag("settings-list").fetchSemanticsNode().boundsInRoot.width/density<=665)
  capture("02-settings")
  if (ui.onAllNodes(hasText("Приложение") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
   ui.onNode(hasText("Приложение") and hasClickAction()).performClick()
   ui.onNodeWithText("Закрыть приложение").performScrollTo()
  } else ui.onNodeWithTag("settings-list").performScrollToNode(hasText("Закрыть приложение"))
  ui.onNodeWithText("Закрыть приложение").assertIsDisplayed()
  ui.runOnIdle{model.page("settings-search")}
  val field=ui.onNodeWithText("Без обработки").assertIsDisplayed()
  Assert.assertTrue("Form width",field.fetchSemanticsNode().boundsInRoot.width/density<=641)
  field.performClick()
  capture("03-search-mode")
  ui.onNodeWithTag("settings-list").performScrollToNode(hasText("Применить"))
  ui.onNodeWithText("Применить").assertIsDisplayed()
  capture("04-form-scrolled")
  ui.onNodeWithContentDescription("Назад").performClick()
  ui.onNodeWithText("Применить изменения?").assertIsDisplayed()
  ui.onNodeWithText("Выйти без изменений").performClick()
  ui.runOnIdle{model.page("search")}
  ui.onNodeWithTag("search-field").performTextInput("тест")
  ui.waitUntil(10000){model.state.value.results.isNotEmpty()}
  hideKeyboard()
  ui.onNodeWithText(DemoReleases.items.first().title).performClick()
  // A delayed IME show from search can arrive after the initial hide.
  // Wait for the detail screen and its visible tab before interacting.
  val releasesTab = ui.onNodeWithTag("detail-tab-releases")
  ui.waitUntil("Release tab is visible after leaving search", 5000) {
   model.state.value.page == "detail" && releasesTab.isDisplayed() && ui.runOnUiThread {
    ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == false
   }
  }
  releasesTab.assertIsDisplayed().performClick()
  ui.onNodeWithTag("release-list").performScrollToNode(hasText(DemoReleases.items.first().title))
  ui.onNodeWithText(DemoReleases.items.first().title).performClick()
  ui.onNodeWithTag("source-continue").assertIsDisplayed()
  if(width>=840) ui.onNodeWithContentDescription("Назад").assertIsDisplayed()
  capture("05-releases")
  val previousOrientation=ui.runOnUiThread {
   val orientation=ui.activity.requestedOrientation
   ui.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
   orientation
  }
  try {
   ui.waitUntil("The activity has a landscape configuration",10000) { ui.runOnUiThread {
    ui.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
   } }
   Assert.assertEquals("detail",model.state.value.page)
   Assert.assertEquals("тест",model.state.value.query)
   Assert.assertEquals(DemoReleases.items.first().id,model.state.value.selected?.id)
   ui.onNodeWithTag("source-continue").assertIsDisplayed()
   capture("06-releases-rotated")
   ui.onNodeWithTag("release-list").performScrollToNode(hasTestTag("detail-toolbar"))
   ui.onNodeWithContentDescription("Назад").performClick()
   ui.waitUntil(5000){model.state.value.page=="search"}
   Assert.assertEquals("тест",model.state.value.query)
   capture("07-search-restored")
  } finally {
   ui.runOnUiThread { ui.activity.requestedOrientation=previousOrientation }
  }
 }
 @Test fun shortEmptySearchShowsHeadingBeforeScrolling() {
  Assume.assumeTrue(ui.activity.resources.configuration.screenHeightDp<480)
  lateinit var model:WatchModel
  ui.runOnIdle{model=ViewModelProvider(ui.activity)[WatchModel::class.java];model.page("search")}
  ui.waitUntil(10000){model.state.value.configured}
  ui.onNodeWithTag("search-field").performTextInput("no-fixture-match")
  ui.waitUntil(10000){!model.state.value.busy&&model.state.value.query=="no-fixture-match"}
  device.pressBack()
  ui.onNodeWithText("Ничего не найдено").assertIsDisplayed()
  capture("08-short-empty-search")
  ui.onNodeWithText("Изменить запрос").performScrollTo().assertIsDisplayed()
 }
}
