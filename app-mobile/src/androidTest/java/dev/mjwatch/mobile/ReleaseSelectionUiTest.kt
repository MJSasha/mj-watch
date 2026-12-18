package dev.mjwatch.mobile

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.mjwatch.core.*
import dev.mjwatch.designsystem.WatchModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.*
import java.io.File

class ReleaseSelectionUiTest {
    private val args get()=InstrumentationRegistry.getArguments()
    private val config get()=Config(connectionMode="managed",managedUrl="https://127.0.0.1:1",serverId="release-style",userId="viewer",demo=true,theme=args.getString("theme") ?: "dark")
    private val releases=listOf(
        Release("fixture:series-a","Тихая орбита S01-S02 1080p RUS LostFilm WEB-DL-AVC HDRezka Studio","Источник A",seeds=42),
        Release("fixture:series-b","Тихая орбита S01 2160p HDR10+ RUS NewStudio","Источник B",seeds=0),
        Release("fixture:series-c","Тихая орбита S02 720p Original","Источник A",seeds=null))
    private val files=listOf(TorrentFile(29,"Сезон 2/Orbit.S02E01.mkv",2_400_000_000),TorrentFile(17,"Сезон 1/Orbit.S01E02.mkv",1_800_000_000),TorrentFile(3,"Сезон 1/Orbit.S01E01.mkv",1_800_000_000),TorrentFile(10,"Сезон 1/Orbit.S01E10.mkv",1_900_000_000),TorrentFile(99,"sample.mp4",120_000_000),TorrentFile(100,"readme.txt",1024))
    @get:Rule(order=0) val seed=object:org.junit.rules.ExternalResource(){override fun before()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("updates",0).edit().putBoolean("automatic",false).commit()
        c.getSharedPreferences("playback-preferences",0).edit().clear().commit()
        Settings(c).handleLegacyHistory();Settings(c).save(config);Settings(c).destination("home")
        val db=Room.databaseBuilder(c,WatchDatabase::class.java,"watch.db").addMigrations(*WatchDatabase.MIGRATIONS).build()
        try {
            db.syncDao().clearEntities(config.scope);db.syncDao().clearOutbox(config.scope)
            db.syncDao().put(SyncCursor(config.scope,"fixture",1))
            for((index,completed) in listOf(3 to true,17 to false)) {
                val f=files.single{it.serverFileId==index};val p=Progress("fixture:$index",releases.first().id,index,f.path,if(completed)2_400_000 else 840_000,2_400_000,1,completed)
                db.syncDao().put(SyncEntity(config.scope,"progress",p.key,p.syncJson().toString(),1))
            }
        } finally {db.close()}
    }}
    @get:Rule(order=1) val ui=createAndroidComposeRule<MainActivity>()
    private fun model(searchReady: CompletableDeferred<Unit>? = null):WatchModel {
        lateinit var model:WatchModel
        ui.runOnIdle{model=ViewModelProvider(ui.activity)[WatchModel::class.java]}
        ui.waitUntil(10000){model.state.value.config.profileKey==config.profileKey&&model.scopedLibrary.value.positions.size==2}
        val repository = object : ReleaseRepository {
            override suspend fun check() = "fixture"
            override suspend fun search(query: String): SearchResult {
                searchReady?.await()
                return SearchResult(releases)
            }
        }
        val gateway=object:StreamGateway {
            override suspend fun check()="fixture"
            override suspend fun add(release:Release)=TorrentHandle("fixture-handle",files,"08ada5a7a6183aae1e09d831df6748d566095a10")
            override suspend fun status(hash:String)=add(releases.first())
            override fun stream(handle:TorrentHandle,file:TorrentFile)=StreamRequest("asset:///demo.mp4")
        }
        ui.runOnIdle {
            WatchModel::class.java.getDeclaredField("cachedConfig").apply{isAccessible=true}.set(model,config)
            WatchModel::class.java.getDeclaredField("cachedRepositories").apply{isAccessible=true}.set(model,repository to gateway)
        }
        return model
    }
    private fun shot(name:String){
        val phase=args.getString("releaseReview") ?: return
        ui.waitForIdle();Thread.sleep(350);ui.waitForIdle()
        val i=InstrumentationRegistry.getInstrumentation();val dir=File(i.targetContext.getExternalFilesDir(null),"release-review/$phase").apply{mkdirs()}
        Assert.assertTrue(UiDevice.getInstance(i).takeScreenshot(File(dir,"$name.png")))
    }
    private fun awaitNode(matcher:SemanticsMatcher):SemanticsNodeInteraction {
        ui.waitUntil(5000){ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNode(matcher)
    }
    private fun showFilterResults(count:Int) {
        awaitNode(hasText("Показать результаты ($count)")).assertIsDisplayed().performClick()
    }
    private fun awaitSelectedFileVisible(){
        ui.waitUntil(5000){
            if(ui.onAllNodesWithTag("file-17").fetchSemanticsNodes().isEmpty())return@waitUntil false
            val row=ui.onNodeWithTag("file-17").getUnclippedBoundsInRoot()
            val viewport=ui.onNodeWithTag("file-list").getUnclippedBoundsInRoot()
            row.top>=viewport.top-1.dp&&row.bottom<=viewport.bottom+1.dp
        }
    }
    @Test fun searchSkeletonIsReplacedByResults() {
        val searchReady = CompletableDeferred<Unit>()
        val model = model(searchReady)
        try {
            ui.runOnIdle {
                model.page("search")
                model.search("орбита")
            }
            awaitNode(hasTestTag("content-skeleton")).assertIsDisplayed()
            shot("search-skeleton")
        } finally {
            searchReady.complete(Unit)
        }
        ui.waitUntil(10_000) { !model.state.value.busy && model.state.value.results.size == releases.size }
        ui.onNodeWithTag("content-skeleton").assertDoesNotExist()
        awaitNode(hasText(releases.first().title, substring = true)).assertIsDisplayed()
    }
    @Test fun releaseFiltersKeepTheirHeadingWhenTheFirstPageArrives() {
        val ready = CompletableDeferred<Unit>()
        val model = model(ready)
        val title = Metadata("demo:series", "Тихая орбита", null, null, kind = "tv")
        val filters = ui.onNodeWithTag("release-filter-controls")
        val loadingTop = try {
            ui.runOnIdle { model.findSeriesReleases(title, 1, episode = null) }
            awaitNode(hasTestTag("content-skeleton")).assertIsDisplayed()
            filters.getUnclippedBoundsInRoot().top
        } finally {
            ready.complete(Unit)
        }
        awaitNode(hasTestTag("source-continue")).assertIsDisplayed()
        ui.onNodeWithTag("content-skeleton").assertDoesNotExist()
        Assert.assertEquals(loadingTop.value, filters.getUnclippedBoundsInRoot().top.value, 1f)
    }
    @Test fun captureReleaseSelection(){
        Assume.assumeTrue(args.getString("releaseReview")!=null)
        val model=model();ui.runOnIdle{model.search("орбита")}
        ui.waitUntil(10000){!model.state.value.busy&&model.state.value.results.size==3}
        ui.runOnIdle{model.page("releases")}
        awaitNode(hasTestTag("source-continue"))
        ui.onNodeWithContentDescription("Сиды: 42",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Разрешение: 1080p",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithText("AVC").assertIsDisplayed()
        ui.onNodeWithText("HDR").assertDoesNotExist()
        shot("releases")
        ui.onNodeWithTag("release-list").performScrollToNode(hasText("HDR10+"))
        ui.onNodeWithContentDescription("Сиды: 0",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Разрешение: 2160p",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithText("HDR10+").assertIsDisplayed()
        shot("release-4k")
        ui.onNodeWithTag("release-list").performScrollToIndex(0)
        ui.onNodeWithText("Фильтры").performClick();shot("filters")
        ui.onNodeWithTag("release-filters").performScrollToNode(hasText("Есть сиды"));shot("filters-bottom")
        showFilterResults(3)
        ui.runOnIdle{model.playRelease(releases.first(),null)}
        ui.waitUntil(10000){model.state.value.page=="files"}
        awaitNode(hasText("Выберите серию"));shot("episodes")
        ui.onNodeWithText("Сезон 1").performClick()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-17"))
        ui.onNodeWithTag("file-17").performClick();awaitSelectedFileVisible();shot("episode-selected")
    }
    @Test fun quickAndAdvancedFiltersResetTogether(){
        val model=model();ui.runOnIdle{model.search("орбита")}
        ui.waitUntil(10000){!model.state.value.busy&&model.state.value.results.size==3}
        ui.runOnIdle{model.page("releases")}
        awaitNode(hasText("Сезон 2")).performClick()
        ui.onNodeWithText("1080p").performClick()
        val filtersButton="Фильтры · 5"
        ui.onNodeWithText("Фильтры · 2").performClick()
        awaitNode(hasText("Показать результаты (1)"))
        for(label in listOf("LostFilm","Источник A","Есть сиды")) {
            ui.onNodeWithTag("release-filters").performScrollToNode(hasText(label))
            ui.onNode(hasText(label) and hasAnyAncestor(hasTestTag("release-filters"))).performClick()
        }
        showFilterResults(1)
        val list=ui.onNodeWithTag("release-list")
        val matching=hasTestTag("release-card-${releases.first().id}")
        val excluded=hasTestTag("release-card-${releases[1].id}")
        list.performScrollToNode(matching)
        ui.onNode(matching).assertIsDisplayed()
        ui.onNode(excluded).assertDoesNotExist()
        list.performScrollToIndex(0)
        ui.onNodeWithText(filtersButton).performClick()
        ui.onNodeWithContentDescription("Закрыть фильтры").performClick()
        ui.onNodeWithText(filtersButton).performClick()
        ui.onNode(hasText("Сбросить всё") and hasAnyAncestor(hasTestTag("release-filters-dialog"))).performClick()
        showFilterResults(3)
        ui.onNodeWithText("Фильтры").assertExists()
        list.performScrollToNode(excluded)
        ui.onNode(excluded).assertIsDisplayed()
    }
    @Test fun seriesKeepProgressSelectionAndAdditionalFiles(){
        val model=model();ui.runOnIdle{model.playRelease(releases.first(),null)}
        ui.waitUntil(10000){model.state.value.page=="files"}
        awaitNode(hasText("Выберите серию"))
        ui.onNodeWithTag("file-99").assertDoesNotExist()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-3"))
        ui.onNodeWithText("Просмотрено").assertExists()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-17"))
        ui.onNodeWithText("Продолжить с 14:00").assertExists()
        ui.onNodeWithTag("file-17").performScrollTo().performClick().assertIsSelected()
        awaitSelectedFileVisible()
        ui.onNodeWithTag("file-continue").assertIsDisplayed().assertTextContains("14:00",substring=true)
        shot("episode-progress")
        ui.onNodeWithText(files.single { it.serverFileId == 17 }.path).assertDoesNotExist()
        ui.onNodeWithText("О файле").assertDoesNotExist()
        ui.onNodeWithText("02",useUnmergedTree=true).assertDoesNotExist()
        ui.onNodeWithTag("file-17").performTouchInput { longClick() }
        ui.onNodeWithText(files.single { it.serverFileId == 17 }.path).assertIsDisplayed()
        ui.onNodeWithText("Закрыть").performClick()
        ui.onNodeWithTag("file-list").performScrollToIndex(0)
        ui.onNodeWithText("Сезон 2").performClick()
        ui.onNodeWithTag("file-17").assertDoesNotExist()
        ui.onNodeWithTag("file-continue").assertDoesNotExist()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-29"))
        ui.onNodeWithTag("file-29").assertExists()
        ui.onNodeWithTag("file-list").performScrollToIndex(0)
        ui.onNodeWithText("Все сезоны").performClick()
        ui.onNodeWithText("Другие файлы").performScrollTo().performClick()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-99"))
        ui.onNodeWithTag("file-99").assertIsDisplayed()
        ui.onNodeWithTag("file-list").performScrollToNode(hasTestTag("file-100"))
        ui.onNodeWithTag("file-100").performClick().assertIsNotSelected()
    }

}
